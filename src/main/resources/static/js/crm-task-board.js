(() => {
    const createButton = document.querySelector('#show-work-task');
    const createPanel = document.querySelector('#new-work-task');
    if (createButton && createPanel) {
        createButton.addEventListener('click', () => {
            createPanel.hidden = !createPanel.hidden;
            createButton.setAttribute('aria-expanded', String(!createPanel.hidden));
            if (!createPanel.hidden) createPanel.querySelector('select')?.focus();
        });
    }
    const board = document.querySelector('#crm-task-board');
    const header = document.querySelector('meta[name="_csrf_header"]')?.content;
    const token = document.querySelector('meta[name="_csrf"]')?.content;
    if (!board || !window.Sortable || !header || !token) return;
    const groups = [...board.querySelectorAll('.cards')].map(list => Sortable.create(list, {
        group: 'crm-tasks', animation: matchMedia('(prefers-reduced-motion: reduce)').matches ? 0 : 120, ghostClass: 'dragging', draggable: '.movable',
        filter: 'a, button, select, input', preventOnFilter: false,
        forceFallback: document.body.classList.contains('theme-modern'), fallbackClass: 'task-drag', fallbackOnBody: true,
        onStart: () => board.classList.add('is-dragging'),
        onMove: event => { board.querySelectorAll('.drop-over').forEach(column => column.classList.remove('drop-over')); event.to.closest('.column').classList.add('drop-over'); },
        onEnd: async event => {
            board.classList.remove('is-dragging');
            board.querySelectorAll('.drop-over').forEach(column => column.classList.remove('drop-over'));
            if (event.from === event.to) return;
            groups.forEach(group => group.option('disabled', true));
            const form = event.item.querySelector('form');
            const body = new URLSearchParams(new FormData(form));
            body.set('status', event.to.dataset.status);
            try {
                const response = await fetch(event.item.dataset.move, {method: 'POST', headers: {[header]: token}, body});
                if (response.ok && response.redirected) { window.location.href = response.url; return; }
            } catch (error) { }
            event.from.insertBefore(event.item, event.from.children[event.oldIndex] || null);
            groups.forEach(group => group.option('disabled', false));
            alert('Не удалось изменить статус задачи');
        }
    }));
})();
