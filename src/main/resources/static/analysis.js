// Post-session review. Plots are drawn once per recording or resize; scrubbing only moves the cursors.
function createRecordingAnalysis(request) {
    'use strict';
    const el = id => document.getElementById(id);
    const panel = el('analysisPanel'), history = el('analysisSession'), slider = el('analysisTime');
    const margin = {left: 34, right: 9, top: 8, bottom: 23};
    let observed = null, indexRequest = null, recordingRequest = null;
    let retryAfterConflict = 0, conflictRetried = false;
    let data = null, project = null, time = 0, resizeObserver = null;
    let entries = new Map();
    const entryKey = row => row.source ? row.source + '/' + row.id : row.id;

    function clock(seconds, precise = false) {
        const hundredths = Math.round(seconds * 100);
        const minutes = Math.floor(hundredths / 6000);
        const withinMinute = (hundredths % 6000) / 100;
        const remainder = precise ? uiNumber(withinMinute, 2).padStart(5, '0')
            : String(Math.floor(withinMinute)).padStart(2, '0');
        return minutes + ':' + remainder;
    }

    function surface(id) {
        const canvas = el(id);
        const {width, height} = canvas.getBoundingClientRect();
        if (!width || !height) return null;
        const scale = Math.min(window.devicePixelRatio || 1, 2);
        canvas.width = Math.round(width * scale);
        canvas.height = Math.round(height * scale);
        const ctx = canvas.getContext('2d');
        ctx.setTransform(canvas.width / width, 0, 0, canvas.height / height, 0, 0);
        return {ctx, width, height};
    }

    // Blend through neutral green. Saturation is a display choice in raw Rally units.
    function accelerationColor(raw) {
        if (!Number.isFinite(raw)) return '#8995a6';
        const neutral = [121, 219, 161];
        const target = raw >= 0 ? [250, 120, 104] : [102, 166, 255];
        const amount = Math.min(1, Math.abs(raw));
        return 'rgb(' + neutral.map((v, i) => Math.round(v + (target[i] - v) * amount)).join(',') + ')';
    }

    function drawMap() {
        const points = data.trajectory;
        project = null;
        if (!points.length) return;
        const map = surface('trajectoryPlot');
        if (!map) return;
        const {ctx, width, height} = map;
        let minX = Infinity, minZ = Infinity, maxX = -Infinity, maxZ = -Infinity;
        for (const [, x, z] of points) {
            minX = Math.min(minX, x);
            minZ = Math.min(minZ, z);
            maxX = Math.max(maxX, x);
            maxZ = Math.max(maxZ, z);
        }
        const scale = Math.min((width - 24) / Math.max(1, maxX - minX), (height - 24) / Math.max(1, maxZ - minZ));
        const centreX = (minX + maxX) / 2, centreZ = (minZ + maxZ) / 2;
        // Rally X/Z handedness: +X goes left and +Z up in this top-down view.
        // The calibrated right/left turns are mirrored if only Z is inverted.
        // Keep this projection shared by the trace and the time cursor; raw data stays unchanged.
        project = (x, z) => [width / 2 - (x - centreX) * scale, height / 2 - (z - centreZ) * scale];
        ctx.lineWidth = 2.5;
        ctx.lineCap = 'round';
        for (let i = 0; i < points.length; i++) {
            const p = points[i], prev = points[i - 1];
            const [x, y] = project(p[1], p[2]);
            if (!prev || prev[4] !== p[4]) {
                ctx.fillStyle = accelerationColor(p[3]);
                ctx.beginPath();
                ctx.arc(x, y, 1.25, 0, Math.PI * 2);
                ctx.fill();
                continue;
            }
            const [px, py] = project(prev[1], prev[2]);
            ctx.strokeStyle = accelerationColor(p[3]);
            ctx.beginPath();
            ctx.moveTo(px, py);
            ctx.lineTo(x, y);
            ctx.stroke();
        }
    }

    function drawSignals() {
        const chart = surface('signalsPlot');
        if (!chart) return;
        const {ctx, width, height} = chart;
        const duration = data.durationSeconds || 1;
        const plotWidth = Math.max(1, width - margin.left - margin.right);
        const bottom = height - margin.bottom;
        const speedBase = margin.top + (bottom - margin.top) * .52;
        const pedalTop = speedBase + 18;
        const maxSpeed = data.samples.reduce((value, row) => Math.max(value, row[1]), 0);
        const speedCeiling = Math.max(25, Math.ceil(maxSpeed / 25) * 25);
        const x = seconds => margin.left + seconds / duration * plotWidth;
        ctx.font = '11px system-ui, sans-serif';
        ctx.fillStyle = '#a7b5c8';
        ctx.strokeStyle = '#31404f';
        ctx.lineWidth = 1;
        ctx.textAlign = 'right';
        for (const [y, label] of [[margin.top, String(speedCeiling)], [speedBase, '0'], [pedalTop, '100%'], [bottom, '0']]) {
            ctx.beginPath();
            ctx.moveTo(margin.left, y);
            ctx.lineTo(width - margin.right, y);
            ctx.stroke();
            ctx.fillText(label, margin.left - 5, y + 4);
        }
        for (const fraction of [0, .5, 1]) {
            ctx.textAlign = fraction === 0 ? 'left' : fraction === 1 ? 'right' : 'center';
            ctx.fillText(clock(data.durationSeconds * fraction), x(data.durationSeconds * fraction), height - 3);
        }
        for (const [column, color] of [[1, '#e9f4ff'], [2, '#7de5ac'], [3, '#fda486']]) {
            ctx.beginPath();
            ctx.strokeStyle = color;
            ctx.lineWidth = 1.6;
            let segment = null;
            for (const row of data.samples) {
                const y = column === 1 ? speedBase - row[1] / speedCeiling * (speedBase - margin.top)
                    : bottom - Math.max(0, Math.min(1, row[column])) * (bottom - pedalTop);
                if (row[4] !== segment) ctx.moveTo(x(row[0]), y);
                else ctx.lineTo(x(row[0]), y);
                segment = row[4];
            }
            ctx.stroke();
        }
    }

    // Find bracketing timestamps in the displayed data; interpolation is local to one segment.
    function atTime(points, seconds, columns) {
        let low = 0, high = points.length;
        while (low < high) {
            const mid = low + Math.floor((high - low) / 2);
            if (points[mid][0] < seconds) low = mid + 1;
            else high = mid;
        }
        const before = points[low - 1], after = points[low];
        if (after && after[0] === seconds) return after.slice(1, columns + 1);
        if (!before || !after || before[4] !== after[4]) return null;
        const weight = (seconds - before[0]) / (after[0] - before[0]);
        return before.slice(1, columns + 1).map((v, i) => v + weight * (after[i + 1] - v));
    }

    function seek(seconds) {
        if (!data) return;
        time = Math.max(0, Math.min(data.durationSeconds, seconds));
        slider.value = String(time);
        el('analysisClock').textContent = clock(time, true);
        slider.setAttribute('aria-valuetext', clock(time, true));
        const sample = atTime(data.samples, time, 3);
        el('analysisSpeed').textContent = sample ? uiNumber(sample[0], 1) : '—';
        el('analysisGas').textContent = sample ? Math.round(sample[1] * 100) : '—';
        el('analysisBrake').textContent = sample ? Math.round(sample[2] * 100) : '—';
        const marker = el('signalsCursor');
        const width = el('signalsPlot').getBoundingClientRect().width;
        marker.style.left = (margin.left + time / (data.durationSeconds || 1) * (width - margin.left - margin.right)) + 'px';
        marker.hidden = false;
        const position = atTime(data.trajectory, time, 2);
        const dot = el('trajectoryCursor');
        dot.hidden = !(position && project);
        if (!dot.hidden) {
            const [x, y] = project(...position);
            dot.style.left = x + 'px';
            dot.style.top = y + 'px';
        }
    }

    function render() {
        if (!data) return;
        el('analysisDuration').textContent = clock(data.durationSeconds, true);
        drawMap();
        drawSignals();
        seek(time);
    }

    function clearPlots() {
        resizeObserver?.disconnect();
        resizeObserver = null;
        data = null;
        project = null;
        el('analysisContent').hidden = true;
        el('trajectoryCursor').hidden = true;
        el('signalsCursor').hidden = true;
        for (const id of ['signalsPlot', 'trajectoryPlot']) el(id).width = 0;
    }

    function cancel() {
        indexRequest?.abort();
        recordingRequest?.abort();
        indexRequest = null;
        recordingRequest = null;
        clearPlots();
    }

    function hide() {
        if (observed === null) return;
        observed = null;
        retryAfterConflict = 0;
        cancel();
        panel.hidden = true;
    }

    function errorNotice(error, retry) {
        // Capture can begin and finish between two status polls. Refresh the index once on a later idle poll.
        if (error.status === 409 && !conflictRetried) retryAfterConflict = Date.now() + 1000;
        uiSetText(el('analysisNotice'), error.status === 409
            ? 'Analysis is unavailable while a recording is active.'
            : 'Could not open the saved recording data ({reason}).', () => ({reason: uiText(error.message)}));
        el('analysisRetry').hidden = false;
        el('analysisRetry').onclick = retry;
    }

    async function openRecording(id) {
        const selected = entries.get(id);
        if (!selected || observed === null) return;
        recordingRequest?.abort();
        retryAfterConflict = 0;
        const controller = new AbortController();
        recordingRequest = controller;
        clearPlots();
        el('analysisRetry').hidden = true;
        uiSetText(el('analysisNotice'), 'Loading recording…');
        try {
            const result = await request('/api/sessions/' + encodeURIComponent(selected.id) + '/analysis'
                + (selected.source ? '?source=' + encodeURIComponent(selected.source) : ''), 'GET', controller.signal);
            if (controller.signal.aborted) return;
            data = result;
            time = data.samples[0]?.[0] ?? data.trajectory[0]?.[0] ?? 0;
            slider.max = String(data.durationSeconds);
            slider.disabled = data.durationSeconds === 0;
            uiSetText(el('analysisNotice'), data.samples.length ? '' : 'This recording has no usable speed or pedal samples.');
            el('trajectoryNotice').hidden = data.trajectory.length > 0;
            el('trajectoryLegend').hidden = !data.trajectory.length;
            uiSetText(el('trajectoryNotice'), data.trajectoryNotice || 'No position data in this recording. Map available with Channels.');
            el('analysisContent').hidden = false;
            render();
            resizeObserver = new ResizeObserver(render);
            resizeObserver.observe(el('signalsPlot'));
            resizeObserver.observe(el('trajectoryPlot'));
        } catch (error) {
            if (!controller.signal.aborted) {
                clearPlots();
                errorNotice(error, error.status === 404 ? refreshHistory : () => openRecording(id));
            }
        } finally {
            if (recordingRequest === controller) recordingRequest = null;
        }
    }

    async function refreshHistory(preferred) {
        if (observed === null) return;
        const previous = typeof preferred === 'string' ? preferred : history.value;
        cancel();
        const controller = new AbortController();
        indexRequest = controller;
        panel.hidden = false;
        el('analysisHistory').hidden = true;
        el('analysisRetry').hidden = true;
        uiSetText(el('analysisNotice'), 'Looking for completed recordings…');
        try {
            const rows = await request('/api/analysis/sessions', 'GET', controller.signal);
            if (controller.signal.aborted) return;
            entries = new Map(rows.map(row => [entryKey(row), row]));
            history.replaceChildren();
            for (const row of rows) {
                const option = document.createElement('option');
                option.value = entryKey(row);
                option.textContent = row.fileName + (row.directory ? ' — ' + row.directory : '');
                history.append(option);
            }
            if (!rows.length) {
                uiSetText(el('analysisNotice'), 'Analysis will appear here after a recording finishes.');
                return;
            }
            el('analysisHistory').hidden = false;
            history.value = entries.has(previous) ? previous : entryKey(rows[0]);
            openRecording(history.value);
        } catch (error) {
            if (!controller.signal.aborted) errorNotice(error, refreshHistory);
        } finally {
            if (indexRequest === controller) indexRequest = null;
        }
    }

    function recordingChanged(recording) {
        if (!['IDLE', 'COMPLETED', 'FAILED'].includes(recording.state)) return hide();
        const key = recording.state + '/' + (recording.recordingId || '');
        if (observed === key) {
            if (!retryAfterConflict || Date.now() < retryAfterConflict) return;
            conflictRetried = true;
        } else {
            conflictRetried = false;
        }
        retryAfterConflict = 0;
        observed = key;
        refreshHistory('');
    }

    history.onchange = () => { if (observed !== null && history.value) openRecording(history.value); };
    slider.oninput = () => seek(Number(slider.value));
    const signals = el('signalsPlot');
    function seekPointer(event) {
        if (!data) return;
        const rect = signals.getBoundingClientRect();
        const portion = (event.clientX - rect.left - margin.left) / (rect.width - margin.left - margin.right);
        seek(data.durationSeconds * portion);
    }
    signals.onpointerdown = event => {
        if (!data || !event.isPrimary || event.button !== 0) return;
        signals.setPointerCapture(event.pointerId);
        seekPointer(event);
    };
    signals.onpointermove = event => {
        if (signals.hasPointerCapture(event.pointerId)) seekPointer(event);
    };
    return {recordingChanged, hide, render, refreshHistory};
}
