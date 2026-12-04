// The pedal plot follows the time interval of one pass through the current map viewport.
function createPedalChart(callbacks) {
    'use strict';
    const {request, seek, clock, surface, bracket, valueAt} = callbacks;
    const el = id => document.getElementById(id);
    const canvas = el('signalsPlot'), notice = el('pedalNotice');
    const margin = {left: 34, right: 9, top: 8, bottom: 23};
    let url = null, cache = null, native = null, overviewWithNative = null, pending = null, failure = null;
    let axis = null, drag = null, previous = null;

    function cancelPending() {
        if (!pending) return;
        clearTimeout(pending.timer);
        pending.controller.abort();
        pending = null;
    }

    function reset(nextUrl = null) {
        cancelPending();
        url = nextUrl;
        axis = drag = cache = native = overviewWithNative = failure = previous = null;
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

    function rangeX(seconds, range) {
        const span = range.toSeconds - range.fromSeconds;
        return span > 0 ? (seconds - range.fromSeconds) / span : .5;
    }

    function draw(range, rows, local, palette) {
        const {width, height} = canvas.getBoundingClientRect();
        const locale = uiLocale();
        if (previous && previous.rows === rows && previous.from === range?.fromSeconds && previous.to === range?.toSeconds
                && previous.width === width && previous.height === height && previous.locale === locale && previous.local === local
                && previous.scale === window.devicePixelRatio && previous.palette === palette) return;
        previous = {rows, from: range?.fromSeconds, to: range?.toSeconds, width, height, locale, local, palette, scale: window.devicePixelRatio};
        const chart = surface('signalsPlot');
        if (!range || !chart) return;
        const {ctx} = chart;
        const plotWidth = Math.max(1, width - margin.left - margin.right), bottom = height - margin.bottom;
        const x = t => margin.left + rangeX(t, range) * plotWidth;
        const y = v => bottom - Math.max(0, Math.min(1, v)) * (bottom - margin.top);
        const {fromSeconds: from, toSeconds: to} = range;

        ctx.font = '11px system-ui, sans-serif';
        ctx.fillStyle = palette.muted;
        ctx.strokeStyle = palette['chart-grid'];
        ctx.lineWidth = 1;
        ctx.textAlign = 'right';
        for (const level of [0, .5, 1]) {
            ctx.beginPath();
            ctx.moveTo(margin.left, y(level));
            ctx.lineTo(width - margin.right, y(level));
            ctx.stroke();
            ctx.fillText((level * 100) + '%', margin.left - 4, y(level) + 4);
        }
        const labelWidth = Math.max(ctx.measureText(clock(from, local)).width, ctx.measureText(clock(to, local)).width);
        const tickCount = from === to ? 0 : Math.max(1, Math.min(4, Math.floor(plotWidth / (labelWidth * 2 + 12))));
        for (let i = 0; i <= tickCount; i++) {
            const t = tickCount ? from + (to - from) * i / tickCount : from;
            ctx.textAlign = !tickCount ? 'center' : i === 0 ? 'left' : i === tickCount ? 'right' : 'center';
            ctx.fillText(clock(t, local), x(t), height - 3);
        }
        const first = bracket(rows, from, 4), last = bracket(rows, to, 4);
        for (const [column, color] of [[2, palette.gas], [3, palette.brake]]) {
            ctx.beginPath();
            ctx.strokeStyle = color;
            ctx.lineWidth = 1.6;
            let segment = null;
            function point(t, v, group) {
                if (!Number.isFinite(v)) { segment = null; return; }
                if (segment === group) ctx.lineTo(x(t), y(v));
                else ctx.moveTo(x(t), y(v));
                segment = group;
            }
            if (first) point(from, valueAt(first, column), first.before[4]);
            for (const row of rows) {
                if (row[0] <= from) continue;
                if (row[0] >= to) break;
                point(row[0], row[column], row[4]);
            }
            if (last) point(to, valueAt(last, column), last.before[4]);
            ctx.stroke();
        }
    }

    function update(data, time, pass, palette, loadDetails) {
        const local = data.trajectory.length > 0;
        axis = drag?.range ?? (local ? pass : {fromSeconds: 0, toSeconds: data.durationSeconds});
        if (loadDetails) {
            if (url && axis) requestWindow(axis, data.durationSeconds);
            else cancelPending();
        }
        overviewWithNative ??= withNative(data.samples);
        const samples = covers(native, axis) ? native.samples : covers(cache, axis) ? cache.samples : overviewWithNative;
        const primary = bracket(samples, time, 4);
        draw(axis, samples, local, palette);
        const status = !axis ? 'No position at this time.' : covers(failure, axis) ? 'Showing overview samples.' : '';
        notice.hidden = !status;
        if (status) uiSetText(notice, status);
        canvas.setAttribute('aria-description', axis ? uiText('From {from} to {to}.', {
            from: clock(axis.fromSeconds, true), to: clock(axis.toSeconds, true)
        }) : uiText('No position at this time.'));

        const marker = el('signalsCursor');
        const {width, height} = canvas.getBoundingClientRect();
        marker.hidden = !axis || !samples.length;
        if (!marker.hidden) marker.style.left = (margin.left + rangeX(time, axis) * (width - margin.left - margin.right)) + 'px';
        for (const [id, cursorId, column] of [['analysisGas', 'gasCursor', 2], ['analysisBrake', 'brakeCursor', 3]]) {
            const value = valueAt(primary, column);
            el(id).textContent = Number.isFinite(value) ? uiNumber(value * 100, 0) : '—';
            const dot = el(cursorId);
            dot.hidden = marker.hidden || !Number.isFinite(value);
            if (!dot.hidden) {
                dot.style.left = marker.style.left;
                dot.style.top = (height - margin.bottom - Math.max(0, Math.min(1, value)) * (height - margin.bottom - margin.top)) + 'px';
            }
        }

    }

    function seekPointer(event) {
        const {left, width} = canvas.getBoundingClientRect();
        const portion = (event.clientX - left - margin.left) / Math.max(1, width - margin.left - margin.right);
        const {fromSeconds, toSeconds} = drag.range;
        seek(fromSeconds + Math.max(0, Math.min(1, portion)) * (toSeconds - fromSeconds));
    }
    canvas.onpointerdown = event => {
        if (!axis || !event.isPrimary || event.button !== 0) return;
        drag = {pointer: event.pointerId, range: axis};
        canvas.setPointerCapture(event.pointerId);
        seekPointer(event);
    };
    canvas.onpointermove = event => {
        if (drag?.pointer === event.pointerId) seekPointer(event);
    };
    function release(event) {
        if (drag?.pointer !== event.pointerId) return;
        drag = null;
        seek();
    }
    canvas.onpointerup = event => {
        if (drag?.pointer !== event.pointerId) return;
        seekPointer(event);
        release(event);
    };
    canvas.onpointercancel = canvas.onlostpointercapture = release;
    return {update, reset, cancelPending};
}
