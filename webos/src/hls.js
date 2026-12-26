/* Optional HLS playback for direct playlists and adaptive streams. Only the
 * first HLS tune loads the pinned local library. A missing or incompatible
 * library leaves playback to the TV. */
window.receiverHls = (function () {
    'use strict';
    var library;
    var forwardSeconds = 120;

    function load() {
        if (!library) {
            library = new Promise(function (resolve) {
                var script = document.createElement('script');
                script.src = 'hls.min.js';
                script.onload = function () { resolve(window.Hls); };
                script.onerror = function () { resolve(null); };
                document.head.appendChild(script);
            });
        }
        return library;
    }

    // Some redirects replace the entire sequence without an HLS discontinuity.
    // The pinned hls.js build has merged the playlist at LEVEL_UPDATED but has
    // not yet chosen the next fragment. A fresh continuity counter lets its
    // transmuxer derive a new timestamp origin without clearing the video.
    function joinWindow(previous, details, end) {
        var list = details.fragments;
        if (!end || details.PTSKnown || details.hasProgramDateTime || details.skippedSegments ||
                details.partList || details.fragmentHint || details.startCC !== details.endCC ||
                !list || list.length < 3 || !(details.targetduration > 0) ||
                !list.every(function (frag) {
                    return frag && !frag.initSegment && !frag.encrypted && typeof frag.addStart === 'function' &&
                        isFinite(frag.start) && frag.duration > 0;
                })) { return; }

        // Estimate how much of the new window is still ahead of the queue.
        // Avoid replaying an entire window if the server clock jumped forward.
        var target = details.targetduration;
        var ahead = Math.max(target, Math.min(2 * target, previous.edge - end + (previous.age || 0)));
        var next = list.length - 1;
        for (var i = next - 1; i >= 0; i--) {
            if (Math.abs(details.edge - list[i].start - ahead) < Math.abs(details.edge - list[next].start - ahead)) {
                next = i;
            }
        }
        // A 20 ms overlap absorbs rounding at the audio/video buffer edge.
        // Preserve the provider's segment numbers, durations and addresses.
        var delta = end - list[next].start - 0.02;
        var counter = previous.endCC + 1;
        if (!isFinite(delta) || !isFinite(counter) || !isFinite(ahead)) { return; }
        list.forEach(function (frag) {
            frag.cc = counter;
            frag.addStart(delta);
        });
        details.startCC = details.endCC = counter;
        details.alignedSliding = true;
    }

    function options(playlist) {
        return {
            debug: false, enableWorker: true, lowLatencyMode: false,
            enableInterstitialPlayback: false, interstitialsController: undefined,
            contentSteeringController: undefined, enableWebVTT: false, enableCEA708Captions: false,
            liveSyncDurationCount: 3, liveSyncOnStallIncrease: 1,
            liveSyncMode: 'buffered', maxLiveSyncPlaybackRate: 1,
            // webOS can stall with ~0.3 s of unplayable tail. Avoid nudging
            // into this tail while the next video packets are still arriving.
            maxBufferHole: 0.75,
            // hls.js takes the larger of its byte and time targets. Convert
            // bytes to seconds ourselves, including when BANDWIDTH is absent.
            maxBufferSize: 0, maxBufferLength: 12, maxMaxBufferLength: forwardSeconds,
            backBufferLength: 8, maxStarvationDelay: 2, maxLoadingDelay: 2,
            startLevel: 0, capLevelOnFPSDrop: true, abrBandWidthFactor: 0.82,
            abrBandWidthUpFactor: 0.65, liveMaxUnchangedPlaylistRefresh: 5,
            // Segment and playlist retries use the library's in-place recovery.
            // Avoid retrying the initial manifest before checking native playback.
            // Some live channels only publish their first playlist once a
            // 10-12 second segment has been produced on demand.
            manifestLoadPolicy: { default: { maxTimeToFirstByteMs: 14000, maxLoadTimeMs: 15000,
                timeoutRetry: null, errorRetry: null } },
            xhrSetup: function (xhr, address, context) {
                var mediaList = context && context.type === 'level' && address === playlist.redirect;
                var target = new URL(mediaList ? playlist.next : address);
                if (target.protocol !== 'http:' || target.username || target.password) {
                    throw new Error('Invalid media request');
                }
                if (context && context.type === 'manifest') {
                    // Some live entries redirect to a finite video. Stop
                    // reading it as text as soon as both signatures match.
                    xhr.addEventListener('progress', function () {
                        if (xhr.readyState === 3 && xhr.status === 200 &&
                                Number(xhr.getResponseHeader('Content-Length')) > 0 &&
                                /^video\/mp4\b/i.test(xhr.getResponseHeader('Content-Type') || '') &&
                                xhr.responseText.slice(4, 8) === 'ftyp') {
                            playlist.file();
                        }
                    });
                }
                if (mediaList) {
                    // A redirected playlist can start returning 509 while the
                    // buffered segments still play. Use the normal HLS retry
                    // to renew the location, then stay on the working server.
                    if (target.href !== address) { xhr.open('GET', target.href, true); }
                    xhr.addEventListener('loadend', function () {
                        if (xhr.status === 509) { playlist.next = playlist.entry; }
                        else if (xhr.status === 200 && xhr.responseURL) { playlist.next = xhr.responseURL; }
                    });
                }
                xhr.withCredentials = false;
            }
        };
    }

    // A fresh attempt owns each MediaSource. Only the byte budget survives a retry.
    function attach(video, address, attempt, budget) {
        var Hls = window.Hls;
        var playlist = { entry: address, redirect: null, next: null };
        var previousWindow = null, oldEdge = 0;
        var measured = Object.create(null), activeLevel = -1;
        var hls = new Hls(options(playlist));
        attempt.engine = hls;

        function on(event, handler) {
            hls.on(event, function (_, data) {
                if (!attempt.closed) { handler(data); }
            });
        }
        playlist.file = function () {
            if (!attempt.closed) { attempt.fail('live_file'); }
        };

        function sizeQueue() {
            var level = hls.levels[activeLevel];
            var details = level && level.details;
            if (!details) { return; }
            var rate = Math.max(level.maxBitrate || 0, measured[activeLevel] || 0);
            // Allow for the final whole segment fetched near the threshold.
            // No pre-roll, seek or change in live latency is required.
            var seconds = rate > 0 ? 8 * budget.bytes / rate - details.targetduration / 2 : 30;
            hls.config.maxBufferLength = Math.max(5, Math.min(
                forwardSeconds, seconds, details.totalduration || forwardSeconds));
        }

        on(Hls.Events.MANIFEST_PARSED, function (data) {
            attempt.levels = data.levels.length;
            // A direct media playlist has details at manifest parse time.
            // Its redirect can expire mid-stream. A master playlist, even
            // one with a single variant, must keep its own rendition URLs.
            var level = attempt.levels === 1 && data.levels[0];
            if (level && level.details && level.details.live) {
                if (level.uri && level.uri !== address) { playlist.redirect = playlist.next = level.uri; }
                // Change the fragment loader only. Manifest, key and
                // playlist requests still use the XHR policy above.
                if (window.fetch && window.ReadableStream &&
                        window.Response && 'body' in window.Response.prototype) {
                    hls.config.progressive = true;
                }
            }
            attempt.play();
        });
        on(Hls.Events.LEVEL_UPDATED, function (data) {
            var details = data.details;
            attempt.hasLevel = true;
            activeLevel = data.level;
            sizeQueue();
            if (!details.live) { return; }
            if (playlist.redirect) {
                if (previousWindow && (details.endSN < previousWindow.startSN ||
                        details.startSN > previousWindow.endSN + 1)) {
                    var ready = attempt.mediaRange();
                    oldEdge = ready ? ready.end : video.currentTime;
                    attempt.brokenTimeline = true;
                    if (ready && attempt.moved && !video.seeking && performance.now() >= attempt.skipUntil) {
                        joinWindow(previousWindow, details, ready.end);
                    }
                }
                previousWindow = details;
            }
            var margin = Math.max(5, 3 * details.targetduration, details.holdBack || 0);
            if (margin !== attempt.baseTarget) {
                // When a long enough window is available, begin one
                // segment earlier. Keep one segment clear of expiry and
                // leave Go live at the normal three-segment position.
                var extra = Math.min(45, 4 * details.targetduration);
                var room = details.totalduration - details.targetduration;
                var reserve = !attempt.baseTarget && room >= extra ? Math.max(margin, extra) : margin;
                attempt.baseTarget = margin;
                hls.targetLatency = reserve;
            }
        });
        // A full first segment establishes timestamps on webOS 4.
        // The engine can request the second segment before our
        // FRAG_BUFFERED listener runs, so arm the reader at FRAG_LOADED.
        function enableReader(_, data) {
            if (attempt.closed || !data.frag || data.frag.type !== 'main' ||
                    typeof data.frag.sn !== 'number' || data.part) { return; }
            hls.off(Hls.Events.FRAG_LOADED, enableReader);
            if (hls.config.progressive) {
                var firstRate = 8 * data.frag.stats.loaded / data.frag.duration;
                hls.config.fLoader = window.receiverFragment(function () {
                    return measured[activeLevel] || firstRate;
                });
            }
        }
        hls.on(Hls.Events.FRAG_LOADED, enableReader);
        on(Hls.Events.FRAG_BUFFERED, function (data) {
            attempt.soft = false;
            var frag = data.frag;
            if (frag && frag.type === 'main' && typeof frag.sn === 'number' && !data.part &&
                    frag.duration > 0 && frag.stats.loaded > 0) {
                if (!attempt.firstBuffered) { attempt.firstBuffered = performance.now(); }
                // Track the media bitrate per rendition. Transfer speed
                // includes network bursts and would undersize the queue.
                var rate = 8 * frag.stats.loaded / frag.duration;
                var prior = measured[frag.level];
                measured[frag.level] = prior ? 0.75 * prior + 0.25 * rate : rate;
                if (frag.level === activeLevel) { sizeQueue(); }
            }
            if (attempt.brokenTimeline) {
                var ready = attempt.mediaRange();
                if (ready && ready.end > oldEdge + 0.5) { attempt.brokenTimeline = false; }
            }
        });
        on(Hls.Events.ERROR, function (data) {
            if (data.details === Hls.ErrorDetails.BUFFER_FULL_ERROR) {
                // Keep the smaller budget across retries for this channel.
                budget.bytes = Math.max(16 * 1024 * 1024, budget.bytes * 0.75);
                sizeQueue();
            }
            // webOS may reject the very first append. hls.js can
            // request a reset without marking the error fatal. Trying
            // the same MediaSource on every startup timeout repeats
            // that failure. Give the same URL to the native player.
            if (!attempt.moved && data.details === Hls.ErrorDetails.MEDIA_SOURCE_REQUIRES_RESET) {
                attempt.recover('reset');
                return;
            }
            if (!data.fatal) { return; }
            var code = data.response && data.response.code;
            if (code >= 400 && code < 500 && [404, 408, 410, 429].indexOf(code) < 0) {
                attempt.fail();
            } else if (data.type === Hls.ErrorTypes.NETWORK_ERROR) {
                // Native HLS may work when the server does not allow XHR.
                var noAccess = data.details === Hls.ErrorDetails.MANIFEST_LOAD_ERROR && !code;
                attempt.recover(!attempt.moved && noAccess ? 'native' : 'network');
            } else if (data.type === Hls.ErrorTypes.KEY_SYSTEM_ERROR) { attempt.fail(); }
            else { attempt.recover('native'); }
        });
        hls.loadSource(address);
        hls.attachMedia(video);
    }

    return { load: load, attach: attach };
}());
