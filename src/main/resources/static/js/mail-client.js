/*
 * Вкладка "Почта" в тестовом режиме. Письма-примеры берутся из mail-demo.js и меняются только в памяти страницы:
 * на сервер и в почту ничего не уходит, после обновления страницы примеры возвращаются.
 * Ширина колонок и свернутые папки запоминаются в браузере.
 */
(function () {
    'use strict';
    var root = document.getElementById('mail-client');
    var demo = window.hubMailDemo;
    if (!root || !demo) { return; }
    var L = root.dataset;
    var STORE = 'hub.mail.layout';
    var WIDTH = { folders: { start: 210, min: 150, max: 360 }, list: { start: 330, min: 220, max: 640 } };
    var ICONS = 56;      // ширина папок, свернутых до иконок
    var READ_MIN = 320;  // письму всегда остается место
    var letters = demo.letters.map(function (letter, i) { return Object.assign({ id: i + 1 }, letter); });
    var nextId = letters.length + 1;
    var state = { account: 0, folder: 'inbox', id: null, filter: 'all', query: '' };
    var view = { folders: WIDTH.folders.start, list: WIDTH.list.start, icons: false, closed: [] };
    try { Object.assign(view, JSON.parse(localStorage.getItem(STORE) || '{}')); } catch (e) { /* раскладка по умолчанию */ }

    // На узком экране папки всегда свернуты до иконок (граница та же, что в app.css)
    var narrow = window.matchMedia('(max-width: 820px)');
    var panes = one(root, '.mail-panes');
    var rows = one(root, '[data-rows]');
    var editor = document.getElementById('mail-editor');
    var form = one(editor, 'form');
    var editing = null;

    function one(from, selector) { return from.querySelector(selector); }
    function all(selector) { return Array.prototype.slice.call(root.querySelectorAll(selector)); }
    function toast(text) { if (window.hubToast) { window.hubToast(text); } }
    function remember() { try { localStorage.setItem(STORE, JSON.stringify(view)); } catch (e) { /* хранилище недоступно */ } }
    function initials(name) { return name.split(' ').map(function (w) { return w.charAt(0); }).join('').slice(0, 2) || '?'; }
    function first(name) { return name.split(' ')[0]; }
    function current() { return letters.find(function (l) { return l.id === state.id; }); }

    function visible() {
        var query = state.query.trim().toLowerCase();
        return letters.filter(function (l) {
            return l.account === state.account && l.folder === state.folder
                && (state.filter === 'all' || (state.filter === 'unread' ? l.unread : l.client))
                && (l.name + ' ' + l.email + ' ' + l.subject + ' ' + l.body).toLowerCase().indexOf(query) >= 0;
        });
    }

    function drawList() {
        var found = visible();
        rows.replaceChildren.apply(rows, found.map(function (l) {
            var row = document.getElementById('mail-row').content.firstElementChild.cloneNode(true);
            var name = l.name || L.lNoRecipient;
            row.dataset.id = l.id;
            row.classList.toggle('unread', !!l.unread);
            if (l.id === state.id) { row.setAttribute('aria-current', 'true'); }
            one(row, '[data-initials]').textContent = initials(name);
            one(row, '[data-name]').textContent = name;
            one(row, '[data-flag]').hidden = !l.flag;
            one(row, '[data-time]').textContent = l.time;
            one(row, '[data-subject]').textContent = l.subject || L.lNoSubject;
            one(row, '[data-preview]').textContent = l.body.replace(/\s+/g, ' ');
            one(row, '[data-company]').textContent = l.client ? demo.deal.company : '';
            one(row, '[data-company]').hidden = !l.client;
            return row;
        }));
        one(root, '[data-empty]').hidden = found.length > 0;
    }

    function drawLetter() {
        var l = current();
        one(root, '[data-none]').hidden = !!l;
        var box = one(root, '[data-letter]');
        box.hidden = !l;
        all('.mail-tools [data-act]').forEach(function (b) {
            if (b.dataset.act !== 'folders' && b.dataset.act !== 'new') {
                b.disabled = !l || (l.folder === 'drafts' && (b.dataset.act === 'reply' || b.dataset.act === 'forward')) || l.folder === b.dataset.act;
            }
        });
        if (!l) { panes.classList.remove('reading'); return; }
        var draft = l.folder === 'drafts';
        one(box, '[data-subject]').textContent = l.subject || L.lNoSubject;
        one(box, '[data-initials]').textContent = initials(l.name || L.lNoRecipient);
        one(box, '[data-name]').textContent = l.name || L.lNoRecipient;
        var address = one(box, '[data-address]');
        address.textContent = l.email;
        address.dataset.copyEmail = l.email;
        address.hidden = !l.email;
        one(box, '[data-time]').textContent = l.time;
        one(box, '[data-client]').hidden = !l.client;
        one(box, '[data-company]').textContent = demo.deal.company;
        one(box, '[data-deal]').textContent = demo.deal.name;
        one(box, '[data-body]').textContent = l.body;
        one(box, '[data-files]').replaceChildren.apply(one(box, '[data-files]'), l.files.map(function (file) {
            var chip = document.createElement('span');
            chip.textContent = file;
            return chip;
        }));
        one(box, '.actions [data-act=edit]').hidden = !draft;
        one(box, '.actions [data-act=reply]').hidden = draft;
        one(box, '.actions [data-act=forward]').hidden = draft;
        one(root, '.mail-tools [data-act=unread] span').textContent = l.unread ? L.lRead : L.lUnread;
        one(root, '.mail-tools [data-act=flag]').setAttribute('aria-pressed', String(!!l.flag));
    }

    function drawFolders() {
        all('[data-account]').forEach(function (section) {
            var account = +section.dataset.account;
            var open = view.closed.indexOf(account) < 0;
            one(section, '[data-toggle-account]').setAttribute('aria-expanded', String(open));
            one(section, '.mail-account-folders').hidden = !open;
            section.querySelectorAll('[data-folder]').forEach(function (b) {
                var folder = b.dataset.folder;
                var count = letters.filter(function (l) {
                    return l.account === account && l.folder === folder && (folder === 'drafts' || (folder === 'inbox' && l.unread));
                }).length;
                one(b, '[data-count]').textContent = count;
                one(b, '[data-count]').hidden = !count;
                if (account === state.account && folder === state.folder) { b.setAttribute('aria-current', 'true'); } else { b.removeAttribute('aria-current'); }
            });
        });
    }

    function drawLayout() {
        panes.style.setProperty('--mail-folders', view.folders + 'px');
        panes.style.setProperty('--mail-list', view.list + 'px');
        panes.classList.toggle('icons', !!view.icons || narrow.matches);
        one(root, '[data-act=folders]').setAttribute('aria-pressed', String(!!view.icons));
    }

    function draw() { drawFolders(); drawList(); drawLetter(); }

    function openFolder(account, folder, id) {
        state.account = account;
        state.folder = folder;
        state.id = id || null;
        draw();
    }

    function edit(fields) {
        editing = fields.id || null;
        form.elements.from.value = String(fields.account === undefined ? state.account : fields.account);
        form.elements.to.value = fields.to || '';
        form.elements.subject.value = fields.subject || '';
        form.elements.body.value = fields.body || '';
        form.elements.template.value = '';
        editor.showModal();
        (fields.to ? form.elements.body : form.elements.to).focus();
        form.elements.body.setSelectionRange(0, 0);
    }

    function save(folder) {
        var to = form.elements.to.value.trim();
        if (folder === 'sent' && !/^\S+@\S+$/.test(to)) {
            toast(L.lNeedAddress);
            form.elements.to.focus();
            return;
        }
        var person = demo.people.find(function (p) { return p.email === to; });
        var old = letters.find(function (l) { return l.id === editing; });
        letters = letters.filter(function (l) { return l !== old; });
        var letter = { id: nextId++, account: +form.elements.from.value, folder: folder, name: person ? person.name : to, email: to,
            subject: form.elements.subject.value.trim(), body: form.elements.body.value, client: !!person, files: old ? old.files : [],
            time: new Date().toLocaleTimeString('ru-RU', { hour: '2-digit', minute: '2-digit' }) };
        letters.unshift(letter);
        editor.close();
        if (folder === 'drafts') { openFolder(letter.account, folder, letter.id); } else { if (old) { state.id = null; } draw(); }
        toast(folder === 'sent' ? L.lSent : L.lDraft);
    }

    function act(name) {
        var l = current();
        if (name === 'folders') { view.icons = !view.icons; remember(); drawLayout(); return; }
        if (name === 'new') { edit({ body: '\n\n' + L.user }); return; }
        if (name === 'back') { panes.classList.remove('reading'); return; }
        if (!l) { return; }
        if (name === 'reply') {
            edit({ account: l.account, to: l.email, subject: /^re:/i.test(l.subject) ? l.subject : 'Re: ' + l.subject,
                body: first(l.name) + ', ' + L.lHello + '\n\n\n\n' + L.user + '\n\n' + l.name + ', ' + l.time + ':\n' + l.body.replace(/^/gm, '> ') });
        } else if (name === 'forward') {
            edit({ account: l.account, subject: 'Fwd: ' + l.subject, body: '\n\n' + L.user + '\n\n' + L.lForwarded + ' (' + l.name + '):\n' + l.body });
        } else if (name === 'edit') {
            edit({ id: l.id, account: l.account, to: l.email, subject: l.subject, body: l.body });
        } else if (name === 'archive' || name === 'trash') {
            l.folder = name;
            state.id = null;
            draw();
            toast(name === 'archive' ? L.lArchived : L.lTrashed);
        } else if (name === 'flag') { l.flag = !l.flag; draw(); } else if (name === 'unread') { l.unread = !l.unread; draw(); }
    }

    root.addEventListener('click', function (event) {
        var b = event.target.closest('button');
        if (!b || b.disabled) { return; }
        var d = b.dataset;
        if (d.act) { act(d.act); } else if (d.save) { save(d.save); } else if (d.folder) {
            openFolder(+b.closest('[data-account]').dataset.account, d.folder);
        } else if (d.id) {
            state.id = +d.id;
            current().unread = false;
            panes.classList.add('reading');
            draw();
            one(rows, '[data-id="' + d.id + '"]').focus();
        } else if (d.filter) {
            state.filter = d.filter;
            all('[data-filter]').forEach(function (f) { f.setAttribute('aria-pressed', String(f === b)); });
            drawList();
        } else if ('toggleAccount' in d) {
            var account = +b.closest('[data-account]').dataset.account;
            view.closed = view.closed.indexOf(account) < 0 ? view.closed.concat(account) : view.closed.filter(function (a) { return a !== account; });
            remember();
            drawFolders();
        }
    });
    one(root, '[data-search]').addEventListener('input', function (event) { state.query = event.target.value; drawList(); });
    form.addEventListener('submit', function (event) {
        if (!event.submitter || event.submitter.value !== 'cancel') { event.preventDefault(); }
    });
    form.elements.template.addEventListener('change', function () {
        var option = form.elements.template.selectedOptions[0];
        if (!option.value) { return; }
        var person = demo.people.find(function (p) { return p.email === form.elements.to.value.trim(); });
        var values = { '{Имя}': person ? person.name : '{Имя}', '{Компания}': demo.deal.company, '{Сделка}': demo.deal.name, '{Подпись}': L.user };
        function fill(text) { return text.replace(/\{(Имя|Компания|Сделка|Подпись)\}/g, function (mark) { return values[mark]; }); }
        form.elements.subject.value = fill(option.dataset.subject);
        form.elements.body.value = fill(option.dataset.body);
    });
    demo.people.forEach(function (p) {
        var option = document.createElement('option');
        option.value = p.email;
        option.textContent = p.name;
        document.getElementById('me-people').appendChild(option);
    });

    // Границы колонок: мышь, клавиатура, двойной клик возвращает исходную ширину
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
            function stop() {
                split.removeEventListener('pointermove', move);
                split.classList.remove('active');
                remember();
            }
            split.addEventListener('pointermove', move);
            split.addEventListener('lostpointercapture', stop, { once: true });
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
    draw();
})();
