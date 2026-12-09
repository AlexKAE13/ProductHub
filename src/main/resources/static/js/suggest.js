// Подсказки в полях ввода: артикулы (можно несколько через запятую), линейки и теги из справочника.
// Поле помечается атрибутом data-suggest="sku", "line" или "tag". Стрелки выбирают, Enter или Tab подставляют, Esc закрывает.
// Линейки и теги показывают список сразу при фокусе или щелчке по полю. Пока в списке ничего не выбрано стрелкой,
// Tab просто переходит к следующему полю и ничего не подставляет.
(function () {
    var drop = null;
    var current = null;
    var items = [];
    var active = -1;
    var timer = null;
    var seq = 0;

    function ensureDrop() {
        if (!drop) {
            drop = document.createElement('div');
            drop.className = 'suggest-drop';
            drop.hidden = true;
            drop.setAttribute('role', 'listbox');
            document.body.appendChild(drop);
            drop.addEventListener('mousedown', function (e) {
                var row = e.target.closest('.suggest-item');
                if (row) {
                    e.preventDefault();
                    pick(parseInt(row.getAttribute('data-i'), 10));
                }
            });
        }
        return drop;
    }

    function kindOf(input) { return input.getAttribute('data-suggest'); }

    // Поля, где список полезен и без набранного текста: короткие справочники
    function listy(input) { return kindOf(input) === 'line' || kindOf(input) === 'tag'; }

    function multi(input) { return (input.getAttribute('data-suggest') === 'sku' || input.getAttribute('data-suggest') === 'tag') && !input.hasAttribute('data-single'); }

    // Текущее слово: от последнего разделителя до курсора
    function token(input) {
        var value = input.value;
        var caret = input.selectionStart == null ? value.length : input.selectionStart;
        var start = 0;
        if (multi(input)) {
            for (var i = caret - 1; i >= 0; i--) {
                if (/[,;\n]/.test(value.charAt(i))) { start = i + 1; break; }
            }
        }
        return {start: start, end: caret, text: value.slice(start, caret).trim()};
    }

    function close() {
        clearTimeout(timer);
        seq++;
        if (drop) { drop.hidden = true; }
        items = [];
        active = -1;
        current = null;
    }

    function place(input) {
        var r = input.getBoundingClientRect();
        drop.style.minWidth = Math.max(260, Math.round(r.width)) + 'px';
        // у правого края окна (последние столбцы широкой таблицы) список сдвигается влево, чтобы не уходить за экран
        var room = document.documentElement.clientWidth - drop.offsetWidth - 8;
        var left = Math.max(8, Math.min(r.left, room));
        drop.style.left = Math.round(left + window.scrollX) + 'px';
        drop.style.top = Math.round(r.bottom + window.scrollY + 4) + 'px';
    }

    function render() {
        var d = ensureDrop();
        d.textContent = '';
        items.forEach(function (it, i) {
            var row = document.createElement('div');
            row.className = 'suggest-item' + (i === active ? ' active' : '');
            row.setAttribute('data-i', i);
            row.setAttribute('role', 'option');
            var v = document.createElement('strong');
            v.textContent = it.value;
            row.appendChild(v);
            if (it.hint) {
                var h = document.createElement('span');
                h.className = 'suggest-hint';
                h.textContent = it.hint;
                row.appendChild(h);
            }
            d.appendChild(row);
        });
        d.hidden = items.length === 0;
        if (current) { place(current); }
    }

    function pick(i) {
        var it = items[i];
        if (!it || !current) { return; }
        var input = current;
        var t = token(current);
        var before = current.value.slice(0, t.start);
        var leading = before.length && !/\s$/.test(before) ? ' ' : '';
        var after = current.value.slice(t.end);
        var insert = it.value + (multi(current) ? ', ' : '');
        current.value = before + leading + insert + after.replace(/^\s+/, '');
        var pos = (before + leading + insert).length;
        current.setSelectionRange(pos, pos);
        current.dispatchEvent(new Event('input', {bubbles: true}));
        current.dispatchEvent(new Event('change', {bubbles: true}));
        close();
        input.focus();
        // в поле тегов сразу предлагаем следующий тег из оставшихся
        if (multi(input) && listy(input)) { query(input, true); }
    }

    // Уже выбранные значения в поле со списком через запятую (кроме слова под курсором)
    function chosen(input, t) {
        if (!multi(input)) { return {}; }
        var rest = input.value.slice(0, t.start) + ',' + input.value.slice(t.end);
        var seen = {};
        rest.split(/[,;\n]/).forEach(function (s) { s = s.trim().toLowerCase(); if (s) { seen[s] = true; } });
        return seen;
    }

    // browse: список открыт фокусом или щелчком. Для линейки показываем весь справочник, даже если поле заполнено,
    // чтобы ее можно было сменить; ничего не выбрано заранее, чтобы Tab не подставил значение случайно.
    function query(input, browse) {
        var t = token(input);
        if (!t.text && !listy(input)) { close(); return; }
        var text = browse && !multi(input) ? '' : t.text;
        var kind = kindOf(input) === 'line' ? 'lines' : kindOf(input) === 'tag' ? 'tags' : 'skus';
        var mine = ++seq;
        current = input;
        fetch('/suggest/' + kind + '?q=' + encodeURIComponent(text), {headers: {'Accept': 'application/json'}, credentials: 'same-origin'})
            .then(function (r) { return r.ok ? r.json() : []; })
            .then(function (list) {
                if (mine !== seq || current !== input) { return; }
                var skip = chosen(input, t);
                var typed = t.text.toLowerCase();
                // не предлагаем то, что уже выбрано, и то, что уже введено целиком (кроме просмотра всего списка)
                items = list.filter(function (it) {
                    var v = it.value.toLowerCase();
                    return !skip[v] && (text === '' && browse || v !== typed);
                });
                active = items.length && text ? 0 : -1;
                render();
            })
            .catch(function () { if (mine === seq) { close(); } });
    }

    document.addEventListener('input', function (e) {
        var el = e.target;
        if (!el.hasAttribute || !el.hasAttribute('data-suggest')) { return; }
        current = el;
        clearTimeout(timer);
        timer = setTimeout(function () { query(el); }, 120);
    });

    document.addEventListener('focusin', function (e) {
        var el = e.target;
        if (el.hasAttribute && el.hasAttribute('data-suggest') && listy(el) && !el.disabled) {
            query(el, true);
        }
    });

    // Щелчок по уже активному полю снова открывает закрытый список (например, после Esc)
    document.addEventListener('mousedown', function (e) {
        var el = e.target;
        if (el.hasAttribute && el.hasAttribute('data-suggest') && listy(el) && !el.disabled
                && document.activeElement === el && (!drop || drop.hidden)) {
            setTimeout(function () { query(el, true); }, 0);
        }
    });

    document.addEventListener('keydown', function (e) {
        if (!drop || drop.hidden || !current || e.target !== current) { return; }
        if (e.key === 'ArrowDown') { e.preventDefault(); active = (active + 1) % items.length; render(); }
        else if (e.key === 'ArrowUp') { e.preventDefault(); active = (active - 1 + items.length) % items.length; render(); }
        else if (e.key === 'Enter' || e.key === 'Tab') { if (active >= 0) { e.preventDefault(); pick(active); } }
        else if (e.key === 'Escape') { close(); }
    });

    document.addEventListener('focusout', function () { setTimeout(function () { if (document.activeElement !== current) { close(); } }, 120); });
    window.addEventListener('scroll', function () { if (drop && !drop.hidden && current) { place(current); } }, true);
    window.addEventListener('resize', close);
})();
