(() => {
    const query = document.getElementById('crm-company-query');
    const toggle = document.getElementById('crm-company-filters-toggle');
    const filters = document.getElementById('crm-company-filters');
    const reset = document.getElementById('crm-company-reset');
    const add = document.getElementById('crm-company-add');

    function showFilters(open) {
        filters.hidden = !open;
        toggle.setAttribute('aria-expanded', String(open));
    }

    showFilters(filters.dataset.filterError === 'true');
    toggle.hidden = false;
    toggle.addEventListener('click', () => {
        showFilters(filters.hidden);
        if (!filters.hidden) {
            filters.elements.namedItem('region').focus({preventScroll: true});
        }
    });
    if (add) {
        document.body.addEventListener('htmx:afterSwap', (event) => {
            const results = event.detail.elt;
            if (results.id === 'crm-company-results' && results.dataset.listAddress) {
                const address = new URL(add.href);
                address.searchParams.set('from', results.dataset.listAddress);
                add.href = address.href;
            }
        });
    }
    filters.addEventListener('keydown', (event) => {
        if (event.key === 'Escape') {
            showFilters(false);
            toggle.focus();
        }
    });
    for (const form of [filters, reset]) {
        form?.addEventListener('submit', () => {
            form.elements.namedItem('q').value = query.value;
        });
    }
    if (location.hash === '#' + toggle.id) {
        toggle.focus({preventScroll: true});
    }
})();
