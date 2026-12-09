(() => {
    const block = document.getElementById('hiddenFeatures');
    if (!block) return;
    let clicks = 0;
    block.addEventListener('click', async () => {
        clicks += 1;
        if (clicks !== 10) return;
        const token = document.querySelector('meta[name="_csrf"]').content;
        const header = document.querySelector('meta[name="_csrf_header"]').content;
        try {
            const response = await fetch('/games/unlock', {method: 'POST', headers: {[header]: token}});
            if (response.ok) location.reload(); else clicks = 0;
        } catch (_) { clicks = 0; }
    });
})();
