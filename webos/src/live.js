window.receiverLive = (function (ui, player, provider) {
    'use strict';
    var add = ui.element, t = ui.t;

    function column(name, rows, index) {
        return { name: name, source: rows, rows: rows, index: index || 0, query: '' };
    }

    function filter(list, query, keep) {
        list.query = query.trim().slice(0, 100);
        var match = list.query.toLowerCase();
        list.rows = !match ? list.source : list.source.filter(function (row) {
            return row.title.toLowerCase().indexOf(match) !== -1;
        });
        list.index = Math.max(0, list.rows.indexOf(keep));
    }

    function open(session, host, access, options) {
        var groups = options.groups && column('group', options.groups);
        var channels = column('item', options.rows || [], options.selected);
        var active = groups || channels;
        var pageSize = groups ? 8 : 7;
        var opened = null, loading = false, problem = '';
        var positions = Object.create(null);
        var guide = options.guide, schedule = null, guideError = false, guideTimer, ticket = 0, alive = true;

        function channel() { return channels.rows[channels.index]; }
        function valid(id) { return alive && id === ticket && !document.hidden && host.active('live'); }
        function cancel() {
            ticket++;
            clearTimeout(guideTimer);
            provider.cancel();
            schedule = null;
            guideError = false;
            if (loading) { loading = false; opened = null; }
        }
        function dispose() {
            if (!alive) { return; }
            alive = false;
            cancel();
            player.stop();
            document.body.classList.remove('grouped-live');
        }
        function time(value) {
            var date = new Date(value);
            return ('0' + date.getHours()).slice(-2) + ':' + ('0' + date.getMinutes()).slice(-2);
        }
        function showSelection() {
            if (!guide || active === groups) { render(); return; }
            cancel();
            render();
            var id = ticket, item = channel();
            if (!item) { return; }
            guideTimer = setTimeout(function () {
                if (!valid(id)) { return; }
                Promise.resolve().then(function () {
                    return provider.guide(session.connection, session.account, access, item);
                }).then(function (entries) {
                    if (!valid(id)) { return; }
                    schedule = entries;
                    refresh();
                }).catch(function (error) {
                    if (!valid(id)) { return; }
                    if (error.reason === 'err_expired_account') { host.expired(); return; }
                    guideError = true;
                    refresh();
                });
            }, 350);
        }

        function openGroup(index) {
            var group = groups.rows[index];
            if (!group || (loading && opened === group)) { return; }
            groups.index = index;
            if (opened === group && channel() && !problem) {
                active = channels;
                showSelection();
                return;
            }
            if (opened && channel()) { positions[groups.source.indexOf(opened)] = channel().id; }
            cancel();
            var id = ticket;
            opened = group;
            channels = column('item', []);
            loading = true;
            problem = '';
            active = groups;
            render();
            Promise.resolve().then(function () {
                if (!valid(id)) { return []; }
                provider.assertActive(session.account);
                return options.load(group, function () { return valid(id); });
            }).then(function (items) {
                if (!valid(id)) { return; }
                loading = false;
                var rows = items.filter(access.allowed);
                var last = positions[groups.source.indexOf(group)];
                var cursor = last ? rows.findIndex(function (item) { return item.id === last; }) : 0;
                channels = column('item', rows, Math.max(0, cursor));
                if (rows.length) { active = channels; }
                showSelection();
            }).catch(function (error) {
                if (!valid(id)) { return; }
                loading = false;
                if (error.reason === 'err_expired_account') { host.expired(); return; }
                problem = error.reason || 'err_unreachable';
                render();
            });
        }

        function pick(index) {
            active = channels;
            var changed = channels.index !== index;
            channels.index = index;
            if (changed && guide) { showSelection(); return; }
            try {
                player.choose(session, access, channel(), refresh);
                if (!player.full()) { render(); }
            } catch (error) {
                if (error.reason === 'err_expired_account') { host.expired(); return; }
                ui.hint(t(error.reason || 'err_invalid_stream'));
            }
        }

        function toggleStar() {
            var item = channel();
            if (!item || !session.library.star(item)) { ui.hint(t('watch_history_error')); return; }
            if (opened && opened.favourites && !session.library.starred(item)) {
                var index = channels.index;
                channels.source = channels.source.filter(function (row) { return row.id !== item.id; });
                filter(channels, channels.query);
                channels.index = Math.max(0, Math.min(index, channels.rows.length - 1));
                if (!channels.source.length) { active = groups; }
                showSelection();
            } else { render('star'); }
        }

        function search() {
            var list = active;
            if (loading) { cancel(); }
            ui.editor(t(list === groups ? 'find_groups' : 'find_channels'), list.query, false, function (value) {
                if (!alive || document.hidden) { return; }
                filter(list, value, list.rows[list.index]);
                showSelection();
            });
        }

        function toGroups() {
            cancel();
            active = groups;
            render();
        }

        function previous() {
            if (player.full()) { player.shrink(); render(); return; }
            if (loading) { toGroups(); return; }
            if (active.query) { filter(active, '', active.rows[active.index]); showSelection(); return; }
            if (groups && active === channels) { toGroups(); return; }
            if (player.failed()) { player.stop(); render(); return; }
            dispose();
            options.back();
        }

        function focusName() {
            return active.rows.length ? active.name + '-' + active.index : 'find';
        }

        function keys(code, focused) {
            if (code === 413) { player.stop(); render(); return true; }
            if (player.full()) {
                if (code === 13 && player.failed()) { pick(channels.index); }
                return true;
            }
            if (focused.indexOf('item-') !== 0 && focused.indexOf('group-') !== 0) {
                if (code === 40 && active.rows.length) { ui.select(focusName()); return true; }
                return false;
            }
            if (code === 37) {
                if (groups && active === channels) { toGroups(); }
                else if (!groups) { previous(); }
                return true;
            }
            if (code === 39) {
                if (active === groups) { openGroup(groups.index); }
                else { ui.select('guide'); }
                return true;
            }
            var step = ui.step(code, pageSize);
            if (!step) { return false; }
            if (!active.index && step === -1) { ui.select('find'); return true; }
            var next = Math.max(0, Math.min(active.index + step, active.rows.length - 1));
            if (next !== active.index) {
                var pending = loading;
                if (pending) { cancel(); }
                active.index = next;
                if (pending || (guide && active === channels) || !ui.focusIfPresent(focusName())) {
                    showSelection();
                } else { updateSelection(); }
            }
            return true;
        }

        function drawColumn(list) {
            var folders = list === groups;
            var section = add(ui.surface, 'section', folders ? 'live-groups' : 'list');
            if (groups) {
                var heading = add(section, 'div', 'column-heading');
                var name = folders ? t('groups') : opened.title || t('unnamed_category');
                add(heading, 'span', 'truncate', list.query || name).dir = 'auto';
                list.count = add(heading, 'span', 'count');
            }
            if (!list.rows.length) {
                var box = add(section, 'div', 'list-empty');
                if (loading && !folders) { add(box, 'div', 'spinner'); }
                var empty = !folders && opened && opened.favourites ? 'no_favourites' : 'empty_category';
                var message = list.query ? 'no_search_results' : loading ? 'connecting' : problem || empty;
                add(box, 'p', '', t(message));
                if (problem && !folders) { add(box, 'p', 'helper', 'OK   ·   ' + t('retry')); }
                if (message === 'no_favourites') { add(box, 'p', 'helper', t('favourite_help')); }
                return;
            }
            var current = player.current();
            var start = Math.floor(list.index / pageSize) * pageSize;
            list.rows.slice(start, start + pageSize).forEach(function (item, j) {
                var index = start + j;
                var playing = !folders && current && current.id === item.id;
                var selected = folders && opened === item;
                var node = ui.button(section, list.name + '-' + index, '', function () {
                    if (folders) { openGroup(index); } else { pick(index); }
                }, 'row' + (playing ? ' playing' : selected ? ' current' : ''));
                if (folders) {
                    ui.icon(node, item.favourites ? 'star' : item.all ? 'live_tv' : 'folder', 'group-icon');
                } else { ui.picture(node, item.poster, 'live', 'channel-icon'); }
                add(node, 'span', 'title line2', item.title || t(folders ? 'unnamed_category' : 'untitled')).dir = 'auto';
                if (folders) { ui.icon(node, 'chevron_right', 'trailing'); }
                else {
                    if (session.library.starred(item)) { ui.icon(node, 'star', 'channel-star'); }
                    if (playing) { ui.icon(node, 'play', 'on-air'); }
                }
            });
            if (!groups) { list.count = add(section, 'div', 'count'); }
        }

        function drawGuide(preview, current) {
            var epg = add(preview, 'div', 'epg' + (current ? ' compact' : ''));
            add(epg, 'h2', 'truncate', channel().title || t('untitled')).dir = 'auto';
            if (guideError || !schedule || !schedule.length) {
                add(epg, 'p', 'helper', t(guideError ? 'err_unreachable' : !schedule ? 'connecting' : 'guide_empty'));
                return;
            }
            schedule.slice(0, current ? 2 : 8).forEach(function (entry) {
                var row = add(epg, 'div', 'programme');
                add(row, 'span', '', time(entry.start) + ' – ' + time(entry.end));
                add(row, 'strong', 'truncate', entry.title).dir = 'auto';
            });
        }

        function drawSide() {
            var current = player.current();
            if (groups && !opened && !current) {
                var hero = add(ui.surface, 'section', 'live-hero');
                var image = add(hero, 'img', 'scene');
                image.src = 'home_live.svg';
                image.alt = '';
                add(hero, 'div', 'shade');
                var caption = add(hero, 'div', 'hero-caption');
                add(caption, 'h1', 'line2').dir = 'auto';
                if (groups.rows.length) {
                    var help = add(caption, 'div', 'open-group');
                    add(help, 'span', 'keycap', 'OK');
                    add(help, 'span', '', t('show_channels'));
                }
                return;
            }
            var preview = add(ui.surface, 'section', 'preview');
            var showGuide = guide && active === channels && channel();
            if (current || !showGuide) {
                var placeholder = add(preview, 'div', 'placeholder');
                if (!current) { ui.icon(placeholder, 'receiver', 'mark'); }
                add(preview, 'h2', 'line2').dir = 'auto';
                add(preview, 'p', 'preview-action');
            }
            if (showGuide) { drawGuide(preview, current); }
        }

        // Moving within a page keeps the existing buttons, channel images and video.
        function updateSelection() {
            var item = channel(), current = player.current();
            function count(list) {
                if (list && list.count) {
                    list.count.textContent = list.rows.length ? (list.index + 1) + ' / ' + list.rows.length : '';
                }
            }
            count(groups);
            count(channels);
            var hero = ui.surface.querySelector('.hero-caption h1');
            if (hero) {
                var group = groups.rows[groups.index];
                hero.textContent = group ? group.title || t('unnamed_category') : t('no_search_results');
            }
            var name = ui.surface.querySelector('.preview > h2');
            if (name) {
                var target = current || item;
                name.textContent = target ? target.title || t('untitled') : t('live_tv');
                var hint = player.failed() ? 'retry_play' : current && item && item.id === current.id ? 'full' : 'preview';
                ui.surface.querySelector('.preview-action').textContent = active === channels && item ? t(hint) : '';
            }
            var star = ui.tools.querySelector('[name=star]');
            if (star && item) {
                var saved = session.library.starred(item);
                star.classList.toggle('selected', saved);
                star.querySelector('span').textContent = t(saved ? 'unstar' : 'star');
            }
            ui.hint(active === groups ? t('browse') : (groups ? '←   ' + t('groups') + '      ·      ' : '') +
                (current && !player.failed() ? t('live_hint') : t('browse')));
        }

        function render(focus) {
            host.view('live', previous, keys, options.title || t(guide ? 'tv_guide' : 'live_tv'));
            ui.tool('find', 'search', t(active === groups ? 'find_groups' : 'find_channels'), search);
            if (channel() && active === channels) {
                ui.tool('guide', 'calendar', t(guide ? 'live_tv' : 'tv_guide'), function () {
                    guide = !guide;
                    if (!guide) { cancel(); }
                    showSelection();
                });
                ui.tool('star', 'star', t('star'), toggleStar);
            }
            if (groups) { drawColumn(groups); }
            if (!groups || opened) { drawColumn(channels); }
            drawSide();
            updateSelection();
            if (!focus || !ui.focusIfPresent(focus)) { ui.select(focusName()); }
        }

        function refresh() {
            if (valid(ticket) && !player.full()) { render(ui.selected()); }
        }

        document.body.classList.toggle('grouped-live', !!groups);
        showSelection();
        return dispose;
    }

    return { open: open };
}(window.receiverUI, window.receiverPlayer, window.receiverProvider));
