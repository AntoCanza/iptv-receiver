/* Single LG media element. A move between preview and full screen changes only
 * presentation. No player cloning, URL regeneration or second load on expand. */
window.receiverPlayer = (function (ui, provider) {
    'use strict';
    var video = ui.byId('screen');
    var note = ui.byId('playback');
    var channel = null;
    var directChannels = new WeakSet();
    var state = 'idle';
    var generation = 0;
    var timer;
    var failure;
    var currentTitle, titleSource;
    var hideTimer, seekTimer;
    var sessionLive, metricsTimer, jumpButton, fields;
    var transport = ui.byId('transport');

    function full() { return document.body.classList.contains('full'); }

    function shrink() {
        closeStats();
        document.body.classList.remove('full');
    }

    function message() {
        note.hidden = state !== 'loading' && state !== 'failed' && state !== 'reconnecting';
        note.classList.toggle('live-note', state !== 'failed' && !!(channel || (currentTitle && currentTitle.started)));
        note.textContent = state === 'loading' ? ui.t('player_buffering') :
            state === 'reconnecting' ? ui.t('player_reconnecting') :
            state === 'failed' ? ui.t(failure) + ' ' + ui.t('retry_play') : '';
    }

    function release() {
        generation += 1;
        if (sessionLive) { sessionLive.stop(); sessionLive = null; }
        closeStats();
        clearInterval(timer);
        clearTimeout(seekTimer);
        video.onloadedmetadata = video.ontimeupdate = video.onpause = null;
        video.onerror = video.onplay = video.onseeking = video.onseeked = video.onended = null;
        if (titleSource || video.hasAttribute('src')) {
            video.pause();
            if (titleSource) {
                titleSource.onerror = null;
                video.removeChild(titleSource);
                titleSource = null;
            }
            video.removeAttribute('src');
            video.load();
        }
        video.hidden = true;
        note.hidden = true;
        note.textContent = '';
    }

    function stop() {
        remember(false);
        currentTitle = null;
        document.body.classList.remove('full');
        release();
        channel = null;
        state = 'idle';
    }

    function startTitle(url, title) {
        currentTitle = title;
        var current = generation;

        function failed() {
            if (current !== generation) { return; }
            if (video.currentTime > 0 && !video.seeking) { remember(false); }
            title.started = false;
            failure = video.error && video.error.code === 3 ? 'playback_decoding_failed' : 'playback_failed';
            release();
            state = 'failed';
            message();
        }

        // LG can report "playing" while waiting for data. Some UHD files
        // keep filling for over 90 seconds before the clock moves.
        var position = title.resume || 0;
        var moved = performance.now(), received = moved, edge = 0;

        function loading() {
            if (state !== 'loading') {
                state = 'loading';
                message();
            }
        }

        function watch() {
            if (current !== generation || video.paused || video.ended) { return; }
            var now = performance.now();
            var ranges = video.buffered;
            var end = ranges.length ? ranges.end(ranges.length - 1) : 0;
            if (end > edge) { received = now; }
            edge = end;
            if (now - moved < 1500) { return; }
            loading();
            if (now - Math.max(received, moved) >= 45000) { failed(); return; }
            var ahead = end > 0 && ranges.start(ranges.length - 1) <= video.currentTime + 0.5 ?
                Math.floor(end - video.currentTime) : 0;
            ui.text(note, ui.t('player_buffering') + (ahead > 0 ? '   ·   ' +
                ui.t('live_buffer') + ' ' + ahead + ' s' : ''));
        }

        video.onerror = failed;
        video.onended = function () {
            if (current !== generation) { return; }
            remember(true);
            title.started = false;
            endTitle();
        };
        video.onloadedmetadata = function () {
            if (current !== generation) { return; }
            received = performance.now();
        };
        video.onplay = video.onseeking = video.onseeked = function () {
            if (current !== generation) { return; }
            moved = performance.now();
            position = video.currentTime;
        };
        video.onpause = function () {
            if (current !== generation || video.ended) { return; }
            state = 'paused';
            message();
            remember(false);
            showControls();
        };
        video.ontimeupdate = function () {
            if (current !== generation) { return; }
            var time = video.currentTime;
            // Both metadata and loaded data can precede the seekable range
            // on webOS 4. A seek made then silently restarts at zero.
            if (title.resume && !video.seeking && video.readyState >= 2 && (!titleSource || time > 0)) {
                if (!video.seekable.length && time < 3) { return; }
                var start = title.resume;
                title.resume = 0;
                // LG can resume at the preceding keyframe. Avoid a second
                // request when the native start position already took effect.
                if (time < start - 1 && (!titleSource || time < 1 || start - time > 10) &&
                        video.seekable.length && start < video.duration - 1) {
                    try { video.currentTime = start; return; } catch (ignored) {}
                }
            }
            if (!video.paused && !video.seeking && video.readyState >= 2 && time > position) {
                moved = performance.now();
                if (state !== 'playing') {
                    state = 'playing';
                    message();
                    showControls();
                }
                if (!title.started || Math.abs(time - title.last) > 10) {
                    title.started = true;
                    remember(false);
                }
            }
            position = time;
            if (!transport.hidden) { updateTime(); }
        };
        video.hidden = false;
        loading();
        timer = setInterval(watch, 1000);
        try {
            // Let LG start the network request at the saved position.
            var ext = (title.ep || title.detail).ext;
            if (title.resume > 0 && !title.retry && /^mp4$/i.test(ext) && video.canPlayType('video/mp4')) {
                var options = { option: { transmission: { playTime: { start: Math.round(title.resume * 1000) } } } };
                titleSource = document.createElement('source');
                titleSource.type = 'video/mp4;mediaOption=' + encodeURI(JSON.stringify(options));
                titleSource.src = url;
                titleSource.onerror = failed;
                video.appendChild(titleSource);
                video.load();
            } else { video.src = url; }
            var result = video.play();
            if (result && result.catch) { result.catch(failed); }
        } catch (ignored) { failed(); }
    }

    function choose(session, access, next, refresh) {
        // Authorize before touching the old preview. A rejected selection
        // leaves an already playing, permitted stream alone.
        // Remember successful TS recovery only while this catalogue entry
        // is in memory. A new list or account gets a fresh HLS attempt.
        function source(preferTS) {
            return provider.live(session.connection, session.account, access, next,
                preferTS || directChannels.has(next));
        }
        provider.check(session.account, access, next);
        if (channel && channel.id === next.id && state !== 'failed') {
            document.body.classList.add('full');
            return;
        }
        release();
        channel = next;
        var current = generation, recorded = false;
        sessionLive = window.receiverStream.create(video, source, function (nextState, reason) {
            if (generation !== current) { return; }
            state = nextState;
            if (state === 'failed') {
                directChannels.delete(next);
                failure = reason || 'playback_failed';
                closeStats();
                video.hidden = true;
                refresh();
            } else if (state === 'playing') {
                if (sessionLive.info().format === 'TS') { directChannels.add(next); }
                if (!recorded) {
                    recorded = true;
                    session.library.update(next, null, 0, 0, false);
                }
            }
            message();
        });
        sessionLive.start();
    }

    function closeStats() {
        clearInterval(metricsTimer);
        clearTimeout(hideTimer);
        transport.hidden = true;
        transport.textContent = '';
        fields = jumpButton = null;
    }

    function renderStats() {
        if (!sessionLive || !fields) { return; }
        var stats = sessionLive.info();
        function seconds(n) { return n === null ? '—' : n.toFixed(1) + ' s'; }
        var values = [stats.format + (stats.height ? ' · ' + stats.height + 'p' : '') +
            (stats.auto ? ' · Auto' : ''), seconds(stats.ahead), seconds(stats.delay),
            stats.gaps, stats.reconnects, stats.dropped === null ? '—' : stats.dropped];
        fields.forEach(function (field, i) { ui.text(field, values[i]); });
        jumpButton.hidden = !stats.canJump;
    }

    function jump() {
        if (sessionLive && full() && jumpButton && !jumpButton.hidden) { sessionLive.jump(); }
        closeStats();
    }

    function showStats() {
        closeStats();
        var top = ui.element(transport, 'div', 'metrics-head');
        ui.element(top, 'div', 'transport-name truncate', channel.title || ui.t('live_tv')).dir = 'auto';
        jumpButton = ui.element(top, 'button', 'action primary', 'OK   ' + ui.t('go_live'));
        jumpButton.onclick = jump;
        var row = ui.element(transport, 'div', 'metrics');
        fields = ['live_format','live_buffer','live_delay','live_stalls','live_retries','live_drops'].map(function (name) {
            var cell = ui.element(row, 'div', 'metric');
            ui.element(cell, 'div', 'metric-label truncate', ui.t(name));
            return ui.element(cell, 'strong', 'truncate');
        });
        renderStats();
        transport.hidden = false;
        metricsTimer = setInterval(renderStats, 1000);
        hideTimer = setTimeout(closeStats, 12000);
    }

    function remember(ended) {
        var title = currentTitle;
        if (!title || !title.started) { return; }
        title.last = video.currentTime;
        title.session.library.update(title.detail.item, title.ep, video.currentTime, video.duration, ended);
    }

    function updateTime() {
        var rec = currentTitle;
        var time = rec.target == null ? video.currentTime : rec.target;
        var second = Math.floor(time), duration = isFinite(video.duration) ? video.duration : Infinity;
        if (rec.second === second && rec.duration === duration) { return; }
        rec.second = second;
        rec.duration = duration;
        var percent = isFinite(duration) && duration > 0 ? time / duration : 0;
        rec.bar.value = Math.max(0, Math.min(percent, 1));
        rec.time.textContent = clock(second) + '  /  ' + clock(duration);
    }
    function clock(seconds) {
        if (!isFinite(seconds)) { return '–:––'; }
        seconds = Math.max(0, Math.floor(seconds || 0));
        var hours = Math.floor(seconds / 3600);
        return (hours ? hours + ':' : '') + ('0' + Math.floor(seconds / 60) % 60).slice(-2) +
            ':' + ('0' + seconds % 60).slice(-2);
    }
    function showControls() {
        clearTimeout(hideTimer);
        var rec = currentTitle;
        if (!rec.bar) {
            var title = rec.ep ? rec.ep.title : rec.detail.title;
            ui.element(transport, 'div', 'transport-name truncate', title).dir = 'auto';
            var line = ui.element(transport, 'div', 'timeline');
            rec.bar = ui.element(line, 'progress', 'seekbar');
            rec.time = ui.element(line, 'span');
            rec.keys = ui.element(transport, 'div', 'transport-keys');
        }
        updateTime();
        ui.text(rec.keys, '←  ' + ui.t('player_pip_back') + '      OK  ' +
            ui.t(video.paused ? 'play' : 'player_pause') + '      ' + ui.t('player_pip_forward') + '  →');
        transport.hidden = false;
        if (!video.paused) { hideTimer = setTimeout(function () { transport.hidden = true; }, 3500); }
    }
    function playTitle(session, access, detail, ep, resume, done, retry) {
        var url = provider.onDemand(session.connection, session.account, access, detail, ep);
        stop();
        document.body.classList.add('full');
        startTitle(url, { session: session, access: access, detail: detail, ep: ep, resume: resume,
            last: resume, done: done, retry: retry, started: false });
    }
    function endTitle() {
        var done = currentTitle.done;
        stop();
        done();
    }
    function key(code) {
        if (sessionLive && full() && state !== 'failed') {
            if (code === 13) {
                if (fields) { jump(); } else { showStats(); }
                return true;
            }
            if (fields && (code === 38 || code === 40)) { closeStats(); return true; }
        }
        var rec = currentTitle;
        if (!rec) { return false; }
        if (code === 461 || code === 27 || code === 413) { endTitle(); return true; }
        if (state === 'failed') {
            if (code === 13) {
                // Retry through the plain URL if the TV rejected the source options.
                playTitle(rec.session, rec.access, rec.detail, rec.ep, rec.last, rec.done, true);
            }
            return true;
        }
        if (code === 13 || code === 415 || code === 19) {
            if (code === 19 || (code === 13 && !video.paused)) { video.pause(); }
            else {
                var promise = video.play();
                if (promise && promise.catch) { promise.catch(function () {}); }
            }
        }
        if ([37,39,412,417].indexOf(code) !== -1 && video.seekable.length) {
            // The LG player can fetch the file again for every key repeat.
            // Show each step at once and request only the final position.
            rec.resume = 0;
            var from = rec.target == null ? video.currentTime : rec.target;
            var next = from + ((code === 37 || code === 412) ? -10 : 10);
            rec.target = Math.max(video.seekable.start(0),
                Math.min(video.seekable.end(video.seekable.length - 1), next));
            clearTimeout(seekTimer);
            seekTimer = setTimeout(function () {
                try { video.currentTime = rec.target; } catch (ignored) {}
                rec.target = null;
            }, 250);
        }
        showControls();
        return true;
    }

    return {
        title: playTitle, key: key, clock: clock,
        full: full, shrink: shrink, stop: stop, choose: choose,
        current: function () { return channel; }, failed: function () { return state === 'failed'; },
        stats: function () { return sessionLive && state !== 'failed' ? sessionLive.info() : null; }
    };
}(window.receiverUI, window.receiverProvider));
