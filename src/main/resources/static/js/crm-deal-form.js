(() => {
    const form = document.getElementById('crm-deal-form');
    if (!form) return;
    const company = form.elements.companyId;
    const site = form.elements.siteId;
    const siteField = document.getElementById('deal-site-field');
    const choices = [...company.options].filter(option => option.value);
    const siteOptions = [...site.options];
    const wrapper = document.createElement('div');
    wrapper.className = 'crm-company-picker';
    const search = document.createElement('input');
    search.type = 'search';
    search.id = 'deal-company-search';
    search.autocomplete = 'off';
    search.required = true;
    search.placeholder = company.options[0].textContent;
    search.setAttribute('role', 'combobox');
    search.setAttribute('aria-autocomplete', 'list');
    search.setAttribute('aria-expanded', 'false');
    search.setAttribute('aria-controls', 'deal-company-results');
    const list = document.createElement('div');
    list.id = 'deal-company-results';
    list.className = 'crm-company-results';
    list.setAttribute('role', 'listbox');
    list.hidden = true;
    company.before(wrapper);
    wrapper.append(search, list);
    form.querySelector('label[for="companyId"]').htmlFor = search.id;
    company.hidden = true;
    company.required = false;

    function updateSites() {
        const previous = site.value;
        const matching = siteOptions.filter(option => option.value && option.dataset.company === company.value);
        site.replaceChildren(siteOptions[0], ...matching);
        site.value = matching.some(option => option.value === previous) ? previous : '';
        siteField.hidden = matching.length === 0;
        site.disabled = matching.length === 0;
    }

    function close() {
        list.hidden = true;
        search.setAttribute('aria-expanded', 'false');
        search.removeAttribute('aria-activedescendant');
    }

    function select(option) {
        company.value = option.value;
        search.value = option.textContent;
        search.setCustomValidity('');
        updateSites();
        close();
    }

    let active = -1;
    function highlight(index) {
        const options = [...list.querySelectorAll('[role="option"]')];
        if (!options.length) return;
        active = (index + options.length) % options.length;
        options.forEach((option, i) => option.setAttribute('aria-selected', String(i === active)));
        search.setAttribute('aria-activedescendant', options[active].id);
        options[active].scrollIntoView({block: 'nearest'});
    }

    function render() {
        const query = search.value.trim().toLocaleLowerCase('ru');
        const matches = choices.filter(option => option.textContent.toLocaleLowerCase('ru').includes(query));
        list.replaceChildren();
        active = -1;
        matches.forEach((option, index) => {
            const item = document.createElement('div');
            item.id = 'deal-company-option-' + index;
            item.setAttribute('role', 'option');
            item.setAttribute('aria-selected', 'false');
            item.textContent = option.textContent;
            item.addEventListener('mousedown', event => event.preventDefault());
            item.addEventListener('click', () => select(option));
            list.append(item);
        });
        if (!matches.length) {
            const empty = document.createElement('div');
            empty.className = 'crm-company-no-results';
            empty.textContent = form.dataset.companyNoResults;
            list.append(empty);
        }
        list.hidden = false;
        search.setAttribute('aria-expanded', 'true');
    }

    search.value = company.selectedOptions[0]?.value ? company.selectedOptions[0].textContent : '';
    search.addEventListener('focus', render);
    search.addEventListener('input', () => {
        company.value = '';
        site.value = '';
        updateSites();
        search.setCustomValidity('');
        render();
    });
    search.addEventListener('keydown', event => {
        if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
            event.preventDefault();
            if (list.hidden) render();
            highlight(active + (event.key === 'ArrowDown' ? 1 : -1));
        } else if (event.key === 'Enter' && !list.hidden) {
            const item = list.querySelector('[aria-selected="true"]');
            if (item) { event.preventDefault(); item.click(); }
        } else if (event.key === 'Escape') {
            close();
        }
    });
    document.addEventListener('click', event => { if (!wrapper.contains(event.target)) close(); });
    form.addEventListener('submit', event => {
        if (!company.value) {
            search.setCustomValidity(form.dataset.companyChoose);
            search.reportValidity();
            event.preventDefault();
        }
    });
    const schedule = form.elements.expectedDateSource;
    if (schedule) {
        const initial = schedule.value;
        const parsed = initial.match(/^([1-4])Q\s(\d{2})'$/);
        const year = parsed ? 2000 + Number(parsed[2]) : null;
        const container = document.createElement('div');
        container.className = 'crm-quarter-picker';
        const quarter = document.createElement('select');
        const yearSelect = document.createElement('select');
        quarter.setAttribute('aria-label', schedule.dataset.quarterLabel);
        yearSelect.setAttribute('aria-label', schedule.dataset.yearLabel);
        quarter.add(new Option(schedule.dataset.quarterLabel, ''));
        for (let i = 1; i <= 4; i++) quarter.add(new Option('Q' + i, String(i)));
        yearSelect.add(new Option(schedule.dataset.yearLabel, ''));
        for (let i = 2027; i <= 2032; i++) yearSelect.add(new Option(String(i), String(i)));
        if (parsed && year >= 2027 && year <= 2032) {
            quarter.value = parsed[1];
            yearSelect.value = String(year);
        }
        if (initial && !(parsed && year >= 2027 && year <= 2032)) {
            const previous = document.createElement('p');
            previous.className = 'muted small';
            previous.textContent = schedule.dataset.legacyLabel + ': ' + initial;
            container.append(previous);
        }
        container.append(quarter, yearSelect);
        schedule.before(container);
        schedule.hidden = true;
        function syncSchedule() {
            const incomplete = Boolean(quarter.value) !== Boolean(yearSelect.value);
            quarter.setCustomValidity(incomplete ? 'Выберите квартал и год' : '');
            if (!incomplete) {
                schedule.value = quarter.value ? quarter.value + "Q " + yearSelect.value.slice(-2) + "'" : '';
            }
        }
        quarter.addEventListener('change', syncSchedule);
        yearSelect.addEventListener('change', syncSchedule);
    }
    updateSites();
})();
