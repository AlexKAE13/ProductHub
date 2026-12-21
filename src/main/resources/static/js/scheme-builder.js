const root = document.getElementById('scheme-builder');
const [{ alignBlock, drawAlignmentGuides, drawScheme, exportScheme, layoutScheme }, { setupSchemeStorage }] =
    await Promise.all([import(root.dataset.drawingUrl), import(root.dataset.storageUrl)]);
const companyMode = root.dataset.companyMode;
const canEdit = !companyMode || root.dataset.editing === 'true';
const get = id => document.getElementById('scheme-' + id);
const messages = Object.fromEntries(Array.from(get('messages').content.querySelectorAll('[data-key]'),
    element => [element.dataset.key, element.textContent]));
const canvas = get('canvas');
const viewport = get('viewport');
const status = get('status');
const blockDialog = get('block-dialog');
const blockForm = get('block-form');
const blockFields = blockForm.elements;
const linkDialog = get('link-dialog');
const linkForm = get('link-form');
const linkFields = linkForm.elements;
const addBlockButton = get('add-block');
const addGroupButton = get('add-group');
const addLinkButton = get('add-link');
const modeButtons = Array.from(root.querySelectorAll('[data-mode]'));
const exportButtons = Array.from(root.querySelectorAll('[data-export]'));
const linkSuggestions = Array.from(get('link-suggestions').options);
// The empty option means "type not set": it is a valid choice but is never printed on the card.
const kindNames = new Map(Array.from(blockFields.kind.options).filter(option => option.value)
    .map(option => [option.value, option.textContent]));
const diagrams = new Map(['organization', 'people'].map(name => [name, {
    blocks: new Map(), links: new Map(), zoom: 1, scrollLeft: 0, scrollTop: 0
}]));
let mode = companyMode ?? 'organization';
let storage;
let nextId = 1;
let blockEdit;
let linkEdit;
let drag;
let pan;
let drawFrame;
let exporting = false;
let scene;
let view = { x: 0, y: 0, zoom: 1 };
let centered = false;

const diagram = () => diagrams.get(mode);
const organization = () => diagrams.get('organization');
const isPeople = () => mode === 'people';

function titleOf(block) {
    return block.title || messages.untitled;
}

function unitName(block) {
    const unit = organization().blocks.get(block.unit);
    return unit ? titleOf(unit) : block.manualUnit ?? '';
}

function withPlaceholders(model) {
    if (Array.from(model.blocks.values()).every(block => block.title)) return model;
    return { ...model, blocks: new Map(Array.from(model.blocks, ([id, block]) =>
        [id, block.title ? block : { ...block, title: messages.untitled, placeholder: true }])) };
}

function updateControls() {
    const { blocks, zoom } = diagram();
    get('empty').hidden = blocks.size > 0;
    get('empty').textContent = isPeople() ? messages.emptyPeople : messages.emptyOrganization;
    addGroupButton.hidden = isPeople();
    addBlockButton.textContent = isPeople() ? messages.addPerson : messages.addBlock;
    addLinkButton.disabled = blocks.size < 2;
    exportButtons.forEach(button => { button.disabled = !blocks.size || exporting; });
    get('scale').textContent = Math.round(zoom * 100) + '%';
}

function sizeCanvas() {
    const { zoom } = diagram();
    const area = scene.area;
    let x = Math.min(0, Math.floor(area.x) - 24);
    let y = Math.min(0, Math.floor(area.y) - 24);
    const width = Math.max(viewport.offsetWidth / zoom, area.x + area.width - x + 96);
    const height = Math.max(viewport.offsetHeight / zoom, area.y + area.height - y + 96);
    if (centered && !canEdit) {
        // В режиме просмотра небольшая схема стоит по центру поля, а не в углу.
        if (area.width + 48 <= viewport.offsetWidth / zoom) x = area.x + area.width / 2 - width / 2;
        if (area.height + 48 <= viewport.offsetHeight / zoom) y = area.y + area.height / 2 - height / 2;
    }
    const left = viewport.scrollLeft + (view.x - x) * zoom;
    const top = viewport.scrollTop + (view.y - y) * zoom;
    canvas.setAttribute('viewBox', [x, y, width, height].join(' '));
    canvas.setAttribute('width', width * zoom);
    canvas.setAttribute('height', height * zoom);
    if (view.zoom === zoom && (view.x !== x || view.y !== y)) viewport.scrollTo(left, top);
    view = { x, y, zoom };
}

function draw() {
    const focused = document.activeElement;
    const focusedBlock = focused.dataset?.block;
    const focusedLink = focused.dataset?.link;
    scene = layoutScheme(withPlaceholders(storage?.forDisplay?.(diagram()) ?? diagram()), kindNames, unitName);
    storage?.updateList?.(diagram());
    const style = getComputedStyle(root);
    drawScheme(canvas, scene, {
        card: style.getPropertyValue('--scheme-card').trim(),
        group: style.getPropertyValue('--scheme-group').trim(),
        border: style.getPropertyValue('--scheme-border').trim(),
        arrow: style.getPropertyValue('--scheme-arrow').trim(),
        text: style.color,
        muted: style.getPropertyValue('--muted').trim()
    }, true);
    drawAlignmentGuides(canvas, drag?.guides);
    if (drag?.target) canvas.querySelector('[data-block="' + drag.target + '"]')?.classList.add('is-link-target');
    sizeCanvas();
    updateControls();
    if (focusedBlock) focusItem('block', focusedBlock);
    if (focusedLink) focusItem('link', focusedLink);
}

function focusItem(type, id) {
    canvas.querySelector('[data-' + type + '="' + id + '"]')?.focus({ preventScroll: true });
}

function setMode(nextMode) {
    if (nextMode === mode) return;
    Object.assign(diagram(), { scrollLeft: viewport.scrollLeft, scrollTop: viewport.scrollTop });
    showMode(nextMode);
}

function showMode(nextMode) {
    mode = nextMode;
    status.textContent = '';
    modeButtons.forEach(button => button.setAttribute('aria-pressed', String(button.dataset.mode === mode)));
    linkSuggestions.forEach(option => { option.disabled = option.dataset.for !== mode; });
    draw();
    viewport.scrollTo(diagram().scrollLeft, diagram().scrollTop);
}

function readGraph() {
    return Object.fromEntries(Array.from(diagrams, ([key, value]) => [key, {
        blocks: Array.from(value.blocks.values()), links: Array.from(value.links.values())
    }]));
}

function restoreGraph(graph) {
    nextId = 1;
    for (const [key, value] of diagrams) {
        const blocks = graph?.[key].blocks ?? [];
        const links = graph?.[key].links ?? [];
        value.blocks = new Map(blocks.map(block => [block.id, block]));
        value.links = new Map(links.map(link => [link.id, link]));
        Object.assign(value, { zoom: 1, scrollLeft: 0, scrollTop: 0 });
        for (const item of [...blocks, ...links]) nextId = Math.max(nextId, Number(item.id) + 1);
    }
    showMode(companyMode ?? (!organization().blocks.size && diagrams.get('people').blocks.size ? 'people' : 'organization'));
    if (graph) zoom('fit');
}

function setOptions(select, options, value) {
    select.replaceChildren(...options.map(([id, name]) => new Option(name, id)));
    if (value !== undefined) select.value = value;
}

function organizationBlocks(groups) {
    return Array.from(organization().blocks.values()).filter(block => (block.kind === 'group') === groups);
}

function optionFor(block) {
    const description = [kindNames.get(block.kind), block.detail].filter(Boolean).join(', ');
    return [block.id, titleOf(block) + (description ? ' (' + description + ')' : '')];
}

function updateManualUnit() {
    const manual = isPeople() && blockFields.unit.value === 'manual';
    get('manual-unit-field').hidden = !manual;
    blockFields.manualUnit.required = manual;
}

function openBlock(kind, block = null) {
    if (!canEdit) {
        if (block) storage.viewBlock(block, unitName(block));
        return;
    }
    const group = kind === 'group';
    const person = kind === 'person';
    blockEdit = { kind, block };
    get('block-heading').textContent = block
        ? (group ? messages.editGroup : person ? messages.editPerson : messages.editBlock)
        : (group ? messages.addGroup : person ? messages.addPerson : messages.addBlock);
    get('kind-field').hidden = group || person;
    get('detail-field').hidden = group;
    get('name-label').textContent = person ? messages.personName : messages.name;
    get('detail-label').textContent = person ? messages.position : messages.detail;
    const groups = organizationBlocks(true);
    get('group-field').hidden = group || person || groups.length === 0;
    get('unit-field').hidden = !person;

    blockFields.kind.value = companyMode && block?.source?.startsWith('legal:') ? 'legal' : (kindNames.has(kind) ? kind : '');
    blockFields.title.value = block?.title ?? '';
    // Only a person needs a name; organization blocks and groups may stay untitled.
    blockFields.title.required = person;
    blockFields.title.setCustomValidity('');
    blockFields.detail.value = block?.detail ?? '';
    if (blockFields.role) blockFields.role.value = block?.role ?? '';
    if (blockFields.influence) blockFields.influence.value = block?.influence ?? '';
    if (blockFields.email) blockFields.email.value = block?.email ?? '';
    if (blockFields.phone) blockFields.phone.value = block?.phone ?? '';
    setOptions(blockFields.group, [['', messages.noGroup], ...groups.map(item => [item.id, titleOf(item)])],
        block?.group ?? '');
    setOptions(blockFields.unit, [['', messages.noUnit], ...organizationBlocks(false).map(optionFor), ['manual', messages.customUnit]],
        block?.unit ?? (block?.manualUnit ? 'manual' : ''));
    blockFields.manualUnit.value = block?.manualUnit ?? '';
    blockFields.manualUnit.setCustomValidity('');
    updateManualUnit();
    storage?.selectableSources?.(block, group);

    blockDialog.querySelector('[data-remove]').hidden = !block;
    blockDialog.showModal();
    blockFields.title.focus();
}

function openLink(link = null) {
    if (!canEdit) {
        if (link) storage.viewLink(link, diagram().blocks);
        return;
    }
    linkEdit = link;
    get('link-heading').textContent = link ? messages.editLink : messages.addLink;
    const options = Array.from(diagram().blocks.values(), optionFor);
    setOptions(linkFields.from, options, link?.from ?? options[0][0]);
    setLinkTargets(link?.to);
    linkFields.label.value = link?.label ?? '';
    linkFields.label.setCustomValidity('');
    linkDialog.querySelector('[data-remove]').hidden = !link;
    linkDialog.showModal();
    linkFields.from.focus();
}

function setLinkTargets(target) {
    const options = Array.from(diagram().blocks.values())
        .filter(block => block.id !== linkFields.from.value)
        .map(optionFor);
    setOptions(linkFields.to, options, options.some(([id]) => id === target) ? target : options[0][0]);
}

function placeBlock(block) {
    if (block.group) {
        const { area } = scene.boxes.get(block.group);
        const members = Array.from(scene.boxes.values()).filter(box => box.block.group === block.group);
        return { x: area.x + 18, y: members.length ? area.y + area.height + 16 : area.y + area.height + 2 };
    }

    const left = Math.max(34, Math.round(view.x + viewport.scrollLeft / diagram().zoom) + 32);
    const top = Math.max(50, Math.round(view.y + viewport.scrollTop / diagram().zoom) + 42);
    const columnWidth = 350;
    const columns = Math.max(1, Math.floor((viewport.clientWidth / diagram().zoom - 48) / columnWidth));
    const boxes = Array.from(scene.boxes.values(), box => box.area);
    for (let slot = 0; ; slot++) {
        const x = left + slot % columns * columnWidth;
        const y = top + Math.floor(slot / columns) * 142;
        const occupied = boxes.some(box => x < box.x + box.width + 16 && x + 276 > box.x
            && y < box.y + box.height + 16 && y + 118 > box.y);
        if (!occupied) return { x, y };
    }
}

function revealBlock(block) {
    const { area } = scene.boxes.get(block.id);
    const left = (area.x - view.x) * view.zoom;
    const top = (area.y - view.y) * view.zoom;
    if (left < viewport.scrollLeft || left + area.width * view.zoom > viewport.scrollLeft + viewport.clientWidth
        || top < viewport.scrollTop || top + area.height * view.zoom > viewport.scrollTop + viewport.clientHeight) {
        viewport.scrollTo(Math.max(0, left - 24), Math.max(0, top - 24));
    }
}

blockForm.addEventListener('submit', event => {
    event.preventDefault();
    const title = blockFields.title.value.trim();
    const manual = isPeople() && blockFields.unit.value === 'manual';
    const manualUnit = manual ? blockFields.manualUnit.value.trim() : '';
    blockFields.title.setCustomValidity(title || !blockFields.title.required ? '' : messages.emptyName);
    blockFields.manualUnit.setCustomValidity(manual && !manualUnit ? messages.emptyName : '');
    if (!blockForm.reportValidity()) return;
    const old = blockEdit.block;
    const group = blockEdit.kind === 'group';
    const block = {
        id: old?.id ?? String(nextId++),
        kind: group || isPeople() ? blockEdit.kind : blockFields.kind.value,
        title,
        detail: group ? '' : blockFields.detail.value.trim(),
        group: group || isPeople() ? '' : blockFields.group.value,
        unit: isPeople() && !manual ? blockFields.unit.value : '',
        manualUnit
    };
    if (companyMode) block.source = group ? null : storage.selectedSource();
    if (blockFields.role) block.role = blockFields.role.value.trim() || null;
    if (blockFields.influence) block.influence = blockFields.influence.value || null;
    if (blockFields.email) block.email = blockFields.email.value.trim() || null;
    if (blockFields.phone) block.phone = blockFields.phone.value.trim() || null;
    Object.assign(block, old && (!block.group || old.group === block.group)
        ? { x: old.x, y: old.y } : placeBlock(block));
    diagram().blocks.set(block.id, block);
    storage.changed();
    blockDialog.close();
    draw();
    revealBlock(block);
    focusItem('block', block.id);
});

linkForm.addEventListener('submit', event => {
    event.preventDefault();
    const from = linkFields.from.value;
    const to = linkFields.to.value;
    const label = linkFields.label.value.trim();
    const duplicate = Array.from(diagram().links.values()).some(link =>
        link.id !== linkEdit?.id && link.from === from && link.to === to
        && link.label.toLocaleLowerCase('ru') === label.toLocaleLowerCase('ru'));
    linkFields.label.setCustomValidity(duplicate ? messages.duplicateLink : '');
    if (!linkForm.reportValidity()) return;
    const id = linkEdit?.id ?? String(nextId++);
    diagram().links.set(id, { id, from, to, label });
    storage.changed();
    linkDialog.close();
    draw();
    focusItem('link', id);
});

function removeBlock() {
    const block = blockEdit.block;
    const group = block.kind === 'group';
    if (!window.confirm(group ? messages.removeGroup : messages.removeBlock)) return;
    const { blocks, links } = diagram();
    for (const [id, link] of links) {
        if (link.from === block.id || link.to === block.id) links.delete(id);
    }
    for (const item of blocks.values()) {
        if (item.group === block.id) item.group = '';
    }
    if (!isPeople()) {
        for (const item of diagrams.get('people').blocks.values()) {
            if (item.unit !== block.id) continue;
            item.unit = '';
            item.manualUnit = block.title;
        }
    }
    blocks.delete(block.id);
    storage.changed();
    blockDialog.close();
    draw();
    addBlockButton.focus();
}

function moveBlocks(block, dx, dy) {
    const members = block.kind === 'group'
        ? Array.from(diagram().blocks.values()).filter(item => item.group === block.id)
        : [];
    for (const item of [block, ...members]) {
        item.x += dx;
        item.y += dy;
    }
}

canvas.addEventListener('pointerdown', event => {
    const target = event.target.closest('[data-block]');
    if (!canEdit || !target || !event.isPrimary || event.button !== 0) return;
    event.preventDefault();
    target.focus({ preventScroll: true });
    const id = target.dataset.block;
    const { block, area } = scene.boxes.get(id);
    // Exclude the moving group members and any enclosing group that resizes with the moving block.
    const peers = Array.from(scene.boxes.values())
        .filter(box => box.block.id !== id && box.block.group !== id && box.block.id !== block.group)
        .map(box => box.area);
    drag = { id, area, peers, pointer: event.pointerId, x: event.clientX, y: event.clientY, dx: 0, dy: 0, moved: false,
        target: null };
    canvas.setPointerCapture(event.pointerId);
});

canvas.addEventListener('pointermove', event => {
    if (drag?.pointer !== event.pointerId) return;
    const dx = (event.clientX - drag.x) / view.zoom;
    const dy = (event.clientY - drag.y) / view.zoom;
    if (!drag.moved && Math.hypot(event.clientX - drag.x, event.clientY - drag.y) < 4) return;
    const aligned = alignBlock(drag.area, drag.peers, dx, dy, view.zoom);
    moveBlocks(diagram().blocks.get(drag.id), aligned.dx - drag.dx, aligned.dy - drag.dy);
    Object.assign(drag, aligned, { moved: true });
    const target = dropTarget(event, drag.id);
    if (target !== drag.target) {
        drag.target = target;
        status.textContent = target ? messages.linkDrop.replace('{0}', titleOf(diagram().blocks.get(target))) : '';
    }
    canvas.classList.add('is-dragging');
    if (!drawFrame) drawFrame = requestAnimationFrame(() => { drawFrame = null; draw(); });
});

function scenePoint(event) {
    const rect = canvas.getBoundingClientRect();
    return { x: view.x + (event.clientX - rect.left) / view.zoom, y: view.y + (event.clientY - rect.top) / view.zoom };
}

// The block or group header under the pointer, ignoring the moving block, its members and its own group.
function dropTarget(event, id) {
    const moving = diagram().blocks.get(id);
    const { x, y } = scenePoint(event);
    const candidates = Array.from(scene.boxes.values())
        .filter(box => box.block.id !== id && box.block.group !== id && box.block.id !== moving.group)
        .filter(({ anchor }) => x >= anchor.x && x <= anchor.x + anchor.width && y >= anchor.y && y <= anchor.y + anchor.height);
    // Cards are drawn above groups, so a card wins over the group header behind it.
    return (candidates.find(box => box.block.kind !== 'group') ?? candidates[0])?.block.id ?? null;
}

// Mind-map style: the dropped block becomes a child of the target and is placed under it, top to bottom.
function connect(parentId, childId) {
    const { blocks, links } = diagram();
    const parent = blocks.get(parentId);
    const child = blocks.get(childId);
    const exists = Array.from(links.values()).some(link =>
        (link.from === parentId && link.to === childId) || (link.from === childId && link.to === parentId));
    if (!exists) {
        const id = String(nextId++);
        links.set(id, { id, from: parentId, to: childId, label: '' });
    }
    const parentArea = scene.boxes.get(parentId).area;
    const childArea = scene.boxes.get(childId).area;
    const siblings = Array.from(links.values())
        .filter(link => link.from === parentId && link.to !== childId && scene.boxes.has(link.to))
        .map(link => scene.boxes.get(link.to).area)
        .filter(area => area.y >= parentArea.y + parentArea.height);
    const y = siblings.length ? Math.min(...siblings.map(area => area.y)) : parentArea.y + parentArea.height + 56;
    const x = siblings.length ? Math.max(...siblings.map(area => area.x + area.width)) + 32
        : parentArea.x + (parentArea.width - childArea.width) / 2;
    moveBlocks(child, Math.round(x - childArea.x), Math.round(y - childArea.y));
    status.textContent = (exists ? messages.linkExists : messages.linkAdded)
        .replace('{0}', titleOf(parent)).replace('{1}', titleOf(child));
}

function finishDrag(event) {
    if (drag?.pointer !== event.pointerId) return;
    const { id, moved, dx, dy, target } = drag;
    drag = null;
    canvas.classList.remove('is-dragging');
    if (moved) {
        if (target && event.type === 'pointerup') connect(target, id);
        else if (target) status.textContent = '';
        if (dx || dy || target) storage.changed();
        if (drawFrame) cancelAnimationFrame(drawFrame);
        drawFrame = null;
        draw();
    } else if (event.type === 'pointerup') {
        const block = diagram().blocks.get(id);
        openBlock(block.kind, block);
    }
}

canvas.addEventListener('pointerup', finishDrag);

// Pan the field by holding the left mouse button on an empty place (touch screens scroll natively).
viewport.addEventListener('pointerdown', event => {
    if (!event.isPrimary || event.button !== 0 || event.pointerType === 'touch'
        || event.target.closest('[data-block], [data-link], [data-link-label]')) return;
    if (event.target === viewport && (event.offsetX >= viewport.clientWidth || event.offsetY >= viewport.clientHeight)) return;
    event.preventDefault();
    pan = { pointer: event.pointerId, x: event.clientX, y: event.clientY,
        left: viewport.scrollLeft, top: viewport.scrollTop };
    viewport.setPointerCapture(event.pointerId);
    viewport.classList.add('is-panning');
});
viewport.addEventListener('pointermove', event => {
    if (pan?.pointer !== event.pointerId) return;
    viewport.scrollTo(pan.left - (event.clientX - pan.x), pan.top - (event.clientY - pan.y));
});
function finishPan(event) {
    if (pan?.pointer !== event.pointerId) return;
    pan = null;
    viewport.classList.remove('is-panning');
}
viewport.addEventListener('pointerup', finishPan);
viewport.addEventListener('lostpointercapture', finishPan);
canvas.addEventListener('lostpointercapture', finishDrag);
canvas.addEventListener('click', event => {
    const blockTarget = !canEdit && event.target.closest('[data-block]');
    if (blockTarget) {
        const block = diagram().blocks.get(blockTarget.dataset.block);
        openBlock(block.kind, block);
        return;
    }
    const target = event.target.closest('[data-link], [data-link-label]');
    if (target) openLink(diagram().links.get(target.dataset.link ?? target.dataset.linkLabel));
});
canvas.addEventListener('keydown', event => {
    const block = diagram().blocks.get(event.target.dataset.block);
    const link = diagram().links.get(event.target.dataset.link);
    if (event.key === 'Enter' || event.key === ' ') {
        if (!block && !link) return;
        event.preventDefault();
        if (block) openBlock(block.kind, block);
        else openLink(link);
        return;
    }
    if (!canEdit || !block) return;
    const directions = { ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1] };
    const direction = directions[event.key];
    if (!direction) return;
    event.preventDefault();
    moveBlocks(block, direction[0] * 16, direction[1] * 16);
    storage.changed();
    draw();
    revealBlock(block);
});

function zoom(action) {
    if (!diagram().blocks.size && action === 'fit') return;
    const area = scene.area;
    const fit = action === 'fit';
    centered = fit;
    const x = fit ? area.x + area.width / 2 : view.x + (viewport.scrollLeft + viewport.clientWidth / 2) / view.zoom;
    const y = fit ? area.y + area.height / 2 : view.y + (viewport.scrollTop + viewport.clientHeight / 2) / view.zoom;
    const scale = fit ? Math.min(1, Math.max(1, viewport.clientWidth - 48) / area.width, Math.max(1, viewport.clientHeight - 48) / area.height)
        : Math.max(Math.min(0.15, view.zoom), Math.min(2, view.zoom * (action === 'in' ? 1.25 : 0.8)));
    diagram().zoom = scale;
    sizeCanvas();
    updateControls();
    viewport.scrollTo((x - view.x) * scale - viewport.clientWidth / 2,
        (y - view.y) * scale - viewport.clientHeight / 2);
}

async function download(format) {
    exporting = true;
    const kindName = messages['exportFile' + (mode === 'people' ? 'People' : 'Organization')];
    const company = root.dataset.companyName;
    const base = company ? company + ' - ' + kindName : kindName.charAt(0).toUpperCase() + kindName.slice(1);
    const filename = base.replace(/[\\/:*?"<>|\u0000-\u001f]+/g, ' ').replace(/\s+/g, ' ').trim() + '.' + format;
    status.textContent = messages.exporting;
    updateControls();
    try {
        const file = await exportScheme(scene, format);
        const url = URL.createObjectURL(file);
        const link = document.createElement('a');
        link.href = url;
        link.download = filename;
        document.body.append(link);
        link.click();
        link.remove();
        setTimeout(() => URL.revokeObjectURL(url), 1000);
        status.textContent = '';
    } catch (error) {
        console.error(error);
        status.textContent = messages.exportError;
    } finally {
        exporting = false;
        updateControls();
    }
}

modeButtons.forEach(button => button.addEventListener('click', () => setMode(button.dataset.mode)));
exportButtons.forEach(button => button.addEventListener('click', () => download(button.dataset.export)));
root.querySelectorAll('[data-zoom]').forEach(button => button.addEventListener('click', () => zoom(button.dataset.zoom)));
addBlockButton.addEventListener('click', () => openBlock(isPeople() ? 'person' : ''));
addGroupButton.addEventListener('click', () => openBlock('group'));
addLinkButton.addEventListener('click', () => openLink());
blockFields.unit.addEventListener('change', updateManualUnit);
blockFields.title.addEventListener('input', () => blockFields.title.setCustomValidity(''));
blockFields.manualUnit.addEventListener('input', () => blockFields.manualUnit.setCustomValidity(''));
linkForm.addEventListener('input', () => linkFields.label.setCustomValidity(''));
linkFields.from.addEventListener('change', () => setLinkTargets(linkFields.to.value));

for (const dialog of [blockDialog, linkDialog]) {
    dialog.querySelector('[data-cancel]').addEventListener('click', () => dialog.close());
}
blockDialog.querySelector('[data-remove]').addEventListener('click', removeBlock);
linkDialog.querySelector('[data-remove]').addEventListener('click', () => {
    diagram().links.delete(linkEdit.id);
    storage.changed();
    linkDialog.close();
    draw();
    addLinkButton.focus();
});

linkSuggestions.forEach(option => { option.disabled = option.dataset.for !== mode; });
storage = setupSchemeStorage(root, messages, readGraph, restoreGraph, { get, draw, zoom, openBlock, updateManualUnit, unitName });
draw();
new ResizeObserver(sizeCanvas).observe(viewport);
new MutationObserver(draw).observe(document.documentElement, { attributeFilter: ['data-theme', 'data-palette'] });
