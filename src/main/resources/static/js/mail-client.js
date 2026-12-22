/*
 * Вкладка "Почта". Письма хранит сервер HUB (/mail/box), эта страница их показывает и меняет.
 * Почтовый сервер не подключен: отправленное письмо остается в "Отправленных".
 * Ширина колонок и свернутые папки запоминаются в браузере.
 */
(function () {
    'use strict';
    var root = document.getElementById('mail-client');
    var panes = root && root.querySelector('.mail-panes');
    if (!panes) { return; }
    var L = root.dataset;
    var STORE = 'hub.mail.layout';
    var WIDTH = { folders: { start: 210, min: 150, max: 360 }, list: { start: 330, min: 220, max: 640 } };
    var ICONS = 56;      // ширина папок, свернутых до иконок
    var READ_MIN = 320;  // письму всегда остается место
    var MAX_FILE = 25 * 1024 * 1024;

    var rows = one(root, '[data-rows]');
    var editor = document.getElementById('mail-editor');
    var form = one(editor, 'form');
    var body = one(editor, '[data-edit]');
    var people = document.getElementById('me-people');
    var accounts = all('[data-account]').map(function (s) {
        return { id: +s.dataset.account, email: s.dataset.email, signature: s.dataset.signature, section: s };
    });
    var state = { account: accounts[0].id, folder: 'INBOX', folderId: null, filter: '', q: '', id: null };
    var boxes = { folders: [], counts: [] };
    var list = [];
    var picked = new Set();
    var opened = null;    // открытая цепочка
    var listTurn = 0;
    var readTurn = 0;
    var view = { folders: WIDTH.folders.start, list: WIDTH.list.start, icons: false, closed: [] };
    try { Object.assign(view, JSON.parse(localStorage.getItem(STORE) || '{}')); } catch (e) { /* раскладка по умолчанию */ }
    // На узком экране папки всегда свернуты до иконок (граница та же, что в app.css)
    var narrow = window.matchMedia('(max-width: 820px)');

    function one(from, selector) { return from.querySelector(selector); }
    function all(selector) { return Array.prototype.slice.call(root.querySelectorAll(selector)); }
    function toast(text, label, run) { if (window.hubToast) { window.hubToast(text, label, run); } }
    function remember() { try { localStorage.setItem(STORE, JSON.stringify(view)); } catch (e) { /* хранилище недоступно */ } }
    function initials(name) { return name.split(/[\s@.]+/).map(function (w) { return w.charAt(0); }).join('').slice(0, 2).toUpperCase() || '?'; }
    function account(id) { return accounts.find(function (a) { return a.id === id; }) || accounts[0]; }
    function escapeHtml(text) { var box = document.createElement('div'); box.textContent = text; return box.innerHTML; }
    function asHtml(text) { return escapeHtml(text).replace(/\n/g, '<br>'); }
    function label(template, value) { return template.replace('{0}', value); }
    function size(bytes) { return bytes < 1048576 ? Math.max(1, Math.round(bytes / 1024)) + ' КБ' : (bytes / 1048576).toFixed(1).replace('.', ',') + ' МБ'; }
    function when(value, full) {
        var at = new Date(value);
        var time = at.toLocaleTimeString('ru-RU', { hour: '2-digit', minute: '2-digit' });
        if (at.toDateString() === new Date().toDateString()) { return time; }
        var day = at.toLocaleDateString('ru-RU', { day: '2-digit', month: '2-digit', year: at.getFullYear() === new Date().getFullYear() ? undefined : 'numeric' });
        return full ? day + ' ' + time : day;
    }

    // ---------- сервер

    /** Запрос к /mail/box. Ошибку показывает сам, поэтому вызывающему достаточно остановиться. */
    function call(path, options) {
        options = options || {};
        var headers = { 'X-Requested-With': 'XMLHttpRequest' };
        var init = { credentials: 'same-origin', headers: headers };
        if (options.query) { path += '?' + params(options.query); }
        if (options.json || options.form || options.post) {
            var token = document.querySelector('meta[name="_csrf"]');
            headers[document.querySelector('meta[name="_csrf_header"]').content] = token.content;
            init.method = 'POST';
            if (options.json) { headers['Content-Type'] = 'application/json'; init.body = JSON.stringify(options.json); }
            if (options.form) { init.body = options.form instanceof FormData ? options.form : params(options.form); }
        }
        return fetch('/mail/box' + path, init).then(function (response) {
            if (response.ok && !response.redirected) {
                return response.text().then(function (text) { return text ? JSON.parse(text) : null; });
            }
            return response.json().catch(function () { return {}; }).then(function (answer) {
                throw new Error(response.status === 422 && answer.error ? answer.error : L.lFailed);
            });
        }).catch(function (error) {
            toast(error instanceof TypeError ? L.lFailed : error.message);
            throw error;
        });
    }
    function params(values) {
        var query = new URLSearchParams();
        Object.keys(values).forEach(function (key) {
            if (values[key] !== null && values[key] !== undefined && values[key] !== '') { query.set(key, values[key]); }
        });
        return query;
    }
    function quiet() { /* сообщение уже показано в call */ }

    // ---------- папки

    function loadBoxes() {
        return call('').then(function (data) { boxes = data; drawFolders(); drawMove(); });
    }

    function drawFolders() {
        accounts.forEach(function (a) {
            var open = view.closed.indexOf(a.id) < 0;
            one(a.section, '[data-toggle-account]').setAttribute('aria-expanded', String(open));
            one(a.section, '.mail-account-folders').hidden = !open;
            var custom = one(a.section, '[data-custom]');
            custom.replaceChildren.apply(custom, boxes.folders.filter(function (f) { return f.accountId === a.id; }).map(function (f) {
                var row = document.getElementById('mail-folder-row').content.firstElementChild.cloneNode(true);
                var button = one(row, '[data-folder]');
                button.dataset.folderId = f.id;
                button.title = f.name;
                one(row, '.mail-folder-name').textContent = f.name;
                return row;
            }));
            a.section.querySelectorAll('[data-folder]').forEach(function (b) {
                var id = b.dataset.folderId ? +b.dataset.folderId : null;
                var found = boxes.counts.find(function (c) { return c.accountId === a.id && c.folder === b.dataset.folder && (c.folderId || null) === id; });
                var count = found ? (found.folder === 'DRAFTS' ? found.total : found.folder === 'INBOX' || found.folder === 'CUSTOM' ? found.unread : 0) : 0;
                one(b, '[data-count]').textContent = count;
                one(b, '[data-count]').hidden = !count;
                if (a.id === state.account && b.dataset.folder === state.folder && id === state.folderId) { b.setAttribute('aria-current', 'true'); }
                else { b.removeAttribute('aria-current'); }
            });
        });
    }

    /** Куда можно перенести: готовые письма - во входящие, архив и свои папки этого ящика. */
    function drawMove() {
        var select = one(root, '[data-move]');
        var section = account(state.account).section;
        while (select.options.length > 1) { select.remove(1); }
        section.querySelectorAll('[data-folder]').forEach(function (b) {
            if (['INBOX', 'ARCHIVE', 'CUSTOM'].indexOf(b.dataset.folder) >= 0 && !b.hasAttribute('aria-current')) {
                select.add(new Option(one(b, '.mail-folder-name').textContent, b.dataset.folder + ':' + (b.dataset.folderId || '')));
            }
        });
        select.value = '';
    }

    function openFolder(accountId, folder, folderId) {
        state.account = accountId;
        state.folder = folder;
        state.folderId = folderId || null;
        state.id = null;
        opened = null;
        picked.clear();
        drawFolders();
        drawMove();
        drawLetter();
        return loadList();
    }

    // ---------- список

    function loadList(more) {
        var turn = ++listTurn;
        return call('/letters', { query: { account: state.account, folder: state.folder, folderId: state.folderId, q: state.q, filter: state.filter,
            offset: more ? list.length : 0 } }).then(function (data) {
            if (turn !== listTurn) { return; }
            list = more ? list.concat(data.rows.filter(function (r) { return !list.some(function (x) { return x.id === r.id; }); })) : data.rows;
            one(root, '[data-act=more]').hidden = !data.more;
            picked.forEach(function (id) { if (!list.some(function (r) { return r.id === id; })) { picked.delete(id); } });
            drawList();
        });
    }

    function drawList() {
        rows.replaceChildren.apply(rows, list.map(function (l) {
            var row = document.getElementById('mail-row').content.firstElementChild.cloneNode(true);
            var name = l.name || l.email || L.lNoRecipient;
            row.dataset.id = l.id;
            row.classList.toggle('unread', l.unread);
            row.classList.toggle('picked', picked.has(l.id));
            if (l.id === state.id) { row.setAttribute('aria-current', 'true'); }
            one(row, '[data-initials]').textContent = initials(name);
            one(row, '[data-pick]').checked = picked.has(l.id);
            one(row, '[data-name]').textContent = name;
            one(row, '[data-size]').textContent = l.size > 1 ? l.size : '';
            one(row, '[data-flag]').hidden = !l.flagged;
            one(row, '[data-clip]').hidden = !l.files;
            one(row, '[data-time]').textContent = when(l.at);
            one(row, '[data-subject]').textContent = l.subject || L.lNoSubject;
            one(row, '[data-preview]').textContent = l.preview;
            one(row, '[data-company]').textContent = l.company || '';
            one(row, '[data-company]').hidden = !l.company;
            return row;
        }));
        rows.classList.toggle('picking', picked.size > 0);
        one(root, '[data-empty]').hidden = list.length > 0;
        var every = one(root, '[data-select-all]');
        every.checked = list.length > 0 && picked.size === list.length;
        every.indeterminate = picked.size > 0 && picked.size < list.length;
        drawTools();
    }

    function drawTools() {
        var targets = selected();
        var drafts = state.folder === 'DRAFTS';
        all('.mail-tools [data-act]').forEach(function (b) {
            var act = b.dataset.act;
            if (act === 'folders' || act === 'new') { return; }
            if (act === 'reply' || act === 'replyAll' || act === 'forward') { b.disabled = !opened || picked.size > 0 || drafts; }
            else { b.disabled = !targets.length || (act === 'archive' && (drafts || state.folder === 'ARCHIVE')) || (act === 'trash' && state.folder === 'TRASH'); }
        });
        one(root, '[data-move]').disabled = !targets.length || drafts;
        var mark = one(root, '.mail-tools [data-act=unread]');
        one(mark, 'span').textContent = targets.some(function (r) { return r.unread; }) ? L.lRead : L.lUnread;
        mark.title = one(mark, 'span').textContent + ' (U)';
        one(root, '.mail-tools [data-act=flag]').setAttribute('aria-pressed', String(targets.length > 0 && targets.every(function (r) { return r.flagged; })));
        if (picked.size) {
            one(root, '[data-none]').textContent = L.lSelected + ': ' + picked.size;
        }
    }

    /** Отмеченные письма, а если отмеченных нет - открытое. */
    function selected() {
        return list.filter(function (r) { return picked.size ? picked.has(r.id) : r.id === state.id; });
    }

    function pick(id, on) {
        if (on) { picked.add(id); } else { picked.delete(id); }
        drawList();
    }

    // ---------- чтение

    function open(id, focus) {
        var turn = ++readTurn;
        return call('/letters/' + id).then(function (data) {
            if (turn !== readTurn) { return; }
            opened = data;
            state.id = id;
            panes.classList.add('reading');
            drawLetter();
            var row = list.find(function (r) { return r.id === id; });
            if (row && row.unread) {
                row.unread = false;
                call('/letters', { json: { ids: [id], action: 'READ' } }).then(loadBoxes).catch(quiet);
            }
            drawList();
            if (focus) { var b = one(rows, '[data-id="' + id + '"] [data-open]'); if (b) { b.focus(); } }
        });
    }

    function drawLetter() {
        var box = one(root, '[data-letter]');
        one(root, '[data-none]').hidden = !!opened;
        box.hidden = !opened;
        if (!opened) { panes.classList.remove('reading'); drawTools(); return; }
        var current = opened.letters.find(function (l) { return l.id === state.id; }) || opened.letters[0];
        one(box, '[data-subject]').textContent = current.subject || L.lNoSubject;
        var holder = one(box, '[data-letters]');
        holder.replaceChildren.apply(holder, opened.letters.map(function (l) { return letterCard(l, l === current); }));
        drawClient(box);
        drawTools();
    }

    function letterCard(l, expanded) {
        var card = document.getElementById('mail-letter').content.firstElementChild.cloneNode(true);
        var own = account(opened.account);
        var name = l.incoming ? l.name || l.email : L.lMe;
        var draft = l.folder === 'DRAFTS';
        card.dataset.letter = l.id;
        card.open = expanded;
        one(card, '[data-initials]').textContent = initials(l.incoming ? name : L.user);
        one(card, '[data-name]').textContent = draft ? l.name || l.to || L.lNoRecipient : name;
        one(card, '[data-time]').textContent = when(l.at, true);
        var address = one(card, '[data-address]');
        address.textContent = l.email;
        address.dataset.copyEmail = l.email;
        address.hidden = !l.email;
        one(card, '[data-to]').textContent = (l.incoming ? label(L.lToLine, l.to || own.email) : l.to && l.to !== l.email ? label(L.lToLine, l.to) : '')
            + (l.cc ? ' ' + label(L.lCcLine, l.cc) : '');
        var text = one(card, '[data-body]');
        text.innerHTML = l.html; // очищено на сервере (MailHtml): остаются только безопасные теги
        var preview = document.createElement('div');
        preview.innerHTML = l.html.replace(/<(br|\/p|\/div|\/li)\b[^>]*>/g, ' $&');
        one(card, '[data-preview]').textContent = preview.textContent.replace(/\s+/g, ' ').slice(0, 120);
        one(card, '[data-files]').replaceChildren.apply(one(card, '[data-files]'), l.files.map(function (f) {
            var link = document.createElement('a');
            link.href = '/mail/box/files/' + f.id;
            link.textContent = f.name + ', ' + size(f.size);
            return link;
        }));
        one(card, '[data-act=edit]').hidden = !draft;
        ['reply', 'replyAll', 'forward'].forEach(function (act) { one(card, '[data-act=' + act + ']').hidden = draft; });
        if (!draft && others(l).length < 1) { one(card, '[data-act=replyAll]').hidden = true; }
        one(card, '[data-act=example]').hidden = draft || l.incoming || l.folder === 'TRASH';
        return card;
    }

    function drawClient(box) {
        var known = opened.companies.length > 0 || opened.deal;
        one(box, '[data-client]').hidden = !known;
        one(box, '[data-unknown]').hidden = !opened.unknown;
        if (!known) { return; }
        var companies = one(box, '[data-companies]');
        companies.replaceChildren();
        opened.companies.forEach(function (c) {
            var link = document.createElement('a');
            link.href = '/crm/companies/' + c.id;
            link.textContent = c.name;
            companies.append(link, ' ');
        });
        var select = one(box, '[data-deal]');
        select.replaceChildren(new Option(L.lDeals, ''));
        opened.deals.forEach(function (d) { select.add(new Option(d.name, d.id)); });
        select.value = opened.deal ? opened.deal.id : '';
        one(box, '[data-deal-box]').hidden = !opened.deals.length;
        var link = one(box, '[data-deal-link]');
        link.hidden = !opened.deal;
        if (opened.deal) { link.href = '/crm/deals/' + opened.deal.id; }
    }

    // ---------- действия

    function refresh() { return Promise.all([loadList(), loadBoxes()]); }

    function change(action, folder, folderId) {
        var ids = selected().map(function (r) { return r.id; });
        if (!ids.length) { return; }
        var next = action === 'MOVE' && !picked.size ? neighbour() : null;
        call('/letters', { json: { ids: ids, action: action, folder: folder, folderId: folderId } }).then(function (places) {
            if (action === 'MOVE') {
                state.id = null;
                opened = null;
                picked.clear();
                drawLetter();
                toast(folder === 'TRASH' ? L.lTrashed : folder === 'ARCHIVE' ? L.lArchived : L.lMoved, L.lUndo, function () { undo(places); });
            }
            return refresh().then(function () { if (next && !narrow.matches && list.some(function (r) { return r.id === next; })) { return open(next); } });
        }).catch(quiet);
    }

    /** Возвращает письма туда, где они лежали: они могли быть в разных папках. */
    function undo(places) {
        var groups = {};
        places.forEach(function (p) { var key = p.folder + ':' + (p.folderId || ''); (groups[key] = groups[key] || []).push(p); });
        Promise.all(Object.keys(groups).map(function (key) {
            var g = groups[key];
            return call('/letters', { json: { ids: g.map(function (p) { return p.id; }), action: 'MOVE', folder: g[0].folder, folderId: g[0].folderId, exact: true } });
        })).then(refresh).catch(quiet);
    }

    function neighbour() {
        var at = list.findIndex(function (r) { return r.id === state.id; });
        var near = list[at + 1] || list[at - 1];
        return near ? near.id : null;
    }

    /** Остальные получатели письма, кроме собеседника и своего адреса. */
    function others(l) {
        var own = accounts.map(function (a) { return a.email.toLowerCase(); });
        return (l.to + ',' + l.cc).split(/[,;]/).map(function (s) { return s.replace(/^.*<([^<>]*)>$/, '$1').trim(); }).filter(function (s, i, every) {
            return s && every.indexOf(s) === i && own.indexOf(s.toLowerCase()) < 0 && s.toLowerCase() !== l.email.toLowerCase();
        });
    }

    function compose(act, l) {
        var own = account(l ? opened.account : state.account);
        var signature = '<br><br>' + asHtml(own.signature);
        if (act === 'new') { edit({ account: own.id, html: signature }); return; }
        if (act === 'edit') {
            edit({ id: l.id, account: own.id, to: l.to, cc: l.cc, bcc: l.bcc, subject: l.subject, html: l.html, files: l.files });
            return;
        }
        var quote = '<br><br><blockquote>' + escapeHtml((act === 'forward' ? L.lForwarded + ': ' : '') + (l.incoming ? l.name || l.email : L.user) + ', ' + when(l.at, true))
            + '<br><br>' + l.html + '</blockquote>';
        if (act === 'forward') {
            edit({ account: own.id, subject: prefix('Fwd: ', l.subject), html: signature + quote, forwardOf: l.id, files: l.files });
            if (l.files.length) { save(); }
        } else {
            edit({ account: own.id, to: l.email, cc: act === 'replyAll' ? others(l).join(', ') : '', subject: prefix('Re: ', l.subject), html: signature + quote, replyTo: l.id });
        }
    }
    function prefix(mark, subject) { return (subject.toLowerCase().indexOf(mark.toLowerCase()) === 0 ? subject : mark + subject).slice(0, 300); }

    // ---------- редактор: черновик сохраняется сам

    var draft = null;      // {id, replyTo, forwardOf, dirty}
    var timer = null;
    var saving = Promise.resolve();

    function edit(d) {
        draft = { id: d.id || null, replyTo: d.replyTo || null, forwardOf: d.forwardOf || null, dirty: false };
        form.elements.from.value = String(d.account);
        ['to', 'cc', 'bcc', 'subject'].forEach(function (key) { form.elements[key].value = d[key] || ''; });
        form.elements.template.value = '';
        body.innerHTML = d.html || '';
        showCopies(!!(d.cc || d.bcc));
        drawFiles(d.files || []);
        one(editor, '[data-materials]').hidden = true;
        one(editor, '[data-act=materials]').setAttribute('aria-expanded', 'false');
        one(editor, '[data-state]').textContent = '';
        hidePeople();
        editor.showModal();
        if (d.to) { body.focus(); window.getSelection().collapse(body, 0); } else { form.elements.to.focus(); }
    }
    function showCopies(on) { editor.querySelectorAll('[data-copy-row]').forEach(function (r) { r.hidden = !on; }); one(editor, '[data-act=copies]').hidden = on; }
    function fields() {
        return { id: draft.id, account: +form.elements.from.value, to: form.elements.to.value, cc: form.elements.cc.value, bcc: form.elements.bcc.value,
            subject: form.elements.subject.value, html: body.innerHTML, replyTo: draft.replyTo, forwardOf: draft.id ? null : draft.forwardOf };
    }
    function touched() {
        if (!draft) { return; }
        draft.dirty = true;
        clearTimeout(timer);
        timer = setTimeout(function () { save().catch(quiet); }, 1500);
    }
    /** Сохранения идут по очереди, чтобы новое письмо не создало два черновика. */
    function save() {
        var target = draft;
        clearTimeout(timer);
        saving = saving.catch(quiet).then(function () {
            if (draft !== target || (target.id && !target.dirty)) { return target.id; }
            target.dirty = false;
            one(editor, '[data-state]').textContent = L.lSaving;
            return call('/drafts', { json: fields() }).then(function (answer) {
                var created = !target.id;
                target.id = answer.id;
                one(editor, '[data-state]').textContent = L.lDraft;
                if (created && target.forwardOf) { return call('/letters/' + target.id).then(function (c) { drawFiles(c.letters.find(function (l) { return l.id === target.id; }).files); return target.id; }); }
                return target.id;
            }, function (error) { target.dirty = true; one(editor, '[data-state]').textContent = ''; throw error; });
        });
        return saving;
    }
    function finish() { clearTimeout(timer); draft = null; editor.close(); }

    function closeEditor() {
        var done = draft.dirty ? save() : saving;
        done.then(function () { finish(); return after(); }).catch(quiet);
    }
    /** После закрытия редактора список и открытое письмо могли измениться. */
    function after() {
        return refresh().then(function () {
            if (state.id && list.some(function (r) { return r.id === state.id; })) { return open(state.id); }
            if (state.id) { state.id = null; opened = null; drawLetter(); }
        });
    }
    function send() {
        clearTimeout(timer);
        var button = one(editor, '[data-act=send]');
        button.disabled = true;
        saving.catch(quiet).then(function () { return call('/send', { json: fields() }); }).then(function () {
            finish();
            toast(L.lSent);
            return after();
        }).catch(quiet).finally(function () { button.disabled = false; });
    }
    function discard() {
        if (!window.confirm(L.lDiscard)) { return; }
        clearTimeout(timer);
        var target = draft;
        saving.catch(quiet).then(function () { return target.id ? call('/drafts/' + target.id + '/delete', { post: true }) : null; })
            .then(function () { finish(); return after(); }).catch(quiet);
    }

    var files = [];
    function drawFiles(next) {
        files = next;
        one(editor, '[data-edit-files]').replaceChildren.apply(one(editor, '[data-edit-files]'), files.map(function (f) {
            var chip = document.createElement('span');
            var remove = document.createElement('button');
            remove.type = 'button';
            remove.className = 'link-btn';
            remove.textContent = '×';
            remove.setAttribute('aria-label', '× ' + f.name);
            remove.addEventListener('click', function () {
                call('/files/' + f.id + '/delete', { post: true }).then(function () { drawFiles(files.filter(function (x) { return x.id !== f.id; })); }).catch(quiet);
            });
            chip.append(f.name + ', ' + size(f.size) + ' ', remove);
            return chip;
        }));
    }
    function attach(chosen) {
        var target = draft;
        Array.prototype.slice.call(chosen).reduce(function (before, file) {
            return before.then(function () {
                if (file.size > MAX_FILE) { toast(L.lFileSize); return null; }
                var data = new FormData();
                data.append('file', file);
                return call('/drafts/' + target.id + '/files', { form: data }).then(function (saved) { if (draft === target) { drawFiles(files.concat(saved)); } });
            });
        }, target.id ? Promise.resolve() : save()).catch(quiet);
    }

    var lookup = 0;
    function materials(q) {
        var turn = ++lookup;
        call('/materials', { query: { q: q } }).then(function (found) {
            if (turn !== lookup) { return; }
            var box = one(editor, '[data-material-rows]');
            box.replaceChildren.apply(box, found.length ? found.map(function (m) {
                var b = document.createElement('button');
                b.type = 'button';
                b.className = 'link-btn';
                b.textContent = m.name;
                b.addEventListener('click', function () {
                    var target = draft;
                    (target.id ? Promise.resolve() : save()).then(function () { return call('/drafts/' + target.id + '/materials', { form: { file: m.id } }); })
                        .then(function (saved) { if (draft === target) { drawFiles(files.concat(saved)); } }).catch(quiet);
                });
                return b;
            }) : [L.lNoMaterials]);
        }).catch(quiet);
    }

    // Подсказка контактов: ищется последний адрес в строке
    var peopleField = null;
    var peopleTurn = 0;
    function hidePeople() {
        peopleTurn++;
        people.hidden = true;
        editor.querySelectorAll('[data-people]').forEach(function (f) { f.setAttribute('aria-expanded', 'false'); });
    }
    function suggest(field) {
        var q = field.value.split(/[,;]/).pop().trim();
        if (q.length < 2) { hidePeople(); return; }
        var turn = ++peopleTurn;
        call('/people', { query: { q: q } }).then(function (found) {
            if (turn !== peopleTurn || !found.length) { if (turn === peopleTurn) { hidePeople(); } return; }
            peopleField = field;
            people.replaceChildren.apply(people, found.map(function (p, i) {
                var b = document.createElement('button');
                b.type = 'button';
                b.className = 'link-btn';
                b.setAttribute('role', 'option');
                b.setAttribute('aria-selected', String(i === 0));
                b.dataset.email = p.email;
                b.dataset.person = p.name;
                b.textContent = p.name + ' - ' + p.email + ' (' + p.companyName + ')';
                return b;
            }));
            field.closest('.mail-row').after(people);
            field.setAttribute('aria-expanded', 'true');
            people.hidden = false;
        }).catch(quiet);
    }
    function choose(option) {
        var parts = peopleField.value.split(/[,;]/);
        parts.pop();
        peopleField.value = parts.map(function (s) { return s.trim(); }).concat(option.dataset.email).join(', ') + ', ';
        hidePeople();
        peopleField.focus();
        touched();
    }

    var companyOf = { name: '', deal: '' };
    function applyTemplate() {
        var option = form.elements.template.selectedOptions[0];
        if (!option.value) { return; }
        var email = form.elements.to.value.split(/[,;]/)[0].trim();
        (email.length > 1 ? call('/people', { query: { q: email } }) : Promise.resolve([])).then(function (found) {
            var person = found.find(function (p) { return p.email === email.toLowerCase(); });
            var talk = draft.replyTo && opened;
            companyOf.name = person ? person.companyName : talk && opened.companies.length ? opened.companies[0].name : '';
            companyOf.deal = talk && opened.deal ? opened.deal.name : '';
            var known = talk && opened.letters.find(function (l) { return l.email === email.toLowerCase(); });
            var values = { 'Имя': greeting(person ? person.name : known ? known.name : ''), 'Компания': companyOf.name, 'Сделка': companyOf.deal,
                'Подпись': account(+form.elements.from.value).signature };
            // Данных нет - метка остается в тексте, ее видно и нужно заполнить
            var fill = function (text) { return text.replace(/\{(Имя|Компания|Сделка|Подпись)\}/g, function (mark, key) { return values[key] || mark; }); };
            var quote = one(body, 'blockquote');
            var tail = quote ? '<br><br>' + quote.outerHTML : '';
            if (!draft.replyTo) { form.elements.subject.value = fill(option.dataset.subject).slice(0, 300); }
            body.innerHTML = asHtml(fill(option.dataset.body)) + tail;
            touched();
        }).catch(quiet);
    }
    /** То же правило, что в MailText.greeting: имя и отчество, если отчество узнается. */
    function greeting(full) {
        var w = full.trim().split(/\s+/);
        var patronymic = /^[А-Яа-яЁё]{2,}(вич|ьич|мич|тич|вна|ична)$/;
        return w.length === 3 && patronymic.test(w[2]) ? w[1] + ' ' + w[2] : w.length === 3 && patronymic.test(w[1]) ? w[0] + ' ' + w[1] : full;
    }

    // Смена ящика меняет подпись, если ее не правили
    var fromBefore = null;
    form.elements.from.addEventListener('focus', function () { fromBefore = account(+form.elements.from.value); });
    form.elements.from.addEventListener('change', function () {
        var next = account(+form.elements.from.value);
        if (fromBefore && fromBefore.signature) {
            var probe = document.createElement('div');
            probe.innerHTML = asHtml(fromBefore.signature);
            var at = body.innerHTML.indexOf(probe.innerHTML);
            if (at >= 0) { body.innerHTML = body.innerHTML.slice(0, at) + asHtml(next.signature) + body.innerHTML.slice(at + probe.innerHTML.length); }
        }
        fromBefore = next;
        touched();
    });

    // ---------- окна "Контакт" и "Папка"

    var contactDialog = document.getElementById('mail-contact');
    var folderDialog = document.getElementById('mail-folder-dialog');
    var folderEdit = null;

    function askContact() {
        var from = opened.letters.find(function (l) { return l.incoming; });
        call('/companies').then(function (companies) {
            var f = one(contactDialog, 'form');
            f.elements.company.replaceChildren(new Option('', ''));
            companies.forEach(function (c) { f.elements.company.add(new Option(c.name, c.id)); });
            f.elements.name.value = from.name;
            f.elements.position.value = '';
            contactDialog.dataset.letter = from.id;
            contactDialog.showModal();
        }).catch(quiet);
    }
    one(contactDialog, 'form').addEventListener('submit', function (event) {
        if (event.submitter && event.submitter.value === 'cancel') { return; }
        event.preventDefault();
        var f = event.target;
        call('/letters/' + contactDialog.dataset.letter + '/contact', { form: { company: f.elements.company.value, name: f.elements.name.value, position: f.elements.position.value } })
            .then(function (data) { contactDialog.close(); opened = data; drawLetter(); toast(L.lContactAdded); return loadList(); }).catch(quiet);
    });

    function askFolder(accountId, folder) {
        folderEdit = { account: accountId, folder: folder };
        one(folderDialog, '[name=name]').value = folder ? folder.name : '';
        one(folderDialog, '[data-folder-delete]').hidden = !folder;
        folderDialog.showModal();
    }
    one(folderDialog, 'form').addEventListener('submit', function (event) {
        var value = event.submitter ? event.submitter.value : 'save';
        if (value === 'cancel') { return; }
        event.preventDefault();
        var folder = folderEdit.folder;
        if (value === 'delete' && !window.confirm(L.lFolderDelete)) { return; }
        var name = one(folderDialog, '[name=name]').value;
        (value === 'delete' ? call('/folders/' + folder.id + '/delete', { post: true })
            : call(folder ? '/folders/' + folder.id : '/folders', { form: { account: folderEdit.account, name: name } })).then(function () {
            folderDialog.close();
            return loadBoxes().then(function () { return value === 'delete' && state.folderId === folder.id ? openFolder(folderEdit.account, 'INBOX') : loadList(); });
        }).catch(quiet);
    });

    // ---------- события

    function letterOf(node) {
        var card = node.closest('[data-letter]');
        var id = card && card.dataset.letter ? +card.dataset.letter : state.id;
        return opened && (opened.letters.find(function (l) { return l.id === id; }) || opened.letters[0]);
    }
    function act(name, node) {
        if (name === 'folders') { view.icons = !view.icons; remember(); drawLayout(); }
        else if (name === 'new') { compose('new'); }
        else if (name === 'back') { panes.classList.remove('reading'); }
        else if (name === 'more') { loadList(true).catch(quiet); }
        else if (name === 'trash') { change('MOVE', 'TRASH'); }
        else if (name === 'archive') { change('MOVE', 'ARCHIVE'); }
        else if (name === 'flag') { change(selected().every(function (r) { return r.flagged; }) ? 'UNFLAG' : 'FLAG'); }
        else if (name === 'unread') { change(selected().some(function (r) { return r.unread; }) ? 'READ' : 'UNREAD'); }
        else if (['reply', 'replyAll', 'forward', 'edit'].indexOf(name) >= 0) { var l = letterOf(node); if (l) { compose(name, l); } }
        else if (name === 'example') {
            call('/letters/' + letterOf(node).id + '/example-reply', { post: true }).then(function () { toast(L.lReply); return after(); }).catch(quiet);
        } else if (name === 'contact') { askContact(); }
        else if (name === 'addFolder') { askFolder(+node.closest('[data-account]').dataset.account, null); }
        else if (name === 'editFolder') {
            var id = +one(node.parentElement, '[data-folder]').dataset.folderId;
            askFolder(+node.closest('[data-account]').dataset.account, boxes.folders.find(function (f) { return f.id === id; }));
        } else if (name === 'copies') { showCopies(true); form.elements.cc.focus(); }
        else if (name === 'file') { one(editor, '[data-file]').click(); }
        else if (name === 'materials') {
            var panel = one(editor, '[data-materials]');
            panel.hidden = !panel.hidden;
            node.setAttribute('aria-expanded', String(!panel.hidden));
            if (!panel.hidden) { materials(one(editor, '[data-material-search]').value); one(editor, '[data-material-search]').focus(); }
        } else if (name === 'discard') { discard(); } else if (name === 'close') { closeEditor(); } else if (name === 'send') { send(); }
    }

    root.addEventListener('click', function (event) {
        var b = event.target.closest('button');
        if (!b || b.disabled) { return; }
        var d = b.dataset;
        if (d.act) { act(d.act, b); }
        else if (d.folder) { openFolder(+b.closest('[data-account]').dataset.account, d.folder, d.folderId ? +d.folderId : null).catch(quiet); }
        else if ('open' in d) {
            var id = +b.closest('[data-id]').dataset.id;
            if (event.ctrlKey || event.metaKey) { pick(id, !picked.has(id)); } else { picked.clear(); open(id, true).catch(quiet); }
        } else if ('filter' in d) {
            state.filter = d.filter;
            all('[data-filter]').forEach(function (f) { f.setAttribute('aria-pressed', String(f === b)); });
            loadList().catch(quiet);
        } else if ('toggleAccount' in d) {
            var account = +b.closest('[data-account]').dataset.account;
            view.closed = view.closed.indexOf(account) < 0 ? view.closed.concat(account) : view.closed.filter(function (a) { return a !== account; });
            remember();
            drawFolders();
        } else if (d.email) { choose(b); } else if (d.format) {
            var value = null;
            if (d.format === 'createLink') {
                value = window.prompt(L.lLink, 'https://');
                if (!value || !/^(https?:\/\/|mailto:)\S+$/i.test(value)) { return; }
            }
            document.execCommand(d.format, false, value);
            touched();
        }
    });
    // Кнопки оформления не должны снимать выделение в тексте
    one(editor, '.mail-format').addEventListener('mousedown', function (event) { if (event.target.closest('[data-format]')) { event.preventDefault(); } });
    root.addEventListener('change', function (event) {
        var t = event.target;
        if ('pick' in t.dataset) { pick(+t.closest('[data-id]').dataset.id, t.checked); }
        else if ('selectAll' in t.dataset) { picked = new Set(t.checked ? list.map(function (r) { return r.id; }) : []); drawList(); }
        else if ('move' in t.dataset && t.value) { var to = t.value.split(':'); change('MOVE', to[0], to[1] ? +to[1] : null); t.value = ''; }
        else if ('deal' in t.dataset) {
            call('/letters/' + state.id + '/deal', { form: { deal: t.value } }).then(function (data) { opened = data; drawLetter(); }).catch(quiet);
        } else if ('file' in t.dataset) { attach(t.files); t.value = ''; }
        else if (t === form.elements.template) { applyTemplate(); }
    });
    var searchTimer = null;
    one(root, '[data-search]').addEventListener('input', function (event) {
        state.q = event.target.value;
        clearTimeout(searchTimer);
        searchTimer = setTimeout(function () { loadList().catch(quiet); }, 200);
    });
    var materialTimer = null;
    editor.addEventListener('input', function (event) {
        var t = event.target;
        if ('materialSearch' in t.dataset) {
            clearTimeout(materialTimer);
            materialTimer = setTimeout(function () { materials(t.value); }, 200);
            return;
        }
        if (t.type === 'file' || t.tagName === 'SELECT') { return; }
        if ('people' in t.dataset) { suggest(t); }
        touched();
    });
    editor.addEventListener('keydown', function (event) {
        if (people.hidden) { return; }
        var options = Array.prototype.slice.call(people.children);
        var at = options.findIndex(function (o) { return o.getAttribute('aria-selected') === 'true'; });
        if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
            var next = (at + (event.key === 'ArrowDown' ? 1 : options.length - 1)) % options.length;
            options.forEach(function (o, i) { o.setAttribute('aria-selected', String(i === next)); });
            options[next].scrollIntoView({ block: 'nearest' });
        } else if (event.key === 'Enter') { choose(options[at]); } else if (event.key === 'Escape') { hidePeople(); } else { return; }
        event.preventDefault();
        event.stopPropagation();
    });
    editor.addEventListener('cancel', function (event) { event.preventDefault(); if (draft) { closeEditor(); } });
    form.addEventListener('submit', function (event) { event.preventDefault(); });
    // Из Word и с сайтов вставляется только текст: чужое оформление в письме не нужно
    body.addEventListener('paste', function (event) {
        if (event.clipboardData.files.length) { event.preventDefault(); attach(event.clipboardData.files); return; }
        event.preventDefault();
        document.execCommand('insertText', false, event.clipboardData.getData('text/plain'));
    });
    editor.addEventListener('dragover', function (event) { if (event.dataTransfer.types.indexOf('Files') >= 0) { event.preventDefault(); } });
    editor.addEventListener('drop', function (event) { if (event.dataTransfer.files.length) { event.preventDefault(); attach(event.dataTransfer.files); } });
    window.addEventListener('beforeunload', function (event) { if (draft && draft.dirty) { event.preventDefault(); } });

    // Перетаскивание письма в папку
    var dragged = null;
    rows.addEventListener('dragstart', function (event) {
        var id = +event.target.closest('[data-id]').dataset.id;
        dragged = picked.has(id) ? null : id;
        event.dataTransfer.setData('text/plain', '');
        event.dataTransfer.effectAllowed = 'move';
        rows.dataset.dragging = 'true';
    });
    rows.addEventListener('dragend', function () { delete rows.dataset.dragging; all('.mail-folder.drop').forEach(function (b) { b.classList.remove('drop'); }); });
    function dropTarget(event) {
        var b = event.target.closest('[data-folder]');
        var ok = b && rows.dataset.dragging && +b.closest('[data-account]').dataset.account === state.account && !b.hasAttribute('aria-current')
            && (b.dataset.folder === 'TRASH' || (state.folder !== 'DRAFTS' && ['INBOX', 'ARCHIVE', 'CUSTOM'].indexOf(b.dataset.folder) >= 0));
        return ok ? b : null;
    }
    var folders = one(root, '.mail-folders');
    folders.addEventListener('dragover', function (event) {
        var b = dropTarget(event);
        all('.mail-folder.drop').forEach(function (f) { if (f !== b) { f.classList.remove('drop'); } });
        if (b) { event.preventDefault(); b.classList.add('drop'); }
    });
    folders.addEventListener('drop', function (event) {
        var b = dropTarget(event);
        if (!b) { return; }
        event.preventDefault();
        if (dragged) { picked = new Set([dragged]); }
        change('MOVE', b.dataset.folder, b.dataset.folderId ? +b.dataset.folderId : null);
    });

    // Клавиши работают по месту на клавиатуре, раскладка не важна
    var KEYS = { KeyN: 'new', KeyR: 'reply', KeyF: 'forward', KeyE: 'archive', KeyS: 'flag', KeyU: 'unread', Delete: 'trash' };
    document.addEventListener('keydown', function (event) {
        if (event.ctrlKey || event.metaKey || event.altKey || event.defaultPrevented || document.querySelector('dialog[open]')
            || event.target.closest('input:not([type=checkbox]), textarea, select, [contenteditable=true], [role=separator]')) { return; }
        if ((event.key === 'ArrowDown' || event.key === 'ArrowUp') && (event.target === document.body || rows.contains(event.target)) && list.length) {
            event.preventDefault();
            var at = list.findIndex(function (r) { return r.id === state.id; });
            var next = list[Math.max(0, Math.min(list.length - 1, at + (event.key === 'ArrowDown' ? 1 : -1)))];
            if (next.id !== state.id) { open(next.id, true).catch(quiet); }
            return;
        }
        var name = event.code === 'KeyR' && event.shiftKey ? 'replyAll' : event.shiftKey ? null : KEYS[event.code];
        var button = name && one(root, '.mail-tools [data-act=' + name + ']');
        if (button && !button.disabled) { event.preventDefault(); act(name, button); }
    });

    // ---------- границы колонок: мышь, клавиатура, двойной клик возвращает исходную ширину

    function drawLayout() {
        panes.style.setProperty('--mail-folders', view.folders + 'px');
        panes.style.setProperty('--mail-list', view.list + 'px');
        panes.classList.toggle('icons', !!view.icons || narrow.matches);
        one(root, '[data-act=folders]').setAttribute('aria-pressed', String(!!view.icons));
    }
    function resize(key, width) {
        var limit = WIDTH[key];
        if (key === 'folders') {
            view.icons = width < (limit.min + ICONS) / 2;
            if (view.icons) { drawLayout(); return; }
        }
        var other = key === 'folders' ? view.list : (view.icons ? ICONS : view.folders);
        var free = panes.clientWidth - READ_MIN - 20 - other;
        view[key] = Math.round(Math.max(limit.min, Math.min(limit.max, free, width)));
        drawLayout();
    }
    all('[data-split]').forEach(function (split) {
        var key = split.dataset.split;
        var column = one(root, key === 'folders' ? '.mail-folders' : '.mail-list');
        split.addEventListener('pointerdown', function (event) {
            event.preventDefault();
            split.setPointerCapture(event.pointerId);
            var from = event.clientX;
            var width = column.offsetWidth;
            split.classList.add('active');
            function move(e) { resize(key, width + e.clientX - from); }
            split.addEventListener('pointermove', move);
            split.addEventListener('lostpointercapture', function () {
                split.removeEventListener('pointermove', move);
                split.classList.remove('active');
                remember();
            }, { once: true });
        });
        split.addEventListener('dblclick', function () { resize(key, WIDTH[key].start); remember(); });
        split.addEventListener('keydown', function (event) {
            if (event.key !== 'ArrowLeft' && event.key !== 'ArrowRight') { return; }
            event.preventDefault();
            var step = event.key === 'ArrowLeft' ? -20 : 20;
            if (key === 'folders' && view.icons) { if (step > 0) { resize(key, WIDTH.folders.min); } }
            else if (key === 'folders' && step < 0 && view.folders <= WIDTH.folders.min) { resize(key, ICONS); }
            else { resize(key, view[key] + step); }
            remember();
        });
    });
    narrow.addEventListener('change', drawLayout);
    drawLayout();

    // ---------- начало: ссылка из карточки CRM открывает нужное письмо

    var wanted = +new URLSearchParams(window.location.search).get('letter');
    loadBoxes().then(function () {
        if (!wanted) { return loadList(); }
        return call('/letters/' + wanted).then(function (data) {
            var letter = data.letters.find(function (l) { return l.id === wanted; });
            state.account = data.account;
            state.folder = letter.folder;
            state.folderId = data.folderId || null;
            drawFolders();
            drawMove();
            return loadList().then(function () { return open(wanted); });
        }, function () { return loadList(); });
    }).catch(quiet);
})();
