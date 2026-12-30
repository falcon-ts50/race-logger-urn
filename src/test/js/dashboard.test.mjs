import assert from 'node:assert/strict';
import fs from 'node:fs';
import test from 'node:test';
import vm from 'node:vm';

const html = fs.readFileSync(new URL('../../main/resources/static/index.html', import.meta.url), 'utf8');
const script = Array.from(html.matchAll(/<script src="\/([^"]+)" defer><\/script>/g), ([, file]) =>
    fs.readFileSync(new URL('../../main/resources/static/' + file, import.meta.url), 'utf8')).join('\n');
const settle = () => new Promise(resolve => setImmediate(resolve));

function application(overrides = {}) {
    return {desktopMode: true, debugControls: false, shuttingDown: false,
        closeGraceSeconds: 10, startupTimeoutSeconds: 60, ...overrides};
}

function status(state = 'RECORDING', enabled = true, samples = 5) {
    const timing = {count: samples, meanNanos: 100, p50Nanos: 100, p95Nanos: 100};
    return {captureSupported: true, recordingLimitSeconds: 3600, timeLimitReached: false,
        autoRecording: {enabled, message: `automatic ${enabled}`},
        recording: {state, message: state, recordingId: 'test-recording', samples,
            elapsedSeconds: 1, estimatedGaps: 0, unstableReads: 0, discontinuities: 0, latest: null,
            diagnostics: {timerMode: 'JAVA_PARK', requestedWaitNanos: 500000, capturedSamples: samples,
                queueDrops: 0, queueHighWater: 1, queueCapacity: 8192,
                readTiming: timing, writeTiming: timing, waitTiming: timing, sampleIntervalTiming: timing}}};
}

function descriptor(id, overrides = {}) {
    return {id, fileName: '2026-12-03_001_Monte-Carlo_Audi.csv',
        diagnosticsFileName: '2026-12-03_001_Monte-Carlo_Audi.json',
        createdAt: '2026-12-03T14:00:00Z', recordingDate: '2026-12-03', sequence: 1,
        metadata: {track: 'Monte Carlo', car: 'Audi', trackOrigin: 'MANUAL', carOrigin: 'MANUAL'},
        legacy: false, ...overrides};
}

function page({honorAbort = true, protocol = 'http:', host = '127.0.0.1:8080',
    languages = ['en'], storage = new Map()} = {}) {
    const elements = new Map(), requests = [], timers = new Map(), listeners = new Map();
    const sockets = [], downloads = [], blobs = new Map();
    let now = 10000, timerId = 0, closeCalls = 0;
    class Element {
        children = [];
        style = {setProperty(name, value) {this[name] = value;}, removeProperty(name) {delete this[name];}};
        disabled = false;
        hidden = false;
        open = false;
        showModal() {this.open = true;}
        close() {this.open = false;}
        value = '';
        _text = '';
        drawCommands = [];
        get textContent() {return this._text;}
        set textContent(value) {this._text = String(value); this.children = [];}
        setAttribute(name, value) {this[name] = value;}
        getBoundingClientRect() {return {left: 0, top: 0, width: 400, height: 160};}
        getContext() {
            const commands = this.drawCommands;
            return {setTransform() {}, beginPath() {}, clearRect() {}, closePath() {}, measureText: label => ({width: 6 * label.length}),
                moveTo: (x, y) => this.drawCommands.push(['moveTo', x, y]),
                lineTo: (x, y) => this.drawCommands.push(['lineTo', x, y]),
                save() {}, restore() {}, setLineDash() {}, drawImage() {}, createLinearGradient() { return {addColorStop() {}}; }, translate() {}, rotate() {}, scale() {}, roundRect() {}, fillRect() {}, strokeRect() {},
                stroke() {commands.push(['stroke', this.strokeStyle]);}, arc() {}, fill() {}, fillText: (label, x, y) => this.drawCommands.push(['fillText', label, x, y])};
        }
        setPointerCapture(id) {this.capturedPointer = id;}
        hasPointerCapture(id) {return this.capturedPointer === id;}
        append(...items) {for (const item of items) if (typeof item === 'object') item.parent = this; this.children.push(...items);}
        focus() {document.activeElement = this;}
        replaceChildren(...items) {this.children = items; this._text = '';}
        click() {if (this.download) downloads.push({name: this.download, blob: blobs.get(this.href)});}
        remove() {if (this.parent) this.parent.children = this.parent.children.filter(child => child !== this);}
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
    function addEventListener(name, callback) {
        if (!listeners.has(name)) listeners.set(name, []);
        listeners.get(name).push(callback);
    }
    function dispatchEvent(event) {
        for (const listener of listeners.get(event.type) || []) listener(event);
    }
    const localStorage = {getItem: key => storage.get(key) ?? null, setItem: (key, value) => storage.set(key, value), removeItem: key => storage.delete(key)};
    // Include the static labels and dynamically appended options in locale.js queries.
    for (const [, id, caption] of html.matchAll(/<span id="([^"]+)" data-ui>([^<]*)<\/span>/g)) {
        el(id).setAttribute('data-ui', '');
        el(id).textContent = caption;
    }
    const document = {getElementById: el, createElement: () => new Element(), body: new Element(),
        documentElement: new Element(), visibilityState: 'visible', addEventListener,
        querySelectorAll(selector) {
            const nodes = new Set(elements.values());
            for (const node of nodes) {
                for (const child of node.children) if (child instanceof Element) nodes.add(child);
            }
            return [...nodes].filter(node => selector.slice(1, -1) in node);
        }};
    const context = vm.createContext({console, Blob, AbortController, Event, navigator: {languages}, WebSocket: Socket,
        getComputedStyle: element => ({getPropertyValue: () => element['data-theme'] === 'dark' ? '#cdefdb' : '#394e42'}),
        ResizeObserver: class {observe() {} disconnect() {}},
        Date: class extends Date {static now() {return now;}}, document, location: {protocol, host},
        window: {addEventListener, dispatchEvent, localStorage, close() {closeCalls++;}},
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
    const respond = async (entry, data, code = 200, headers = {}) => {
        const headerValues = new Map(Object.entries(headers).map(([name, value]) => [name.toLowerCase(), value]));
        entry.resolve({ok: code >= 200 && code < 300, status: code,
            headers: {get: name => headerValues.get(name.toLowerCase()) ?? null},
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
        event(name) {dispatchEvent({type: name, persisted: true});},
        selectLanguage(language) {
            const selector = el('interfaceLanguage');
            selector.value = language;
            selector.onchange({target: selector});
        },
        click(id) {assert.equal(el(id).disabled, false, `${id} is enabled`); return el(id).onclick();},
        openLabels() {el('recordingNames').open = true; el('recordingNames').ontoggle();},
        submitLabels() {assert.equal(el('applyLabels').disabled, false); return el('labelsForm').onsubmit({preventDefault() {}});},
        history(recordings, code = 200, warnings = []) {
            return respond(take('/api/analysis/history'), {recordings, warnings}, code);
        },
        async ready({app = application(), recording = status(), ids = [], recordings = ids.map(id => descriptor(id))} = {}) {
            await respond(take('/api/version'), {version: '0.1.2'});
            await respond(take('/api/application'), app);
            await respond(take('/api/status'), recording);
            if (['STARTING', 'RECORDING', 'STOPPING'].includes(recording.recording.state)) {
                await respond(take('/api/library/sessions'), {recordings: recordings.map(recording => ({recording})), warnings: []});
            }
            sockets[0].open();
            sockets[0].message(app);
        },
        async fresh(recording) {
            await advance(200);
            await respond(take('/api/status'), recording);
            const list = requests.find(request => !request.taken && !request.settled && request.url === '/api/library/sessions');
            if (list) {list.taken = true; await respond(list, {recordings: [], warnings: []});}
        }};
}

test('upper-right version badge reflects the packaged app version and does not poll repeatedly', async () => {
    assert.match(html, /id="appVersion" class="app-version" hidden/);
    const p = page();
    await p.ready();
    assert.equal(p.el('appVersion').textContent, 'v0.1.2');
    assert.equal(p.el('appVersion').hidden, false);
    assert.equal(p.requests.filter(request => request.url === '/api/version').length, 1);
    p.event('pageshow');
    assert.equal(p.requests.filter(request => request.url === '/api/version').length, 1);
});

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

test('one-hour notice counts down from recorder time, including EVO pauses, and warns in the last five minutes', async () => {
    const p = page({languages: ['ru']});
    await p.ready({recording: status('IDLE')});
    assert.equal(p.el('recordingLimit').hidden, false);
    assert.match(p.el('limitTitle').textContent, /1 час.*пауз/);
    assert.match(p.el('limitHelp').textContent, /«Включить автозапись».*новом файле/);
    assert.equal(p.el('limitCountdown').hidden, true);
    const live = status();
    live.recording.elapsedSeconds = 3299.95;
    await p.fresh(live);
    assert.equal(p.el('limitCountdown').hidden, false);
    assert.equal(p.el('limitTime').textContent, '5:01');
    assert.equal(p.el('recordingLimit')['data-warning'], 'false');
    live.recording.elapsedSeconds = 3300;
    live.recording.message = 'EVO paused: same recording, waiting for LIVE';
    await p.fresh(live);
    assert.equal(p.el('limitTime').textContent, '5:00');
    assert.equal(p.el('recordingLimit')['data-warning'], 'true');
    assert.match(p.el('limitTitle').textContent, /5 минут/);
    p.selectLanguage('en');
    assert.match(p.el('limitTitle').textContent, /5 minutes/);
    live.recording.elapsedSeconds = 3599.8;
    await p.fresh(live);
    assert.equal(p.el('limitTime').textContent, '0:01');
    assert.equal(p.el('resumeAfterLimit').hidden, true);
    assert.equal(p.el('resumeAfterLimit').disabled, true);
    assert.equal(p.requests.some(request => request.method === 'POST'), false);
});

test('time limit offers one explicit retry and clears the notice while waiting with the old result', async () => {
    const p = page();
    const saved = status('COMPLETED', false);
    saved.timeLimitReached = true;
    saved.recording.elapsedSeconds = 3600.01;
    await p.ready({recording: saved});
    assert.equal(p.el('recordingLimit').hidden, false);
    assert.equal(p.el('limitCountdown').hidden, true);
    assert.match(p.el('limitTitle').textContent, /stopped and was saved/);
    p.selectLanguage('ru');
    assert.match(p.el('limitTitle').textContent, /остановлена и сохранена/);
    assert.match(p.el('limitHelp').textContent, /новый файл/);
    assert.equal(p.el('resumeAfterLimit').hidden, false);
    assert.equal(p.requests.some(request => request.method === 'POST'), false);
    const resume = p.click('resumeAfterLimit');
    assert.equal(p.el('toggleAuto').disabled, true);
    assert.equal(p.el('resumeAfterLimit').disabled, true);
    await p.el('resumeAfterLimit').onclick();
    assert.equal(p.requests.filter(request => request.method === 'POST').length, 1);
    await p.respond(p.take('/api/recording/auto/true', 'POST'), {enabled: true, message: 'Waiting for simulator telemetry'});
    await resume;
    assert.equal(p.el('recordingLimit').hidden, true);
    await p.fresh({...saved, autoRecording: {enabled: true, message: 'Waiting for simulator telemetry'}});
    assert.equal(p.el('resumeAfterLimit').disabled, true);
    assert.equal(p.el('recordingLimit').hidden, true);
    await p.fresh(status());
    assert.equal(p.el('limitTime').textContent, '59:59');
    assert.equal(p.el('recordingLimit')['data-warning'], 'false');
});

test('the hourly dialog appears once per saved recording and resumes only on explicit request', async () => {
    assert.match(html, /<dialog id="recordingAlert"[^>]*role="alertdialog"/);
    const p = page();
    const saved = {...status('COMPLETED', false), timeLimitReached: true};
    await p.ready({recording: saved});
    const dialog = p.el('recordingAlert');
    assert.equal(dialog.open, true);
    assert.equal(p.el('alertResume').hidden, false);
    const title = p.el('recordingAlertTitle').textContent;
    assert.match(title, /1-hour/i);
    p.selectLanguage('ru');
    assert.match(p.el('recordingAlertTitle').textContent, /1 час/);
    assert.match(p.el('recordingAlertHelp').textContent, /автозапис|новый файл|новом файле/i);
    p.click('dismissRecordingAlert');
    await p.fresh(saved);
    assert.equal(dialog.open, false, 'polling must not reopen an acknowledged alert');
    assert.equal(p.el('resumeAfterLimit').disabled, false);

    await p.fresh(status());
    await p.fresh({...saved, recording: {...saved.recording, recordingId: 'second-hour'}});
    assert.equal(dialog.open, true);
    assert.equal(p.requests.some(request => request.method === 'POST'), false);
    const resume = p.click('alertResume');
    assert.equal(p.el('alertResume').disabled, true);
    assert.equal(p.el('resumeAfterLimit').disabled, true);
    await p.respond(p.take('/api/recording/auto/true', 'POST'), {enabled: true, message: 'Waiting for simulator telemetry'});
    await resume;
    assert.equal(dialog.open, false);
    assert.equal(p.requests.filter(request => request.method === 'POST').length, 1);
});

test('hung status polls expire and prompt a restart without claiming the last recording was saved', async () => {
    const p = page({languages: ['ru']});
    const live = status();
    live.recording.elapsedSeconds = 3599.8;
    await p.ready({recording: live});
    await p.advance(200);
    const hung = p.take('/api/status');
    await p.advance(4999);
    assert.equal(hung.signal.aborted, false);
    await p.advance(1);
    assert.equal(hung.signal.aborted, true);
    const dialog = p.el('recordingAlert'), hint = p.el('restartHint');
    assert.equal(dialog.open, false, 'allow a transient outage to recover');
    await p.advance(9000);
    assert.equal(dialog.open, false, 'wait for sustained loss of status');
    await p.advance(2000);
    assert.equal(dialog.open, true);
    assert.equal(p.el('alertResume').hidden, true);
    assert.equal(hint.hidden, false);
    assert.match(hint.textContent, /RaceLogger\.exe/);
    const help = p.el('recordingAlertHelp');
    assert.match(help.textContent, /RaceLogger\.exe/);
    assert.match(help.textContent, /[а-я]/i);
    assert.doesNotMatch(p.el('recordingAlertTitle').textContent + help.textContent, /сохранена/i);
    p.selectLanguage('en');
    assert.match(help.textContent, /RaceLogger\.exe/);
    assert.doesNotMatch(p.el('recordingAlertTitle').textContent + help.textContent, /[а-я]|was saved/i);
    p.click('dismissRecordingAlert');
    await p.advance(11_000);
    assert.equal(dialog.open, false);
    assert.equal(hint.hidden, false);
    await p.fresh(status('IDLE'));
    assert.equal(hint.hidden, true);
    await p.advance(16_000);
    assert.equal(dialog.open, true, 'a new outage should trigger its own warning');
    await p.fresh(status('IDLE'));
    assert.equal(hint.hidden, true);
    assert.equal(dialog.open, false);
    assert.equal(p.requests.some(request => request.method === 'POST'), false);
});

test('a brief status outage and a lost presence socket alone do not request a restart', async () => {
    const p = page();
    await p.ready();
    await p.advance(200);
    p.take('/api/status').reject(new Error('Brief status outage'));
    await settle();
    assert.equal(p.el('recordingAlert').open, false);
    await p.fresh(status());
    p.sockets[0].fail();
    for (let i = 0; i < 55; i++) await p.fresh(status());
    assert.equal(p.el('recordingAlert').open, false);
    assert.equal(p.el('restartHint').hidden, true);
});

test('time limit distinguishes failed retries, ordinary stops, failed saves and unsupported capture', async () => {
    const p = page();
    const saved = {...status('COMPLETED', false), timeLimitReached: true};
    await p.ready({recording: saved});
    const fromDialog = p.click('alertResume');
    await p.respond(p.take('/api/recording/auto/true', 'POST'), {}, 409);
    await fromDialog;
    assert.match(p.el('alertResumeError').textContent, /Try again/);
    assert.equal(p.el('recordingAlert').open, true);
    assert.equal(p.el('alertResume').disabled, false);
    p.click('dismissRecordingAlert');
    const retry = p.click('resumeAfterLimit');
    await p.respond(p.take('/api/recording/auto/true', 'POST'), {}, 409);
    await retry;
    assert.match(p.el('limitError').textContent, /Try again/);
    assert.equal(p.el('resumeAfterLimit').disabled, false);
    for (const data of [status('STOPPING', false), status('COMPLETED', false), status('FAILED', false),
        {...saved, captureSupported: false}]) {
        data.recording.elapsedSeconds = 3600;
        await p.fresh(data);
        assert.equal(p.el('recordingLimit').hidden, true);
        assert.equal(p.el('recordingAlert').open, false);
        assert.equal(p.el('resumeAfterLimit').disabled, true);
        assert.equal(p.el('limitError').textContent, '');
    }
});

test('normal UI finalizes a recording without stopping the server or racing auto-restart', async () => {
    const p = page(); // Debug controls are intentionally off.
    await p.ready();
    assert.equal(p.el('debugControls').hidden, true);
    assert.equal(p.el('finishRecording').hidden, false);
    assert.equal(p.el('finishRecording').disabled, false);
    assert.equal(p.el('finishHelp').hidden, false);
    await p.advance(200);
    const old = p.take('/api/status');
    const finish = p.click('finishRecording');
    const request = p.take('/api/recordings/test-recording/finish', 'POST');
    assert.equal(request.headers['X-Race-Logger'], '1');
    assert.equal(p.el('finishRecording').disabled, true, 'do not submit twice');
    await p.respond(request, {state: 'STOPPING', message: 'Stopping'});
    await finish;
    assert.equal(p.el('toggleAuto').disabled, true);
    await p.el('toggleAuto').onclick();
    assert.equal(p.requests.filter(x => x.url.includes('/auto/')).length, 0);
    await p.respond(old, status('RECORDING', true));
    assert.equal(p.el('state').textContent, 'STOPPING', 'old response must not reopen the file');
    assert.equal(p.el('toggleAuto').textContent, 'Enable automatic recording');
    await p.fresh(status('COMPLETED', false, 42));
    assert.equal(p.el('finishRecording').hidden, true);
    assert.equal(p.el('toggleAuto').disabled, false);
    assert.equal(p.el('state').textContent, 'COMPLETED');
    assert.equal(p.closeCalls, 0, 'the server remains running');
    assert.equal(p.requests.filter(x => x.url.includes('/shutdown')).length, 0);
});

test('stale finish cannot pause automation or target the replacement recording', async () => {
    const p = page();
    await p.ready();
    const finish = p.click('finishRecording');
    await p.respond(p.take('/api/recordings/test-recording/finish', 'POST'), {}, 409);
    await finish;
    assert.match(p.el('notice').textContent, /changed/);
    assert.equal(p.el('toggleAuto').textContent, 'Pause automatic recording');
    const next = status();
    next.recording.recordingId = 'next-session';
    await p.fresh(next);
    const second = p.click('finishRecording');
    await p.respond(p.take('/api/recordings/next-session/finish', 'POST'), {state: 'STOPPING', message: 'Stopping'});
    await second;
    assert.equal(p.el('toggleAuto').disabled, true);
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

test('Exit displays a terminal state only after the server finishes, including when the socket closes first', async () => {
    const p = page({honorAbort: false});
    await p.ready();
    await p.advance(200);
    const old = p.take('/api/status');
    const exit = p.click('exit');
    const result = p.take('/api/application/shutdown?wait=true', 'POST');
    assert.equal(p.el('shutdownTitle').textContent, 'Requesting shutdown');
    p.sockets[0].message(application({shuttingDown: true}));
    old.reject(new Error('Delayed status failure')); await settle();
    p.sockets[0].close(1001, 'Server closing');
    assert.equal(p.el('state').textContent, 'CLOSING');
    assert.equal(p.el('exit').disabled, true);
    await p.respond(result, application({shuttingDown: true, shutdownResult: 'FINISHED'}));
    await exit;
    assert.equal(p.el('state').textContent, 'CLOSED');
    assert.equal(p.el('shutdownTitle').textContent, 'Shutdown complete');
    assert.equal(p.el('shutdownMessage').textContent, 'You can close this tab.');
    assert.equal(p.el('toggleAuto').disabled, true);
    const requestsAfterClose = p.requests.length;
    await p.advance(16_000);
    assert.equal(p.el('recordingAlert').open, false);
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
    p.take('/api/application/shutdown?wait=true', 'POST').reject(new Error('Connection interrupted'));
    await exit;
    assert.equal(p.el('state').textContent, 'UNCONFIRMED');
    assert.equal(p.el('exit').disabled, false);
    assert.equal(p.el('exit').textContent, 'Retry exit');
    assert.equal(p.el('toggleAuto').disabled, true);
    const retry = p.click('exit');
    await p.respond(p.take('/api/application/shutdown?wait=true', 'POST'), application({
        shuttingDown: true, shutdownResult: 'FINISHED'}));
    await retry;
    assert.equal(p.el('state').textContent, 'CLOSED');
    assert.equal(p.sockets.length, 1, 'explicit Exit cancels reconnect');
});

test('the final confirmation switches languages while the server is offline', async () => {
    const p = page({languages: ['ru-RU']});
    await p.ready();
    const exit = p.click('exit');
    p.sockets[0].fail();
    await p.respond(p.take('/api/application/shutdown?wait=true', 'POST'),
        application({shuttingDown: true, shutdownResult: 'FINISHED'}));
    await exit;
    assert.equal(p.el('shutdownTitle').textContent, 'Работа завершена');
    assert.equal(p.el('shutdownMessage').textContent, 'Теперь можно закрыть вкладку.');
    const count = p.requests.length;
    p.selectLanguage('en');
    assert.equal(p.el('state').textContent, 'CLOSED');
    assert.equal(p.el('shutdownMessage').textContent, 'You can close this tab.');
    p.selectLanguage('ru');
    assert.equal(p.el('state').textContent, 'ЗАВЕРШЕНО');
    assert.equal(p.requests.length, count);
});

test('other tabs can receive HTTP completion even when the final socket message is lost', async () => {
    const p = page();
    await p.ready();
    p.sockets[0].message(application({shuttingDown: true}));
    const result = p.take('/api/application?wait=true');
    p.sockets[0].fail();
    assert.equal(p.el('state').textContent, 'CLOSING');
    await p.respond(result, application({shuttingDown: true, shutdownResult: 'RECORDING_FAILED'}));
    assert.equal(p.el('shutdownTitle').textContent, 'Recording ended with an error');
    assert.match(p.el('shutdownMessage').textContent, /Check the application log/);
    assert.equal(p.el('state').textContent, 'CLOSED');
});

test('late network errors and stale shutdown notices cannot overwrite a terminal WebSocket result', async () => {
    const p = page();
    await p.ready();
    const exit = p.click('exit');
    p.sockets[0].message(application({shuttingDown: true, shutdownResult: 'FINISHED'}));
    p.sockets[0].message(application({shuttingDown: true}));
    p.sockets[0].fail();
    p.take('/api/application/shutdown?wait=true', 'POST').reject(new Error('Server closed'));
    await exit;
    assert.equal(p.el('state').textContent, 'CLOSED');
    assert.equal(p.el('shutdownMessage').textContent, 'You can close this tab.');
});

test('failed recorder cleanup never produces a safe-to-close confirmation', async () => {
    const p = page();
    await p.ready();
    const exit = p.click('exit');
    await p.respond(p.take('/api/application/shutdown?wait=true', 'POST'),
        application({shuttingDown: true, shutdownResult: 'CLEANUP_FAILED'}));
    await exit;
    assert.equal(p.el('state').textContent, 'ERROR');
    assert.equal(p.el('shutdownTitle').textContent, 'Shutdown failed');
    assert.doesNotMatch(p.el('shutdownMessage').textContent, /You can close/);
});

test('saved diagnostics download on demand and a legacy 404 remains on the dashboard', async () => {
    const p = page();
    await p.ready({ids: ['legacy-session', 'saved-session']});
    assert.equal(p.requests.filter(request => request.url.endsWith('/diagnostics')).length, 0);
    const missing = historyFiles(historyRows(p)[0]).json.onclick();
    await p.respond(p.take('/api/sessions/legacy-session/diagnostics'), {}, 404);
    await missing;
    assert.match(p.el('downloadsNotice').textContent, /no saved diagnostics JSON/);
    assert.equal(p.sockets[0].closeCalls.length, 0);
    assert.equal(p.downloads.length, 0);
    const saved = historyFiles(historyRows(p)[1]).json.onclick();
    await p.respond(p.take('/api/sessions/saved-session/diagnostics'), {samples: 123});
    await saved;
    assert.equal(p.downloads[0].name, descriptor('saved-session').diagnosticsFileName);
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

test('history shows readable file names in server order and retains UUID export routes', async () => {
    const newest = descriptor('5f1a6ab8-1200-4b54-a70e-9af7eb2bb347', {
        fileName: '2026-12-03_012_Col-de-Turini_Ауди.csv', sequence: 12,
        metadata: {track: 'Col de Turini', car: 'Ауди quattro'}});
    const legacy = descriptor('4f1a6ab8-1200-4b54-a70e-9af7eb2bb347', {
        fileName: '4f1a6ab8-1200-4b54-a70e-9af7eb2bb347.csv', legacy: true});
    const p = page();
    await p.ready({recordings: [newest, legacy]});
    const rows = historyRows(p);
    assert.equal(historyFiles(rows[0]).csv.title, newest.fileName);
    assert.equal(historyFiles(rows[1]).csv.title, legacy.fileName + ' — Legacy recording');
    assert.equal(historyFiles(rows[0]).csv.href, '/api/sessions/' + newest.id + '/export');
    assert.equal(rows[0].children[1].children[0].textContent, 'Col de Turini');
    assert.equal(rows[0].children[2].textContent, 'Ауди quattro');
    assert.equal(rows[0].onclick, undefined, 'capturing still allows downloads but prevents analysis');
    assert.equal(p.requests.some(request => request.url === '/api/sessions'), false);
});

test('history keeps simulator tyre labels with the matching car only', async () => {
    const p = page();
    await p.ready({recordings: [
        descriptor('a', {metadata: {car: 'A', tyres: {front: 'Pilot', rear: 'Sport'}}}),
        descriptor('b', {metadata: {car: 'B', tyres: {name: 'Gravel'}}}),
        descriptor('c')
    ]});
    const rows = historyRows(p);
    assert.match(rows[0].title, /front Pilot .*rear Sport/);
    assert.match(rows[1].title, /Tyres · Gravel/);
    assert.doesNotMatch(rows[2].title, /Tyres/);
});

test('diagnostics prefer a Unicode RFC 5987 response name over the descriptor fallback', async () => {
    const p = page();
    await p.ready({recordings: [descriptor('named-recording')]});
    const fileName = '2026-12-03_012_Снежный перевал_Ауди+quattro.json';
    const download = historyFiles(historyRows(p)[0]).json.onclick();
    await p.respond(p.take('/api/sessions/named-recording/diagnostics'), {samples: 123}, 200,
        {'content-disposition': `attachment; filename="ascii-fallback.json"; filename*=UTF-8''${encodeURIComponent(fileName)}`});
    await download;
    assert.equal(p.downloads[0].name, fileName);
});

test('latest diagnostics use the response name even before their descriptor appears in history', async () => {
    const p = page();
    await p.ready({recording: status('COMPLETED', false), recordings: []});
    p.click('downloadDiagnostics');
    await p.respond(p.take('/api/sessions/test-recording/diagnostics'), {samples: 456}, 200,
        {'Content-Disposition': 'attachment; filename="2026-12-03_013_Monte Carlo_Audi.json"'});
    assert.equal(p.downloads[0].name, '2026-12-03_013_Monte Carlo_Audi.json');
});

test('labels are loaded only on demand and Apply sends Unicode JSON without changing current capture or old files', async () => {
    const p = page();
    const existing = descriptor('existing-recording');
    await p.ready({recordings: [existing]});
    assert.equal(p.requests.some(request => request.url === '/api/recording/labels'), false);
    p.openLabels();
    assert.equal(p.el('applyLabels').disabled, true);
    await p.respond(p.take('/api/recording/labels'), {track: '', car: 'Audi'});
    p.el('trackLabel').value = '  Снежный перевал  ';
    p.el('trackLabel').oninput();
    p.el('carLabel').value = '  アウディ  ';
    p.el('carLabel').oninput();
    assert.equal(p.requests.filter(request => request.method === 'POST').length, 0, 'typing does not save');
    const apply = p.submitLabels();
    const request = p.take('/api/recording/labels', 'POST');
    assert.equal(request.headers['Content-Type'], 'application/json');
    assert.equal(request.headers['X-Race-Logger'], '1');
    assert.deepEqual(JSON.parse(request.body), {track: '  Снежный перевал  ', car: '  アウディ  '});
    await p.respond(request, {track: 'Снежный перевал', car: 'アウディ'});
    await apply;
    assert.equal(p.el('trackLabel').value, 'Снежный перевал');
    assert.equal(p.el('carLabel').value, 'アウディ');
    assert.equal(p.el('state').textContent, 'RECORDING');
    assert.equal(p.el('autoState').textContent, 'Automatic recording: ON');
    assert.equal(historyFiles(historyRows(p)[0]).csv.title, existing.fileName);
    assert.match(p.el('labelsNotice').textContent, /future recordings/);
    p.el('trackLabel').value = '';
    p.el('carLabel').value = '';
    const clear = p.submitLabels();
    const cleared = p.take('/api/recording/labels', 'POST');
    assert.deepEqual(JSON.parse(cleared.body), {track: '', car: ''});
    await p.respond(cleared, {track: '', car: ''});
    await clear;
    assert.equal(p.el('state').textContent, 'RECORDING');
});

test('driver nickname loads, validates, saves and clears without stale tabs overwriting it', async () => {
    assert.match(html, /id="nicknameLabel"[^>]+maxlength="32"[^>]+placeholder="Use game nickname"/);
    const p = page({languages: ['ru']});
    await p.ready();
    p.openLabels();
    const nickname = p.el('nicknameLabel');
    assert.equal(nickname.disabled, true);
    await p.respond(p.take('/api/recording/labels'), {nickname: 'Алекс', track: '', car: 'GT3'});
    assert.equal(nickname.disabled, false);
    assert.equal(nickname.value, 'Алекс');
    nickname.value = '🏁'.repeat(16) + '!';
    nickname.oninput();
    await p.submitLabels();
    assert.match(p.el('labelsNotice').textContent, /Ник пилота.*32/);
    assert.equal(p.requests.some(request => request.method === 'POST'), false);

    nickname.value = '  Пилот 27  ';
    nickname.oninput();
    const apply = p.submitLabels();
    const request = p.take('/api/recording/labels', 'POST');
    assert.deepEqual(JSON.parse(request.body), {nickname: '  Пилот 27  ', track: '', car: 'GT3'});
    assert.equal(nickname.disabled, true);
    await p.respond(request, {nickname: 'Пилот 27', track: '', car: 'GT3'});
    await apply;
    assert.equal(nickname.value, 'Пилот 27');

    p.el('trackLabel').value = 'Imola';
    p.el('trackLabel').oninput();
    const changeTrack = p.submitLabels();
    const trackRequest = p.take('/api/recording/labels', 'POST');
    assert.deepEqual(JSON.parse(trackRequest.body), {track: 'Imola', car: 'GT3'});
    await p.respond(trackRequest, {nickname: 'Другой ник', track: 'Imola', car: 'GT3'});
    await changeTrack;
    assert.equal(nickname.value, 'Другой ник');

    nickname.value = '';
    nickname.oninput();
    const clear = p.submitLabels();
    const clearRequest = p.take('/api/recording/labels', 'POST');
    assert.deepEqual(JSON.parse(clearRequest.body), {nickname: '', track: 'Imola', car: 'GT3'});
    await p.respond(clearRequest, {nickname: '', track: 'Imola', car: 'GT3'});
    await clear;
    assert.equal(nickname.value, '');
    assert.equal(nickname.disabled, false);
});

test('a late labels GET cannot overwrite edited fields and reopening preserves an unsaved draft', async () => {
    const p = page();
    await p.ready();
    p.openLabels();
    const old = p.take('/api/recording/labels');
    p.el('trackLabel').value = 'My draft track';
    p.el('trackLabel').oninput();
    await p.respond(old, {track: 'Server track', car: 'Server car'});
    assert.equal(p.el('trackLabel').value, 'My draft track');
    assert.equal(p.el('carLabel').value, 'Server car');
    assert.equal(p.el('applyLabels').disabled, false);
    p.el('recordingNames').open = false;
    p.el('recordingNames').ontoggle();
    p.openLabels();
    assert.equal(p.requests.filter(request => request.url === '/api/recording/labels').length, 1);
    assert.equal(p.el('trackLabel').value, 'My draft track');
});

test('label length checks and server validation preserve the draft and never toggle automatic recording', async () => {
    const p = page();
    await p.ready();
    p.openLabels();
    await p.respond(p.take('/api/recording/labels'), {track: '', car: ''});
    p.el('trackLabel').value = 'x'.repeat(129);
    await p.submitLabels();
    assert.match(p.el('labelsNotice').textContent, /128/);
    assert.equal(p.requests.filter(request => request.method === 'POST').length, 0);
    p.el('trackLabel').value = 'Invalid\u0001name';
    const apply = p.submitLabels();
    await p.respond(p.take('/api/recording/labels', 'POST'), {}, 400);
    await apply;
    assert.match(p.el('labelsNotice').textContent, /printable/);
    assert.equal(p.el('trackLabel').value, 'Invalid\u0001name');
    assert.equal(p.el('applyLabels').disabled, false);
    assert.equal(p.el('autoState').textContent, 'Automatic recording: ON');
});

for (const fails of [false, true]) {
    test(`a late labels GET ${fails ? 'error' : 'success'} cannot undo Exit`, async () => {
        const p = page({honorAbort: false});
        await p.ready();
        p.openLabels();
        const labels = p.take('/api/recording/labels');
        const notice = p.el('labelsNotice').textContent;
        const exit = p.click('exit');
        await p.respond(p.take('/api/application/shutdown?wait=true', 'POST'), application({shuttingDown: true}), 202);
        await exit;
        await p.respond(labels, {track: 'Late track', car: 'Late car'}, fails ? 500 : 200);
        assert.equal(p.el('trackLabel').value, '');
        assert.equal(p.el('labelsNotice').textContent, notice);
        assert.equal(p.el('applyLabels').disabled, true);
        assert.equal(p.el('state').textContent, 'CLOSING');
    });

    test(`a late labels POST ${fails ? 'error' : 'success'} cannot undo shutdown from another tab`, async () => {
        const p = page();
        await p.ready();
        p.openLabels();
        await p.respond(p.take('/api/recording/labels'), {track: '', car: ''});
        p.el('trackLabel').value = '  Pending name  ';
        p.el('trackLabel').oninput();
        const apply = p.submitLabels();
        const labels = p.take('/api/recording/labels', 'POST');
        p.sockets[0].message(application({shuttingDown: true}));
        await p.respond(labels, {track: 'Pending name', car: ''}, fails ? 400 : 200);
        await apply;
        assert.equal(p.el('trackLabel').value, '  Pending name  ');
        assert.equal(p.el('labelsNotice').textContent, '');
        assert.equal(p.el('applyLabels').disabled, true);
        assert.equal(p.el('state').textContent, 'CLOSING');
    });
}

test('labels loading can be retried after failure and recovers when restored from BFCache', async () => {
    const p = page({honorAbort: false});
    await p.ready();
    p.openLabels();
    await p.respond(p.take('/api/recording/labels'), {}, 500);
    assert.equal(p.el('retryLabels').hidden, false);
    assert.equal(p.el('applyLabels').disabled, true);
    const retry = p.click('retryLabels');
    const old = p.take('/api/recording/labels');
    p.event('pagehide');
    p.event('pageshow');
    await p.respond(old, {track: 'Stale track', car: 'Stale car'});
    await retry;
    assert.equal(p.el('trackLabel').value, '');
    await p.respond(p.take('/api/recording/labels'), {track: 'Fresh track', car: 'Fresh car'});
    assert.equal(p.el('trackLabel').value, 'Fresh track');
    assert.equal(p.el('applyLabels').disabled, false);
    assert.equal(p.el('retryLabels').hidden, true);
});

const historyRows = p => p.el('analysisHistoryTable').children.flatMap(body => body.children).filter(row => row['data-key']);
const historyRow = (p, key) => historyRows(p).find(row => row['data-key'] === key);
const historyFiles = row => {
    const files = row.children[5].children;
    const [, csv, json] = files[files.length - 1].children;
    return {csv, json, share: files.length === 3 ? files[0] : null, remove: files.at(-2)};
};
const activeKey = p => historyRows(p).find(row => row['data-current'] === 'true')?.['data-key'];
const choose = (p, key) => historyRow(p, key).onclick();

const analysisData = {
    durationSeconds: 4,
    samples: [[0, 0, 0, 0, 0], [2, 40, 1, 0, 0], [3, 0, 0, 1, 1], [4, 8, 0, 0, 1]],
    trajectory: [[0, 0, 0, null, 0], [2, 0, 12, .4, 0], [3, 10, 30, -.8, 1], [4, 10, 32, 0, 1]]
};

test('library opens copied UUIDs through their own sources and shows unavailable diagnostics explicitly', async () => {
    const p = page();
    await p.ready({recording: status('IDLE')});
    await p.history([]);
    const refresh = p.click('refreshLibrary');
    const first = {...descriptor('copied'), source: 'source-a', directory: 'C:/First', analysisAvailable: true, diagnosticsAvailable: true};
    const second = {...first, source: 'source-b', directory: 'C:/Second', analysisAvailable: false, diagnosticsAvailable: false};
    await p.history([second, first], 200, ['One directory unavailable']);
    await refresh;
    const rows = historyRows(p);
    assert.equal(rows.length, 2);
    assert.equal(historyFiles(rows[1]).share.href, '/api/library/source-a/sessions/copied/share');
    assert.equal(historyFiles(rows[1]).csv.href, '/api/library/source-a/sessions/copied/export');
    assert.equal(historyFiles(rows[0]).csv.href, '/api/library/source-b/sessions/copied/export');
    assert.equal(historyFiles(rows[0]).json.disabled, true);
    assert.equal(rows[0].onclick, undefined);
    assert.equal(rows[0].children[4].textContent, 'Analysis unavailable');
    assert.match(p.el('libraryWarnings').textContent, /unavailable/);
    await p.respond(p.take('/api/sessions/copied/analysis?source=source-a'), analysisData);
    assert.equal(activeKey(p), 'source-a/copied');
    assert.equal(rows[1].children[1].children[1].textContent, 'First');
    assert.equal(rows[0].children[1].children[1].textContent, 'Second');
    assert.equal(p.requests.filter(r => r.url === '/api/library/sessions').length, 0);
    assert.equal(p.requests.filter(r => r.url === '/api/sessions/copied/analysis?source=source-b').length, 0);
});

test('historical EVO segments use neutral group title and translated inference hint', async () => {
    const p = page();
    await p.ready({recording: status('IDLE')});
    const rows = [
        descriptor('segment2', {source: 'local', sessionGroupId: 'original-uuid', segmentIndex: 2,
            segmentCount: 2, startedAt: '2026-12-09T18:01:00Z'}),
        descriptor('segment1', {source: 'local', sessionGroupId: 'original-uuid', segmentIndex: 1,
            segmentCount: 2, startedAt: '2026-12-09T18:00:00Z'})
    ];
    await p.history(rows);
    const groups = () => p.el('analysisHistoryTable').children
        .flatMap(body => body.children).filter(row => row.className === 'history-session-group');
    assert.equal(groups().length, 1);
    assert.equal(groups()[0].children[0].textContent, 'Recording group · 2 segments');
    assert.match(groups()[0].title, /game session ID was not recorded/);
    p.selectLanguage('ru');
    assert.equal(groups().length, 1);
    assert.equal(groups()[0].children[0].textContent, 'Группа записей · 2 фрагмента');
    assert.match(groups()[0].title, /Идентификатор игровой сессии не записан/);
});

test('EVO warnings follow the selected run and its language, including older files without metrics', async () => {
    const p = page();
    await p.ready({recording: status('IDLE')});
    const quality = {queueDrops: 3, zeroPhysics: {sustainedRuns: 1, longestStartNanos: 1250000000, longestDurationNanos: 750000000}};
    await p.history([{...descriptor('a'), source: 'writer', quality}, {...descriptor('b'), source: 'writer'}]);
    await p.respond(p.take('/api/sessions/a/analysis?source=writer'), analysisData);
    const warning = p.el('analysisQuality');
    assert.equal(warning.hidden, false);
    assert.match(warning.textContent, /1[.]25 s.*0[.]75 s.*lost: 3/);
    p.selectLanguage('ru');
    assert.match(warning.textContent, /нули.*1,25.*0,75.*кадров: 3/);
    choose(p, 'writer/b');
    await p.respond(p.take('/api/sessions/b/analysis?source=writer'), analysisData);
    assert.equal(warning.hidden, true);
    assert.equal(warning.textContent, '');
});

test('recording warning distinguishes queue loss from short zero sequences', async () => {
    const p = page();
    const data = status();
    data.recording.diagnostics.zeroPhysics = {frames: 2, sustainedRuns: 0};
    data.recording.diagnostics.queueDrops = 7;
    await p.ready({recording: data});
    assert.equal(p.el('captureQuality').textContent, 'CSV queue overflow. Samples lost: 7.');
    await p.fresh(status());
    assert.equal(p.el('captureQuality').hidden, true);
});

test('history groups local days and keeps focus, language and the visited cursor for source-qualified rows', async () => {
    const p = page({honorAbort: false});
    await p.ready({recording: status('IDLE')});
    const make = (source, startedAt, extra) => ({id: 'same', fileName: 'race.csv', source, startedAt,
        track: '<Mountain>', car: 'Xsara', durationSeconds: 4, ...extra});
    const latest = make('a', '2026-12-04T15:30:30Z', {hasTrajectory: true});
    const older = make('b', '2026-12-03T15:30:30Z', {hasTrajectory: false});
    await p.history([latest, older]);
    await p.respond(p.take('/api/sessions/same/analysis?source=a'), analysisData);
    assert.equal(p.el('analysisHistoryTable').children.length, 2);
    assert.equal(p.el('analysisHistoryCount').textContent, '2 recordings');
    assert.equal(p.el('analysisTitle').textContent, '<Mountain> · Xsara');
    assert.match(p.el('analysisCurrent').textContent, /^Xsara · \d{2}:\d{2}:\d{2}$/);
    assert.equal(historyRow(p, 'a/same').children[1].children[0].textContent, '<Mountain>');
    assert.equal(historyRow(p, 'b/same').children[4].textContent, 'Rally · speed & pedals');
    const first = historyRow(p, 'a/same').children[0].children[0];
    const second = historyRow(p, 'b/same').children[0].children[0];
    first.onkeydown({key: 'ArrowDown', preventDefault() {}});
    assert.equal(p.document.activeElement, second);
    assert.equal(activeKey(p), 'a/same');
    timeAt(p, 1.75);
    choose(p, 'b/same');
    const pending = p.take('/api/sessions/same/analysis?source=b');
    assert.equal(p.el('analysisContent').hidden, false);
    assert.equal(p.el('analysisClock').textContent, '0:01.75');
    assert.equal(activeKey(p), 'a/same');
    assert.equal(historyRow(p, 'b/same')['aria-busy'], 'true');
    choose(p, 'a/same');
    assert.equal(pending.signal.aborted, true);
    await p.respond(pending, {...analysisData, trajectory: []});
    assert.equal(p.el('analysisClock').textContent, '0:01.75');
    choose(p, 'b/same');
    await p.respond(p.take('/api/sessions/same/analysis?source=b'), {...analysisData, trajectory: []});
    assert.equal(activeKey(p), 'b/same');
    timeAt(p, 3.25);
    choose(p, 'a/same');
    await p.respond(p.take('/api/sessions/same/analysis?source=a'), analysisData);
    assert.equal(p.el('analysisTime').value, '1.75');
    choose(p, 'b/same');
    await p.respond(p.take('/api/sessions/same/analysis?source=b'), {...analysisData, trajectory: []});
    assert.equal(p.el('analysisTime').value, '3.25');
    const requests = p.requests.length;
    p.selectLanguage('ru');
    assert.equal(p.requests.length, requests);
    assert.equal(p.el('analysisHistoryCount').textContent, '2 записи');
    assert.equal(historyRow(p, 'a/same').children[4].textContent, 'Rally · с траекторией');
    assert.equal(p.document.activeElement, historyRow(p, 'b/same').children[0].children[0]);
    assert.equal(p.el('analysisClock').textContent, '0:03,25');
    choose(p, 'b/same');
    assert.equal(p.requests.length, requests, 'selecting the currently displayed recording is free');
    const refresh = p.click('refreshLibrary');
    await p.history([latest, older]);
    await refresh;
    assert.equal(p.requests.filter(r => r.url.endsWith('/analysis?source=b')).length, 3);
    assert.equal(activeKey(p), 'b/same');
    assert.equal(p.el('analysisTime').value, '3.25');
});

test('an unreadable first recording leaves its siblings selectable; subsequent failures retain the displayed run', async () => {
    const p = page();
    await p.ready({recording: status('IDLE')});
    const entries = [descriptor('bad'), descriptor('good', {fileName: 'legacy.csv'})];
    await p.history(entries);
    await p.respond(p.take('/api/sessions/bad/analysis'), {}, 500);
    assert.equal(activeKey(p), undefined);
    assert.equal(p.el('analysisTitle').textContent, 'Session analysis');
    assert.equal(p.el('analysisCurrent').hidden, true);
    assert.equal(p.el('analysisHistory').hidden, false);
    assert.equal(p.el('analysisRetry').hidden, false);
    assert.equal(historyRow(p, 'good').children[4].textContent, '—');
    choose(p, 'good');
    await p.respond(p.take('/api/sessions/good/analysis'), analysisData);
    assert.equal(p.el('analysisTitle').textContent, entries[1].fileName);
    assert.equal(p.el('analysisCurrent').hidden, true);
    timeAt(p, 3);
    const label = p.el('analysisCurrent').textContent;
    choose(p, 'bad');
    await p.respond(p.take('/api/sessions/bad/analysis'), {}, 500);
    assert.equal(activeKey(p), 'good');
    assert.equal(p.el('analysisClock').textContent, '0:03.00');
    assert.equal(p.el('analysisCurrent').textContent, label);
    assert.equal(p.el('analysisContent').hidden, false);
    const retry = p.click('analysisRetry');
    await p.respond(p.take('/api/sessions/bad/analysis'), {...analysisData, trajectory: []});
    await retry;
    assert.equal(activeKey(p), 'bad');
    assert.equal(historyRow(p, 'bad').children[4].textContent, 'Rally · speed & pedals');
});

test('folder selection sends only a read-library path and late success cannot reopen shutdown UI', async () => {
    const p = page();
    await p.ready({recording: status('IDLE')});
    await p.history([]);
    p.el('folderPath').value = 'C:/Архив заезда/recordings';
    const opening = p.el('folderForm').onsubmit({preventDefault() {}});
    const post = p.take('/api/library/folders', 'POST');
    assert.deepEqual(JSON.parse(post.body), {path: 'C:/Архив заезда/recordings'});
    assert.equal(post.headers['X-Race-Logger'], '1');
    assert.equal(p.el('openFolder').disabled, true);
    p.sockets[0].message(application({shuttingDown: true}));
    await p.respond(post, {source: 'archive', directory: 'C:/Архив заезда/recordings'});
    await opening;
    assert.equal(p.el('analysisPanel').hidden, true);
    assert.equal(p.el('openFolder').disabled, true);
    assert.equal(p.requests.filter(r => r.method === 'POST').length, 1);
});

test('capture blocks folder selection and a library failure does not mark the recorder offline', async () => {
    const p = page();
    await p.respond(p.take('/api/application'), application());
    await p.respond(p.take('/api/status'), status());
    assert.equal(p.el('openFolder').disabled, true);
    await p.el('folderForm').onsubmit({preventDefault() {}});
    assert.equal(p.requests.filter(r => r.method === 'POST').length, 0);
    await p.respond(p.take('/api/library/sessions'), {}, 500);
    await p.advance(2200);
    await p.respond(p.take('/api/status'), status());
    assert.equal(p.requests.filter(r => r.url === '/api/library/sessions').length, 1);
    assert.equal(p.el('state').textContent, 'RECORDING');
    assert.match(p.el('libraryNotice').textContent, /Could not refresh/);
});

test('completed history opens newest once; time controls both charts without bridging a reset', async () => {
    const p = page();
    await p.ready({recording: status('IDLE')});
    const [latest, older] = [descriptor('latest'), descriptor('older')];
    await p.history([latest, older]);
    await p.respond(p.take('/api/sessions/latest/analysis'), analysisData);
    assert.equal(activeKey(p), 'latest');
    assert.equal(p.el('analysisContent').hidden, false);
    const slider = p.el('analysisTime');
    slider.value = '1';
    slider.oninput();
    assert.equal(p.el('analysisSpeed').textContent, '20.0');
    assert.equal(p.el('analysisGas').textContent, '50');
    assert.equal(p.el('trajectoryCursor').hidden, false);
    slider.value = '2.5';
    slider.oninput();
    assert.equal(p.el('analysisClock').textContent, '0:02.50');
    assert.equal(p.el('analysisSpeed').textContent, '—');
    assert.equal(p.el('gasCursor').hidden, true);
    assert.equal(p.el('trajectoryCursor').hidden, true);
    await p.fresh(status('IDLE'));
    assert.equal(p.requests.filter(r => r.url === '/api/analysis/history').length, 1);
    assert.equal(p.requests.filter(r => r.url.endsWith('/analysis')).length, 1);
    choose(p, 'older');
    await p.respond(p.take('/api/sessions/older/analysis'), {...analysisData, trajectory: []});
    assert.equal(p.el('trajectoryNotice').hidden, false);
    assert.match(p.el('trajectoryNotice').textContent, /No position data/);
    assert.equal(p.el('analysisContent').hidden, false);
    assert.equal(p.el('analysisSpeed').textContent, '0.0');
    assert.equal(p.el('trajectoryCursor').hidden, true);
});

test('cockpit starts at the first shared instant, scrubs all instruments, and blanks gaps', async () => {
    const p = page();
    await p.ready({recording: status('IDLE')});
    await p.history([{...descriptor('fresh'), directory: 'C:/runs/archive'}]);
    const samples = [[.01, 24, .4, 0, 0, -.5], [1.01, 44, .6, 0, 0, .5]];
    const instruments = [
        [.03, 1, .2, -.1, 4, [28, 30, null, 31], [293.15, null, 295.15, 296.15]],
        [.53, 1, .4, -.3, 12, [30, 32, null, 33], [295.15, null, 297.15, 298.15]],
        [1, 2, -.2, null, null, null, null]
    ];
    await p.respond(p.take('/api/sessions/fresh/analysis'), {durationSeconds: 1.01, samples, instruments, trajectory: []});
    assert.equal(historyRows(p)[0].children[1].children[0].textContent, descriptor('fresh').fileName);
    assert.equal(p.el('analysisSpeed').textContent, '24.4');
    assert.equal(p.el('analysisLong').textContent, '0.20');
    assert.equal(p.el('analysisLat').textContent, '0.10');
    assert.equal(p.el('latDirection').textContent, 'Leftward');
    assert.equal(p.el('pressure-fl').textContent, '28.0');
    assert.equal(p.el('bar-fl').style['--fill'], '0%');
    assert.equal(p.el('gasCursor').hidden, false);
    assert.equal(p.el('pressure-rl').textContent, '—');
    assert.equal(p.el('temp-fl').textContent, '20.0');
    assert.equal(p.el('temp-fr').textContent, '—');
    assert.ok(parseFloat(p.el('wheel-fl').style.transform.slice(7)) < 0);
    const slider = p.el('analysisTime');
    slider.value = '.28';
    slider.oninput();
    assert.equal(p.el('analysisSlip').textContent, '8.0');
    assert.equal(p.el('slipReading')['data-slip'], 'true');
    assert.equal(p.el('pressure-fl').textContent, '29.0');
    assert.equal(p.el('temp-fr').textContent, '—');
    slider.value = '.8';
    slider.oninput();
    assert.equal(p.el('analysisSpeed').textContent, '39.8');
    assert.equal(p.el('analysisLat').textContent, '—');
    assert.equal(p.el('analysisSlip').textContent, '—');
    assert.equal(p.el('slipReading')['data-slip'], 'false');
    assert.equal(p.el('pressure-fl').textContent, '—');
    assert.equal(p.el('temp-rr').textContent, '—');
});

test('fixed map scale and distance steps preserve handedness and share the instrument time cursor', async () => {
    const p = page();
    await p.ready({recording: status('IDLE')});
    await p.history([descriptor('turns')]);
    // Synthetic Rally X/Z route: +X -> +Z is right; +Z -> +X is left.
    // Convention established by the driver's first right / second left calibration.
    const trajectory = [[0, 0, 0, 0, 0], [1, 10, 0, 0, 0], [2, 10, 10, 0, 0], [3, 20, 10, 0, 0]];
    await p.respond(p.take('/api/sessions/turns/analysis'), {...analysisData, durationSeconds: 3, trajectory});
    assert.deepEqual(p.el('trajectoryOverview').drawCommands.filter(c => c[0] === 'fillText')
        .slice(0, 2).map(c => c[1]), ['First position', 'Last position']);
    const cursor = p.el('trajectoryCursor'), slider = p.el('analysisTime');
    const local = p.el('trajectoryPlot');
    await p.click('mapWidth50');
    assert.equal(p.el('mapWidth50')['aria-pressed'], 'true');
    assert.equal(p.el('mapWidth100')['aria-pressed'], 'false');
    assert.equal(slider.value, '0');
    const firstPosition = [parseFloat(cursor.style.left), parseFloat(cursor.style.top)];
    const {width, height} = local.getBoundingClientRect();
    assert.deepEqual(firstPosition, [width / 2, height / 2]);
    const scale = width / 50;
    const vertices = trajectory.map(row => [width / 2 - row[1] * scale, height / 2 - row[2] * scale]);
    assert.ok(local.drawCommands.some((cmd, i, commands) => cmd[0] === 'moveTo' && vertices.every(([x, y], step) =>
        commands[i + step]?.[1] === x && commands[i + step]?.[2] === y)),
        'fixed view draws the right then left turn with the preserved Rally projection');
    for (const row of trajectory) {
        slider.value = String(row[0]);
        slider.oninput();
        assert.equal(cursor.hidden, false);
        assert.deepEqual([parseFloat(cursor.style.left), parseFloat(cursor.style.top)], firstPosition);
    }
    assert.equal(p.el('distanceForward').disabled, true);
    const distance = p.el('analysisDistance');
    distance.value = '10';
    distance.oninput();
    assert.equal(slider.value, '1');
    await p.click('distanceForward');
    assert.equal(slider.value, '1.5');
    assert.equal(p.el('analysisSpeed').textContent, '30.0');
    distance.onkeydown({key: 'ArrowLeft', shiftKey: true, preventDefault() {}});
    assert.equal(slider.value, '0');
    assert.equal(p.el('distanceBack').disabled, true);
});

test('capture cancels an in-flight analysis and a late response cannot restore it', async () => {
    const p = page({honorAbort: false});
    await p.ready({recording: status('COMPLETED')});
    await p.history([descriptor('old')]);
    const old = p.take('/api/sessions/old/analysis');
    await p.fresh(status('STARTING'));
    assert.equal(old.signal.aborted, true);
    for (const state of ['RECORDING', 'STOPPING']) await p.fresh(status(state));
    await p.respond(old, analysisData);
    assert.equal(p.el('analysisPanel').hidden, true);
    assert.equal(p.el('analysisContent').hidden, true);
    assert.equal(p.requests.filter(r => r.url === '/api/analysis/history').length, 1);
    await p.fresh(status('COMPLETED'));
    await p.history([descriptor('new'), descriptor('old')]);
    await p.respond(p.take('/api/sessions/new/analysis'), analysisData);
    assert.equal(activeKey(p), 'new');
    assert.equal(p.el('analysisContent').hidden, false);
});

test('detail loads are bounded, reused within a time block, and canceled across jumps, sources and capture', async () => {
    const p = page({honorAbort: false});
    await p.ready({recording: status('IDLE')});
    const sources = ['writer', 'archive'].map(source => ({...descriptor('same'), source}));
    await p.history(sources);
    const measured = s => [s, 0, 2 * s, 0, 0, 0, 0, 1, 0, 0, 0, 2, 2 * s];
    const trajectory = [0, 5, 10, 15, 20, 25, 30].map(measured);
    const data = {...analysisData, durationSeconds: 30, trajectory};
    await p.respond(p.take('/api/sessions/same/analysis?source=writer'), data);
    const detail = (source, seconds) => '/api/sessions/same/analysis/trajectory?source=' + source + '&time=' + seconds;
    const scrub = seconds => {
        p.el('analysisTime').value = String(seconds);
        p.el('analysisTime').oninput();
    };
    await p.advance(145);
    const first = p.take(detail('writer', 0));
    await p.respond(first, {trajectory, fromSeconds: 0, toSeconds: 10});
    scrub(5);
    await p.click('mapWidth200');
    await p.advance(150);
    assert.equal(p.requests.filter(r => r.url.includes('/analysis/trajectory?')).length, 1);
    scrub(12);
    scrub(22);
    await p.advance(145);
    assert.equal(p.requests.some(r => r.url === detail('writer', 12)), false, 'rapid scrubbing avoids intermediate IO');
    const delayed = p.take(detail('writer', 22));
    choose(p, 'archive/same');
    assert.equal(delayed.signal.aborted, true);
    await p.respond(p.take('/api/sessions/same/analysis?source=archive'), data);
    await p.respond(delayed, {trajectory: [], fromSeconds: 20, toSeconds: 30});
    assert.equal(p.el('analysisTime').value, '0');
    await p.advance(145);
    const pending = p.take(detail('archive', 0));
    await p.fresh(status('RECORDING'));
    assert.equal(pending.signal.aborted, true);
    await p.respond(pending, {trajectory, fromSeconds: 0, toSeconds: 10});
    assert.equal(p.el('analysisContent').hidden, true);
    assert.equal(p.el('trajectoryOverview').width, 0);
});

test('native detail recovers a short segment missing from the overview and preserves true gaps', async () => {
    const p = page();
    await p.ready({recording: status('IDLE')});
    await p.history([descriptor('cuts')]);
    const row = (t, segment, distance) => [t, t, 0, 0, segment, 0, 1, 0, 0, 0, 1, 0, distance];
    const overview = [row(10, 0, 0), row(15, 3, 1)];
    await p.respond(p.take('/api/sessions/cuts/analysis'), {durationSeconds: 40,
        samples: [[0, 10, 0, 0, 0], [40, 10, 0, 0, 0]], trajectory: overview});
    const scrub = t => {
        p.el('analysisTime').value = String(t);
        p.el('analysisTime').oninput();
    };
    scrub(12.5);
    assert.equal(p.el('trajectoryCursor').hidden, true);
    await p.advance(150);
    const request = p.take('/api/sessions/cuts/analysis/trajectory?time=12.5');
    await p.respond(request, {fromSeconds: 10, toSeconds: 20,
        trajectory: [overview[0], row(12, 2, 0), row(13, 2, 1), overview[1]]});
    assert.equal(p.el('trajectoryNotice').hidden, true);
    assert.equal(p.el('trajectoryCursor').hidden, false);
    assert.equal(p.el('analysisDistance').value, '0.5');
    scrub(14);
    assert.equal(p.el('trajectoryNotice').hidden, false);
    assert.equal(p.el('trajectoryCursor').hidden, true);
    scrub(39);
    await p.advance(200);
    assert.equal(p.requests.filter(r => r.url.includes('/analysis/trajectory?')).length, 1);
});

// 10 m/s on the X axis: a 50 m map covers exactly five seconds around an interior cursor.
const straightPass = {
    durationSeconds: 50,
    samples: [[0, 10, 0, 0, 0, 0], [50, 10, 0, 0, 0, 0]],
    trajectory: Array.from({length: 51}, (_, t) => [t, 10 * t, 0, 0, 0, 0, 1, 0, 0, 0, 10, 0, 10 * t])
};
test('gear follows discrete shifts, backward seeks and gaps', async () => {
    const p = page();
    await p.ready({recording: status('IDLE')});
    await p.history([descriptor('latest')]);
    await p.respond(p.take('/api/sessions/latest/analysis'), {...analysisData,
        gearChanges: [[0, 0], [.5, 1], [1, 2], [1.5, 4], [3, -1], [4, 99]]});
    for (const [seconds, expected] of [[0, 'R'], [.5, 'N'], [1, '1'], [1.49, '1'], [1.5, '3'],
        [2.5, '—'], [3, '—'], [4, '—'], [.75, 'N']]) {
        timeAt(p, seconds);
        assert.equal(p.el('analysisGear').textContent, expected);
    }
});

test('live gear distinguishes reverse from cleared physics', async () => {
    const p = page();
    const live = status();
    live.recording.latest = {gearRaw: 0, rpm: 900};
    await p.ready({recording: live});
    assert.equal(p.el('gear').textContent, 'R');
    live.recording.latest = {gearRaw: 0, rpm: 0};
    await p.fresh(live);
    assert.equal(p.el('gear').textContent, '—');
});

function timeAt(p, time) {
    p.el('analysisTime').value = String(time);
    p.el('analysisTime').oninput();
}
async function openPass(p, session = {id: 'stage', source: 'writer'}) {
    await p.ready({recording: status('IDLE')});
    await p.history([{...descriptor(session.id), ...session},
        {...descriptor('rival'), source: 'external'}]);
    await p.respond(p.take('/api/sessions/' + session.id + '/analysis?source=' + session.source), straightPass);
    timeAt(p, 10);
    await p.click('mapWidth50');
}
const pedalUrl = (from, to) => '/api/sessions/stage/analysis/pedals?source=writer&from=' + from + '&to=' + to;

test('pedals follow the current passage, clip the original primary signal and keep a global speed overview', async () => {
    const p = page();
    await openPass(p);
    const plot = p.el('signalsPlot');
    assert.equal(plot['aria-description'], 'From 0:07.50 to 0:12.50.');
    assert.equal(p.el('speedCursor').style.left, p.el('signalsCursor').style.left);
    assert.equal(p.el('analysisSpeed').textContent, '10.0');
    const originalTime = p.el('analysisTime').value;
    await p.click('mapWidth200');
    assert.equal(plot['aria-description'], 'From 0:00.00 to 0:20.00.');
    await p.click('mapWidth50');
    assert.equal(p.el('analysisTime').value, originalTime);
    await p.advance(145);
    plot.drawCommands.length = 0;
    const samples = [[3.9, 50, 0, 0, 10, 0], [9.99, 52, 0, 0, 10, .1],
        [10, 72, .8, .73, 10, .2], [10.01, 55, .1, .4, 10, 0], [16.1, 50, 0, 0, 10, 0]];
    await p.respond(p.take(pedalUrl(4, 16)), {fromSeconds: 4, toSeconds: 16, samples, reduced: false});
    assert.equal(p.el('analysisGas').textContent, '80');
    assert.equal(p.el('analysisBrake').textContent, '73');
    assert.equal(p.el('analysisSpeed').textContent, '10.0', 'the independent speed instrument is stable across chart resolutions');
    assert.equal(p.el('analysisSteer').textContent, '0%');
    assert.deepEqual(plot.drawCommands.filter(c => c[0] === 'fillText').map(c => c[1]).filter(t => t.includes(':')).slice(0, 1), ['0:07.50']);
    const vertices = plot.drawCommands.filter(c => c[0] === 'moveTo' || c[0] === 'lineTo');
    assert.ok(vertices.every(([, x]) => x >= 34 && x <= 391), 'no out-of-window traces enter the labels');
    assert.ok(vertices.some(([, x, y]) => x === 212.5 && Math.abs(y - (137 - 129 * .73)) < 1e-9),
        'the brief measured brake input is drawn at the cursor');
    timeAt(p, 11);
    await p.advance(200);
    assert.equal(p.requests.filter(r => r.url.includes('/analysis/pedals?')).length, 1, 'padding reuses samples on a short pan');
    p.selectLanguage('ru');
    assert.equal(plot['aria-description'], 'С 0:08,50 до 0:13,50.');
    assert.equal(p.el('analysisTime').value, '11');
    timeAt(p, 10);
    await p.click('mapWidth200');
    assert.equal(p.el('analysisBrake').textContent, '73', 'zooming out keeps native pedal samples while loading');
    await p.advance(145);
    await p.respond(p.take(pedalUrl(0, 22)), {fromSeconds: 0, toSeconds: 22, reduced: true,
        samples: [[0, 10, 0, 0, 10], [10, 10, 0, 0, 10], [22.1, 10, 0, 0, 10]]});
    assert.equal(p.el('analysisBrake').textContent, '73', 'a reduced outer window preserves the original short input');
    assert.equal(p.el('analysisSpeed').textContent, '10,0');
    await p.click('mapWidth50');
    await p.advance(200);
    assert.equal(p.requests.filter(r => r.url.includes('/analysis/pedals?')).length, 2);
});

test('pedal scrubbing freezes the visible time axis, releases on up, pointer cancel and lost capture', async () => {
    const p = page();
    await openPass(p);
    const plot = p.el('signalsPlot');
    const pointer = (id, x) => ({isPrimary: true, button: 0, pointerId: id, clientX: x});
    for (const end of ['onpointerup', 'onpointercancel', 'onlostpointercapture']) {
        timeAt(p, 10);
        plot.onpointerdown(pointer(7, 34));
        assert.equal(p.el('analysisTime').value, '7.5');
        assert.equal(plot['aria-description'], 'From 0:07.50 to 0:12.50.');
        plot.onpointermove(pointer(8, 391));
        assert.equal(p.el('analysisTime').value, '7.5');
        plot.onpointermove(pointer(7, 391));
        assert.equal(p.el('analysisTime').value, '12.5');
        assert.equal(p.el('speedCursor').style.left, p.el('signalsCursor').style.left);
        plot[end](pointer(7, 391));
        assert.equal(plot['aria-description'], 'From 0:10.00 to 0:15.00.');
        plot.onpointermove(pointer(7, 34));
        assert.equal(p.el('analysisTime').value, '12.5');
    }
});

test('pedal detail failures retain the visible interval; stale samples cannot leak across seeks, sources or capture', async () => {
    const p = page({honorAbort: false});
    await openPass(p);
    await p.advance(145);
    const stale = p.take(pedalUrl(4, 16));
    timeAt(p, 20);
    assert.equal(stale.signal.aborted, true);
    await p.advance(145);
    const failed = p.take(pedalUrl(14, 26));
    await p.respond(failed, {}, 503);
    assert.equal(p.el('pedalNotice').textContent, 'Showing overview samples.');
    assert.equal(p.el('signalsPlot')['aria-description'], 'From 0:17.50 to 0:22.50.');
    await p.respond(stale, {fromSeconds: 0, toSeconds: 50, samples: [[20, 150, 1, 1, 0]]});
    assert.equal(p.el('analysisSpeed').textContent, '10.0');
    timeAt(p, 21);
    await p.advance(200);
    assert.equal(p.requests.filter(r => r.url.includes('/analysis/pedals?')).length, 2, 'no retry storm');
    timeAt(p, 30);
    await p.advance(145);
    const delayed = p.take(pedalUrl(24, 36));
    choose(p, 'external/rival');
    assert.equal(delayed.signal.aborted, true);
    await p.respond(p.take('/api/sessions/rival/analysis?source=external'), straightPass);
    await p.respond(delayed, {fromSeconds: 0, toSeconds: 50, samples: []});
    assert.equal(p.el('analysisSpeed').textContent, '10.0');
    await p.advance(145);
    const next = p.take('/api/sessions/rival/analysis/pedals?source=external&from=0&to=6');
    await p.fresh(status('RECORDING'));
    assert.equal(next.signal.aborted, true);
    await p.respond(next, {fromSeconds: 0, toSeconds: 6, samples: []});
    assert.equal(p.el('analysisPanel').hidden, true);
});

test('a missing position clears scoped pedals; recordings without positions keep the full timeline', async () => {
    const p = page();
    await openPass(p);
    choose(p, 'external/rival');
    const trajectory = straightPass.trajectory.filter(r => r[0] <= 5 || r[0] >= 15)
        .map(r => r[0] < 15 ? r : r.map((x, col) => col === 4 ? 1 : x));
    await p.respond(p.take('/api/sessions/rival/analysis?source=external'), {...straightPass, trajectory});
    timeAt(p, 10);
    assert.equal(p.el('signalsCursor').hidden, true);
    assert.equal(p.el('gasCursor').hidden, true);
    assert.equal(p.el('speedCursor').hidden, false);
    assert.equal(p.el('pedalNotice').hidden, false);
    assert.equal(p.el('pedalNotice').textContent, 'No position at this time.');
    await p.advance(200);
    assert.equal(p.requests.filter(r => r.url.includes('/analysis/pedals?')).length, 0);
    choose(p, 'writer/stage');
    await p.respond(p.take('/api/sessions/stage/analysis?source=writer'), {...straightPass, trajectory: []});
    timeAt(p, 10);
    assert.equal(p.el('signalsPlot')['aria-description'], 'From 0:00.00 to 0:50.00.');
    assert.equal(p.el('signalsCursor').hidden, false);
    assert.equal(p.el('pedalNotice').hidden, true);
    await p.advance(200);
    assert.equal(p.requests.filter(r => r.url.includes('/analysis/pedals?')).length, 0);
});

test('a new completed recording supersedes a pending index even when polling missed capture', async () => {
    const p = page({honorAbort: false});
    await p.ready({recording: status('COMPLETED')});
    const oldList = p.take('/api/analysis/history');
    const newStatus = status('COMPLETED');
    newStatus.recording.recordingId = 'newer';
    await p.fresh(newStatus);
    assert.equal(oldList.signal.aborted, true);
    await p.history([descriptor('newer')]);
    await p.respond(oldList, {recordings: [descriptor('old')], warnings: []});
    assert.equal(p.requests.some(r => r.url === '/api/sessions/old/analysis'), false);
    await p.respond(p.take('/api/sessions/newer/analysis'), analysisData);
    assert.equal(activeKey(p), 'newer');
});

test('a conflict from a capture missed between status polls gets one automatic retry', async () => {
    const p = page();
    await p.ready({recording: status('IDLE')});
    await p.history([], 409);
    for (let i = 0; i < 5; i++) await p.fresh(status('IDLE'));
    await p.history([], 409);
    for (let i = 0; i < 10; i++) await p.fresh(status('IDLE'));
    assert.equal(p.requests.filter(r => r.url === '/api/analysis/history').length, 2);
    assert.equal(p.el('analysisRetry').hidden, false);
});

test('language follows browser preferences until chosen, persists, and switches without reloading or changing drafts', async () => {
    const storage = new Map();
    const p = page({languages: ['de-DE', 'ru-RU', 'en'], storage});
    await p.ready();
    assert.equal(p.document.documentElement.lang, 'ru');
    assert.equal(p.el('interfaceLanguage').value, 'ru');
    assert.equal(p.el('exit').textContent, 'Выйти из приложения');
    p.el('trackLabel').value = 'Nordschleife';
    const requestCount = p.requests.length;
    p.selectLanguage('en');
    assert.equal(p.document.documentElement.lang, 'en');
    assert.equal(p.el('exit').textContent, 'Exit application');
    assert.equal(p.el('trackLabel').value, 'Nordschleife');
    assert.equal(p.requests.length, requestCount);
    assert.equal(p.sockets.length, 1);
    assert.equal(page({languages: ['ru'], storage}).document.documentElement.lang, 'en');
    assert.equal(page({languages: ['ja-JP']}).document.documentElement.lang, 'en');
});

test('changing language keeps the selected recording and cursor, and translates simulator diagnostics', async () => {
    const p = page();
    const current = status('IDLE');
    current.autoRecording.message = 'Waiting for simulator telemetry: OpenFileMappingW failed for testmap (Win32 error 2)';
    await p.ready({recording: current, ids: ['recorded']});
    await p.history([descriptor('recorded')]);
    await p.respond(p.take('/api/sessions/recorded/analysis'), analysisData);
    const slider = p.el('analysisTime');
    slider.value = '1.25';
    slider.oninput();
    const requestCount = p.requests.length;
    p.selectLanguage('ru');
    assert.equal(activeKey(p), 'recorded');
    assert.equal(slider.value, '1.25');
    assert.equal(p.el('analysisSpeed').textContent, '25,0');
    assert.equal(p.el('analysisClock').textContent, '0:01,25');
    assert.equal(p.el('autoMessage').textContent, 'Ожидаем телеметрию симулятора: Не удалось открыть область памяти testmap (код ошибки Win32: 2)');
    assert.match(historyFiles(historyRows(p)[0]).csv['aria-label'], /Скачать CSV/);
    p.selectLanguage('en');
    assert.equal(p.el('analysisClock').textContent, '0:01.25');
    assert.equal(p.el('autoMessage').textContent, current.autoRecording.message);
    assert.equal(p.requests.length, requestCount);
});

test('wheel details work without graphics and show individual native states, gaps and signed RPM', async () => {
    const p = page();
    await p.ready({recording: status('IDLE')});
    await p.history([descriptor('tyres')]);
    const physics = t => [t, 0, 0, 0, 0, [28, 28, 29, 29], [300, 300, 300, 300]];
    await p.respond(p.take('/api/sessions/tyres/analysis'), {durationSeconds: 5, trajectory: [],
        samples: [[0, 65, 0, 1, 0, 0], [5, 60, 0, 1, 0, 0]], instruments: [physics(0), physics(5)]});
    assert.equal(p.el('mapNavigation').hidden, true);
    timeAt(p, 1);
    await p.advance(145);
    const native = [[1.000, [0, -12.3, 450, null], [true, false, null, null]],
        [1.021, [51, -20, 460, 455], [false, false, false, false]], [1.042, null, null],
        [1.100, [510, 505, 515, 512], [null, null, null, null]], [2.0, [101, 102, 103, 104], null]];
    const detail = p.take('/api/sessions/tyres/analysis/trajectory?time=0');
    await p.respond(detail, {fromSeconds: 0, toSeconds: 10, trajectory: [], wheels: native});
    for (const [corner, rpm, state, label] of [
        ['fl', '0', 'candidate', 'Possible lock-up'], ['fr', '-12', 'clear', 'No lock-up signs'],
        ['rl', '450', 'unassessed', 'Unassessed'], ['rr', '—', 'missing', 'No wheel data']
    ]) {
        assert.equal(p.el('rpm-' + corner).textContent, rpm);
        assert.equal(p.el('wheel-' + corner)['data-assessment'], state);
        assert.equal(p.el('lock-' + corner).textContent, label);
    }
    p.selectLanguage('ru');
    assert.equal(p.el('lock-fl').textContent, 'Блокировка?');
    assert.equal(p.el('lock-rl').textContent, 'Нет оценки');
    timeAt(p, 1.019);
    assert.equal(p.el('rpm-fl').textContent, '51');
    assert.equal(p.el('wheel-fl')['data-assessment'], 'clear');
    timeAt(p, 1.042);
    assert.equal(p.el('rpm-fl').textContent, '—');
    assert.equal(p.el('lock-fl').textContent, 'Нет данных');
    timeAt(p, 1.5);
    assert.equal(p.el('rpm-fl').textContent, '—');
    timeAt(p, 2.1);
    assert.equal(p.el('rpm-fl').textContent, '—');
    assert.equal(p.requests.filter(r => r.url.includes('/analysis/trajectory?')).length, 1);
});

test('EVO steering input rotates the front-wheel illustration for existing recordings', async () => {
    const p = page();
    await p.ready({recording: status('IDLE')});
    await p.history([descriptor('evo-steer')]);
    await p.respond(p.take('/api/sessions/evo-steer/analysis'), {
        durationSeconds: 1, nativeWheelSpeeds: true, trajectory: [], instruments: [],
        samples: [[0, 70, 0.2, 0, 0, 0.5], [1, 65, 0.2, 0, 0, -0.5]]
    });
    assert.equal(p.el('analysisSteer').textContent, '+50%');
    assert.equal(p.el('wheel-fl').style.transform, 'rotate(14deg)');
    assert.equal(p.el('wheel-fr').style.transform, 'rotate(14deg)');
    assert.equal(p.el('wheel-rl').style.transform, undefined);
    assert.equal(p.el('wheel-rr').style.transform, undefined);
    p.el('analysisTime').value = '1';
    p.el('analysisTime').oninput();
    assert.equal(p.el('analysisSteer').textContent, '-50%');
    assert.equal(p.el('wheel-fl').style.transform, 'rotate(-14deg)');
    assert.equal(p.el('wheel-fr').style.transform, 'rotate(-14deg)');
});

test('Lock-to-lock rotation is optional, recording-specific and never bridges missing steering', async () => {
    const storage = new Map();
    const open = async id => {
        const p = page({storage});
        await p.ready({recording: status('IDLE')});
        await p.history([descriptor(id)]);
        await p.respond(p.take('/api/sessions/' + id + '/analysis'), {
            durationSeconds: 1, trajectory: [], instruments: [],
            steering: [[0, .5, 0], [.2, -.5, 0], [.6, 1, 1], [1, 0, 1]],
            samples: [[0, 60, .2, 0, 0, .1], [1, 65, .2, 0, 0, .1]]
        });
        return p;
    };
    const p = await open('rally-steer');
    const range = p.el('steeringRange'), angle = p.el('steerDegrees');
    assert.equal(angle.hidden, true);
    assert.equal(p.el('analysisSteer').textContent, '+50%');
    range.value = '900';
    range.oninput();
    assert.equal(angle.textContent, '≈ +225°');
    assert.equal(angle.hidden, false);
    timeAt(p, .2);
    assert.equal(angle.textContent, '≈ -225°');
    timeAt(p, .4);
    assert.equal(angle.hidden, true);
    assert.equal(p.el('analysisSteer').textContent, '—');
    timeAt(p, .6);
    assert.equal(angle.textContent, '≈ +450°');
    timeAt(p, 1);
    assert.equal(angle.textContent, '≈ 0°');
    assert.equal((await open('second')).el('steerDegrees').hidden, true);
    assert.equal((await open('rally-steer')).el('steerDegrees').textContent, '≈ +225°');
    for (const invalid of ['-2', '0', '8.5', '']) {
        range.value = invalid;
        range.oninput();
        assert.equal(angle.hidden, true);
        assert.equal(angle.textContent, '');
    }
    assert.equal((await open('rally-steer')).el('steerDegrees').hidden, true);
});

test('EVO angles have priority even at zero or without input, with estimates only in gaps', async () => {
    const p = page();
    await p.ready({recording: status('IDLE')});
    await p.history([descriptor('evo-angle')]);
    await p.respond(p.take('/api/sessions/evo-angle/analysis'), {
        durationSeconds: 1, nativeWheelSpeeds: true, trajectory: [], instruments: [],
        steering: [[0, .5, 0], [.5, .5, 0]],
        steeringDegrees: [[0, 0, 0], [.2, -91, 0], [.8, 92, 1], [1, 120, 1]],
        samples: [[0, 70, .2, 0, 0], [1, 65, 0, .5, 0]]
    });
    const range = p.el('steeringRange'), angle = p.el('steerDegrees'), source = p.el('steerSource');
    assert.equal(angle.textContent, '0°');
    assert.equal(angle.hidden, false);
    assert.equal(source.textContent, 'EVO telemetry · angle from centre');
    timeAt(p, .1);
    assert.equal(angle.textContent, '0°');
    timeAt(p, .15);
    assert.equal(angle.textContent, '0°');
    timeAt(p, .2);
    assert.equal(angle.textContent, '-91°');
    assert.equal(p.el('analysisSteer').textContent, '+50%');
    assert.equal(p.el('wheel-fl').style.transform, 'rotate(14deg)');
    timeAt(p, .5);
    assert.equal(angle.hidden, true);
    assert.equal(angle.textContent, '');
    range.value = '900';
    range.oninput();
    assert.equal(angle.textContent, '≈ +225°');
    assert.equal(source.textContent, 'Manual range · 900°');
    p.selectLanguage('ru');
    assert.match(p.el('steerHint').textContent, /EVO не передала угол/);
    timeAt(p, .8);
    assert.equal(p.el('analysisSteer').textContent, '—');
    assert.equal(angle.textContent, '+92°');
    assert.equal(source.textContent, 'Телеметрия EVO · угол от центра');
    range.value = '1080';
    range.oninput();
    assert.equal(angle.textContent, '+92°');
    timeAt(p, .2);
    assert.equal(angle.textContent, '-91°');
});

test('EVO replays a quick reversal at the recorded times, including backwards seeks and gaps', async () => {
    const p = page();
    await p.ready({recording: status('IDLE')});
    await p.history([descriptor('evo-reversal')]);
    await p.respond(p.take('/api/sessions/evo-reversal/analysis'), {
        durationSeconds: 3600, nativeWheelSpeeds: true, trajectory: [], instruments: [],
        samples: [[0, 100, 0, 0, 0], [3600, 100, 0, 0, 0]],
        steeringDegrees: [[0, -7, 0], [10.012, 0, 0], [10.028, 22, 0], [10.044, -7, 0],
            [10.050, -7, 0], [10.120, 32, 1], [3600, 32, 1]]
    });
    const angle = p.el('steerDegrees');
    for (const [seconds, expected] of [[10.011, '-7°'], [10.012, '0°'], [10.027, '0°'],
        [10.028, '+22°'], [10.044, '-7°'], [10.050, '-7°'], [10.120, '+32°'],
        [10.042, '+22°'], [10.015, '0°']]) {
        timeAt(p, seconds);
        assert.equal(angle.textContent, expected);
    }
    timeAt(p, 10.051);
    assert.equal(angle.hidden, true);
});

test('Rally uses the recorded range until overridden, and each recording keeps its own settings', async () => {
    const p = page();
    await p.ready({recording: status('IDLE')});
    await p.history([descriptor('same', {source: 'a'}), descriptor('same', {source: 'b'})]);
    const run = {durationSeconds: 1, trajectory: [], instruments: [], steeringDegrees: [],
        samples: [[0, 60, .2, 0, 0, -.5], [1, 65, .2, 0, 0, .5]]};
    const rally = {...run, steeringRangeDegrees: 1080};
    await p.respond(p.take('/api/sessions/same/analysis?source=a'), rally);
    const range = p.el('steeringRange'), angle = p.el('steerDegrees'), source = p.el('steerSource');
    assert.equal(angle.textContent, '≈ -270°');
    assert.equal(range.value, '');
    assert.equal(range.placeholder, '1080');
    assert.equal(source.textContent, 'Rally settings · 1080°');
    range.value = '540';
    range.oninput();
    assert.equal(angle.textContent, '≈ -135°');
    p.selectLanguage('ru');
    assert.equal(source.textContent, 'Диапазон задан вручную · 540°');
    assert.match(p.el('steerHint').textContent, /вернуть 1080°/);
    choose(p, 'b/same');
    await p.respond(p.take('/api/sessions/same/analysis?source=b'), {...run, steeringDegrees: null, steeringRangeDegrees: null});
    assert.equal(range.value, '');
    assert.equal(range.placeholder, '—');
    assert.equal(angle.hidden, true);
    assert.equal(source.textContent, 'В этой точке нет данных об угле руля.');
    choose(p, 'a/same');
    await p.respond(p.take('/api/sessions/same/analysis?source=a'), rally);
    assert.equal(range.value, '540');
    assert.equal(angle.textContent, '≈ -135°');
    range.value = '';
    range.oninput();
    assert.equal(angle.textContent, '≈ -270°');
    assert.equal(source.textContent, 'Настройки Rally · 1080°');
});

test('Longitudinal scales run from acceleration on the left to braking on the right', async () => {
    assert.match(html, /class="load-ticks">.*Acceleration.*0 g.*−1 g.*Braking/);
    assert.match(html, /class="map-scale">.*Acceleration · rearward.*Steady.*Braking · forward/);
    const p = page();
    await p.ready({recording: status('IDLE')});
    await p.history([descriptor('evo-scale')]);
    await p.respond(p.take('/api/sessions/evo-scale/analysis'), {
        durationSeconds: 1, nativeWheelSpeeds: true, trajectory: [],
        samples: [[0, 70, .2, 0, 0], [1, 65, 0, .5, 0]],
        instruments: [[0, 0, 1, 0], [.3, 0, 0, 0], [.6, 0, -2, 0], [1, 0, -3, 0]]
    });
    const pin = p.el('loadPin');
    assert.equal(pin.style.left, '0%');
    timeAt(p, .3);
    assert.ok(Math.abs(parseFloat(pin.style.left) - 100 / 3) < 1e-5);
    timeAt(p, .6);
    assert.equal(pin.style.left, '100%');
    timeAt(p, 1);
    assert.equal(pin.style.left, '100%');
});

test('EVO wheel readings open without position or instruments and have no lock assessment', async () => {
    const p = page();
    await p.ready({recording: status('IDLE')});
    await p.history([descriptor('evo')]);
    await p.respond(p.take('/api/sessions/evo/analysis'), {durationSeconds: 1, trajectory: [], instruments: [],
        samples: [[0, 65, 0, 1, 0], [1, 60, 0, 1, 0]], nativeWheelSpeeds: true});
    await p.advance(145);
    await p.respond(p.take('/api/sessions/evo/analysis/trajectory?time=0'), {fromSeconds: 0, toSeconds: 10,
        trajectory: [], wheels: [[0, [0, 123, -45, null], null]]});
    assert.equal(p.el('rpm-fr').textContent, '123');
    assert.equal(p.el('rpm-rl').textContent, '-45');
    assert.equal(p.el('lock-fl').textContent, 'Unassessed');
    assert.equal(p.el('lock-rr').textContent, 'No wheel data');
    assert.equal(p.el('analysisSteer').textContent, '—');
    assert.equal(p.el('mapNavigation').hidden, true);
    assert.equal(historyRow(p, 'evo').children[4].textContent, 'EVO · speed, pedals & wheel RPM');
    p.selectLanguage('ru');
    assert.match(p.el('tyreHelp').textContent, /нет давления и температуры/);
    assert.equal(p.el('trackOverviewTitle').textContent, 'Вся трасса');
    assert.equal(p.el('slipTitle').textContent, 'Торможение и тяга');
    assert.equal(p.el('evoGripState').textContent, 'Торможение · нет оценки');
    assert.equal(historyRow(p, 'evo').children[4].textContent, 'EVO · скорость, педали и обороты колёс');
});

test('EVO distinguishes measured tyre values, ABS/TC intervention and unassessed pedal quality', async () => {
    const p = page();
    await p.ready({recording: status('IDLE')});
    await p.history([descriptor('evo-tyres')]);
    await p.respond(p.take('/api/sessions/evo-tyres/analysis'), {
        durationSeconds: .4, nativeWheelSpeeds: true, trajectory: [],
        samples: [[0, 60, .8, 0, 0], [.1, 62, .8, 0, 0], [.2, 58, 0, .7, 0], [.4, 55, 0, .7, 0]],
        instruments: [[0, 0, .4, -.1, null, [27, 27.1, 27.2, 27.3], [87, 88, 85, 86]],
            [.4, 0, -.5, .2, null, [27, 27.1, 27.2, 27.3], [87, 88, 85, 86]]],
        evoAids: [[0, 0, false, true, .12, .8, 0], [.1, 0, false, false, .08, .8, 0],
            [.2, 0, true, false, .17, 0, .7], [.4, 0, false, false, .05, 0, .7]]
    });
    assert.equal(p.el('trackOverviewTitle').textContent, 'Circuit overview');
    assert.equal(p.el('tyresTitle').textContent, 'Tyres');
    assert.equal(p.el('temp-fl').textContent, '87.0');
    assert.equal(p.el('thermalScale').hidden, false);
    assert.equal(p.el('thermalMin').textContent, '85.0°C');
    assert.equal(p.el('thermalMax').textContent, '88.0°C');
    const heat = ['fl','fr','rl','rr'].map(corner => p.el('wheel-' + corner).style['--heat']);
    assert.equal(new Set(heat).size, 4, 'each tyre gets its own colour on the shared scale');
    assert.equal(p.el('pressure-fr').textContent, '27.1');
    assert.equal(p.el('evoGripState').textContent, 'TC intervening');
    assert.equal(p.el('evoGripReading')['data-severity'], 'aid');
    timeAt(p, .2);
    assert.equal(p.el('evoGripState').textContent, 'ABS intervening');
    assert.equal(p.el('evoGripReading')['data-severity'], 'aid');
    timeAt(p, .4);
    assert.equal(p.el('evoGripState').textContent, 'ABS not intervening');
    p.selectLanguage('ru');
    assert.equal(p.el('trackOverviewTitle').textContent, 'Вся трасса');
    assert.equal(p.el('slipTitle').textContent, 'Торможение и тяга');
    assert.equal(p.el('evoGripState').textContent, 'ABS не вмешивается');
    assert.equal(p.el('temp-rr').textContent, '86,0');
    assert.equal(p.el('thermalMin').textContent, '85,0°C');
});

test('EVO counts all lap entries, complete and valid laps independently of map data or selected language', async () => {
    const p = page({languages: ['ru']});
    await p.ready({recording: status('IDLE')});
    await p.history([descriptor('circuit'), descriptor('rally')]);
    const laps = Array.from({length: 17}, (_, i) => ({
        number: i + 1, startSeconds: i * 120, endSeconds: (i + 1) * 120,
        complete: [4, 6, 7, 11, 12, 13, 14, 15].includes(i + 1),
        valid: [4, 11, 13].includes(i + 1), referenceLap: i === 6 ? 4 : null
    }));
    laps[12].lapTimeMs = 107330;
    laps[14].lapTimeMs = 107240;
    await p.respond(p.take('/api/sessions/circuit/analysis'), {
        durationSeconds: 2040, nativeWheelSpeeds: true, trajectory: [], samples: [], laps
    });
    const counts = () => ['lapsTotal', 'lapsComplete', 'lapsValid'].map(id => p.el(id).textContent);
    const select = p.el('analysisLap');
    assert.equal(p.el('evoLapGroup').hidden, false);
    assert.equal(p.el('evoLapControls').hidden, false);
    assert.deepEqual(counts(), ['17', '8', '3']);
    assert.equal(p.el('evoLapLabel').textContent, 'Круг');
    assert.equal(select.children.length, 17);
    assert.equal(select.children[0].textContent, 'Круг 1 · неполный');
    assert.equal(select.children[12].textContent, 'Круг 13 · 1:47,33');
    assert.equal(select.children[14].textContent, 'Круг 15 · 1:47,24 · вне зачёта');
    assert.equal(select.value, '13');
    timeAt(p, 1681);
    p.selectLanguage('en');
    assert.equal(p.el('evoLapLabel').textContent, 'Lap');
    assert.equal(select.children[0].textContent, 'Lap 1 · partial');
    assert.equal(select.children[14].textContent, 'Lap 15 · 1:47.24 · invalid');
    assert.equal(select.value, '15');
    assert.equal(p.el('analysisTime').value, '1681');
    assert.deepEqual(counts(), ['17', '8', '3']);
    choose(p, 'rally');
    await p.respond(p.take('/api/sessions/rally/analysis'), analysisData);
    assert.equal(p.el('evoLapGroup').hidden, true);
    assert.equal(select.children.length, 0);
});

test('EVO lap distance stays usable when a later pit teleport resets the source odometer', async () => {
    const p = page();
    await p.ready({recording: status('IDLE')});
    await p.history([descriptor('evo-partial')]);
    const route = [[0, 0, 0, -.2, 0, .1, null, null, null, 0, null, null, 100],
        [.5, 20, 0, -.2, 0, .1, null, null, null, 0, null, null, 120],
        [.8, 20, 5, 0, 1, 0, null, null, null, 1, null, null, 0],
        [1, 30, 5, .2, 1, 0, null, null, null, 1, null, null, 10]];
    await p.respond(p.take('/api/sessions/evo-partial/analysis'), {
        durationSeconds: 1, nativeWheelSpeeds: true, trajectory: route,
        samples: [[0, 40, 0, 0, 0], [1, 40, 0, 0, 0]],
        instruments: [], evoAids: [], evoProgress: [[0, .2], [.5, .3], [.8, .4], [1, .5]],
        laps: [{number: 1, startSeconds: 0, endSeconds: 1, complete: false, valid: false}]
    });
    assert.equal(p.el('evoLapGroup').hidden, false);
    assert.equal(p.el('evoLapControls').hidden, true);
    assert.equal(p.el('lapsTotal').textContent, '1');
    assert.equal(p.el('lapsComplete').textContent, '0');
    assert.equal(p.el('lapsValid').textContent, '0');
    assert.equal(p.el('analysisDistance').max, '30');
    assert.match(p.el('distanceValue').textContent, /30/);
    assert.equal(p.el('distanceForward').disabled, false);
    assert.equal(p.el('trackOverviewTitle').textContent, 'Circuit overview');
    assert.ok(!p.el('trajectoryOverview').drawCommands.some(c => c[0] === 'fillText'
        && ['Start/finish', 'First position', 'Last position'].includes(c[1])));
    timeAt(p, .65);
    assert.equal(p.el('trajectoryCursor').hidden, true);
});

test('EVO keeps the observed start across laps and discloses a projected route in both languages', async () => {
    const p = page();
    await p.ready({recording: status('IDLE')});
    await p.history([descriptor('evo-line')]);
    const row = (t, x) => [t, x, 0, 0, Math.floor(t)];
    const trajectory = [row(0, 0), row(.8, 100), row(1, 100), row(1.8, 0),
        row(2, 20), row(2.8, 40), row(4, 200), row(5, 210)];
    await p.respond(p.take('/api/sessions/evo-line/analysis'), {
        durationSeconds: 5, nativeWheelSpeeds: true, trajectory, samples: [[0, 40, 0, 0, 0], [5, 40, 0, 0, 0]],
        evoProgress: [[0, .01], [.8, .99], [1, .001], [1.8, .99], [2, .005], [2.8, .97], [4, .005], [5, .2]],
        laps: [1, 2, 3, 4, 5].map(number => ({number, startSeconds: number - 1, endSeconds: number,
            complete: number <= 3, valid: number === 2, referenceLap: number === 3 ? 2 : null}))
    });
    const commands = p.el('trajectoryOverview').drawCommands;
    const markers = () => commands.filter(c => c[0] === 'fillText' && !c[1].includes('×'));
    const observed = markers();
    assert.deepEqual(observed.map(c => c[1]), ['Start/finish']);
    assert.ok(observed[0][2] < 200, 'the valid lap starts on the left, the invalid lap on the right');
    assert.equal(p.el('analysisLap').value, '2');
    await p.advance(150);
    const detail = p.take('/api/sessions/evo-line/analysis/trajectory?time=1');
    await p.respond(detail, {fromSeconds: 0, toSeconds: 10, wheels: [], trajectory});
    assert.equal(p.el('analysisDistance').value, '0', 'detail from the previous lap must not shift distance');
    commands.length = 0;
    p.el('analysisLap').onchange({target: {value: '1'}});
    assert.equal(p.el('analysisTime').value, '0', 'the closer zero at 1 s belongs to lap 2');
    assert.deepEqual(markers(), observed, 'both laps have the same bounds but different first positions');
    timeAt(p, 2);
    assert.equal(p.el('mapEstimate').hidden, false);
    assert.match(p.el('mapEstimate').textContent, /estimated from lap 2/);
    p.selectLanguage('ru');
    assert.match(p.el('mapEstimate').textContent, /приблизительно по кругу №2/);
    assert.equal(markers().at(-1)[1], 'Старт/финиш');
    timeAt(p, 3);
    assert.equal(p.el('mapEstimate').hidden, true);
    assert.equal(p.el('trajectoryCursor').hidden, true);
    assert.equal(p.el('mapNavigation').hidden, true, 'the point at 4 s cannot fill the missing lap');
    assert.match(p.el('trajectoryNotice').textContent, /нет надёжных координат/);
    timeAt(p, 5);
    assert.equal(p.el('trajectoryCursor').hidden, false, 'the last lap includes the final sample');
});

test('a new source, a failed detail or capture cannot inherit an old candidate', async () => {
    const p = page({honorAbort: false});
    await p.ready({recording: status('IDLE')});
    await p.history(['a', 'b'].map(source => ({...descriptor('run'), source})));
    const url = source => '/api/sessions/run/analysis?source=' + source;
    const detailUrl = source => '/api/sessions/run/analysis/trajectory?source=' + source + '&time=0';
    const data = {durationSeconds: 15, trajectory: [], samples: [[0, 70, 0, 1, 0, 0], [15, 50, 0, 1, 0, 0]],
        instruments: [[0, 0], [15, 0]]};
    await p.respond(p.take(url('a')), data);
    await p.advance(145);
    const first = p.take(detailUrl('a'));
    choose(p, 'b/run');
    await p.respond(p.take(url('b')), data);
    const candidate = {fromSeconds: 0, toSeconds: 10, trajectory: [], wheels: [[0, [0, 0, 0, 0], [true, true, true, true]]]};
    await p.respond(first, candidate);
    assert.equal(p.el('wheel-fl')['data-assessment'], 'missing');
    await p.advance(145);
    await p.respond(p.take(detailUrl('b')), {}, 500);
    assert.equal(p.el('detailFallback').hidden, false);
    await p.click('detailRetry');
    await p.advance(145);
    await p.respond(p.take(detailUrl('b')), candidate);
    assert.equal(p.el('wheel-fl')['data-assessment'], 'candidate');
    timeAt(p, 12);
    assert.equal(p.el('rpm-fl').textContent, '—');
    await p.advance(145);
    const pending = p.take('/api/sessions/run/analysis/trajectory?source=b&time=12');
    await p.fresh(status('RECORDING'));
    assert.equal(pending.signal.aborted, true);
    await p.respond(pending, candidate);
    assert.equal(p.el('analysisContent').hidden, true);
});

test('a theme change repaints the loaded instruments and cached pedals at the current time and zoom', async () => {
    const p = page();
    await openPass(p);
    const ids = ['trajectoryPlot', 'trajectoryOverview', 'signalsPlot', 'speedPlot', 'rosePlot'];
    const interval = p.el('signalsPlot')['aria-description'];
    const count = p.requests.length;
    for (const id of ids) p.el(id).drawCommands.length = 0;
    p.document.documentElement.setAttribute('data-theme', 'dark');
    p.event('race-theme-change');
    for (const id of ids) {
        assert.ok(p.el(id).drawCommands.some(c => c[0] === 'stroke' && c[1] === '#cdefdb'), id);
    }
    assert.equal(p.el('analysisTime').value, '10');
    assert.equal(p.el('mapWidth50')['aria-pressed'], 'true');
    assert.equal(p.el('signalsPlot')['aria-description'], interval);
    assert.equal(p.requests.length, count);
    await p.fresh(status('RECORDING'));
    for (const id of ids) p.el(id).drawCommands.length = 0;
    p.event('race-theme-change');
    for (const id of ids) assert.equal(p.el(id).drawCommands.length, 0, id);
});


test('the header follows game detection and clears the old simulator name when both games close', async () => {
    const p = page({languages: ['ru']});
    await p.ready({recording: {...status('IDLE'), simulator: ''}});
    assert.equal(p.el('simulatorCaption').textContent, 'Ожидаем запуска Assetto Corsa Rally или EVO');
    for (const simulator of ['Assetto Corsa Rally', 'Assetto Corsa EVO']) {
        await p.fresh({...status('IDLE'), simulator});
        assert.equal(p.el('simulatorCaption').textContent, simulator + ' / Локальная телеметрия');
        assert.equal(p.document.title, 'race-logger-urn | ' + simulator);
    }
    await p.fresh({...status('IDLE'), simulator: ''});
    assert.equal(p.document.title, 'race-logger-urn');
    p.selectLanguage('en');
    assert.equal(p.el('simulatorCaption').textContent, 'Waiting for Assetto Corsa Rally or EVO');
    await p.fresh({...status('IDLE', false), simulator: ''});
    assert.equal(p.el('simulatorCaption').textContent, 'Local telemetry');
});

test('refreshing an opened recording that loses its sidecar preserves CSV export and clears its analysis', async () => {
    const p = page();
    const entry = {...descriptor('interrupted'), analysisAvailable: true, diagnosticsAvailable: true};
    await p.ready({recording: status('IDLE')});
    await p.history([entry]);
    await p.respond(p.take('/api/sessions/interrupted/analysis'), analysisData);
    assert.equal(activeKey(p), entry.id);
    const refresh = p.click('refreshLibrary');
    await p.history([{...entry, analysisAvailable: false, diagnosticsAvailable: false}]);
    await refresh;
    const row = historyRow(p, entry.id);
    assert.equal(activeKey(p), undefined);
    assert.equal(p.el('analysisContent').hidden, true);
    assert.equal(row.onclick, undefined);
    assert.equal(historyFiles(row).share, null);
    assert.equal(historyFiles(row).csv.href, '/api/sessions/interrupted/export');
    assert.equal(historyFiles(row).json.disabled, true);
});

test('phone ZIP import uses the protected local API and selects the imported session even if older', async () => {
    const p = page({languages: ['ru']});
    await p.ready({recording: status('IDLE')});
    await p.history([]);
    const file = new Blob(['zip']);
    const uploading = p.el('mobileFile').onchange({target: {files: [file]}});
    const post = p.take('/api/library/mobile', 'POST');
    assert.equal(post.headers['X-Race-Logger'], '1');
    assert.equal(post.headers['Content-Type'], 'application/zip');
    assert.equal(post.body, file);
    await p.respond(post, {id: 'phone', duplicate: false});
    const info = {platform: 'IOS', testFixture: true, interrupted: true, durationSeconds: 35, sampleCount: 3};
    const row = {...descriptor('phone'), source: 'mobile', fileName: 'phone.zip', mobile: info, tyres: {name: 'Track 01'}};
    await p.history([descriptor('game'), row]);
    await uploading;
    const series = {sourceId: 'adapter', id: 'b', label: 'Давление', semanticId: 'brake.pressure',
        unit: 'bar', nominalRateHz: 5, valueKind: 'NUMBER', samples: [
            {timeUs: 19900000, quality: 'VALID', value: 0},
            {timeUs: 30000000, quality: 'VALID', value: 18},
            {timeUs: 30200000, quality: 'STALE', value: 18}
        ]};
    await p.respond(p.take('/api/library/mobile/sessions/phone/analysis'), {
        info, manifest: {sources: [{id: 'adapter'}]}, channels: [series],
        events: [{sourceId: 'adapter', state: 'DISCONNECTED', timeUs: 20000000},
            {sourceId: 'adapter', state: 'RECEIVING', timeUs: 30000000}]
    });
    assert.equal(activeKey(p), 'mobile/phone');
    assert.match(p.el('analysisCurrent').textContent, /Шины · Track 01/);
    assert.equal(p.el('simulatorPlots').hidden, true);
    assert.equal(p.el('mobileRouteCard').hidden, true);
    assert.equal(p.el('mobileOrigin').textContent, 'iOS · Тестовые данные · Прервано');
    assert.equal(historyFiles(historyRow(p, 'mobile/phone')).csv.textContent, 'ZIP');
    assert.equal(historyFiles(historyRow(p, 'mobile/phone')).csv.href, '/api/library/mobile/sessions/phone/export');
    for (const [t, reading] of [[19.9, '0,00 бар'], [20, '—'], [25, '—'], [30, '18,00 бар'], [30.2, '—']]) {
        p.el('analysisTime').value = String(t);
        p.el('analysisTime').oninput();
        assert.equal(p.el('mobileReading').textContent, reading);
    }
    p.selectLanguage('en');
    assert.equal(p.el('mobileOrigin').textContent, 'iOS · Test data · Interrupted');
    p.el('historyMine').onclick();
    await p.respond(p.take('/api/sessions/game/analysis'), analysisData);
    assert.equal(p.el('simulatorPlots').hidden, false);
    assert.equal(p.el('mobilePlots').hidden, true);
    assert.equal(p.el('mobileChannels').children.length, 0);
});

test('delete preview can be cancelled and never submits a changed or active selection', async () => {
    const p = page();
    await p.ready({recording: status('IDLE')});
    const rows = [{...descriptor('run'), source: 'writer', analysisAvailable: false}];
    await p.history(rows);
    const start = () => historyFiles(historyRows(p)[0]).remove.onclick();
    const url = '/api/library/writer/sessions/run';
    const preview = {version: 'v1', directory: 'C:/Recordings', files: ['run.csv', 'run-diagnostics.json']};
    const opening = start();
    await p.respond(p.take(url + '/deletion'), preview);
    await opening;
    assert.equal(p.el('deleteDialog').open, true);
    assert.equal(p.el('deleteDirectory').textContent, preview.directory);
    assert.deepEqual([...p.el('deleteFiles').children].map(item => item.textContent), preview.files);
    p.click('cancelDelete');
    assert.equal(p.el('deleteDialog').open, false);
    await p.el('confirmDelete').onclick();
    assert.equal(p.requests.some(r => r.method === 'DELETE'), false);
    const second = start();
    await p.respond(p.take(url + '/deletion'), preview);
    await second;
    const pending = p.click('confirmDelete');
    await p.respond(p.take(url + '?version=v1', 'DELETE'), {}, 409);
    await p.history(rows);
    await pending;
    assert.match(p.el('deleteNotice').textContent, /No files were deleted/);
    assert.equal(historyRows(p).length, 1);
    const third = start();
    await p.respond(p.take(url + '/deletion'), preview);
    await third;
    await p.fresh(status('RECORDING'));
    assert.equal(p.el('deleteDialog').open, false);
    assert.equal(p.el('confirmDelete').disabled, true);
});

test('confirmed deletion clears only the selected copy and its plot even with the same UUID', async () => {
    const storage = new Map([['race-logger.history.category.archive/same', 'mine']]);
    const p = page({storage});
    const copy = {...descriptor('same'), source: 'archive', imported: true};
    const mine = {...descriptor('same'), source: 'writer'};
    await p.ready({recording: status('IDLE')});
    await p.history([copy, mine]);
    await p.respond(p.take('/api/sessions/same/analysis?source=archive'), analysisData);
    assert.equal(activeKey(p), 'archive/same');
    const opening = historyFiles(historyRow(p, 'archive/same')).remove.onclick();
    const url = '/api/library/archive/sessions/same';
    await p.respond(p.take(url + '/deletion'), {directory: '/shared/same', files: ['copy.csv'], version: 'v2'});
    await opening;
    const pending = p.click('confirmDelete');
    await p.el('confirmDelete').onclick();
    const deletion = p.take(url + '?version=v2', 'DELETE');
    assert.equal(deletion.headers['X-Race-Logger'], '1');
    assert.equal(p.requests.filter(r => r.method === 'DELETE').length, 1);
    await p.respond(deletion, {}, 204);
    assert.equal(p.el('analysisContent').hidden, true);
    assert.equal(storage.has('race-logger.history.category.archive/same'), false);
    await p.history([mine]);
    await pending;
    await p.respond(p.take('/api/sessions/same/analysis?source=writer'), analysisData);
    assert.equal(activeKey(p), 'writer/same');
    assert.equal(p.el('mineCount').textContent, '1');
    assert.equal(p.el('importedCount').textContent, '0');
    assert.equal(p.el('refreshLibrary').disabled, false);
});

test('history separates copies by source and remembers moving just the imported copy', async () => {
    const storage = new Map();
    const p = page({storage});
    const rows = [{...descriptor('same'), source: 'archive', imported: true},
        {...descriptor('same'), source: 'writer', imported: false}];
    await p.ready({recording: status('IDLE')});
    await p.history(rows);
    await p.respond(p.take('/api/sessions/same/analysis?source=writer'), analysisData);
    assert.equal(activeKey(p), 'writer/same');
    assert.equal(historyRows(p).length, 1);
    assert.equal(p.el('mineCount').textContent, '1');
    assert.equal(p.el('importedCount').textContent, '1');
    p.el('historyImported').onclick();
    await p.respond(p.take('/api/sessions/same/analysis?source=archive'), analysisData);
    assert.equal(activeKey(p), 'archive/same');
    assert.equal(historyRows(p).length, 1);
    const files = historyRow(p, 'archive/same').children[5].children;
    files.at(-1).children.at(-1).onclick();
    assert.equal(p.el('historyMine')['aria-pressed'], 'true');
    assert.equal(historyRows(p).length, 2);
    assert.equal(activeKey(p), 'archive/same');
    const next = page({storage});
    await next.ready({recording: status('IDLE')});
    await next.history(rows);
    await next.respond(next.take('/api/sessions/same/analysis?source=archive'), analysisData);
    assert.equal(historyRows(next).length, 2);
    next.el('historyImported').onclick();
    assert.equal(historyRows(next).length, 0);
    assert.equal(next.el('analysisContent').hidden, true);
    assert.equal(next.el('historyEmpty').textContent, 'No imported recordings yet');
    next.el('historyMine').onclick();
    const row = historyRow(next, 'archive/same');
    const target = next.el('historyImported');
    target.classList = {remove() {}};
    row.ondragstart({target: row, dataTransfer: {setData() {}}});
    target.ondrop({preventDefault() {}});
    assert.equal(next.el('mineCount').textContent, '1');
    assert.equal(next.el('importedCount').textContent, '1');
    assert.equal(historyRows(next)[0]['data-key'], 'archive/same');
});

test('removing a downloaded ZIP requires an explicit check for a verified match each time', async () => {
    for (const include of [false, true]) {
        const storage = new Map();
        const p = page({storage});
        await p.ready({recording: status('IDLE')});
        await p.history([]);
        const name = 'Заезд + 1.zip';
        const upload = p.el('sharedFile').onchange({target: {files: [{name}]}});
        await p.respond(p.take('/api/library/shared', 'POST'), {source: 'received', id: 'run'});
        await p.history([{...descriptor('run'), source: 'received', imported: true}]);
        await upload;
        await p.respond(p.take('/api/sessions/run/analysis?source=received'), analysisData);
        const base = '/api/library/received/sessions/run';
        const hint = 'downloadName=' + encodeURIComponent(name);
        const key = 'race-logger.imported-name.' + base;
        assert.equal(storage.get(key), name);
        const preview = {version: 'v1', directory: '/shared/run', files: ['run.csv'],
            download: {path: 'C:/Users/Test/Downloads/' + name, version: 'v2'}};
        const open = async data => {
            const opening = historyFiles(historyRows(p)[0]).remove.onclick();
            await p.respond(p.take(base + '/deletion?' + hint), data);
            await opening;
        };
        await open({...preview, download: null});
        assert.equal(p.el('downloadChoice').hidden, true);
        assert.equal(p.el('downloadKept').hidden, false);
        p.click('cancelDelete');
        await open(preview);
        assert.equal(p.el('downloadChoice').hidden, false);
        assert.equal(p.el('downloadPath').textContent, preview.download.path);
        p.el('deleteDownload').checked = true;
        p.click('cancelDelete');
        await open(preview);
        assert.equal(p.el('deleteDownload').checked, false);
        p.el('deleteDownload').checked = include;
        const pending = p.click('confirmDelete');
        const url = base + '?version=v1' + (include ? '&' + hint + '&downloadVersion=v2' : '');
        await p.respond(p.take(url, 'DELETE'), {}, 204);
        await p.history([]);
        await pending;
        assert.equal(storage.has(key), false);
        assert.match(p.el('deleteNotice').textContent, include ? /ZIP deleted/ : /ZIP was kept/);
    }
});

test('shared ZIP opens the imported source directly and reports invalid files', async () => {
    const p = page();
    await p.ready({recording: status('IDLE')});
    await p.history([]);
    const upload = () => p.el('sharedFile').onchange({target: {files: [new Blob(['x'])]}});
    let pending = upload();
    await p.respond(p.take('/api/library/shared', 'POST'), {}, 422);
    await pending;
    assert.match(p.el('mobileNotice').textContent, /original simulator ZIP/);
    pending = upload();
    await p.respond(p.take('/api/library/shared', 'POST'), {source: 'received', id: 'run'});
    await p.history([descriptor('other'), {...descriptor('run'), source: 'received', imported: true, directory: '/recordings/shared/run'}]);
    await pending;
    await p.respond(p.take('/api/sessions/run/analysis?source=received'), analysisData);
    assert.equal(activeKey(p), 'received/run');
    assert.equal(p.el('historyImported')['aria-pressed'], 'true');
    assert.equal(historyRows(p).length, 1);
    assert.equal(historyRow(p, 'received/run').children[1].children[1].textContent, 'Received recording');
});

test('phone import blocks active capture and handles conflict or invalid archive without replacing history', async () => {
    const p = page();
    await p.ready();
    const upload = () => p.el('mobileFile').onchange({target: {files: [new Blob(['x'])]}});
    await upload();
    assert.equal(p.requests.some(r => r.url === '/api/library/mobile'), false);
    await p.fresh(status('IDLE'));
    await p.history([]);
    for (const [code, message] of [[409, /Nothing was replaced/], [422, /Invalid mobile archive/]]) {
        const pending = upload();
        await p.respond(p.take('/api/library/mobile', 'POST'), {}, code);
        await pending;
        assert.match(p.el('mobileNotice').textContent, message);
        assert.equal(p.el('importMobile').disabled, false);
    }
});

async function openComparison(p) {
    await p.ready({recording: status('IDLE')});
    await p.history([descriptor('circuit')]);
    // The fastest absolute time is invalid. The second lap reaches the
    // selected position at +0.2 s, not the current lap's +0.1 s.
    const laps = [10234, 9998, 9990, null].map((lapTimeMs, i) => ({
        number: i + 1, startSeconds: 10 * i, endSeconds: 10 * (i + 1),
        complete: i !== 3, valid: i < 2, pit: false, lapTimeMs
    }));
    const evoProgress = [[0, .1], [.1, .11], [.2, .12], [10, .1], [10.1, .105], [10.2, .11],
        [10.3, .12], [20, .1], [20.1, .11], [30, .1], [30.1, .11]];
    await p.respond(p.take('/api/sessions/circuit/analysis'), {
        durationSeconds: 40, nativeWheelSpeeds: true, laps, evoProgress,
        samples: evoProgress.map(([t], i) => [t, 90 + i, i / 10, 0, Math.floor(t / 10)]),
        instruments: evoProgress.map(([t], i) => [t, Math.floor(t / 10), -i / 10, i / 10]),
        trajectory: evoProgress.map(([t, pos], i) =>
            [t, 500 * pos, 0, -i / 10, Math.floor(t / 10), i / 10, null, null, null, Math.floor(t / 10), null, null, 500 * pos]),
        engineRpm: [[0, 4000, 0], [.2, 6000, 0], [10, 6200, 1], [10.1, 6750, 1], [10.2, 5100, 2]],
        gearChanges: [[0, 4], [.1, 5], [10, 4]]
    });
    timeAt(p, .1);
}

test('EVO compares by track position, explains both G markers and removes all references when switched off', async () => {
    const p = page();
    await openComparison(p);
    assert.equal(p.el('analysisLap').value, '1');
    assert.equal(p.el('lapBestTime').textContent, '0:09.998');
    assert.equal(p.el('lapDelta').textContent, '+0.236');
    assert.equal(p.el('lapCompare')['aria-pressed'], 'true');
    assert.equal(p.el('currentDot').textContent, 'Lap №1');
    assert.equal(p.el('bestDotKey').hidden, false);
    assert.equal(p.el('bestDot').textContent, 'Best · №2');
    assert.equal(p.el('solidSeries').textContent, '№1');
    assert.equal(p.el('dashedSeries').textContent, '№2');
    assert.equal(p.el('bestGas').textContent, ' / 50%');
    assert.equal(p.el('bestSpeed').textContent, ' / 95 km/h');
    await p.click('lapCompare');
    assert.equal(p.el('lapCompare')['aria-pressed'], 'false');
    assert.equal(p.el('bestDotKey').hidden, true);
    assert.equal(p.el('seriesKey').hidden, true);
    for (const id of ['bestSpeed', 'bestGas', 'bestBrake']) assert.equal(p.el(id).textContent, '');
    assert.equal(p.el('analysisTime').value, '0.1');
    await p.click('lapCompare');
    await p.click('lapBest');
    assert.equal(p.el('analysisLap').value, '2');
    assert.equal(p.el('analysisTime').value, '10.2');
    assert.equal(p.el('lapCompare').disabled, true);
    assert.equal(p.el('bestDotKey').hidden, true);
    await p.click('lapNext');
    assert.equal(p.el('lapStatus').textContent, 'Invalid lap');
    assert.equal(p.el('lapDelta').textContent, '−0.008');
    assert.equal(p.el('bestDotKey').hidden, false);
    await p.click('lapNext');
    assert.equal(p.el('lapStatus').textContent, 'Partial lap');
    assert.equal(p.el('lapDelta').textContent, '—');
    assert.equal(p.el('lapCompare').disabled, true);
    assert.equal(p.el('bestDotKey').hidden, true);
    assert.equal(p.el('seriesKey').hidden, true);
});

test('EVO engine speed interpolates within one segment and blanks gaps without carrying the previous reading', async () => {
    const p = page();
    await openComparison(p);
    assert.equal(p.el('analysisGear').textContent, '4');
    assert.equal(p.el('engineRpm').textContent, '5000');
    assert.equal(p.el('rpmBar').style.width, '50%');
    timeAt(p, 10.1);
    assert.equal(p.el('engineRpm').textContent, '6750');
    timeAt(p, 10.15);
    assert.equal(p.el('engineRpm').textContent, '—');
    assert.equal(p.el('rpmBar').style.width, '0%');
    timeAt(p, 10.2);
    assert.equal(p.el('engineRpm').textContent, '5100');
});

test('EVO chart controls retain the chosen lap and cursor across zoom, scope, channel and language changes', async () => {
    const p = page();
    await openComparison(p);
    await p.click('scopeAll');
    await p.click('mapWidth200');
    assert.equal(p.el('scopeAll')['aria-pressed'], 'true');
    assert.equal(p.el('signalsPlot')['aria-description'], 'From 0:00.00 to 0:10.00.');
    assert.equal(p.el('speedPlot')['aria-description'], p.el('signalsPlot')['aria-description']);
    await p.click('scopeLocal');
    assert.equal(p.el('scopeLocal')['aria-pressed'], 'true');
    assert.equal(p.el('signalsPlot')['aria-description'], 'From 0:00.00 to 0:00.20.');
    await p.click('toggleGas');
    await p.click('toggleBrake');
    assert.equal(p.el('toggleSpeed').disabled, true);
    assert.equal(p.el('pedalFrame').hidden, true);
    await p.click('toggleBrake');
    await p.click('toggleSpeed');
    assert.equal(p.el('speedFrame').hidden, true);
    assert.equal(p.el('pedalFrame').hidden, false);
    await p.click('replayRate');
    assert.equal(p.el('replayRate').textContent, '2×');
    await p.click('replayRate');
    assert.equal(p.el('replayRate').textContent, '0.5×');
    p.selectLanguage('ru');
    assert.equal(p.el('replayRate').textContent, '0,5×');
    assert.equal(p.el('scopeLocal').textContent, 'Участок 200 м');
    assert.equal(p.el('scopeAll').textContent, 'Весь круг');
    assert.equal(p.el('currentDot').textContent, 'Круг №1');
    assert.equal(p.el('bestDot').textContent, 'Лучший · №2');
    assert.equal(p.el('lapBestTime').textContent, '0:09,998');
    assert.equal(p.el('lapTime').textContent, '0:10,234');
    assert.equal(p.el('analysisTime').value, '0.1');
    assert.equal(p.el('analysisLap').value, '1');
    assert.equal(p.el('toggleBrake').disabled, true);
});

function chooseReference(p, field, value) {
    const select = p.el(field);
    assert.ok(select.children.some(item => item.value === value && !item.disabled), value);
    select.value = value;
    select.onchange({target: select});
}

test('complete invalid laps are selectable without changing the official best, cursor or valid count', async () => {
    const p = page();
    await openComparison(p);
    const choices = p.el('referenceLap');
    assert.equal(choices.children.length, 4); // auto + three complete laps
    assert.match(choices.children[0].textContent, /Best valid · №2/);
    assert.match(choices.children[3].textContent, /invalid/);
    await p.click('lapCompare');
    chooseReference(p, 'referenceLap', '3');
    assert.equal(p.el('lapCompare')['aria-pressed'], 'true');
    assert.equal(p.el('bestGas').textContent, ' / 80%');
    assert.equal(p.el('bestDot').textContent, 'Reference · №3');
    assert.equal(p.el('lapBestTime').textContent, '0:09.998');
    assert.equal(p.el('lapDelta').textContent, '+0.244');
    assert.equal(p.el('analysisTime').value, '0.1');
    assert.equal(String(p.el('lapsValid').textContent), '2');
    p.selectLanguage('ru');
    assert.equal(choices.value, '3');
    assert.match(choices.children[3].textContent, /вне зачёта/);
    timeAt(p, 20.1);
    assert.equal(p.el('lapCompare').disabled, true);
    assert.equal(p.el('bestGas').textContent, '');
    assert.match(p.el('comparisonNote').textContent, /один и тот же/);
    chooseReference(p, 'referenceLap', '');
    assert.equal(p.el('bestDot').textContent, 'Лучший · №2');
    assert.equal(p.el('lapCompare').disabled, false);
    assert.equal(p.el('bestGas').textContent, ' / 50%');
});

function comparisonRecording(start, speed, valid) {
    const samples = [[start, speed, .2, .5, 0], [start + .2, speed + 10, .8, .1, 0]];
    return {
        durationSeconds: start + 10, nativeWheelSpeeds: true, trajectory: [], samples,
        instruments: [[start, 0, -.2, .3], [start + .2, 0, -.5, .4]],
        evoProgress: [[start, .11], [start + .2, .12]],
        laps: [{number: 1, startSeconds: start, endSeconds: start + 10, complete: true, valid,
            pit: false, lapTimeMs: valid ? 10000 : 9400}]
    };
}

async function openTwoRuns(p) {
    const main = descriptor('same', {source: 'mine', track: 'Imola', nativeWheelSpeeds: true, car: 'Porsche'});
    const other = {...main, source: 'friend 1', imported: true, car: 'Mercedes', track: '  IMOLA '};
    await p.ready({recording: status('IDLE')});
    await p.history([main, other, {...other, source: 'other', track: 'Imola Short'},
        {...other, source: 'rally', nativeWheelSpeeds: false}, {...other, source: 'bad', analysisAvailable: false}]);
    await p.respond(p.take('/api/sessions/same/analysis?source=mine'), comparisonRecording(0, 100, true));
    timeAt(p, .1);
    return {main, other};
}

test('an imported lap with the same UUID and lap number stays independent of the primary run', async () => {
    const p = page();
    const {main} = await openTwoRuns(p);
    const sources = p.el('referenceRecording');
    assert.deepEqual(sources.children.map(o => o.value), ['mine/same', 'friend 1/same']);
    assert.match(sources.children[1].textContent, /Imported.*Mercedes/);
    assert.equal(p.requests.filter(r => r.url.includes('friend')).length, 0);
    chooseReference(p, 'referenceRecording', 'friend 1/same');
    const remote = comparisonRecording(70, 180, false);
    remote.laps.push({...remote.laps[0], number: 2, valid: true, pit: true});
    await p.respond(p.take('/api/sessions/same/analysis?source=friend%201'), remote);
    assert.equal(p.el('referenceLap').children.length, 2);
    assert.match(p.el('comparisonNote').textContent, /No valid laps/);
    assert.equal(p.el('lapCompare').disabled, true);
    chooseReference(p, 'referenceLap', '1');
    assert.equal(activeKey(p), 'mine/same');
    assert.equal(p.el('historyMine')['aria-pressed'], 'true');
    assert.equal(p.el('lapCompare')['aria-pressed'], 'true');
    assert.equal(p.el('bestSpeed').textContent, ' / 185 km/h');
    assert.equal(p.el('lapDelta').textContent, '+0.600');
    assert.equal(p.el('dashedSeries').textContent, 'Imported · №1');
    assert.equal(p.el('lapBest').disabled, true);
    await p.click('scopeAll');
    await p.click('mapWidth200');
    p.selectLanguage('ru');
    assert.equal(p.el('bestDot').textContent, 'Загруженные · №1');
    assert.equal(sources.value, 'friend 1/same');
    assert.equal(p.el('analysisTime').value, '0.1');
    await p.click('lapCompare');
    assert.equal(p.el('bestSpeed').textContent, '');
    await p.click('lapCompare');
    assert.equal(p.el('bestSpeed').textContent, ' / 185 км/ч');
    const refresh = p.click('refreshLibrary');
    await p.history([main]);
    await refresh;
    assert.equal(sources.value, 'mine/same');
    assert.equal(p.el('bestSpeed').textContent, '');
    assert.equal(p.el('seriesKey').hidden, true);
});

test('failed and late reference loads never replace the active recording or resurrect a stale overlay', async () => {
    const p = page({honorAbort: false});
    await openTwoRuns(p);
    const url = '/api/sessions/same/analysis?source=friend%201';
    chooseReference(p, 'referenceRecording', 'friend 1/same');
    await p.respond(p.take(url), {}, 404);
    assert.equal(p.el('comparisonRetry').hidden, false);
    assert.equal(activeKey(p), 'mine/same');
    const retry = p.click('comparisonRetry');
    const late = p.take(url);
    chooseReference(p, 'referenceRecording', 'mine/same');
    assert.equal(late.signal.aborted, true);
    await p.respond(late, comparisonRecording(70, 210, true));
    await retry;
    assert.equal(p.el('referenceRecording').value, 'mine/same');
    assert.equal(p.el('bestSpeed').textContent, '');
    chooseReference(p, 'referenceRecording', 'friend 1/same');
    await p.respond(p.take(url), comparisonRecording(70, 210, true));
    assert.equal(p.el('bestSpeed').textContent, ' / 215 km/h');
    chooseReference(p, 'referenceRecording', 'mine/same');
    chooseReference(p, 'referenceRecording', 'friend 1/same');
    const pending = p.take(url);
    await p.fresh(status('RECORDING'));
    assert.equal(pending.signal.aborted, true);
    await p.respond(pending, comparisonRecording(70, 220, true));
    assert.equal(p.el('comparisonPicker').hidden, true);
});

test('two drivers in the same car and lap retain their labels across categories and language changes', async () => {
    const p = page();
    await p.ready({recording: status('IDLE')});
    const main = descriptor('p1', {source: 'mine', track: 'Imola', nativeWheelSpeeds: true, car: 'Porsche', nickname: 'urn'});
    const other = {...main, id: 'p2', source: 'peer', imported: true, nickname: 'Пилот <7>'};
    await p.history([main, other]);
    await p.respond(p.take('/api/sessions/p1/analysis?source=mine'), comparisonRecording(0, 100, true));
    assert.equal(historyRows(p)[0].children[1].children[1].textContent, 'urn');
    const choices = p.el('referenceRecording').children;
    assert.match(choices[0].textContent, /urn/);
    assert.match(choices[1].textContent, /Imported.*Пилот <7>.*Porsche/);
    chooseReference(p, 'referenceRecording', 'peer/p2');
    await p.respond(p.take('/api/sessions/p2/analysis?source=peer'), comparisonRecording(70, 180, true));
    p.selectLanguage('ru');
    assert.equal(p.el('solidSeries').textContent, 'urn · №1');
    assert.equal(p.el('dashedSeries').textContent, 'Пилот <7> · №1');
    assert.equal(p.el('bestDot').textContent, 'Пилот <7> · №1');
    assert.match(p.el('currentDot').textContent, /urn.*№1/);
    assert.equal(activeKey(p), 'mine/p1');
});
