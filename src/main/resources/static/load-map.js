// Offline Rally trajectory in world metres. The route never rotates with the car.
function createLoadMap() {
    'use strict';
    let palette, neutral, throttle, braking;
    const maxBandPixels = 15, slipThresholdDegrees = 8, carLength = 4.5, carWidth = 2;
    let overview = indexTrack([]), local = overview, lastDetail = null;
    let camera = null, navigator = null, overviewCache = null, cursorTime = 0, pass = null;

    function setPalette(colors) {
        palette = colors;
        // The three load endpoints use six-digit sRGB hex in the CSS, just like the legend.
        const channels = hex => [1, 3, 5].map(offset => parseInt(hex.slice(offset, offset + 2), 16));
        neutral = channels(colors['load-neutral']);
        throttle = channels(colors['load-accel']);
        braking = channels(colors['load-decel']);
        overviewCache = null;
    }

    function loadColor(longitudinal) {
        if (!Number.isFinite(longitudinal)) return palette['chart-route'];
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

    function bounds() {
        return {minX: Infinity, maxX: -Infinity, minZ: Infinity, maxZ: -Infinity};
    }

    function include(b, p) {
        b.minX = Math.min(b.minX, p.x);
        b.maxX = Math.max(b.maxX, p.x);
        b.minZ = Math.min(b.minZ, p.z);
        b.maxZ = Math.max(b.maxZ, p.z);
    }

    // Each block includes the previous endpoint for strokes spanning its boundary.
    function indexTrack(points) {
        const extent = bounds(), blocks = [];
        for (let from = 0; from < points.length; from += 128) {
            const end = Math.min(points.length, from + 128), box = bounds();
            for (let i = Math.max(0, from - 1); i < end; i++) include(box, points[i]);
            include(extent, {x: box.minX, z: box.minZ});
            include(extent, {x: box.maxX, z: box.maxZ});
            blocks.push({from, end, box});
        }
        return {points, extent, blocks};
    }

    function decode(rows) {
        let distance = 0, previous = null;
        return rows.map(row => {
            if (Number.isFinite(row[12])) distance = row[12];
            else if (previous && previous.segment === row[4]) distance += Math.hypot(row[1] - previous.x, row[2] - previous.z);
            previous = {time: row[0], x: row[1], z: row[2], longitudinal: row[3], segment: row[4],
                side: row[5], axis: bodyAxis(row), slip: row[8], physicsSegment: row[9],
                velocityX: row[10], velocityZ: row[11], distance};
            return previous;
        });
    }

    function setRows(rows, startFinish = null) {
        overview = indexTrack(decode(rows));
        overview.startFinish = startFinish;
        if (startFinish) include(overview.extent, startFinish);
        local = overview;
        lastDetail = camera = navigator = overviewCache = pass = null;
    }

    function lowerBound(points, key, value) {
        let lo = 0, hi = points.length;
        while (lo < hi) {
            const mid = (lo + hi) >>> 1;
            if (points[mid][key] < value) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    function useDetail(rows) {
        if (lastDetail === rows) return;
        lastDetail = rows;
        if (!rows?.length) {
            local = overview;
            return;
        }
        const detail = decode(rows), base = overview.points;
        const start = lowerBound(base, 'time', detail[0].time);
        let end = lowerBound(base, 'time', detail.at(-1).time);
        while (end < base.length && base[end].time === detail.at(-1).time) end++;
        local = indexTrack([...base.slice(0, start), ...detail, ...base.slice(end)]);
    }

    function positionAt(time) {
        const points = local.points, i = lowerBound(points, 'time', time);
        const b = points[i], a = b?.time === time ? b : points[i - 1];
        if (!a || !b || a.segment !== b.segment) return null;
        const t = a === b ? 0 : (time - a.time) / (b.time - a.time);
        const fresh = continuousPhysics(a, b);
        let axis = null;
        if (fresh && a.axis && b.axis) {
            const x = mixChannel(a.axis.x, b.axis.x, t), y = mixChannel(a.axis.y, b.axis.y, t);
            const length = Math.hypot(x, y);
            if (length > .001) axis = {x: x / length, y: y / length};
        }
        return {x: mixChannel(a.x, b.x, t), z: mixChannel(a.z, b.z, t), segment: a.segment, axis,
            distance: mixChannel(a.distance, b.distance, t), lateral: fresh ? mixChannel(a.side, b.side, t) : null,
            longitudinal: fresh ? mixChannel(a.longitudinal, b.longitudinal, t) : null,
            vx: fresh ? mixChannel(a.velocityX, b.velocityX, t) : null, vz: fresh ? mixChannel(a.velocityZ, b.velocityZ, t) : null};
    }

    function distanceAtTime(time) {
        const p = positionAt(time);
        if (p) return p.distance;
        const points = local.points, i = lowerBound(points, 'time', time);
        const a = points[i - 1], b = points[i];
        if (!a || !b) return (a ?? b)?.distance ?? null;
        return time - a.time <= b.time - time ? a.distance : b.distance;
    }

    function totalDistance() {
        return overview.points.at(-1)?.distance ?? 0;
    }

    function timeAtDistance(metres, currentTime = cursorTime) {
        const points = local.points;
        if (!points.length || !Number.isFinite(metres)) return null;
        const target = Math.max(0, Math.min(totalDistance(), metres));
        const i = lowerBound(points, 'distance', target), b = points[i];
        if (!b) return points.at(-1).time;
        // A stationary spell and the two sides of a reset can share a distance.
        if (b.distance === target) {
            const j = Math.max(i, lowerBound(points, 'time', currentTime)), next = points[j], previous = points[j - 1];
            if (next?.distance === target) {
                if (!previous || previous.distance !== target) return next.time;
                if (previous.segment === next.segment) return currentTime;
                return currentTime - previous.time <= next.time - currentTime ? previous.time : next.time;
            }
            let lo = i, hi = j;
            while (lo + 1 < hi) {
                const mid = (lo + hi) >>> 1;
                if (points[mid].distance === target) lo = mid;
                else hi = mid;
            }
            return points[lo].time;
        }
        const a = points[i - 1];
        if (!a || a.segment !== b.segment) return b.time;
        return a.time + (target - a.distance) / (b.distance - a.distance) * (b.time - a.time);
    }

    function view(surface, x, z, scale) {
        return {x, z, scale, width: surface.width, height: surface.height};
    }

    function project(v, p) {
        // Rally +X points screen-left, +Z screen-up in both maps.
        return {x: v.width / 2 + (v.x - p.x) * v.scale, y: v.height / 2 + (v.z - p.z) * v.scale};
    }

    // Follow the recorded path from the cursor in each time direction. A later visit
    // to the same piece of road starts a new pass once the car has left the viewport.
    function currentPass(view, position, time) {
        const points = local.points, at = lowerBound(points, 'time', time);
        const halfX = view.width / (2 * view.scale), halfZ = view.height / (2 * view.scale);
        function boundary(index, step) {
            let inside = {x: position.x, z: position.z, time};
            for (; index >= 0 && index < points.length; index += step) {
                const next = points[index];
                if (next.segment !== position.segment) break;
                const dx = next.x - view.x, dz = next.z - view.z;
                if (Math.abs(dx) > halfX || Math.abs(dz) > halfZ) {
                    // The first crossed edge clips this segment, including a diagonal at a corner.
                    const fx = Math.abs(dx) > halfX ? (view.x + Math.sign(dx) * halfX - inside.x) / (next.x - inside.x) : 1;
                    const fz = Math.abs(dz) > halfZ ? (view.z + Math.sign(dz) * halfZ - inside.z) / (next.z - inside.z) : 1;
                    return inside.time + (next.time - inside.time) * Math.min(fx, fz);
                }
                inside = next;
            }
            return inside.time;
        }
        return {fromSeconds: boundary(at - 1, -1), toSeconds: boundary(at, 1)};
    }

    function visit(track, v, screenX, screenY, halfWidth, halfHeight, visitor) {
        const x = v.x + (v.width / 2 - screenX) / v.scale, z = v.z + (v.height / 2 - screenY) / v.scale;
        const dx = halfWidth / v.scale, dz = halfHeight / v.scale;
        const minX = x - dx, maxX = x + dx, minZ = z - dz, maxZ = z + dz;
        for (const {from, end, box} of track.blocks) {
            if (box.maxX < minX || box.minX > maxX || box.maxZ < minZ || box.minZ > maxZ) continue;
            for (let i = from; i < end; i++) {
                const b = track.points[i], previous = track.points[i - 1];
                const a = previous?.segment === b.segment ? previous : b;
                if (Math.max(a.x, b.x) < minX || Math.min(a.x, b.x) > maxX
                    || Math.max(a.z, b.z) < minZ || Math.min(a.z, b.z) > maxZ) continue;
                visitor(a, b, i);
            }
        }
    }

    function vertex(p, v) {
        const pos = project(v, p);
        if (p.axis && Number.isFinite(p.side)) {
            const offset = maxBandPixels * Math.max(-1, Math.min(1, p.side));
            pos.edge = {x: pos.x - p.axis.y * offset, y: pos.y + p.axis.x * offset};
        }
        pos.side = p.side;
        return pos;
    }

    function drawGrid(ctx, v, spacing) {
        const step = spacing * v.scale, origin = project(v, {x: 0, z: 0});
        ctx.fillStyle = palette['chart-grid'];
        for (let x = (origin.x % step + step) % step; x < v.width; x += step) {
            for (let y = (origin.y % step + step) % step; y < v.height; y += step) ctx.fillRect(x - .8, y - .8, 1.6, 1.6);
        }
    }

    function drawLocal(surface, p, widthMetres, labels) {
        const {ctx, width, height} = surface;
        camera = view(surface, p.x, p.z, width / widthMetres);
        pass = currentPass(camera, p, cursorTime);
        drawGrid(ctx, camera, widthMetres / 10);
        const strokes = [];
        ctx.lineCap = 'round';
        visit(local, camera, width / 2, height / 2, width / 2 + 24, height / 2 + 24, (a, b, i) => {
            if (a.x === b.x && a.z === b.z) return;
            const pa = vertex(a, camera), pb = vertex(b, camera);
            const active = a.segment === p.segment && b.time >= pass.fromSeconds && a.time <= pass.toSeconds;
            const fresh = active && continuousPhysics(a, b);
            ctx.fillStyle = ctx.strokeStyle = loadColor(fresh ? mixChannel(a.longitudinal, b.longitudinal, .5) : null);
            if (fresh) band(ctx, pa, pb);
            ctx.lineWidth = active ? 3.2 : 1.4;
            line(ctx, pa, pb);
            strokes.push({pa, pb, i, active, hatched: fresh && a.slip >= slipThresholdDegrees && b.slip >= slipThresholdDegrees});
        });
        let spacing = 0, previous = -2;
        ctx.beginPath();
        for (const {pa, pb, i, active} of strokes) {
            if (!active) continue;
            if (previous !== i - 1) ctx.moveTo(pa.x, pa.y);
            ctx.lineTo(pb.x, pb.y);
            previous = i;
        }
        ctx.lineWidth = 1.8;
        ctx.strokeStyle = palette['plot-bg'];
        ctx.stroke();
        ctx.lineWidth = .9;
        ctx.strokeStyle = palette['chart-axis'];
        ctx.stroke();
        previous = -2;
        for (const {pa, pb, i, hatched} of strokes) {
            if (!hatched) continue;
            if (previous !== i - 1) spacing = 0;
            const dx = pb.x - pa.x, dy = pb.y - pa.y, length = Math.hypot(dx, dy);
            const sx = (-4 * dy + 2 * dx) / length, sy = (4 * dx + 2 * dy) / length;
            ctx.lineWidth = 1.25;
            ctx.strokeStyle = palette.amber;
            // Skip any off-canvas length on either end of a long retained segment.
            const along = ((width / 2 - pa.x) * dx + (height / 2 - pa.y) * dy) / length;
            const range = Math.hypot(width, height) / 2 + 8;
            const start = spacing + Math.max(0, Math.ceil((along - range - spacing) / 12)) * 12;
            for (let at = start; at <= Math.min(length, along + range); at += 12) {
                const x = pa.x + dx * at / length, y = pa.y + dy * at / length;
                line(ctx, {x: x - sx, y: y - sy}, {x: x + sx, y: y + sy});
            }
            spacing = ((spacing - length) % 12 + 12) % 12;
            previous = i;
        }
        const bar = width / 5, y = height - 12;
        ctx.strokeStyle = ctx.fillStyle = palette.muted;
        ctx.lineWidth = 1.25;
        ctx.beginPath();
        ctx.moveTo(12, y - 4);
        ctx.lineTo(12, y);
        ctx.lineTo(12 + bar, y);
        ctx.lineTo(12 + bar, y - 4);
        ctx.stroke();
        ctx.textAlign = 'left';
        ctx.font = '11px system-ui, sans-serif';
        ctx.fillText(widthMetres / 5 + ' ' + labels.metres, 12, y - 6);
        drawCar(ctx, width / 2, height / 2, camera.scale, p.axis);
    }

    function drawCar(ctx, x, y, scale, axis) {
        if (!axis) {
            ctx.fillStyle = palette['chart-axis'];
            ctx.beginPath();
            ctx.arc(x, y, 3.5, 0, 2 * Math.PI);
            ctx.fill();
            return;
        }
        // The filled outer body is exactly 4.5 x 2 m; every marking is inside it.
        ctx.save();
        ctx.translate(x, y);
        ctx.rotate(Math.atan2(axis.x, -axis.y));
        ctx.scale(scale, scale);
        const edge = .115;
        ctx.beginPath();
        ctx.roundRect(-carWidth / 2, -carLength / 2, carWidth, carLength, [.48, .48, .29, .29]);
        ctx.fillStyle = palette['chart-axis'];
        ctx.fill();
        ctx.beginPath();
        ctx.roundRect(-carWidth / 2 + edge, -carLength / 2 + edge, carWidth - 2 * edge, carLength - 2 * edge, [.37, .37, .18, .18]);
        ctx.fillStyle = palette.surface;
        ctx.fill();
        ctx.fillStyle = palette.accent;
        polygon(ctx, [{x: -.79,y: -.91}, {x: -.62,y: -1.18}, {x: .62,y: -1.18}, {x: .79,y: -.91},
            {x: .65,y: -.49}, {x: -.65,y: -.49}]);
        ctx.fillStyle = palette.muted;
        polygon(ctx, [{x: -.64,y: .85}, {x: .64,y: .85}, {x: .73,y: 1.36}, {x: -.73,y: 1.36}]);
        ctx.fillStyle = palette['chart-axis'];
        polygon(ctx, [{x: 0,y: -1.99}, {x: -.27,y: -1.59}, {x: .27,y: -1.59}]);
        ctx.restore();
    }

    function arrows(marker, p) {
        marker.hidden = !p || !camera;
        if (marker.hidden) return;
        marker.style.left = (camera.width / 2) + 'px';
        marker.style.top = (camera.height / 2) + 'px';
        const angle = p.axis ? Math.atan2(p.axis.x, -p.axis.y) * 180 / Math.PI : 0;
        marker.setAttribute('data-heading', String(Boolean(p.axis)));
        marker.style.transform = 'translate(-50%, -50%) rotate(' + angle + 'deg)';
        marker.style.setProperty('--car-half-length', carLength / 2 * camera.scale + 'px');
        marker.style.setProperty('--car-half-width', carWidth / 2 * camera.scale + 'px');
        const moving = p.vx !== null && p.vz !== null && Math.hypot(p.vx, p.vz) >= 1;
        marker.setAttribute('data-course', String(moving));
        if (moving) marker.style.setProperty('--course-angle', (Math.atan2(-p.vx, p.vz) * 180 / Math.PI - angle) + 'deg');
        const loaded = p.axis && p.lateral !== null && Math.abs(p.lateral) > .025;
        marker.setAttribute('data-lateral', loaded ? (p.lateral > 0 ? 'right' : 'left') : 'none');
        if (loaded) marker.style.setProperty('--load-length', (7 + maxBandPixels * Math.min(1, Math.abs(p.lateral))) + 'px');
    }

    function endpoint(ctx, v, p, label, above) {
        const pos = project(v, p);
        ctx.beginPath();
        ctx.arc(pos.x, pos.y, 2.8, 0, 2 * Math.PI);
        ctx.fillStyle = palette.surface;
        ctx.strokeStyle = palette.muted;
        ctx.lineWidth = 1.4;
        ctx.fill();
        ctx.stroke();
        if (!label) return;
        ctx.font = '11px system-ui, sans-serif';
        const textWidth = ctx.measureText(label).width;
        ctx.textAlign = 'left';
        const x = pos.x + 8 + textWidth <= v.width ? pos.x + 7 : pos.x - 7 - textWidth;
        ctx.fillStyle = palette.muted;
        ctx.fillText(label, Math.max(1, x), Math.max(13, Math.min(v.height - 3, pos.y + (above ? -5 : 13))));
    }

    function drawOverviewBase(ctx, v, labels) {
        const points = overview.points;
        ctx.beginPath();
        for (let i = 0; i < points.length; i++) {
            const pos = project(v, points[i]);
            if (!i || points[i].segment !== points[i - 1].segment) ctx.moveTo(pos.x, pos.y);
            else ctx.lineTo(pos.x, pos.y);
        }
        ctx.strokeStyle = palette['chart-route'];
        ctx.lineWidth = 1.8;
        ctx.stroke();
        if (labels.startFinish) {
            if (overview.startFinish) endpoint(ctx, v, overview.startFinish, labels.startFinish, false);
        } else {
            endpoint(ctx, v, points[0], labels.start, false);
            endpoint(ctx, v, points.at(-1), labels.end, true);
        }
    }

    function drawOverview(surface, p, widthMetres, aspect, labels) {
        const {ctx, width, height} = surface, e = overview.extent;
        const pad = Math.min(16, width / 6, height / 6);
        // Reserve room for the largest viewport even at the ends of a short run.
        const scale = Math.min((width - 2 * pad) / (e.maxX - e.minX + 200),
            (height - 2 * pad) / (e.maxZ - e.minZ + 200 * aspect));
        navigator = view(surface, (e.minX + e.maxX) / 2, (e.minZ + e.maxZ) / 2, scale);
        const canvas = ctx.canvas;
        if (canvas?.ownerDocument) {
            const key = [width, height, canvas.width, canvas.height, scale, labels.start, labels.end, labels.startFinish].join('|');
            if (overviewCache?.key !== key) {
                const image = canvas.ownerDocument.createElement('canvas');
                image.width = canvas.width;
                image.height = canvas.height;
                const base = image.getContext('2d');
                base.setTransform(image.width / width, 0, 0, image.height / height, 0, 0);
                drawOverviewBase(base, navigator, labels);
                overviewCache = {key, image};
            }
            ctx.drawImage(overviewCache.image, 0, 0, width, height);
        } else drawOverviewBase(ctx, navigator, labels);
        if (!p) return;
        const {x, y} = project(navigator, p), w = scale * widthMetres, h = w * aspect;
        ctx.fillStyle = palette['chart-window'];
        ctx.fillRect(x - w / 2, y - h / 2, w, h);
        ctx.lineWidth = 1.4;
        ctx.strokeStyle = palette.accent;
        ctx.strokeRect(x - w / 2, y - h / 2, w, h);
        ctx.fillStyle = palette.accent;
        ctx.beginPath();
        ctx.arc(x, y, 2.1, 0, 2 * Math.PI);
        ctx.fill();
        const text = widthMetres + ' × ' + Math.round(widthMetres * aspect) + ' ' + labels.metres;
        ctx.font = '11px system-ui, sans-serif';
        ctx.textAlign = 'left';
        const tagWidth = ctx.measureText(text).width + 10;
        const right = x > width / 2;
        const tagX = Math.max(1, Math.min(width - tagWidth - 1, right ? x + w / 2 + 14 : x - w / 2 - 14 - tagWidth));
        const tagY = Math.max(1, Math.min(height - 19, y < height / 2 ? y + 8 : y - 26));
        line(ctx, {x: x + (right ? 1 : -1) * w / 2, y}, {x: right ? tagX : tagX + tagWidth, y: tagY + 8});
        ctx.fillStyle = palette.surface;
        ctx.fillRect(tagX, tagY, tagWidth, 17);
        ctx.fillStyle = palette.accent;
        ctx.fillText(text, tagX + 5, tagY + 12);
    }

    function render(main, mini, time, widthMetres, marker, labels, detailRows = null) {
        useDetail(detailRows);
        cursorTime = time;
        const p = positionAt(time);
        camera = navigator = pass = null;
        if (main && p) drawLocal(main, p, widthMetres, labels);
        if (mini && overview.points.length) drawOverview(mini, p, widthMetres, main ? main.height / main.width : 1, labels);
        arrows(marker, p);
        return p;
    }

    function pick(x, y, onOverview = false) {
        const v = onOverview ? navigator : camera;
        if (!v) return null;
        const tolerance = onOverview ? 22 : 18, hits = [];
        let closest = tolerance;
        visit(onOverview ? overview : local, v, x, y, tolerance, tolerance, (a, b) => {
            const start = project(v, a), end = project(v, b);
            const dx = end.x - start.x, dy = end.y - start.y, length2 = dx * dx + dy * dy;
            const fraction = length2 ? Math.max(0, Math.min(1, ((x - start.x) * dx + (y - start.y) * dy) / length2)) : 0;
            const distance = Math.hypot(x - start.x - fraction * dx, y - start.y - fraction * dy);
            if (distance > closest + .65 || distance > tolerance) return;
            closest = Math.min(distance, closest);
            // While stationary keep the nearest observed instant rather than the first visit.
            const time = length2 ? a.time + (b.time - a.time) * fraction : Math.max(a.time, Math.min(b.time, cursorTime));
            hits.push({distance, time});
        });
        let chosen = null;
        for (const hit of hits) {
            if (hit.distance > closest + .65) continue;
            if (chosen === null || Math.abs(hit.time - cursorTime) < Math.abs(chosen - cursorTime)) chosen = hit.time;
        }
        return chosen;
    }

    function rose(surface, longitudinal, lateral, labels) {
        if (!surface) return;
        const {width, height, ctx} = surface;
        const cx = width / 2, cy = height / 2;
        const radius = Math.max(1, Math.min(cx - 16, cy - 15));
        ctx.strokeStyle = palette['chart-grid'];
        ctx.lineWidth = 1;
        for (const fraction of [.5, 1]) {
            ctx.beginPath();
            ctx.arc(cx, cy, radius * fraction, 0, Math.PI * 2);
            ctx.stroke();
        }
        line(ctx, {x: cx - radius, y: cy}, {x: cx + radius, y: cy});
        line(ctx, {x: cx, y: cy - radius}, {x: cx, y: cy + radius});
        if (labels) {
            ctx.fillStyle = palette.muted;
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

    return {setRows, setPalette, render, visiblePass: () => pass, pick, distanceAtTime, timeAtDistance, totalDistance, rose};
}
