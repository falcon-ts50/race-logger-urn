// Offline Rally map and driver-relative G display. Both use the same signed load channels.
function createLoadMap() {
    'use strict';
    const neutral = [22, 132, 85], throttle = [201, 77, 63], braking = [43, 99, 166];
    const maxBandPixels = 15, slipThresholdDegrees = 8;
    let vertices = [], pixelsPerMetre = 0;

    function loadColor(longitudinal) {
        if (!Number.isFinite(longitudinal)) return '#99a69f';
        const target = longitudinal >= 0 ? throttle : braking;
        const blend = Math.max(0, Math.min(1, (Math.abs(longitudinal) - .025) / (.55 - .025)));
        return 'rgb(' + neutral.map((v, i) => Math.round(v + (target[i] - v) * blend)).join(',') + ')';
    }

    function bodyAxis(row) {
        const x = row[6], z = row[7];
        if (!Number.isFinite(x) || !Number.isFinite(z)) return null;
        const length = Math.hypot(x, z);
        return length > .001 ? {x: -x / length, y: -z / length} : null;
    }

    function project(surface, rows) {
        let minX = Infinity, maxX = -Infinity, minZ = Infinity, maxZ = -Infinity;
        for (const [, x, z] of rows) {
            minX = Math.min(minX, x);
            maxX = Math.max(maxX, x);
            minZ = Math.min(minZ, z);
            maxZ = Math.max(maxZ, z);
        }
        const {width, height} = surface;
        const padding = Math.min(32, Math.min(width, height) / 4);
        const scale = Math.min((width - 2 * padding) / Math.max(1, maxX - minX),
            (height - 2 * padding) / Math.max(1, maxZ - minZ));
        pixelsPerMetre = scale;
        return rows.map(row => {
            // Calibrated Rally view: world +X is screen-left and +Z is screen-up.
            const x = width / 2 - (row[1] - (minX + maxX) / 2) * scale;
            const y = height / 2 - (row[2] - (minZ + maxZ) / 2) * scale;
            const axis = bodyAxis(row);
            const side = row[5];
            let edge = null;
            if (axis && Number.isFinite(side)) {
                // Clockwise normal to the car's nose, even while reversing or moving sideways.
                const offset = maxBandPixels * Math.max(-1, Math.min(1, side));
                edge = {x: x - axis.y * offset, y: y + axis.x * offset};
            }
            return {x, y, axis, edge, side, time: row[0], segment: row[4], longitudinal: row[3],
                slip: row[8], physicsSegment: row[9], velocityX: row[10], velocityZ: row[11]};
        });
    }

    function continuousPhysics(a, b) {
        // Older trajectories omit this field. New data uses null for missing physics.
        return a.physicsSegment !== null && a.physicsSegment === b.physicsSegment;
    }

    function mixChannel(a, b, fraction) {
        return Number.isFinite(a) && Number.isFinite(b) ? a + (b - a) * fraction : null;
    }

    function polygon(ctx, points) {
        ctx.beginPath();
        ctx.moveTo(points[0].x, points[0].y);
        for (const p of points.slice(1)) ctx.lineTo(p.x, p.y);
        ctx.closePath();
        ctx.fill();
    }

    function line(ctx, a, b) {
        ctx.beginPath();
        ctx.moveTo(a.x, a.y);
        ctx.lineTo(b.x, b.y);
        ctx.stroke();
    }

    function band(ctx, a, b) {
        if (!a.edge || !b.edge) return;
        // Adjacent anti-aliased polygons otherwise leave hairline seams on a dense stage.
        ctx.lineWidth = .55;
        line(ctx, a, a.edge);
        if (a.side * b.side < 0) {
            // The outer edge meets the measured line where lateral load crosses zero.
            const t = a.side / (a.side - b.side);
            const zero = {x: a.x + (b.x - a.x) * t, y: a.y + (b.y - a.y) * t};
            polygon(ctx, [a, a.edge, zero]);
            polygon(ctx, [zero, b.edge, b]);
        } else {
            polygon(ctx, [a, a.edge, b.edge, b]);
        }
    }

    function drawSlipHatches(ctx) {
        ctx.strokeStyle = '#ac6413';
        ctx.lineWidth = 1.25;
        let spacing = 0;
        for (let i = 1; i < vertices.length; i++) {
            const a = vertices[i - 1], b = vertices[i];
            if (a.segment !== b.segment || !continuousPhysics(a, b)
                    || !(a.slip >= slipThresholdDegrees && b.slip >= slipThresholdDegrees)) {
                spacing = 0;
                continue;
            }
            const dx = b.x - a.x, dy = b.y - a.y, length = Math.hypot(dx, dy);
            if (!length) continue;
            const sx = (-4 * dy + 2 * dx) / length, sy = (4 * dx + 2 * dy) / length;
            // Space texture in screen pixels so dense samples do not become a solid amber line.
            for (; spacing <= length; spacing += 12) {
                const x = a.x + dx * spacing / length, y = a.y + dy * spacing / length;
                line(ctx, {x: x - sx, y: y - sy}, {x: x + sx, y: y + sy});
            }
            spacing -= length;
        }
    }

    function draw(surface, rows, startLabel, metresLabel) {
        vertices = surface && rows.length ? project(surface, rows) : [];
        if (!vertices.length) return;
        const {ctx} = surface;
        ctx.lineCap = 'round';
        for (let i = 1; i < vertices.length; i++) {
            const a = vertices[i - 1], b = vertices[i];
            if (a.segment !== b.segment || (a.x === b.x && a.y === b.y)) continue;
            const fresh = continuousPhysics(a, b);
            ctx.fillStyle = ctx.strokeStyle = loadColor(fresh ? mixChannel(a.longitudinal, b.longitudinal, .5) : null);
            if (fresh) band(ctx, a, b);
            // A thin coloured trace remains visible at zero lateral load.
            ctx.lineWidth = 3.2;
            line(ctx, a, b);
        }
        drawSlipHatches(ctx);
        // The same constant-width reference edge runs through loaded and unloaded sections.
        ctx.strokeStyle = '#f1f4f0';
        ctx.lineWidth = 1.8;
        ctx.beginPath();
        for (let i = 0; i < vertices.length; i++) {
            const p = vertices[i];
            if (!i || p.segment !== vertices[i - 1].segment) ctx.moveTo(p.x, p.y);
            else ctx.lineTo(p.x, p.y);
        }
        ctx.stroke();
        ctx.strokeStyle = '#233c32';
        ctx.lineWidth = .9;
        ctx.stroke();
        drawOrigin(surface, startLabel);
        if (metresLabel) drawScale(surface, metresLabel);
    }

    function drawOrigin({ctx, width, height}, label) {
        const start = vertices[0];
        ctx.fillStyle = '#fcfcf9';
        ctx.strokeStyle = '#233c32';
        ctx.lineWidth = 1.6;
        ctx.beginPath();
        ctx.arc(start.x, start.y, 4.5, 0, 2 * Math.PI);
        ctx.fill();
        ctx.stroke();
        if (!label) return;
        // Lay the label on the side away from the first stretch of road where room permits.
        const next = vertices.find(p => p.segment === start.segment && Math.hypot(p.x - start.x, p.y - start.y) > 22);
        let right = next ? next.x < start.x : start.x < width / 2;
        ctx.font = '11px system-ui, sans-serif';
        const textWidth = ctx.measureText(label).width + 14;
        if (width - start.x < textWidth) right = false;
        if (start.x < textWidth) right = true;
        const y = Math.max(12, Math.min(height - 4, start.y + (next && next.y < start.y ? 14 : -7)));
        ctx.textAlign = right ? 'left' : 'right';
        ctx.fillStyle = '#354e41';
        ctx.fillText(label, start.x + (right ? 9 : -9), y);
    }

    function drawScale({ctx, width}, unit) {
        const available = Math.min(88, width * .22) / pixelsPerMetre;
        if (available < 1) return;
        const magnitude = 10 ** Math.floor(Math.log10(available));
        const metres = ([5, 2, 1].find(f => f * magnitude <= available) ?? 1) * magnitude;
        const x = 13, y = 22, end = x + metres * pixelsPerMetre;
        ctx.lineWidth = 1.25;
        ctx.strokeStyle = ctx.fillStyle = '#485e53';
        ctx.beginPath();
        ctx.moveTo(x, y - 4);
        ctx.lineTo(x, y);
        ctx.lineTo(end, y);
        ctx.lineTo(end, y - 4);
        ctx.stroke();
        ctx.textAlign = 'left';
        ctx.font = '10px system-ui, sans-serif';
        ctx.fillText(metres + ' ' + unit, x, y - 7);
    }

    function seek(time, marker) {
        let lo = 0, hi = vertices.length;
        while (lo < hi) {
            const mid = (lo + hi) >>> 1;
            if (vertices[mid].time < time) lo = mid + 1;
            else hi = mid;
        }
        const b = vertices[lo], a = b?.time === time ? b : vertices[lo - 1];
        marker.hidden = !a || !b || a.segment !== b.segment;
        if (marker.hidden) return null;
        const t = a === b ? 0 : (time - a.time) / (b.time - a.time);
        marker.style.left = (a.x + (b.x - a.x) * t) + 'px';
        marker.style.top = (a.y + (b.y - a.y) * t) + 'px';
        let angle = null;
        const fresh = continuousPhysics(a, b);
        if (fresh && a.axis && b.axis) {
            const dx = a.axis.x + (b.axis.x - a.axis.x) * t;
            const dy = a.axis.y + (b.axis.y - a.axis.y) * t;
            if (Math.hypot(dx, dy) > .001) angle = Math.atan2(dx, -dy) * 180 / Math.PI;
        }
        marker.setAttribute('data-heading', String(angle !== null));
        marker.style.transform = 'translate(-50%, -50%) rotate(' + (angle ?? 0) + 'deg)';
        const vx = mixChannel(a.velocityX, b.velocityX, t), vz = mixChannel(a.velocityZ, b.velocityZ, t);
        const moving = fresh && vx !== null && vz !== null && Math.hypot(vx, vz) >= 1;
        marker.setAttribute('data-course', String(moving));
        if (moving) {
            const course = Math.atan2(-vx, vz) * 180 / Math.PI;
            marker.style.setProperty('--course-angle', (course - (angle ?? 0)) + 'deg');
        }
        const lateral = fresh ? mixChannel(a.side, b.side, t) : null;
        const showLoad = angle !== null && lateral !== null && Math.abs(lateral) > .025;
        marker.setAttribute('data-lateral', showLoad ? (lateral > 0 ? 'right' : 'left') : 'none');
        if (showLoad) marker.style.setProperty('--load-length', (7 + maxBandPixels * Math.min(1, Math.abs(lateral))) + 'px');
        return fresh ? {longitudinal: mixChannel(a.longitudinal, b.longitudinal, t), lateral} : null;
    }

    function pick(x, y) {
        let time = null, best = 18 ** 2;
        for (let i = 0; i < vertices.length; i++) {
            const b = vertices[i], previous = vertices[i - 1];
            const a = previous?.segment === b.segment ? previous : b;
            const dx = b.x - a.x, dy = b.y - a.y;
            const length2 = dx * dx + dy * dy;
            const t = length2 ? Math.max(0, Math.min(1, ((x - a.x) * dx + (y - a.y) * dy) / length2)) : 0;
            const distance2 = (a.x + t * dx - x) ** 2 + (a.y + t * dy - y) ** 2;
            if (distance2 < best) {
                best = distance2;
                time = a.time + t * (b.time - a.time);
            }
        }
        return time;
    }

    function rose(surface, longitudinal, lateral, labels) {
        if (!surface) return;
        const {width, height, ctx} = surface;
        const cx = width / 2, cy = height / 2;
        const radius = Math.max(1, Math.min(cx - 16, cy - 15));
        ctx.strokeStyle = '#a5b6aa';
        ctx.lineWidth = 1;
        for (const fraction of [.5, 1]) {
            ctx.beginPath();
            ctx.arc(cx, cy, radius * fraction, 0, Math.PI * 2);
            ctx.stroke();
        }
        line(ctx, {x: cx - radius, y: cy}, {x: cx + radius, y: cy});
        line(ctx, {x: cx, y: cy - radius}, {x: cx, y: cy + radius});
        if (labels) {
            ctx.fillStyle = '#475e52';
            ctx.textAlign = 'center';
            ctx.font = '10px system-ui, sans-serif';
            ctx.fillText(labels.front, cx, cy - radius - 3);
            ctx.fillText(labels.back, cx, cy + radius + 11);
            ctx.fillText(labels.left, cx - radius - 8, cy + 3);
            ctx.fillText(labels.right, cx + radius + 8, cy + 3);
            ctx.textAlign = 'left';
            ctx.font = '9px system-ui, sans-serif';
            ctx.fillText(labels.half ?? '0.5', cx + 2, cy - radius / 2 + 10);
            ctx.fillText('1', cx + 2, cy - radius + 10);
        }
        if (!Number.isFinite(longitudinal) || !Number.isFinite(lateral)) return;
        // The rim represents one raw unit. Clip radially so overload preserves direction.
        const gain = radius / Math.max(1, Math.hypot(lateral, longitudinal));
        const p = {x: cx + lateral * gain, y: cy + longitudinal * gain};
        ctx.strokeStyle = ctx.fillStyle = loadColor(longitudinal);
        ctx.lineWidth = 1.8;
        line(ctx, {x: cx, y: cy}, p);
        ctx.beginPath();
        ctx.arc(p.x, p.y, 3.5, 0, Math.PI * 2);
        ctx.fill();
    }

    return {draw, seek, pick, rose};
}
