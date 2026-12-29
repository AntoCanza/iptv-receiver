/* Narrow port of the Android Xtream and ParentalCatalogRepository contracts.
 * Values from the provider never become markup, log messages or stored URLs.
 */
window.receiverProvider = (function () {
    'use strict';
    var activeRequest;
    var byteLimit = 20 * 1024 * 1024;

    function failure(name) {
        var error = new Error(name);
        error.reason = name;
        return error;
    }

    function scalar(input) {
        return typeof input === 'string' || typeof input === 'number' ? String(input).trim() : '';
    }

    function number(value, zeroAllowed) {
        var raw = scalar(value);
        return /^\d{1,15}$/.test(raw) && (zeroAllowed || +raw > 0) ? +raw : null;
    }

    function encode(value) {
        try {
            return encodeURIComponent(value).replace(/[!'()*]/g, function (ch) {
                return '%' + ch.charCodeAt(0).toString(16).toUpperCase();
            });
        } catch (ignored) { throw failure('err_credentials_required'); }
    }

    function address(value) {
        var raw = scalar(value);
        if (!/^http:\/\/[^/]/i.test(raw) || /[\s\\?#@\x00-\x1f]/.test(raw) ||
                /\/(?:player_api\.php|get\.php|xmltv\.php|live|movie|series|timeshift)(?:\/|$)/i.test(raw) ||
                /(?:^|\/)\.{1,2}(?:\/|$)|%2e|%2f|%5c|\.m3u8?$/i.test(raw)) {
            throw failure('http_address');
        }
        try {
            var url = new URL(raw);
            if (url.protocol !== 'http:' || !url.hostname || url.username || url.password ||
                    url.search || url.hash || url.port === '0') { throw failure('http_address'); }
            return url.origin + url.pathname.replace(/\/+$/, '');
        } catch (ignored) { throw failure('http_address'); }
    }

    function connection(data) {
        var server = address(data.server);
        var user = data.user;
        var password = data.password;
        if (typeof user !== 'string' || !user.trim() || typeof password !== 'string' ||
                !password.length || /[\x00-\x1f]/.test(user + password) ||
                /^\.{1,2}$/.test(user) || /^\.{1,2}$/.test(password)) {
            throw failure('err_credentials_required');
        }
        return { label: label(data.label).slice(0, 60), server: server, user: user, password: password };
    }

    function api(data, action, id) {
        var c = connection(data);
        var url = c.server + '/player_api.php?username=' + encode(c.user) +
            '&password=' + encode(c.password);
        if (!action) { return url; }
        if (/^get_(live|vod|series)_categories$/.test(action)) { return url + '&action=' + action; }
        if (/^get_(live_streams|vod_streams|series)$/.test(action)) {
            return url + '&action=' + action + (id === null ? '' : '&category_id=' + encode(scalar(id)));
        }
        var key = action === 'get_vod_info' ? 'vod_id' : action === 'get_series_info' ? 'series_id' :
            action === 'get_simple_data_table' ? 'stream_id' : '';
        if (key && /^\d+$/.test(id)) { return url + '&action=' + action + '&' + key + '=' + id; }
        throw failure('err_access_denied');
    }

    function assertActive(account) {
        if (!account || !account.active) { throw failure('err_inactive_account'); }
        if (account.expires && account.expires <= Math.floor(Date.now() / 1000)) {
            throw failure('err_expired_account');
        }
    }

    function account(json) {
        var u = json && json.user_info;
        if (!u || typeof u !== 'object') { throw failure('err_login_failed'); }
        if (scalar(u.auth) !== '1') { throw failure('err_authentication_failed'); }
        var allowed = Array.isArray(u.allowed_output_formats) ? u.allowed_output_formats : [];
        var result = {
            active: scalar(u.status).toLowerCase() === 'active',
            expires: number(u.exp_date),
            trial: scalar(u.is_trial) === '1',
            activeConnections: number(u.active_cons, true),
            limit: number(u.max_connections),
            formats: allowed.map(function (f) { return scalar(f).toLowerCase(); })
                .filter(function (f) { return f === 'm3u8' || f === 'ts'; })
        };
        assertActive(result);
        return result;
    }

    function flagged(value) {
        return value === true || /^(?:true|1|yes)$/i.test(scalar(value));
    }

    // Chromium 53 has no lookbehind or Unicode property escapes.
    function adult(text) {
        return /(^|[^a-z0-9])(xxx|adult(?:s|os?|i|es)?|porn(?:o|ography)?|erotic(?:a|o|i)?|erotico|hentai)(?=$|[^a-z0-9])|18\s*\+|\+\s*18|vietat[oi]\s+ai\s+minori/i.test(text);
    }

    function label(value) {
        return scalar(value).replace(/[\x00-\x1f\u202a-\u202e\u2066-\u2069]/g, ' ').slice(0, 240);
    }

    function text(value, limit) {
        var result = scalar(value);
        return /^(null|undefined|n\/a|-)$/i.test(result) ? '' :
            result.replace(/[\x00-\x1f\u202a-\u202e\u2066-\u2069]/g, ' ').slice(0, limit || 280);
    }

    function extension(value) {
        var ext = scalar(value);
        return /^[a-z0-9]{1,8}$/i.test(ext) ? ext : '';
    }

    // Only artwork can leave the provider origin. Never forward a credential,
    // a supplied stream address, userinfo, query string or a local scheme.
    function artwork(value, data) {
        if (Array.isArray(value)) { value = value[0]; }
        var raw = text(value, 2048);
        if (!raw || !/^https?:\/\//i.test(raw)) { return ''; }
        try {
            var url = new URL(raw);
            if (url.username || url.password || url.search || url.hash ||
                    /\/(?:movie|series|live|timeshift)\/[^/]+\/[^/]+\/|\.php(?:\/|$)/i.test(url.pathname) ||
                    /\.(?:mp4|mkv|avi|m3u8?|ts|webm|mov|aac)$/i.test(url.pathname)) { return ''; }
            var host = url.hostname;
            if (/^(localhost$|0\.|127\.|10\.|169\.254\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.|\[)|\.local$/i.test(host) &&
                    host !== new URL(data.server).hostname) {
                return '';
            }
            var decoded = decodeURIComponent(url.host + url.pathname);
            if (decoded.indexOf(data.password) >= 0 || decoded.indexOf(data.user) >= 0) { return ''; }
            return 'http://' + url.host + url.pathname;
        } catch (ignored) { return ''; }
    }

    function metadata(source, data) {
        var year = text(source.year || source.releaseDate || source.releasedate || source.release_date).match(/\b(?:19|20)\d{2}\b/);
        var rating = parseFloat(scalar(source.rating).replace(',', '.'));
        if (!(rating > 0 && rating <= 10)) { rating = parseFloat(source.rating_5based) * 2; }
        return {
            year: year ? year[0] : '',
            rating: rating > 0 && rating <= 10 ? Math.round(rating * 10) / 10 : 0,
            genre: text(source.genre || source.genres),
            poster: artwork(source.cover || source.stream_icon || source.movie_image || source.cover_big, data),
            added: number(source.added || source.last_modified) || 0
        };
    }

    function policy(rows, kind, data) {
        if (!Array.isArray(rows)) { throw failure('err_access_denied'); }
        var index = Object.create(null);
        var all = [];
        rows.forEach(function (item) {
            if (!item) { return; }
            var id = scalar(item.category_id);
            if (!id) { return; }
            if (index[id]) { index[id].blocked = true; return; }
            var parent = scalar(item.parent_id);
            var category = {
                id: id, title: label(item.category_name),
                parent: !parent || parent === '0' || parent === id ? '' : parent,
                blocked: flagged(item.is_adult) || adult(scalar(item.category_name))
            };
            index[id] = category;
            all.push(category);
        });
        function permits(id) {
            var depth = 0;
            while (id) {
                if (++depth > 64 || !index[id] || index[id].blocked) { return false; }
                id = index[id].parent;
            }
            return depth > 0;
        }
        function allowed(item) {
            return !!(item && item.kind === kind && permits(item.category) && !item.blocked &&
                !adult(item.title) && /^\d+$/.test(item.id));
        }
        var permittedCategories = all.filter(function (c) { return permits(c.id); });
        function collector(category, query) {
            if (category !== null && !permits(category)) { throw failure('err_access_denied'); }
            var seen = Object.create(null);
            var result = [];
            function accept(row) {
                if (!row) { return; }
                var id = scalar(kind === 'series' ? row.series_id : row.stream_id);
                if (!/^\d+$/.test(id)) { return; }
                var member = scalar(row.category_id) || category;
                var denied = !permits(member) || flagged(row.is_adult) || adult(scalar(row.name)) ||
                    (Array.isArray(row.category_ids) && row.category_ids.some(function (c) { return !permits(scalar(c)); }));
                if (denied) {
                    if (seen[id]) { seen[id].blocked = true; }
                    seen[id] = { blocked: true };
                    return;
                }
                if (seen[id] || (category !== null && member !== category)) { return; }
                var title = label(row.name);
                var match = !query || (title + ' ' + text(row.genre) + ' ' + text(row.year || row.releaseDate))
                    .toLowerCase().indexOf(query) >= 0;
                if (!match) { return; }
                var item = metadata(row, data);
                item.id = id;
                item.title = title;
                item.kind = kind;
                item.category = member;
                if (kind === 'movie') { item.ext = extension(row.container_extension); }
                seen[id] = item;
                result.push(item);
            }
            return { accept: accept, finish: function () {
                return result.filter(allowed);
            } };
        }
        return { categories: permittedCategories, kind: kind, permits: permits,
            allowed: allowed, collector: collector };
    }

    function streamUrl(data, kind, id, ext) {
        var c = connection(data);
        return c.server + '/' + kind + '/' + encode(c.user) + '/' + encode(c.password) +
            '/' + id + '.' + ext;
    }

    function live(data, info, access, channel, preferTS) {
        check(info, access, channel);
        if (channel.kind !== 'live') { throw failure('err_access_denied'); }
        var useTS = info.formats.indexOf('m3u8') < 0 || (preferTS && info.formats.indexOf('ts') >= 0);
        return streamUrl(data, 'live', channel.id, useTS ? 'ts' : 'm3u8');
    }

    function cancel() {
        if (activeRequest) { activeRequest(); }
    }

    // A provider can return an entire film library as a single JSON array.
    // Decode one object at a time even when a UTF-8 character or an escape
    // straddles network chunks. Keep only the fields needed by visible cards.
    function rowDecoder(collector) {
        var pending = '', phase = 'start', depth = 0, quoted = false, escaped = false;
        function invalid() { throw failure('err_unsupported_response'); }
        return function (chunk, end) {
            var start = depth ? 0 : -1;
            for (var i = 0; i < chunk.length; i++) {
                var ch = chunk.charAt(i);
                if (!depth) {
                    if (/\s/.test(ch)) { continue; }
                    if (phase === 'start' && ch === '[') { phase = 'initial'; continue; }
                    if (phase === 'separator' && ch === ',') { phase = 'item'; continue; }
                    if ((phase === 'separator' || phase === 'initial') && ch === ']') { phase = 'done'; continue; }
                    if ((phase !== 'initial' && phase !== 'item') || ch !== '{') { invalid(); }
                    depth = 1;
                    start = i;
                    continue;
                }
                if (escaped) { escaped = false; continue; }
                if (quoted && ch === '\\') { escaped = true; continue; }
                if (ch === '"') { quoted = !quoted; continue; }
                if (quoted) { continue; }
                if (ch === '{' || ch === '[') { depth++; }
                if (ch === '}' || ch === ']') {
                    depth--;
                    if (!depth) {
                        var raw = pending + chunk.slice(start, i + 1);
                        var row;
                        try { row = JSON.parse(raw); } catch (ignored) { invalid(); }
                        collector.accept(row);
                        pending = '';
                        phase = 'separator';
                    }
                }
            }
            if (depth) { pending += chunk.slice(start); }
            if (pending.length > 1024 * 1024) { throw failure('err_too_large'); }
            if (end) {
                if (phase !== 'done' || depth) { invalid(); }
                return collector.finish();
            }
        };
    }

    function get(url, login, collector) {
        var consumeRows = collector ? rowDecoder(collector) : null;
        var limit = collector ? 128 * 1024 * 1024 : byteLimit;
        cancel();
        return new Promise(function (resolve, reject) {
            var stopped = false;
            var reader;
            var controller;
            var timer = setTimeout(function () { finish(failure('err_unreachable')); }, collector ? 90000 : 20000);

            function finish(error, result) {
                if (stopped) { return; }
                stopped = true;
                activeRequest = null;
                clearTimeout(timer);
                if (error) {
                    if (controller) { controller.abort(); }
                    if (reader) { reader.cancel().catch(function () {}); }
                    reject(error);
                } else { resolve(result); }
            }
            activeRequest = function () { finish(failure('cancelled')); };

            try {
                var options = {
                    method: 'GET', redirect: 'error', credentials: 'omit',
                    cache: 'no-store', mode: 'cors', referrerPolicy: 'no-referrer'
                };
                if (window.AbortController) {
                    controller = new window.AbortController();
                    options.signal = controller.signal;
                }
                var request = new Request(url, options);
                if (request.redirect !== 'error') { finish(failure('err_unsupported_response')); return; }
                window.fetch(request).then(function (response) {
                    if (stopped) {
                        if (response.body) { response.body.cancel().catch(function () {}); }
                        return;
                    }
                    if (response.redirected || response.type === 'opaqueredirect') {
                        throw failure('err_redirected');
                    }
                    if (response.status === 401 || response.status === 403) {
                        throw failure(login ? 'err_authentication_failed' : 'err_access_denied');
                    }
                    if (!response.ok) { throw failure('err_unavailable'); }
                    var length = Number(response.headers.get('Content-Length'));
                    if (length > limit) { throw failure('err_too_large'); }
                    if (!response.body || !response.body.getReader) {
                        throw failure('err_unsupported_response');
                    }
                    reader = response.body.getReader();
                    var decoder = new TextDecoder();
                    var parts = [];
                    var total = 0;
                    function consume(chunk) {
                        if (stopped) { return; }
                        if (chunk.done) {
                            if (consumeRows) { finish(null, consumeRows(decoder.decode(), true)); return; }
                            parts.push(decoder.decode());
                            try { finish(null, JSON.parse(parts.join(''))); }
                            catch (ignored) { finish(failure('err_unsupported_response')); }
                            return;
                        }
                        total += chunk.value.byteLength;
                        if (total > limit) { throw failure('err_too_large'); }
                        var piece = decoder.decode(chunk.value, { stream: true });
                        if (consumeRows) { consumeRows(piece, false); } else { parts.push(piece); }
                        return reader.read().then(consume);
                    }
                    return reader.read().then(consume);
                }).catch(function (error) {
                    finish(error && error.reason ? error : failure(login ? 'err_login_failed' : 'err_unreachable'));
                });
            } catch (ignored) { finish(failure('err_unsupported_response')); }
        });
    }

    function authenticate(data) {
        return get(api(data), true).then(account);
    }

    function categories(data, info, kind) {
        assertActive(info);
        var type = kind === 'movie' ? 'vod' : kind;
        return get(api(data, 'get_' + type + '_categories')).then(function (rows) {
            return policy(rows, kind, data);
        });
    }

    function list(data, info, access, category, query) {
        assertActive(info);
        var action = access.kind === 'movie' ? 'get_vod_streams' :
            access.kind === 'series' ? 'get_series' : 'get_live_streams';
        return get(api(data, action, category), false, access.collector(category, query));
    }

    function duration(info) {
        var seconds = number(info.duration_secs);
        if (seconds) { return Math.round(seconds / 60); }
        var clock = /^(\d+):(\d\d):(\d\d)$/.exec(scalar(info.duration));
        return clock ? +clock[1] * 60 + +clock[2] : 0;
    }

    function check(info, access, item) {
        assertActive(info);
        if (!access || !access.allowed(item)) { throw failure('err_access_denied'); }
    }

    function details(data, info, access, item) {
        check(info, access, item);
        var series = item.kind === 'series';
        return get(api(data, series ? 'get_series_info' : 'get_vod_info', item.id)).then(function (response) {
            if (!response || typeof response !== 'object') { throw failure('err_unsupported_response'); }
            var meta = response.info || {};
            var movie = response.movie_data || {};
            if ([movie, meta].some(function (row) {
                return flagged(row.is_adult) || adult(text(row.name || row.title)) ||
                    (scalar(row.category_id) && !access.permits(scalar(row.category_id)));
            }) || (scalar(movie.stream_id) && scalar(movie.stream_id) !== item.id)) {
                throw failure('err_access_denied');
            }
            var result = metadata(meta, data);
            ['year','genre','poster','rating'].forEach(function (key) {
                result[key] = result[key] || item[key];
            });
            result.title = item.title || text(meta.name || movie.name);
            result.minutes = duration(meta);
            result.plot = text(meta.plot || meta.description || movie.plot, 5000);
            result.director = text(meta.director);
            result.cast = text(meta.cast || meta.actors, 640);
            result.country = text(meta.country);
            result.backdrop = artwork(meta.backdrop_path, data);
            result.ext = extension(movie.container_extension) || item.ext;
            result.item = item;
            result.seasons = [];
            if (!series) { return result; }
            var names = Object.create(null);
            var bySeason = Object.create(null);
            var ids = Object.create(null);
            if (Array.isArray(response.seasons)) {
                response.seasons.forEach(function (entry) {
                    if (entry) { names[scalar(entry.season_number)] = text(entry.name); }
                });
            }
            var groups = response.episodes || {};
            Object.keys(groups).forEach(function (key) {
                if (!Array.isArray(groups[key])) { return; }
                groups[key].forEach(function (ep) {
                    if (!ep || flagged(ep.is_adult) || adult(scalar(ep.title))) { return; }
                    var desc = ep.info || {};
                    if (flagged(desc.is_adult) || (scalar(ep.category_id) && !access.permits(scalar(ep.category_id)))) { return; }
                    var id = scalar(ep.id);
                    if (!/^\d+$/.test(id) || ids[id]) { return; }
                    var n = number(ep.season, true);
                    if (n === null) { n = number(key, true) || 0; }
                    if (adult(names[n] || '')) { return; }
                    var bucket = bySeason[n];
                    if (!bucket) {
                        bucket = bySeason[n] = { number: n, name: names[n], episodes: [] };
                        result.seasons.push(bucket);
                    }
                    ids[id] = true;
                    bucket.episodes.push({ id: id, number: number(ep.episode_num) || bucket.episodes.length + 1,
                        title: text(ep.title), ext: extension(ep.container_extension),
                        minutes: duration(desc), poster: artwork(desc.movie_image, data),
                        plot: text(desc.plot || desc.description, 1000) });
                });
            });
            result.seasons.sort(function (a,b) { return a.number - b.number; });
            result.seasons.forEach(function (group) {
                group.episodes.sort(function (a,b) { return a.number - b.number; });
            });
            return result;
        });
    }

    function onDemand(data, info, access, detail, episode) {
        var item = detail.item;
        check(info, access, item);
        if (item.kind === 'series') {
            if (!episode || !detail.seasons.some(function (s) { return s.episodes.indexOf(episode) !== -1; })) {
                throw failure('err_select_episode');
            }
        } else if (item.kind !== 'movie' || episode) { throw failure('err_invalid_stream'); }
        var id = episode ? episode.id : item.id;
        var ext = extension(episode ? episode.ext : detail.ext);
        if (!ext || !/^\d+$/.test(id)) { throw failure('err_invalid_stream'); }
        return streamUrl(data, item.kind, id, ext);
    }

    function decodeTitle(raw) {
        var original = text(raw, 768);
        try {
            var binary = window.atob(original);
            var buf = new Uint8Array(binary.length);
            for (var i = 0; i < binary.length; i++) { buf[i] = binary.charCodeAt(i); }
            var result = new TextDecoder('utf-8', { fatal: true }).decode(buf);
            if (result && !/[\x00-\x1f]/.test(result)) { return text(result); }
        } catch (ignored) {}
        return original;
    }

    function guide(data, info, access, channel) {
        check(info, access, channel);
        if (channel.kind !== 'live') { throw failure('err_access_denied'); }
        return get(api(data, 'get_simple_data_table', channel.id)).then(function (response) {
            var programmes = response && response.epg_listings;
            if (!Array.isArray(programmes)) { return []; }
            var now = Date.now();
            var seen = Object.create(null);
            return programmes.map(function (entry) {
                if (!entry || flagged(entry.is_adult)) { return null; }
                var start = number(entry.start_timestamp) * 1000, end = number(entry.stop_timestamp) * 1000;
                var title = decodeTitle(entry.title);
                var id = start + '-' + end;
                if (!start || end <= start || end <= now || !title || seen[id] || adult(title)) { return null; }
                seen[id] = true;
                return { start: start, end: end, title: title };
            }).filter(Boolean).sort(function (a,b) { return a.start - b.start; });
        });
    }

    return {
        connection: connection, authenticate: authenticate, assertActive: assertActive,
        categories: categories, list: list, details: details, guide: guide, cancel: cancel,
        check: check, live: live, onDemand: onDemand
    };
}());
