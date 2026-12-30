// The official best belongs to the open recording. Manual references never change its ranking.
function timedLap(lap) {
    return lap.complete && !lap.pit && Number.isFinite(lap.lapTimeMs) && lap.lapTimeMs > 0;
}

function fastestValidLap(laps) {
    return laps.filter(lap => timedLap(lap) && lap.valid).sort((a, b) => a.lapTimeMs - b.lapTimeMs)[0] ?? null;
}

// A reference is a separate, read-only view. Selecting it must not change the history tab or replay clock.
function createLapComparison(callbacks) {
    'use strict';
    const {keyOf, isImported, request, changed} = callbacks;
    const el = id => document.getElementById(id);
    const recording = el('referenceRecording'), laps = el('referenceLap'), note = el('comparisonNote');
    const track = row => (row?.track || '').normalize('NFC').trim().replace(/\s+/g, ' ').toLowerCase();
    let primary = null, active = null, selected = null, runs = new Map();
    let source = null, reference = null, pending = null, failed = false;

    function reset() {
        pending?.abort();
        primary = active = selected = source = reference = pending = null;
        failed = false;
        runs.clear();
        recording.replaceChildren();
        laps.replaceChildren();
        el('comparisonPicker').hidden = true;
    }

    function option(select, value, label) {
        const node = document.createElement('option');
        node.value = value;
        node.textContent = label;
        select.append(node);
        return node;
    }

    function language() {
        if (!primary) return;
        const date = new Intl.DateTimeFormat(uiLocale(), {dateStyle: 'short', timeStyle: 'medium', hourCycle: 'h23'});
        recording.replaceChildren();
        option(recording, active, [uiText('This recording'), runs.get(active)?.nickname].filter(Boolean).join(' · '));
        for (const [key, row] of runs) {
            if (key === active) continue;
            const start = new Date(row.startedAt || row.createdAt || NaN);
            const when = Number.isFinite(+start) ? date.format(start) : row.fileName;
            const label = [uiText(isImported(row) ? 'Imported' : 'My recordings'), row.nickname, when, row.car].filter(Boolean).join(' · ');
            option(recording, key, label).title = row.fileName || label;
        }
        recording.value = selected;
        recording.disabled = runs.size <= 1;
        renderLaps(laps.value);
    }

    function renderLaps(choice = '') {
        const items = (source?.laps || []).filter(timedLap);
        const best = fastestValidLap(items);
        laps.replaceChildren();
        if (!items.length) {
            option(laps, '', uiText(pending ? 'Loading recording…' : failed ? 'Recording unavailable' : 'No complete laps'));
        } else {
            const auto = best ? uiText('Best valid · №{n} · {time}', {n: best.number, time: cockpitLapTime(best.lapTimeMs)}) : uiText('Choose a lap');
            option(laps, '', auto).disabled = !best;
            for (const lap of items) {
                option(laps, String(lap.number), uiText(lap.valid ? 'Lap {number}{time}' : 'Lap {number}{time} · invalid',
                    {number: lap.number, time: ' · ' + cockpitLapTime(lap.lapTimeMs)}));
            }
        }
        const manual = items.find(lap => String(lap.number) === choice);
        laps.value = manual ? choice : '';
        laps.disabled = !items.length;
        laps.setAttribute('aria-busy', String(!!pending));
        const row = runs.get(selected);
        reference = {data: source, lap: manual || best, automatic: !manual,
            primaryNickname: runs.get(active)?.nickname, nickname: row?.nickname,
            category: selected === active || !row ? null : isImported(row) ? 'Imported' : 'My recordings'};
        el('comparisonRetry').hidden = !failed;
        el('comparisonRetry').disabled = !failed;
    }

    function explain(current) {
        const target = reference?.lap;
        let message = '';
        if (failed) message = 'Could not load this recording. Try again or choose another.';
        else if (!pending && primary) {
            if (!source?.samples?.length || !source.evoProgress?.length || !source.laps?.some(timedLap))
                message = 'No complete laps with track position data in this recording.';
            else if (!current?.complete || current.pit) message = 'Choose a complete lap to compare.';
            else if (!target) message = 'No valid laps. You can choose a complete invalid lap.';
            else if (current === target) message = 'Same lap selected. Choose another lap or recording.';
            else if (!track(runs.get(active))) message = 'A track name is needed to compare different recordings.';
            else if (runs.size === 1) message = 'To compare another driver, import an EVO ZIP from this track.';
        }
        note.hidden = !message;
        uiSetText(note, message);
    }

    function refresh(rows) {
        if (!primary) return;
        const home = rows.find(row => keyOf(row) === active);
        const name = track(home);
        runs = new Map(rows.filter(row => row === home || (name && !row.mobile && row.analysisAvailable !== false
            && row.nativeWheelSpeeds && track(row) === name)).map(row => [keyOf(row), row]));
        if (!runs.has(selected)) {
            pending?.abort();
            pending = null;
            failed = false;
            selected = active;
            source = primary;
            laps.value = '';
        }
        language();
    }

    function open(data, key, rows) {
        if (!data.laps?.length || !data.evoProgress?.length) return;
        primary = source = data;
        active = selected = key;
        el('comparisonPicker').hidden = false;
        refresh(rows);
    }

    async function selectRecording(key) {
        const row = runs.get(key);
        if (!row) return;
        pending?.abort();
        failed = false;
        selected = key;
        source = key === active ? primary : null;
        const controller = source ? null : new AbortController();
        pending = controller;
        renderLaps();
        changed();
        if (!controller) return;
        try {
            const url = '/api/sessions/' + encodeURIComponent(row.id) + '/analysis'
                + (row.source ? '?source=' + encodeURIComponent(row.source) : '');
            const result = await request(url, 'GET', controller.signal);
            if (controller !== pending) return;
            // Do not retain another recording's map, tyres, steering or engine traces.
            if (result.evoProgress?.length && result.samples?.length) {
                const {samples, evoProgress, evoAids, laps} = result;
                source = {samples, evoProgress, evoAids, laps, instruments: result.instruments?.map(row => row.slice(0, 4))};
            }
        } catch {
            if (controller !== pending) return;
            failed = true;
        }
        pending = null;
        renderLaps();
        changed();
    }

    recording.onchange = event => selectRecording(event.target.value);
    el('comparisonRetry').onclick = () => selectRecording(selected);
    laps.onchange = event => {
        renderLaps(event.target.value);
        changed();
    };
    return {open, reset, refresh, language, explain, current: () => reference};
}
