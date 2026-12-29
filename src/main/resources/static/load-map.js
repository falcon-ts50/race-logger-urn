// Rally uses a fixed world view. EVO follows one continuous stretch of the selected lap.
function createLoadMap() {
    'use strict';
    let palette, neutral, throttle, braking, ramp;
    let forces = null, cloud = null, evo = false;
    const stops = [[-2, 'braking'], [-1, 'slowing'], [-.45, 'easing'], [0, 'coast'], [.5, 'gaining'], [1, 'pulling']];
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
        ramp = stops.map(([level, key]) => [level, channels(colors[key] || colors['load-neutral'])]);
        overviewCache = cloud = null;
    }

    function setForces(rows, isEvo) {
        forces = rows;
        evo = isEvo;
        cloud = null;
    }

    function loadColor(longitudinal) {
        if (!Number.isFinite(longitudinal)) return palette['chart-route'];
        if (evo) {
            // Fixed across laps and zoom levels. Only the colour saturates outside the scale.
            const i = ramp.findIndex(([level]) => level >= longitudinal);
            const [low, from] = ramp[i < 0 ? ramp.length - 1 : Math.max(0, i - 1)];
            if (i <= 0) return 'rgb(' + from.join(',') + ')';
            const [high, to] = ramp[i];
            const f = (longitudinal - low) / (high - low);
            return 'rgb(' + from.map((c, k) => Math.round(c + (to[k] - c) * f)).join(',') + ')';
        }
        // Rally channels still have an experimental scale.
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
        return {physicsSegment: fresh ? a.physicsSegment : null, x: mixChannel(a.x, b.x, t), z: mixChannel(a.z, b.z, t), segment: a.segment, axis,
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

    // Clip each end on the distance axis, retaining the actual crossing times for the
    // telemetry strip. Do not join the ends of two different segments at the same odometer.
    function circuitWindow(position, widthMetres) {
        const points = local.points, at = lowerBound(points, 'time', cursorTime);
        const cursor = {...position, side: position.lateral, time: cursorTime};
        function half(i, direction) {
            const rows = [], edge = position.distance + direction * widthMetres / 2;
            let previous = cursor;
            for (; i >= 0 && i < points.length; i += direction) {
                const b = points[i];
                if (b.segment !== position.segment) break;
                if (b.time === cursorTime) continue;
                if ((b.distance - edge) * direction > 0) {
                    if (previous.distance !== edge) {
                        const t = (edge - previous.distance) / (b.distance - previous.distance);
                        const time = previous.time + (b.time - previous.time) * t;
                        const p = positionAt(time);
                        if (p) rows.push({...p, time, side: p.lateral});
                    }
                    break;
                }
                rows.push(b);
                previous = b;
            }
            return rows;
        }
        const rows = [...half(at - 1, -1).reverse(), cursor, ...half(at, 1)];
        pass = {fromSeconds: rows[0].time, toSeconds: rows.at(-1).time};
        return {rows, cursor};
    }

    // Only the EVO close-up rotates, with its entry on the left. The inset remains fixed.
    // The local tangent is also available on projected laps lacking a measured body axis.
    function fitCircuit(rows, cursor, widthMetres, width, top, bottom) {
        const first = rows[0], last = rows.at(-1);
        const angle = Math.atan2(first.z - last.z, first.x - last.x);
        const c = Math.cos(angle), s = Math.sin(angle);
        const path = rows.map(world => {
            const x = cursor.x - world.x, y = cursor.z - world.z;
            return {world, u: x * c + y * s, v: y * c - x * s, side: world.side};
        });
        let left = 0, right = 0, peak = 1;
        for (const [i, p] of path.entries()) {
            while (left < i && rows[left + 1].distance <= p.world.distance - 4) left++;
            while (right < path.length - 1 && rows[right].distance < p.world.distance + 4) right++;
            const dx = path[right].u - path[left].u, dy = path[right].v - path[left].v;
            if (Math.hypot(dx, dy) < .01) continue;
            p.angle = Math.atan2(dy, dx);
            if (!Number.isFinite(p.side)) continue;
            p.nx = -Math.sin(p.angle) * p.side;
            p.ny = Math.cos(p.angle) * p.side;
            peak = Math.max(peak, Math.abs(p.side));
        }
        const gain = Math.min(42, width * .085, (bottom - top) / Math.max(5, 2.5 * peak));
        const half = width / 2 - 20;
        // A single metric scale for X and Z. Allow for the width of the lateral ribbon.
        let scale = 2 * half / widthMetres;
        function boundsAt(k) {
            let min = Infinity, max = -Infinity, extent = 0;
            for (const p of path) {
                const x = p.u * k, y = p.v * k;
                extent = Math.max(extent, Math.abs(x), Math.abs(x + (p.nx ?? 0) * gain));
                min = Math.min(min, y, y + (p.ny ?? 0) * gain);
                max = Math.max(max, y, y + (p.ny ?? 0) * gain);
            }
            return {min, max, fits: extent <= half && max - min <= bottom - top};
        }
        if (!boundsAt(scale).fits) {
            let low = 0, high = scale;
            for (let i = 0; i < 12; i++) {
                const mid = (low + high) / 2;
                if (boundsAt(mid).fits) low = mid;
                else high = mid;
            }
            scale = low;
        }
        const {min, max} = boundsAt(scale), centre = (top + bottom - min - max) / 2;
        for (const p of path) {
            p.x = width / 2 + p.u * scale;
            p.y = centre + p.v * scale;
            if (p.nx != null) p.edge = {x: p.x + p.nx * gain, y: p.y + p.ny * gain};
        }
        return {path, cursor: path.find(p => p.world === cursor), scale};
    }

    function drawRibbon(ctx, path) {
        let lastRib = -Infinity;
        ctx.strokeStyle = ctx.fillStyle = palette.accent;
        for (let i = 1; i < path.length; i++) {
            const a = path[i - 1], b = path[i];
            if (!a.edge || !b.edge || !continuousPhysics(a.world, b.world)) continue;
            ctx.globalAlpha = .21;
            band(ctx, a, b);
            ctx.globalAlpha = .9;
            ctx.lineWidth = 1.5;
            if (a.side * b.side < 0) {
                const t = a.side / (a.side - b.side);
                const zero = {x: mixChannel(a.x, b.x, t), y: mixChannel(a.y, b.y, t)};
                line(ctx, a.edge, zero);
                line(ctx, zero, b.edge);
            } else line(ctx, a.edge, b.edge);
            if ((b.world.distance - lastRib) * camera.scale >= 6) {
                ctx.globalAlpha = .34;
                ctx.lineWidth = 1;
                line(ctx, b, b.edge);
                lastRib = b.world.distance;
            }
        }
        ctx.globalAlpha = 1;
    }

    // Use one gradient per gently curving stretch. Independent round caps on
    // short sample-to-sample strokes would erase most of the transition.
    function drawAccelerations(ctx, path) {
        const measured = (a, b) => continuousPhysics(a.world, b.world)
            && Number.isFinite(a.world.longitudinal) && Number.isFinite(b.world.longitudinal);
        let start = 0;
        while (start + 1 < path.length) {
            const a = path[start], b = path[start + 1];
            if (!measured(a, b) || !ctx.createLinearGradient) {
                ctx.strokeStyle = measured(a, b) ? loadColor(a.world.longitudinal) : palette['chart-route'];
                line(ctx, a, b);
                start++;
                continue;
            }
            const dx = b.x - a.x, dy = b.y - a.y, length = Math.hypot(dx, dy);
            if (!length) {
                start++;
                continue;
            }
            // Limit the heading change so every point projects monotonically
            // onto the chord, including through hairpins.
            let end = start + 1;
            while (end + 1 < path.length && measured(path[end], path[end + 1])) {
                const x = path[end + 1].x - path[end].x, y = path[end + 1].y - path[end].y;
                if (dx * x + dy * y < .9 * length * Math.hypot(x, y)) break;
                end++;
            }
            const last = path[end], u = last.x - a.x, v = last.y - a.y;
            const paint = ctx.createLinearGradient(a.x, a.y, last.x, last.y);
            paint.addColorStop(0, loadColor(a.world.longitudinal));
            ctx.beginPath();
            ctx.moveTo(a.x, a.y);
            let prev = 0;
            for (let i = start + 1; i <= end; i++) {
                const p = path[i];
                const at = Math.max(prev, Math.min(1, ((p.x - a.x) * u + (p.y - a.y) * v) / (u * u + v * v)));
                const from = path[i - 1].world.longitudinal, to = p.world.longitudinal;
                // Keep every crossed ramp knot, particularly zero in a sign change.
                for (const [level] of stops) {
                    const f = (level - from) / (to - from);
                    if (f > 0 && f < 1) paint.addColorStop(prev + (at - prev) * f, loadColor(level));
                }
                paint.addColorStop(at, loadColor(to));
                ctx.lineTo(p.x, p.y);
                prev = at;
            }
            ctx.strokeStyle = paint;
            ctx.stroke();
            start = end;
        }
    }

    function dot(ctx, p, radius, colour, outline) {
        ctx.beginPath();
        ctx.arc(p.x, p.y, radius, 0, Math.PI * 2);
        if (colour) {
            ctx.fillStyle = colour;
            ctx.fill();
        }
        if (outline) {
            ctx.lineWidth = 1.8;
            ctx.strokeStyle = outline;
            ctx.stroke();
        }
    }

    function lateralTag(ctx, p, labels, top, bottom) {
        if (!p.edge || !Number.isFinite(p.side)) return;
        const magnitude = Math.abs(p.side);
        if (magnitude > .08) {
            ctx.lineWidth = 2.4;
            ctx.strokeStyle = palette.accent;
            line(ctx, p, p.edge);
            dot(ctx, p.edge, 3.5, palette.accent, palette['plot-bg']);
        }
        const direction = magnitude < .005 ? '' : (p.side < 0 ? labels.leftward : labels.rightward);
        const text = magnitude.toFixed(2).replace('.', labels.decimal || '.') + ' g ' + (direction || '');
        ctx.font = 'bold 12px system-ui, sans-serif';
        const radius = ctx.measureText(text).width / 2 + 11;
        const x = Math.max(radius + 3, Math.min(camera.width - radius - 3, p.edge.x));
        let high = p.y - 36, low = p.y + 36;
        for (const q of camera.path) {
            const edge = q.edge ?? q;
            if (Math.min(q.x, edge.x) > x + radius + 5 || Math.max(q.x, edge.x) < x - radius - 5) continue;
            high = Math.min(high, q.y - 20, edge.y - 21);
            low = Math.max(low, q.y + 20, edge.y + 21);
        }
        const y = low <= bottom && (p.edge.y > p.y || high < top) ? low : high;
        if (y < top || y > bottom) return;
        ctx.beginPath();
        ctx.roundRect(x - radius, y - 12, 2 * radius, 24, 6);
        ctx.fillStyle = palette.surface;
        ctx.fill();
        ctx.globalAlpha = .5;
        ctx.strokeStyle = palette.accent;
        ctx.lineWidth = 1;
        ctx.stroke();
        ctx.globalAlpha = 1;
        ctx.fillStyle = palette.accent;
        ctx.fillText(text, x, y + 4);
    }

    function drawCircuit(surface, position, span, labels, mini) {
        const {width, height, ctx} = surface;
        const {rows, cursor} = circuitWindow(position, span);
        const top = Math.min(height * .36, Math.max(56, (mini?.height ?? 0) + 18));
        const bottom = Math.max(top + 10, height - 42);
        camera = {...fitCircuit(rows, cursor, span, width, top, bottom), width, height};
        const {path, cursor: p} = camera;
        ctx.lineCap = ctx.lineJoin = 'round';
        ctx.fillStyle = palette['chart-grid'];
        for (let x = 10; x < width; x += 20) {
            for (let y = 10; y < height; y += 20) ctx.fillRect(x, y, 1.5, 1.5);
        }
        drawRibbon(ctx, path);
        ctx.beginPath();
        ctx.moveTo(path[0].x, path[0].y);
        for (const point of path) ctx.lineTo(point.x, point.y);
        ctx.strokeStyle = palette['plot-bg'];
        ctx.lineWidth = 10;
        ctx.stroke();
        ctx.lineWidth = width < 330 ? 6.5 : 8;
        drawAccelerations(ctx, path);
        ctx.font = '11px system-ui, sans-serif';
        ctx.textAlign = 'center';
        ctx.setLineDash?.([2, 4]);
        for (const q of new Set([path[0], path.at(-1), p])) {
            if (q !== p && (Math.abs(q.x - p.x) < 46 || q.world.distance === cursor.distance)) continue;
            const x = Math.max(25, Math.min(width - 25, q.x));
            const offset = Math.round(q.world.distance - cursor.distance);
            ctx.strokeStyle = palette.muted;
            ctx.lineWidth = 1;
            ctx.globalAlpha = .6;
            line(ctx, {x: q.x, y: Math.max(q.y, q.edge?.y ?? q.y) + 8}, {x, y: height - 25});
            ctx.globalAlpha = 1;
            ctx.fillStyle = q === p ? palette['chart-axis'] : palette.muted;
            ctx.fillText((offset > 0 ? '+' : offset < 0 ? '−' : '') + Math.abs(offset) + ' ' + labels.metres, x, height - 10);
        }
        ctx.setLineDash?.([]);
        lateralTag(ctx, p, labels, top - 4, bottom);
        dot(ctx, p, 11.5, palette['plot-bg'], palette['chart-axis']);
        dot(ctx, p, 8.5, loadColor(position.longitudinal));
        if (p.angle != null) {
            ctx.save();
            ctx.translate(p.x, p.y);
            ctx.rotate(p.angle);
            ctx.fillStyle = palette['plot-bg'];
            polygon(ctx, [{x: 6, y: 0}, {x: -4, y: -4}, {x: -2, y: 0}, {x: -4, y: 4}]);
            ctx.restore();
        }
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
        if (camera.cursor) {
            marker.style.left = camera.cursor.x + 'px';
            marker.style.top = camera.cursor.y + 'px';
            marker.setAttribute('data-heading', 'false');
            marker.setAttribute('data-course', 'false');
            marker.setAttribute('data-lateral', 'none');
            return;
        }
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
        if (v.width < 230) {
            if (evo) {
                ctx.fillStyle = palette.muted;
                ctx.fillRect(pos.x, pos.y - 10, 1, 10);
                for (let i = 0; i < 4; i++) for (let j = 0; j < 3; j++) {
                    ctx.fillStyle = (i + j) % 2 ? palette['plot-bg'] : palette['chart-axis'];
                    ctx.fillRect(pos.x + i * 2, pos.y - 10 + j * 2, 2, 2);
                }
            }
            return;
        }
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
        const pad = Math.min(width < 230 ? 10 : 16, width / 6, height / 6);
        // Reserve room for the largest viewport even at the ends of a short run.
        const border = evo ? 0 : 200;
        const scale = Math.min((width - 2 * pad) / Math.max(1, e.maxX - e.minX + border),
            (height - 2 * pad) / Math.max(1, e.maxZ - e.minZ + border * aspect));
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
        if (evo) {
            if (camera?.path) {
                ctx.beginPath();
                for (const [i, point] of camera.path.entries()) {
                    const at = project(navigator, point.world);
                    if (i) ctx.lineTo(at.x, at.y);
                    else ctx.moveTo(at.x, at.y);
                }
                ctx.strokeStyle = palette.accent;
                ctx.lineWidth = 3.8;
                ctx.stroke();
            }
            dot(ctx, {x, y}, 5, palette.accent, palette['plot-bg']);
            return;
        }
        ctx.fillStyle = palette['chart-window'];
        ctx.fillRect(x - w / 2, y - h / 2, w, h);
        ctx.lineWidth = 1.4;
        ctx.strokeStyle = palette.accent;
        ctx.strokeRect(x - w / 2, y - h / 2, w, h);
        ctx.fillStyle = palette.accent;
        ctx.beginPath();
        ctx.arc(x, y, 2.1, 0, 2 * Math.PI);
        ctx.fill();
        if (width < 230) return;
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
        if (main && p) {
            if (evo) drawCircuit(main, p, widthMetres, labels, mini);
            else drawLocal(main, p, widthMetres, labels);
        }
        if (mini && overview.points.length) drawOverview(mini, p, widthMetres, main ? main.height / main.width : 1, labels);
        arrows(marker, p);
        return p;
    }

    function pick(x, y, onOverview = false) {
        const v = onOverview ? navigator : camera;
        if (!v) return null;
        const tolerance = onOverview ? 22 : 18, hits = [];
        let closest = tolerance;
        function test(a, b, start, end) {
            const dx = end.x - start.x, dy = end.y - start.y, length2 = dx * dx + dy * dy;
            const fraction = length2 ? Math.max(0, Math.min(1, ((x - start.x) * dx + (y - start.y) * dy) / length2)) : 0;
            const distance = Math.hypot(x - start.x - fraction * dx, y - start.y - fraction * dy);
            if (distance > closest + .65 || distance > tolerance) return;
            closest = Math.min(distance, closest);
            // While stationary keep the nearest observed instant rather than the first visit.
            const time = length2 ? a.time + (b.time - a.time) * fraction : Math.max(a.time, Math.min(b.time, cursorTime));
            hits.push({distance, time});
        }
        if (v.path) {
            for (const [i, b] of v.path.entries()) {
                const a = v.path[i - 1] ?? b;
                test(a.world, b.world, a, b);
                if (b.edge) test(b.world, b.world, b, b.edge);
            }
        } else {
            visit(onOverview ? overview : local, v, x, y, tolerance, tolerance,
                (a, b) => test(a, b, project(v, a), project(v, b)));
        }
        let chosen = null;
        for (const hit of hits) {
            if (hit.distance > closest + .65) continue;
            if (chosen === null || Math.abs(hit.time - cursorTime) < Math.abs(chosen - cursorTime)) chosen = hit.time;
        }
        return chosen;
    }

    // History is fixed for the lap, so redraw only the recent trace and the two
    // cursors during playback. Resizing, changing theme or lap clears the cache.
    function drawCloud({ctx, width, height}, radius, gain) {
        if (!forces?.length) return;
        const canvas = ctx.canvas;
        function paint(context) {
            context.globalAlpha = .15;
            for (const [, , longitudinal, lateral] of forces) {
                if (!Number.isFinite(longitudinal) || !Number.isFinite(lateral)) continue;
                if (Math.hypot(longitudinal, lateral) * gain > radius - 1) continue;
                dot(context, {x: width / 2 + lateral * gain, y: height / 2 + longitudinal * gain}, 1.15, palette.accent);
            }
            context.globalAlpha = 1;
        }
        if (!canvas?.ownerDocument) return paint(ctx);
        const key = [width, height, canvas.width, canvas.height].join('|');
        if (cloud?.key !== key) {
            const image = canvas.ownerDocument.createElement('canvas');
            image.width = canvas.width;
            image.height = canvas.height;
            const base = image.getContext('2d');
            base.setTransform(image.width / width, 0, 0, image.height / height, 0, 0);
            paint(base);
            cloud = {image, key};
        }
        ctx.drawImage(cloud.image, 0, 0, width, height);
    }

    function rose(surface, longitudinal, lateral, labels, time, ghost) {
        if (!surface) return;
        const {width, height, ctx} = surface;
        const cx = width / 2, cy = height / 2;
        const radius = Math.max(1, Math.min(cx - 16, cy - 15));
        const full = evo ? 2.5 : 1, gain = radius / full;
        ctx.strokeStyle = palette['chart-grid'];
        ctx.lineWidth = 1;
        for (let ring = .5; ring <= full; ring += .5) {
            ctx.beginPath();
            ctx.arc(cx, cy, gain * ring, 0, Math.PI * 2);
            ctx.stroke();
        }
        line(ctx, {x: cx - radius, y: cy}, {x: cx + radius, y: cy});
        line(ctx, {x: cx, y: cy - radius}, {x: cx, y: cy + radius});
        drawCloud(surface, radius, gain);
        if (labels) {
            ctx.fillStyle = palette.muted;
            ctx.textAlign = 'center';
            ctx.font = '11px system-ui, sans-serif';
            ctx.fillText(labels.front, cx, cy - radius - 4);
            ctx.fillText(labels.back, cx, cy + radius + 12);
            ctx.fillText(labels.left, cx - radius - 8, cy + 3);
            ctx.fillText(labels.right, cx + radius + 8, cy + 3);
            ctx.textAlign = 'left';
            if (evo) {
                for (const g of [1, 2]) ctx.fillText(g + 'g', cx + 3, cy - g * gain + 4);
            } else {
                ctx.fillText(labels.half ?? '0.5', cx + 2, cy - radius / 2 + 10);
                ctx.fillText('1', cx + 2, cy - radius + 10);
            }
        }
        // Pin off-scale points radially, never clamp individual axes.
        function point(long, side) {
            if (!Number.isFinite(long) || !Number.isFinite(side)) return null;
            const k = radius / Math.max(full, Math.hypot(side, long));
            return {x: cx + side * k, y: cy + long * k};
        }
        const current = point(longitudinal, lateral);
        if (forces && Number.isFinite(time)) {
            let previous = null;
            ctx.strokeStyle = palette.accent;
            ctx.lineWidth = 1.6;
            for (let i = lowerBound(forces, 0, time - 1.6); i < forces.length; i++) {
                const [seconds, segment, long, side] = forces[i];
                if (seconds > time) break;
                const at = point(long, side);
                if (at && previous && forces[i - 1][1] === segment) {
                    ctx.globalAlpha = 1 - (time - seconds) / 1.6;
                    line(ctx, previous, at);
                }
                previous = at;
            }
            ctx.globalAlpha = 1;
        }
        const reference = point(ghost?.longitudinal, ghost?.lateral);
        if (reference) {
            const near = current && Math.hypot(current.x - reference.x, current.y - reference.y) < 5;
            dot(ctx, reference, near ? 8 : 5, palette.surface, palette['chart-axis']);
        }
        if (current) {
            if (forces) dot(ctx, current, 5, palette.accent, palette['plot-bg']);
            else {
                ctx.strokeStyle = loadColor(longitudinal);
                ctx.lineWidth = 1.8;
                line(ctx, {x: cx, y: cy}, current);
                dot(ctx, current, 3.5, ctx.strokeStyle);
            }
        }
    }

    return {setRows, setPalette, setForces, color: loadColor, render, visiblePass: () => pass, pick, distanceAtTime, timeAtDistance, totalDistance, rose};
}
