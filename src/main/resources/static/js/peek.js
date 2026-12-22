// Быстрый просмотр строки списка: наведи или выбери строку стрелками, нажми пробел, справа откроется короткая карточка.
// Строка подключается атрибутом data-peek-url. Работает без перехода по странице; без JS остаются обычные ссылки.
(function () {
    var ROW = 'tr[data-peek-url]';
    var panel = null, current = null, hovered = null, token = 0;

    function rows() { return Array.from(document.querySelectorAll(ROW)); }
    function typing(el) {
        return !!el && (/^(INPUT|TEXTAREA|SELECT)$/.test(el.tagName) || el.isContentEditable);
    }
    function ensurePanel() {
        if (panel) { return panel; }
        panel = document.createElement('aside');
        panel.className = 'peek-panel';
        panel.hidden = true;
        panel.setAttribute('role', 'complementary');
        panel.setAttribute('aria-label', document.body.dataset.peekLabel || 'Быстрый просмотр');
        panel.addEventListener('click', function (e) {
            if (e.target.closest('[data-peek-close]')) { close(); }
        });
        document.body.appendChild(panel);
        return panel;
    }
    function mark(row) {
        rows().forEach(function (r) { r.classList.toggle('peek-current', r === row); });
    }
    function open(row) {
        if (!row) { return; }
        current = row;
        mark(row);
        var my = ++token, p = ensurePanel();
        p.hidden = false;
        document.body.classList.add('peek-open');
        row.scrollIntoView({ block: 'nearest' });
        fetch(row.getAttribute('data-peek-url'), { headers: { 'X-Requested-With': 'peek' }, credentials: 'same-origin' })
            .then(function (r) { if (!r.ok) { throw new Error(r.status); } return r.text(); })
            .then(function (html) { if (my === token) { p.innerHTML = html; } })
            .catch(function () {
                if (my === token) { p.textContent = document.body.dataset.peekError || 'Не удалось загрузить просмотр'; }
            });
    }
    function close() {
        token++;
        if (panel) { panel.hidden = true; panel.innerHTML = ''; }
        document.body.classList.remove('peek-open');
        mark(null);
        current = null;
    }
    function step(delta) {
        var list = rows();
        var i = list.indexOf(current);
        var next = list[Math.min(list.length - 1, Math.max(0, i + delta))];
        if (next && next !== current) { open(next); }
    }

    document.addEventListener('mouseover', function (e) {
        var row = e.target.closest && e.target.closest(ROW);
        if (row) { hovered = row; }
    });
    document.addEventListener('keydown', function (e) {
        if (e.ctrlKey || e.metaKey || e.altKey || e.isComposing) { return; }
        if (typing(e.target)) { return; }
        var panelOpen = !!panel && !panel.hidden;
        if (e.key === ' ' || e.code === 'Space') {
            // Пробел на кнопке или ссылке остается обычным действием.
            if (e.target.closest && e.target.closest('button, a, summary, [role="button"]')) { return; }
            if (panelOpen) { e.preventDefault(); close(); return; }
            var focusRow = document.activeElement && document.activeElement.closest ? document.activeElement.closest(ROW) : null;
            var row = focusRow || (hovered && document.contains(hovered) ? hovered : null);
            if (row) { e.preventDefault(); open(row); }
        } else if (panelOpen && (e.key === 'ArrowDown' || e.key === 'ArrowUp')) {
            e.preventDefault();
            step(e.key === 'ArrowDown' ? 1 : -1);
        } else if (panelOpen && e.key === 'Escape') {
            close();
        }
    });
    document.addEventListener('DOMContentLoaded', function () {
        rows().forEach(function (r) { if (!r.hasAttribute('tabindex')) { r.tabIndex = 0; } });
    });
})();
