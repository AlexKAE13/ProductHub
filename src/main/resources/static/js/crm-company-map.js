export function setupSchemeStorage(root, messages, readGraph, restoreGraph, editor) {
    const { get, draw, zoom, openBlock, updateManualUnit, unitName } = editor;
    const mode = root.dataset.companyMode;
    const workspace = get('workspace');
    const feedback = get('storage-status');
    const save = get('save');
    const contextSelect = get('context');
    const sourceField = get('source');
    const viewport = get('viewport');
    const list = get('list');
    const listButton = get('view');
    const details = get('view-dialog');
    let detailTrigger;
    const titleOf = block => block.title || messages.untitled;
    get('view-close').addEventListener('click', () => {
        details.hidden = true;
        if (detailTrigger?.isConnected) detailTrigger.focus();
    });
    let documentData;
    let context = 'company';
    let changes = 0;
    let savedChanges = 0;
    let busy = false;

    const dirty = () => changes !== savedChanges;
    const url = new URL(location.href);
    const requestedContext = contextSelect ? url.searchParams.get('context') ?? 'company' : 'company';

    function warnUnsaved(event) {
        if (dirty()) {
            event.preventDefault();
            event.returnValue = '';
        }
    }

    document.addEventListener('click', event => {
        if (!dirty() || event.defaultPrevented) return;
        const link = event.target.closest?.('a[href]');
        if (!link || link.target === '_blank' || link.hasAttribute('download')) return;
        const to = new URL(link.href, location.href);
        if (to.protocol !== 'http:' && to.protocol !== 'https:') return;
        if (to.origin === location.origin && to.pathname === location.pathname && to.search === location.search) return;
        if (window.confirm(messages.leaveUnsaved)) {
            window.removeEventListener('beforeunload', warnUnsaved);
        } else {
            event.preventDefault();
            event.stopImmediatePropagation();
        }
    }, true);

    function syncSaveButton() {
        if (save) save.disabled = busy || !documentData || !dirty();
        if (contextSelect) contextSelect.disabled = busy || !documentData;
        if (dirty()) window.addEventListener('beforeunload', warnUnsaved);
        else window.removeEventListener('beforeunload', warnUnsaved);
    }

    async function request(targetContext, payload) {
        const address = new URL(root.dataset.savedUrl, location.origin);
        address.searchParams.set('context', targetContext);
        const headers = { Accept: 'application/json' };
        if (payload) {
            headers['Content-Type'] = 'application/json';
            const tokenHeader = document.querySelector('meta[name="_csrf_header"]')?.content;
            const token = document.querySelector('meta[name="_csrf"]')?.content;
            if (tokenHeader && token) headers[tokenHeader] = token;
        }
        const response = await fetch(address, {
            method: payload ? 'PUT' : 'GET', headers, cache: 'no-store', redirect: 'manual',
            body: payload ? JSON.stringify(payload) : undefined
        });
        if (!response.ok) throw Object.assign(new Error('Map request failed'), { status: response.status });
        return response.json();
    }

    function messageFor(error) {
        if (error.status === 409) return messages.mapConflict;
        if (error.status === 400) return messages.libraryInvalid;
        if (error.status === 404) return messages.libraryMissing;
        if (error.status === 0 || error.status === 401 || error.status === 403) return messages.librarySession;
        return messages.libraryFailed;
    }

    function updateContextChoices() {
        if (!contextSelect) return;
        const byKind = [
            [messages.mapDeals, documentData.deals.map(deal => [deal.name, 'deal:' + deal.id])],
            [messages.mapSites, documentData.sites.map(site => [site.name, 'site:' + site.id])]
        ];
        contextSelect.replaceChildren(new Option(messages.mapCompany, 'company'));
        for (const [label, choices] of byKind) {
            if (!choices.length) continue;
            const group = document.createElement('optgroup');
            group.label = label;
            group.append(...choices.map(([text, value]) => new Option(text, value)));
            contextSelect.append(group);
        }
        contextSelect.value = context;
    }

    async function open(nextContext) {
        if (busy) return;
        busy = true;
        workspace.inert = true;
        feedback.textContent = messages.libraryLoading;
        syncSaveButton();
        try {
            const loaded = await request(nextContext);
            documentData = loaded;
            details.hidden = true;
            context = nextContext;
            savedChanges = changes;
            const empty = { blocks: [], links: [] };
            restoreGraph({ organization: empty, people: empty, [mode]: loaded.diagram });
            updateContextChoices();
            const locationUrl = new URL(location.href);
            if (context === 'company') locationUrl.searchParams.delete('context');
            else locationUrl.searchParams.set('context', context);
            history.replaceState(history.state, '', locationUrl);
            // Keep the page-level edit and view switches on the selected map.
            for (const link of root.closest('main').querySelectorAll('[data-map-edit]')) {
                const address = new URL(link.href);
                if (context === 'company') address.searchParams.delete('context');
                else address.searchParams.set('context', context);
                link.href = address.href;
            }
            feedback.textContent = '';
        } catch (error) {
            if (contextSelect) contextSelect.value = context;
            feedback.textContent = messageFor(error);
        } finally {
            busy = false;
            workspace.inert = !documentData;
            syncSaveButton();
        }
    }

    save?.addEventListener('click', async () => {
        if (busy || !documentData || !dirty()) return;
        const generation = changes;
        busy = true;
        feedback.textContent = messages.librarySaving;
        syncSaveButton();
        try {
            const result = await request(context, { version: documentData.version, diagram: readGraph()[mode] });
            documentData.version = result.version;
            savedChanges = generation;
            feedback.textContent = dirty() ? messages.mapChanged : messages.mapSaved;
        } catch (error) {
            feedback.textContent = messageFor(error);
        } finally {
            busy = false;
            syncSaveButton();
        }
    });

    contextSelect?.addEventListener('change', () => {
        if (!dirty() || window.confirm(messages.libraryUnsaved)) open(contextSelect.value);
        else contextSelect.value = context;
    });

    listButton.addEventListener('click', () => {
        const showList = list.hidden;
        list.hidden = !showList;
        viewport.hidden = showList;
        get('zoom-actions').hidden = showList;
        listButton.setAttribute('aria-pressed', String(showList));
        listButton.textContent = showList ? messages.mapCanvas : messages.mapList;
        draw();
        if (!showList) zoom('fit');
    });

    function dealsFor(source) {
        if (!source || mode !== 'organization' || !documentData) return [];
        const [type, id] = source.split(':');
        if (type === 'company') return documentData.deals.filter(deal => deal.siteId == null);
        return type === 'site' ? documentData.deals.filter(deal => String(deal.siteId) === id) : [];
    }

    function displayDetail(block) {
        const deals = dealsFor(block.source);
        if (mode === 'people') {
            return [block.role || block.detail, messages['mapInfluence' + block.influence]].filter(Boolean).join(' · ');
        }
        return [block.detail, deals.length ? messages.mapTotal + ': ' + deals.length : ''].filter(Boolean).join(' · ');
    }

    // Клик по адресу копирует его (mail.js).
    function emailButton(value) {
        const button = document.createElement('button');
        button.type = 'button';
        button.className = 'link-btn mail-copy';
        button.dataset.copyEmail = value;
        button.textContent = value;
        return button;
    }

    function contactRows(block) {
        if (mode !== 'people' || !block) return [];
        return [['mapEmail', block.email, 'mailto:'], ['mapPhone', block.phone, 'tel:']]
            .filter(([, value]) => value)
            .flatMap(([key, value, scheme]) => {
                const term = document.createElement('dt');
                term.textContent = messages[key];
                const description = document.createElement('dd');
                if (scheme === 'mailto:') {
                    description.append(emailButton(value));
                } else {
                    const link = document.createElement('a');
                    link.href = scheme + value.replace(/[^0-9+]/g, '');
                    link.textContent = value;
                    description.append(link);
                }
                return [term, description];
            });
    }

    // Linked people take e-mail and phone from the client card, so the fields are read-only for them.
    function syncContactFields() {
        const fields = get('block-form').elements;
        if (!fields.email) return;
        const linked = mode === 'people' && Boolean(sourceField?.value);
        fields.email.readOnly = linked;
        fields.phone.readOnly = linked;
        get('contact-note').hidden = !linked;
    }

    function showDetails(title, detail, source, block) {
        detailTrigger = document.activeElement;
        get('view-title').textContent = title;
        get('view-detail').textContent = detail;
        const contacts = contactRows(block);
        get('view-contacts').replaceChildren(...contacts);
        get('view-contacts').hidden = !contacts.length;
        const deals = dealsFor(source);
        const dealList = get('view-deals');
        dealList.replaceChildren(...deals.map(deal => {
            const li = document.createElement('li');
            const a = document.createElement('a');
            a.href = root.dataset.dealUrl + '/' + deal.id;
            a.textContent = deal.name;
            const meta = document.createElement('p');
            meta.className = 'muted small';
            meta.textContent = [deal.stage, deal.owner].filter(Boolean).join(' · ');
            const next = document.createElement('p');
            next.className = 'small';
            const due = typeof deal.due === 'string' ? deal.due.split('-').reverse().join('.') : '';
            next.textContent = messages.mapNext + ': ' + [deal.next || messages.mapNoNext, due].filter(Boolean).join(' · ');
            li.append(a, meta, next);
            return li;
        }));
        dealList.hidden = !deals.length;
        const heading = get('view-deals-title');
        heading.textContent = source?.startsWith('company:') ? messages.mapUnassigned : messages.mapDeals;
        heading.hidden = !source?.startsWith('company:') && !deals.length;
        const related = get('site-deals');
        related.hidden = !source?.startsWith('site:');
        if (!related.hidden) {
            const address = new URL(root.dataset.siteUrl, location.origin);
            address.searchParams.set('site', source.split(':')[1]);
            related.href = address.href;
        }
        details.hidden = false;
        get('view-title').focus();
    }

    sourceField?.addEventListener('change', () => {
        const source = documentData?.sources.find(item => item.key === sourceField.value);
        if (!source) return;
        const fields = get('block-form').elements;
        fields.title.value = source.title.slice(0, 160);
        fields.detail.value = source.detail.slice(0, 160);
        fields.title.setCustomValidity('');
        if (mode === 'people') {
            fields.unit.value = source.unit ? 'manual' : '';
            fields.manualUnit.value = source.unit.slice(0, 160);
            fields.manualUnit.setCustomValidity('');
            if (fields.email) {
                fields.email.value = (source.email ?? '').slice(0, 200);
                fields.phone.value = (source.phone ?? '').slice(0, 80);
            }
        } else fields.kind.value = source.kind;
        updateManualUnit();
    });
    sourceField?.addEventListener('change', syncContactFields);

    open(requestedContext);
    return {
        changed() {
            changes++;
            feedback.textContent = messages.mapChanged;
            syncSaveButton();
        },
        selectableSources(block, group) {
            get('source-field').hidden = group;
            const linked = new Set(readGraph()[mode].blocks.map(item => item.source));
            const options = documentData.sources.filter(item => !linked.has(item.key) || item.key === block?.source);
            sourceField.replaceChildren(new Option(messages.mapManual, ''),
                ...options.map(item => new Option(item.title, item.key)));
            sourceField.value = block?.source ?? '';
            syncContactFields();
        },
        selectedSource() {
            return sourceField.value || null;
        },
        viewBlock(block, unit) {
            showDetails(block.title || messages.untitled, [displayDetail(block), unit].filter(Boolean).join(' · '), block.source, block);
        },
        viewLink(link, blocks) {
            showDetails(titleOf(blocks.get(link.from)) + ' → ' + titleOf(blocks.get(link.to)), link.label);
        },
        forDisplay(diagram) {
            return { ...diagram, blocks: new Map([...diagram.blocks].map(([id, block]) =>
                [id, { ...block, kind: block.source?.startsWith('legal:') ? 'legal' : block.kind,
                    detail: displayDetail(block) }])) };
        },
        updateList(diagram) {
            if (list.hidden) return;
            get('list-body').replaceChildren(...[...diagram.blocks.values()].map(block => {
                const row = document.createElement('tr');
                const button = document.createElement('button');
                button.type = 'button';
                button.className = 'link-btn';
                button.textContent = titleOf(block);
                button.onclick = () => openBlock(block.kind, block);
                row.insertCell().append(button);
                const cell = value => { row.insertCell().textContent = value || '-'; };
                if (mode === 'people') {
                    cell(block.role || block.detail);
                    cell(messages['mapInfluence' + block.influence]);
                    if (block.email) row.insertCell().append(emailButton(block.email)); else cell('');
                    cell(block.phone);
                } else {
                    cell(displayDetail(block));
                    cell(unitName(block));
                }
                return row;
            }));
            get('list-links-empty').hidden = diagram.links.size > 0;
            get('list-links').replaceChildren(...[...diagram.links.values()].map(link => {
                const li = document.createElement('li');
                const { blocks } = diagram;
                const route = titleOf(blocks.get(link.from)) + ' → ' + titleOf(blocks.get(link.to));
                li.textContent = [route, link.label].filter(Boolean).join(' · ');
                return li;
            }));
        }
    };
}
