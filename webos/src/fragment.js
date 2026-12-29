/* Feed large transport-stream segments to hls.js while they arrive. webOS
 * 4 exposes a streaming Fetch reader without AbortController, so the stock
 * Fetch loader is unavailable here. Keep normal XHR for all other requests. */
window.receiverFragment = function (estimateBitrate, mediaRange) {
    'use strict';
    var retrySequence;
    return function FragmentLoader(config) {
        var loader = new config.loader(config);
        var original = loader.load;
        loader.load = function (context, limits, callbacks) {
            var frag = context.frag;
            // A sliding playlist can expire a timed-out segment. Keep
            // streaming if hls.js has already moved on to its successor.
            var replay = frag && frag.sn === retrySequence;
            retrySequence = undefined;
            if (!callbacks.onProgress || !frag || frag.type !== 'main' || typeof frag.sn !== 'number' ||
                    replay ||
                    frag.encrypted || frag.initSegment || context.part || context.rangeStart || context.rangeEnd ||
                    context.responseType !== 'arraybuffer') {
                return original.call(loader, context, limits, callbacks);
            }
            var url = new URL(context.url);
            if (url.protocol !== 'http:' || url.username || url.password) {
                callbacks.onError({ code: 0, text: 'Invalid media request' }, context, null, loader.stats);
                return;
            }
            var stats = loader.stats, ended = false, response, reader, timer;
            var lastProgress = 0, watermark = 0, appended = false;
            var idleLimit = Math.max(8000, Math.min(15000, frag.duration * 1000 || 10000));
            var options = { method: 'GET', mode: 'cors', credentials: 'omit', headers: context.headers };
            var controller = window.AbortController && new window.AbortController();
            if (controller) { options.signal = controller.signal; }
            // Small batches feed a nearly empty decoder sooner. With ample
            // headroom, reduce worker messages and SourceBuffer appends.
            var ready = mediaRange();
            var seconds = !ready || ready.ahead < 6 ? 0.25 : ready.ahead < 20 ? 0.5 : 1.5;
            // The first batch must also carry the track headers and a keyframe.
            var packets = Math.ceil(estimateBitrate() * seconds / (8 * 188)) || 2048;
            var size = 188 * Math.max(256, Math.min(4096, packets)), chunk, offset = 0;
            loader.context = context;
            stats.loading.start = performance.now();

            function cancel(aborted) {
                if (ended) { return; }
                ended = true;
                stats.aborted = !!aborted;
                clearTimeout(timer);
                if (controller) { controller.abort(); }
                if (reader) { reader.cancel().catch(function () {}); }
                chunk = null;
            }
            function timeout() {
                if (ended) { return; }
                if (appended) {
                    // Replay a partially appended segment in a single batch.
                    // Overwriting its beginning piecemeal can leave transient
                    // holes around the playhead and trigger an unwanted seek.
                    retrySequence = frag.sn;
                }
                cancel();
                callbacks.onTimeout(stats, context, response || null);
            }
            // A server can deliver headers and a few packets, then go silent
            // even as playlist updates succeed. Retry that fragment through
            // hls.js while the previous segments are still playable. A long
            // transfer that keeps progressing retains the normal total deadline.
            function checkProgress() {
                if (ended) { return; }
                var until = Math.min(stats.loading.start + policy.maxLoadTimeMs,
                    lastProgress + (appended ? idleLimit : 5000));
                var remaining = until - performance.now();
                if (remaining <= 0) { timeout(); }
                else { timer = setTimeout(checkProgress, remaining); }
            }
            function error() {
                if (ended) { return; }
                var code = response && !response.ok ? response.status : 0;
                // Retry a failed read as one complete segment. A transient
                // network failure must not disable progressive loading for
                // the rest of the channel.
                if (!code || appended) { retrySequence = frag.sn; }
                cancel();
                callbacks.onError({ code: code, text: 'Segment unavailable' }, context, response || null, stats);
            }
            loader.abort = function () {
                if (ended) { return; }
                cancel(true);
                if (callbacks.onAbort) { callbacks.onAbort(stats, context, response || null); }
            };
            loader.destroy = function () { cancel(true); };
            loader.getResponseHeader = function (name) { return response ? response.headers.get(name) : null; };

            function flush() {
                if (ended || !offset) { return; }
                var data = offset === size ? chunk.buffer : chunk.buffer.slice(0, offset);
                chunk = null;
                offset = 0;
                appended = true;
                callbacks.onProgress(stats, context, data, response);
            }
            function read() {
                if (ended) { return; }
                reader.read().then(function (part) {
                    if (ended) { return; }
                    if (part.done) {
                        if (!stats.loaded) { error(); return; }
                        flush();
                        if (ended) { return; }
                        clearTimeout(timer);
                        ended = true;
                        stats.loading.end = performance.now();
                        stats.total = stats.loaded;
                        callbacks.onSuccess({ url: response.url, code: response.status, data: new ArrayBuffer(0) },
                            stats, context, response);
                        return;
                    }
                    var bytes = part.value;
                    for (var i = 0; i < bytes.length && !ended;) {
                        if (!chunk) { chunk = new Uint8Array(size); }
                        var len = Math.min(size - offset, bytes.length - i);
                        chunk.set(bytes.subarray(i, i + len), offset);
                        stats.loaded += len;
                        offset += len;
                        i += len;
                        if (offset === size) { flush(); }
                    }
                    if (stats.loaded - watermark >= Math.min(size, 64 * 1024)) {
                        watermark = stats.loaded;
                        lastProgress = performance.now();
                    }
                    read();
                }).catch(error);
            }
            var policy = limits.loadPolicy;
            timer = setTimeout(timeout, Math.min(policy.maxTimeToFirstByteMs || Infinity, policy.maxLoadTimeMs));
            window.fetch(url.href, options).then(function (result) {
                if (ended) {
                    if (result.body) { result.body.cancel().catch(function () {}); }
                    return;
                }
                // A TV without AbortController can finish opening a cancelled
                // request. The branch above discards its body before the first read.
                response = result;
                if (result.ok && (!result.body || !result.body.getReader)) {
                    config.fLoader = undefined;
                    error();
                    return;
                }
                if (result.body) { reader = result.body.getReader(); }
                if (!result.ok) { error(); return; }
                lastProgress = stats.loading.first = performance.now();
                stats.total = Number(result.headers.get('Content-Length')) || 0;
                clearTimeout(timer);
                checkProgress();
                read();
            }).catch(error);
        };
        return loader;
    };
};
