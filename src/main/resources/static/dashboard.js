(() => {
    'use strict';
    const el = id => document.getElementById(id);
    const number = (value, digits = 1) => typeof value === 'number' && Number.isFinite(value)
        ? value.toFixed(digits) : '—';
    let state = 'IDLE', supported = false, autoEnabled = false, lastStatus = null;
    let application = null, commandRevision = 0, pendingCommand = null, sessionRefresh = 0;
    let pageAvailable = true, refreshPending = false, applicationPending = false;
    let refreshTimer, applicationTimer, reconnectTimer, shutdownTimer;
    let refreshController, applicationController;
    let presence = null, reconnectDelay = 500;
    let exitPhase = 'none', shutdownConfirmed = false, closedDuringExit = false;

    function currentRefresh(revision) {
        return pageAvailable && exitPhase === 'none' && pendingCommand === null && revision === commandRevision;
    }

    function buttons() {
        const available = pageAvailable && exitPhase === 'none' && pendingCommand === null;
        const active = ['STARTING', 'RECORDING', 'STOPPING'].includes(state);
        const debug = application?.debugControls === true;
        el('debugControls').hidden = !debug;
        el('start').disabled = !available || !debug || active || !supported;
        el('stop').disabled = !available || !debug || !active || state === 'STOPPING';
        el('toggleAuto').disabled = !available || !supported;
        el('toggleAuto').textContent = autoEnabled ? 'Pause automatic recording' : 'Enable automatic recording';
        el('toggleAuto').setAttribute('aria-pressed', String(autoEnabled));
        el('exit').disabled = !pageAvailable || !application || pendingCommand !== null
            || !['none', 'uncertain'].includes(exitPhase);
        el('exit').textContent = exitPhase === 'uncertain' ? 'Retry exit' : 'Exit application';
        el('downloadDiagnostics').disabled = exitPhase !== 'none' || !['COMPLETED', 'FAILED'].includes(state);
    }

    function automation(value) {
        autoEnabled = value.enabled;
        el('autoState').textContent = 'Automatic recording: ' + (autoEnabled ? 'ON' : 'PAUSED');
        el('autoMessage').textContent = value.message;
    }

    async function response(path, method = 'GET', signal) {
        const result = await fetch(path, {method, signal, cache: 'no-store',
            headers: method === 'POST' ? {'X-Race-Logger': '1'} : {}});
        if (!result.ok) {
            const error = new Error('HTTP ' + result.status);
            error.status = result.status;
            throw error;
        }
        return result;
    }

    async function request(path, method = 'GET', signal) {
        return (await response(path, method, signal)).json();
    }

    function applyApplication(value) {
        application = value;
        if (value.shuttingDown) beginShutdown();
        else if (exitPhase === 'none') {
            el('applicationMessage').textContent = value.desktopMode
                ? `Closing the last Race Logger tab closes the application after ${value.closeGraceSeconds} seconds. Keep a tab open while playing; it can stay in the background.`
                : 'Server mode: closing this tab leaves the server running. Use Exit application to stop it.';
        }
        buttons();
    }

    async function loadApplication() {
        if (!pageAvailable || exitPhase !== 'none' || applicationPending) return;
        applicationPending = true;
        applicationController = new AbortController();
        try {
            const value = await request('/api/application', 'GET', applicationController.signal);
            if (pageAvailable) applyApplication(value);
        } catch (error) {
            if (pageAvailable && exitPhase === 'none' && !application) {
                el('applicationMessage').textContent = 'Application controls unavailable. Reconnecting…';
                clearTimeout(applicationTimer);
                applicationTimer = setTimeout(loadApplication, 2000);
            }
        } finally {
            applicationPending = false;
        }
    }

    function scheduleRefresh(delay = 200) {
        clearTimeout(refreshTimer);
        if (pageAvailable && exitPhase === 'none') refreshTimer = setTimeout(refresh, delay);
    }

    async function sessions(revision, signal) {
        const ids = await request('/api/sessions', 'GET', signal);
        if (!currentRefresh(revision)) return;
        el('sessions').replaceChildren();
        for (const id of ids) {
            const item = document.createElement('li'), csv = document.createElement('a');
            csv.textContent = id + '.csv';
            csv.href = '/api/sessions/' + encodeURIComponent(id) + '/export';
            const diagnostics = document.createElement('button');
            diagnostics.type = 'button';
            diagnostics.className = 'download-link';
            diagnostics.textContent = 'Diagnostics JSON';
            diagnostics.onclick = () => downloadSessionDiagnostics(id);
            item.append(csv, diagnostics);
            el('sessions').append(item);
        }
        if (!ids.length) el('sessions').textContent = 'No saved recordings';
    }

    function renderRecording(data) {
        const recording = data.recording, diagnostics = recording.diagnostics;
        lastStatus = data;
        state = recording.state;
        supported = data.captureSupported;
        automation(data.autoRecording);
        el('state').textContent = state;
        el('message').textContent = supported ? recording.message
            : 'Capture requires Windows x64; existing files can still be exported.';
        for (const [id, value] of Object.entries({samples: recording.samples, gaps: recording.estimatedGaps,
            unstable: recording.unstableReads, resets: recording.discontinuities, drops: diagnostics.queueDrops})) {
            el(id).textContent = value;
        }
        const elapsed = recording.elapsedSeconds;
        el('rate').textContent = number(elapsed > 0 ? recording.samples / elapsed : 0);
        el('captureRate').textContent = number(elapsed > 0 ? diagnostics.capturedSamples / elapsed : 0);
        el('pollRate').textContent = number(elapsed > 0 ? diagnostics.readTiming.count / elapsed : 0);
        const expected = diagnostics.capturedSamples + recording.estimatedGaps;
        el('loss').textContent = number(expected > 0 ? 100 * recording.estimatedGaps / expected : 0, 2);
        el('timer').textContent = 'Timer: ' + diagnostics.timerMode + (diagnostics.requestedWaitNanos
            ? ' / requested wait ' + number(diagnostics.requestedWaitNanos / 1000, 0) + ' µs' : '');
        el('queuePeak').textContent = diagnostics.queueHighWater + ' / ' + diagnostics.queueCapacity;
        el('interval').textContent = number(diagnostics.sampleIntervalTiming.count
            ? diagnostics.sampleIntervalTiming.p50Nanos / 1e6 : undefined, 3);
        el('wait').textContent = number(diagnostics.waitTiming.count ? diagnostics.waitTiming.p95Nanos / 1e6 : undefined, 3);
        el('readTime').textContent = number(diagnostics.readTiming.count ? diagnostics.readTiming.meanNanos / 1000 : undefined, 3);
        el('writeTime').textContent = number(diagnostics.writeTiming.count ? diagnostics.writeTiming.meanNanos / 1000 : undefined, 3);
        const frame = state === 'RECORDING' ? recording.latest : null;
        el('speed').textContent = number(frame?.speedKmh);
        el('gas').textContent = number(frame?.gas * 100, 0);
        el('brake').textContent = number(frame?.brake * 100, 0);
        el('rpm').textContent = number(frame?.rpm, 0);
        el('gear').textContent = number(frame?.gearRaw, 0);
        el('steering').textContent = number(frame?.steeringRaw, 3);
        el('fuel').textContent = number(frame?.fuel);
        buttons();
    }

    async function refresh() {
        if (refreshPending || !pageAvailable || exitPhase !== 'none') return;
        refreshPending = true;
        const revision = commandRevision;
        refreshController = new AbortController();
        try {
            if (pendingCommand !== null) return;
            const data = await request('/api/status', 'GET', refreshController.signal);
            if (!currentRefresh(revision)) return;
            renderRecording(data);
            if (Date.now() - sessionRefresh > 2000) {
                sessionRefresh = Date.now();
                await sessions(revision, refreshController.signal);
            }
        } catch (error) {
            if (!currentRefresh(revision)) return;
            supported = false;
            state = 'OFFLINE';
            el('state').textContent = state;
            el('message').textContent = 'No connection to the local server. Reconnecting…';
            buttons();
        } finally {
            refreshPending = false;
            scheduleRefresh();
        }
    }

    async function mutate(path, apply, debug = false) {
        if (!pageAvailable || exitPhase !== 'none' || pendingCommand !== null
                || (debug && application?.debugControls !== true)) return;
        const revision = ++commandRevision;
        pendingCommand = revision;
        buttons();
        el('notice').textContent = '';
        try {
            const result = await request(path, 'POST');
            if (pageAvailable && exitPhase === 'none' && revision === commandRevision) apply(result);
        } catch (error) {
            if (pageAvailable && exitPhase === 'none' && revision === commandRevision) el('notice').textContent = error.message;
        } finally {
            if (pendingCommand === revision) pendingCommand = null;
            buttons();
            scheduleRefresh(0);
        }
    }

    function manual(action) {
        return mutate('/api/recording/' + action, recording => {
            state = recording.state;
            el('state').textContent = state;
            el('message').textContent = recording.message;
            sessionRefresh = 0;
            automation({enabled: false, message: 'Manual control paused automatic recording. Enable it to resume session detection.'});
        }, true);
    }

    function stopReadRequests() {
        clearTimeout(refreshTimer);
        clearTimeout(applicationTimer);
        refreshController?.abort();
        applicationController?.abort();
    }

    function renderShutdown(title, message) {
        el('shutdownPanel').hidden = false;
        el('shutdownTitle').textContent = title;
        el('shutdownMessage').textContent = message;
        el('state').textContent = 'CLOSING';
        el('presenceMessage').textContent = '';
        buttons();
    }

    function connectionClosed() {
        closedDuringExit = true;
        exitPhase = shutdownConfirmed ? 'disconnected' : 'uncertain';
        clearTimeout(shutdownTimer);
        renderShutdown('Connection closed', shutdownConfirmed
            ? 'The shutdown request was accepted and the connection has closed. You can close this tab.'
            : 'The connection closed before shutdown was confirmed. Use Retry exit if the application is still running.');
    }

    async function checkShutdown() {
        if (!pageAvailable || exitPhase !== 'draining') return;
        try {
            await request('/api/application');
            if (pageAvailable && exitPhase === 'draining') shutdownTimer = setTimeout(checkShutdown, 500);
        } catch (error) {
            if (!pageAvailable || exitPhase !== 'draining') return;
            if (error.status) shutdownTimer = setTimeout(checkShutdown, 500);
            else connectionClosed();
        }
    }

    function beginShutdown() {
        shutdownConfirmed = true;
        commandRevision++;
        pendingCommand = null;
        stopReadRequests();
        clearTimeout(reconnectTimer);
        if (closedDuringExit) return connectionClosed();
        exitPhase = 'draining';
        renderShutdown('Finishing and closing', 'Shutdown accepted. Waiting for the recorder to finish saving and for the server connection to close.');
        clearTimeout(shutdownTimer);
        if (pageAvailable) shutdownTimer = setTimeout(checkShutdown, 500);
    }

    async function exitApplication() {
        if (!pageAvailable || !application || pendingCommand !== null || !['none', 'uncertain'].includes(exitPhase)) return;
        const revision = ++commandRevision;
        pendingCommand = revision;
        exitPhase = 'requesting';
        stopReadRequests();
        clearTimeout(reconnectTimer);
        renderShutdown('Requesting shutdown', 'Asking the application to finish the current recording and close.');
        try {
            await request('/api/application/shutdown', 'POST');
            beginShutdown();
        } catch (error) {
            if (!shutdownConfirmed && !closedDuringExit) {
                exitPhase = 'uncertain';
                renderShutdown('Shutdown not confirmed', 'The exit request could not be confirmed (' + error.message
                    + '). The application may already be closing. Use Retry exit if it is still running.');
            }
        } finally {
            if (pendingCommand === revision) pendingCommand = null;
            buttons();
        }
    }

    function scheduleReconnect() {
        clearTimeout(reconnectTimer);
        if (!pageAvailable || exitPhase !== 'none') return;
        reconnectTimer = setTimeout(connectPresence, reconnectDelay);
        reconnectDelay = Math.min(2000, reconnectDelay * 2);
    }

    function connectPresence() {
        if (!pageAvailable || exitPhase !== 'none' || presence) return;
        try {
            const socket = new WebSocket((location.protocol === 'https:' ? 'wss://' : 'ws://')
                + location.host + '/api/application/presence');
            presence = socket;
            socket.onopen = () => {
                if (presence !== socket || !pageAvailable) return;
                reconnectDelay = 500;
                el('presenceMessage').textContent = '';
            };
            socket.onmessage = event => {
                if (presence !== socket || !pageAvailable) return;
                try { applyApplication(JSON.parse(event.data)); } catch (ignored) { /* Ignore unrelated frames. */ }
            };
            socket.onclose = () => {
                if (presence !== socket) return;
                presence = null;
                if (!pageAvailable) return;
                if (exitPhase !== 'none') return connectionClosed();
                el('presenceMessage').textContent = 'Connection to the application interrupted. Reconnecting…';
                scheduleReconnect();
            };
            socket.onerror = () => {}; // Close handles reconnect; no JavaScript heartbeat is needed.
        } catch (error) {
            scheduleReconnect();
        }
    }

    function downloadBlob(blob, filename) {
        const url = URL.createObjectURL(blob), link = document.createElement('a');
        link.href = url;
        link.download = filename;
        document.body.append(link);
        link.click();
        link.remove();
        setTimeout(() => URL.revokeObjectURL(url), 1000);
    }

    async function downloadSessionDiagnostics(id) {
        if (!pageAvailable || exitPhase !== 'none') return;
        el('downloadsNotice').textContent = '';
        try {
            const result = await response('/api/sessions/' + encodeURIComponent(id) + '/diagnostics');
            const blob = await result.blob();
            if (pageAvailable && exitPhase === 'none') downloadBlob(blob, id + '-diagnostics.json');
        } catch (error) {
            if (!pageAvailable || exitPhase !== 'none') return;
            el('downloadsNotice').textContent = error.status === 404
                ? 'This recording has no saved diagnostics JSON. Its CSV is still available.'
                : 'Could not download diagnostics: ' + error.message;
        }
    }

    el('downloadDiagnostics').onclick = () => {
        if (exitPhase !== 'none' || !lastStatus || !['COMPLETED', 'FAILED'].includes(lastStatus.recording.state)) return;
        const id = lastStatus.recording.recordingId;
        if (id) downloadSessionDiagnostics(id);
        else downloadBlob(new Blob([JSON.stringify(lastStatus, null, 2)], {type: 'application/json'}), 'failed-recording-diagnostics.json');
    };
    el('start').onclick = () => manual('start');
    el('stop').onclick = () => manual('stop');
    el('toggleAuto').onclick = () => mutate('/api/recording/auto/' + !autoEnabled, automation);
    el('exit').onclick = exitApplication;
    window.addEventListener('pagehide', () => {
        pageAvailable = false;
        commandRevision++;
        pendingCommand = null;
        stopReadRequests();
        clearTimeout(reconnectTimer);
        clearTimeout(shutdownTimer);
        const socket = presence;
        presence = null;
        socket?.close(1000, 'Page closed');
    });
    window.addEventListener('pageshow', () => {
        pageAvailable = true;
        connectPresence();
        loadApplication();
        scheduleRefresh(0);
        if (exitPhase === 'draining') shutdownTimer = setTimeout(checkShutdown, 500);
        buttons();
    });
    buttons();
    connectPresence();
    loadApplication();
    refresh();
})();
