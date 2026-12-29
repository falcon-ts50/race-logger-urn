// Display state for the shared replay cursor. No measurements or session metadata are persisted here.
function createCockpit(callbacks) {
    'use strict';
    const {seek, seekSamePlace, getTime, getWidth} = callbacks;
    const el = id => document.getElementById(id);
    const channels = new Set(['speed', 'gas', 'brake']);
    const toggles = {speed: 'toggleSpeed', gas: 'toggleGas', brake: 'toggleBrake'};
    const set = (id, value) => {
        if (el(id).textContent !== value) el(id).textContent = value;
    };
    let data = null, best = null, lap = null, whole = false, compare = true;
    let rpmMax = 10000, rate = 1, frame = null, previous = null;
    const lapLabel = n => uiText('Lap №{n}', {n});
    const sign = n => n > 0 ? '+' : n < 0 ? '−' : '';
    const g = n => Number.isFinite(n) ? sign(n) + uiNumber(Math.abs(n), 2) + ' g' : '—';

    function lapTime(ms) {
        if (!Number.isFinite(ms)) return '—';
        const s = String(Math.floor(ms / 1000) % 60).padStart(2, '0');
        const fraction = String(ms % 1000).padStart(3, '0');
        return Math.floor(ms / 60000) + ':' + s + (uiLocale() === 'ru' ? ',' : '.') + fraction;
    }

    function playLabel() {
        el('replayToggle').setAttribute('aria-label', uiText(frame == null ? 'Play' : 'Pause'));
        el('replayToggle').setAttribute('data-playing', String(frame != null));
        set('replayRate', uiNumber(rate, rate < 1 ? 1 : 0) + '×');
    }

    function pause() {
        if (frame != null) cancelAnimationFrame(frame);
        frame = previous = null;
        playLabel();
    }

    function tick(now) {
        if (frame == null || !data) return;
        // Don't skip half a lap after the tab was in the background.
        const dt = previous == null ? 0 : Math.min(.25, (now - previous) / 1000);
        previous = now;
        seek(getTime() + rate * dt);
        if (getTime() >= data.durationSeconds) pause();
        else frame = requestAnimationFrame(tick);
    }

    el('replayToggle').onclick = () => {
        if (!data || frame != null) return pause();
        if (getTime() >= data.durationSeconds) seek(0);
        frame = requestAnimationFrame(tick);
        playLabel();
    };
    el('replayRate').onclick = () => {
        rate = rate === 1 ? 2 : rate === 2 ? .5 : 1;
        playLabel();
    };

    function reset() {
        pause();
        best = lap = data = null;
        whole = false;
        compare = true;
    }

    function open(recording, tyres, tempRange) {
        data = recording;
        const evo = !!data.nativeWheelSpeeds;
        el('simulatorPlots').setAttribute('data-evo', String(evo));
        el('loadScale').hidden = !evo;
        el('stageScale').hidden = evo;
        el('experimentalUnit').hidden = evo;
        el('aidFlags').hidden = !evo;
        el('replayToggle').disabled = !(data.durationSeconds > 0);
        set('roseUnit', evo ? 'g' : '');
        const {name, front, rear} = tyres || {};
        const model = name || (front && front === rear ? front : [front || '—', rear || '—'].join(' / '));
        set('tyreModel', name || front || rear ? model : '');
        el('thermalScale').hidden = !(tempRange.max > tempRange.min);
        if (!el('thermalScale').hidden) {
            const toCelsius = raw => () => ({n: uiNumber(raw - (evo ? 0 : 273.15), 1)});
            uiSetText(el('thermalMin'), '{n}°C', toCelsius(tempRange.min));
            uiSetText(el('thermalMax'), '{n}°C', toCelsius(tempRange.max));
        }
        let max = 0;
        for (const [, rpm] of data.engineRpm || []) if (rpm > max) max = rpm;
        rpmMax = Math.max(10000, Math.ceil(max / 2000) * 2000);
        set('rpmMiddle', String(rpmMax / 2));
        set('rpmMax', String(rpmMax));
        best = (data.laps || []).filter(l => l.complete && l.valid && !l.pit && l.lapTimeMs > 0)
            .sort((a, b) => a.lapTimeMs - b.lapTimeMs)[0] || null;
        language();
    }

    function language() {
        set('lapBestTime', lapTime(best?.lapTimeMs));
        if (!data) return;
        playLabel();
        uiSetText(el('distanceLabel'), data.laps?.length ? 'Distance on lap' : 'Distance from first position');
        uiSetText(el('scopeAll'), data.laps?.length ? 'Full lap' : 'Full recording');
        uiSetText(el('lapBestLabel'), best ? 'Best · №{n}' : 'Best valid lap', {n: best?.number});
        uiSetText(el('lapCompareLabel'), best ? 'Compare with №{n}' : 'Compare', {n: best?.number});
        uiSetText(el('bestDot'), 'Best · №{n}', {n: best?.number});
        el('rosePlot').setAttribute('aria-label', uiText('Acceleration history and current point'));
        setLap(lap);
    }

    function setLap(selected) {
        lap = selected;
        const entries = data.laps || [];
        const index = entries.indexOf(lap);
        el('lapPrevious').disabled = index <= 0;
        el('lapNext').disabled = index < 0 || index >= entries.length - 1;
        el('lapBest').disabled = !best || best === lap;
        el('lapCompare').disabled = !(best && lap && best !== lap && lap.complete &&
            !lap.pit && data.evoProgress?.length && entries.length > 1);
        set('currentDot', lap ? lapLabel(lap.number) : uiText('Selected'));
        if (!lap) return;
        uiSetText(el('lapStatus'), !lap.complete ? 'Partial lap' : lap.valid ? 'Lap time' : 'Invalid lap');
        set('lapTime', lapTime(lap.lapTimeMs));
        const delta = best && Number.isFinite(lap.lapTimeMs) ? lap.lapTimeMs - best.lapTimeMs : null;
        set('lapDelta', delta == null ? '—' : sign(delta) + uiNumber(Math.abs(delta) / 1000, 3));
        set('solidSeries', '№' + lap.number);
        set('dashedSeries', best ? '№' + best.number : '');
    }

    function jump(to) {
        if (!to || !lap || to === lap) return;
        pause();
        seekSamePlace(to);
    }
    el('lapPrevious').onclick = () => jump(data.laps[data.laps.indexOf(lap) - 1]);
    el('lapNext').onclick = () => jump(data.laps[data.laps.indexOf(lap) + 1]);
    el('lapBest').onclick = () => jump(best);
    el('lapCompare').onclick = () => { compare = !compare; seek(); };
    el('scopeAll').onclick = () => { whole = true; seek(); };
    el('scopeLocal').onclick = () => { whole = false; seek(); };
    for (const [channel, id] of Object.entries(toggles)) {
        el(id).onclick = () => {
            if (channels.has(channel)) {
                if (channels.size === 1) return;
                channels.delete(channel);
            } else channels.add(channel);
            for (const [key, button] of Object.entries(toggles)) {
                el(button).setAttribute('aria-pressed', String(channels.has(key)));
                el(button).disabled = channels.size === 1 && channels.has(key);
            }
            el('speedFrame').hidden = !channels.has('speed');
            el('pedalFrame').hidden = !channels.has('gas') && !channels.has('brake');
            seek();
        };
    }

    function options() {
        const compareNow = compare && !el('lapCompare').disabled;
        const width = getWidth();
        const all = whole || el('mapNavigation').hidden;
        el('scopeLocal').disabled = el('mapNavigation').hidden;
        el('scopeLocal').setAttribute('aria-pressed', String(!all));
        el('scopeAll').setAttribute('aria-pressed', String(all));
        set('scopeLocal', uiText('Window {width} m', {width}));
        el('lapCompare').setAttribute('aria-pressed', String(compareNow));
        el('seriesKey').hidden = !compareNow;
        return {lap, best: compareNow ? best : null, whole: all, width, channels};
    }

    function display(rpm, speed, longitudinal, lateral, ghost, color) {
        set('engineRpm', uiNumber(rpm, 0));
        el('rpmBar').style.width = (Number.isFinite(rpm) ? Math.min(100, 100 * rpm / rpmMax) : 0) + '%';
        set('graphSpeed', uiNumber(speed, 0) + ' ' + uiText('km/h'));
        const ref = (n, factor, unit) => Number.isFinite(n) ? ' / ' + uiNumber(n * factor, 0) + unit : '';
        set('bestSpeed', ref(ghost?.speed, 1, ' ' + uiText('km/h')));
        set('bestGas', ref(ghost?.gas, 100, '%'));
        set('bestBrake', ref(ghost?.brake, 100, '%'));
        el('bestDotKey').hidden = !Number.isFinite(ghost?.longitudinal) || !Number.isFinite(ghost?.lateral);
        if (!data.nativeWheelSpeeds) return;
        set('longReading', g(longitudinal));
        set('latReading', g(lateral));
        const needle = el('loadPin');
        needle.hidden = !Number.isFinite(longitudinal);
        el('loadSwatch').style.background = color;
        if (!needle.hidden) {
            needle.style.left = Math.max(0, Math.min(100, (1 - longitudinal) * 100 / 3)) + '%';
            needle.style.background = color;
        }
    }

    return {open, reset, pause, language, options, display, setLap};
}
