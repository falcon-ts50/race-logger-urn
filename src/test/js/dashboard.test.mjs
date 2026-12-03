import assert from 'node:assert/strict';
import fs from 'node:fs';
import test from 'node:test';
import vm from 'node:vm';

const script = fs.readFileSync(new URL('../../main/resources/static/dashboard.js', import.meta.url), 'utf8');
const html = fs.readFileSync(new URL('../../main/resources/static/index.html', import.meta.url), 'utf8');
const settle = () => new Promise(resolve => setImmediate(resolve));

function application(overrides = {}) {
    return {desktopMode: true, debugControls: false, shuttingDown: false,
        closeGraceSeconds: 10, startupTimeoutSeconds: 60, ...overrides};
}

function status(state = 'RECORDING', enabled = true, samples = 5) {
    const timing = {count: samples, meanNanos: 100, p50Nanos: 100, p95Nanos: 100};
    return {captureSupported: true, autoRecording: {enabled, message: `automatic ${enabled}`},
        recording: {state, message: state, recordingId: 'test-recording', samples,
            elapsedSeconds: 1, estimatedGaps: 0, unstableReads: 0, discontinuities: 0, latest: null,
            diagnostics: {timerMode: 'JAVA_PARK', requestedWaitNanos: 500000, capturedSamples: samples,
                queueDrops: 0, queueHighWater: 1, queueCapacity: 8192,
                readTiming: timing, writeTiming: timing, waitTiming: timing, sampleIntervalTiming: timing}}};
}

function page({honorAbort = true, protocol = 'http:', host = '127.0.0.1:8080'} = {}) {
    const elements = new Map(), requests = [], timers = new Map(), listeners = new Map();
    const sockets = [], downloads = [], blobs = new Map();
    let now = 10000, timerId = 0, closeCalls = 0;
    class Element {
        children = [];
        disabled = false;
        hidden = false;
        _text = '';
        get textContent() {return this._text;}
        set textContent(value) {this._text = String(value); this.children = [];}
        setAttribute(name, value) {this[name] = value;}
        append(...items) {this.children.push(...items);}
        replaceChildren(...items) {this.children = items; this._text = '';}
        click() {if (this.download) downloads.push({name: this.download, blob: blobs.get(this.href)});}
        remove() {}
    }
    class Socket {
        closeCalls = [];
        readyState = 0;
        constructor(url) {this.url = url; sockets.push(this);}
        open() {this.readyState = 1; this.onopen?.();}
        message(value) {this.onmessage?.({data: JSON.stringify(value)});}
        fail() {this.readyState = 3; this.onerror?.(); this.onclose?.({code: 1006});}
        close(code, reason) {this.closeCalls.push({code, reason}); this.readyState = 3; this.onclose?.({code});}
    }
    const el = id => {
        if (!elements.has(id)) elements.set(id, new Element());
        return elements.get(id);
    };
    const document = {getElementById: el, createElement: () => new Element(), body: new Element(),
        visibilityState: 'visible', addEventListener(name, callback) {listeners.set(name, callback);}};
    const context = vm.createContext({console, Blob, AbortController, WebSocket: Socket,
        Date: class extends Date {static now() {return now;}}, document, location: {protocol, host},
        window: {addEventListener(name, callback) {listeners.set(name, callback);}, close() {closeCalls++;}},
        URL: {createObjectURL(blob) {const url = 'blob:' + blobs.size; blobs.set(url, blob); return url;}, revokeObjectURL() {}},
        setTimeout(callback, delay = 0) {const id = ++timerId; timers.set(id, {at: now + delay, callback}); return id;},
        clearTimeout(id) {timers.delete(id);},
        fetch(url, options) {
            const entry = {url, ...options, taken: false, settled: false};
            requests.push(entry);
            return new Promise((resolve, reject) => {
                entry.resolve = value => {entry.settled = true; resolve(value);};
                entry.reject = error => {entry.settled = true; reject(error);};
                if (honorAbort) options.signal?.addEventListener('abort', () => entry.reject(new Error('Aborted')));
            });
        }});
    const take = (url, method = 'GET') => {
        const entry = requests.find(request => !request.taken && !request.settled && request.url === url && request.method === method);
        assert.ok(entry, `pending ${method} ${url}`);
        entry.taken = true;
        return entry;
    };
    const respond = async (entry, data, code = 200) => {
        entry.resolve({ok: code >= 200 && code < 300, status: code,
            json: async () => data, blob: async () => new Blob([JSON.stringify(data)], {type: 'application/json'})});
        await settle();
    };
    const advance = async milliseconds => {
        const target = now + milliseconds;
        let iterations = 0;
        while (true) {
            const next = [...timers.entries()].filter(([, timer]) => timer.at <= target)
                .sort((a, b) => a[1].at - b[1].at)[0];
            if (!next) break;
            assert.ok(iterations++ < 1000, 'timer loop is bounded');
            now = next[1].at;
            timers.delete(next[0]);
            next[1].callback();
            await settle();
        }
        now = target;
        await settle();
    };
    vm.runInContext(script, context);
    return {el, document, requests, sockets, downloads, listeners, take, respond, advance,
        get closeCalls() {return closeCalls;},
        event(name) {listeners.get(name)?.({persisted: true});},
        click(id) {assert.equal(el(id).disabled, false, `${id} is enabled`); return el(id).onclick();},
        async ready({app = application(), recording = status(), ids = []} = {}) {
            await respond(take('/api/application'), app);
            await respond(take('/api/status'), recording);
            await respond(take('/api/sessions'), ids);
            sockets[0].open();
            sockets[0].message(app);
        },
        async fresh(recording) {
            await advance(200);
            await respond(take('/api/status'), recording);
            const list = requests.find(request => !request.taken && !request.settled && request.url === '/api/sessions');
            if (list) {list.taken = true; await respond(list, []);}
        }};
}

test('normal UI hides and refuses manual controls until the server explicitly enables debug mode', async () => {
    assert.match(html, /id="debugControls"[^>]*hidden/);
    const p = page();
    await p.ready();
    assert.equal(p.el('debugControls').hidden, true);
    assert.equal(p.el('start').disabled, true);
    assert.equal(p.el('stop').disabled, true);
    await p.el('start').onclick();
    await p.el('stop').onclick();
    assert.equal(p.requests.filter(request => request.method === 'POST').length, 0);
    assert.equal(p.el('toggleAuto').textContent, 'Pause automatic recording');
    const pause = p.click('toggleAuto');
    const request = p.take('/api/recording/auto/false', 'POST');
    assert.equal(request.headers['X-Race-Logger'], '1');
    await p.respond(request, {enabled: false, message: 'Automation paused; recording continues'});
    await pause;
    assert.equal(p.el('state').textContent, 'RECORDING');
    assert.equal(p.el('toggleAuto').textContent, 'Enable automatic recording');
});

test('debug Stop ignores a pre-command status response and subsequent fresh polling still updates', async () => {
    const p = page();
    await p.ready({app: application({debugControls: true})});
    assert.equal(p.el('debugControls').hidden, false);
    await p.advance(200);
    const old = p.take('/api/status');
    const stop = p.click('stop');
    await p.respond(p.take('/api/recording/stop', 'POST'), {state: 'STOPPING', message: 'Stopping'});
    await stop;
    await p.respond(old, status('RECORDING', true));
    assert.equal(p.el('state').textContent, 'STOPPING');
    assert.equal(p.el('autoState').textContent, 'Automatic recording: PAUSED');
    await p.fresh(status('COMPLETED', false, 42));
    assert.equal(p.el('state').textContent, 'COMPLETED');
    assert.equal(p.el('samples').textContent, '42');
});

test('Enable ignores a stale polling error and pending commands cannot overlap', async () => {
    const p = page();
    await p.ready({app: application({debugControls: true}), recording: status('IDLE', false)});
    await p.advance(200);
    const old = p.take('/api/status');
    const enable = p.click('toggleAuto');
    await p.el('start').onclick();
    await p.el('toggleAuto').onclick();
    assert.equal(p.requests.filter(request => request.method === 'POST').length, 1);
    await p.respond(p.take('/api/recording/auto/true', 'POST'), {enabled: true, message: 'Enabled'});
    await enable;
    old.reject(new Error('Delayed GET failure')); await settle();
    assert.equal(p.el('state').textContent, 'IDLE');
    assert.equal(p.el('toggleAuto').textContent, 'Pause automatic recording');
    await p.fresh(status('RECORDING', true, 43));
    assert.equal(p.el('samples').textContent, '43');
});

test('presence stays open in the background, reconnects after drops, and closes only on pagehide', async () => {
    const p = page({protocol: 'https:', host: 'localhost:8443'});
    await p.ready();
    assert.equal(p.sockets[0].url, 'wss://localhost:8443/api/application/presence');
    p.document.visibilityState = 'hidden';
    p.event('visibilitychange');
    await p.advance(60_000);
    assert.equal(p.sockets[0].closeCalls.length, 0);
    assert.equal(p.sockets.length, 1);
    p.sockets[0].fail();
    await p.advance(499);
    assert.equal(p.sockets.length, 1);
    await p.advance(1);
    assert.equal(p.sockets.length, 2);
    p.sockets[1].fail();
    await p.advance(999);
    assert.equal(p.sockets.length, 2);
    await p.advance(1);
    assert.equal(p.sockets.length, 3);
    p.sockets[2].open();
    p.event('pagehide'); await settle();
    assert.equal(p.sockets[2].closeCalls.length, 1);
    await p.advance(10_000);
    assert.equal(p.sockets.length, 3);
    assert.equal(p.requests.filter(request => request.method === 'POST').length, 0);
    p.event('pageshow'); await settle();
    assert.equal(p.sockets.length, 4);
    p.event('pageshow'); await settle();
    assert.equal(p.sockets.length, 4, 'duplicate pageshow must not open another socket');
});

test('Exit waits for drain, ignores delayed status failures, and never claims files were saved or closes the browser', async () => {
    const p = page({honorAbort: false});
    await p.ready();
    await p.advance(200);
    const old = p.take('/api/status');
    const exit = p.click('exit');
    assert.equal(p.el('shutdownTitle').textContent, 'Requesting shutdown');
    await p.respond(p.take('/api/application/shutdown', 'POST'), application({shuttingDown: true}), 202);
    await exit;
    old.reject(new Error('Delayed status failure')); await settle();
    assert.equal(p.el('shutdownTitle').textContent, 'Finishing and closing');
    assert.equal(p.el('state').textContent, 'CLOSING');
    assert.equal(p.el('toggleAuto').disabled, true);
    assert.equal(p.el('exit').disabled, true);
    p.sockets[0].message(application({shuttingDown: false}));
    assert.equal(p.el('state').textContent, 'CLOSING');
    p.sockets[0].close(1001, 'Server closing');
    assert.equal(p.el('shutdownTitle').textContent, 'Connection closed');
    assert.match(p.el('shutdownMessage').textContent, /request was accepted/);
    assert.doesNotMatch(p.el('shutdownMessage').textContent, /saved successfully|application stopped/i);
    const requestsAfterClose = p.requests.length;
    await p.advance(10_000);
    assert.equal(p.requests.length, requestsAfterClose);
    assert.equal(p.sockets.length, 1);
    assert.equal(p.closeCalls, 0);
});

test('shutdown status from another tab invalidates an in-flight manual command and its later error', async () => {
    const p = page();
    await p.ready({app: application({debugControls: true})});
    const stop = p.click('stop');
    const request = p.take('/api/recording/stop', 'POST');
    p.sockets[0].message(application({debugControls: true, shuttingDown: true}));
    await p.respond(request, {}, 500);
    await stop;
    assert.equal(p.el('state').textContent, 'CLOSING');
    assert.equal(p.el('shutdownTitle').textContent, 'Finishing and closing');
    assert.equal(p.el('notice').textContent, '');
    await p.el('start').onclick();
    assert.equal(p.requests.filter(request => request.method === 'POST').length, 1);
});

test('an unconfirmed Exit can be retried without resuming capture controls', async () => {
    const p = page();
    await p.ready();
    const exit = p.click('exit');
    p.sockets[0].fail();
    p.take('/api/application/shutdown', 'POST').reject(new Error('Connection interrupted'));
    await exit;
    assert.equal(p.el('exit').disabled, false);
    assert.equal(p.el('exit').textContent, 'Retry exit');
    assert.equal(p.el('toggleAuto').disabled, true);
    const retry = p.click('exit');
    await p.respond(p.take('/api/application/shutdown', 'POST'), application({shuttingDown: true}), 202);
    await retry;
    assert.equal(p.el('shutdownTitle').textContent, 'Connection closed');
    assert.match(p.el('shutdownMessage').textContent, /request was accepted/);
});

test('Exit still notices the server connection closing if WebSocket presence is unavailable', async () => {
    const p = page();
    await p.ready();
    p.sockets[0].fail();
    const exit = p.click('exit');
    await p.respond(p.take('/api/application/shutdown', 'POST'), application({shuttingDown: true}), 202);
    await exit;
    await p.advance(500);
    await p.respond(p.take('/api/application'), application({shuttingDown: true}));
    assert.equal(p.el('shutdownTitle').textContent, 'Finishing and closing');
    await p.advance(500);
    p.take('/api/application').reject(new Error('Server closed')); await settle();
    assert.equal(p.el('shutdownTitle').textContent, 'Connection closed');
    assert.equal(p.sockets.length, 1, 'explicit Exit cancels reconnect');
});

test('saved diagnostics download on demand and a legacy 404 remains on the dashboard', async () => {
    const p = page();
    await p.ready({ids: ['legacy-session', 'saved-session']});
    assert.equal(p.requests.filter(request => request.url.endsWith('/diagnostics')).length, 0);
    const missing = p.el('sessions').children[0].children[1].onclick();
    await p.respond(p.take('/api/sessions/legacy-session/diagnostics'), {}, 404);
    await missing;
    assert.match(p.el('downloadsNotice').textContent, /no saved diagnostics JSON/);
    assert.equal(p.sockets[0].closeCalls.length, 0);
    assert.equal(p.downloads.length, 0);
    const saved = p.el('sessions').children[1].children[1].onclick();
    await p.respond(p.take('/api/sessions/saved-session/diagnostics'), {samples: 123});
    await saved;
    assert.equal(p.downloads[0].name, 'saved-session-diagnostics.json');
    assert.equal(await p.downloads[0].blob.text(), '{"samples":123}');
    assert.equal(p.requests.filter(request => request.method === 'HEAD').length, 0);
});

test('BFCache restoration reconnects and ignores a pre-pagehide response', async () => {
    const p = page({honorAbort: false});
    await p.ready();
    await p.advance(200);
    const old = p.take('/api/status');
    p.event('pagehide');
    p.event('pageshow'); await settle();
    await p.respond(old, status('COMPLETED', false, 999));
    assert.equal(p.el('samples').textContent, '5');
    assert.equal(p.sockets.length, 2);
    await p.respond(p.take('/api/application'), application());
    await p.fresh(status('RECORDING', true, 44));
    assert.equal(p.el('samples').textContent, '44');
});
