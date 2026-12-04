import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import test from 'node:test';
import vm from 'node:vm';

const script = readFileSync(new URL('../../main/resources/static/theme.js', import.meta.url), 'utf8');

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
