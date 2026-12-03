package io.github.falconts50.racelogger.web;

import io.github.falconts50.racelogger.application.desktop.ApplicationLifecycle;
import io.github.falconts50.racelogger.application.desktop.ApplicationStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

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
}
