// The table holds only the session index. Opening a row is the sole action that requests a recording.
function showCaptureQuality(element, quality) {
    const warnings = [];
    const zero = quality?.zeroPhysics;
    if (zero?.sustainedRuns > 0) {
        warnings.push(uiText('EVO reported zero values for all primary channels. Longest interval starts at {start} s and lasts {duration} s. Check this part of the recording.', {
            start: uiNumber(zero.longestStartNanos / 1e9, 2),
            duration: uiNumber(zero.longestDurationNanos / 1e9, 2)
        }));
    }
    if (quality?.queueDrops > 0) {
        warnings.push(uiText('CSV queue overflow. Samples lost: {count}.', {count: quality.queueDrops}));
    }
    element.textContent = warnings.join(' ');
    element.hidden = warnings.length === 0;
}

function createRecordingHistory(open, clock, recordingUrl, downloadDiagnostics, moveRecording, askDelete) {
    'use strict';
    function tyreText(tyres) {
        if (!tyres) return '';
        const ru = uiLocale().startsWith('ru');
        const {name, front, rear} = tyres;
        const value = name || (front && front === rear ? front : [
            front && (ru ? 'передние ' : 'front ') + front,
            rear && (ru ? 'задние ' : 'rear ') + rear
        ].filter(Boolean).join(' / '));
        return value ? (ru ? 'Шины · ' : 'Tyres · ') + value : '';
    }
    const table = document.getElementById('analysisHistoryTable');
    const title = document.getElementById('analysisTitle');
    const caption = document.getElementById('analysisCurrent');
    const count = document.getElementById('analysisHistoryCount');
    const keyOf = row => row.source ? row.source + '/' + row.id : row.id;
    let entries = new Map(), views = new Map(), bodies = [];
    let active = null, pending = null, reviewable = false, imported = false, draggedKey = null;

    function append(parent, tag, cls, text) {
        const node = document.createElement(tag);
        if (cls) node.className = cls;
        if (text !== undefined) node.textContent = text;
        parent.append(node);
        return node;
    }

    function dataLabel(row) {
        if (row.mobile) return mobileOrigin(row.mobile);
        if (row.analysisAvailable === false) return 'Analysis unavailable';
        if (row.nativeWheelSpeeds && row.hasTrajectory === true)
            return 'EVO · trajectory, G, pedals & wheel RPM';
        if (row.nativeWheelSpeeds) return 'EVO · speed, pedals & wheel RPM';
        if (row.hasTrajectory === true) return 'Rally · with trajectory';
        if (row.hasTrajectory === false) return 'Rally · speed & pedals';
        return '—';
    }

    function facts(view) {
        const row = view.entry;
        view.duration.textContent = Number.isFinite(row.durationSeconds) ? clock(row.durationSeconds, true) : '—';
        view.data.textContent = view.mobileData.textContent = uiText(dataLabel(row));
        if (row.analysisAvailable === false) {
            view.data.title = view.mobileData.title = uiText('Analysis unavailable: no valid completed-recording diagnostics. CSV can still be downloaded.');
        }
    }

    function mark(key) {
        const view = views.get(key);
        if (!view) return;
        const current = key === active;
        view.row.setAttribute('data-current', String(current));
        view.row.setAttribute('aria-busy', String(key === pending));
        view.button.setAttribute('aria-current', String(current));
        view.mark.textContent = current ? '✓' : key === pending ? '…' : '';
    }

    function select(opened, loading) {
        const touched = new Set([active, pending, opened, loading]);
        active = opened;
        pending = loading;
        for (const key of touched) mark(key);
        const view = views.get(active);
        const stage = view?.entry.track || view?.entry.fileName;
        const car = view?.entry.car || (view?.entry.nativeWheelSpeeds ? (uiLocale().startsWith('ru') ? 'Машина не определена' : 'Car unknown') : '');
        title.textContent = [stage, car].filter(Boolean).join(' · ') || uiText('Session analysis');
        caption.textContent = view?.metadata ?? '';
        caption.hidden = !caption.textContent;
        showCaptureQuality(document.getElementById('analysisQuality'), view?.entry.quality);
    }

    function render(list, canReview = reviewable, importedTab = imported) {
        imported = importedTab;
        draggedKey = null;
        // Restore focus to the same action after a metadata refresh or language change.
        let focused;
        for (const [key, view] of views) {
            const action = ['button', 'share', 'remove', 'csv', 'diagnostics'].find(name => view[name] === document.activeElement);
            if (action) focused = {key, action};
        }
        reviewable = canReview;
        for (const body of bodies) body.remove();
        entries = list;
        views = new Map();
        bodies = [];
        const dayFormat = new Intl.DateTimeFormat(uiLocale(), {dateStyle: 'long'});
        const timeFormat = new Intl.DateTimeFormat(uiLocale(), {hour: '2-digit', minute: '2-digit', second: '2-digit', hourCycle: 'h23'});
        const groups = new Map();
        const order = [...entries].filter(([, row]) => row.analysisAvailable !== false).map(([key]) => key);
        const visible = [...entries.values()].map(entry => {
            const start = entry.startedAt ? new Date(entry.startedAt) : null;
            const valid = start && Number.isFinite(start.valueOf());
            const day = valid ? dayFormat.format(start) : uiText('Unknown date');
            const time = valid ? timeFormat.format(start) : '—';
            const stage = entry.track || entry.fileName || '—';
            const car = entry.car || '—';
            const signature = JSON.stringify([day,time,stage,car,entry.nickname || ""]);
            if (!groups.has(signature)) groups.set(signature, []);
            const item = {entry, day, time, stage, car, path: (entry.directory || '').split(/[\\/]+/).filter(Boolean), signature};
            groups.get(signature).push(item);
            return item;
        });
        let lastDay, lastGroup, body;
        for (const item of visible) {
            const {entry, day, time, stage, car} = item, key = keyOf(entry);
            if (day !== lastDay) {
                body = append(table, 'tbody');
                bodies.push(body);
                const header = append(append(body, 'tr', 'history-day'), 'th', '', day);
                header.scope = 'rowgroup';
                header.colSpan = 6;
                lastDay = day;
                lastGroup = null;
            }
            if (entry.sessionGroupId && entry.sessionGroupId !== lastGroup) {
                const groupRow = append(body, 'tr', 'history-session-group');
                const russian = uiLocale().startsWith('ru');
                const plural = new Intl.PluralRules(uiLocale()).select(entry.segmentCount);
                const noun = russian ? (plural === 'one' ? 'фрагмент' : plural === 'few' ? 'фрагмента' : 'фрагментов')
                    : entry.segmentCount === 1 ? 'segment' : 'segments';
                const heading = append(groupRow, 'th', '',
                    (russian ? 'Группа записей · ' : 'Recording group · ') + entry.segmentCount + ' ' + noun);
                groupRow.title = uiText('Recordings are grouped by time, track and car. The game session ID was not recorded.');
                heading.colSpan = 6;
                heading.scope = 'rowgroup';
                lastGroup = entry.sessionGroupId;
            } else if (!entry.sessionGroupId) lastGroup = null;
            const row = append(body, 'tr', 'history-row');
            row.draggable = true;
            row.ondragstart = event => {
                if (event.target !== row) return;
                draggedKey = key;
                event.dataTransfer.effectAllowed = 'move';
                event.dataTransfer.setData('text/plain', entry.fileName);
            };
            row.ondragend = () => {
                draggedKey = null;
                for (const id of ['historyImported', 'historyMine'])
                    document.getElementById(id).classList.remove('drop-target');
            };
            const canOpen = reviewable && entry.analysisAvailable !== false;
            row.setAttribute('data-key', key);
            row.setAttribute('data-reviewable', String(canOpen));
            row.title = [entry.fileName, entry.directory, entry.legacy ? uiText('Legacy recording') : ''].filter(Boolean).join(' — ');
            const heading = append(row, 'th', 'history-time-col');
            heading.scope = 'row';
            const button = append(heading, 'button', 'history-start');
            button.type = 'button';
            button.disabled = !canOpen;
            const marker = append(button, 'span', 'history-mark');
            marker.setAttribute('aria-hidden', 'true');
            append(button, 'span', '', time);
            const track = append(row, 'td', 'history-track');
            append(track, 'span', '', stage);
            if (entry.nickname) append(track, 'span', 'history-secondary', entry.nickname);
            // Identical copies may have the same title and start time. Show just enough of the directory to tell them apart.
            const peers = groups.get(item.signature);
            let suffix = '';
            if (imported && entry.imported && !entry.mobile) {
                suffix = uiText('Received recording');
                append(track, 'span', 'history-secondary', suffix);
            } else if (peers.length > 1) {
                for (let n = 1; n <= item.path.length; n++) {
                    const candidate = item.path.slice(-n).join('/');
                    if (!peers.some(other => other !== item && other.path.slice(-n).join('/') === candidate)) {
                        suffix = candidate;
                        break;
                    }
                }
                suffix ||= peers.some(other => other !== item && other.entry.fileName === entry.fileName) ? key : entry.fileName;
                append(track, 'span', 'history-secondary', suffix);
            }
            if (entry.sessionGroupId) append(track, 'span', 'history-secondary',
                    (uiLocale().startsWith('ru') ? 'Фрагмент ' : 'Segment ')
                    + entry.segmentIndex + '/' + entry.segmentCount);
            append(track, 'span', 'history-mobile-car', car);
            const carCell = append(row, 'td', 'history-car', car);
            const tyres = tyreText(entry.tyres);
            if (tyres) {
                append(carCell, 'span', 'history-secondary', tyres);
                append(track, 'span', 'history-mobile-car', tyres);
                row.title += ' — ' + tyres;
            }
            const length = append(row, 'td', 'history-duration');
            const duration = append(length, 'span');
            const mobileData = append(length, 'span', 'history-mobile-data');
            const data = append(row, 'td', 'history-data');
            const metadata = [entry.nickname, entry.car, tyres, time === '—' ? '' : time, suffix].filter(Boolean).join(' · ');
            const label = [stage, metadata].filter(Boolean).join(' · ');
            button.setAttribute('aria-label', canOpen ? uiText('Open recording: {name}', {name: label}) : label);
            const files = append(row, 'td', 'history-files');
            files.onclick = event => event.stopPropagation();
            let share;
            if (entry.mobile || (entry.source && entry.analysisAvailable !== false)) {
                share = append(files, 'a', 'history-share', uiText('Share'));
                share.href = recordingUrl(entry.id, entry.source) + (entry.mobile ? '/export' : '/share');
                share.title = uiText(entry.mobile ? 'Download the original phone ZIP' : 'Download one ZIP to send to another driver');
                share.setAttribute('aria-label', uiText('Share recording · {name}', {name: label}));
            }
            const remove = append(files, 'button', 'history-delete', uiText('Delete'));
            remove.type = 'button';
            remove.disabled = !reviewable || !entry.source;
            remove.setAttribute('aria-label', uiText('Delete recording · {name}', {name: label}));
            remove.onclick = () => {
                if (!remove.disabled) return askDelete(entry, [day, label].join(' · '));
            };
            const raw = append(files, 'details', 'history-raw');
            append(raw, 'summary', '', uiText('Source files'));
            const csv = append(raw, 'a', '', entry.mobile ? 'ZIP' : 'CSV');
            csv.href = recordingUrl(entry.id, entry.source) + '/export';
            csv.title = row.title;
            csv.setAttribute('aria-label', uiText(entry.mobile ? 'Download ZIP · {name}' : 'Download CSV: {name}', {name: label}));
            const diagnostics = append(raw, 'button', 'download-link', 'JSON');
            diagnostics.type = 'button';
            diagnostics.disabled = entry.diagnosticsAvailable === false;
            diagnostics.title = uiText(diagnostics.disabled ? 'Diagnostics unavailable' : 'Diagnostics JSON');
            diagnostics.setAttribute('aria-label', uiText('Download diagnostics: {name}', {name: label}));
            diagnostics.onclick = () => downloadDiagnostics(entry.id, entry.diagnosticsFileName, entry.source);
            const move = append(raw, 'button', 'download-link', uiText(imported ? 'Move to My recordings' : 'Move to Imported'));
            move.type = 'button';
            move.onclick = () => moveRecording(key, !imported);
            const view = {entry, row, button, share, remove, raw, csv, diagnostics, mark: marker,
                metadata: entry.mobile ? [tyres, time].filter(Boolean).join(' · ') : metadata, duration, mobileData, data};
            views.set(key, view);
            facts(view);
            if (!canOpen) continue;
            row.onclick = () => { button.focus({preventScroll: true}); open(key); };
            button.onkeydown = event => {
                if (event.key !== 'ArrowDown' && event.key !== 'ArrowUp') return;
                event.preventDefault();
                const offset = event.key === 'ArrowDown' ? 1 : -1;
                views.get(order[Math.max(0, Math.min(order.length - 1, order.indexOf(key) + offset))]).button.focus();
            };
        }
        const number = entries.size;
        const plural = new Intl.PluralRules(uiLocale()).select(number);
        const phrase = plural === 'one' ? '{count} recording' : plural === 'many' ? '{count} recordings (many)' : '{count} recordings';
        count.textContent = uiText(phrase, {count: number});
        table.hidden = !number;
        document.getElementById('historyEmpty').hidden = Boolean(number);
        select(active, pending);
        const oldView = focused && views.get(focused.key);
        if (oldView) {
            const target = oldView[focused.action] || oldView.button;
            if (target === oldView.csv || target === oldView.diagnostics) oldView.raw.open = true;
            (target.disabled ? oldView.csv : target).focus({preventScroll: true});
        }
    }

    function verified(key, analysis) {
        const view = views.get(key);
        if (!view || view.entry.mobile) return;
        view.entry.durationSeconds ??= analysis.durationSeconds;
        view.entry.hasTrajectory = analysis.trajectory.length > 0;
        view.entry.nativeWheelSpeeds = analysis.nativeWheelSpeeds;
        facts(view);
    }

    select(null, null);
    window.addEventListener('race-logger-languagechange', () => render(entries));
    return {keyOf, render, select, verified, dragged: () => draggedKey};
}
