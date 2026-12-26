/* TV-only credential store. A connection and its opaque key commit together.
 * No raw key, password or account data goes into localStorage or the package. */
window.receiverVault = (function () {
    'use strict';
    var dbName = 'io.github.antocanza.iptvreceiver';
    var storeName = 'private';
    var recordName = 'sign-in';
    var aad = 'io.github.antocanza.iptvreceiver/sign-in/v1';

    function random(length) {
        return window.crypto.getRandomValues(new Uint8Array(length));
    }

    function fail(code) {
        var error = new Error(code);
        error.vault = code;
        return error;
    }

    function available() {
        try {
            return !!(window.indexedDB && window.crypto && window.crypto.subtle &&
                window.crypto.getRandomValues && window.TextEncoder && window.TextDecoder);
        } catch (ignored) {
            return false;
        }
    }

    // Open a fresh handle for each operation. In particular, never count a value
    // retained in JS memory as evidence of a successful round trip.
    function access(write, value) {
        return new Promise(function (resolve, reject) {
            var request = indexedDB.open(dbName, 1);
            var settled = false;
            var db;
            var timer = setTimeout(function () { finish(fail('storage')); }, 12000);
            function finish(error, result) {
                if (settled) { return; }
                settled = true;
                clearTimeout(timer);
                if (db) { db.close(); }
                if (error) { reject(error); } else { resolve(result); }
            }
            request.onblocked = request.onerror = function () { finish(fail('storage')); };
            request.onupgradeneeded = function () {
                request.result.createObjectStore(storeName);
            };
            request.onsuccess = function () {
                db = request.result;
                if (settled) { db.close(); return; }
                db.onversionchange = function () { db.close(); };
                var transaction;
                try {
                    transaction = db.transaction(storeName, write ? 'readwrite' : 'readonly');
                    var store = transaction.objectStore(storeName);
                    var operation = !write ? store.get(recordName) :
                        (value === null ? store.delete(recordName) : store.put(value, recordName));
                    transaction.oncomplete = function () { finish(null, operation.result); };
                    transaction.onabort = function () { finish(fail(write ? 'write' : 'storage')); };
                    // A timed-out transaction must not later overwrite a sign-out.
                    clearTimeout(timer);
                    timer = setTimeout(function () {
                        try { transaction.abort(); } catch (ignored) {}
                        finish(fail('storage'));
                    }, 12000);
                } catch (ignored) {
                    if (transaction) { try { transaction.abort(); } catch (unused) {} }
                    finish(fail(write ? 'write' : 'storage'));
                }
            };
        });
    }

    function usable(key) {
        return key && key.type === 'secret' && key.extractable === false &&
            key.algorithm && key.algorithm.name === 'AES-GCM' && key.algorithm.length === 256 &&
            key.usages.indexOf('encrypt') !== -1 && key.usages.indexOf('decrypt') !== -1;
    }

    function params(iv) {
        return { name: 'AES-GCM', iv: iv, additionalData: new TextEncoder().encode(aad), tagLength: 128 };
    }

    function read() {
        if (!available()) { return Promise.reject(fail('support')); }
        return access(false).then(function (record) {
            if (record === undefined) { return null; }
            if (!record || record.v !== 1) { throw fail('read'); }
            if (!usable(record.key) || !(record.iv instanceof Uint8Array) ||
                    record.iv.length !== 12 || !(record.blob instanceof ArrayBuffer)) {
                throw fail('read');
            }
            return window.crypto.subtle.decrypt(params(record.iv), record.key, record.blob)
                .then(function (plain) {
                    var bytes = new Uint8Array(plain);
                    try {
                        var data = JSON.parse(new TextDecoder('utf-8', { fatal: true }).decode(bytes));
                        if (!data || data.kind !== 'provider') {
                            throw fail('read');
                        }
                        return data;
                    } finally { bytes.fill(0); }
                }).catch(function () { throw fail('read'); });
        });
    }

    function save(data) {
        if (!available()) { return Promise.reject(fail('support')); }
        var encoded = JSON.stringify(data);
        var iv = random(12);
        // Generate a new non-exportable key on the TV for each new login.
        return window.crypto.subtle.generateKey({ name: 'AES-GCM', length: 256 }, false,
            ['encrypt', 'decrypt']).then(function (key) {
            if (!usable(key)) { throw fail('key'); }
            var plain = new TextEncoder().encode(encoded);
            var result = window.crypto.subtle.encrypt(params(iv), key, plain);
            plain.fill(0);
            return result.then(function (blob) {
                return access(true, { v: 1, key: key, iv: iv, blob: blob });
            });
        }).then(read).then(function (restored) {
            if (JSON.stringify(restored) !== encoded) { throw fail('read'); }
            return restored;
        }).catch(function (error) {
            throw error && error.vault ? error : fail('key');
        });
    }

    function clear() {
        return access(true, null).then(read).then(function (value) {
            if (value !== null) { throw fail('write'); }
        });
    }

    return { available: available, read: read, save: save, clear: clear };
}());
