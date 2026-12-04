package io.github.falconts50.racelogger.infrastructure.simulator;

import java.util.Locale;

public final class WindowsPlatform {
    private WindowsPlatform() {}

    public static boolean isX64() {
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch").toLowerCase(Locale.ROOT);
        return os.startsWith("windows") && (arch.equals("amd64") || arch.equals("x86_64"));
    }
}
