(() => {
    'use strict';
    const el = id => document.getElementById(id);
    let state = 'IDLE', recordingId = null, supported = false, autoEnabled = false, lastStatus = null;
    let application = null, commandRevision = 0, pendingCommand = null;
    let pageAvailable = true, refreshPending = false, applicationPending = false;
    let refreshTimer, applicationTimer, reconnectTimer;
    let refreshController, applicationController;
    let presence = null, reconnectDelay = 500;
    let disconnectTimer = null, alertKind = null, notifiedLimitId;
    const restartHelp = 'Restart RaceLogger.exe and use the new tab. You can leave the game open. Check the last recording in History.';
    let exitPhase = 'none', shutdownPostPending = false, shutdownMonitor = null;
    let labelsLoaded = false, labelsPending = false, labelsRevision = 0, labelsController;
    const labelFields = ['nickname', 'track', 'car'];
    const dirtyLabelFields = new Set();
    let folderPending = false;
    let versionLoaded = false, versionPending = false;
    let deletion = null;
    const analysis = createRecordingAnalysis(request, recordingUrl, downloadSessionDiagnostics, askDelete);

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
        el('toggleAuto').disabled = !available || !supported || (state === 'STOPPING' && !autoEnabled);
        el('finishRecording').hidden = !active;
        el('finishHelp').hidden = !active;
        el('finishRecording').disabled = !available || !recordingId || !active || state === 'STOPPING';
        uiSetText(el('toggleAuto'), autoEnabled ? 'Pause automatic recording' : 'Enable automatic recording');
        el('toggleAuto').setAttribute('aria-pressed', String(autoEnabled));
        renderRecordingLimit();
        el('exit').disabled = !pageAvailable || !application || pendingCommand !== null
            || !['none', 'uncertain'].includes(exitPhase);
        uiSetText(el('exit'), exitPhase === 'uncertain' ? 'Retry exit' : 'Exit application');
        el('downloadDiagnostics').disabled = exitPhase !== 'none' || !['COMPLETED', 'FAILED'].includes(state);
        const editLabels = available && labelsLoaded && !labelsPending;
        for (const name of labelFields) el(name + 'Label').disabled = !editLabels;
        el('applyLabels').disabled = !editLabels;
        el('retryLabels').disabled = !available || labelsPending;
        el('importShared').disabled = el('importMobile').disabled = !available || active || folderPending;
        el('openFolder').disabled = !available || active || folderPending;
        el('folderPath').disabled = !available || active || folderPending;
        el('refreshLibrary').disabled = !available || active || folderPending;
        el('confirmDelete').disabled = !available || active || !deletion?.version || Boolean(deletion.saving);
        if (deletion && !deletion.saving && (active || !available)) {
            cancelDelete();
            uiSetText(el('deleteNotice'), 'Deletion cancelled. Wait until recording has stopped.');
        }
    }

    function closeRecordingAlert() {
        const dialog = el('recordingAlert');
        if (dialog.open) dialog.close();
        alertKind = null;
    }

    function showRecordingAlert(kind) {
        const dialog = el('recordingAlert');
        const offline = kind === 'offline';
        alertKind = kind;
        uiSetText(el('recordingAlertTitle'), offline ? 'Race Logger is not responding'
            : 'Recording stopped and was saved at the 1-hour limit.');
        uiSetText(el('recordingAlertHelp'), offline ? restartHelp
            : 'Enable automatic recording to continue in a new file. If the logger stops responding, restart RaceLogger.exe.');
        uiSetText(el('alertResumeError'), '');
        el('alertResume').hidden = offline;
        if (!dialog.open) dialog.showModal();
    }

    function lostConnection() {
        // The server may disappear before it can report the end of a capture.
        // Do not infer either the reason or a successful save from the browser clock.
        if (disconnectTimer !== null) return;
        disconnectTimer = setTimeout(() => {
            if (!pageAvailable || exitPhase !== 'none') return;
            uiSetText(el('restartHint'), restartHelp);
            el('restartHint').hidden = false;
            showRecordingAlert('offline');
        }, 10000);
    }

    function clearDisconnect() {
        if (disconnectTimer === null) return;
        clearTimeout(disconnectTimer);
        disconnectTimer = null;
        el('restartHint').hidden = true;
        if (alertKind === 'offline') closeRecordingAlert();
    }

    function renderRecordingLimit() {
        const panel = el('recordingLimit');
        const resume = el('resumeAfterLimit');
        // The last completed recording stays in /status while detection waits for the next run.
        const stopped = supported && state === 'COMPLETED' && lastStatus?.timeLimitReached && !autoEnabled;
        panel.hidden = !supported || (!stopped && !['IDLE', 'STARTING', 'RECORDING'].includes(state));
        resume.hidden = !stopped;
        resume.disabled = !stopped || el('toggleAuto').disabled;
        el('alertResume').disabled = resume.disabled;
        if (stopped && notifiedLimitId !== recordingId && pageAvailable && exitPhase === 'none') {
            notifiedLimitId = recordingId;
            showRecordingAlert('limit');
        } else if (!stopped && alertKind === 'limit') closeRecordingAlert();
        if (!stopped) uiSetText(el('limitError'), '');
        if (panel.hidden) return;

        const remaining = lastStatus.recordingLimitSeconds - lastStatus.recording.elapsedSeconds;
        const running = state === 'RECORDING' && lastStatus.recording.recordingId === recordingId
            && Number.isFinite(remaining);
        const soon = running && remaining <= 5 * 60;
        panel.setAttribute('data-warning', String(stopped || soon));
        el('limitCountdown').hidden = !running;
        if (running) {
            const seconds = Math.max(0, Math.ceil(remaining));
            const clock = Math.floor(seconds / 60) + ':' + String(seconds % 60).padStart(2, '0');
            if (el('limitTime').textContent !== clock) el('limitTime').textContent = clock;
        }
        uiSetText(el('limitTitle'), stopped ? 'Recording stopped and was saved at the 1-hour limit.'
            : soon ? 'Recording will stop in 5 minutes or less at the 1-hour limit.'
                : 'Recording stops automatically after 1 hour, including pauses.');
        uiSetText(el('limitHelp'), stopped
            ? 'Enable automatic recording to continue in a new file when the game sends telemetry.'
            : 'Once recording stops, select “Enable automatic recording” to continue in a new file.');
    }

    function automation(value) {
        autoEnabled = value.enabled;
        uiSetText(el('autoState'), autoEnabled ? 'Automatic recording: ON' : 'Automatic recording: PAUSED');
        setServerMessage(el('autoMessage'), value.message);
    }

    async function response(path, method = 'GET', signal, body) {
        const headers = method === 'POST' || method === 'DELETE' ? {'X-Race-Logger': '1'} : {};
        if (body !== undefined) headers['Content-Type'] = 'application/json';
        const result = await fetch(path, {method, signal, cache: 'no-store',
            headers, body: body === undefined ? undefined : JSON.stringify(body)});
        if (!result.ok) {
            const error = new Error('HTTP ' + result.status);
            error.status = result.status;
            throw error;
        }
        return result;
    }

    async function request(path, method = 'GET', signal, body) {
        return (await response(path, method, signal, body)).json();
    }

    // Bound only short control requests, never analysis, downloads, file finalization or shutdown.
    async function controlRequest(path, controller, method = 'GET') {
        const timeout = setTimeout(() => controller.abort(), 5000);
        try {
            return await request(path, method, controller.signal);
        } finally {
            clearTimeout(timeout);
        }
    }

    async function loadVersion() {
        if (!pageAvailable || versionLoaded || versionPending) return;
        versionPending = true;
        try {
            const result = await request('/api/version');
            if (!pageAvailable) return;
            const value = result?.version;
            if (typeof value !== 'string' || !/^[0-9A-Za-z][0-9A-Za-z.+-]{0,40}$/.test(value)) return;
            el('appVersion').textContent = value === 'dev' ? 'dev' : 'v' + value;
            el('appVersion').hidden = false;
            versionLoaded = true;
        } catch {
            // Version is informative, not required for recording or analysis.
        } finally {
            versionPending = false;
        }
    }

    function applyApplication(value) {
        application = value;
        if (value.shuttingDown) observeShutdown(value);
        else if (exitPhase === 'none') {
            uiSetText(el('applicationMessage'), value.desktopMode
                ? 'Closing the last race-logger-urn tab closes the application after {seconds} seconds. Keep a tab open while playing; it can stay in the background.'
                : 'Server mode: closing this tab leaves the server running. Use Exit application to stop it.',
                {seconds: value.closeGraceSeconds});
        }
        buttons();
    }

    async function loadApplication() {
        if (!pageAvailable || exitPhase !== 'none' || applicationPending) return;
        applicationPending = true;
        applicationController = new AbortController();
        try {
            const value = await controlRequest('/api/application', applicationController);
            if (pageAvailable) applyApplication(value);
        } catch (error) {
            if (pageAvailable && exitPhase === 'none' && !application) {
                uiSetText(el('applicationMessage'), 'Application controls unavailable. Reconnecting…');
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

    function recordingUrl(id, source) {
        return (source ? '/api/library/' + encodeURIComponent(source) : '/api')
            + '/sessions/' + encodeURIComponent(id);
    }

    const downloadKey = url => 'race-logger.imported-name.' + url;
    function rememberZip(url, file) {
        try {
            if (file.name) window.localStorage.setItem(downloadKey(url), file.name);
            else window.localStorage.removeItem(downloadKey(url));
        } catch { /* Optional hint only. The server independently verifies the contents. */ }
    }

    function cancelDelete() {
        if (!deletion || deletion.saving) return;
        deletion = null;
        if (el('deleteDialog').open) el('deleteDialog').close();
        folderPending = false;
        buttons();
    }

    async function deletionError(error) {
        const messages = {
            404: 'Recording not found. The history has been refreshed.',
            409: 'The recording changed or could not be verified. No files were deleted.',
            423: 'Deletion cancelled. Wait until recording has stopped.'
        };
        uiSetText(el('deleteNotice'), messages[error.status] || 'Could not finish deleting the recording. Check the files and folder permissions.');
        if (pageAvailable && exitPhase === 'none') await analysis.refreshHistory();
    }

    async function askDelete(entry, label) {
        if (deletion || el('refreshLibrary').disabled || !entry.source) return;
        const pending = {entry, url: recordingUrl(entry.id, entry.source)};
        deletion = pending;
        folderPending = true;
        buttons();
        try { pending.name = window.localStorage.getItem(downloadKey(pending.url)); } catch { /* No hint. */ }
        uiSetText(el('deleteNotice'), pending.name ? 'Checking the ZIP in Downloads…' : '');
        try {
            const hint = pending.name ? '?downloadName=' + encodeURIComponent(pending.name) : '';
            const preview = await request(pending.url + '/deletion' + hint);
            if (deletion !== pending) return;
            el('deleteLabel').textContent = label;
            el('deleteDirectory').textContent = preview.directory;
            el('deleteFiles').replaceChildren(...preview.files.map(name => {
                const item = document.createElement('li');
                item.textContent = name;
                return item;
            }));
            uiSetText(el('deleteNotice'), '');
            pending.version = preview.version;
            pending.download = preview.download;
            el('downloadChoice').hidden = !preview.download;
            el('deleteDownload').checked = false;
            el('downloadPath').textContent = preview.download?.path || '';
            el('downloadKept').hidden = Boolean(preview.download) || !(pending.name || entry.mobile ||
                (entry.imported && (entry.directory || '').split(/[\\/]/).at(-2) === 'shared'));
            buttons();
            el('deleteDialog').showModal();
        } catch (error) {
            if (deletion !== pending) return;
            cancelDelete();
            await deletionError(error);
        }
    }

    el('cancelDelete').onclick = cancelDelete;
    el('deleteDialog').oncancel = event => { event.preventDefault(); cancelDelete(); };
    el('confirmDelete').onclick = async () => {
        if (!deletion?.version || deletion.saving || el('confirmDelete').disabled) return;
        const pending = deletion;
        pending.saving = true;
        el('deleteDialog').close();
        buttons();
        try {
            const removeZip = pending.download && el('deleteDownload').checked;
            const params = removeZip ? '&downloadName=' + encodeURIComponent(pending.name)
                + '&downloadVersion=' + encodeURIComponent(pending.download.version) : '';
            await response(pending.url + '?version=' + encodeURIComponent(pending.version) + params, 'DELETE');
            try { window.localStorage.removeItem(downloadKey(pending.url)); } catch { /* Storage disabled. */ }
            uiSetText(el('deleteNotice'), removeZip ? 'Recording and downloaded ZIP deleted.'
                : pending.name ? 'Recording deleted. The downloaded ZIP was kept.' : 'Recording deleted.');
            await analysis.removed(pending.entry);
        } catch (error) {
            await deletionError(error);
        } finally {
            deletion = null;
            folderPending = false;
            buttons();
        }
    };

    async function loadLabels() {
        if (!pageAvailable || exitPhase !== 'none' || !el('recordingNames').open || labelsPending
                || (labelsLoaded && dirtyLabelFields.size > 0)) return;
        const revision = ++labelsRevision;
        labelsPending = true;
        labelsController = new AbortController();
        el('retryLabels').hidden = true;
        uiSetText(el('labelsNotice'), 'Loading recording names…');
        buttons();
        try {
            const labels = await request('/api/recording/labels', 'GET', labelsController.signal);
            if (!pageAvailable || exitPhase !== 'none' || revision !== labelsRevision) return;
            for (const name of labelFields) {
                if (!dirtyLabelFields.has(name)) el(name + 'Label').value = labels[name] || '';
            }
            labelsLoaded = true;
            uiSetText(el('labelsNotice'), dirtyLabelFields.size ? 'Changes are not applied yet.' : '');
        } catch (error) {
            if (!pageAvailable || exitPhase !== 'none' || revision !== labelsRevision) return;
            uiSetText(el('labelsNotice'), 'Could not load recording names: {reason}', () => ({reason: uiText(error.message)}));
            el('retryLabels').hidden = false;
        } finally {
            labelsPending = false;
            buttons();
            if (pageAvailable && exitPhase === 'none' && revision !== labelsRevision) loadLabels();
        }
    }

    function saveLabels() {
        if (!pageAvailable || exitPhase !== 'none' || pendingCommand !== null || !labelsLoaded || labelsPending) return;
        const labels = {track: el('trackLabel').value, car: el('carLabel').value};
        if (labels.track.length > 128 || labels.car.length > 128) {
            uiSetText(el('labelsNotice'), 'Track and car must each contain at most 128 characters.');
            return;
        }
        // A tab editing only the track or car must not overwrite a newer nickname from another tab.
        if (dirtyLabelFields.has('nickname')) {
            labels.nickname = el('nicknameLabel').value;
            if (labels.nickname.length > 32) {
                uiSetText(el('labelsNotice'), 'Use at most 32 characters for the driver nickname.');
                return;
            }
        }
        return mutate('/api/recording/labels', saved => {
            for (const name of labelFields) el(name + 'Label').value = saved[name] || '';
            dirtyLabelFields.clear();
            uiSetText(el('labelsNotice'), 'Applied to future recordings. Current and saved recordings keep their names.');
        }, {body: labels, noticeId: 'labelsNotice', errorText: error => error.status === 400
            ? 'Use printable characters only. The nickname allows 32 characters and the track and car allow 128 each.'
            : 'Could not apply recording names: {reason}'});
    }

    function renderRecording(data) {
        const recording = data.recording;
        lastStatus = data;
        state = recording.state;
        recordingId = recording.recordingId;
        analysis.recordingChanged(recording);
        supported = data.captureSupported;
        if (data.simulator) {
            uiSetText(el('simulatorCaption'), '{simulator} / Local telemetry', {simulator: data.simulator});
            document.title = 'race-logger-urn | ' + data.simulator;
        } else {
            uiSetText(el('simulatorCaption'), supported && data.autoRecording.enabled
                ? 'Waiting for Assetto Corsa Rally or EVO' : 'Local telemetry');
            document.title = 'race-logger-urn';
        }
        automation(data.autoRecording);
        uiSetText(el('state'), state);
        setServerMessage(el('message'), supported ? recording.message
            : 'Capture requires Windows x64; existing files can still be exported.');
        renderMeasurements(recording);
        buttons();
    }

    function renderMeasurements(recording) {
        const diagnostics = recording.diagnostics;
        showCaptureQuality(el('captureQuality'), ['RECORDING', 'STOPPING'].includes(recording.state) ? diagnostics : null);
        for (const [id, value] of Object.entries({samples: recording.samples, gaps: recording.estimatedGaps,
            unstable: recording.unstableReads, resets: recording.discontinuities, drops: diagnostics.queueDrops})) {
            el(id).textContent = value;
        }
        const elapsed = recording.elapsedSeconds;
        el('rate').textContent = uiNumber(elapsed > 0 ? recording.samples / elapsed : 0);
        el('captureRate').textContent = uiNumber(elapsed > 0 ? diagnostics.capturedSamples / elapsed : 0);
        el('pollRate').textContent = uiNumber(elapsed > 0 ? diagnostics.readTiming.count / elapsed : 0);
        const expected = diagnostics.capturedSamples + recording.estimatedGaps;
        el('loss').textContent = uiNumber(expected > 0 ? 100 * recording.estimatedGaps / expected : 0, 2);
        el('timer').textContent = uiText(diagnostics.requestedWaitNanos
            ? 'Timer: {mode} / requested wait {wait} µs' : 'Timer: {mode}', {
            mode: uiText(diagnostics.timerMode), wait: uiNumber(diagnostics.requestedWaitNanos / 1000, 0)
        });
        el('queuePeak').textContent = diagnostics.queueHighWater + ' / ' + diagnostics.queueCapacity;
        el('interval').textContent = uiNumber(diagnostics.sampleIntervalTiming.count
            ? diagnostics.sampleIntervalTiming.p50Nanos / 1e6 : undefined, 3);
        el('wait').textContent = uiNumber(diagnostics.waitTiming.count ? diagnostics.waitTiming.p95Nanos / 1e6 : undefined, 3);
        el('readTime').textContent = uiNumber(diagnostics.readTiming.count ? diagnostics.readTiming.meanNanos / 1000 : undefined, 3);
        el('writeTime').textContent = uiNumber(diagnostics.writeTiming.count ? diagnostics.writeTiming.meanNanos / 1000 : undefined, 3);
        const frame = state === 'RECORDING' ? recording.latest : null;
        el('speed').textContent = uiNumber(frame?.speedKmh);
        el('gas').textContent = uiNumber(frame?.gas * 100, 0);
        el('brake').textContent = uiNumber(frame?.brake * 100, 0);
        el('rpm').textContent = uiNumber(frame?.rpm, 0);
        const cleared = frame?.gearRaw === 0 && !frame.rpm && !frame.speedKmh && !frame.gas &&
            !frame.brake && !frame.steeringRaw && !frame.fuel;
        el('gear').textContent = cleared ? '—' : gearLabel(frame?.gearRaw);
        el('steering').textContent = uiNumber(frame?.steeringRaw, 3);
        el('fuel').textContent = uiNumber(frame?.fuel);
    }

    async function refresh() {
        if (refreshPending || !pageAvailable || exitPhase !== 'none') return;
        refreshPending = true;
        const revision = commandRevision;
        refreshController = new AbortController();
        try {
            if (pendingCommand !== null) return;
            let data;
            try {
                data = await controlRequest('/api/status', refreshController);
            } catch {
                if (!currentRefresh(revision)) return;
                lostConnection();
                supported = false;
                state = 'OFFLINE';
                analysis.hide();
                uiSetText(el('state'), state);
                uiSetText(el('message'), 'No connection to the local server. Reconnecting…');
                buttons();
                return;
            }
            if (!currentRefresh(revision)) return;
            clearDisconnect();
            renderRecording(data);
        } catch (error) {
            // A rendering failure does not mean that the application has stopped.
            console.error(error);
            uiSetText(el('message'), 'The dashboard could not display the recording status. Reload this tab.');
        } finally {
            refreshPending = false;
            scheduleRefresh();
        }
    }

    async function mutate(path, apply, {debug = false, quick = false, body, noticeId = 'notice', errorText = () => '{reason}'} = {}) {
        if (!pageAvailable || exitPhase !== 'none' || pendingCommand !== null
                || (debug && application?.debugControls !== true)) return;
        const revision = ++commandRevision;
        pendingCommand = revision;
        if (path === '/api/recording/start') analysis.hide();
        buttons();
        uiSetText(el(noticeId), '');
        try {
            const result = quick ? await controlRequest(path, new AbortController(), 'POST')
                : await request(path, 'POST', undefined, body);
            if (pageAvailable && exitPhase === 'none' && revision === commandRevision) apply(result);
        } catch (error) {
            if (pageAvailable && exitPhase === 'none' && revision === commandRevision) {
                uiSetText(el(noticeId), errorText(error), () => ({reason: uiText(error.message)}));
            }
        } finally {
            if (pendingCommand === revision) pendingCommand = null;
            buttons();
            scheduleRefresh(0);
        }
    }

    function manual(action) {
        return mutate('/api/recording/' + action, recording => {
            state = recording.state;
            recordingId = recording.recordingId;
            analysis.recordingChanged(recording);
            uiSetText(el('state'), state);
            setServerMessage(el('message'), recording.message);
            automation({enabled: false, message: 'Manual control paused automatic recording. Enable it to resume session detection.'});
        }, {debug: true});
    }

    function finishCurrentRecording() {
        if (!recordingId || state === 'STOPPING') return;
        return mutate('/api/recordings/' + encodeURIComponent(recordingId) + '/finish', recording => {
            state = recording.state;
            recordingId = recording.recordingId;
            analysis.recordingChanged(recording);
            uiSetText(el('state'), state);
            setServerMessage(el('message'), recording.message);
            automation({enabled: false, message:
                'Automatic recording paused by Finish. Enable it after the recording closes.'});
        }, {errorText: error => error.status === 409
            ? 'This recording has ended, is stopping or has changed. Refresh the recording status.'
            : 'Could not finish the recording: {reason}'});
    }

    function stopReadRequests() {
        clearDisconnect();
        closeRecordingAlert();
        analysis.hide();
        clearTimeout(refreshTimer);
        clearTimeout(applicationTimer);
        refreshController?.abort();
        applicationController?.abort();
        labelsRevision++;
        labelsController?.abort();
    }

    function renderShutdown(stateLabel, title, message) {
        el('shutdownPanel').hidden = false;
        uiSetText(el('shutdownTitle'), title);
        uiSetText(el('shutdownMessage'), message);
        uiSetText(el('state'), stateLabel);
        uiSetText(el('presenceMessage'), '');
        buttons();
    }

    function unconfirmedShutdown() {
        if (exitPhase === 'finished') return;
        exitPhase = 'uncertain';
        renderShutdown('UNCONFIRMED', 'Shutdown not confirmed',
            'The connection was lost before the recorder confirmed completion. Retry if the application is still running.');
    }

    async function waitForShutdown() {
        if (!pageAvailable || exitPhase !== 'draining' || shutdownPostPending || shutdownMonitor) return;
        const controller = new AbortController();
        shutdownMonitor = controller;
        try {
            const result = await request('/api/application?wait=true', 'GET', controller.signal);
            if (!controller.signal.aborted && exitPhase !== 'finished') {
                if (result.shutdownResult) observeShutdown(result);
                else unconfirmedShutdown();
            }
        } catch (error) {
            if (!controller.signal.aborted) unconfirmedShutdown();
        } finally {
            if (shutdownMonitor === controller) shutdownMonitor = null;
        }
    }

    function observeShutdown(value) {
        if (exitPhase === 'finished') return;
        if (exitPhase !== 'draining') {
            commandRevision++;
            pendingCommand = null;
            stopReadRequests();
            clearTimeout(reconnectTimer);
        }
        switch (value.shutdownResult) {
            case 'FINISHED':
                exitPhase = 'finished';
                renderShutdown('CLOSED', 'Shutdown complete', 'You can close this tab.');
                break;
            case 'RECORDING_FAILED':
                exitPhase = 'finished';
                renderShutdown('CLOSED', 'Recording ended with an error',
                    'You can close this tab. Check the application log before using the last recording.');
                break;
            case 'CLEANUP_FAILED':
                exitPhase = 'finished';
                renderShutdown('ERROR', 'Shutdown failed',
                    'The recorder could not confirm that its files were closed. Check the application log.');
                break;
            default:
                exitPhase = 'draining';
                renderShutdown('CLOSING', 'Finishing and closing', 'Waiting for the recorder to finish writing its files.');
                waitForShutdown();
        }
    }

    async function exitApplication() {
        if (!pageAvailable || !application || shutdownPostPending || pendingCommand !== null
                || !['none', 'uncertain'].includes(exitPhase)) return;
        const revision = ++commandRevision;
        pendingCommand = revision;
        shutdownPostPending = true;
        exitPhase = 'requesting';
        stopReadRequests();
        clearTimeout(reconnectTimer);
        renderShutdown('CLOSING', 'Requesting shutdown', 'Asking the application to finish the current recording and close.');
        try {
            const result = await request('/api/application/shutdown?wait=true', 'POST');
            if (result.shuttingDown) observeShutdown(result);
            else unconfirmedShutdown();
        } catch (error) {
            if (exitPhase === 'requesting') unconfirmedShutdown();
        } finally {
            shutdownPostPending = false;
            if (pendingCommand === revision) pendingCommand = null;
            if (exitPhase === 'draining') waitForShutdown();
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
                uiSetText(el('presenceMessage'), '');
            };
            socket.onmessage = event => {
                if (presence !== socket || !pageAvailable) return;
                try { applyApplication(JSON.parse(event.data)); } catch (ignored) { /* Ignore unrelated frames. */ }
            };
            socket.onclose = () => {
                if (presence !== socket) return;
                presence = null;
                if (!pageAvailable) return;
                if (exitPhase !== 'none') return; // The HTTP result remains authoritative after a lost WebSocket.
                uiSetText(el('presenceMessage'), 'Connection to the application interrupted. Reconnecting…');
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

    function responseFilename(result, fallback) {
        const disposition = result.headers.get('Content-Disposition') || '';
        const extended = /(?:^|;)\s*filename\*\s*=\s*(?:"([^"]*)"|([^;]*))/i.exec(disposition);
        if (extended) {
            const encoded = /^(?:UTF-8|US-ASCII)'[^']*'(.*)$/i.exec((extended[1] ?? extended[2]).trim());
            if (encoded) {
                try { return decodeURIComponent(encoded[1]) || fallback; } catch (ignored) { /* Use the plain name or descriptor. */ }
            }
        }
        const plain = /(?:^|;)\s*filename\s*=\s*(?:"((?:\\.|[^"])*)"|([^;]*))/i.exec(disposition);
        return plain ? (plain[1] === undefined ? plain[2].trim() : plain[1].replace(/\\(.)/g, '$1')) || fallback : fallback;
    }

    async function downloadSessionDiagnostics(id, filename, source) {
        if (!pageAvailable || exitPhase !== 'none') return;
        uiSetText(el('downloadsNotice'), '');
        try {
            const result = await response(recordingUrl(id, source) + '/diagnostics');
            const blob = await result.blob();
            if (pageAvailable && exitPhase === 'none') downloadBlob(blob, responseFilename(result, filename || 'recording-diagnostics.json'));
        } catch (error) {
            if (!pageAvailable || exitPhase !== 'none') return;
            uiSetText(el('downloadsNotice'), error.status === 404
                ? 'This recording has no saved diagnostics JSON. Its CSV is still available.'
                : 'Could not download diagnostics: {reason}', () => ({reason: uiText(error.message)}));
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
    el('finishRecording').onclick = finishCurrentRecording;
    el('toggleAuto').onclick = () => {
        if (el('toggleAuto').disabled) return;
        return mutate('/api/recording/auto/' + !autoEnabled, automation, {
            errorText: error => error.status === 409
                ? 'Wait for the recording to finish before enabling automatic recording' : '{reason}'
        });
    };
    function resumeAfterLimit(noticeId) {
        if (el('resumeAfterLimit').disabled) return;
        return mutate('/api/recording/auto/true', automation, {
            quick: true, noticeId, errorText: () => 'Could not enable automatic recording. Try again.'
        });
    }
    el('resumeAfterLimit').onclick = () => resumeAfterLimit('limitError');
    el('alertResume').onclick = () => resumeAfterLimit('alertResumeError');
    el('dismissRecordingAlert').onclick = closeRecordingAlert;
    el('exit').onclick = exitApplication;
    el('importShared').onclick = () => el('sharedFile').click();
    el('sharedFile').onchange = async event => {
        const file = event.target.files[0];
        event.target.value = '';
        if (!file || el('importShared').disabled) return;
        const notice = el('mobileNotice');
        folderPending = true;
        buttons();
        uiSetText(notice, 'Opening the shared recording…');
        try {
            const response = await fetch('/api/library/shared', {method: 'POST', cache: 'no-store',
                headers: {'Content-Type': 'application/zip', 'X-Race-Logger': '1'}, body: file});
            if (!pageAvailable || exitPhase !== 'none') return;
            if (!response.ok) {
                const errors = {
                    409: 'A different archive already exists for this session. Nothing was replaced.',
                    413: 'The recording exceeds 2 GiB or the shared folder is full.',
                    422: 'Select the original simulator ZIP from Share. For phone files use Import phone ZIP.',
                    423: 'Analysis is unavailable while a recording is active.'
                };
                uiSetText(notice, errors[response.status] || 'Could not open the shared recording.');
                return;
            }
            const result = await response.json();
            rememberZip(recordingUrl(result.id, result.source), file);
            uiSetText(notice, result.duplicate ? 'This recording is already in your history.' : 'Recording added to history.');
            await analysis.refreshHistory(result.source + '/' + result.id);
        } catch {
            if (pageAvailable && exitPhase === 'none') uiSetText(notice, 'Could not open the shared recording.');
        } finally { folderPending = false; buttons(); }
    };
    el('importMobile').onclick = () => el('mobileFile').click();
    el('mobileFile').onchange = async event => {
        const file = event.target.files[0];
        event.target.value = '';
        if (!file || el('importMobile').disabled) return;
        const notice = el('mobileNotice');
        if (file.size > 64 * 1024 * 1024) return uiSetText(notice, 'The mobile ZIP exceeds 64 MiB.');
        folderPending = true;
        buttons();
        uiSetText(notice, 'Checking the mobile archive…');
        try {
            const response = await fetch('/api/library/mobile', {method: 'POST', cache: 'no-store',
                headers: {'Content-Type': 'application/zip', 'X-Race-Logger': '1'}, body: file});
            if (!pageAvailable || exitPhase !== 'none') return;
            if (!response.ok) {
                const errors = {
                    409: 'A different archive already exists for this session. Nothing was replaced.',
                    413: 'The mobile ZIP exceeds 64 MiB.',
                    422: 'Invalid mobile archive. Select the original ZIP exported by Race Logger URN.',
                    423: 'Analysis is unavailable while a recording is active.'
                };
                uiSetText(notice, errors[response.status] || 'Mobile import failed.');
                return;
            }
            const result = await response.json();
            rememberZip(recordingUrl(result.id, 'mobile'), file);
            uiSetText(notice, result.duplicate ? 'This phone recording is already in your history.' : 'Phone recording saved locally.');
            await analysis.refreshHistory('mobile/' + result.id);
        } catch {
            if (pageAvailable && exitPhase === 'none') uiSetText(notice, 'Mobile import failed.');
        } finally { folderPending = false; buttons(); }
    };
    el('folderForm').onsubmit = async event => {
        event.preventDefault();
        if (el('openFolder').disabled) return;
        folderPending = true;
        buttons();
        uiSetText(el('libraryNotice'), 'Opening folder…');
        try {
            const folder = await request('/api/library/folders', 'POST', undefined, {path: el('folderPath').value});
            if (!pageAvailable || exitPhase !== 'none') return;
            uiSetText(el('libraryNotice'), 'Folder added for this application session. New recordings keep their existing output directory.');
            await analysis.refreshHistory(undefined, folder.source);
        } catch (error) {
            if (pageAvailable && exitPhase === 'none') uiSetText(el('libraryNotice'),
                'Could not open folder ({reason}). Use an existing absolute local path; wait until recording has finished.',
                () => ({reason: uiText(error.message)}));
        } finally { folderPending = false; buttons(); }
    };
    el('refreshLibrary').onclick = () => {
        if (!el('refreshLibrary').disabled) return analysis.refreshHistory();
    };
    el('recordingNames').ontoggle = () => { if (el('recordingNames').open) loadLabels(); };
    el('retryLabels').onclick = loadLabels;
    el('labelsForm').onsubmit = event => { event.preventDefault(); return saveLabels(); };
    for (const name of labelFields) el(name + 'Label').oninput = () => {
        if (!pageAvailable || exitPhase !== 'none') return;
        dirtyLabelFields.add(name);
        uiSetText(el('labelsNotice'), 'Changes are not applied yet.');
    };
    window.addEventListener('race-logger-languagechange', () => {
        if (lastStatus) renderMeasurements(lastStatus.recording);
        analysis.render();
    });
    window.addEventListener('pagehide', () => {
        pageAvailable = false;
        commandRevision++;
        pendingCommand = null;
        stopReadRequests();
        clearTimeout(reconnectTimer);
        shutdownMonitor?.abort();
        shutdownMonitor = null;
        const socket = presence;
        presence = null;
        socket?.close(1000, 'Page closed');
    });
    window.addEventListener('pageshow', () => {
        pageAvailable = true;
        connectPresence();
        loadVersion();
        loadApplication();
        if (el('recordingNames').open) loadLabels();
        scheduleRefresh(0);
        if (exitPhase === 'draining') waitForShutdown();
        buttons();
    });
    buttons();
    connectPresence();
    loadVersion();
    loadApplication();
    refresh();
})();
