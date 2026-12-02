package io.github.falconts50.racelogger.application;

public record AutoRecordingStatus(boolean enabled, State state, String message) {
    public enum State { DISABLED, UNSUPPORTED, WAITING_FOR_GAME, WAITING_FOR_SESSION, DETECTING, RECORDING, PAUSED }
}
