package io.github.falconts50.racelogger.web;

import io.github.falconts50.racelogger.application.desktop.ApplicationLifecycle;
import io.github.falconts50.racelogger.application.desktop.ApplicationStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.async.DeferredResult;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/application")
public final class ApplicationController {
    private final ApplicationLifecycle application;

    @GetMapping
    public ApplicationStatus status() { return application.status(); }

    @PostMapping("/shutdown")
    public ResponseEntity<ApplicationStatus> shutdown() {
        return ResponseEntity.accepted().body(application.requestShutdown());
    }

    /** Browsers can wait on the initiating request even when their presence WebSocket is unavailable. */
    @PostMapping(value = "/shutdown", params = "wait=true")
    public DeferredResult<ApplicationStatus> shutdownAndWait() {
        application.requestShutdown();
        return waitForShutdown();
    }

    @GetMapping(params = "wait=true")
    public DeferredResult<ApplicationStatus> waitForShutdown() {
        // Local writes may take longer than the servlet container's usual async timeout.
        var response = new DeferredResult<ApplicationStatus>(0L);
        var status = application.status();
        if (status.shuttingDown()) application.awaitShutdownResult().thenAccept(response::setResult);
        else response.setResult(status);
        return response;
    }
}
