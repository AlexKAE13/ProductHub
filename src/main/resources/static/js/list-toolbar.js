// Единая кнопка фильтров для реестров. Без JavaScript поля остаются открытыми.
(function () {
    function init() {
        var form = document.querySelector('main form#filters.filters');
        if (!form) { return; }
        var action = new URL(form.action, location.href).pathname;
        if (!/^\/(catalog|artifacts|firmware|cases|tasks)(\/|$)/.test(action)) { return; }
        var fields = Array.from(form.children).filter(function (el) {
            return !el.matches('input[type="search"], input[type="hidden"], noscript');
        });
        if (!fields.length) { return; }
        var details = document.createElement('details');
        details.className = 'list-filter-menu';
        var summary = document.createElement('summary');
        summary.className = 'btn hub-icon-button';
        summary.setAttribute('aria-label', 'Фильтры'); summary.title = 'Фильтры';
        summary.innerHTML = '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true"><path d="M4 5h16l-6.5 7.5v5L10.5 19v-6.5z"></path></svg>';
        var panel = document.createElement('div'); panel.className = 'list-filter-panel';
        fields.forEach(function (field) { panel.appendChild(field); });
        details.appendChild(summary); details.appendChild(panel); form.appendChild(details);
        function syncActive() {
            var active = Array.from(panel.querySelectorAll('select, input')).some(function (field) {
                if (field.disabled || field.name === 'size' || field.type === 'hidden') { return false; }
                return /checkbox|radio/.test(field.type) ? field.checked : !!field.value;
            });
            summary.classList.toggle('has-active-filters', active);
        }
        form.addEventListener('change', syncActive);
        form.addEventListener('input', syncActive);
        syncActive();
        form.classList.add('has-filter-menu');
        // Задачи: кнопка фильтров уходит в правый край строки вкладок, иначе панель вылезает влево за экран
        var tabs = document.querySelector('main nav.task-tabs');
        if (tabs && /^\/tasks(\/archive)?$/.test(action)) {
            form.classList.add('in-tabs');
            tabs.appendChild(form);
        }
        document.addEventListener('keydown', function (e) {
            if (e.key === 'Escape' && details.open && details.contains(document.activeElement)) {
                details.open = false; summary.focus();
            }
        });
    }
    if (document.readyState === 'loading') { document.addEventListener('DOMContentLoaded', init); } else { init(); }
})();
