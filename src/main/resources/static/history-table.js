// The table holds only the session index. Opening a row is the sole action that requests a recording.
function createRecordingHistory(open, clock) {
    'use strict';
    const section = document.getElementById('analysisHistory');
    const table = document.getElementById('analysisHistoryTable');
    const title = document.getElementById('analysisTitle');
    const caption = document.getElementById('analysisCurrent');
    const count = document.getElementById('analysisHistoryCount');
    const keyOf = row => row.source ? row.source + '/' + row.id : row.id;
    let entries = new Map(), views = new Map(), bodies = [];
    let active = null, pending = null;

    function append(parent, tag, cls, text) {
        const node = document.createElement(tag);
        if (cls) node.className = cls;
        if (text !== undefined) node.textContent = text;
        parent.append(node);
        return node;
    }

    function facts(view) {
        const row = view.entry;
        view.duration.textContent = Number.isFinite(row.durationSeconds) ? clock(row.durationSeconds, true) : '—';
        const kind = row.nativeWheelSpeeds ? uiText('EVO · speed, pedals & wheel RPM') : row.hasTrajectory === true ? uiText('With trajectory') :
            row.hasTrajectory === false ? uiText('Speed & pedals') : '—';
        view.data.textContent = view.mobileData.textContent = kind;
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
        title.textContent = view?.entry.track || view?.entry.fileName || uiText('Session analysis');
        caption.textContent = view?.metadata ?? '';
        caption.hidden = !caption.textContent;
    }

    function render(list) {
        // Restore keyboard focus after replacing the table (metadata refresh or locale change).
        const focused = [...views].find(([, view]) => view.button === document.activeElement)?.[0];
        for (const body of bodies) body.remove();
        entries = list;
        views = new Map();
        bodies = [];
        const dayFormat = new Intl.DateTimeFormat(uiLocale(), {dateStyle: 'long'});
        const timeFormat = new Intl.DateTimeFormat(uiLocale(), {hour: '2-digit', minute: '2-digit', second: '2-digit', hourCycle: 'h23'});
        const groups = new Map(), order = [...entries.keys()];
        const visible = [...entries.values()].map(entry => {
            const start = entry.startedAt ? new Date(entry.startedAt) : null;
            const valid = start && Number.isFinite(start.valueOf());
            const day = valid ? dayFormat.format(start) : uiText('Unknown date');
            const time = valid ? timeFormat.format(start) : '—';
            const stage = entry.track || entry.fileName || '—';
            const car = entry.car || '—';
            const signature = JSON.stringify([day,time,stage,car]);
            if (!groups.has(signature)) groups.set(signature, []);
            const item = {entry, day, time, stage, car, path: (entry.directory || '').split(/[\\/]+/).filter(Boolean), signature};
            groups.get(signature).push(item);
            return item;
        });
        let lastDay, body;
        for (const [index, item] of visible.entries()) {
            const {entry, day, time, stage, car} = item, key = keyOf(entry);
            if (day !== lastDay) {
                body = append(table, 'tbody');
                bodies.push(body);
                const header = append(append(body, 'tr', 'history-day'), 'th', '', day);
                header.scope = 'rowgroup';
                header.colSpan = 5;
                lastDay = day;
            }
            const row = append(body, 'tr', 'history-row');
            row.setAttribute('data-key', key);
            row.title = [entry.fileName, entry.directory].filter(Boolean).join(' — ');
            const heading = append(row, 'th', 'history-time-col');
            heading.scope = 'row';
            const button = append(heading, 'button', 'history-start');
            button.type = 'button';
            const marker = append(button, 'span', 'history-mark');
            marker.setAttribute('aria-hidden', 'true');
            append(button, 'span', '', time);
            const track = append(row, 'td', 'history-track');
            append(track, 'span', '', stage);
            // Identical copies may have the same title and start time. Show just enough of the directory to tell them apart.
            const peers = groups.get(item.signature);
            let suffix = '';
            if (peers.length > 1) {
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
            append(track, 'span', 'history-mobile-car', car);
            append(row, 'td', 'history-car', car);
            const length = append(row, 'td', 'history-duration');
            const duration = append(length, 'span');
            const mobileData = append(length, 'span', 'history-mobile-data');
            const data = append(row, 'td', 'history-data');
            const metadata = [entry.car, time === '—' ? '' : time, suffix].filter(Boolean).join(' · ');
            const label = [stage, metadata].filter(Boolean).join(' · ');
            button.setAttribute('aria-label', uiText('Open recording: {name}', {name: label}));
            const view = {entry, row, button, mark: marker, metadata, duration, mobileData, data};
            views.set(key, view);
            facts(view);
            row.onclick = () => { button.focus({preventScroll: true}); open(key); };
            button.onkeydown = event => {
                if (event.key !== 'ArrowDown' && event.key !== 'ArrowUp') return;
                event.preventDefault();
                const offset = event.key === 'ArrowDown' ? 1 : -1;
                views.get(order[Math.max(0, Math.min(order.length - 1, index + offset))]).button.focus();
            };
        }
        const number = entries.size;
        const plural = new Intl.PluralRules(uiLocale()).select(number);
        const phrase = plural === 'one' ? '{count} recording' : plural === 'many' ? '{count} recordings (many)' : '{count} recordings';
        count.textContent = uiText(phrase, {count: number});
        section.hidden = !number;
        select(active, pending);
        if (focused) views.get(focused)?.button.focus({preventScroll: true});
    }

    function verified(key, analysis) {
        const view = views.get(key);
        if (!view) return;
        view.entry.durationSeconds ??= analysis.durationSeconds;
        view.entry.hasTrajectory = analysis.trajectory.length > 0;
        view.entry.nativeWheelSpeeds = analysis.nativeWheelSpeeds;
        facts(view);
    }

    select(null, null);
    window.addEventListener('race-logger-languagechange', () => render(entries));
    return {keyOf, render, select, verified};
}
