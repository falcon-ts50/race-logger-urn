import assert from 'node:assert/strict';
import fs from 'node:fs';
import test from 'node:test';
import vm from 'node:vm';

const source = fs.readFileSync(new URL('../../main/resources/static/pedal-chart.js', import.meta.url), 'utf8');
const lap = {number: 1, startSeconds: 0, endSeconds: 1, complete: true, valid: false};
const best = {number: 2, startSeconds: 1, endSeconds: 2, complete: true, valid: true, lapTimeMs: 980};

function run() {
    // At 0.1 s the current lap and 1.2 s the best lap share the same position.
    const evoProgress = [[0, .1], [.1, .11], [.2, .12], [1, .1], [1.1, .105], [1.2, .11], [1.3, .12]];
    const samples = evoProgress.map(([t], i) => [t, 90 + i, i / 10, 0, 0]);
    const instruments = evoProgress.map(([t], i) => [t, 0, -i / 10, i / 10]);
    const trajectory = evoProgress.map(([t], i) => [t, 0, 0, 0, 0, ...Array(7), i * 5]);
    return {durationSeconds: 2, evoProgress, samples, instruments, trajectory};
}

function chart() {
    const ids = {}, strokes = [], moves = [], dashed = [];
    function getElementById(id) {
        return ids[id] ??= {style: {}, setAttribute() {}, setPointerCapture() {},
            getBoundingClientRect: () => ({width: 400, height: 110, left: 0})};
    }
    const context = vm.createContext({document: {getElementById}, window: {}, uiText: k => k,
        uiLocale: () => 'en', uiNumber: n => String(n)});
    vm.runInContext(source, context);
    const api = context.createPedalChart({
        clock: String, seek: time => moves.push(time),
        surface(id) {
            let isDashed = false;
            const point = (x, y) => { if (isDashed) dashed.push([id, x, y]); };
            return {ctx: {beginPath() {}, moveTo: point, lineTo: point, stroke() {}, fillText() {},
                fill() {}, createLinearGradient: () => ({addColorStop() {}}),
                measureText: () => ({width: 44}), setLineDash(dash) {
                    isDashed = dash.length > 0;
                    strokes.push([id, dash.length]);
                }}};
        },
        bracket(rows, t, segment) {
            const i = rows.findIndex(row => row[0] >= t), a = rows[i - 1], b = rows[i];
            if (b?.[0] === t) return {before: b, after: b, weight: 0};
            if (!a || !b || a[segment] !== b[segment]) return null;
            return {before: a, after: b, weight: (t - a[0]) / (b[0] - a[0])};
        },
        valueAt(pair, col) {
            return pair ? pair.before[col] + pair.weight * (pair.after[col] - pair.before[col]) : null;
        }
    });
    return {api, ids, strokes, moves, dashed};
}

test('the hollow G marker and both dashed plots use progress, including on an invalid but complete current lap', () => {
    const {api, strokes} = chart(), data = run();
    const ref = api.reference(data, lap, best, .1);
    assert.equal(ref.time, 1.2);
    assert.equal(ref.speed, 95);
    assert.equal(ref.gas, .5);
    assert.equal(ref.longitudinal, -.5);
    assert.equal(ref.lateral, .5);
    const between = api.reference(data, lap, best, .15);
    assert.ok(Math.abs(between.time - 1.25) < 1e-8);
    api.update(data, .1, null, {}, false, {lap, best, whole: true});
    assert.deepEqual(strokes.filter(([, count]) => count > 0).map(([id]) => id), ['signalsPlot', 'signalsPlot', 'speedPlot']);
});

test('comparison never bridges segment changes, progress drops, jumps, timing holes or lap boundaries', () => {
    const {api} = chart();
    for (const change of [
        d => d.instruments[6][1]++,
        d => d.instruments[2][1]++,
        d => d.samples[6][4]++,
        d => d.samples[2][4]++,
        d => d.evoProgress[6][1] = .105,
        d => d.evoProgress[6][1] = .8,
        d => d.evoProgress[6][0] = 1.75,
        d => d.evoProgress = []
    ]) {
        const data = run();
        change(data);
        assert.equal(api.reference(data, lap, best, .15), null);
    }
    const data = run();
    assert.equal(api.reference(data, lap, best, 1), null);
    assert.equal(api.reference(data, best, best, 1.2), null);
    assert.equal(api.reference(data, lap, {...best, valid: false}, .1).speed, 95);
    assert.equal(api.reference(data, lap, {...best, complete: false}, .1), null);
    assert.equal(api.reference(data, lap, {...best, lapTimeMs: null}, .1), null);
    assert.equal(api.reference(data, lap, {...best, pit: true}, .1), null);
    assert.equal(api.reference(data, {...lap, complete: false}, best, .1), null);
});

test('external laps with the same number use their own controls, G forces and clock on both plots', () => {
    const {api, dashed} = chart(), data = run(), other = run();
    const selected = {...best, number: lap.number, valid: false};
    data.samples = [data.samples[0], data.samples.at(-1)];
    data.evoAids = [[.1, 0, false, false, null, .4, .75]];
    data.evoProgress[1].push(78);
    other.samples = [other.samples[3], other.samples[6]];
    other.evoAids = [[1.2, 0, false, false, null, .22, .58]];
    other.evoProgress[5].push(185);
    other.instruments[5] = [1.2, 0, -1.4, .7];

    const ref = api.reference(data, lap, selected, .1, other);
    assert.equal(ref.time, 1.2);
    assert.equal(ref.speed, 185);
    assert.equal(ref.gas, .22);
    assert.equal(ref.brake, .58);
    assert.equal(ref.longitudinal, -1.4);
    assert.equal(ref.lateral, .7);

    const current = api.update(data, .1, null, {}, false,
        {lap, best: selected, referenceData: other, whole: true});
    assert.equal(current.speed, 78);
    assert.equal(current.gas, .4);
    assert.equal(current.brake, .75);
    // At 10% of the current time axis, the other driver's 1.2 s point belongs at 0.1 s.
    const aligned = dashed.filter(([, x]) => Math.abs(x - (34 + 357 * .1)) < 1e-8);
    assert.deepEqual(aligned.map(([id]) => id), ['signalsPlot', 'signalsPlot', 'speedPlot']);
    assert.ok(Math.abs(aligned[0][2] - (87 - 79 * .22)) < 1e-8);
    assert.ok(Math.abs(aligned[1][2] - (87 - 79 * .58)) < 1e-8);

    // Reusing a lap descriptor after switching sources must not reuse the previous driver's data.
    const next = run();
    next.samples[5][1] = 123;
    assert.equal(api.reference(data, lap, selected, .1, next).speed, 123);
    assert.equal(api.reference(data, lap, selected, .1, other).speed, 185);
    assert.equal(api.reference(data, lap, selected, .1), null);
});

test('external overlays never substitute local readings or bridge holes in either source', () => {
    const {api} = chart(), data = run();
    for (const change of [
        d => d.samples[6][4]++,
        d => d.instruments[6][1]++,
        d => d.evoProgress[6][1] = .105,
        d => d.evoProgress = [],
        d => d.samples = []
    ]) {
        const other = run();
        change(other);
        assert.equal(api.reference(data, lap, best, .15, other), null);
    }
    const other = run();
    other.instruments = [];
    const ref = api.reference(data, lap, best, .1, other);
    assert.equal(ref.speed, 95);
    assert.equal(ref.longitudinal, null);
    assert.equal(ref.lateral, null);
    const gap = run();
    gap.instruments[2][1]++;
    assert.equal(api.reference(gap, lap, best, .15, other), null);
});

test('zoom, whole lap and dragging on either channel keep the same clock and never step into the next lap', () => {
    const {api, ids, moves} = chart(), data = run();
    const pointer = clientX => ({clientX, isPrimary: true, button: 0, pointerId: 1});
    api.update(data, .1, {fromSeconds: 0, toSeconds: .2}, {}, false, {lap, best, width: 50});
    assert.equal(ids.signalsCursor.style.left, '212.5px');
    ids.speedPlot.onpointerdown(pointer(212.5));
    assert.equal(moves[0], .1);
    ids.speedPlot.onpointerup(pointer(391));
    assert.equal(moves[1], .2);
    api.update(data, .1, null, {}, false, {lap, whole: true});
    ids.signalsPlot.onpointerdown(pointer(391));
    assert.ok(moves.at(-1) < 1 && moves.at(-1) > .99);
});

test('EVO graphics retain pedal transitions and speed between primary extrema and are cleared on recording changes', () => {
    const {api, ids} = chart(), data = run();
    data.samples = [data.samples[0], data.samples.at(-1)];
    data.evoAids = [[.1, 0, false, false, null, .4, .75], [1.2, 0, false, false, null, .22, .58]];
    data.evoProgress[1].push(78);
    data.evoProgress[5].push(105);
    const channels = new Set(['gas']);
    const current = api.update(data, .1, null, {}, false, {lap, best, channels, whole: true});
    assert.equal(current.speed, 78);
    assert.equal(current.brake, .75);
    assert.equal(ids.brakeCursor.hidden, true);
    assert.equal(ids.speedCursor.hidden, true);
    const ref = api.reference(data, lap, best, .1);
    assert.equal(ref.speed, 105);
    assert.equal(ref.gas, .22);
    assert.equal(ref.brake, .58);
    api.reset();
    assert.equal(api.reference(run(), lap, best, .1).speed, 95);
});
