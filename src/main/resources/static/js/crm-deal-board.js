(() => {
    const board = document.querySelector('#crm-board');
    const message = document.querySelector('#crm-board-error');
    const header = document.querySelector('meta[name="_csrf_header"]')?.content;
    const token = document.querySelector('meta[name="_csrf"]')?.content;
    if (!board) return;

    const storageKey = board.dataset.storageKey;
    let collapsed = new Set();
    try {
        const saved = JSON.parse(localStorage.getItem(storageKey) || '[]');
        if (Array.isArray(saved)) collapsed = new Set(saved.map(String));
    } catch (error) {
        // The board remains usable when browser storage is unavailable.
    }

    board.querySelectorAll('[data-column-id]').forEach(column => {
        const button = column.querySelector('.crm-column-toggle');
        const cards = column.querySelector('.cards');
        const more = column.querySelector('.crm-stage-more');
        const update = () => {
            const isCollapsed = collapsed.has(column.dataset.columnId);
            column.classList.toggle('is-collapsed', isCollapsed);
            cards.hidden = isCollapsed;
            if (more) more.hidden = isCollapsed;
            button.setAttribute('aria-expanded', String(!isCollapsed));
            button.setAttribute('aria-label', isCollapsed ? button.dataset.expandLabel : button.dataset.collapseLabel);
            button.title = button.getAttribute('aria-label');
        };
        button.addEventListener('click', () => {
            if (collapsed.has(column.dataset.columnId)) collapsed.delete(column.dataset.columnId);
            else collapsed.add(column.dataset.columnId);
            update();
            try { localStorage.setItem(storageKey, JSON.stringify([...collapsed])); } catch (error) { }
        });
        update();
    });

    if (!message || !header || !token || !window.Sortable) return;

    const groups = [...board.querySelectorAll('[data-stage-id]')].map(column => new Sortable(column, {
        group: {name: 'crm-deals', put: column.dataset.acceptStage === 'true'},
        sort: false,
        draggable: '.movable',
        animation: matchMedia('(prefers-reduced-motion: reduce)').matches ? 0 : 120,
        ghostClass: 'dragging',
        forceFallback: document.body.classList.contains('theme-modern'),
        fallbackClass: 'task-drag',
        fallbackOnBody: true,
        onStart: () => board.classList.add('is-dragging'),
        onMove: event => {
            board.querySelectorAll('.drop-over').forEach(column => column.classList.remove('drop-over'));
            event.to.closest('.column')?.classList.add('drop-over');
        },
        onEnd: async ({item, from, to, oldIndex}) => {
            board.classList.remove('is-dragging');
            board.querySelectorAll('.drop-over').forEach(column => column.classList.remove('drop-over'));
            if (from === to) return;
            message.hidden = true;
            groups.forEach(group => group.option('disabled', true));
            try {
                const response = await fetch(item.dataset.move, {
                    method: 'POST',
                    headers: {[header]: token},
                    body: new URLSearchParams({stage: to.dataset.stageId, version: item.dataset.version})
                });
                if (response.status === 204) {
                    window.location.reload();
                    return;
                }
                message.textContent = response.status === 409 ? await response.text() : message.dataset.fallback;
            } catch {
                message.textContent = message.dataset.fallback;
            }
            item.remove();
            from.insertBefore(item, from.children[oldIndex] ?? null);
            message.hidden = false;
            groups.forEach(group => group.option('disabled', false));
        }
    }));
})();
