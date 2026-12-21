// Формы: звездочка у обязательных полей, ошибки рядом с полем, русский выбор файла,
// фильтр совладельцев, блокировка кнопки до заполнения (form[data-gate]).
// Серверная проверка остается главной: скрипт только подсказывает до отправки.
(function () {
    var cfgEl = document.getElementById('hub-forms');
    var L = function (k) { return (cfgEl && cfgEl.getAttribute('data-l-' + k)) || ''; };
    var uid = 0;

    function isVisible(el) {
        return !el.hidden && !(el.closest && el.closest('[hidden]')) && (el.offsetWidth > 0 || el.offsetHeight > 0 || el.getClientRects().length > 0);
    }
    function requiredControls(form) {
        return [].slice.call(form.querySelectorAll('[required]')).filter(function (c) {
            return !c.disabled && c.type !== 'hidden' && (c.type === 'file' || isVisible(c));
        });
    }
    function isEmpty(c) {
        if (c.type === 'file') { return !c.files || c.files.length === 0; }
        if (c.type === 'checkbox' || c.type === 'radio') { return !c.checked; }
        return !String(c.value || '').trim();
    }

    // Звездочки
    function markRequired(form) {
        var any = false;
        requiredControls(form).forEach(function (c) {
            any = true;
            var label = c.id ? form.querySelector('label[for="' + c.id + '"]') : null;
            if (label && !label.querySelector('.req')) {
                var s = document.createElement('span');
                s.className = 'req';
                s.setAttribute('aria-hidden', 'true');
                s.textContent = ' *';
                label.appendChild(s);
            }
        });
        if (any && !form.querySelector('.form-legend') && form.querySelector('.req')) {
            var p = document.createElement('p');
            p.className = 'muted small form-legend';
            p.textContent = L('legend');
            form.insertBefore(p, form.firstChild);
        }
    }

    // Ошибки рядом с полем
    function errorFor(c) {
        var holder = c.closest('.field') || c.parentNode;
        var e = holder.querySelector('.error.client');
        if (!e) {
            e = document.createElement('span');
            e.className = 'error client';
            e.id = 'err-' + (c.id || ('f' + (++uid)));
            e.setAttribute('role', 'alert');
            holder.appendChild(e);
        }
        return e;
    }
    function showError(c, text) {
        var e = errorFor(c);
        e.textContent = text;
        c.setAttribute('aria-invalid', 'true');
        c.setAttribute('aria-describedby', ((c.getAttribute('aria-describedby') || '').replace(e.id, '') + ' ' + e.id).trim());
    }
    function clearError(c) {
        var holder = c.closest('.field') || c.parentNode;
        var e = holder.querySelector('.error.client');
        if (e) { e.remove(); }
        c.removeAttribute('aria-invalid');
    }

    function validate(form) {
        var bad = [];
        requiredControls(form).forEach(function (c) {
            if (isEmpty(c)) {
                showError(c, c.type === 'file' ? L('file-required') : L('required'));
                bad.push(c);
            } else {
                clearError(c);
            }
        });
        var sum = form.querySelector('.form-summary');
        if (bad.length) {
            if (!sum) {
                sum = document.createElement('p');
                sum.className = 'error form-summary';
                sum.setAttribute('role', 'alert');
                form.insertBefore(sum, form.querySelector('.form-legend') ? form.querySelector('.form-legend').nextSibling : form.firstChild);
            }
            sum.textContent = L('summary').replace('{0}', bad.length);
            bad[0].focus();
        } else if (sum) {
            sum.remove();
        }
        return bad.length === 0;
    }

    // Кнопка не выглядит активной, пока условие не выполнено
    function initGate(form) {
        var btn = form.querySelector('button[type=submit], button:not([type])');
        if (!btn || form.dataset.gateReady) { return; }
        form.dataset.gateReady = '1';
        var onlyFile = requiredControls(form).every(function (c) { return c.type === 'file'; });
        var hint = document.createElement('p');
        hint.className = 'muted small gate-hint';
        hint.id = 'gate-hint-' + (++uid);
        hint.textContent = onlyFile ? L('gate-file') : L('gate');
        var actions = btn.closest('.form-actions') || btn.parentNode;
        actions.parentNode.insertBefore(hint, actions.nextSibling);
        btn.setAttribute('aria-describedby', hint.id);
        function update() {
            var ok = requiredControls(form).every(function (c) { return !isEmpty(c); });
            btn.disabled = !ok;
            btn.setAttribute('aria-disabled', ok ? 'false' : 'true');
            hint.hidden = ok;
        }
        form.addEventListener('input', update);
        form.addEventListener('change', update);
        form.addEventListener('forms:refresh', update);
        update();
    }

    // Русский выбор файла
    function initFile(input) {
        if (input.dataset.native || input.dataset.fileReady) { return; }
        input.dataset.fileReady = '1';
        var many = input.multiple;
        var wrap = document.createElement('span');
        wrap.className = 'file-pick';
        var btn = document.createElement('button');
        btn.type = 'button';
        btn.className = 'btn file-pick-btn';
        btn.textContent = many ? L('choose-many') : L('choose');
        var name = document.createElement('span');
        name.className = 'file-pick-name muted small';
        name.id = 'file-name-' + (++uid);
        wrap.appendChild(btn);
        wrap.appendChild(name);
        input.parentNode.insertBefore(wrap, input);
        input.classList.add('file-native');
        input.tabIndex = -1;
        input.setAttribute('aria-hidden', 'true');
        var label = input.id ? document.querySelector('label[for="' + input.id + '"]') : null;
        if (label) { btn.setAttribute('aria-describedby', name.id); btn.setAttribute('aria-label', label.textContent.replace('*', '').trim() + ': ' + btn.textContent); }
        function show() {
            var n = input.files ? input.files.length : 0;
            if (!n) { name.textContent = many ? L('none-many') : L('none'); }
            else if (n === 1) { name.textContent = input.files[0].name; }
            else { name.textContent = L('count').replace('{0}', n); }
            wrap.classList.toggle('has-file', n > 0);
            if (n) { clearError(input); }
        }
        btn.addEventListener('click', function () { input.click(); });
        input.addEventListener('change', show);
        show();
    }

    // Фильтр длинного списка (совладельцы)
    function initFilter(inp) {
        if (inp.dataset.filterReady) { return; }
        inp.dataset.filterReady = '1';
        var list = document.querySelector(inp.getAttribute('data-filter-list'));
        if (!list) { return; }
        var empty = document.createElement('p');
        empty.className = 'muted small';
        empty.hidden = true;
        empty.textContent = L('empty');
        list.appendChild(empty);
        inp.addEventListener('keydown', function (e) { if (e.key === 'Enter') { e.preventDefault(); } });
        inp.addEventListener('input', function () {
            var q = inp.value.trim().toLowerCase();
            var shown = 0;
            [].slice.call(list.querySelectorAll('label')).forEach(function (l) {
                var ok = !q || l.textContent.toLowerCase().indexOf(q) >= 0;
                l.hidden = !ok;
                if (ok) { shown++; }
            });
            empty.hidden = shown > 0;
        });
    }

    // Полное название выбранного пункта списка под полем (длинные линейки)
    function initShowFull(sel) {
        if (sel.dataset.fullReady) { return; }
        sel.dataset.fullReady = '1';
        var out = document.createElement('span');
        out.className = 'muted small select-full';
        sel.parentNode.insertBefore(out, sel.nextSibling);
        function upd() {
            var o = sel.options[sel.selectedIndex];
            out.textContent = o ? o.text : '';
            sel.title = o ? o.text : '';
        }
        sel.addEventListener('change', upd);
        upd();
    }

    function init(root) {
        root = root || document;
        [].slice.call(root.querySelectorAll('form')).forEach(function (form) {
            if (form.dataset.formsReady || !form.querySelector('[required]') || form.hasAttribute('data-no-forms')) { return; }
            form.dataset.formsReady = '1';
            form.setAttribute('novalidate', '');
            markRequired(form);
            form.addEventListener('submit', function (e) {
                if (!validate(form)) { e.preventDefault(); e.stopImmediatePropagation(); }
            }, true);
            form.addEventListener('input', function (e) {
                var c = e.target;
                if (c.getAttribute && c.getAttribute('aria-invalid') && !isEmpty(c)) { clearError(c); }
            });
            if (form.hasAttribute('data-gate')) { initGate(form); }
        });
        [].slice.call(root.querySelectorAll('input[type=file]')).forEach(initFile);
        [].slice.call(root.querySelectorAll('[data-filter-list]')).forEach(initFilter);
        [].slice.call(root.querySelectorAll('select[data-show-full]')).forEach(initShowFull);
    }

    document.addEventListener('DOMContentLoaded', function () { init(); });
    document.body && init();
    document.addEventListener('htmx:afterSwap', function (e) { init(e.target); });
    window.hubForms = { init: init };
})();
