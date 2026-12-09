(() => {
    const frame = document.getElementById('gameFrame');
    const layout = document.querySelector('.games-layout');
    const leaders = document.getElementById('gameLeaders');
    const error = document.getElementById('gameError');
    const paths = {TETRIS: 'tetris', SNAKE: 'snake', RACING: 'racing'};
    let current = 'TETRIS';
    async function updateLeaders() {
        try {
            const response = await fetch('/games/leaderboard/' + current);
            if (!response.ok) throw new Error();
            const entries = await response.json();
            leaders.replaceChildren();
            if (!entries.length) { const li = document.createElement('li'); li.textContent = layout.dataset.empty; leaders.append(li); }
            for (const entry of entries) { const li = document.createElement('li'); li.textContent = entry.name + ' - ' + entry.score; leaders.append(li); }
        } catch (_) { error.textContent = layout.dataset.error; error.hidden = false; }
    }
    function select(game) {
        current = game; error.hidden = true;
        frame.src = '/games/' + paths[game] + '/index.html';
        document.querySelectorAll('[data-game]').forEach(button => button.setAttribute('aria-pressed', String(button.dataset.game === game)));
        updateLeaders();
    }
    document.querySelectorAll('[data-game]').forEach(button => button.addEventListener('click', () => select(button.dataset.game)));
    window.addEventListener('message', async event => {
        if (event.origin !== location.origin || event.source !== frame.contentWindow || !event.data || event.data.game !== current || !Number.isSafeInteger(event.data.score) || event.data.score < 0) return;
        try {
            const token = document.querySelector('meta[name="_csrf"]').content;
            const header = document.querySelector('meta[name="_csrf_header"]').content;
            const body = new URLSearchParams({game: current, score: String(event.data.score)});
            const response = await fetch('/games/score', {method: 'POST', headers: {[header]: token}, body});
            if (!response.ok) throw new Error();
            error.hidden = true; await updateLeaders();
        } catch (_) { error.textContent = layout.dataset.error; error.hidden = false; }
    });
    select(current);
})();
