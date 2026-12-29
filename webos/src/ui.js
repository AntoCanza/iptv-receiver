/* global receiverStrings */
window.receiverUI = (function () {
    'use strict';
    var tags = { system: '', en: 'English', it: 'Italiano', de: 'Deutsch', fr: 'Français',
        es: 'Español', pt: 'Português', ar: 'العربية', ru: 'Русский', zh: '简体中文', ja: '日本語' };
    var language = 'system';
    var locale;
    var selected;
    var controls = [];
    var edit;
    var held = false;
    var keyHandler;
    var input = byId('entry');
    var surface = byId('content');
    var tools = byId('utilities');

    function byId(id) { return document.getElementById(id); }

    function choose(tag) {
        language = Object.prototype.hasOwnProperty.call(tags, tag) ? tag : 'system';
        var device = (navigator.language || 'en').toLowerCase().split('-')[0];
        locale = language === 'system' ? device : language;
        if (!Object.prototype.hasOwnProperty.call(receiverStrings, locale)) { locale = 'en'; }
        document.documentElement.lang = locale;
    }

    try { choose(localStorage.getItem('language')); }
    catch (ignored) { choose('system'); }

    function setLanguage(tag) {
        choose(tag);
        try { localStorage.setItem('language', language); } catch (ignored) {}
    }

    function t(id) {
        return receiverStrings[locale][id] || receiverStrings.en[id] || '';
    }

    function format(key) {
        var values = arguments;
        return t(key).replace(/%(\d+)\$[sd]/g, function (_, i) { return values[+i]; });
    }

    function icon(parent, name, css) {
        var img = element(parent, 'img', 'icon ' + (css || ''));
        img.alt = '';
        img.src = 'ic_' + name + '.svg';
    }

    function picture(parent, image, kind, css) {
        var box = element(parent, 'span', 'art ' + (css || ''));
        icon(box, kind === 'live' ? 'live_tv' : kind, 'placeholder-icon');
        if (image) {
            var img = element(box, 'img', 'cover');
            img.alt = '';
            img.referrerPolicy = 'no-referrer';
            img.onload = function () { box.classList.add('loaded'); };
            img.onerror = function () { box.removeChild(img); };
            img.src = image;
        }
        return box;
    }

    function header(title, onBack, subtitle) {
        var brand = byId('brand');
        brand.textContent = '';
        if (onBack) {
            var node = button(brand, 'back', '', onBack, 'round');
            node.setAttribute('aria-label', t('back'));
            icon(node, 'arrow_back');
        } else {
            icon(brand, 'receiver', 'mark');
        }
        var copy = element(brand, 'div', 'heading');
        element(copy, 'div', 'truncate', title || 'IPTV Receiver').dir = 'auto';
        if (subtitle) { element(copy, 'div', 'subtitle truncate', subtitle).dir = 'auto'; }
    }

    function tool(id, glyph, label, action) {
        var node = button(tools, id, '', action, 'action utility');
        icon(node, glyph);
        element(node, 'span', 'truncate', label);
        return node;
    }

    function text(node, value) {
        var next = String(value);
        if (node.textContent !== next) { node.textContent = next; }
    }

    function element(parent, tag, className, value) {
        var node = document.createElement(tag);
        if (className) { node.className = className; }
        if (value !== undefined) { node.textContent = value; }
        parent.appendChild(node);
        return node;
    }

    function clear(title, back, subtitle) {
        controls = [];
        selected = null;
        surface.textContent = '';
        tools.textContent = '';
        header(title, title == null ? null : back, subtitle);
    }

    function focus(item) {
        if (!item || (selected === item && document.activeElement === item)) { return; }
        if (selected) { selected.classList.remove('focused'); }
        selected = item;
        selected.classList.add('focused');
        selected.focus();
    }

    function focusIfPresent(id) {
        var match = controls.find(function (node) { return node.name === id && !node.hidden; });
        if (match) { focus(match); }
        return !!match;
    }

    function select(id) {
        if (!focusIfPresent(id)) { focus(controls[0]); }
    }

    function button(parent, id, label, action, css) {
        var node = element(parent, 'button', css || 'action', label);
        node.type = 'button';
        node.tabIndex = -1;
        node.name = id;
        node.activate = action;
        node.addEventListener('click', function (event) {
            event.preventDefault();
            if (held || edit || document.body.classList.contains('full') ||
                    controls.indexOf(node) < 0) { return; }
            focus(node);
            action();
        });
        controls.push(node);
        return node;
    }

    // Geometric navigation allows either a remote or the Magic Remote pointer.
    function move(dx, dy) {
        if (!selected) { return; }
        var from = selected.getBoundingClientRect();
        var best;
        var distance = Infinity;
        controls.forEach(function (node) {
            if (node === selected || node.hidden) { return; }
            var to = node.getBoundingClientRect();
            var x = (to.left + to.right - from.left - from.right) / 2;
            var y = (to.top + to.bottom - from.top - from.bottom) / 2;
            var forward = x * dx + y * dy;
            if (forward < 10) { return; }
            var side = Math.abs(x * dy + y * dx);
            var overlaps = dx ? (to.top < from.bottom && to.bottom > from.top) :
                (to.left < from.right && to.right > from.left);
            var score = forward + side * 0.6 + (overlaps ? 0 : 1400);
            if (score < distance) { best = node; distance = score; }
        });
        if (best) { focus(best); }
    }

    function step(code, pageSize) {
        if (code === 38) { return -1; }
        if (code === 40) { return 1; }
        if (code === 33 || code === 427) { return -pageSize; }
        if (code === 34 || code === 428) { return pageSize; }
        return 0;
    }

    // Keep the selected season, sort order or genre visible in an eight-row window.
    function menu(host, options) {
        var cursor = options.index;
        function firstRow() { return Math.max(0, Math.min(cursor - 3, options.items.length - 8)); }
        function draw() {
            var top = firstRow();
            host.view(options.name + 's', options.back, function (code, focused) {
                var delta = step(code, 8);
                if (!delta) { return false; }
                if (code === 38 && !cursor) { select('back'); return true; }
                if (focused === 'back' && code === 40) { select(options.name + '-' + cursor); return true; }
                cursor = Math.max(0, Math.min(cursor + delta, options.items.length - 1));
                if (firstRow() === top) { select(options.name + '-' + cursor); }
                else { draw(); }
                return true;
            }, options.title);
            var panel = element(surface, 'div', 'choice-menu');
            options.items.slice(top, top + 8).forEach(function (item, offset) {
                var i = top + offset;
                var node = button(panel, options.name + '-' + i, '', function () {
                    options.choose(item, i);
                }, i === options.index ? 'row current' : 'row');
                element(node, 'span', 'title', options.label(item)).dir = 'auto';
                if (options.count) { element(node, 'span', 'indicator', options.count(item)); }
            });
            select(options.name + '-' + cursor);
        }
        draw();
    }

    function story(name, title, body, compact) {
        var section = element(surface, 'section', compact ? 'story short' : 'story');
        if (name) { element(section, 'div', 'eyebrow', name); }
        element(section, 'h1', '', title);
        if (body) { element(section, 'p', '', body); }
        if (!compact) { icon(surface, 'receiver', 'hero-mark'); }
        return section;
    }

    function editor(label, value, secret, callback) {
        edit = callback;
        byId('inputLabel').textContent = label;
        byId('editHint').textContent = 'OK    /    ' + t('back') + '  ·  ' + t('cancel');
        input.type = secret ? 'password' : 'text';
        input.maxLength = 512;
        input.value = value;
        byId('editor').hidden = false;
        input.focus();
        input.setSelectionRange(value.length, value.length);
    }

    function finishEdit(accept) {
        if (!edit) { return; }
        var callback = edit;
        edit = null;
        var value = input.value;
        input.value = '';
        input.blur();
        byId('editor').hidden = true;
        if (accept) { callback(value); }
        else if (selected) { focus(selected); }
    }

    input.addEventListener('blur', function () {
        if (edit) { finishEdit(!document.hidden); }
    });

    function keydown(event) {
        var code = event.keyCode;
        if (code === 13) {
            if (held || event.repeat) { event.preventDefault(); return; }
            held = true;
        }
        if (edit) {
            if (code === 13 || code === 461 || code === 27) {
                event.preventDefault();
                finishEdit(code === 13);
            }
            return;
        }
        if (document.hidden || !keyHandler) { return; }
        if ([13, 27, 37, 38, 39, 40, 461, 33, 34, 427, 428, 413, 415, 19, 417, 412].indexOf(code) < 0) {
            return;
        }
        event.preventDefault();
        if (keyHandler(code, selected ? selected.name : '')) { return; }
        if (code === 13 && selected) { selected.activate(); }
        if (code === 37) { move(-1, 0); }
        if (code === 39) { move(1, 0); }
        if (code === 38) { move(0, -1); }
        if (code === 40) { move(0, 1); }
    }

    function release() { held = false; }
    document.addEventListener('keydown', keydown, true);
    document.addEventListener('keyup', function (event) {
        if (event.keyCode === 13) { release(); }
    }, true);
    window.addEventListener('blur', release);
    return {
        byId: byId, element: element, text: text, button: button, select: select, focusIfPresent: focusIfPresent,
        icon: icon, picture: picture, tool: tool, format: format, menu: menu, step: step,
        clear: clear, story: story, editor: editor, finishEdit: finishEdit,
        onKey: function (fn) { keyHandler = fn; },
        selected: function () { return selected ? selected.name : ''; },
        surface: surface, tools: tools, t: t, languages: tags, setLanguage: setLanguage,
        language: function () { return language; },
        hint: function (s) { text(byId('hint'), s); }
    };
}());
