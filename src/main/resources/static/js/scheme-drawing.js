const SVG = 'http://www.w3.org/2000/svg';
const font = 'Arial, sans-serif';
const measure = document.createElement('canvas').getContext('2d');
const cardWidth = 224;
const exportColors = {
    card: '#ffffff', group: '#f0f3f5', border: '#87949f', arrow: '#4a5967',
    text: '#1c242b', muted: '#4a5967'
};

function svg(name, attributes = {}, value) {
    const element = document.createElementNS(SVG, name);
    for (const [key, attribute] of Object.entries(attributes)) element.setAttribute(key, attribute);
    if (value !== undefined) element.textContent = value;
    return element;
}

function textWidth(value, size, weight) {
    measure.font = weight + ' ' + size + 'px ' + font;
    return measure.measureText(value).width;
}

function wrap(value, width, size, weight) {
    if (!value) return [];
    const lines = [];
    let line = '';
    for (const word of value.split(/\s+/u)) {
        const next = line ? line + ' ' + word : word;
        if (textWidth(next, size, weight) <= width) {
            line = next;
            continue;
        }
        if (line) lines.push(line);
        line = '';
        for (const character of word) {
            if (line && textWidth(line + character, size, weight) > width) {
                lines.push(line);
                line = '';
            }
            line += character;
        }
    }
    if (line) lines.push(line);
    return lines;
}

function bounds(boxes, padding = 0) {
    if (!boxes.length) return { x: 0, y: 0, width: 1, height: 1 };
    let left = Infinity;
    let top = Infinity;
    let right = -Infinity;
    let bottom = -Infinity;
    for (const box of boxes) {
        left = Math.min(left, box.x);
        top = Math.min(top, box.y);
        right = Math.max(right, box.x + box.width);
        bottom = Math.max(bottom, box.y + box.height);
    }
    return { x: left - padding, y: top - padding, width: right - left + 2 * padding, height: bottom - top + 2 * padding };
}

function center(box) {
    return { x: box.x + box.width / 2, y: box.y + box.height / 2 };
}

function axisMatch(moving, peers, axis, tolerance) {
    const horizontal = axis === 'x';
    const size = horizontal ? 'width' : 'height';
    const cross = horizontal ? 'y' : 'x';
    const crossSize = horizontal ? 'height' : 'width';
    const anchors = box => [box[axis], box[axis] + box[size] / 2, box[axis] + box[size]];
    const movingAnchors = anchors(moving);
    let best = null;
    for (const peer of peers) {
        const peerAnchors = anchors(peer);
        const proximity = Math.abs(moving[cross] + moving[crossSize] / 2 - peer[cross] - peer[crossSize] / 2);
        for (const [sourceIndex, source] of movingAnchors.entries()) {
            for (const [targetIndex, position] of peerAnchors.entries()) {
                const delta = position - source;
                const distance = Math.abs(delta);
                if (distance > tolerance) continue;
                const sameAnchor = sourceIndex === targetIndex;
                if (!best || distance < best.distance
                    || (distance === best.distance && (sameAnchor !== best.sameAnchor ? sameAnchor : proximity < best.proximity))) {
                    best = { position, delta, distance, sameAnchor, proximity, peer };
                }
            }
        }
    }
    return best;
}

export function alignBlock(area, peers, dx, dy, zoom) {
    const moving = { ...area, x: area.x + dx, y: area.y + dy };
    const tolerance = 7 / zoom;
    const vertical = axisMatch(moving, peers, 'x', tolerance);
    const horizontal = axisMatch(moving, peers, 'y', tolerance);
    const snappedX = dx + (vertical?.delta ?? 0);
    const snappedY = dy + (horizontal?.delta ?? 0);
    const x = area.x + snappedX;
    const y = area.y + snappedY;
    const padding = Math.min(20, 12 / zoom);
    const guides = [];
    if (vertical) {
        const { position, peer } = vertical;
        guides.push({ x1: position, x2: position,
            y1: Math.min(y, peer.y) - padding, y2: Math.max(y + area.height, peer.y + peer.height) + padding });
    }
    if (horizontal) {
        const { position, peer } = horizontal;
        guides.push({ y1: position, y2: position,
            x1: Math.min(x, peer.x) - padding, x2: Math.max(x + area.width, peer.x + peer.width) + padding });
    }
    return { dx: snappedX, dy: snappedY, guides };
}

export function drawAlignmentGuides(canvas, guides) {
    if (!guides?.length) return;
    const overlay = svg('g', { class: 'scheme-guides', 'aria-hidden': 'true', 'pointer-events': 'none' });
    for (const guide of guides) overlay.append(svg('line', { ...guide, 'vector-effect': 'non-scaling-stroke' }));
    canvas.append(overlay);
}

function port(box, toward) {
    const middle = center(box);
    const dx = toward.x - middle.x;
    const dy = toward.y - middle.y;
    const factor = Math.min((box.width / 2 + 2) / Math.abs(dx), (box.height / 2 + 2) / Math.abs(dy));
    return Number.isFinite(factor) ? { x: middle.x + dx * factor, y: middle.y + dy * factor } : middle;
}

function measureLinkLabel(value) {
    const lines = wrap(value, 166, 12, 500);
    if (!lines.length) return null;
    return { lines, width: Math.max(...lines.map(line => textWidth(line, 12, 500))) + 14,
        height: lines.length * 15 + 8 };
}

function parallelSpacing(labels, from, to) {
    const dx = to.x - from.x;
    const dy = to.y - from.y;
    const length = Math.hypot(dx, dy);
    const width = Math.max(0, ...labels.map(label => label?.width ?? 0)) + 8;
    const height = Math.max(0, ...labels.map(label => label?.height ?? 0)) + 8;
    const normalX = length ? Math.abs(dy) / length : 0;
    const normalY = length ? Math.abs(dx) / length : 1;
    // At the midpoint a quadratic curve gets half of its control-point offset.
    return Math.max(56, 2 * Math.min(width / normalX, height / normalY));
}

function lineGeometry(edge, boxes, offset, labelSize) {
    const from = boxes.get(edge.from).anchor;
    const to = boxes.get(edge.to).anchor;
    const a = center(from);
    const b = center(to);
    const length = Math.hypot(b.x - a.x, b.y - a.y);
    const control = {
        x: (a.x + b.x) / 2 - (length ? (b.y - a.y) / length : 0) * offset,
        y: (a.y + b.y) / 2 + (length ? (b.x - a.x) / length : -1) * offset
    };
    const start = port(from, control);
    const end = port(to, control);
    const angle = Math.atan2(end.y - control.y, end.x - control.x);
    const left = { x: end.x - 11 * Math.cos(angle - 0.45), y: end.y - 11 * Math.sin(angle - 0.45) };
    const right = { x: end.x - 11 * Math.cos(angle + 0.45), y: end.y - 11 * Math.sin(angle + 0.45) };
    const label = labelSize && {
        ...labelSize,
        x: (start.x + 2 * control.x + end.x) / 4 - labelSize.width / 2,
        y: (start.y + 2 * control.y + end.y) / 4 - labelSize.height / 2
    };
    return { edge, start, end, control, left, right, label };
}

export function layoutScheme(model, kindNames, unitName) {
    const boxes = new Map();
    const groups = new Map();
    for (const block of model.blocks.values()) {
        const title = wrap(block.title, cardWidth - 28, 15, 700);
        if (block.kind === 'group') {
            groups.set(block.id, { block, title, members: [] });
            continue;
        }
        const kind = kindNames.get(block.kind) ?? '';
        const detail = [block.detail, unitName(block)].flatMap(value => wrap(value, cardWidth - 28, 12, 400));
        const firstTitle = kind ? 40 : 25;
        const height = firstTitle + (title.length - 1) * 18 + detail.length * 15 + 15;
        const area = { x: block.x, y: block.y, width: cardWidth, height };
        boxes.set(block.id, { block, title, detail, kind, firstTitle, area, anchor: area });
    }
    for (const box of boxes.values()) groups.get(box.block.group)?.members.push(box.area);
    for (const { block, title, members } of groups.values()) {
        const header = 23 + title.length * 18;
        const area = members.length ? bounds(members, 18)
            : { x: block.x, y: block.y, width: cardWidth + 36, height: 58 };
        if (members.length) {
            area.y -= header;
            area.height += header;
        } else {
            area.height = Math.max(area.height, header);
        }
        const anchor = { ...area, height: header };
        boxes.set(block.id, { block, title, area, anchor });
    }

    const pairs = new Map();
    for (const link of model.links.values()) {
        const key = [link.from, link.to].sort().join(':');
        if (!pairs.has(key)) pairs.set(key, []);
        pairs.get(key).push(link);
    }
    const links = [];
    const extents = Array.from(boxes.values(), box => box.area);
    for (const pair of pairs.values()) {
        const labels = pair.map(link => measureLinkLabel(link.label));
        const { from, to } = pair[0];
        const spacing = pair.length > 1 ? parallelSpacing(labels, center(boxes.get(from).anchor), center(boxes.get(to).anchor)) : 0;
        for (const [index, link] of pair.entries()) {
            const direction = link.from < link.to ? 1 : -1;
            const offset = (index - (pair.length - 1) / 2) * direction * spacing;
            const geometry = lineGeometry(link, boxes, offset, labels[index]);
            links.push(geometry);
            const { start, control, end, left, right, label } = geometry;
            extents.push(...[start, control, end, left, right].map(point => ({ ...point, width: 0, height: 0 })));
            if (label) extents.push(label);
        }
    }
    return { boxes, links, area: bounds(extents) };
}

function addLines(group, lines, x, y, { fill, size, weight = 400, step, align = 'start' }) {
    lines.forEach((value, index) => {
        group.append(svg('text', {
            x, y: y + index * step, fill, 'font-size': size, 'font-weight': weight, 'text-anchor': align
        }, value));
    });
}

// An untitled block shows a muted placeholder instead of a bold name.
function titleStyle(block, colors) {
    return block.placeholder ? { size: 15, weight: 400, fill: colors.muted, step: 18 }
        : { size: 15, weight: 700, fill: colors.text, step: 18 };
}

function drawBlock(box, colors, interactive) {
    const { block, area, anchor, title, detail, kind, firstTitle } = box;
    const group = svg('g');
    if (interactive) {
        group.setAttribute('data-block', block.id);
        group.setAttribute('tabindex', '0');
        group.setAttribute('role', 'button');
        group.setAttribute('aria-label', [block.title, kind, ...(detail ?? [])].filter(Boolean).join(', '));
    }
    if (block.kind === 'group') {
        group.append(svg('rect', { ...area, rx: 9, fill: colors.group, stroke: colors.border, 'pointer-events': 'none', 'data-outline': '' }));
        if (interactive) group.append(svg('rect', { ...anchor, rx: 9, fill: 'transparent' }));
        addLines(group, title, area.x + 14, area.y + 25, titleStyle(block, colors));
        return group;
    }
    group.append(svg('rect', { ...area, rx: 8, fill: colors.card, stroke: colors.border, 'data-outline': '' }));
    if (kind) addLines(group, [kind], area.x + 14, area.y + 19, { size: 11, fill: colors.muted, step: 15 });
    addLines(group, title, area.x + 14, area.y + firstTitle, titleStyle(block, colors));
    addLines(group, detail, area.x + 14, area.y + firstTitle + (title.length - 1) * 18 + 19,
        { size: 12, fill: colors.muted, step: 15 });
    return group;
}

function drawLink(geometry, boxes, colors, interactive) {
    const { edge, start, control, end, left, right } = geometry;
    const d = 'M ' + start.x + ' ' + start.y + ' Q ' + control.x + ' ' + control.y + ' ' + end.x + ' ' + end.y;
    const group = svg('g');
    if (interactive) {
        const from = boxes.get(edge.from).block.title;
        const to = boxes.get(edge.to).block.title;
        group.setAttribute('data-link', edge.id);
        group.setAttribute('tabindex', '0');
        group.setAttribute('role', 'button');
        group.setAttribute('aria-label', from + ' → ' + to + (edge.label ? ' · ' + edge.label : ''));
        group.append(svg('path', { d, fill: 'none', stroke: 'transparent', 'stroke-width': 14 }));
    }
    group.append(svg('path', { d, fill: 'none', stroke: colors.arrow, 'stroke-width': 1.65, 'data-link-line': '' }));
    group.append(svg('polygon', { points: [end, left, right].map(point => point.x + ',' + point.y).join(' '), fill: colors.arrow }));
    return group;
}

function drawLinkLabel({ edge, label }, colors, interactive) {
    const group = svg('g');
    if (interactive) {
        group.setAttribute('data-link-label', edge.id);
        group.setAttribute('aria-hidden', 'true');
    }
    const { lines, ...area } = label;
    group.append(svg('rect', { ...area, rx: 4, fill: colors.card, stroke: colors.border, 'stroke-width': 0.7 }));
    addLines(group, lines, area.x + area.width / 2, area.y + 15,
        { size: 12, weight: 500, fill: colors.text, step: 15, align: 'middle' });
    return group;
}

export function drawScheme(element, scene, colors = exportColors, interactive = false) {
    element.setAttribute('font-family', font);
    const groups = [];
    const cards = [];
    for (const box of scene.boxes.values()) {
        const layer = box.block.kind === 'group' ? groups : cards;
        layer.push(drawBlock(box, colors, interactive));
    }
    const links = scene.links.map(link => drawLink(link, scene.boxes, colors, interactive));
    const labels = scene.links.filter(link => link.label).map(link => drawLinkLabel(link, colors, interactive));
    element.replaceChildren(...groups, ...links, ...cards, ...labels);
}

function asBlob(canvas, type, quality) {
    return new Promise((resolve, reject) => {
        canvas.toBlob(blob => blob ? resolve(blob) : reject(new Error('Cannot encode scheme image')), type, quality);
    });
}

async function makePdf(canvas, width, height) {
    const jpeg = await asBlob(canvas, 'image/jpeg', 0.96);
    const ratio = Math.min(0.75, 14000 / Math.max(width, height));
    const pageWidth = (width * ratio).toFixed(2);
    const pageHeight = (height * ratio).toFixed(2);
    const paint = 'q\n' + pageWidth + ' 0 0 ' + pageHeight + ' 0 0 cm\n/Diagram Do\nQ\n';
    const encoder = new TextEncoder();
    const parts = [];
    const offsets = [0];
    let length = 0;

    function append(value) {
        const bytes = typeof value === 'string' ? encoder.encode(value) : value;
        parts.push(bytes);
        length += bytes.size ?? bytes.byteLength;
    }

    // One PDF page containing the same drawing as the PNG, as an embedded JPEG.
    function object(...body) {
        const index = offsets.length;
        offsets.push(length);
        append(index + ' 0 obj\n');
        body.forEach(append);
        append('\nendobj\n');
    }

    append('%PDF-1.4\n%\u00e2\u00e3\u00cf\u00d3\n');
    object('<< /Type /Catalog /Pages 2 0 R >>');
    object('<< /Type /Pages /Kids [3 0 R] /Count 1 >>');
    object('<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ' + pageWidth + ' ' + pageHeight
        + '] /Resources << /XObject << /Diagram 4 0 R >> >> /Contents 5 0 R >>');
    object('<< /Type /XObject /Subtype /Image /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode'
        + ' /Width ' + canvas.width + ' /Height ' + canvas.height + ' /Length ' + jpeg.size + ' >>\nstream\n', jpeg, '\nendstream');
    object('<< /Length ' + encoder.encode(paint).byteLength + ' >>\nstream\n', paint, 'endstream');
    const xref = length;
    append('xref\n0 ' + offsets.length + '\n0000000000 65535 f \n');
    for (const offset of offsets.slice(1)) append(String(offset).padStart(10, '0') + ' 00000 n \n');
    append('trailer\n<< /Size ' + offsets.length + ' /Root 1 0 R >>\nstartxref\n' + xref + '\n%%EOF\n');
    return new Blob(parts, { type: 'application/pdf' });
}

export async function exportScheme(scene, format) {
    const x = Math.floor(scene.area.x) - 24;
    const y = Math.floor(scene.area.y) - 24;
    const width = Math.ceil(scene.area.x + scene.area.width) + 24 - x;
    const height = Math.ceil(scene.area.y + scene.area.height) + 24 - y;
    const scale = Math.min(2, 8192 / Math.max(width, height), Math.sqrt(14000000 / (width * height)));
    const drawing = svg('svg', { viewBox: [x, y, width, height].join(' '), width, height });
    drawScheme(drawing, scene);
    const imageBlob = new Blob([new XMLSerializer().serializeToString(drawing)], { type: 'image/svg+xml;charset=utf-8' });
    const url = URL.createObjectURL(imageBlob);
    const canvas = document.createElement('canvas');
    canvas.width = Math.max(1, Math.floor(width * scale));
    canvas.height = Math.max(1, Math.floor(height * scale));
    try {
        const image = new Image();
        image.src = url;
        await image.decode();
        const context = canvas.getContext('2d', { alpha: false });
        context.fillStyle = '#ffffff';
        context.fillRect(0, 0, canvas.width, canvas.height);
        context.drawImage(image, 0, 0, canvas.width, canvas.height);
        return format === 'pdf' ? await makePdf(canvas, width, height) : await asBlob(canvas, 'image/png');
    } finally {
        URL.revokeObjectURL(url);
    }
}
