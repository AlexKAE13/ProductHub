(() => {
    const disclosure = document.querySelector('.crm-filter-popover');
    if (!disclosure) return;
    const toggle = disclosure.querySelector('summary');
    disclosure.addEventListener('keydown', event => {
        if (event.key === 'Escape' && disclosure.open) {
            event.preventDefault();
            disclosure.open = false;
            toggle.focus();
        }
    });
    document.addEventListener('pointerdown', event => {
        if (disclosure.open && !disclosure.contains(event.target)) disclosure.open = false;
    });
})();
