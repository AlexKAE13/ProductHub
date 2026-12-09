export function setupSchemeStorage(root, messages, readGraph, restoreGraph) {
    const get = id => document.getElementById('scheme-' + id);
    const saveButton = get('save');
    const copyButton = get('save-copy');
    const libraryButton = get('open-library');
    const library = get('library');
    const list = get('library-list');
    const listStatus = get('library-status');
    const row = get('library-row');
    const nameDialog = get('document-dialog');
    const nameForm = get('document-form');
    const nameField = get('document-name');
    const nameError = get('document-error');
    const feedback = get('storage-status');
    const formatDate = new Intl.DateTimeFormat('ru', { dateStyle: 'medium', timeStyle: 'short' });
    let current = null;
    let summaries = [];
    let naming = null;
    let creation = null;
    let busy = false;
    let dirty = false;
    let changeCount = 0;
    let conflict = false;

    function warnBeforeLeaving(event) {
        event.preventDefault();
        event.returnValue = true;
    }

    // Переход по ссылке при несохраненных изменениях: спрашиваем сами, не полагаясь только на beforeunload.
    document.addEventListener('click', event => {
        if (!dirty || event.defaultPrevented) return;
        const link = event.target.closest?.('a[href]');
        if (!link || link.target === '_blank' || link.hasAttribute('download')) return;
        const to = new URL(link.href, location.href);
        if (to.protocol !== 'http:' && to.protocol !== 'https:') return;
        if (to.origin === location.origin && to.pathname === location.pathname && to.search === location.search) return;
        if (window.confirm(messages.leaveUnsaved)) {
            window.removeEventListener('beforeunload', warnBeforeLeaving);
        } else {
            event.preventDefault();
            event.stopImmediatePropagation();
        }
    }, true);

    function setDirty(value) {
        if (value === dirty) return;
        dirty = value;
        if (dirty) window.addEventListener('beforeunload', warnBeforeLeaving);
        else window.removeEventListener('beforeunload', warnBeforeLeaving);
    }

    function render() {
        get('document-title').textContent = current?.name ?? messages.libraryNew;
        get('document-state').textContent = dirty ? messages.libraryChanged
            : current ? messages.librarySaved : messages.libraryDraft;
        libraryButton.disabled = busy;
        saveButton.disabled = busy || (!!current && !dirty);
        copyButton.hidden = !conflict;
        copyButton.disabled = busy;
        nameForm.querySelector('button[type="submit"]').disabled = busy;
    }

    function setCurrent(scheme) {
        current = scheme;
        creation = null;
        conflict = false;
        const url = new URL(window.location.href);
        if (scheme) url.searchParams.set('scheme', scheme.id);
        else url.searchParams.delete('scheme');
        window.history.replaceState(window.history.state, '', url);
    }

    async function request(path = '', method = 'GET', body) {
        const headers = { Accept: 'application/json' };
        if (method !== 'GET') {
            const header = document.querySelector('meta[name="_csrf_header"]')?.content;
            const token = document.querySelector('meta[name="_csrf"]')?.content;
            if (header && token) headers[header] = token;
        }
        if (body !== undefined) headers['Content-Type'] = 'application/json';
        const response = await fetch(root.dataset.savedUrl + path, {
            method, headers, body: body === undefined ? undefined : JSON.stringify(body),
            cache: 'no-store', redirect: 'manual'
        });
        if (!response.ok) throw Object.assign(new Error('Scheme request failed'), { status: response.status });
        return response.status === 204 ? undefined : response.json();
    }

    function errorMessage(error, saveConflict) {
        if (error.status === 0 || error.status === 401 || error.status === 403) return messages.librarySession;
        if (error.status === 404) return messages.libraryMissing;
        if (error.status === 409) return saveConflict ? messages.libraryConflict : messages.libraryListConflict;
        if (error.status === 400) return messages.libraryInvalid;
        return messages.libraryFailed;
    }

    async function run(status, pending, action, saveConflict = false) {
        if (busy) return;
        busy = true;
        status.textContent = pending;
        render();
        try {
            await action();
        } catch (error) {
            if (saveConflict && (error.status === 409 || error.status === 404)) conflict = true;
            status.textContent = errorMessage(error, saveConflict);
        } finally {
            busy = false;
            render();
        }
    }

    function canDiscard() {
        return !dirty || window.confirm(messages.libraryUnsaved);
    }

    function renderList() {
        const ordered = [...summaries].sort((a, b) => Date.parse(b.updatedAt) - Date.parse(a.updatedAt) || b.id - a.id);
        list.replaceChildren(...ordered.map(item => {
            const entry = row.content.cloneNode(true);
            const open = entry.querySelector('[data-open]');
            open.textContent = item.name;
            open.addEventListener('click', () => {
                if (!busy && canDiscard()) openSaved(item.id, listStatus);
            });
            const time = entry.querySelector('time');
            time.dateTime = item.updatedAt;
            time.textContent = formatDate.format(new Date(item.updatedAt));
            entry.querySelector('[data-rename]').addEventListener('click', () => {
                if (!busy) enterName('rename', item);
            });
            entry.querySelector('[data-delete]').addEventListener('click', () => {
                if (!busy && window.confirm(messages.libraryRemove)) remove(item);
            });
            return entry;
        }));
        listStatus.textContent = ordered.length ? '' : messages.libraryEmpty;
    }

    function openSaved(id, status) {
        return run(status, messages.libraryLoading, async () => {
            const { scheme, graph } = await request('/' + id);
            restoreGraph(graph);
            setCurrent(scheme);
            setDirty(false);
            status.textContent = '';
            feedback.textContent = '';
            if (library.open) library.close();
        });
    }

    function remove(item) {
        return run(listStatus, '', async () => {
            await request('/' + item.id + '?version=' + item.version, 'DELETE');
            summaries = summaries.filter(scheme => scheme.id !== item.id);
            if (current?.id === item.id) {
                setCurrent(null);
                const graph = readGraph();
                setDirty(graph.organization.blocks.length > 0 || graph.people.blocks.length > 0);
            }
            renderList();
            listStatus.textContent = messages.libraryRemoved;
            get('new').focus();
        });
    }

    function enterName(action, item = null) {
        naming = { action, item };
        get('document-heading').textContent = action === 'rename' ? messages.libraryRename
            : action === 'copy' ? messages.libraryCopy : messages.librarySave;
        nameField.value = item?.name ?? '';
        nameField.setCustomValidity('');
        nameError.textContent = '';
        nameDialog.showModal();
        nameField.select();
    }

    function saveCurrent() {
        if (!current) {
            enterName('create');
            return;
        }
        const changes = changeCount;
        const { id, version } = current;
        run(feedback, messages.librarySaving, async () => {
            current = await request('/' + id, 'PUT', { version, graph: readGraph() });
            conflict = false;
            setDirty(changes !== changeCount);
            feedback.textContent = '';
        }, true);
    }

    nameForm.addEventListener('submit', event => {
        event.preventDefault();
        const name = nameField.value.trim();
        nameField.setCustomValidity(name ? '' : messages.libraryUntitled);
        if (!nameForm.reportValidity()) return;
        const { action, item } = naming;
        run(nameError, messages.librarySaving, async () => {
            if (action === 'rename') {
                const renamed = await request('/' + item.id, 'PATCH', { name, version: item.version });
                if (current?.id === item.id && current.version === item.version) current = renamed;
                summaries = summaries.map(scheme => scheme.id === item.id ? renamed : scheme);
                renderList();
            } else {
                const changes = changeCount;
                const graph = readGraph();
                const fingerprint = JSON.stringify({ name, graph });
                if (creation?.fingerprint !== fingerprint) {
                    const bytes = crypto.getRandomValues(new Uint8Array(16));
                    const key = Array.from(bytes, byte => byte.toString(16).padStart(2, '0')).join('');
                    creation = { fingerprint, key };
                }
                const saved = await request('', 'POST', { name, graph, key: creation.key });
                setCurrent(saved);
                setDirty(changes !== changeCount);
                feedback.textContent = '';
            }
            nameDialog.close();
            if (action === 'rename') get('new').focus();
        });
    });

    libraryButton.addEventListener('click', () => {
        library.showModal();
        list.replaceChildren();
        run(listStatus, messages.libraryLoading, async () => {
            summaries = await request();
            renderList();
        });
    });
    get('new').addEventListener('click', () => {
        if (busy || !canDiscard()) return;
        restoreGraph(null);
        setCurrent(null);
        setDirty(false);
        feedback.textContent = '';
        library.close();
        render();
    });
    get('library-close').addEventListener('click', () => { if (!busy) library.close(); });
    get('document-cancel').addEventListener('click', () => { if (!busy) nameDialog.close(); });
    nameField.addEventListener('input', () => nameField.setCustomValidity(''));
    for (const dialog of [library, nameDialog]) {
        dialog.addEventListener('cancel', event => { if (busy) event.preventDefault(); });
    }
    saveButton.addEventListener('click', saveCurrent);
    copyButton.addEventListener('click', () => enterName('copy', current));
    render();

    const id = new URL(window.location.href).searchParams.get('scheme');
    if (/^[1-9][0-9]{0,15}$/.test(id ?? '')) {
        const workspace = get('workspace');
        workspace.inert = true;
        openSaved(id, feedback).finally(() => { workspace.inert = false; });
    }

    return {
        changed() {
            changeCount++;
            setDirty(true);
            render();
        }
    };
}
