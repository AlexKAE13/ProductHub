(() => {
    const popovers = [...document.querySelectorAll('.crm-filter-popover')];
    popovers.forEach(disclosure => disclosure.addEventListener('keydown', event => {
        if (event.key === 'Escape' && disclosure.open) {
            event.preventDefault();
            disclosure.open = false;
            disclosure.querySelector('summary').focus();
        }
    }));
    document.addEventListener('pointerdown', event => popovers.forEach(disclosure => {
        if (disclosure.open && !disclosure.contains(event.target)) disclosure.open = false;
    }));
    // Стандартный набор колонок в адрес не попадает: ссылка остается короткой
    const form = document.getElementById('deal-filters');
    form?.addEventListener('formdata', event => {
        const standard = ['COMPANY', 'STAGE', 'STATE', 'OWNER', 'NEXT', 'AMOUNT'];
        const chosen = event.formData.getAll('cols');
        if (chosen.length === standard.length && standard.every(name => chosen.includes(name))) event.formData.delete('cols');
    });
})();
