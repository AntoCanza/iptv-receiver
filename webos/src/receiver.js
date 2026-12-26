(function (ui, vault, provider, catalog, player, library) {
    'use strict';
    var add = ui.element;
    var button = ui.button;
    var t = ui.t;
    var back;
    var keys;
    var page;
    var session;
    var browser;
    var expiryTimer;
    var authId = 0;
    var refreshing = false;
    var form = {};
    var storageBusy = false;

    function view(name, onBack, onKey, title, subtitle) {
        page = name;
        document.body.setAttribute('data-view', name);
        ui.surface.setAttribute('data-screen', name);
        ui.surface.removeAttribute('data-result');
        back = onBack;
        keys = onKey;
        ui.clear(title, onBack, subtitle);
    }

    function close() {
        forgetSession();
        window.close();
    }

    function languageButton(redraw) {
        ui.tool('language', 'language', t('language'), function () {
            view('languages', redraw);
            ui.story('IPTV Receiver', t('language'), '', true);
            var menu = add(ui.surface, 'section', 'panel locales');
            Object.keys(ui.languages).forEach(function (tag) {
                var current = ui.language() === tag;
                button(menu, 'lang-' + tag, ui.languages[tag] || t('language_system'), function () {
                    ui.setLanguage(tag);
                    redraw();
                }, current ? 'row current' : 'row');
            });
            ui.select('lang-' + ui.language());
        });
    }

    function confirmAction(question, label, yes, no) {
        view('confirm', no);
        var section = ui.story('IPTV Receiver', t(question), '');
        var buttons = add(section, 'div', 'actions');
        button(buttons, 'cancel', t('cancel'), no);
        button(buttons, 'confirm', t(label), yes, 'action danger');
        ui.select('cancel');
    }

    function askExit(redraw) { confirmAction('exit', 'player_yes', close, redraw); }

    function waiting(message, cancel) {
        view('waiting', cancel);
        ui.story('IPTV Receiver', t(message), '');
    }

    function storeWork(operation, success) {
        storageBusy = true;
        waiting('waiting');
        Promise.resolve().then(operation).then(function (value) {
            storageBusy = false;
            success(value);
        }).catch(function (error) {
            storageBusy = false;
            problem(error);
        });
    }

    function clearLogin() {
        storeWork(vault.clear, login);
    }

    function problem(error) {
        forgetSession();
        form = {};
        view('storage', close);
        var section = ui.story(t('setup'), t('failed'), t('secure'));
        var code = error && error.vault;
        var safe = { support: 'TV-01', storage: 'TV-02', key: 'TV-03', write: 'TV-04',
            read: 'TV-05' };
        ui.surface.setAttribute('data-result', safe[code] || 'TV-00');
        add(section, 'p', 'notice', safe[code] || 'TV-00');
        var actions = add(section, 'div', 'actions');
        button(actions, 'close', t('close'), close, 'action primary');
        if (vault.available()) {
            button(actions, 'reset', t('erase'), function () {
                confirmAction('eraseAsk', 'erase', clearLogin, function () { problem(error); });
            });
        }
        ui.select('close');
    }

    function field(parent, id, key, initial, next) {
        var label = t(key);
        var secret = id === 'password';
        var value = form[id] || '';
        var node = button(parent, id, '', function () {
            ui.editor(label, value || initial, secret, function (answer) {
                form[id] = answer;
                login(next);
            });
        }, 'row field');
        add(node, 'span', 'caption', label);
        add(node, 'span', 'title', !value ? initial || '—' : secret ? '••••••••' : value).dir = 'ltr';
    }

    function login(focus, reason) {
        var initial = focus || 'label';
        function redraw() { login(initial, reason); }
        view('login', function () { askExit(redraw); });
        languageButton(redraw);
        var section = ui.story('Xtream    /    HTTP', t('login_title'), '', true);
        add(section, 'p', '', t('http'));
        if (reason) {
            ui.surface.setAttribute('data-result', reason);
            add(section, 'p', 'notice', t(reason));
        }
        var panel = add(ui.surface, 'section', 'panel');
        field(panel, 'label', 'connection_name_optional', '', 'server');
        field(panel, 'server', 'server_address', 'http://', 'user');
        field(panel, 'user', 'username', '', 'password');
        field(panel, 'password', 'password', '', 'connect');
        button(panel, 'connect', t('connect'), function () {
            try { authenticate(provider.connection(form), false); }
            catch (error) {
                login(error.reason === 'http_address' ? 'server' : !form.user ? 'user' : 'password',
                    error.reason || 'err_login_failed');
            }
        }, 'action primary');
        ui.select(initial);
    }

    function forgetSession() {
        clearTimeout(expiryTimer);
        authId += 1;
        if (browser) { browser.cancel(); browser = null; }
        else { provider.cancel(); }
        player.stop();
        if (session && session.library) { session.library.close(); }
        session = null;
    }

    function signOut(again) {
        confirmAction('sign_out_confirm_title', 'sign_out', function () {
            forgetSession();
            form = {};
            refreshing = false;
            clearLogin();
        }, again);
    }

    function reconnect(reason) {
        forgetSession();
        function redraw() { reconnect(reason); }
        view('reconnect', function () { askExit(redraw); });
        languageButton(redraw);
        ui.surface.setAttribute('data-result', reason || 'err_login_failed');
        var section = ui.story('Xtream', t('login_title'), t(reason || 'err_login_failed'));
        var actions = add(section, 'div', 'actions');
        button(actions, 'retry', t('retry'), boot, 'action primary');
        button(actions, 'logout', t('sign_out'), function () { signOut(redraw); });
        ui.select('retry');
    }

    function authenticate(data, automatic) {
        var attempt = ++authId;
        function cancel() {
            authId += 1;
            provider.cancel();
            if (automatic) { reconnect('err_login_failed'); } else { login('connect'); }
        }
        waiting('connecting', cancel);
        Promise.resolve().then(function () {
            if (attempt !== authId || document.hidden) { return; }
            return provider.authenticate(data);
        }).then(function (account) {
            if (attempt !== authId || !account || document.hidden) { return; }
            form = {};
            if (automatic) { enter(data, account); return; }
            // Only persist a provider account after validation on this TV.
            storeWork(function () {
                return vault.save({ kind: 'provider', data: data });
            }, function (record) {
                if (document.hidden) { refreshing = true; return; }
                enter(record.data, account);
            });
        }).catch(function (error) {
            if (attempt !== authId || document.hidden) { return; }
            if (automatic) { reconnect(error.reason); return; }
            form.password = '';
            login('password', error.reason || 'err_login_failed');
        });
    }

    function expire() {
        reconnect('err_expired_account');
    }

    function armExpiry() {
        if (!session || !session.account.expires) { return; }
        var delay = session.account.expires * 1000 - Date.now();
        if (delay <= 0) { expire(); return; }
        expiryTimer = setTimeout(armExpiry, Math.min(3600000, delay));
    }

    function enter(data, account) {
        forgetSession();
        var active = { connection: data, account: account };
        session = active;
        waiting('connecting');
        library.open(data).then(function (store) {
            if (session !== active || document.hidden) { store.close(); return; }
            active.library = store;
            browser = catalog.create(active, {
                expired: expire, account: accountPage, exit: askExit, view: view,
                active: function (name) { return page === name && session === active; }
            });
            armExpiry();
            if (browser) { browser.home(); }
        });
    }

    function accountPage() {
        if (!session) { return; }
        var account = session.account;
        function home() { browser.home('settings'); }
        view('account', home, null, t('settings'));
        languageButton(accountPage);
        var section = ui.story(t('settings_account'), t(account.trial ? 'account_trial' : 'account_active'), session.connection.label, true);
        var actions = add(section, 'div', 'actions');
        button(actions, 'return', t('back'), home, 'action primary');
        button(actions, 'logout', t('sign_out'), function () { signOut(accountPage); });
        var panel = add(ui.surface, 'section', 'panel');
        function pair(label, value) {
            var row = add(panel, 'div', 'pairs');
            add(row, 'span', '', t(label));
            add(row, 'strong', 'truncate', value === null || value === '' ? t('player_unknown') : String(value));
        }
        pair('settings_expiry', account.expires ? new Date(account.expires * 1000).toLocaleDateString() : null);
        pair('settings_connection_limit', account.limit);
        pair('settings_active_connections', account.activeConnections);
        pair('settings_formats', account.formats.join(' / ').toUpperCase());
        pair('parental_block_adult', t('player_yes'));
        ui.select('return');
    }

    function boot() {
        refreshing = false;
        storeWork(vault.read, function (record) {
            if (!record) { login(); return; }
            if (document.hidden) { refreshing = true; return; }
            try { authenticate(provider.connection(record.data), true); }
            catch (ignored) { problem({ vault: 'read' }); }
        });
    }

    // Only the installed LG app may read the saved connection, including on resume.
    if (!(window.PalmSystem || window.webOSSystem) || location.protocol !== 'file:') {
        ui.clear();
        ui.story('IPTV Receiver', 'LG webOS TV', 'Open the installed app on the TV.');
        return;
    }

    ui.onKey(function (code, focused) {
        if (player.key(code)) { return true; }
        if (code === 461 || code === 27) {
            if (back) { back(); }
            return true;
        }
        return keys ? keys(code, focused) : false;
    });

    document.addEventListener('visibilitychange', function () {
        if (document.hidden) {
            ui.finishEdit(false);
            form = {};
            forgetSession();

            if (storageBusy || page === 'storage') { return; }
            refreshing = true;
            waiting('waiting');
        } else if (refreshing && !storageBusy) {
            boot();
        }
    });
    window.addEventListener('pagehide', function () {
        form = {};
        forgetSession();
    });

    boot();
}(window.receiverUI, window.receiverVault, window.receiverProvider,
    window.receiverCatalog, window.receiverPlayer, window.receiverLibrary));
