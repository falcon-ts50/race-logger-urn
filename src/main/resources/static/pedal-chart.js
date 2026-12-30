// Both axes are strictly increasing within a continuous run of EVO positions.
// Use the same time and progress limits as EvoRoute.matchesProgress. Never
// substitute elapsed lap time for a missing or ambiguous position.
function lapProgress(data, lap, bracket) {
    const index = [];
    let run = 0, previous;
    for (const [time, position] of data.evoProgress || []) {
        if (time < lap.startSeconds) continue;
        if (time >= lap.endSeconds) break;
        if (!Number.isFinite(position) || position < 0 || position > 1
                || (previous && (time <= previous.time || position <= previous.position))) {
            run++;
            continue;
        }
        const segment = bracket(data.instruments || [], time, 1)?.before[1];
        const primary = bracket(data.samples, time, 4)?.before[4];
        if (primary == null || (data.instruments?.length && segment == null)) {
            run++;
            continue;
        }
        if (previous && (time - previous.time > .25 || position - previous.position > .02
                || segment !== previous.segment || primary !== previous.primary)) run++;
        previous = {time, position, segment, primary, run};
        index.push(previous);
    }
    function lookup(key, value, target) {
        let lo = 0, hi = index.length;
        while (lo < hi) {
            const mid = (lo + hi) >>> 1;
            if (index[mid][key] < value) lo = mid + 1;
            else hi = mid;
        }
        const a = index[lo - 1], b = index[lo];
        if (!b) return null;
        if (b[key] === value) return {value: b[target], run: b.run};
        if (!a || a.run !== b.run) return null;
        const proportion = (value - a[key]) / (b[key] - a[key]);
        return {value: a[target] + (b[target] - a[target]) * proportion, run: a.run};
    }
    return {
        atTime: seconds => lookup('time', seconds, 'position'),
        atPosition: fraction => lookup('position', fraction, 'time')
    };
}

// The pedal plot follows the time interval of one pass through the current map viewport.
function createPedalChart(callbacks) {
    'use strict';
    const {request, seek, clock, surface, bracket, valueAt} = callbacks;
    const el = id => document.getElementById(id);
    const canvas = el('signalsPlot'), speed = el('speedPlot'), notice = el('pedalNotice');
    const margin = {left: 34, right: 9, top: 8, bottom: 23};
    let url = null, cache = null, native = null, overviewWithNative = null, pending = null, failure = null;
    const allChannels = new Set(['speed', 'gas', 'brake']);
    let axis = null, speedAxis = null, drag = null, seekEnd = 0, previous = {};
    let envelopes = new WeakMap(), matched = null;

    function cancelPending() {
        if (!pending) return;
        clearTimeout(pending.timer);
        pending.controller.abort();
        pending = null;
    }

    function reset(nextUrl = null) {
        cancelPending();
        url = nextUrl;
        axis = speedAxis = drag = cache = native = overviewWithNative = failure = matched = null;
        envelopes = new WeakMap();
        previous = {};
        notice.hidden = true;
    }

    function covers(window, range) {
        return window && range && window.fromSeconds <= range.fromSeconds && window.toSeconds >= range.toSeconds;
    }

    // Keep the last measured detail when zooming out, including while the larger response is loading.
    // Segment IDs come from the same CSV index in both resolutions.
    function withNative(rows) {
        if (!native?.samples.length) return rows;
        const first = native.samples[0][0], last = native.samples.at(-1)[0];
        return [...rows.filter(row => row[0] < first), ...native.samples, ...rows.filter(row => row[0] > last)];
    }

    function requestWindow(range, duration) {
        // A small margin on both sides lets nearby seeks share a disk read.
        const step = 2;
        const fromSeconds = Math.max(0, (Math.floor(range.fromSeconds / step) - 1) * step);
        const toSeconds = Math.min(duration, (Math.ceil(range.toSeconds / step) + 1) * step);
        const cached = covers(cache, range);
        if (covers(native, range) || (cached && cache.toSeconds - cache.fromSeconds <= 2 * (toSeconds - fromSeconds))) {
            cancelPending();
            return;
        }
        if (pending?.fromSeconds === fromSeconds && pending.toSeconds === toSeconds) return;
        if (pending?.started && covers(pending, range) && pending.toSeconds - pending.fromSeconds <= 2 * (toSeconds - fromSeconds)) return;
        cancelPending();
        if (covers(failure, range) && Date.now() < failure.retryAt) return;
        const controller = new AbortController();
        const job = {controller, fromSeconds, toSeconds};
        pending = job;
        job.timer = setTimeout(async () => {
            job.started = true;
            try {
                const result = await request(url + 'from=' + fromSeconds + '&to=' + toSeconds, 'GET', controller.signal);
                if (pending !== job) return;
                if (result.reduced) {
                    cache = {...result, samples: withNative(result.samples)};
                } else {
                    native = cache = result;
                    overviewWithNative = null;
                }
                failure = null;
            } catch {
                if (pending !== job) return;
                failure = {fromSeconds, toSeconds, retryAt: Date.now() + 5000};
            }
            pending = null;
            seek();
        }, 140);
    }

    // Graphics observations fill in long recordings between the primary
    // envelope extrema. Keep the CSV segments so native detail can replace them.
    function overview(data) {
        if (!data.evoAids?.length) return data.samples;
        // The current and comparison recordings have independent clocks and CSV segments.
        const cached = envelopes.get(data);
        if (cached) return cached;
        const extra = [];
        const speeds = new Map((data.evoProgress || []).map(([time, , speed]) => [time, speed]));
        for (const aid of data.evoAids) {
            if (!Number.isFinite(aid[5]) || !Number.isFinite(aid[6])) continue;
            const pair = bracket(data.samples, aid[0], 4);
            if (!pair || pair.before === pair.after) continue;
            extra.push([aid[0], speeds.get(aid[0]) ?? valueAt(pair, 1), aid[5], aid[6], pair.before[4]]);
        }
        const envelope = data.samples.concat(extra).sort((a, b) => a[0] - b[0]);
        envelopes.set(data, envelope);
        return envelope;
    }

    // The automatic choice is ranked upstream. A manually selected timed lap may be invalid.
    // Re-time the reference onto the current clock once for all dashed lines and markers.
    function comparison(data, lap, best, referenceData) {
        const source = referenceData ?? data;
        if (!lap?.complete || lap.pit || !best?.complete || best.pit
                || !Number.isFinite(best.lapTimeMs) || best.lapTimeMs <= 0
                || (source === data && best.number === lap.number)
                || !source.samples?.length || !source.evoProgress?.length || !data.evoProgress?.length) {
            matched = null;
            return null;
        }
        if (matched?.data === data && matched.source === source && matched.lap === lap && matched.best === best) return matched;
        const current = lapProgress(data, lap, bracket), target = lapProgress(source, best, bracket);
        const samples = overview(source);
        const rows = [];
        for (let i = lowerBound(samples, best.startSeconds); i < samples.length; i++) {
            const row = samples[i];
            if (row[0] >= best.endSeconds) break;
            const position = target.atTime(row[0]);
            const mapped = position && current.atPosition(position.value);
            if (!mapped) continue;
            const group = [row[4], position.run, mapped.run].join('/');
            rows.push([mapped.value, row[1], row[2], row[3], group]);
        }
        matched = {data, lap, source, best, samples, rows, current, target};
        return matched;
    }

    function reference(data, lap, best, time, referenceData) {
        const aligned = comparison(data, lap, best, referenceData);
        const position = aligned?.current.atTime(time);
        const hit = position && aligned.target.atPosition(position.value);
        if (!hit || !bracket(data.samples, time, 4)) return null;
        const primary = bracket(aligned.samples, hit.value, 4);
        if (!primary || primary.before[0] < best.startSeconds || primary.after[0] >= best.endSeconds) return null;
        const pair = bracket(aligned.source.instruments || [], hit.value, 1);
        const instruments = pair && pair.before[0] >= best.startSeconds && pair.after[0] < best.endSeconds ? pair : null;
        return {time: hit.value, speed: valueAt(primary, 1), gas: valueAt(primary, 2), brake: valueAt(primary, 3),
            longitudinal: valueAt(instruments, 2), lateral: valueAt(instruments, 3)};
    }

    function lowerBound(rows, time) {
        let lo = 0, hi = rows.length;
        while (lo < hi) {
            const mid = (lo + hi) >>> 1;
            if (rows[mid][0] < time) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    // Keep x = 0 m aligned with the car, including at the cropped ends
    // of a lap. Fall back to the original clock axis if distance resets.
    function distanceScale(rows, range, time, width) {
        const {fromSeconds: from, toSeconds: to} = range;
        const first = bracket(rows, from, 4), last = bracket(rows, to, 4);
        if (!first || !last || first.before[4] !== last.before[4] || !(width > 0) || to <= from) return null;
        const points = [[from, valueAt(first, 12)]];
        for (let i = lowerBound(rows, from); i < rows.length && rows[i][0] < to; i++) {
            if (rows[i][4] !== first.before[4]) return null;
            if (rows[i][0] > from) points.push([rows[i][0], rows[i][12]]);
        }
        points.push([to, valueAt(last, 12)]);
        if (points.some(([t, d], i) => !Number.isFinite(d) || (i && d <= points[i - 1][1]))) return null;
        const origin = valueAt(bracket(rows, time, 4), 12);
        if (!Number.isFinite(origin)) return null;
        const inverse = points.map(([t, d]) => [d, t]);
        const fraction = t => .5 + (valueAt(bracket(points, t, 2), 1) - origin) / width;
        const seconds = f => {
            const distance = Math.max(inverse[0][0], Math.min(inverse.at(-1)[0], origin + width * (f - .5)));
            return valueAt(bracket(inverse, distance, 2), 1);
        };
        return {width, origin, fraction, seconds};
    }

    function rangeX(seconds, range) {
        if (range.metres) return range.metres.fraction(seconds);
        const span = range.toSeconds - range.fromSeconds;
        return span > 0 ? (seconds - range.fromSeconds) / span : .5;
    }

    function clipped(rows, range) {
        const {fromSeconds: from, toSeconds: to} = range;
        const points = rows.slice(lowerBound(rows, from), lowerBound(rows, to));
        function edge(time) {
            const pair = bracket(rows, time, 4);
            return pair && [time, valueAt(pair, 1), valueAt(pair, 2), valueAt(pair, 3), pair.before[4]];
        }
        const first = edge(from), last = edge(to);
        if (first && from < to && points[0]?.[0] !== from) points.unshift(first);
        if (last) points.push(last);
        return points;
    }

    function draw(id, range, rows, ghost, local, palette, channels, lap) {
        const {width, height} = el(id).getBoundingClientRect();
        const speed = id === 'speedPlot';
        const state = [rows, ghost, range?.fromSeconds, range?.toSeconds, range?.metres?.width,
            range?.metres?.origin, width, height, uiLocale(), local, window.devicePixelRatio, palette, [...channels].join()];
        if (previous[id]?.every((v, i) => v === state[i])) return;
        previous[id] = state;
        const chart = surface(id);
        if (!range || !chart) return;
        const {ctx} = chart;
        const plotWidth = Math.max(1, width - margin.left - margin.right);
        const labels = !speed || (!channels.has('gas') && !channels.has('brake'));
        const bottom = height - (labels ? margin.bottom : 5);
        const x = t => margin.left + Math.min(1, Math.max(0, rangeX(t, range))) * plotWidth;
        const {fromSeconds: from, toSeconds: to} = range;
        const primary = clipped(rows, range), referenceRows = ghost ? clipped(ghost, range) : [];
        let min = 0, max = 1;
        if (speed) {
            min = local ? Infinity : 0;
            for (const points of [primary, referenceRows]) for (const row of points) {
                if (!Number.isFinite(row[1])) continue;
                min = Math.min(row[1], min);
                max = Math.max(row[1], max);
            }
            min = Number.isFinite(min) ? Math.max(0, Math.floor((min - 4) / 10) * 10) : 0;
            max = Math.max(min + 40, Math.ceil((max + 4) / 10) * 10);
        }
        const y = v => bottom - Math.max(0, Math.min(1, (v - min) / (max - min))) * (bottom - margin.top);
        ctx.font = '11px system-ui, sans-serif';
        ctx.fillStyle = palette.muted;
        ctx.strokeStyle = palette['chart-grid'];
        ctx.lineWidth = 1;
        ctx.textAlign = 'right';
        for (const level of [min, (min + max) / 2, max]) {
            ctx.beginPath();
            ctx.moveTo(margin.left, y(level));
            ctx.lineTo(width - margin.right, y(level));
            ctx.stroke();
            ctx.fillText(speed ? uiNumber(level, 0) : (level * 100) + '%', margin.left - 4, y(level) + 4);
        }
        const labelWidth = Math.max(ctx.measureText(clock(from, local)).width, ctx.measureText(clock(to, local)).width);
        const ticks = range.metres ? (plotWidth < 310 ? 2 : plotWidth < 640 || range.metres.width === 50 ? 4 : 10)
            : from === to ? 0 : Math.max(1, Math.min(10, Math.floor(plotWidth / (labelWidth * 2 + 12))));
        for (let i = 0; i <= ticks; i++) {
            const fraction = ticks ? i / ticks : .5;
            const pos = margin.left + fraction * plotWidth;
            ctx.beginPath();
            ctx.moveTo(pos, margin.top);
            ctx.lineTo(pos, bottom);
            ctx.stroke();
            if (!labels) continue;
            let label;
            if (range.metres) {
                const distance = range.metres.width * (fraction - .5);
                label = (distance > 0 ? '+' : '') + uiNumber(distance,
                    Math.abs(distance - Math.round(distance)) < .001 ? 0 : 1) + ' ' + uiText('m');
            } else {
                label = clock(from + (to - from) * fraction - (lap?.startSeconds ?? 0), local);
            }
            ctx.textAlign = !ticks ? 'center' : i === 0 ? 'left' : i === ticks ? 'right' : 'center';
            ctx.fillText(label, pos, height - 3);
        }

        function trace(points, column, color, dashed) {
            ctx.strokeStyle = color;
            ctx.lineJoin = 'round';
            ctx.lineWidth = dashed ? 1.5 : 2;
            ctx.setLineDash(dashed ? [6, 5] : []);
            if (!dashed) {
                const fill = ctx.createLinearGradient(0, margin.top, 0, bottom);
                fill.addColorStop(0, color);
                fill.addColorStop(1, 'transparent');
                ctx.fillStyle = fill;
            }
            // Close each area at its own baseline so gaps stay blank.
            for (let start = 0; start < points.length; ) {
                if (!Number.isFinite(points[start][column])) { start++; continue; }
                ctx.beginPath();
                ctx.moveTo(x(points[start][0]), y(points[start][column]));
                let end = start + 1;
                while (end < points.length && points[end][4] === points[start][4] && Number.isFinite(points[end][column])) {
                    ctx.lineTo(x(points[end][0]), y(points[end][column]));
                    end++;
                }
                ctx.globalAlpha = dashed ? .8 : 1;
                ctx.stroke();
                if (!dashed) {
                    ctx.lineTo(x(points[end - 1][0]), bottom);
                    ctx.lineTo(x(points[start][0]), bottom);
                    ctx.globalAlpha = .14;
                    ctx.fill();
                }
                start = end;
            }
            ctx.globalAlpha = 1;
        }
        for (const [name, column, color] of speed ? [['speed', 1, palette['chart-speed']]]
                : [['gas', 2, palette.gas], ['brake', 3, palette.brake]]) {
            if (!channels.has(name)) continue;
            if (referenceRows.length) trace(referenceRows, column, speed ? palette['chart-axis'] : color, true);
            trace(primary, column, color, false);
        }
    }

    function update(data, time, pass, palette, loadDetails, options = {}) {
        const {lap, best, whole, channels = allChannels, width} = options;
        const full = {fromSeconds: lap?.startSeconds ?? 0, toSeconds: lap?.endSeconds ?? data.durationSeconds};
        const local = !whole && data.trajectory.length > 0;
        axis = drag?.range ?? (local ? pass && {...pass} : full);
        if (!drag && local && lap && axis) axis.metres = distanceScale(data.trajectory, axis, time, width);
        speedAxis = axis || full;
        seekEnd = lap && lap.endSeconds < data.durationSeconds ?
            Math.max(lap.startSeconds, lap.endSeconds - .001) : data.durationSeconds;
        if (loadDetails) {
            if (url && axis && local) requestWindow(axis, data.durationSeconds);
            else cancelPending();
        }
        overviewWithNative ??= withNative(overview(data));
        const samples = covers(native, axis) ? native.samples : covers(cache, axis) ? cache.samples : overviewWithNative;
        const primary = bracket(samples, time, 4);
        const ghost = comparison(data, lap, best, options.referenceData)?.rows;
        draw('signalsPlot', axis, samples, ghost, local, palette, channels, lap);
        draw('speedPlot', speedAxis, overview(data), ghost, local && !!axis, palette, channels, lap);
        const status = !axis ? 'No position at this time.' : covers(failure, axis) ? 'Showing overview samples.' : '';
        notice.hidden = !status;
        if (status) uiSetText(notice, status);
        for (const [plot, range] of [[canvas, axis], [speed, speedAxis]]) {
            plot.setAttribute('aria-description', range ? uiText('From {from} to {to}.', {
                from: clock(range.fromSeconds, true), to: clock(range.toSeconds, true)
            }) : uiText('No position at this time.'));
        }

        const speedMarker = el('speedCursor');
        speedMarker.hidden = !channels.has('speed') || !data.samples.length;
        if (!speedMarker.hidden) {
            const width = speed.getBoundingClientRect().width;
            speedMarker.style.left = (margin.left + rangeX(time, speedAxis) * (width - margin.left - margin.right)) + 'px';
            speedMarker.style.bottom = (channels.has('gas') || channels.has('brake') ? 5 : margin.bottom) + 'px';
        }
        const marker = el('signalsCursor');
        const rect = canvas.getBoundingClientRect();
        marker.hidden = !axis || !samples.length || !(channels.has('gas') || channels.has('brake'));
        if (!marker.hidden) marker.style.left = (margin.left + rangeX(time, axis) * (rect.width - margin.left - margin.right)) + 'px';
        for (const [id, cursorId, column, channel] of [['analysisGas', 'gasCursor', 2, 'gas'], ['analysisBrake', 'brakeCursor', 3, 'brake']]) {
            const value = valueAt(primary, column);
            el(id).textContent = Number.isFinite(value) ? uiNumber(value * 100, 0) : '—';
            const dot = el(cursorId);
            dot.hidden = marker.hidden || !channels.has(channel) || !Number.isFinite(value);
            if (!dot.hidden) {
                dot.style.left = marker.style.left;
                dot.style.top = (rect.height - margin.bottom - Math.max(0, Math.min(1, value)) * (rect.height - margin.bottom - margin.top)) + 'px';
            }
        }
        return {speed: valueAt(bracket(overview(data), time, 4), 1),
            gas: valueAt(primary, 2), brake: valueAt(primary, 3)};
    }

    function seekPointer(event) {
        const {left, width} = drag.plot.getBoundingClientRect();
        const fraction = Math.max(0, Math.min(1, (event.clientX - left - margin.left)
            / Math.max(1, width - margin.left - margin.right)));
        const {fromSeconds, toSeconds, metres} = drag.range;
        const t = metres ? metres.seconds(fraction) : fromSeconds + fraction * (toSeconds - fromSeconds);
        // Keep the rightmost pixel of a lap inside that lap, even where
        // the next lap starts at exactly the same timestamp.
        seek(Math.min(t, drag.end));
    }
    function release(event) {
        if (drag?.pointer !== event.pointerId) return;
        drag = null;
        seek();
    }
    for (const plot of [canvas, speed]) {
        plot.onpointerdown = event => {
            const range = plot === speed ? speedAxis : axis;
            if (!range || !event.isPrimary || event.button !== 0) return;
            drag = {plot, pointer: event.pointerId, range, end: seekEnd};
            plot.setPointerCapture(event.pointerId);
            seekPointer(event);
        };
        plot.onpointermove = event => {
            if (drag?.pointer === event.pointerId) seekPointer(event);
        };
        plot.onpointerup = event => {
            if (drag?.pointer !== event.pointerId) return;
            seekPointer(event);
            release(event);
        };
        plot.onpointercancel = plot.onlostpointercapture = release;
    }
    return {update, reset, cancelPending, reference};
}
