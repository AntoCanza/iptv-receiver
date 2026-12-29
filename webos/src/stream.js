/* One live session owns the video element, the HLS loader and all recovery
 * timers. Never expose a playback URL, error body or playlist to the UI. */
window.receiverStream = (function () {
    'use strict';
    var retrySeconds = [1, 2, 4, 8, 8];
    var hlsBundle;
    function now() { return performance.now(); }

    // Share one local script load across channel changes, even during startup.
    function loadHls() {
        if (!hlsBundle) {
            hlsBundle = new Promise(function (resolve) {
                var script = document.createElement('script');
                script.src = 'hls.min.js';
                script.onload = function () { resolve(window.Hls && window.receiverHls); };
                script.onerror = function () { resolve(null); };
                document.head.appendChild(script);
            }).catch(function () { return null; });
        }
        return hlsBundle;
    }

    // Only the range containing the playhead is useful during an outage.
    // A seekable segment can be on the server without being on this TV.
    function range(ranges, time) {
        for (var i = 0; i < ranges.length; ++i) {
            var start = ranges.start(i), end = ranges.end(i);
            if (isFinite(start) && isFinite(end) && time >= start && time <= end) {
                return { start: start, end: end, ahead: end - time };
            }
        }
        return null;
    }

    function create(video, source, report) {
        var attempt, monitor, retry;
        var budget = { bytes: 56 * 1024 * 1024 };
        var closed = false, fallback = false, preferTS = false;
        var resetAtStartup = false, format = '';
        var phase = '', started = false;
        var lastPosition, lastMove, stable, pending = false, decodedAt = 0;
        var bufferedSince = 0, lastFrames = null;
        var gaps = 0, reconnects = 0, retries = 0;
        var skipped = 0, skippedStart = dropped() || 0;
        var flowing = false, refillUntil = 0;
        var lastAppend = 0, lastEdge = 0, startupBytes = 0;

        function dropped() {
            try {
                var q = video.getVideoPlaybackQuality && video.getVideoPlaybackQuality();
                var n = q ? q.droppedVideoFrames : video.webkitDroppedFrameCount;
                if (typeof n === 'number' && isFinite(n)) { return n; }
            } catch (ignored) {}
            return null;
        }
        function change(next) {
            if (phase === next || closed) { return; }
            phase = next;
            report(phase);
        }
        function mediaRange() { return range(video.buffered, video.currentTime); }
        function liveRange() {
            if (!attempt.moved || format === 'TS') { return null; }
            var detail = attempt.engine && attempt.engine.latestLevelDetails;
            if (attempt.engine && (!detail || !detail.live)) { return null; }
            var active = range(video.seekable, video.currentTime);
            if (detail && isFinite(detail.edge)) {
                var edge = detail.edge;
                return { end: edge, ahead: Math.max(0, edge - video.currentTime),
                    start: Math.max(edge - detail.totalduration, active ? active.start : 0) };
            }
            return active;
        }
        function goal(live) {
            if (!live || pending || phase !== 'playing') { return null; }
            // Respect the channel's segment duration. Never seek into the
            // unfinished segment, backwards, or across an expired window.
            var target = live.end - (attempt.baseTarget || 6);
            if (target <= video.currentTime + 1.5 || target < live.start) { return null; }
            return range(video.seekable, target) ? target : null;
        }
        function info() {
            var ready = mediaRange(), live = liveRange(), lost = dropped();
            return {
                state: phase, format: format, auto: attempt.levels > 1,
                height: video.videoHeight || null,
                ahead: ready ? ready.ahead : video.buffered.length ? 0 : null,
                delay: live ? live.ahead : null, canJump: goal(live) !== null,
                gaps: gaps, reconnects: reconnects,
                dropped: lost === null ? null : skipped + Math.max(0, lost - skippedStart)
            };
        }
        function jump() {
            if (closed) { return false; }
            var target = goal(liveRange());
            if (target === null) { return false; }
            try {
                if (attempt.engine) { attempt.engine.targetLatency = attempt.baseTarget; }
                video.currentTime = target;
                lastMove = now();
                attempt.skipUntil = lastMove + 4000;
                flowing = false;
                stable = 0;
                return true;
            } catch (ignored) { return false; }
        }

        function detach() {
            if (!attempt) { return; }
            attempt.closed = true;
            refillUntil = 0;
            clearTimeout(retry);
            pending = false;
            video.onplaying = video.onwaiting = video.onended = video.onerror = null;
            var lost = dropped();
            if (lost !== null) { skipped += Math.max(0, lost - skippedStart); }
            if (attempt.engine) { attempt.engine.destroy(); attempt.engine = null; }
            if (video.hasAttribute('src')) {
                video.pause();
                video.removeAttribute('src');
                video.load();
            }
            skippedStart = dropped() || 0;
        }
        function stop() {
            if (closed) { return; }
            closed = true;
            clearInterval(monitor);
            detach();
        }
        function fail(reason) {
            if (closed) { return; }
            stop();
            report('failed', reason);
        }
        function allowed() {
            if (closed || document.hidden) { return false; }
            try { return !!source(preferTS); } catch (ignored) { return false; }
        }
        function interrupt() {
            // Count distinct interruptions with actual playback between them.
            // Ignore tuning, deliberate seeks and short decoder hiccups.
            if (!flowing || video.seeking || now() < attempt.skipUntil) { return; }
            flowing = false;
            gaps++;
        }
        function recover(kind) {
            if (closed || pending) { return; }
            if (kind === 'reset') { resetAtStartup = true; kind = 'native'; }
            // After both playback engines fail on buffered media, let
            // the viewer decide when to try the same channel again.
            if (resetAtStartup && !attempt.engine && !started && kind === 'decoder') { fail(); return; }
            if (video.ended || video.error) { interrupt(); }
            if (!allowed() || retries >= retrySeconds.length) { fail(); return; }
            var ticket = attempt;
            var stoppedAt = lastMove;
            var wait = retrySeconds[retries++] * 1000;
            stable = 0;
            pending = true;
            if (kind === 'native') { fallback = true; }
            // Keep showing decoded frames while the network loader is stopped.
            if (!attempt.moved || video.ended || video.error || now() - lastMove > 800) {
                change('reconnecting');
            }
            retry = setTimeout(function () {
                if (ticket.closed) { return; }
                pending = false;
                if ((kind === 'stall' || kind === 'timeline' || kind === 'decoder') &&
                        lastMove > stoppedAt) { retries--; return; }
                if (!allowed()) { fail(); return; }
                var ready = mediaRange();
                var blocked = stuckDecoder(ready);
                if (kind === 'decoder' && !blocked) { retries--; return; }
                if (blocked && attempt.engine && (kind === 'decoder' || kind === 'stall')) {
                    // Reopening the same playlist can replay the decoder
                    // freeze. Prefer raw TS for this channel when offered.
                    preferTS = fallback = true;
                    if (!attempt.moved) { resetAtStartup = true; }
                }
                if ((kind === 'network' || kind === 'stall') && !blocked &&
                        attempt.engine && attempt.hasLevel && attempt.moved && !video.error &&
                        (!attempt.soft || (ready && ready.ahead > 1))) {
                    // Resume segment loading without detaching the MediaSource.
                    attempt.soft = true;
                    lastMove = now();
                    try { attempt.engine.startLoad(video.currentTime, true); reconnects++; return; }
                    catch (ignored) {}
                }
                // A full reload interrupts playback even if it runs before
                // the stall timer. The flowing flag prevents double counting
                // a stop that watch() or the media error already registered.
                interrupt();
                reconnects++;
                attach();
            }, wait);
        }

        function beginPlay(ticket) {
            function rejected(error) {
                if (ticket.closed || pending || (error && error.name === 'AbortError')) { return; }
                if (error && error.name === 'NotAllowedError') { fail(); return; }
                if (attempt.engine) { recover('native'); } else { fail(); }
            }
            try {
                var result = video.play();
                if (result && result.catch) { result.catch(rejected); }
            } catch (error) { rejected(error); }
        }

        function attach() {
            detach();
            var ticket = attempt = {
                closed: false, engine: null, hasLevel: false, levels: 0, baseTarget: 0,
                moved: false, skipUntil: 0, brokenTimeline: false, firstBuffered: 0, soft: false,
                mediaRange: mediaRange, recover: recover, fail: fail,
                play: function () {
                    // Allow another eight seconds for the first segment after a cold manifest.
                    if (!ticket.moved) { lastMove = Math.max(lastMove, now() - 7500); }
                    beginPlay(ticket);
                }
            };
            var address;
            try { address = source(preferTS); } catch (ignored) { fail(); return; }
            if (!address || document.hidden) { fail(); return; }
            var playlist = /\.m3u8$/i.test(address);
            flowing = false;
            stable = decodedAt = bufferedSince = lastAppend = lastEdge = startupBytes = 0;
            lastFrames = null;
            lastMove = now();
            lastPosition = 0;
            video.hidden = false;
            video.onplaying = function () {
                if (ticket.closed) { return; }
                // webOS can signal playing before a single frame has been
                // rendered. Confirm progress in watch() before reporting it.
                if (!decodedAt) { decodedAt = now(); }
                lastPosition = video.currentTime;
            };
            video.onwaiting = function () {
                // Debounce in watch(). Repeated events must not extend a stall.
                if (!ticket.closed) { stable = 0; }
            };
            video.onended = function () { if (!ticket.closed) { recover('ended'); } };
            video.onerror = function () {
                if (ticket.closed || !video.error) { return; }
                if (attempt.engine) { recover('native'); }
                else if (video.error.code === 2) { recover('network'); }
                else { fail(video.error.code === 3 ? 'playback_decoding_failed' : 'playback_failed'); }
            };
            change(started || retries ? 'reconnecting' : 'loading');
            function tune(attachHls) {
                if (ticket.closed || pending) { return; }
                try {
                    if (attachHls && window.Hls.isSupported()) {
                        attachHls(video, address, ticket, budget);
                    } else {
                        format = playlist ? 'HLS · LG' : 'TS';
                        video.src = address;
                        beginPlay(ticket);
                    }
                } catch (error) {
                    if (attachHls) { recover('native'); } else { fail(); }
                }
            }
            if (playlist && !fallback && window.MediaSource) {
                format = 'HLS';
                loadHls().then(function (attachHls) {
                    if (ticket.closed) { return; }
                    if (allowed()) { tune(attachHls); } else { fail(); }
                });
            } else { tune(null); }
        }

        function stuckDecoder(ready) {
            // A slow download may leave the clock stopped long before any
            // replacement video arrives. Start the decoder timer only once
            // there is playable data. After an underflow, webOS can still
            // be refilling a growing queue for several seconds.
            var time = now();
            if (!decodedAt || time < attempt.skipUntil || video.paused || video.ended ||
                    !ready || ready.ahead < 3 ||
                    (ready.ahead < 12 && lastAppend && time - lastAppend < 4000)) {
                bufferedSince = 0;
                return false;
            }
            var frames = video.webkitDecodedFrameCount;
            if (!bufferedSince || (typeof frames === 'number' && frames !== lastFrames)) {
                bufferedSince = time;
                lastFrames = frames;
            }
            return time - bufferedSince >= 4000 && time - decodedAt >= 4000;
        }

        function watch() {
            if (closed) { return; }
            if (document.hidden) { stop(); return; }
            var time = now();
            var current = video.currentTime;
            if (refillUntil) {
                var buffered = mediaRange();
                var minimum = Math.max(2, Math.min(6, attempt.baseTarget / 5));
                if (video.paused && !video.error && !video.ended && time < refillUntil &&
                        (!buffered || buffered.ahead < minimum)) { return; }
                refillUntil = 0;
                if (video.paused && !video.error && !video.ended) {
                    beginPlay(attempt);
                    return;
                }
            }
            if (decodedAt && video.readyState >= 2 && !video.paused && !video.seeking && !video.ended &&
                    current > lastPosition + 0.02) {
                attempt.moved = started = true;
                if (current - lastPosition < 2 && time >= attempt.skipUntil) { flowing = true; }
                lastPosition = current;
                lastMove = time;
                decodedAt = time;
                bufferedSince = 0;
                if (!pending) {
                    if (!stable) { stable = time; }
                    if (time - stable >= 20000) { retries = 0; }
                }
                change('playing');
                return;
            }
            if (current < lastPosition) { lastPosition = current; }
            if (time - lastMove < 1400) { return; }
            stable = 0;
            interrupt();
            if (phase === 'playing') {
                change(pending ? 'reconnecting' : 'loading');
                // A few packets can trigger a false restart on a slow link.
                // Refill only after a real underflow, never at tune-in.
                var tail = mediaRange();
                if (attempt.engine && attempt.engine.config.progressive && attempt.moved && !pending && !video.paused &&
                        !video.ended && !video.error && !video.seeking && video.readyState < 3 &&
                        time >= attempt.skipUntil && tail && tail.ahead < 2 && !attempt.brokenTimeline) {
                    refillUntil = time + 8000;
                    video.pause();
                    return;
                }
            }
            if (pending) { return; }
            var ready = mediaRange();
            if (ready && ready.end > lastEdge + 0.1) {
                lastEdge = ready.end;
                lastAppend = time;
            }
            if (!attempt.firstBuffered && attempt.engine && attempt.hasLevel) {
                var active = attempt.engine.inFlightFragments.main;
                var stats = active && active.frag && active.frag.stats;
                if (stats && stats.total > 0 && stats.loaded >= stats.total / 2 && stats.loaded > startupBytes) {
                    startupBytes = stats.loaded;
                    lastAppend = time;
                }
            }
            if (stuckDecoder(ready)) {
                recover('decoder');
                return;
            }
            // The first complete segment can arrive just before the startup
            // timeout, especially on slower links. Allow time for first paint.
            if (!attempt.moved && attempt.firstBuffered && time - attempt.firstBuffered < 6500) { return; }
            if (bufferedSince && time - lastMove < 22000) { return; }
            // Restart the timeline only after playback has actually stopped.
            // Retrying the same loader here can leave the decoder waiting on
            // a timestamp which will never occur in the replacement window.
            if (attempt.brokenTimeline && attempt.moved && !video.seeking && time >= attempt.skipUntil) {
                recover('timeline');
                return;
            }
            var timeout = 15500;
            if (attempt.moved && attempt.engine) {
                timeout = Math.max(10000, Math.min(22000, attempt.baseTarget * 1200));
            }
            // A partial segment may already be decoding at the deadline.
            // Allow up to eight extra seconds only while new video arrives.
            if (lastAppend && time - lastAppend < 3500 && time - lastMove < timeout + 8000) { return; }
            if (time - lastMove >= timeout) { recover('stall'); }
        }
        return {
            start: function () { monitor = setInterval(watch, 500); attach(); },
            stop: stop, info: info, jump: jump
        };
    }
    return { create: create };
}());
