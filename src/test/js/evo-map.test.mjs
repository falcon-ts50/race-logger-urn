import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {runInNewContext} from 'node:vm';
import test from 'node:test';

const makeMap = runInNewContext(readFileSync(new URL('../../main/resources/static/load-map.js', import.meta.url), 'utf8')
    + '\ncreateLoadMap');
const palette = {
    surface: '#ffffff', accent: '#55aa88', 'chart-axis': '#333333', 'chart-route': '#777777',
    'load-decel': '#13568a', 'load-neutral': '#38865c', 'load-accel': '#ac4a22',
    braking: '#487eff', slowing: '#53baff', easing: '#66e2e4', coast: '#b7ef96', gaining: '#ffb75d', pulling: '#ff5e54'
};
function mapFor(route, readings = []) {
    const map = makeMap();
    map.setPalette(palette);
    map.setRows(route);
    map.setForces(readings, true);
    return map;
}

function plot(width = 480, height = 308) {
    const gradients = [], dots = [], labels = [], lines = [];
    let start;
    const ctx = {
        createLinearGradient() {
            const stops = [];
            gradients.push(stops);
            return {addColorStop(at, color) { stops.push([at, color]); }};
        },
        beginPath() {}, moveTo(x, y) { start = [x, y]; },
        lineTo(x, y) { lines.push([start, [x, y]]); },
        arc(x, y, radius) { dots.push({x, y, radius}); },
        stroke() {}, fill() {}, fillRect() {}, closePath() {}, roundRect() {},
        save() {}, restore() {}, rotate() {}, translate() {},
        measureText(text) { return {width: text.length * 6}; },
        fillText(text) { labels.push(text); }
    };
    return {ctx, gradients, dots, labels, lines, width, height};
}
const marker = () => ({style: {}, setAttribute() {}});
const words = {leftward: 'влево', rightward: 'вправо', metres: 'м', decimal: ','};
const row = (time, x, load, side, segment = 0, physics = segment) =>
    [time, x, 0, load, segment, side, null, null, null, physics, null, null, x];

test('EVO uses the fixed signed scale and crosses green, including on projected routes without a body axis', () => {
    const map = mapFor([row(0, 0, -2, -1), row(2, 100, 1, -1)]);
    const main = plot(), cursor = marker();
    const pos = map.render(main, null, 1, 200, cursor, words);
    assert.equal(pos.longitudinal, -.5);
    assert.equal(pos.lateral, -1);
    assert.equal(map.color(-4), map.color(-2));
    assert.equal(map.color(3), map.color(1));
    assert.notEqual(map.color(-.8), map.color(-.9));
    assert.equal(map.color(null), palette['chart-route']);
    const stops = main.gradients.flat();
    assert.ok(stops.some(([at, color]) => Math.abs(at - 2 / 3) < 1e-6 && color === map.color(0)));
    assert.ok(main.labels.includes('1,00 g влево'));
    assert.equal(map.pick(parseFloat(cursor.style.left), parseFloat(cursor.style.top)), 1);
    const tip = main.dots.find(d => d.radius === 3.5);
    assert.ok(tip.y < parseFloat(cursor.style.top), 'negative lateral load points left relative to travel');
});

test('EVO ribbon, label and G-force dots agree on the side felt by the driver', () => {
    for (const [side, label] of [[1, 'вправо'], [-1, 'влево']]) {
        // The close-up runs left to right. At the apex of a left turn, the outside is down.
        const apex = row(1, 20, -.5, side);
        apex[2] = 5 * side;
        const map = mapFor([row(0, 0, 0, 0), apex, row(2, 40, 0, 0)]);
        const main = plot(), cursor = marker(), rose = plot(200, 200);
        const pos = map.render(main, null, 1, 50, cursor, words);
        const tip = main.dots.find(d => d.radius === 3.5);
        assert.equal(Math.sign(tip.y - parseFloat(cursor.style.top)), side);
        assert.ok(main.labels.includes('1,00 g ' + label));
        map.rose(rose, pos.longitudinal, pos.lateral, null, 1, {longitudinal: -.5, lateral: -side});
        const [reference, current] = rose.dots.slice(-2);
        assert.equal(Math.sign(current.x - rose.width / 2), side);
        assert.equal(Math.sign(reference.x - rose.width / 2), -side);
    }
});

test('EVO clips to distance on the selected passage and never colours a physics gap', () => {
    const map = mapFor([row(0, 0, -.5, 1), row(4, 100, 1, 1, 0, 1), row(5, 100, .1, 1, 1), row(6, 125, .1, 1, 1)]);
    const main = plot();
    const pos = map.render(main, null, 3.5, 50, marker(), words);
    assert.equal(pos.longitudinal, null);
    assert.equal(main.gradients.length, 0);
    assert.equal(map.visiblePass().fromSeconds, 2.5);
    assert.equal(map.visiblePass().toSeconds, 4);
    assert.equal(map.render(main, null, 4.5, 50, marker(), words), null);
    assert.equal(map.visiblePass(), null);
    assert.equal(map.pick(240, 150), null);
});

test('EVO force history stays lap-local and the second dot requires both reference components', () => {
    const map = mapFor([], [[0, 0, .1, 0], [.2, 0, .1, .2], [.4, 1, -1, 0], [.5, 1, null, .3]]);
    const rose = plot(200, 200);
    map.rose(rose, -1, 0, null, .4, {longitudinal: -1, lateral: .5});
    assert.equal(rose.dots.filter(d => d.radius === 1.15).length, 3);
    const [reference, current] = rose.dots.slice(-2);
    assert.equal(reference.y, current.y);
    assert.ok(current.x < reference.x);
    assert.ok(current.y < 100);
    assert.equal(rose.lines.length, 3, 'two axes and a single trace segment before the gap');
    const next = plot(200, 200);
    map.setForces([], true);
    map.rose(next, 0, 0, null, 0, {longitudinal: 0, lateral: null});
    assert.equal(next.dots.filter(d => d.radius <= 5).length, 1);
    const overlap = plot(200, 200);
    map.rose(overlap, 0, 0, null, 0, {longitudinal: 0, lateral: 0});
    assert.deepEqual(overlap.dots.slice(-2).map(d => d.radius), [8, 5]);
});
