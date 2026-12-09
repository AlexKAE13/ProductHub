document.querySelectorAll('[data-crm-stage-replacement]').forEach(label => {
    const form = label.closest('form');
    const active = form.elements.active;
    function sync() {
        label.hidden = active.checked;
        form.elements.replacement.disabled = active.checked;
    }
    active.addEventListener('change', sync);
    sync();
});
