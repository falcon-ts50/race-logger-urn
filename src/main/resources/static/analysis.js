// Post-session review. Plots are drawn once per recording or resize; scrubbing only moves the cursors.
function createRecordingAnalysis(request) {
    'use strict';
    const el = id => document.getElementById(id);
    const panel = el('analysisPanel'), history = el('analysisSession'), slider = el('analysisTime');
    const margin = {left: 34, right: 9, top: 8, bottom: 23};
    let observed = null, indexRequest = null, recordingRequest = null;
    let retryAfterConflict = 0, conflictRetried = false;
    let data = null, time = 0, resizeObserver = null;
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

    const map = createLoadMap();
    const corners = ['fl', 'fr', 'rl', 'rr'];
    let temperatureRange, pressureRange, startTime;

    function wheelRange(rows, column) {
        let min = Infinity, max = -Infinity;
        for (const row of rows) {
            for (const value of row[column] || []) {
                if (Number.isFinite(value)) {
                    min = Math.min(min, value);
                    max = Math.max(max, value);
                }
            }
        }
        return {min, max};
    }

    function inRange(value, {min, max}) {
        return max > min ? Math.max(0, Math.min(1, (value - min) / (max - min))) : .5;
    }

    function surface(id) {
        const canvas = el(id);
        const {width, height} = canvas.getBoundingClientRect();
        if (!width || !height) return null;
        const scale = Math.min(window.devicePixelRatio || 1, 2);
        const pixelsX = Math.round(width * scale), pixelsY = Math.round(height * scale);
        if (canvas.width !== pixelsX) canvas.width = pixelsX;
        if (canvas.height !== pixelsY) canvas.height = pixelsY;
        const ctx = canvas.getContext('2d');
        ctx.setTransform(canvas.width / width, 0, 0, canvas.height / height, 0, 0);
        ctx.clearRect(0, 0, width, height);
        return {ctx, width, height};
    }

    function drawPedals() {
        const chart = surface('signalsPlot');
        if (!chart) return;
        const {ctx, width, height} = chart;
        const plotWidth = Math.max(1, width - margin.left - margin.right);
        const bottom = height - margin.bottom;
        const x = seconds => margin.left + seconds / (data.durationSeconds || 1) * plotWidth;
        const y = value => bottom - Math.max(0, Math.min(1, value)) * (bottom - margin.top);
        ctx.font = '11px system-ui, sans-serif';
        ctx.fillStyle = '#485e53';
        ctx.strokeStyle = '#cbd5cc';
        ctx.lineWidth = 1;
        ctx.textAlign = 'right';
        for (const level of [0, .5, 1]) {
            ctx.beginPath();
            ctx.moveTo(margin.left, y(level));
            ctx.lineTo(width - margin.right, y(level));
            ctx.stroke();
            ctx.fillText((level * 100) + '%', margin.left - 4, y(level) + 4);
        }
        for (const fraction of [0, .5, 1]) {
            ctx.textAlign = fraction === 0 ? 'left' : fraction === 1 ? 'right' : 'center';
            ctx.fillText(clock(data.durationSeconds * fraction), x(data.durationSeconds * fraction), height - 3);
        }
        for (const [column, color] of [[2, '#168455'], [3, '#bb4738']]) {
            ctx.beginPath();
            ctx.strokeStyle = color;
            ctx.lineWidth = 1.6;
            let segment = null;
            for (const row of data.samples) {
                if (row[4] !== segment) ctx.moveTo(x(row[0]), y(row[column]));
                else ctx.lineTo(x(row[0]), y(row[column]));
                segment = row[4];
            }
            ctx.stroke();
        }
    }

    function drawSpeed() {
        const chart = surface('speedPlot');
        if (!chart || !data.samples.length) return;
        const {ctx, width, height} = chart;
        const max = Math.max(1, data.samples.reduce((peak, row) => Math.max(peak, row[1]), 0));
        ctx.strokeStyle = '#477688';
        ctx.lineWidth = 1.3;
        ctx.beginPath();
        let segment = null;
        for (const row of data.samples) {
            const x = row[0] / (data.durationSeconds || 1) * width;
            const y = height - 2 - row[1] / max * (height - 4);
            if (segment !== row[4]) ctx.moveTo(x, y);
            else ctx.lineTo(x, y);
            segment = row[4];
        }
        ctx.stroke();
    }

    // A missing channel stays missing through interpolation, including individual wheels.
    function mix(a, b, weight) {
        return Number.isFinite(a) && Number.isFinite(b) ? a + weight * (b - a) : null;
    }

    function bracket(rows, seconds, segmentColumn) {
        let low = 0, high = rows.length;
        while (low < high) {
            const mid = low + Math.floor((high - low) / 2);
            if (rows[mid][0] < seconds) low = mid + 1;
            else high = mid;
        }
        const before = rows[low - 1], after = rows[low];
        if (after && after[0] === seconds) return {before: after, after, weight: 0};
        if (!before || !after || before[segmentColumn] !== after[segmentColumn]) return null;
        return {before, after, weight: (seconds - before[0]) / (after[0] - before[0])};
    }

    function valueAt(pair, column, wheel) {
        if (!pair) return null;
        const {before, after, weight} = pair;
        if (wheel === undefined) return mix(before[column], after[column], weight);
        return mix(before[column]?.[wheel], after[column]?.[wheel], weight);
    }

    function updateTyres(instruments, steer) {
        el('analysisSteer').textContent = Number.isFinite(steer)
            ? (steer > 0 ? '+' : '') + uiNumber(steer * 100, 0) + '%' : '—';
        corners.forEach((corner, index) => {
            const pressure = valueAt(instruments, 5, index);
            const kelvin = valueAt(instruments, 6, index);
            el('pressure-' + corner).textContent = uiNumber(pressure, 1);
            const bar = el('bar-' + corner);
            bar.hidden = !Number.isFinite(pressure);
            if (!bar.hidden) bar.style.setProperty('--fill', Math.round(100 * inRange(pressure, pressureRange)) + '%');
            el('temp-' + corner).textContent = Number.isFinite(kelvin) ? uiNumber(kelvin - 273.15, 1) : '—';
            const wheel = el('wheel-' + corner);
            // The display angle visualises input travel; road-wheel degrees are unavailable.
            if (index < 2) wheel.style.transform = Number.isFinite(steer) ? 'rotate(' + (steer * 28) + 'deg)' : '';
            let heat = '#c4cbc6';
            if (Number.isFinite(kelvin)) {
                heat = 'hsl(' + (210 - 188 * inRange(kelvin, temperatureRange)) + ' 68% 63%)';
            }
            wheel.style.setProperty('--heat', heat);
        });
    }

    function showLoad(value, outputId, directionId, axis, positive, negative) {
        const magnitude = Number.isFinite(value) ? Math.abs(value) : null;
        el(outputId).textContent = uiNumber(magnitude, 2);
        uiSetText(el(directionId), magnitude === null || magnitude < .005 ? axis : value > 0 ? positive : negative);
    }

    function seek(seconds) {
        if (!data) return;
        time = Math.max(startTime, Math.min(data.durationSeconds, seconds));
        slider.value = String(time);
        el('analysisClock').textContent = clock(time, true);
        slider.setAttribute('aria-valuetext', clock(time, true));

        const primary = bracket(data.samples, time, 4);
        const instruments = bracket(data.instruments || [], time, 1);
        el('analysisSpeed').textContent = uiNumber(valueAt(primary, 1), 1);
        updateTyres(instruments, valueAt(primary, 5));
        const route = map.seek(time, el('trajectoryCursor'));
        const longitudinal = route?.longitudinal ?? valueAt(instruments, 2);
        const lateral = route?.lateral ?? valueAt(instruments, 3);
        const slip = valueAt(instruments, 4);
        showLoad(longitudinal, 'analysisLong', 'longDirection', 'Longitudinal', 'Rearward', 'Forward');
        showLoad(lateral, 'analysisLat', 'latDirection', 'Lateral', 'Rightward', 'Leftward');
        el('analysisSlip').textContent = uiNumber(slip, 1);
        el('slipReading').setAttribute('data-slip', String(Number.isFinite(slip) && slip >= 8));
        const rose = surface('rosePlot');
        if (rose) map.rose(rose, longitudinal, lateral, {
            front: uiText('Front'), back: uiText('Rear'), left: uiText('L'), right: uiText('R'), half: uiNumber(.5, 1)
        });
        const marker = el('signalsCursor');
        const {width, height} = el('signalsPlot').getBoundingClientRect();
        marker.style.left = (margin.left + time / (data.durationSeconds || 1) * (width - margin.left - margin.right)) + 'px';
        for (const [id, cursorId, column] of [['analysisGas', 'gasCursor', 2], ['analysisBrake', 'brakeCursor', 3]]) {
            const value = valueAt(primary, column);
            el(id).textContent = Number.isFinite(value) ? uiNumber(value * 100, 0) : '—';
            const dot = el(cursorId);
            dot.hidden = !Number.isFinite(value);
            if (!dot.hidden) {
                dot.style.left = marker.style.left;
                dot.style.top = (height - margin.bottom - Math.max(0, Math.min(1, value)) * (height - margin.bottom - margin.top)) + 'px';
            }
        }
        marker.hidden = !data.samples.length;
        const speedMarker = el('speedCursor');
        speedMarker.style.left = (100 * time / (data.durationSeconds || 1)) + '%';
        speedMarker.hidden = marker.hidden;
    }

    function render() {
        if (!data) return;
        el('analysisDuration').textContent = clock(data.durationSeconds, true);
        map.draw(surface('trajectoryPlot'), data.trajectory, uiText('First position'), uiText('m'));
        drawSpeed();
        drawPedals();
        seek(time);
    }

    function clearPlots() {
        resizeObserver?.disconnect();
        resizeObserver = null;
        data = null;
        map.draw(null, []);
        el('analysisContent').hidden = true;
        el('trajectoryCursor').hidden = true;
        el('signalsCursor').hidden = true;
        for (const id of ['signalsPlot', 'trajectoryPlot', 'rosePlot', 'speedPlot']) el(id).width = 0;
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
            const instruments = data.instruments || [];
            startTime = data.samples[0]?.[0] ?? data.trajectory[0]?.[0] ?? instruments[0]?.[0] ?? 0;
            // Capture streams open a few milliseconds apart. Start where they overlap when possible.
            const firstCommon = Math.max(startTime, data.trajectory[0]?.[0] ?? startTime, instruments[0]?.[0] ?? startTime);
            time = firstCommon - startTime <= .25 && (!data.samples.length || bracket(data.samples, firstCommon, 4))
                ? firstCommon : startTime;
            slider.min = String(startTime);
            slider.max = String(data.durationSeconds);
            slider.disabled = data.durationSeconds <= startTime;
            pressureRange = wheelRange(instruments, 5);
            temperatureRange = wheelRange(instruments, 6);
            uiSetText(el('tyreHelp'), instruments.length
                ? 'Tyre colour shows temperature. Blue bars show pressure. Both use this run’s range. Units and wheel order are provisional.'
                : 'Tyre pressure and temperature need a Channels recording.');
            uiSetText(el('analysisNotice'), data.samples.length ? '' : 'This recording has no usable speed or pedal samples.');
            el('trajectoryNotice').hidden = data.trajectory.length > 0;
            el('trajectoryLegend').hidden = !data.trajectory.length;
            uiSetText(el('trajectoryNotice'), data.trajectoryNotice || 'No position data in this recording. Map available with Channels.');
            el('analysisContent').hidden = false;
            render();
            resizeObserver = new ResizeObserver(render);
            resizeObserver.observe(el('signalsPlot'));
            resizeObserver.observe(el('trajectoryPlot'));
            resizeObserver.observe(el('rosePlot'));
            resizeObserver.observe(el('speedPlot'));
        } catch (error) {
            if (!controller.signal.aborted) {
                clearPlots();
                errorNotice(error, error.status === 404 ? refreshHistory : () => openRecording(id));
            }
        } finally {
            if (recordingRequest === controller) recordingRequest = null;
        }
    }

    function historyOptionLabels(rows) {
        const groups = new Map();
        for (const row of rows) {
            if (!groups.has(row.fileName)) groups.set(row.fileName, []);
            groups.get(row.fileName).push(row);
        }
        const result = new Map();
        for (const [name, group] of groups) {
            if (group.length === 1) {
                result.set(group[0], name);
                continue;
            }
            const sources = group.map(row => {
                const started = row.startedAt && new Date(row.startedAt);
                const time = started && Number.isFinite(started.valueOf()) ? started.toLocaleTimeString('en-GB') : null;
                return {row, time, path: (row.directory || '').split(/[\\/]+/).filter(Boolean)};
            });
            for (const source of sources) {
                let prefix = source.time;
                if (!prefix || sources.some(peer => peer !== source && peer.time === prefix)) {
                    // Identical copies may share their timestamp; use the shortest distinguishing directory suffix.
                    for (let n = 1; n <= source.path.length; n++) {
                        prefix = source.path.slice(-n).join('/');
                        if (!sources.some(peer => peer !== source && peer.path.slice(-n).join('/') === prefix)) break;
                    }
                }
                result.set(source.row, prefix ? prefix + ' · ' + name : name);
            }
        }
        return result;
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
            const labels = historyOptionLabels(rows);
            for (const row of rows) {
                const option = document.createElement('option');
                option.value = entryKey(row);
                option.textContent = labels.get(row);
                option.title = row.directory ? row.fileName + ' — ' + row.directory : row.fileName;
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
    el('trajectoryPlot').onclick = event => {
        if (!data) return;
        const rect = el('trajectoryPlot').getBoundingClientRect();
        const picked = map.pick(event.clientX - rect.left, event.clientY - rect.top);
        if (Number.isFinite(picked)) seek(picked);
    };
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
