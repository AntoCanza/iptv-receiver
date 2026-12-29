window.receiverDetails = (function (ui, player) {
    'use strict';
    var add = ui.element, t = ui.t, button = ui.button;
    var pageSize = 5;

    function summary(result) {
        return [result.year, result.rating ? '★ ' + result.rating.toFixed(1) : '',
            result.minutes ? ui.format('metadata_minutes', result.minutes) : '', result.genre].filter(Boolean).join('   ·   ');
    }

    function open(session, access, detail, host, back) {
        var item = detail.item, library = session.library;
        var series = item.kind === 'series';
        var seasons = detail.seasons, seasonIndex = 0, selected = 0;
        var about = !series || !seasons.length;
        var latest = library.latest(item);
        var notice = '';
        var episodeRows, episodeName, playLabel, restartButton, watched;
        if (latest && series) {
            seasons.forEach(function (season, i) {
                season.episodes.forEach(function (episode, j) {
                    if (episode.id === latest.episode) { seasonIndex = i; selected = j; }
                });
            });
        }

        function episodes() { return seasons.length ? seasons[seasonIndex].episodes : []; }
        function current() { return episodes()[selected] || null; }
        function seasonName(season) { return season.name || ui.format('season_number', season.number); }
        function episodeTitle(ep) { return ui.format('episode_number', ep.number, ep.title || t('untitled')); }

        function play(restart, target) {
            var ep = current();
            var point = library.record(item, ep);
            var position = restart || !point ? 0 : point.position || 0;
            try {
                player.title(session, access, detail, ep, position, function () { render(target); });
            } catch (error) {
                if (error.reason === 'err_expired_account') { host.expired(); return; }
                notice = error.reason || 'err_invalid_stream';
                render(target);
            }
        }

        function seasonPicker() {
            ui.menu(host, {
                name: 'season', title: detail.title, items: seasons, index: seasonIndex, label: seasonName,
                count: function (season) { return season.episodes.length; },
                back: function () { render('season'); },
                choose: function (season, i) {
                    if (i !== seasonIndex) { selected = 0; }
                    seasonIndex = i;
                    about = false;
                    render('episode-' + selected);
                }
            });
        }

        function updateActions() {
            var ep = current();
            var point = library.record(item, ep);
            var position = point && point.position;
            if (ep) { ui.text(episodeName, seasonName(seasons[seasonIndex]) + '   ·   ' + episodeTitle(ep)); }
            ui.text(playLabel, position ? ui.format('watch_resume_at', player.clock(position)) : t('play'));
            restartButton.hidden = !position;
            watched.classList.toggle('selected', !!(point && point.watched));
            watched.title = t(point && point.watched ? 'watch_mark_unwatched' : 'watch_mark_watched');
            watched.setAttribute('aria-label', watched.title);
        }

        function actionKeys(code, focus) {
            if (focus.indexOf('episode-') === 0) {
                if (code === 37) { ui.select('play'); return true; }
                var jump = ui.step(code, pageSize);
                if (jump) {
                    if (selected === 0 && jump === -1) { ui.select('season'); return true; }
                    var next = Math.max(0, Math.min(episodes().length - 1, selected + jump));
                    if (next === selected) { return true; }
                    episodeRows[selected].classList.remove('active');
                    selected = next;
                    if (episodeRows[next]) {
                        episodeRows[next].classList.add('active');
                        updateActions();
                        ui.select('episode-' + selected);
                    } else { render('episode-' + selected); }
                    return true;
                }
                if (code === 39) { return true; }
            }
            if (code === 39 && (focus === 'play' || focus === 'restart')) {
                if (focus === 'play' && ui.focusIfPresent('restart')) { return true; }
                ui.select(about ? 'text' : 'episode-' + selected);
                return true;
            }
            if (code === 40 && focus === 'season') { ui.select('episode-' + selected); return true; }
            if (focus === 'text') {
                var area = ui.byId('summary');
                if (code === 37) { ui.select('play'); return true; }
                if (code === 38 && !area.scrollTop) { ui.select('about'); return true; }
                if (code === 38 || code === 40) {
                    area.scrollTop += code === 38 ? -172 : 172;
                    return true;
                }
            }
            return false;
        }

        function overview(left) {
            var ep = current();
            var poster = ui.picture(left, detail.poster || detail.backdrop, item.kind, 'detail-art');
            if (!detail.poster && detail.backdrop) { poster.classList.add('landscape'); }
            add(left, 'h1', 'line2', detail.title || t('untitled')).dir = 'auto';
            add(left, 'p', 'meta line2', summary(detail));
            if (ep) {
                episodeName = add(left, 'p', 'episode-name truncate');
                episodeName.dir = 'auto';
            }
            if (notice) { add(left, 'p', 'warn line2', t(notice)); }
            var bottom = add(left, 'div', 'bottom-actions');
            var canStart = !series || ep;
            if (canStart) {
                var playButton = button(bottom, 'play', '', function () { play(false, 'play'); }, 'action primary');
                ui.icon(playButton, 'play');
                playLabel = add(playButton, 'span', 'truncate');
                restartButton = button(bottom, 'restart', t('restart_action'), function () { play(true, 'play'); }, 'action');
            }
            var controls = add(left, 'div', 'secondary-actions');
            var starred = library.starred(item);
            var star = button(controls, 'star', '', function () {
                if (!library.star(item)) { notice = 'watch_history_error'; }
                render('star');
            }, 'action' + (starred ? ' selected' : ''));
            ui.icon(star, 'star');
            add(star, 'span', 'truncate', t(starred ? 'unstar' : 'star'));
            if (canStart) {
                watched = button(controls, 'watched', '', function () {
                    if (!library.mark(item, current())) { notice = 'watch_progress_error'; }
                    render('watched');
                }, 'round');
                ui.icon(watched, 'check_circle');
                updateActions();
            }
        }

        function credits(right) {
            var body = button(right, 'text', '', function () {
                if (body.scrollHeight <= body.clientHeight) { return; }
                if (body.scrollTop + body.clientHeight >= body.scrollHeight - 1) { body.scrollTop = 0; }
                else { body.scrollTop += body.clientHeight - 90; }
            }, 'summary');
            body.id = 'summary';
            if (detail.backdrop) { ui.picture(body, detail.backdrop, item.kind, 'backdrop'); }
            if (series && !seasons.length) { add(body, 'p', 'warn', t('empty_category')); }
            if (detail.plot) { add(body, 'p', 'synopsis', detail.plot).dir = 'auto'; }
            if (!detail.plot && !detail.backdrop) { add(body, 'h2', '', detail.title || t('untitled')).dir = 'auto'; }
            [['metadata_director', detail.director], ['metadata_cast', detail.cast], ['metadata_country', detail.country]]
                .forEach(function (pair) {
                    if (pair[1]) { add(body, 'p', 'credit', ui.format(pair[0], pair[1])).dir = 'auto'; }
                });
            if (!detail.plot && !detail.director && !detail.cast) { add(body, 'p', 'credit', summary(detail)); }
        }

        function episodeList(right) {
            var group = seasons[seasonIndex];
            var bar = add(right, 'div', 'season-bar');
            var picker = button(bar, 'season', '', seasonPicker);
            add(picker, 'span', 'truncate', seasonName(group)).dir = 'auto';
            ui.icon(picker, 'expand_more');
            add(bar, 'span', 'helper', ui.format('season_episode_count', episodes().length));
            episodeRows = Object.create(null);
            var top = Math.floor(selected / pageSize) * pageSize;
            episodes().slice(top, top + pageSize).forEach(function (ep, index) {
                var i = top + index;
                var point = library.record(item, ep);
                var node = button(right, 'episode-' + i, '', function () {
                    selected = i;
                    play(false, 'episode-' + i);
                }, 'episode' + (selected === i ? ' active' : ''));
                episodeRows[i] = node;
                ui.picture(node, ep.poster || detail.poster, 'series', 'still');
                var info = add(node, 'span', 'episode-info');
                add(info, 'span', 'truncate', episodeTitle(ep)).dir = 'auto';
                var subtitle = [point && point.position ? ui.format('watch_resume_at', player.clock(point.position)) :
                    point && point.watched ? t('watch_watched') : '', ep.minutes ? ui.format('metadata_minutes', ep.minutes) : '',
                    ep.plot].filter(Boolean).join('  ·  ');
                if (subtitle) { add(info, 'span', 'ep-sub truncate', subtitle).dir = 'auto'; }
                ui.icon(node, 'play');
            });
        }

        function render(focus) {
            host.view('details', back, actionKeys, t(series ? 'series' : 'movies'));
            var body = add(ui.surface, 'div', 'detail');
            var left = add(body, 'section', 'overview');
            var right = add(body, 'section', 'detail-side');
            overview(left);
            var tabs = add(right, 'div', 'detail-tabs');
            if (series && seasons.length) {
                button(tabs, 'episodes', t('details_episodes'), function () {
                    about = false;
                    render('episode-' + selected);
                }, 'tab' + (!about ? ' selected' : ''));
            }
            button(tabs, 'about', t('details_about'), function () {
                about = true;
                render('text');
            }, 'tab' + (about ? ' selected' : ''));
            if (about) { credits(right); } else { episodeList(right); }
            if (!ui.focusIfPresent(focus || 'play')) { ui.select('star'); }
        }
        render('play');
    }

    return { open: open };
}(window.receiverUI, window.receiverPlayer));
