(() => {
    const stage = document.getElementById('crm-next-stage');
    if (!stage) return;
    const hint = document.getElementById('crm-stage-reason');
    stage.addEventListener('change', () => {
        hint.textContent = stage.selectedOptions[0]?.dataset.reason ?? '';
    });
})();
