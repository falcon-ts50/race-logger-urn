// Assetto Corsa shared memory gear field (labs.assettocorsa.jp/documents/reference/shared_memory).
function gearLabel(raw) {
    if (!Number.isInteger(raw) || raw < 0 || raw > 11) return '—';
    return raw === 0 ? 'R' : raw === 1 ? 'N' : String(raw - 1);
}

// Post-session review. The local map follows the shared time cursor; the overview and charts are cached.
function createRecordingAnalysis(request, recordingUrl, downloadDiagnostics, askDelete) {
    'use strict';
    const el = id => document.getElementById(id);
    const panel = el('analysisPanel'), slider = el('analysisTime');
    const distanceSlider = el('analysisDistance');
    const pedals = createPedalChart({request, seek, clock, surface, bracket, valueAt});
    let observed = null, indexRequest = null, recordingRequest = null;
    let retryAfterConflict = 0, conflictRetried = false;
    let data = null, time = 0, resizeObserver = null, palette = null;
    let entries = new Map(), catalogueRows = [], importedTab = false;
    const lastOpened = new Map();
    let activeKey = null, loadingKey = null;
    const savedTimes = new Map();
    let selectionRevision = 0;
    const history = createRecordingHistory(key => { selectionRevision++; openRecording(key); }, clock, recordingUrl, downloadDiagnostics, moveRecording, askDelete);

    function clock(seconds, precise = false) {
        const hundredths = Math.round(seconds * 100);
        const minutes = Math.floor(hundredths / 6000);
        const withinMinute = (hundredths % 6000) / 100;
        const remainder = precise ? uiNumber(withinMinute, 2).padStart(5, '0')
            : String(Math.floor(withinMinute)).padStart(2, '0');
        return minutes + ':' + remainder;
    }

    const map = createLoadMap();
    const mobile = createMobileReview(surface, seek, clock);
    const comparison = createLapComparison({
        request, keyOf: history.keyOf, isImported,
        changed() {
            cockpit.referenceChanged(true);
            seek(time, false);
        }
    });
    const cockpit = createCockpit({seek, seekSamePlace, comparison, getTime: () => time, getWidth: () => mapWidth});
    const widths = [50, 100, 200];
    let mapWidth = 100, startFinish = null;
    let detailUrl = null, detailWindow = null, detailPending = null, failedDetailBlock = null;
    const corners = ['fl', 'fr', 'rl', 'rr'];
    let temperatureRange, pressureRange, startTime, activeLapNumber = null, hasTyreMeasurements = false;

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

    // Canvas cannot resolve CSS variables. Take one snapshot per effective theme, only during analysis.
    function chartPalette() {
        const styles = getComputedStyle(document.documentElement);
        const names = ['surface', 'muted', 'accent', 'amber', 'plot-bg', 'chart-grid', 'chart-axis',
            'chart-window', 'chart-route', 'chart-speed', 'load-neutral', 'load-accel', 'load-decel', 'gas', 'brake',
            'braking', 'slowing', 'easing', 'coast', 'gaining', 'pulling'];
        return Object.fromEntries(names.map(name => [name, styles.getPropertyValue('--' + name).trim()]));
    }

    // A missing channel stays missing through interpolation, including individual wheels.
    function mix(a, b, weight) {
        return Number.isFinite(a) && Number.isFinite(b) ? a + weight * (b - a) : null;
    }

    function atOrAfter(rows, seconds) {
        let low = 0, high = rows.length;
        while (low < high) {
            const mid = low + Math.floor((high - low) / 2);
            if (rows[mid][0] < seconds) low = mid + 1;
            else high = mid;
        }
        return low;
    }

    function bracket(rows, seconds, segmentColumn) {
        const low = atOrAfter(rows, seconds);
        const before = rows[low - 1], after = rows[low];
        if (after && after[0] === seconds) return {before: after, after, weight: 0};
        if (!before || !after || before[segmentColumn] !== after[segmentColumn]) return null;
        return {before, after, weight: (seconds - before[0]) / (after[0] - before[0])};
    }

    function gearAt(rows, seconds) {
        const i = atOrAfter(rows, seconds);
        return gearLabel((rows[i]?.[0] === seconds ? rows[i] : rows[i - 1])?.[1]);
    }

    function valueAt(pair, column, wheel) {
        if (!pair) return null;
        const {before, after, weight} = pair;
        if (wheel === undefined) return mix(before[column], after[column], weight);
        return mix(before[column]?.[wheel], after[column]?.[wheel], weight);
    }

    // Use one native physics observation for all four wheels. Flags describe that sample alone.
    function wheelSample() {
        if (!detailWindow || time < detailWindow.fromSeconds || time >= detailWindow.toSeconds) return null;
        const rows = detailWindow.wheels;
        if (!rows?.length) return null;
        const low = atOrAfter(rows, time);
        const before = rows[low - 1], after = rows[low];
        if (after && after[0] === time) return after;
        if (before && after && after[0] - before[0] > .060001) return null;
        const nearest = !before || (after && after[0] - time < time - before[0]) ? after : before;
        return nearest && Math.abs(nearest[0] - time) <= .03 ? nearest : null;
    }

    const assessmentLabels = {candidate: 'Possible lock-up', clear: 'No lock-up signs',
        unassessed: 'Unassessed', missing: 'No wheel data'};

    const steeringRange = el('steeringRange');
    const steeringKey = key => 'race-logger.steering-range.' + key;
    let lastSteer = null;

    function lockToLock(degrees) {
        return Number.isSafeInteger(degrees) && degrees > 0 ? degrees : null;
    }

    function setupSteering(id) {
        steeringRange.value = '';
        try { steeringRange.value = window.localStorage.getItem(steeringKey(id)) || ''; }
        catch { /* Optional browser storage. */ }
        const recorded = lockToLock(data.steeringRangeDegrees);
        steeringRange.placeholder = recorded ? String(recorded) : '—';
        const hint = el('steerHint');
        if (recorded) {
            uiSetText(hint, 'Enter a different range for this run or clear the field to restore {range}°. Estimates (≈) assume linear input. Soft Lock can limit rotation for this car.', {range: recorded});
        } else if (data.steeringDegrees?.length) {
            uiSetText(hint, 'The range only applies where EVO has no angle. Clear it to disable linear estimates (≈).');
        } else {
            uiSetText(hint, 'Enter the full rotation to estimate the angle from centre with linear input (≈). Clear the field for percentages only.');
        }
    }

    function showSteeringAngle() {
        const output = el('steerDegrees'), source = el('steerSource');
        // The EVO graphics channel can be present without a usable normalized physics input.
        // HUD values are timestamped changes. Never show a later turn early or hold across a gap.
        const pair = bracket(data.steeringDegrees || [], time, 2);
        const direct = pair ? pair.before[1] : null;
        const manual = lockToLock(Number(steeringRange.value));
        const range = manual ?? lockToLock(data.steeringRangeDegrees);
        const measured = Number.isFinite(direct);
        output.hidden = !measured && (!range || !Number.isFinite(lastSteer));
        if (output.hidden) {
            output.textContent = '';
            uiSetText(source, 'No steering wheel angle at this point.');
            return;
        }
        const angle = measured ? direct : lastSteer * range / 2;
        const degrees = Math.sign(angle) * Math.round(Math.abs(angle)) || 0;
        output.textContent = (measured ? '' : '≈ ') + (degrees > 0 ? '+' : '') + uiNumber(degrees, 0) + '°';
        if (measured) uiSetText(source, 'EVO telemetry · angle from centre');
        else uiSetText(source, manual ? 'Manual range · {range}°' : 'Rally settings · {range}°', {range});
    }

    steeringRange.oninput = () => {
        if (!activeKey || data.info) return;
        showSteeringAngle();
        try {
            if (lockToLock(Number(steeringRange.value))) window.localStorage.setItem(steeringKey(activeKey), steeringRange.value);
            else window.localStorage.removeItem(steeringKey(activeKey));
        } catch { /* The current recording can still use the entered range. */ }
    };

    function updateTyres(instruments, steer) {
        lastSteer = steer;
        showSteeringAngle();
        const sample = wheelSample();
        el('analysisSteer').textContent = Number.isFinite(steer)
            ? (steer > 0 ? '+' : '') + uiNumber(steer * 100, 0) + '%' : '—';
        corners.forEach((corner, index) => {
            const pressure = valueAt(instruments, 5, index);
            const rawTemp = valueAt(instruments, 6, index);
            const celsius = Number.isFinite(rawTemp) && data.nativeWheelSpeeds ? rawTemp
                : Number.isFinite(rawTemp) ? rawTemp - 273.15 : null;
            el('pressure-' + corner).textContent = uiNumber(pressure, 1);
            const bar = el('bar-' + corner);
            bar.hidden = !Number.isFinite(pressure);
            if (!bar.hidden) bar.style.setProperty('--fill', Math.round(100 * inRange(pressure, pressureRange)) + '%');
            el('temp-' + corner).textContent = uiNumber(celsius, 1);
            const wheel = el('wheel-' + corner);
            const rpm = sample?.[1]?.[index], candidate = sample?.[2]?.[index];
            let assessment = Number.isFinite(rpm) ? 'unassessed' : 'missing';
            if (Number.isFinite(rpm) && typeof candidate === 'boolean') assessment = candidate ? 'candidate' : 'clear';
            el('rpm-' + corner).textContent = Number.isFinite(rpm) ? uiNumber(Math.round(rpm) || 0, 0) : '—';
            const lock = el('lock-' + corner);
            uiSetText(lock, assessmentLabels[assessment]);
            lock.setAttribute('data-assessment', assessment);
            wheel.setAttribute('data-assessment', assessment);
            // The display angle visualises input travel; road-wheel degrees are unavailable.
            if (index < 2) wheel.style.transform = Number.isFinite(steer) ? 'rotate(' + (steer * 28) + 'deg)' : '';
            if (Number.isFinite(rawTemp)) {
                const hue = 214 - 211 * inRange(rawTemp, temperatureRange);
                wheel.style.setProperty('--heat', 'hsl(' + hue + ' 68% var(--tyre-lightness))');
            } else {
                wheel.style.removeProperty('--heat');
            }
        });
    }


    function refreshEvoLabels() {
        const evo = !!data?.nativeWheelSpeeds;
        uiSetText(el('trackOverviewTitle'), evo ? 'Circuit overview' : 'Stage overview');
        uiSetText(el('tyresTitle'), evo && !hasTyreMeasurements ? 'Wheels' : 'Tyres');
        uiSetText(el('slipTitle'), evo ? 'Braking & traction' : 'Body slip');
        el('slipReading').hidden = evo;
        el('evoGripReading').hidden = !evo;
        for (const corner of corners) {
            for (const cls of ['tyre-pressure', 'tyre-temp']) {
                el((cls === 'tyre-pressure' ? 'pressure-line-' : 'temp-line-') + corner).hidden = evo && !hasTyreMeasurements;
            }
        }
        uiSetText(el('slipHelp'), evo
            ? 'ABS/TC indicate electronic intervention, not whether the driver made the optimal decision. Raw slip is uncalibrated.'
            : 'Angle between body and travel above 18 km/h. Hatching starts at 8°.');
        uiSetText(el('tyreHelp'), evo
            ? hasTyreMeasurements
                ? 'EVO tyre core temperatures (°C) and pressures (psi) are provisional; validate on track. Wheel RPM are signed.'
                : 'No tyre pressure or temperature in this EVO recording. Wheel RPM are available.'
            : data?.instruments?.length
                ? 'Colour shows temperature and blue bars show pressure within this run. An amber outline marks possible lock-up under straight braking. Units and wheel order are provisional.'
                : 'Tyre pressure and temperature are unavailable for this recording.');
    }

    function updateEvoGrip({gas, brake}) {
        if (!data?.nativeWheelSpeeds) return;
        const reading = el('evoGripReading');
        const aids = data.evoAids || [];
        const right = atOrAfter(aids, time);
        const first = aids[right], prior = aids[right - 1];
        const aid = !prior || (first && first[0] - time < time - prior[0]) ? first : prior;
        // Never hold the last observed ABS/TC status across a menu, missing packets or teleport.
        const current = aid && Math.abs(aid[0] - time) <= .12 ? aid : null;
        for (const [id, value] of [['absState', current?.[2]], ['tcState', current?.[3]]]) {
            el(id).setAttribute('data-state', value == null ? 'unknown' : String(value));
            el(id).title = uiText(value == null ? 'No data' : value ? 'Intervening' : 'Not intervening');
        }
        let state, evidence, severity = 'unknown';
        if (!Number.isFinite(brake) || !Number.isFinite(gas)) {
            state = 'No control data';
            evidence = 'Pedal telemetry is unavailable at this position.';
        } else if (brake >= .15) {
            if (!current) {
                state = 'Braking · no assessment';
                evidence = 'No synchronized ABS sample.';
            } else if (current[2] === true) {
                state = 'ABS intervening';
                evidence = 'Confirmed ABS intervention. Not proof of excessive braking.';
                severity = 'aid';
            } else {
                state = 'ABS not intervening';
                evidence = 'No ABS intervention in this sample; braking quality is not assessed.';
                severity = 'neutral';
            }
        } else if (gas >= .15) {
            if (!current || current[3] === null || current[3] === undefined) {
                state = 'Acceleration · no TC data';
                evidence = 'Wheelspin cannot be classified from wheel RPM alone.';
            } else if (current[3] === true) {
                state = 'TC intervening';
                evidence = 'Confirmed TC intervention. Throttle quality still needs context.';
                severity = 'aid';
            } else {
                state = 'TC not intervening';
                evidence = 'No TC intervention in this sample; wheelspin is not excluded.';
                severity = 'neutral';
            }
        } else {
            state = 'Coasting / low pedal input';
            evidence = 'No braking or acceleration assessment in this phase.';
            severity = 'neutral';
        }
        const rawSlip = current?.[4];
        const evidenceText = uiText(evidence) + (Number.isFinite(rawSlip) && (gas >= .15 || brake >= .15)
                ? ' ' + uiText('Max |raw slip ratio|: {value}.', {value: uiNumber(rawSlip, 2)})
                : '');
        reading.setAttribute('data-severity', severity);
        uiSetText(el('evoGripState'), state);
        uiSetText(el('evoGripEvidence'), evidenceText);
    }

    function showLoad(value, outputId, directionId, axis, positive, negative) {
        const magnitude = Number.isFinite(value) ? Math.abs(value) : null;
        el(outputId).textContent = uiNumber(magnitude, 2);
        uiSetText(el(directionId), magnitude === null || magnitude < .005 ? axis : value > 0 ? positive : negative);
    }

    function cancelDetail() {
        if (!detailPending) return;
        clearTimeout(detailPending.timer);
        detailPending.controller.abort();
        detailPending = null;
    }

    function requestDetail() {
        const block = Math.floor(time / 10);
        const cached = detailWindow && time >= detailWindow.fromSeconds && time < detailWindow.toSeconds;
        const inSeries = rows => rows?.length && time >= rows[0][0] && time <= rows.at(-1)[0];
        const inDetailSeries = inSeries(data.trajectory) || inSeries(data.instruments)
            || (data.nativeWheelSpeeds && inSeries(data.samples));
        if (!detailUrl || cached || (loadingKey && loadingKey !== activeKey) || !inDetailSeries) {
            cancelDetail();
            el('detailFallback').hidden = true;
            return;
        }
        el('detailFallback').hidden = failedDetailBlock !== block;
        if (detailPending?.block === block) return;
        cancelDetail();
        if (failedDetailBlock === block) return;
        const controller = new AbortController();
        const url = detailUrl + 'time=' + encodeURIComponent(time);
        const pending = {block, controller};
        detailPending = pending;
        // Quick jumps or a new capture cancel even the future request.
        pending.timer = setTimeout(async () => {
            try {
                const result = await request(url, 'GET', controller.signal);
                if (detailPending !== pending || controller.signal.aborted) return;
                detailWindow = result;
                failedDetailBlock = null;
                detailPending = null;
                seek(time);
            } catch {
                if (detailPending !== pending || controller.signal.aborted) return;
                failedDetailBlock = block;
                el('detailFallback').hidden = false;
            } finally {
                if (detailPending === pending) detailPending = null;
            }
        }, 140);
    }

    function showMapControls(visible) {
        for (const id of ['mapNavigation', 'mapWidthControls', 'mapClock', 'trajectoryLegend', 'overviewFrame']) el(id).hidden = !visible;
    }

    function updateMap() {
        if (!data.trajectory.length) return null;
        // EVO detail repeats positions across lap boundaries with the original odometer.
        // Keep its wheel samples without overwriting the selected lap's rebased route.
        const circuit = availableLaps().length > 0;
        const detailRows = !circuit && detailWindow && time >= detailWindow.fromSeconds && time < detailWindow.toSeconds
            ? detailWindow.trajectory : null;
        const route = map.render(surface('trajectoryPlot'), surface('trajectoryOverview'), time, mapWidth,
            el('trajectoryCursor'), {start: uiText('First position'), end: uiText('Last position'), metres: uiText('m'),
                leftward: uiText('left'), rightward: uiText('right'), decimal: uiLocale() === 'ru' ? ',' : '.',
                startFinish: circuit ? uiText('Start/finish') : null}, detailRows);
        el('mapClockValue').textContent = el('analysisClock').textContent;
        const distance = route?.distance ?? map.distanceAtTime(time);
        const total = map.totalDistance();
        distanceSlider.value = String(distance ?? 0);
        const displayed = uiNumber(route?.distance, 0) + ' / ' + uiNumber(total, 0) + ' ' + uiText('m');
        el('distanceValue').textContent = displayed;
        distanceSlider.setAttribute('aria-valuetext', displayed);
        distanceSlider.disabled = !(total > 0);
        el('distanceBack').disabled = !(distance > 0);
        el('distanceForward').disabled = !Number.isFinite(distance) || distance >= total;
        el('trajectoryNotice').hidden = Boolean(route);
        if (!route) uiSetText(el('trajectoryNotice'), el('mapNavigation').hidden
            ? 'No usable EVO positions in this segment.' : 'No position at this time.');
        return route;
    }


    function availableLaps() {
        return Array.isArray(data?.laps) ? data.laps : [];
    }

    // Use an observed crossing from this recording, never a pit return or an estimated position.
    function findStartFinish(laps) {
        let fallback = null;
        for (const lap of laps) {
            if (!lap.complete || lap.pit || lap.referenceLap != null) continue;
            const row = data.trajectory[atOrAfter(data.trajectory, lap.startSeconds)];
            if (row?.[0] !== lap.startSeconds || !Number.isFinite(row[1]) || !Number.isFinite(row[2])) continue;
            const point = {x: row[1], z: row[2]};
            if (lap.valid) return point;
            fallback ??= point;
        }
        return fallback;
    }

    // The sample at a shared boundary belongs to the following lap.
    function lapRows(rows, lap) {
        let end = atOrAfter(rows, lap.endSeconds);
        if (lap === availableLaps().at(-1) && rows[end]?.[0] === lap.endSeconds) end++;
        return rows.slice(atOrAfter(rows, lap.startSeconds), end);
    }

    // The map displays one lap at a time; speed, pedals and wheel samples stay on
    // the original recording clock. Normalized positions allow changing laps without
    // jumping to an unrelated corner or to the same elapsed-time fraction.
    function setLapMap(lap) {
        if (!lap || lap.number === activeLapNumber) return;
        activeLapNumber = lap.number;
        cockpit.setLap(lap);
        const rows = lapRows(data.trajectory, lap);
        showMapControls(rows.length > 0);
        const note = el('mapEstimate');
        note.hidden = lap.referenceLap == null || !rows.length;
        if (!note.hidden) uiSetText(note, 'Position estimated from lap {lap}. The actual driving line is unavailable.',
            {lap: lap.referenceLap});
        // Physical distance in EVO can reset at start/finish or after a pit teleport.
        // Rebase each continuous map segment monotonically: a later reset must not
        // make the "whole circuit" length zero or break distance navigation.
        let cumulative = 0, previous = null;
        map.setRows(rows.map(row => {
            const adjusted = row.slice();
            if (previous && row[4] === previous[4]) {
                const delta = Number.isFinite(row[12]) && Number.isFinite(previous[12])
                    ? row[12] - previous[12] : NaN;
                if (Number.isFinite(delta) && delta >= 0)
                    cumulative += delta;
                else if (!Number.isFinite(delta))
                    cumulative += Math.hypot(row[1] - previous[1], row[2] - previous[2]);
            }
            adjusted[12] = cumulative;
            previous = row;
            return adjusted;
        }), startFinish);
        map.setForces(lapRows(data.instruments || [], lap), !!data.nativeWheelSpeeds);
        distanceSlider.max = String(map.totalDistance() || 0);
        el('analysisLap').value = String(lap.number);
    }

    function lapAtTime(seconds) {
        const laps = availableLaps();
        return laps.find(lap => seconds < lap.endSeconds) || laps.at(-1);
    }

    function seekSamePlace(nextLap) {
        const current = lapAtTime(time);
        const currentRows = lapRows(data.evoProgress || [], current);
        const nearest = currentRows.reduce((chosen, row) =>
            !chosen || Math.abs(row[0] - time) < Math.abs(chosen[0] - time) ? row : chosen, null);
        const fraction = Number.isFinite(nearest?.[1]) ? nearest[1]
            : (time - current.startSeconds) / Math.max(.001, current.endSeconds - current.startSeconds);
        const targetRows = lapRows(data.evoProgress || [], nextLap).filter(row => Number.isFinite(row[1]));
        const target = targetRows.reduce((chosen, row) =>
            !chosen || Math.abs(row[1] - fraction) < Math.abs(chosen[1] - fraction) ? row : chosen, null);
        const fallback = nextLap.startSeconds + Math.max(0, Math.min(1, fraction))
            * (nextLap.endSeconds - nextLap.startSeconds);
        seek(target?.[0] ?? (fallback < nextLap.endSeconds ? fallback : nextLap.startSeconds));
    }

    function prepareLapSelector() {
        const laps = availableLaps();
        startFinish = findStartFinish(laps);
        el('evoLapGroup').hidden = !laps.length;
        el('evoLapControls').hidden = laps.length < 2;
        const complete = laps.filter(lap => lap.complete);
        const valid = complete.filter(lap => lap.valid && !lap.pit);
        el('lapsTotal').textContent = laps.length;
        el('lapsComplete').textContent = complete.length;
        el('lapsValid').textContent = valid.length;
        const select = el('analysisLap');
        select.replaceChildren();
        for (const lap of laps) {
            const option = document.createElement('option');
            option.value = String(lap.number);
            const label = !lap.complete ? 'Lap {number}{time} · partial'
                : !lap.valid ? 'Lap {number}{time} · invalid' : 'Lap {number}{time}';
            uiSetText(option, label, () => ({
                number: lap.number,
                time: Number.isFinite(lap.lapTimeMs) ? ' · ' + clock(lap.lapTimeMs / 1000, true) : ''
            }));
            select.append(option);
        }
        activeLapNumber = null;
        // Prefer a lap that can be compared with the best on first open.
        const ranked = valid.filter(l => l.lapTimeMs > 0).sort((a, b) => a.lapTimeMs - b.lapTimeMs);
        return (data.evoProgress?.length && ranked[1]) || valid.at(-1) || complete.at(-1);
    }

    function seek(seconds = time, loadDetails = true) {
        if (!data) return;
        time = Math.max(startTime, Math.min(data.durationSeconds, seconds));
        if (availableLaps().length) setLapMap(lapAtTime(time));
        slider.value = String(time);
        el('analysisClock').textContent = clock(time, true);
        slider.setAttribute('aria-valuetext', clock(time, true));

        if (data.info) {
            mobile.render(time, palette);
            return;
        }

        // Physics can have wheel observations even when the graphics page has no usable positions.
        if (loadDetails) requestDetail();
        const route = updateMap();
        const options = cockpit.options();
        const ghost = pedals.reference(data, options.lap, options.best, time, options.referenceData);
        const readings = pedals.update(data, time, route ? map.visiblePass() : null, palette, loadDetails, options);
        const primary = bracket(data.samples, time, 4);
        const instruments = bracket(data.instruments || [], time, 1);
        const rpm = valueAt(bracket(data.engineRpm || [], time, 2), 1);
        el('analysisSpeed').textContent = uiNumber(readings.speed, 1);
        el('analysisGear').textContent = primary ? gearAt(data.gearChanges || [], time) : '—';
        // Old analysis responses carried steering only in the pedal samples.
        const steer = data.steering ? valueAt(bracket(data.steering, time, 2), 1) : valueAt(primary, 5);
        updateTyres(instruments, steer);
        const longitudinal = route?.longitudinal ?? valueAt(instruments, 2);
        const lateral = route?.lateral ?? valueAt(instruments, 3);
        const slip = valueAt(instruments, 4);
        updateEvoGrip(readings);
        cockpit.display(rpm, readings.speed, longitudinal, lateral, ghost, map.color(longitudinal));
        showLoad(longitudinal, 'analysisLong', 'longDirection', 'Longitudinal',
            data.nativeWheelSpeeds ? 'Acceleration' : 'Rearward', data.nativeWheelSpeeds ? 'Braking' : 'Forward');
        showLoad(lateral, 'analysisLat', 'latDirection', 'Lateral', 'Rightward', 'Leftward');
        el('analysisSlip').textContent = uiNumber(slip, 1);
        el('slipReading').setAttribute('data-slip', String(Number.isFinite(slip) && slip >= 8));
        const rose = surface('rosePlot');
        if (rose) map.rose(rose, longitudinal, lateral, {
            front: uiText(data.nativeWheelSpeeds ? 'Braking' : 'Front'),
            back: uiText(data.nativeWheelSpeeds ? 'Acceleration' : 'Rear'),
            left: uiText('L'), right: uiText('R'), half: uiNumber(.5, 1)
        }, time, ghost);
    }

    function render(loadDetails = true) {
        if (!data) return;
        if (!palette) {
            palette = chartPalette();
            map.setPalette(palette);
        }
        el('analysisDuration').textContent = clock(data.durationSeconds, true);
        seek(time, loadDetails);
    }

    window.addEventListener('race-logger-languagechange', () => {
        if (!data) return;
        if (!data.info) {
            refreshEvoLabels();
            comparison.language();
            cockpit.language();
        }
        seek(time, false);
    });

    window.addEventListener('race-theme-change', () => {
        palette = null;
        render(false);
    });

    function clearPlots() {
        el('analysisGear').textContent = '—';
        if (data && activeKey !== null) savedTimes.set(activeKey, time);
        activeKey = null;
        resizeObserver?.disconnect();
        resizeObserver = null;
        data = null;
        mobile.clear();
        el('mobilePlots').hidden = true;
        el('simulatorPlots').hidden = false;
        comparison.reset();
        cockpit.reset();
        map.setForces([], false);
        pedals.reset();
        cancelDetail();
        detailUrl = null;
        detailWindow = null;
        failedDetailBlock = null;
        map.setRows([]);
        hasTyreMeasurements = false;
        el('mapEstimate').hidden = true;
        activeLapNumber = null;
        el('evoLapGroup').hidden = true;
        el('evoLapControls').hidden = true;
        el('detailFallback').hidden = true;
        el('analysisContent').hidden = true;
        el('trajectoryCursor').hidden = true;
        el('signalsCursor').hidden = true;
        for (const id of ['signalsPlot', 'trajectoryPlot', 'trajectoryOverview', 'rosePlot', 'speedPlot']) el(id).width = 0;
    }

    function cancel() {
        indexRequest?.abort();
        recordingRequest?.abort();
        indexRequest = null;
        recordingRequest = null;
        loadingKey = null;
        clearPlots();
        history.select(null, null);
        history.render(entries, false);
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
        if ([409, 423].includes(error.status) && !conflictRetried) retryAfterConflict = Date.now() + 1000;
        uiSetText(el('analysisNotice'), [409, 423].includes(error.status)
            ? 'Analysis is unavailable while a recording is active.'
            : 'Could not open the saved recording data ({reason}).', () => ({reason: uiText(error.message)}));
        el('analysisRetry').hidden = false;
        el('analysisRetry').onclick = retry;
    }

    async function openRecording(id) {
        const selected = entries.get(id);
        if (!canAnalyse(id) || observed === null || observed === 'capture' || loadingKey === id) return;
        recordingRequest?.abort();
        recordingRequest = null;
        loadingKey = null;
        retryAfterConflict = 0;
        if (id === activeKey && data) {
            history.select(activeKey, null);
            el('analysisRetry').hidden = true;
            if (data.info) {
                uiSetText(el('analysisNotice'), '');
                return;
            }
            uiSetText(el('analysisNotice'), data.samples.length ? '' : 'This recording has no usable speed or pedal samples.');
            requestDetail();
            return;
        }
        cockpit.pause();
        cancelDetail();
        pedals.cancelPending();
        const controller = new AbortController();
        recordingRequest = controller;
        loadingKey = id;
        history.select(activeKey, loadingKey);
        el('analysisRetry').hidden = true;
        uiSetText(el('analysisNotice'), data ? '' : 'Loading recording…');
        try {
            const analysisUrl = '/api/sessions/' + encodeURIComponent(selected.id) + '/analysis';
            const url = selected.mobile ? recordingUrl(selected.id, selected.source) + '/analysis'
                : analysisUrl + (selected.source ? '?source=' + encodeURIComponent(selected.source) : '');
            const result = await request(url, 'GET', controller.signal);
            if (controller.signal.aborted) return;
            clearPlots();
            data = result;
            activeKey = id;
            el('replayToggle').hidden = el('replayRate').hidden = !!selected.mobile;
            if (selected.mobile) {
                data.durationSeconds = data.info.durationSeconds;
                startTime = 0;
                time = savedTimes.get(id) ?? 0;
                slider.min = '0';
                slider.max = String(data.durationSeconds);
                slider.disabled = data.durationSeconds <= 0;
                uiSetText(el('analysisNotice'), '');
                el('simulatorPlots').hidden = true;
                el('mobilePlots').hidden = false;
                el('analysisContent').hidden = false;
                mobile.open(data);
                render(false);
                resizeObserver = new ResizeObserver(() => render(false));
                resizeObserver.observe(el('mobileChart'));
                resizeObserver.observe(el('mobileRoute'));
                return;
            }
            setupSteering(id);
            const recommendedLap = prepareLapSelector();
            if (availableLaps().length) {
                map.setRows([]);
            } else {
                map.setRows(data.trajectory);
                map.setForces(data.instruments || [], !!data.nativeWheelSpeeds);
            }
            showMapControls(data.trajectory.length > 0);
            distanceSlider.max = String(map.totalDistance() || 0);
            const instruments = data.instruments || [];
            const sourceQuery = selected.source ? 'source=' + encodeURIComponent(selected.source) + '&' : '';
            const detailedPath = Number.isFinite(data.trajectory[0]?.[12]);
            if (detailedPath || instruments.length || data.nativeWheelSpeeds) detailUrl = analysisUrl + '/trajectory?' + sourceQuery;
            if (detailedPath) pedals.reset(analysisUrl + '/pedals?' + sourceQuery);
            startTime = data.samples[0]?.[0] ?? data.trajectory[0]?.[0] ?? instruments[0]?.[0] ?? 0;
            // Capture streams open a few milliseconds apart. Start where they overlap when possible.
            const firstCommon = Math.max(startTime, data.trajectory[0]?.[0] ?? startTime, instruments[0]?.[0] ?? startTime);
            const initial = firstCommon - startTime <= .25 && (!data.samples.length || bracket(data.samples, firstCommon, 4))
                ? firstCommon : startTime;
            const suggestedStart = recommendedLap?.startSeconds ?? initial;
            time = Math.max(startTime, Math.min(data.durationSeconds, savedTimes.get(id) ?? suggestedStart));
            slider.min = String(startTime);
            slider.max = String(data.durationSeconds);
            slider.disabled = data.durationSeconds <= startTime;
            hasTyreMeasurements = data.nativeWheelSpeeds && instruments.some(row =>
                (row[5] || []).some(Number.isFinite) || (row[6] || []).some(Number.isFinite));
            pressureRange = wheelRange(instruments, 5);
            temperatureRange = wheelRange(instruments, 6);
            comparison.open(data, id, catalogueRows);
            cockpit.open(data, selected.tyres, temperatureRange);
            refreshEvoLabels();
            uiSetText(el('analysisNotice'), data.samples.length ? '' : 'This recording has no usable speed or pedal samples.');
            el('trajectoryNotice').hidden = data.trajectory.length > 0;
            uiSetText(el('trajectoryNotice'), data.trajectoryNotice || 'No position data in this recording.');
            el('analysisContent').hidden = false;
            history.verified(id, result);
            render();
            resizeObserver = new ResizeObserver(() => render());
            resizeObserver.observe(el('signalsPlot'));
            resizeObserver.observe(el('trajectoryPlot'));
            resizeObserver.observe(el('trajectoryOverview'));
            resizeObserver.observe(el('rosePlot'));
            resizeObserver.observe(el('speedPlot'));
        } catch (error) {
            if (!controller.signal.aborted) {
                if (activeKey === id) clearPlots();
                errorNotice(error, error.status === 404 ? () => refreshHistory(id) : () => openRecording(id));
            }
        } finally {
            if (recordingRequest === controller) {
                recordingRequest = null;
                loadingKey = null;
                history.select(activeKey, null);
            }
        }
    }

    function canAnalyse(key) {
        const entry = entries.get(key);
        return entry && entry.analysisAvailable !== false;
    }

    const categoryKey = key => 'race-logger.history.category.' + key;

    function isImported(row) {
        try {
            const saved = window.localStorage.getItem(categoryKey(history.keyOf(row)));
            if (saved === 'mine' || saved === 'imported') return saved === 'imported';
        } catch { /* Storage can be disabled. */ }
        return Boolean(row.imported || row.mobile);
    }

    function showCategory(preferred) {
        const mine = [], imported = [];
        for (const row of catalogueRows) (isImported(row) ? imported : mine).push(row);
        el('mineCount').textContent = String(mine.length);
        el('importedCount').textContent = String(imported.length);
        el('historyMine').setAttribute('aria-pressed', String(!importedTab));
        el('historyImported').setAttribute('aria-pressed', String(importedTab));
        uiSetText(el('historyEmpty'), importedTab ? 'No imported recordings yet' : 'No saved recordings');
        const rows = importedTab ? imported : mine;
        const capturing = observed === 'capture';
        entries = new Map(rows.map(row => [history.keyOf(row), row]));
        if (activeKey !== null && !canAnalyse(activeKey)) clearPlots();
        if (loadingKey !== null && !canAnalyse(loadingKey)) {
            recordingRequest?.abort();
            recordingRequest = null;
            loadingKey = null;
        }
        history.select(activeKey, loadingKey);
        history.render(entries, !capturing, importedTab);
        if (capturing) return;
        const first = rows.find(row => row.analysisAvailable !== false);
        if (!first) {
            uiSetText(el('analysisNotice'), importedTab && !rows.length
                ? 'No imported recordings yet' : 'Analysis will appear here after a recording finishes.');
            return;
        }
        if (data && !data.info) {
            history.verified(activeKey, data);
            comparison.refresh(catalogueRows);
            cockpit.referenceChanged(false);
            seek(time, false);
        }
        openRecording(canAnalyse(preferred) ? preferred : history.keyOf(first));
    }

    function switchCategory(imported, preferred) {
        if (observed === null || (importedTab === imported && !preferred)) return;
        selectionRevision++;
        if (activeKey) lastOpened.set(importedTab, activeKey);
        importedTab = imported;
        el('analysisRetry').hidden = true;
        showCategory(preferred || lastOpened.get(imported));
    }

    function moveRecording(key, imported) {
        if (!entries.has(key) || importedTab === imported) return;
        try {
            window.localStorage.setItem(categoryKey(key), imported ? 'imported' : 'mine');
        } catch {
            uiSetText(el('libraryNotice'), 'Could not save this choice in the browser.');
            return;
        }
        switchCategory(imported, key);
    }

    for (const imported of [false, true]) {
        const tab = el(imported ? 'historyImported' : 'historyMine');
        tab.onclick = () => switchCategory(imported);
        tab.ondragover = event => {
            if (imported === importedTab || !history.dragged()) return;
            event.preventDefault();
            tab.classList.add('drop-target');
        };
        tab.ondragleave = () => tab.classList.remove('drop-target');
        tab.ondrop = event => {
            event.preventDefault();
            tab.classList.remove('drop-target');
            moveRecording(history.dragged(), imported);
        };
    }

    async function refreshHistory(preferred, folderSource) {
        if (observed === null) return;
        indexRequest?.abort();
        if (preferred === '') {
            recordingRequest?.abort();
            recordingRequest = null;
            loadingKey = null;
            history.select(activeKey, null);
        }
        const revision = selectionRevision;
        const controller = new AbortController();
        indexRequest = controller;
        const capturing = observed === 'capture';
        panel.hidden = capturing;
        el('analysisRetry').hidden = true;
        if (!entries.size) uiSetText(el('analysisNotice'), 'Looking for completed recordings…');
        try {
            const catalogue = await request(capturing ? '/api/library/sessions' : '/api/analysis/history', 'GET', controller.signal);
            if (controller.signal.aborted) return;
            el('libraryWarnings').textContent = catalogue.warnings.map(serverMessage).join('\n');
            const rows = capturing ? catalogue.recordings.map(({source, directory, recording, startedAt, analysisAvailable, diagnosticsAvailable, imported}) => ({
                ...recording, source, directory, imported, startedAt: startedAt ?? recording.createdAt, track: recording.metadata?.track,
                car: recording.metadata?.car, nickname: recording.metadata?.nickname, tyres: recording.metadata?.tyres, analysisAvailable, diagnosticsAvailable
            })) : catalogue.recordings;
            catalogueRows = rows;
            const requested = revision === selectionRevision && (preferred || folderSource)
                ? rows.find(row => folderSource ? row.source === folderSource : history.keyOf(row) === preferred) : null;
            if (requested) importedTab = isImported(requested);
            else if (preferred === '' && revision === selectionRevision) importedTab = false;
            showCategory(requested ? history.keyOf(requested) : preferred === '' && revision === selectionRevision
                ? null : loadingKey ?? activeKey);
        } catch (error) {
            if (!controller.signal.aborted) {
                if (capturing) uiSetText(el('libraryNotice'), 'Could not refresh the recording library.');
                else errorNotice(error, () => refreshHistory(preferred));
            }
        } finally {
            if (indexRequest === controller) indexRequest = null;
        }
    }

    function recordingChanged(recording) {
        if (!['IDLE', 'COMPLETED', 'FAILED'].includes(recording.state)) {
            if (observed !== 'capture') {
                hide();
                observed = 'capture';
                refreshHistory();
            }
            return;
        }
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

    slider.oninput = () => { cockpit.pause(); seek(Number(slider.value)); };
    el('analysisLap').onchange = event => {
        const lap = availableLaps().find(row => String(row.number) === event.target.value);
        if (lap) { cockpit.pause(); seekSamePlace(lap); }
    };
    for (const width of widths) {
        el('mapWidth' + width).onclick = () => {
            mapWidth = width;
            for (const option of widths) el('mapWidth' + option).setAttribute('aria-pressed', String(option === width));
            if (data) seek();
        };
    }
    function seekDistance(metres) {
        if (!data) return;
        cockpit.pause();
        const selected = map.timeAtDistance(metres, time);
        if (Number.isFinite(selected)) seek(selected);
    }
    function stepDistance(metres) {
        const at = Number(distanceSlider.value);
        seekDistance(Math.max(0, Math.min(map.totalDistance(), at + metres)));
    }
    distanceSlider.oninput = () => seekDistance(Number(distanceSlider.value));
    distanceSlider.onkeydown = event => {
        if (event.key !== 'ArrowLeft' && event.key !== 'ArrowRight') return;
        event.preventDefault();
        stepDistance((event.key === 'ArrowRight' ? 1 : -1) * (event.shiftKey ? 25 : 5));
    };
    el('distanceBack').onclick = () => stepDistance(-5);
    el('distanceForward').onclick = () => stepDistance(5);
    el('detailRetry').onclick = () => { failedDetailBlock = null; if (data) requestDetail(); };

    function pickMap(event, overview) {
        if (!data) return;
        const rect = event.currentTarget.getBoundingClientRect();
        cockpit.pause();
        const picked = map.pick(event.clientX - rect.left, event.clientY - rect.top, overview);
        if (Number.isFinite(picked)) seek(picked);
    }
    el('trajectoryPlot').onclick = event => pickMap(event, false);
    const overview = el('trajectoryOverview');
    overview.onpointerdown = event => {
        if (!data || !event.isPrimary || event.button !== 0) return;
        overview.setPointerCapture(event.pointerId);
        pickMap(event, true);
    };
    overview.onpointermove = event => {
        if (overview.hasPointerCapture(event.pointerId)) pickMap(event, true);
    };
    function removed(row) {
        const key = history.keyOf(row);
        try {
            window.localStorage.removeItem(categoryKey(key));
            window.localStorage.removeItem(steeringKey(key));
        } catch { /* Optional browser storage. */ }
        if (observed === null) return;
        selectionRevision++;
        indexRequest?.abort();
        catalogueRows = catalogueRows.filter(item => history.keyOf(item) !== key);
        for (const [tab, saved] of lastOpened) if (saved === key) lastOpened.delete(tab);
        el('analysisRetry').hidden = true;
        showCategory(loadingKey ?? activeKey);
        savedTimes.delete(key);
        return refreshHistory();
    }

    return {recordingChanged, hide, render, refreshHistory, removed};
}
