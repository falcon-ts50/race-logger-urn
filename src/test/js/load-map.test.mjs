import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import test from 'node:test';
import {runInNewContext} from 'node:vm';

const source = readFileSync(new URL('../../main/resources/static/load-map.js', import.meta.url), 'utf8');
const makeMap = runInNewContext(source + '\ncreateLoadMap');
const palette = {surface: '#fcfcf9', muted: '#53685d', accent: '#186248', amber: '#ac6413',
    'plot-bg': '#f1f4f0', 'chart-grid': '#bdcdbf', 'chart-axis': '#233c32', 'chart-route': '#75897e',
    'chart-window': 'rgba(39,116,82,.22)', 'load-neutral': '#168455', 'load-accel': '#c94d3f', 'load-decel': '#2b63a6'};
function createLoadMap() {
    const map = makeMap();
    map.setPalette(palette);
    return map;
}
const labels = {start: 'Начало записи', end: 'Конец записи', metres: 'м'};

function surface(width = 200, height = 200) {
    const drawn = [];
    let path, scale = 1;
    const ctx = {
        beginPath() { path = []; },
        moveTo(x, y) { path.push(['move', x, y]); },
        lineTo(x, y) { path.push(['line', x, y]); },
        arc(x, y, radius) { path.push(['arc', x, y, radius]); },
        roundRect(x, y, w, h) { path.push(['body', w * scale, h * scale]); },
        fillRect() {},
        strokeRect(x, y, w, h) { drawn.push({type: 'rectangle', x, y, w, h}); },
        save() {}, restore() { scale = 1; }, translate() {}, rotate() {},
        scale(x, y) { assert.equal(x, y); scale = x; },
        closePath() { path.push(['close']); },
        measureText(text) { return {width: text.length * 6}; },
        fillText(text, x, y) { drawn.push({type: 'label', text, x, y}); },
        fill() { drawn.push({type: 'fill', style: this.fillStyle, path: [...path]}); },
        stroke() { drawn.push({type: 'stroke', style: this.strokeStyle, width: this.lineWidth, path: [...path]}); }
    };
    return {ctx, width, height, drawn};
}

const dot = () => ({style: {setProperty(key, value) { this[key] = value; }}, setAttribute(key, value) { this[key] = value; }});
const point = (t, x, z, extra = {}) => [t, x, z, extra.long ?? 0, extra.segment ?? 0, extra.side ?? 0,
    extra.noseX ?? 0, extra.noseZ ?? 1, extra.slip ?? 0, extra.physics ?? 0, extra.vx ?? 0, extra.vz ?? 5, extra.distance];
const bands = plot => plot.drawn.filter(mark => mark.type === 'fill' && mark.path.at(-1)[0] === 'close' && mark.style.startsWith('rgb('));
const hatches = plot => plot.drawn.filter(mark => mark.type === 'stroke' && mark.style === '#ac6413');
const bodies = plot => plot.drawn.filter(mark => mark.path?.[0]?.[0] === 'body');
const rectangle = plot => plot.drawn.find(mark => mark.type === 'rectangle');
const approx = (actual, expected) => assert.ok(Math.abs(actual - expected) < 1e-9, actual + ' vs ' + expected);

test('the pedal interval clips the current traversal to actual camera edges at each zoom and aspect', () => {
    const map = createLoadMap(), marker = dot();
    map.setRows([point(0, -100, -50), point(20, 100, 50)]);
    for (const [width, height, span, from, to] of [
        [400, 100, 50, 8.75, 11.25], [400, 100, 100, 7.5, 12.5],
        [400, 100, 200, 5, 15], [400, 400, 50, 7.5, 12.5]
    ]) {
        map.render(surface(width, height), null, 10, span, marker, labels);
        approx(map.visiblePass().fromSeconds, from);
        approx(map.visiblePass().toSeconds, to);
    }
});

test('passes distinguish two visits and include stationary time up to a reset or recording end', () => {
    const map = createLoadMap(), main = surface(), marker = dot();
    map.setRows([point(0, -50, 0), point(10, 0, 0), point(20, 50, 0), point(30, 0, 0),
        point(40, 0, 0), point(42, 0, 0, {segment: 1}), point(45, 0, 0, {segment: 1})]);
    for (const [time, from, to] of [[0,0,5], [10,5,15], [36,25,40], [42,42,45], [45,42,45]]) {
        map.render(main, null, time, 50, marker, labels);
        approx(map.visiblePass().fromSeconds, from);
        approx(map.visiblePass().toSeconds, to);
    }
    map.render(main, null, 41, 50, marker, labels);
    assert.equal(map.visiblePass(), null);
    map.render(null, null, 10, 50, marker, labels);
    assert.equal(map.visiblePass(), null);
    map.setRows([point(7, 0, 0)]);
    map.render(main, null, 7, 50, marker, labels);
    assert.equal(map.visiblePass().fromSeconds, 7);
    assert.equal(map.visiblePass().toSeconds, 7);
    map.setRows([]);
    assert.equal(map.visiblePass(), null);
});

test('a native position outside the frame splits a passage missed by the overview', () => {
    const map = createLoadMap(), main = surface(), marker = dot();
    map.setRows([point(0, 0, 0), point(10, 0, 0)]);
    map.render(main, null, 2, 50, marker, labels);
    approx(map.visiblePass().toSeconds, 10);
    const detail = [point(2, 0, 0), point(5, 0, 50), point(8, 0, 0)];
    map.render(main, null, 2, 50, marker, labels, detail);
    approx(map.visiblePass().toSeconds, 3.5);
    map.render(main, null, 8, 50, marker, labels, detail);
    approx(map.visiblePass().fromSeconds, 6.5);
});

test('50/100/200-m views project both axes uniformly, keep the cursor centered and scale the complete car footprint', () => {
    const map = createLoadMap(), marker = dot();
    map.setRows([point(0, 0, 0), point(1, 10, 0), point(2, 10, 10), point(3, 20, 10)]);
    for (const [width, height] of [[700, 280], [320, 240]]) {
        let lastOverviewWidth = null;
        for (const span of [200, 100, 50]) {
            const main = surface(width, height), mini = surface(240, 120);
            const reading = map.render(main, mini, 1, span, marker, labels);
            assert.equal(reading.distance, 10);
            assert.equal(parseFloat(marker.style.left), width / 2);
            assert.equal(parseFloat(marker.style.top), height / 2);
            const [body] = bodies(main);
            approx(body.path[0][1], 2 * width / span);
            approx(body.path[0][2], 4.5 * width / span);
            assert.match(marker.style.transform, /rotate\(0deg\)/);
            // +X goes left and +Z up. The calibrated right then left bends survive the zoom.
            const path = main.drawn.find(mark => mark.style === '#233c32' && mark.type === 'stroke').path;
            const expected = [[10,0], [0,0], [0,-10], [-10,-10]];
            for (let i = 0; i < expected.length; i++) {
                approx(path[i][1], width / 2 + expected[i][0] * width / span);
                approx(path[i][2], height / 2 + expected[i][1] * width / span);
            }
            const box = rectangle(mini);
            approx(box.w / box.h, width / height);
            if (lastOverviewWidth !== null) approx(lastOverviewWidth, 2 * box.w);
            lastOverviewWidth = box.w;
            assert.equal(map.pick(box.x + box.w / 2, box.y + box.h / 2, true), 1);
            assert.equal(map.pick(width / 2, height / 2), 1);
            assert.ok(mini.drawn.some(mark => mark.text === labels.start));
            assert.ok(mini.drawn.some(mark => mark.text === labels.end));
            const ruler = main.drawn.findIndex(mark => mark.text === span / 5 + ' м');
            assert.ok(ruler > 0);
            approx(main.drawn[ruler - 1].path[2][1] - main.drawn[ruler - 1].path[0][1], width / 5);
        }
    }
});

test('the one-sided band and the G dot use the same channels during forward motion, reversing and a slide', () => {
    const map = createLoadMap();
    for (const travel of [1, -1]) {
        for (const side of [-1, .5]) {
            const main = surface(), data = {long: .7, side};
            map.setRows([point(0, 0, 0, data), point(1, 0, travel * 10, data)]);
            const reading = map.render(main, null, .5, 100, dot(), labels);
            const shape = bands(main)[0];
            const [a, aEdge, bEdge, b] = shape.path;
            assert.equal(a[1], 100);
            assert.equal(b[1], 100);
            assert.equal(aEdge[1] - a[1], side * 15);
            assert.equal(bEdge[1] - b[1], side * 15);
            assert.equal(aEdge[2], a[2]);
            const rose = surface();
            map.rose(rose, reading.longitudinal, reading.lateral);
            const g = rose.drawn.at(-1);
            assert.equal(g.style, shape.style);
            assert.equal(Math.sign(g.path[0][1] - 100), Math.sign(side));
            assert.ok(g.path[0][2] > 100);
        }
    }
    const main = surface(), m = dot(), sideSlip = {noseX: -1, noseZ: 0, side: .5, long: -.6};
    map.setRows([point(0, 0, 0, sideSlip), point(1, 0, 10, sideSlip)]);
    const g = map.render(main, null, .5, 100, m, labels);
    const [[, x, y], [, edgeX, edgeY]] = bands(main)[0].path;
    assert.equal(x, edgeX);
    assert.equal(edgeY - y, 7.5);
    assert.match(m.style.transform, /rotate\(90deg\)/);
    const rose = surface();
    map.rose(rose, g.longitudinal, g.lateral);
    assert.ok(rose.drawn.at(-1).path[0][2] < 100);
});

test('lateral sign reversals taper to the reference; body slip changes only the hatch', () => {
    const map = createLoadMap();
    let shape;
    for (const slip of [0, 3, 8, 40]) {
        map.setRows([point(0, 0, 0, {side: -.5, slip}), point(1, 0, 10, {side: .5, slip})]);
        const main = surface();
        map.render(main, null, .5, 100, dot(), labels);
        const halves = bands(main).map(mark => mark.path);
        assert.equal(halves.length, 2);
        assert.deepEqual(halves[0][2].slice(1), [100, 100]);
        assert.deepEqual(halves[1][0].slice(1), [100, 100]);
        if (shape) assert.deepEqual(halves, shape);
        shape = halves;
        assert.equal(hatches(main).length > 0, slip >= 8);
    }
});

test('position gaps clear the car and focus rectangle without adding distance or a selectable phantom segment', () => {
    const map = createLoadMap(), m = dot(), mini = surface();
    map.setRows([point(0, 0, 0), point(1, 0, 10), point(2, 700, 0, {segment: 1}), point(3, 700, 5, {segment: 1})]);
    assert.equal(map.totalDistance(), 15);
    assert.equal(map.render(surface(), mini, 1.5, 50, m, labels), null);
    assert.equal(m.hidden, true);
    assert.equal(rectangle(mini), undefined);
    assert.equal(map.pick(100, 100, true), null);
    assert.equal(map.pick(100, 100), null);
    assert.equal(map.distanceAtTime(1.5), 10);
    assert.equal(map.timeAtDistance(10, 1.6), 2);
    assert.equal(map.timeAtDistance(10, 1.4), 1);
    map.setRows([]);
    assert.equal(map.distanceAtTime(0), null);
    assert.equal(map.timeAtDistance(2, 0), null);
    assert.equal(map.pick(100, 100, true), null);
});

test('an unknown pose or physics outage keeps measured geometry, suppresses the car silhouette, forces and overlays', () => {
    const map = createLoadMap();
    for (const rows of [
        [[0, 0, 0, null, 0], [1, 0, 10, null, 0]],
        [point(0, 0, 0, {long: 1, side: .5, slip: 12}), point(1, 0, 10, {long: 1, side: .5, slip: 12, physics: 1})]
    ]) {
        map.setRows(rows);
        const main = surface(), marker = dot();
        const p = map.render(main, null, .5, 100, marker, labels);
        assert.equal(bodies(main).length, 0);
        assert.equal(bands(main).length, 0);
        assert.equal(hatches(main).length, 0);
        assert.equal(marker['data-heading'], 'false');
        assert.equal(marker['data-course'], 'false');
        assert.equal(p.longitudinal, null);
        assert.equal(map.pick(100, 100), .5);
    }
});

test('measured course remains distinct from the body axis in reverse, sliding, and at rest', () => {
    const map = createLoadMap(), marker = dot(), pose = {noseX: -1, noseZ: 0};
    map.setRows([point(0, 0, 0, {...pose, side: -.8, vx: 4, vz: 0}), point(1, 2, 0, {...pose, side: .4, vx: -2, vz: 2}),
        point(2, 4, 0, {...pose, vx: 0, vz: .3})]);
    map.render(surface(), null, 0, 100, marker, labels);
    assert.equal(marker['data-course'], 'true');
    assert.equal(Math.abs(parseFloat(marker.style['--course-angle'])), 180);
    assert.equal(marker['data-lateral'], 'left');
    map.render(surface(), null, 1, 100, marker, labels);
    assert.equal(parseFloat(marker.style['--course-angle']), -45);
    assert.equal(marker['data-lateral'], 'right');
    map.render(surface(), null, 2, 100, marker, labels);
    assert.equal(marker['data-course'], 'false');
    assert.equal(marker['data-lateral'], 'none');
});

test('picking a crossing or stationary spell prefers the pass nearest the active cursor time', () => {
    const map = createLoadMap();
    map.setRows([point(0, -15, -15), point(2, 15, 15), point(3, 15, -15), point(5, -15, 15), point(7, -15, 15)]);
    for (const time of [1, 4]) {
        const mini = surface(), main = surface();
        map.render(main, mini, time, 100, dot(), labels);
        assert.equal(map.pick(100, 100), time);
        const box = rectangle(mini);
        assert.equal(map.pick(box.x + box.w / 2, box.y + box.h / 2, true), time);
    }
    map.render(surface(), null, 6, 100, dot(), labels);
    assert.equal(map.pick(100, 100), 6);
    assert.equal(map.timeAtDistance(map.totalDistance(), 6), 6);
});

test('detail rows restore an omitted bend and accurate signed load; recorded distance is never a simplified chord', () => {
    const map = createLoadMap(), marker = dot();
    const row = (t, x, z, distance, side) => point(t, x, z, {distance, side});
    const overview = [row(0, 0, 0, 0, 0), row(4, 20, 0, 40, 0)];
    const detail = [row(1, 0, 10, 10, .2), row(2, 5, 10, 15, .9), row(3, 20, 10, 30, .3)];
    map.setRows(overview);
    const first = map.render(surface(), null, 2, 100, marker, labels);
    assert.equal(first.z, 0);
    const exact = map.render(surface(), null, 2, 100, marker, labels, detail);
    assert.equal(exact.z, 10);
    assert.equal(exact.x, 5);
    assert.equal(exact.lateral, .9);
    assert.equal(exact.distance, 15);
    assert.equal(map.totalDistance(), 40);
    assert.equal(map.timeAtDistance(20), 2 + 5 / 15);
    assert.equal(map.distanceAtTime(1.5), 12.5);
    map.setRows([row(0, 4, 9, 0, 0)]);
    assert.equal(map.render(surface(), null, 0, 100, marker, labels).z, 9);
    assert.equal(map.totalDistance(), 0);
});

test('rose saturation preserves direction, neutral colour, localized scales, and missing-data semantics', () => {
    const map = createLoadMap(), pale = surface(), extreme = surface(), missing = surface();
    map.rose(pale, .01, 0);
    map.rose(extreme, 3, 4);
    const [, x, y] = extreme.drawn.at(-1).path[0];
    approx(Math.hypot(x - 100, y - 100), 84);
    approx((y - 100) / (x - 100), .75);
    assert.equal(pale.drawn.at(-1).style, 'rgb(22,132,85)');
    assert.equal(extreme.drawn.at(-1).style, 'rgb(201,77,63)');
    map.rose(missing, null, null, {front: 'Вперёд', back: 'Назад', right: 'П', left: 'Л', half: '0,5'});
    assert.ok(missing.drawn.some(mark => mark.text === '0,5'));
    assert.equal(missing.drawn.filter(mark => mark.type === 'fill').length, 0);
});

test('changing palette redraws the cached stage overview and keeps the current passage', () => {
    const map = createLoadMap(), main = surface(), mini = surface(), backgrounds = [], marker = dot();
    mini.ctx.canvas = {width: 200, height: 200, ownerDocument: {createElement() {
        const base = surface();
        backgrounds.push(base);
        return {getContext: () => ({...base.ctx, setTransform() {}})};
    }}};
    mini.ctx.drawImage = () => {};
    map.setRows([point(0, 0, 0), point(1, 0, 10)]);
    map.render(main, mini, .4, 100, marker, labels);
    map.render(main, mini, .4, 100, marker, labels);
    assert.equal(backgrounds.length, 1);
    const pass = map.visiblePass();
    map.setPalette({...palette, 'chart-route': '#efdecd'});
    map.render(main, mini, .4, 100, marker, labels);
    assert.deepEqual(map.visiblePass(), pass);
    assert.equal(backgrounds.length, 2);
    assert.equal(backgrounds[1].drawn[0].style, '#efdecd');
});
