/* Account-scoped references only. Re-resolve every title through the current
 * parental policy before listing it. Never persist provider media or text. */
window.receiverLibrary = (function () {
    'use strict';
    function identity(connection) {
        var value = new TextEncoder().encode(connection.server + '\0' + connection.user);
        return window.crypto.subtle.digest('SHA-256', value).then(function (digest) {
            return Array.prototype.map.call(new Uint8Array(digest), function (b) {
                return ('0' + b.toString(16)).slice(-2);
            }).join('');
        });
    }

    function open(connection) {
        return identity(connection).then(function (key) {
            return new Promise(function (resolve, reject) {
                var db = indexedDB.open('iptv-receiver-library', 1);
                db.onupgradeneeded = function () { db.result.createObjectStore('accounts'); };
                db.onerror = db.onblocked = function () { reject(new Error('library')); };
                db.onsuccess = function () {
                    var handle = db.result;
                    var read = handle.transaction('accounts').objectStore('accounts').get(key);
                    read.onerror = function () { handle.close(); reject(new Error('library')); };
                    read.onsuccess = function () {
                        var saved = read.result || { version: 1, items: [] };
                        if (saved.version !== 1 || !Array.isArray(saved.items)) {
                            handle.close();
                            reject(new Error('library'));
                            return;
                        }
                        resolve(create(saved.items, handle, key));
                    };
                };
            });
        }).catch(function () { return create([], null); });
    }

    function create(items, db, key) {
        var failed = !db;
        // Keep the persisted v1 array. Look up visible cards and episodes
        // without walking the account's entire history on each key press.
        var records = Object.create(null), recent = Object.create(null);
        function itemKey(item) {
            return item.kind + ':' + item.id + ':' + item.category;
        }
        function index(row) {
            if (!row) { return; }
            var id = itemKey(row);
            records[row.episode + ':' + id] = row;
            if (row.played && (!recent[id] || row.played > recent[id].played)) { recent[id] = row; }
        }
        items.forEach(index);
        function record(item, episode) {
            return records[(episode ? episode.id : '') + ':' + itemKey(item)];
        }
        function save(item, episode, update) {
            if (failed || !db) { return false; }
            var row = record(item, episode);
            if (!row) {
                row = { id: item.id, category: item.category, kind: item.kind, episode: episode ? episode.id : '' };
                items.push(row);
            }
            update(row);
            index(row);
            try {
                var transaction = db.transaction('accounts', 'readwrite');
                transaction.onabort = function () { failed = true; };
                transaction.objectStore('accounts').put({ version: 1, items: items }, key);
                return true;
            } catch (ignored) { failed = true; return false; }
        }
        function entries(favourites) {
            var now = Date.now(), seen = Object.create(null);
            var field = favourites ? 'saved' : 'played';
            return items.filter(function (row) {
                if (!row || ['live','movie','series'].indexOf(row.kind) === -1 ||
                        !/^\d+$/.test(row.id) || !row.category) { return false; }
                return favourites ? !!row.saved : row.played > now - (row.kind === 'live' ? 10 : 180) * 86400000;
            }).sort(function (a,b) { return b[field] - a[field]; }).filter(function (row) {
                var id = row.kind + ':' + row.id;
                if (seen[id]) { return false; }
                seen[id] = true;
                return true;
            });
        }
        return {
            close: function () { if (db) { db.close(); db = null; } },
            entries: entries, record: record,
            latest: function (item) { return recent[itemKey(item)]; },
            starred: function (item) { var row = record(item); return !!(row && row.saved); },
            star: function (item) {
                return save(item, null, function (row) { row.saved = row.saved ? 0 : Date.now(); });
            },
            mark: function (item, ep) {
                return save(item, ep, function (row) { row.watched = !row.watched; row.position = 0; });
            },
            update: function (item, ep, position, duration, ended) {
                return save(item, ep, function (row) {
                    row.played = Date.now();
                    if (item.kind === 'live') { return; }
                    if (ended || (isFinite(duration) && duration > 0 && position >= duration * 0.95)) {
                        row.watched = true;
                        row.position = 0;
                    } else if (position >= 5) { row.position = Math.floor(position); }
                    if (isFinite(duration) && duration > 0) { row.duration = Math.floor(duration); }
                });
            },
            failed: function () { return failed; }
        };
    }

    return { open: open };
}());
