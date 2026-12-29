window.receiverCatalog = (function (ui, provider, live, details, player) {
    'use strict';
    var add = ui.element, t = ui.t, button = ui.button;
    var labels = { live: 'live_tv', movie: 'movies', series: 'series' };
    var names = { live: 'all_channels', movie: 'all_movies', series: 'all_series' };
    var kinds = ['live', 'movie', 'series'];

    function create(session, host) {
        var serial = 0, releaseLive;
        var policies = Object.create(null);
        var cached = [];
        var lastHome = 'live';
        var library = session.library;
        var account = session.account, connection = session.connection;

        function cancel() {
            serial += 1;
            if (releaseLive) { releaseLive(); releaseLive = null; }
            provider.cancel();
        }

        function request(title, operation, done, back) {
            cancel();
            var token = serial;
            function leave() { cancel(); back(); }
            function valid() { return token === serial && !document.hidden; }
            host.view('loading', leave, null, title);
            var spinner = add(ui.surface, 'div', 'message');
            add(spinner, 'div', 'spinner');
            add(spinner, 'p', 'helper', t('connecting'));
            ui.select('back');
            Promise.resolve().then(function () {
                provider.assertActive(account);
                if (valid()) { return operation(valid); }
            }).then(function (value) {
                if (valid()) { done(value); }
            }).catch(function (error) {
                if (!valid()) { return; }
                if (error.reason === 'err_expired_account') { host.expired(); return; }
                host.view('error', leave, null, title);
                var reason = error.reason || 'err_unknown';
                ui.surface.setAttribute('data-result', reason);
                var box = add(ui.surface, 'div', 'message');
                add(box, 'p', '', t(reason));
                button(box, 'retry', t('retry'), function () {
                    request(title, operation, done, back);
                }, 'action primary');
                ui.select('retry');
            });
        }

        function access(kind) {
            if (policies[kind]) { return Promise.resolve(policies[kind]); }
            return provider.categories(connection, account, kind).then(function (result) {
                policies[kind] = result;
                return result;
            });
        }

        function loadRows(kind, category, query, valid) {
            return access(kind).then(function (guard) {
                if (!valid()) { return []; }
                var existing = cached.find(function (c) { return c.kind === kind && c.id === category; });
                if (existing) { return existing.rows; }
                return provider.list(connection, account, guard, category, query).then(function (rows) {
                    if (category !== null && rows.length < 4000) {
                        cached.unshift({ kind: kind, id: category, rows: rows });
                        // A handful of large groups can otherwise keep nearly
                        // 16,000 entries and their artwork addresses alive.
                        var size = 0;
                        for (var i = 0; i < cached.length; i++) {
                            size += cached[i].rows.length;
                            if (i === 4 || size > 4000) { cached.length = i; break; }
                        }
                    }
                    return rows;
                });
            });
        }

        function home(id) {
            cancel();
            player.stop();
            if (id) { lastHome = id; }
            host.view('home', function () { host.exit(home); }, function (code, focused) {
                if (code === 38 && kinds.indexOf(focused) !== -1) {
                    ui.select(focused === 'series' ? 'settings' : 'search');
                    return true;
                }
                if (code === 40 && (focused === 'search' || focused === 'settings')) {
                    ui.select(focused === 'settings' ? 'series' : 'live');
                    return true;
                }
                return false;
            }, null, connection.label || t('default_connection_name'));
            ui.tool('search', 'search', t('home_search'), function () {
                lastHome = 'search';
                searchScreen('', 'all');
            });
            ui.tool('settings', 'settings', t('settings'), function () {
                lastHome = 'settings';
                host.account();
            });
            var row = add(ui.surface, 'section', 'destinations');
            kinds.forEach(function (kind) {
                var node = button(row, kind, '', function () {
                    lastHome = kind;
                    browse(kind, false);
                }, 'destination ' + kind);
                var scene = add(node, 'img', 'scene');
                scene.src = 'home_' + (kind === 'movie' ? 'movies' : kind) + '.svg';
                scene.alt = '';
                add(node, 'span', 'shade');
                ui.icon(node, kind === 'live' ? 'live_tv' : kind, 'destination-symbol');
                var label = add(node, 'span', 'destination-caption');
                add(label, 'span', 'truncate', t(labels[kind]));
                ui.icon(label, 'chevron_right');
            });
            var shorts = add(ui.surface, 'section', 'shortcuts');
            [['guide','calendar','tv_guide'], ['history','history','watch_history'], ['favourites','star','favourites']]
                .forEach(function (entry) {
                    var node = button(shorts, entry[0], '', function () {
                        lastHome = entry[0];
                        if (entry[0] === 'guide') { browse('live', true); }
                        else { saved(entry[0] === 'favourites'); }
                    }, 'shortcut');
                    ui.icon(add(node, 'span', 'circle'), entry[1]);
                    add(node, 'span', 'truncate', t(entry[2]));
                    ui.icon(node, 'chevron_right', 'trailing');
                });
            ui.hint(t('browse'));
            ui.select(lastHome);
        }

        function browse(kind, guide) {
            var title = t(guide ? 'tv_guide' : labels[kind]);
            request(title, function () { return access(kind); }, function (guard) {
                if (kind === 'live') {
                    var groups = [{ title: t('favourites'), favourites: true },
                        { title: t('all_channels'), all: true }].concat(guard.categories);
                    releaseLive = live.open(session, host, guard, {
                        guide: guide, groups: groups, back: home,
                        load: function (group, valid) {
                            if (!group.favourites) { return loadRows('live', group.all ? null : group.id, '', valid); }
                            var refs = library.entries(true).filter(function (ref) {
                                return ref.kind === 'live' && guard.permits(ref.category);
                            });
                            return resolveSaved(refs, valid, true);
                        }
                    });
                    return;
                }
                grid({ source: guard.categories, kind: kind, title: title, folders: true,
                    index: 0, back: home });
            }, home);
        }

        // Resolve each permitted category once, then restore the saved order across groups.
        function resolveSaved(refs, valid, requireComplete) {
            var result = [], failed = false, byCategory = Object.create(null);
            refs.forEach(function (ref, index) {
                var key = ref.kind + ':' + ref.category;
                if (!byCategory[key]) {
                    byCategory[key] = { kind: ref.kind, id: ref.category, refs: [] };
                }
                byCategory[key].refs.push({ id: ref.id, index: index });
            });
            var keys = Object.keys(byCategory), cursor = 0;
            function next() {
                if (!valid() || cursor === keys.length) {
                    var resolved = result.filter(Boolean);
                    if (failed && !resolved.length) { throw { reason: 'watch_history_error' }; }
                    return resolved;
                }
                var group = byCategory[keys[cursor++]];
                return loadRows(group.kind, group.id, '', valid).then(function (rows) {
                    var byId = Object.create(null);
                    rows.forEach(function (item) { byId[item.id] = item; });
                    group.refs.forEach(function (ref) { result[ref.index] = byId[ref.id]; });
                }, function (error) {
                    if (error.reason === 'err_access_denied') { return; }
                    if (requireComplete || error.reason === 'err_expired_account') { throw error; }
                    failed = true;
                }).then(next);
            }
            return next();
        }

        function saved(stars) {
            var title = t(stars ? 'favourites' : 'watch_history');
            var refs = library.entries(stars);
            request(title, function (valid) {
                return resolveSaved(refs, valid, false);
            }, function (rows) {
                grid({ title: title, source: rows, index: 0, back: home, saved: stars ? 'starred' : 'history' });
            }, home);
        }

        function openItem(item, rows, state, back) {
            var guard = policies[item.kind];
            if (!guard || !guard.allowed(item)) { return; }
            if (item.kind === 'live') {
                var group = rows.filter(guard.allowed);
                releaseLive = live.open(session, host, guard, {
                    title: state.title, rows: group, selected: group.indexOf(item), back: back
                });
            } else {
                request(t(labels[item.kind]), function () {
                    return provider.details(connection, account, guard, item);
                }, function (info) {
                    details.open(session, guard, info, host, back);
                }, back);
            }
        }

        function searchScreen(query, mode) {
            var title = t('home_search');
            function back() { home('search'); }
            query = query.trim().slice(0, 100);
            if (!query) {
                grid({ title: title, source: [], index: 0, global: mode, search: '', back: back });
                return;
            }
            request(title, function (valid) {
                var pending = mode === 'all' ? kinds.slice() : [mode];
                var matches = [], firstError;
                function next() {
                    if (!valid() || !pending.length) {
                        if (firstError && !matches.length) { throw firstError; }
                        return { matches: matches, partial: !!firstError };
                    }
                    return loadRows(pending.shift(), null, query.toLowerCase(), valid).then(function (items) {
                        matches = matches.concat(items);
                    }, function (err) {
                        if (err.reason === 'err_expired_account') { throw err; }
                        if (!firstError) { firstError = err; }
                    }).then(next);
                }
                return next();
            }, function (data) {
                grid({ title: title, source: data.matches, index: 0, global: mode, partial: data.partial,
                    search: query, back: back });
            }, back);
        }

        function results(state) {
            if (state.filtered) { return state.filtered; }
            if (state.global || (!state.search && !state.genre && !state.sort && state.saved !== 'starred')) {
                return state.source;
            }
            var query = (state.search || '').toLowerCase();
            var list = state.source.filter(function (item) {
                if (state.saved === 'starred' && !library.starred(item)) { return false; }
                if (state.genre && genres(item).indexOf(state.genre) === -1) { return false; }
                return !query ||
                    (item.title + ' ' + (item.year || '') + ' ' + (item.genre || '')).toLowerCase().indexOf(query) !== -1;
            });
            if (state.sort === 'title') { list.sort(function (a,b) { return a.title.localeCompare(b.title); }); }
            if (state.sort === 'newest') { list.sort(function (a,b) { return b.added - a.added; }); }
            if (state.sort === 'rating') { list.sort(function (a,b) { return b.rating - a.rating; }); }
            state.filtered = list;
            return list;
        }

        function genres(item) {
            return (item.genre || '').split(/[,|/]/).map(function (name) { return name.trim(); }).filter(Boolean);
        }

        function choices(state, key, values, namesFor) {
            ui.menu(host, {
                name: 'option', title: state.title, items: values, label: namesFor,
                index: Math.max(0, values.indexOf(state[key] || '')),
                back: function () { grid(state, key); },
                choose: function (value) {
                    state[key] = value;
                    state.index = 0;
                    state.filtered = null;
                    grid(state);
                }
            });
        }

        function grid(state, focus) {
            var rows = results(state);
            var col = state.folders ? 3 : 6;
            var count = state.folders ? 12 : 6;
            var hasRows = rows.length > 0;
            state.index = Math.min(state.index, Math.max(0, rows.length - 1));
            var top = state.top || 0;
            if (state.index < top) { top = state.index - state.index % col; }
            if (state.index >= top + count) { top = state.index - state.index % col - count + col; }
            state.top = top;
            function restore() {
                if (state.saved === 'starred') { state.filtered = null; }
                grid(state);
            }
            function openFolder(folder) {
                var kind = state.kind;
                var title = folder ? folder.title || t('unnamed_category') : t(names[kind]);
                request(title, function (valid) {
                    return loadRows(kind, folder ? folder.id : null, '', valid);
                }, function (items) {
                    grid({ title: title, kind: kind, source: items, index: 0, back: restore });
                }, restore);
            }

            function navigate(code, focused) {
                if (focused.indexOf('item-') !== 0) {
                    if (code === 40 && hasRows) { ui.select('item-' + state.index); return true; }
                    return false;
                }
                var prev = state.index, column = prev % col;
                var next = prev;
                if (code === 37) { next--; }
                else if (code === 39) { next++; }
                else if (code === 38) {
                    if (prev < col) { return false; }
                    next -= col;
                } else if (code === 40 && prev - column + col < rows.length) { next += col; }
                else if (code === 33 || code === 427) { next -= count; }
                else if (code === 34 || code === 428) { next += count; }
                else { return code >= 37 && code <= 40; }
                state.index = Math.max(0, Math.min(next, rows.length - 1));
                if (state.index === prev) { return true; }
                if (!ui.focusIfPresent('item-' + state.index)) { grid(state); }
                else { counter(); }
                return true;
            }

            host.view(state.folders ? 'categories' : state.global ? 'search' : 'catalog', state.back, navigate, state.title);
            ui.hint(t('browse') + (rows.length > count ? '     ·     ' + t('page_hint') : ''));
            var position = add(ui.tools, 'div', 'count');
            function counter() {
                ui.text(position, rows.length ? (state.index + 1) + '  /  ' + rows.length : '');
            }
            counter();
            var bar = add(ui.surface, 'div', 'filterbar');
            function reset(query) {
                if (state.global) { searchScreen(query, state.global); return; }
                state.search = query.trim().slice(0, 100);
                state.filtered = null;
                state.index = 0;
                grid(state);
            }
            var hint = t(state.global ? 'search_everything' : 'search');
            var find = button(bar, 'find', '', function () {
                ui.editor(hint, state.search || '', false, reset);
            }, 'search-field');
            ui.icon(find, 'search');
            add(find, 'span', 'truncate', state.search || hint);
            if (state.search) {
                var clear = button(bar, 'clear', '', function () { reset(''); }, 'round');
                clear.setAttribute('aria-label', t('clear_search'));
                ui.icon(clear, 'close');
            }
            if (state.folders) {
                var tabs = add(bar, 'div', 'scope');
                button(tabs, 'folders', t('catalog_categories'), function () { grid(state); }, 'tab selected');
                button(tabs, 'all', t(names[state.kind]), function () { openFolder(null); }, 'tab');
            } else if (state.global) {
                var toggle = add(bar, 'div', 'scope global');
                ['all'].concat(kinds).forEach(function (kind) {
                    button(toggle, 'mode-' + kind, t(labels[kind] || 'all_types'), function () {
                        searchScreen(state.search || '', kind);
                    }, 'tab' + (state.global === kind ? ' selected' : ''));
                });
            } else if (!state.saved) {
                var sortName = function (sort) { return t('catalog_sort_' + (sort || 'provider')); };
                var sort = button(bar, 'sort', '', function () {
                    choices(state, 'sort', ['', 'title', 'newest', 'rating'], sortName);
                }, 'action filter');
                ui.icon(sort, 'sort');
                add(sort, 'span', 'truncate', sortName(state.sort));
                if (!state.genres) {
                    var found = Object.create(null);
                    state.source.forEach(function (item) { genres(item).forEach(function (g) { found[g] = true; }); });
                    state.genres = [''].concat(Object.keys(found).sort());
                }
                if (state.genres.length > 1) {
                    var genreName = function (g) { return g || t('catalog_all_genres'); };
                    var genre = button(bar, 'genre', '', function () {
                        choices(state, 'genre', state.genres, genreName);
                    }, 'action filter');
                    ui.icon(genre, 'filter');
                    add(genre, 'span', 'truncate', genreName(state.genre));
                }
            }

            if (!hasRows) {
                var empty = add(ui.surface, 'div', 'message');
                var reason = state.global && !state.search ? 'search_everything' : state.search ? 'no_search_results' :
                    state.saved === 'starred' ? 'no_favourites' : state.saved ? 'watch_history_empty' : 'empty_category';
                add(empty, 'h2', '', t(library.failed() && state.saved ? 'watch_history_error' : reason));
                if (reason === 'no_favourites') { add(empty, 'p', 'helper', t('favourite_help')); }
                ui.select(focus || 'find');
                return;
            }
            var group = add(ui.surface, 'div', state.folders ? 'folders' : 'posters');
            rows.slice(top, top + count).forEach(function (item, j) {
                var i = top + j;
                var node = button(group, 'item-' + i, '', function () {
                    state.index = i;
                    if (state.folders) { openFolder(item); }
                    else { openItem(item, rows, state, restore); }
                }, state.folders ? 'category' : 'poster');
                if (state.folders) {
                    ui.icon(add(node, 'span', 'circle'), 'folder');
                    add(node, 'span', 'category-name line2', item.title || t('unnamed_category')).dir = 'auto';
                    ui.icon(node, 'chevron_right', 'trailing');
                } else {
                    node.setAttribute('data-kind', item.kind);
                    var box = ui.picture(node, item.poster, item.kind, 'poster-image');
                    if (library.starred(item)) { ui.icon(box, 'star', 'star-badge'); }
                    var recent = library.latest(item);
                    if (recent && recent.position && recent.duration) {
                        add(box, 'progress', 'poster-progress').value = Math.min(1, recent.position / recent.duration);
                    }
                    add(node, 'span', 'poster-title line2', item.title || t('untitled')).dir = 'auto';
                    var meta = [state.global || state.saved ? t(labels[item.kind]) : '', item.year,
                        item.rating ? '★ ' + item.rating.toFixed(1) : '', item.genre].filter(Boolean).join('   ·   ');
                    add(node, 'span', 'poster-meta truncate', meta);
                }
            });
            if (!state.folders) {
                var foot = add(ui.surface, 'div', 'catalog-foot');
                if (state.partial) { add(foot, 'span', 'warn', t('err_unreachable')); }
                add(foot, 'span', 'helper', ui.format('catalog_result_count', rows.length));
                add(foot, 'span', 'page', Math.floor(top / col + 1) + '  /  ' + Math.ceil(rows.length / col));
            }
            ui.select(focus || 'item-' + state.index);
        }

        return { home: home, cancel: cancel };
    }

    return { create: create };
}(window.receiverUI, window.receiverProvider, window.receiverLive, window.receiverDetails, window.receiverPlayer));
