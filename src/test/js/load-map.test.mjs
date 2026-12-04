import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import test from 'node:test';
import {runInNewContext} from 'node:vm';

const source = readFileSync(new URL('../../main/resources/static/load-map.js', import.meta.url), 'utf8');
const createLoadMap = runInNewContext(source + '\ncreateLoadMap');

function surface(width = 200, height = 200) {
    const drawn = [];
    let path;
    const ctx = {
        beginPath() { path = []; },
        moveTo(x, y) { path.push(['move', x, y]); },
        lineTo(x, y) { path.push(['line', x, y]); },
        arc(x, y, radius) { path.push(['arc', x, y, radius]); },
        closePath() { path.push(['close']); },
        measureText(text) {return {width: text.length * 6};},
        fillText(text, x, y) {drawn.push({type: 'label', text, x, y});},
        fill() { drawn.push({type: 'fill', style: this.fillStyle, path}); },
        stroke() { drawn.push({type: 'stroke', style: this.strokeStyle, width: this.lineWidth, path}); }
    };
    return {ctx, width, height, drawn};
}

const dot = () => ({style: {setProperty(key, value) { this[key] = value; }}, setAttribute(key, value) { this[key] = value; }});
const bands = plot => plot.drawn.filter(mark => mark.type === 'fill' && mark.path.at(-1)[0] === 'close');
const hatches = plot => plot.drawn.filter(mark => mark.type === 'stroke' && mark.style === '#ac6413');

test('the ribbon grows only from the measured axis towards the same side as the G dot, even in reverse', () => {
    const map = createLoadMap();
    for (const travel of [1, -1]) {
        for (const load of [-1, .5]) {
            const plot = surface();
            const rows = [[0, 0, 0, .7, 0, load, 0, 1, 0], [1, 0, travel * 10, .7, 0, load, 0, 1, 0]];
            map.draw(plot, rows);
            const [shape] = bands(plot);
            assert.ok(shape);
            const [a, aEdge, bEdge, b] = shape.path;
            assert.equal(a[1], 100);
            assert.equal(b[1], 100);
            assert.equal(aEdge[1] - a[1], load * 15);
            assert.equal(bEdge[1] - b[1], load * 15);
            assert.equal(aEdge[2], a[2]);
            const marker = dot();
            const cursor = map.seek(.5, marker);
            assert.equal(marker.hidden, false);
            assert.match(marker.style.transform, /rotate\(0deg\)/);
            const rose = surface();
            map.rose(rose, cursor.longitudinal, cursor.lateral);
            const g = rose.drawn.at(-1);
            assert.equal(g.style, shape.style);
            assert.equal(Math.sign(g.path[0][1] - 100), Math.sign(load));
            assert.ok(g.path[0][2] > 100, 'accelerating pushes the dot towards the rear');
        }
    }
});

test('rotating body heading rotates the physical right edge, independent of direction of travel', () => {
    const map = createLoadMap(), p = surface();
    // Car points right on screen while the measured position is moving straight up.
    map.draw(p, [[0, 0, 0, -.6, 0, .5, -1, 0, 0], [1, 0, 10, -.6, 0, .5, -1, 0, 0]]);
    const [[, x, y], [, edgeX, edgeY]] = bands(p)[0].path;
    assert.equal(x, edgeX);
    assert.equal(edgeY - y, 7.5, 'right side of this car points towards screen-bottom');
    const marker = dot();
    map.seek(.5, marker);
    assert.match(marker.style.transform, /rotate\(90deg\)/);
    const rose = surface();
    map.rose(rose, -.6, .5);
    assert.equal(rose.drawn.at(-1).style, bands(p)[0].style);
    assert.ok(rose.drawn.at(-1).path[0][2] < 100, 'braking pushes the G dot forwards');
});

test('lateral sign reversal tapers to the measured line and widths never encode sideslip', () => {
    const map = createLoadMap();
    let shape;
    for (const slip of [null, 3, 8, 40]) {
        const plot = surface();
        map.draw(plot, [[0, 0, 0, 0, 0, -.5, 0, 1, slip], [1, 0, 10, 0, 0, .5, 0, 1, slip]]);
        const halves = bands(plot).map(mark => mark.path);
        assert.equal(halves.length, 2);
        assert.deepEqual(halves[0][2].slice(1), [100, 100]);
        assert.deepEqual(halves[1][0].slice(1), [100, 100]);
        if (shape) assert.deepEqual(halves, shape);
        shape = halves;
        assert.equal(hatches(plot).length > 0, slip >= 8);
    }
});

test('gaps hide the cursor and cannot create fictitious connecting ribbon, texture or seek targets', () => {
    const map = createLoadMap(), plot = surface(), marker = dot();
    map.draw(plot, [[0, 0, 0, 2, 0, 1, 0, 1, 10], [1, 0, 10, 2, 1, 1, 0, 1, 10]]);
    assert.equal(bands(plot).length, 0);
    assert.equal(hatches(plot).length, 0);
    assert.equal(map.pick(100, 100), null);
    map.seek(.5, marker);
    assert.equal(marker.hidden, true);
    map.seek(0, marker);
    assert.equal(marker.hidden, false);
    const origin = [parseFloat(marker.style.left), parseFloat(marker.style.top)];
    assert.equal(map.pick(...origin), 0);
    map.draw(null, []);
    map.seek(0, marker);
    assert.equal(marker.hidden, true);
    assert.equal(map.pick(...origin), null);
});

test('missing or interrupted physics leaves measured geometry, without inventing an attitude or G dot', () => {
    const map = createLoadMap();
    for (const [a, b] of [
        [[0, 0, 0, null, 0], [1, 0, 10, null, 0]],
        [[0, 0, 0, .5, 0, .5, 0, 1, 12, 0], [1, 0, 10, .5, 0, .5, 0, 1, 12, 1]]
    ]) {
        const plot = surface(), marker = dot();
        map.draw(plot, [a, b]);
        assert.equal(bands(plot).length, 0);
        assert.equal(hatches(plot).length, 0);
        assert.equal(map.pick(100, 100), .5);
        const reading = map.seek(.5, marker);
        assert.equal(marker.hidden, false);
        assert.equal(marker['data-heading'], 'false');
        const rose = surface();
        map.rose(rose, reading?.longitudinal, reading?.lateral);
        assert.equal(rose.drawn.filter(mark => mark.type === 'fill').length, 0);
    }
});

test('handedness, cursor and path picking share one projection; neutral and saturation preserve meaning', () => {
    const map = createLoadMap(), plot = surface();
    map.draw(plot, [[0, 0, 0, 0, 0], [1, 10, 0, 0, 0], [2, 10, 10, 0, 0], [3, 20, 10, 0, 0]]);
    const turn = (a, b, c) => (b[0] - a[0]) * (c[1] - b[1]) - (b[1] - a[1]) * (c[0] - b[0]);
    const points = [0, 1, 2, 3].map(time => {
        const marker = dot();
        map.seek(time, marker);
        const p = [parseFloat(marker.style.left), parseFloat(marker.style.top)];
        assert.equal(map.pick(...p), time);
        return p;
    });
    assert.ok(turn(...points.slice(0, 3)) > 0);
    assert.ok(turn(...points.slice(1, 4)) < 0);
    const pale = surface(), extreme = surface();
    map.rose(pale, .01, 0);
    map.rose(extreme, 3, 4);
    const [, x, y] = extreme.drawn.at(-1).path[0];
    assert.equal(Math.hypot(x - 100, y - 100), 84);
    assert.ok(Math.abs((y - 100) / (x - 100) - .75) < 1e-12);
    assert.equal(pale.drawn.at(-1).style, 'rgb(22,132,85)');
    assert.equal(extreme.drawn.at(-1).style, 'rgb(201,77,63)');
});

test('measured travel arrow separates from the vehicle nose in reverse and during body sideslip', () => {
    const map = createLoadMap(), marker = dot();
    // Nose points screen-right. Velocity points left in reverse and diagonally up during slip.
    const noseX = -1, noseZ = 0;
    const row = (time, side, vx, vz, segment = 0) => [time, time * 2, 0, 0, 0, side, noseX, noseZ, 12, segment, vx, vz];
    map.draw(surface(), [row(0, -.8, 4, 0), row(1, .4, -2, 2), row(2, null, 0, .3)]);
    map.seek(0, marker);
    assert.equal(marker['data-course'], 'true');
    assert.equal(Math.abs(parseFloat(marker.style['--course-angle'])), 180);
    assert.equal(marker['data-lateral'], 'left');
    map.seek(1, marker);
    assert.equal(marker['data-lateral'], 'right');
    assert.equal(parseFloat(marker.style['--course-angle']), -45);
    assert.equal(parseFloat(marker.style['--load-length']), 13);
    map.seek(2, marker);
    assert.equal(marker['data-course'], 'false', 'motion too slow to establish travel direction');
    assert.equal(marker['data-lateral'], 'none');
    map.draw(surface(), [row(0, 1, -2, 2), row(1, 1, -2, 2, 1)]);
    map.seek(.5, marker);
    assert.equal(marker['data-course'], 'false', 'never interpolate across a physics outage');
});

test('the map scale follows the actual world-to-screen distance and rose ring labels accept local decimals', () => {
    const map = createLoadMap(), plot = surface();
    map.draw(plot, [[0, 0, 0, 0, 0], [1, 100, 0, 0, 0]], 'Начало записи', 'м');
    assert.ok(plot.drawn.some(mark => mark.text === 'Начало записи'));
    const labelIndex = plot.drawn.findIndex(mark => mark.text?.endsWith(' м'));
    assert.ok(labelIndex > 0);
    const metres = parseFloat(plot.drawn[labelIndex].text);
    const [start, , end] = plot.drawn[labelIndex - 1].path;
    assert.ok(Math.abs((end[1] - start[1]) - metres * (200 - 64) / 100) < 1e-12);
    const rose = surface();
    map.rose(rose, null, null, {front: 'Вперёд', back: 'Назад', right: 'П', left: 'Л', half: '0,5'});
    assert.ok(rose.drawn.some(mark => mark.text === '0,5'));
    assert.ok(rose.drawn.some(mark => mark.text === '1'));
    assert.equal(rose.drawn.some(mark => mark.type === 'fill'), false);
});
