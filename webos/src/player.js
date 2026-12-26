/* Single LG media element. A move between preview and full screen changes only
 * presentation. No player cloning, URL regeneration or second load on expand. */
window.receiverPlayer = (function (ui, provider) {
    'use strict';
    var video = ui.byId('screen');
    var note = ui.byId('playback');
    var channel = null;
    var state = 'idle';
    var generation = 0;
    var timer;
    var failure;
    var currentTitle;
    var hideTimer;
    var sessionLive, metricsTimer, jumpButton, fields;
    var transport = ui.byId('transport');

    function full() { return document.body.classList.contains('full'); }

    function shrink() {
        closeStats();
        document.body.classList.remove('full');
    }

    function message() {
        note.hidden = state !== 'loading' && state !== 'failed' && state !== 'reconnecting';
        note.classList.toggle('live-note', !!channel && state !== 'failed');
        note.textContent = state === 'loading' ? ui.t('player_buffering') :
            state === 'reconnecting' ? ui.t('player_reconnecting') :
            state === 'failed' ? ui.t(failure) + ' ' + ui.t('retry_play') : '';
    }

    function release() {
        generation += 1;
        if (sessionLive) { sessionLive.stop(); sessionLive = null; }
        closeStats();
        clearTimeout(timer);
        video.onloadedmetadata = video.ontimeupdate = video.onpause = null;
        video.onerror = video.onwaiting = video.onplaying = video.onended = null;
        if (video.hasAttribute('src')) {
            video.pause();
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
            remember(false);
            title.started = false;
            release();
            state = 'failed';
            failure = 'playback_failed';
            message();
        }

        function loading() {
            if (current !== generation) { return; }
            clearTimeout(timer);
            timer = setTimeout(failed, 25000);
            state = 'loading';
            message();
        }

        video.onerror = failed;
        video.onended = function () {
            if (current !== generation) { return; }
            remember(true);
            title.started = false;
            endTitle();
        };
        video.onloadedmetadata = function () {
            if (current !== generation || !title.resume) { return; }
            if (!isFinite(video.duration) || title.resume < video.duration - 1) {
                try { video.currentTime = title.resume; } catch (ignored) {}
            }
        };
        video.onpause = function () {
            if (current === generation && title.started) { remember(false); showControls(); }
        };
        video.ontimeupdate = function () {
            if (!title.started || current !== generation) { return; }
            if (Math.abs(video.currentTime - title.last) > 10) { remember(false); }
            if (!transport.hidden) { updateTime(); }
        };
        video.onwaiting = loading;
        video.onplaying = function () {
            if (current !== generation) { return; }
            clearTimeout(timer);
            state = 'playing';
            message();
            showControls();
            if (!title.started) {
                title.started = true;
                remember(false);
            }
        };
        video.hidden = false;
        loading();
        try {
            video.src = url;
            var result = video.play();
            if (result && result.catch) { result.catch(failed); }
        } catch (ignored) { failed(); }
    }

    function choose(session, access, next, refresh) {
        // Authorize before touching the old preview. A rejected selection
        // leaves an already playing, permitted stream alone.
        function source() { return provider.live(session.connection, session.account, access, next); }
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
                failure = reason || 'playback_failed';
                closeStats();
                video.hidden = true;
                refresh();
            } else if (state === 'playing' && !recorded) {
                recorded = true;
                session.library.update(next, null, 0, 0, false);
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
        var second = Math.floor(video.currentTime), duration = isFinite(video.duration) ? video.duration : Infinity;
        if (rec.second === second && rec.duration === duration) { return; }
        rec.second = second;
        rec.duration = duration;
        var percent = isFinite(duration) && duration > 0 ? video.currentTime / duration : 0;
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
    function playTitle(session, access, detail, ep, resume, done) {
        var url = provider.onDemand(session.connection, session.account, access, detail, ep);
        stop();
        document.body.classList.add('full');
        startTitle(url, { session: session, access: access, detail: detail, ep: ep, resume: resume,
            last: resume, done: done, started: false });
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
                playTitle(rec.session, rec.access, rec.detail, rec.ep, rec.last, rec.done);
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
            var next = video.currentTime + ((code === 37 || code === 412) ? -10 : 10);
            try {
                video.currentTime = Math.max(video.seekable.start(0),
                    Math.min(video.seekable.end(video.seekable.length - 1), next));
            } catch (ignored) {}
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
