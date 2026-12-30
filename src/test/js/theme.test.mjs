import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import test from 'node:test';
import vm from 'node:vm';

const script = readFileSync(new URL('../../main/resources/static/theme.js', import.meta.url), 'utf8');

test('both themes use green for throttle and red for braking independently of the load scale', () => {
    const css = readFileSync(new URL('../../main/resources/static/dashboard.css', import.meta.url), 'utf8');
    for (const selector of [':root', ':root[data-theme="dark"]']) {
        const rules = css.split(selector + ' {')[1].split('}')[0];
        const colour = name => {
            const value = rules.match(new RegExp('--' + name + ':\\s*#([0-9a-f]{6});', 'i'));
            assert.ok(value, selector + ' needs its own ' + name + ' colour');
            return Array.from(Buffer.from(value[1], 'hex'));
        };
        const gas = colour('gas'), brake = colour('brake');
        assert.ok(gas[1] > Math.max(gas[0], gas[2]));
        assert.ok(brake[0] > Math.max(brake[1], brake[2]));
    }
});

function page(saved, dark = false, blocked = false) {
    const root = {dataset: {}};
    const choices = ['auto', 'light', 'dark'].map(value => ({value, checked: value === 'auto'}));
    const controls = new EventTarget();
    controls.querySelectorAll = () => choices;
    const document = Object.assign(new EventTarget(), {documentElement: root, getElementById: () => controls});
    const system = Object.assign(new EventTarget(), {matches: dark});
    const window = Object.assign(new EventTarget(), {
        matchMedia: () => system,
        localStorage: {
            getItem() { if (blocked) throw Error('Storage blocked'); return saved; },
            setItem(key, value) { if (blocked) throw Error('Storage blocked'); saved = value; }
        }
    });
    let paints = 0;
    window.addEventListener('race-theme-change', () => paints++);
    vm.runInNewContext(script, {window, document, Event});
    return {
        root, get selection() { return choices.filter(radio => radio.checked).map(radio => radio.value); },
        get paints() { return paints; }, get saved() { return saved; },
        ready() { document.dispatchEvent(new Event('DOMContentLoaded')); },
        os(dark) { system.matches = dark; system.dispatchEvent(new Event('change')); },
        choose(value) { controls.value = value; controls.dispatchEvent(new Event('change')); },
        storage(key, newValue) { window.dispatchEvent(Object.assign(new Event('storage'), {key, newValue})); }
    };
}

test('saved scheme is applied before the controls load, and auto follows subsequent system changes', () => {
    const p = page('dark');
    assert.equal(p.root.dataset.theme, 'dark');
    p.ready();
    assert.deepEqual(p.selection, ['dark']);
    p.os(true);
    p.os(false);
    assert.equal(p.paints, 1, 'an explicit dark theme ignores system changes');
    p.choose('auto');
    assert.equal(p.saved, 'auto');
    assert.equal(p.root.dataset.theme, 'light');
    p.os(true);
    assert.equal(p.root.dataset.theme, 'dark');
    assert.equal(p.paints, 3);
});

test('unrecognized preferences follow the OS, and selections synchronize across tabs', () => {
    const p = page('unsupported', true);
    p.ready();
    assert.deepEqual(p.selection, ['auto']);
    assert.equal(p.root.dataset.theme, 'dark');
    p.storage('race-logger.language', 'ru');
    assert.equal(p.paints, 1);
    p.storage('race-logger.theme', 'light');
    assert.equal(p.root.dataset.theme, 'light');
    assert.deepEqual(p.selection, ['light']);
    p.storage(null, null);
    assert.equal(p.root.dataset.theme, 'dark');
    assert.deepEqual(p.selection, ['auto']);
});

test('blocked storage still allows first paint and explicit choices for the current tab', () => {
    const p = page(null, true, true);
    p.ready();
    assert.equal(p.root.dataset.theme, 'dark');
    p.choose('light');
    assert.equal(p.root.dataset.theme, 'light');
    assert.deepEqual(p.selection, ['light']);
});
