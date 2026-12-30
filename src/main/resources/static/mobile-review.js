// Display only mobile observations. This module never constructs simulator frames.
function mobileOrigin(info) {
    return [info.platform === 'IOS' ? 'iOS' : 'Android',
        uiText(info.testFixture ? 'Test data' : 'Phone recording'),
        info.interrupted ? uiText('Interrupted') : ''].filter(Boolean).join(' · ');
}

function createMobileReview(surface, seek, clock) {
    'use strict';
    const el = id => document.getElementById(id);
    let streams = [], selected, route, session, cursor, colours;
    const plot = el('mobileChart');
    const chartLeft = 59, chartRight = 12;

    function clear() {
        session = route = selected = null;
        streams = [];
        el('mobileChannels').replaceChildren();
    }

    function units(c) {
        if (c.valueKind === 'BOOLEAN') return [1, '', 0];
        switch (c.unit) {
            case 'm/s': return [3.6, 'km/h', 1];
            case 'm/s2': return [1 / 9.80665, 'g', 2];
            case 'rad/s': return c.semanticId.startsWith('wheel.') ? [30 / Math.PI, 'rpm', 0] : [180 / Math.PI, '°/s', 2];
            case 'rad': return [180 / Math.PI, '°', 1];
            case 'deg': return [1, '°', 6];
            case 'rpm': return [1, 'rpm', 0];
            default: return [1, c.unit, 2];
        }
    }

    function makeStream(c) {
        const [scale, unit, decimals] = units(c);
        const states = session.events.filter(e => e.sourceId === c.sourceId &&
            (e.state === 'DISCONNECTED' || e.state === 'RECEIVING')).sort((a,b) => a.timeUs - b.timeUs);
        const maxGap = 1.5e6 / c.nominalRateHz;
        let split = 0, connected = true, prior = null, min = Infinity, max = -Infinity;
        const points = c.samples.map(sample => {
            const t = sample.timeUs;
            let gap = !prior || t - prior.t > maxGap;
            while (split < states.length && states[split].timeUs <= t) {
                connected = states[split++].state === 'RECEIVING';
                if (!connected) gap = true;
            }
            const value = Number(sample.value) * scale;
            const valid = connected && sample.quality === 'VALID' && Number.isFinite(value);
            if (valid) { min = Math.min(min, value); max = Math.max(max, value); }
            const point = {t, value, valid, gap, until: Math.min(t + 1e6 / c.nominalRateHz, states[split]?.timeUs ?? Infinity)};
            prior = valid ? point : null;
            return point;
        });
        if (c.valueKind === 'BOOLEAN') { min = 0; max = 1; }
        if (max === min) { max += 1; min -= 1; }
        return {c, points, unit, decimals, min, max};
    }

    function at(points, t) {
        let low = 0, high = points.length;
        while (low < high) {
            const mid = (low + high) >>> 1;
            if (points[mid].t <= t) low = mid + 1;
            else high = mid;
        }
        const point = points[low - 1];
        return point?.valid && t < point.until ? point : null;
    }

    // Local equirectangular view. Only pair fixes from the same clock, source and normalized timestamp.
    function makeRoute() {
        const coordinate = (s, id) => s.c.semanticId === id && s.c.unit === 'deg' && s.c.coordinateFrame === 'WGS84';
        const lat = streams.find(s => coordinate(s, 'position.latitude'));
        const lon = lat && streams.find(s => coordinate(s, 'position.longitude') && s.c.sourceId === lat.c.sourceId);
        if (!lon) return null;
        const byTime = new Map(lon.points.map(p => [p.t, p]));
        let first = null, gap = true, left = Infinity, right = -Infinity, top = -Infinity, bottom = Infinity;
        const points = [];
        for (const a of lat.points) {
            const b = byTime.get(a.t);
            if (!a.valid || !b?.valid || Math.abs(a.value) > 90 || Math.abs(b.value) > 180) {
                gap = true;
                points.push({t: a.t, valid: false});
                continue;
            }
            first ??= {lat: a.value, lon: b.value};
            const x = ((b.value - first.lon + 540) % 360 - 180) * Math.cos(first.lat * Math.PI / 180);
            const y = a.value - first.lat;
            left = Math.min(left, x); right = Math.max(right, x);
            top = Math.max(top, y); bottom = Math.min(bottom, y);
            points.push({...a, x, y, gap: gap || a.gap || b.gap, until: Math.min(a.until, b.until)});
            gap = false;
        }
        return first && {points, left, right, top, bottom};
    }

    function open(data) {
        clear();
        session = data;
        streams = data.channels.map(makeStream);
        route = makeRoute();
        el('mobileRouteCard').hidden = !route;
        selected = streams.find(s => s.c.semanticId === 'position.speed' && s.points.length)
            || streams.find(s => s.points.length) || streams[0];
        for (const stream of streams) {
            const button = document.createElement('button');
            button.type = 'button';
            button.title = stream.c.sourceId + ' · ' + stream.c.semanticId;
            const label = document.createElement('span');
            label.textContent = stream.c.label;
            const reading = document.createElement('b');
            button.append(label, reading);
            stream.button = button;
            stream.reading = reading;
            button.onclick = () => { selected = stream; render(cursor, colours); };
            el('mobileChannels').append(button);
        }
    }

    function drawRoute(t, palette) {
        const canvas = surface('mobileRoute');
        if (!canvas || !route) return;
        const {ctx, width, height} = canvas;
        const {points, left, right, top, bottom} = route;
        const scale = Math.min((width-32) / (right-left || 1e-10), (height-32) / (top-bottom || 1e-10));
        const x = p => width/2 + (p.x - (right+left)/2) * scale;
        const y = p => height/2 - (p.y - (top+bottom)/2) * scale;
        ctx.strokeStyle = palette.accent;
        ctx.lineWidth = 2.5;
        ctx.beginPath();
        for (const p of points) {
            if (!p.valid) continue;
            if (p.gap) ctx.moveTo(x(p), y(p));
            else ctx.lineTo(x(p), y(p));
        }
        ctx.stroke();
        const pos = at(points, t);
        if (!pos) return;
        ctx.beginPath();
        ctx.arc(x(pos), y(pos), 5, 0, 2 * Math.PI);
        ctx.fillStyle = palette['load-accel'];
        ctx.fill();
    }

    function drawChart(t, palette) {
        const canvas = surface('mobileChart');
        if (!canvas) return;
        const {ctx, width, height} = canvas;
        const {points, min, max, decimals, c} = selected;
        const duration = session.durationSeconds * 1e6 || 1;
        const x = time => chartLeft + time/duration * (width - chartLeft - chartRight);
        const y = n => height - 23 - n * (height - 41);
        ctx.font = '12px system-ui';
        ctx.fillStyle = palette.muted;
        ctx.textAlign = 'right';
        for (let n = 0; n <= 4; n++) {
            ctx.beginPath(); ctx.strokeStyle = palette['chart-grid'];
            ctx.moveTo(x(0), y(n/4)); ctx.lineTo(x(duration), y(n/4)); ctx.stroke();
            if (Number.isFinite(min) && (c.valueKind !== 'BOOLEAN' || n % 4 === 0)) {
                ctx.fillText(uiNumber(min + (max-min)*n/4, decimals), chartLeft-5, y(n/4)+4, chartLeft-7);
            }
        }
        for (let n = 0; n <= 4; n++) {
            ctx.textAlign = n === 0 ? 'left' : n === 4 ? 'right' : 'center';
            ctx.fillText(clock(session.durationSeconds * n/4, session.durationSeconds < 4), x(duration*n/4), height-4);
        }
        ctx.beginPath(); ctx.lineWidth = 1.8;
        ctx.strokeStyle = palette.accent;
        let last;
        for (const p of points) {
            if (!p.valid) continue;
            const level = y((p.value-min)/(max-min));
            if (p.gap) {
                ctx.moveTo(x(p.t), level);
                ctx.fillStyle = palette.accent;
                ctx.fillRect(x(p.t)-1, level-1, 2, 2);
            } else {
                if (c.valueKind === 'BOOLEAN') ctx.lineTo(x(p.t), last);
                ctx.lineTo(x(p.t), level);
            }
            last = level;
        }
        ctx.stroke();
        ctx.beginPath(); ctx.lineWidth = 1.4; ctx.strokeStyle = palette['load-accel'];
        ctx.moveTo(x(t), 5); ctx.lineTo(x(t), y(0)); ctx.stroke();
    }

    function render(seconds, palette) {
        cursor = seconds; colours = palette;
        const t = Math.round(seconds * 1e6);
        el('mobileOrigin').textContent = mobileOrigin(session.info);
        el('mobileCounts').textContent = uiText('{channels} channels · {samples} samples',
            {channels: streams.length, samples: session.info.sampleCount});
        for (const stream of streams) {
            const p = at(stream.points, t);
            stream.reading.textContent = !p ? '—' : stream.c.valueKind === 'BOOLEAN' ? uiText(p.value ? 'Yes' : 'No')
                : uiNumber(p.value, stream.decimals) + ' ' + uiText(stream.unit);
            stream.button.setAttribute('aria-pressed', String(stream === selected));
        }
        el('mobileSignal').textContent = selected.c.label;
        el('mobileReading').textContent = selected.reading.textContent;
        const source = session.manifest.sources.find(s => s.id === selected.c.sourceId);
        el('mobileSource').textContent = [source.label || source.id, selected.c.semanticId,
            selected.c.coordinateFrame === 'DEVICE_NATIVE' ? uiText('Phone axes · accelerometer includes gravity') : '',
            selected.unit && uiText(selected.unit)]
            .filter(Boolean).join(' · ');
        const drops = session.events.filter(e => e.state === 'DISCONNECTED');
        el('mobileEvents').textContent = (drops.length ? uiText('Signal lost') + ' · '
            + drops.slice(0, 5).map(e => e.sourceId + ' ' + clock(e.timeUs/1e6, true)).join(', ') + '. ' : '')
            + uiText('Select a channel to plot it. Gaps indicate missing or unusable readings.');
        drawChart(t, palette);
        if (route) drawRoute(t, palette);
    }

    function pick(event) {
        const rect = plot.getBoundingClientRect();
        seek((event.clientX - rect.left - chartLeft) / (rect.width-chartLeft-chartRight) * session.durationSeconds);
    }
    plot.onpointerdown = event => {
        if (!session || event.button !== 0 || !event.isPrimary) return;
        plot.setPointerCapture(event.pointerId);
        pick(event);
    };
    plot.onpointermove = event => { if (session && plot.hasPointerCapture(event.pointerId)) pick(event); };
    return {open, render, clear};
}
