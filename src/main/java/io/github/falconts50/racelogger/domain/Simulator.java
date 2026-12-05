package io.github.falconts50.racelogger.domain;

public enum Simulator {
    EVO("Assetto Corsa EVO"), RALLY("Assetto Corsa Rally");

    private final String displayName;

    Simulator(String displayName) { this.displayName = displayName; }

    public String displayName() { return displayName; }
}
