package io.github.falconts50.racelogger.application.desktop;

public record ApplicationStatus(boolean desktopMode, boolean debugControls, boolean shuttingDown,
                                int closeGraceSeconds, int startupTimeoutSeconds, int openPages,
                                String shutdownReason, ShutdownResult shutdownResult) {
    public enum ShutdownResult { FINISHED, RECORDING_FAILED, CLEANUP_FAILED }
}
