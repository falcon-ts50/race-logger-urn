package io.github.falconts50.racelogger.application.desktop;

import io.github.falconts50.racelogger.configuration.DesktopSettings;
import org.junit.jupiter.api.Test;

import static io.github.falconts50.racelogger.application.desktop.DesktopLifetime.ShutdownReason.*;
import static org.assertj.core.api.Assertions.assertThat;

class DesktopLifetimeTest {
    private static long seconds(long value) { return value * 1_000_000_000L; }
    private static DesktopLifetime desktop() { return new DesktopLifetime(new DesktopSettings(true, 10, 120)); }

    @Test
    void noPageDeadlineBeginsOnlyAfterApplicationReadiness() {
        var lifetime = desktop();
        assertThat(lifetime.expire(seconds(500))).isNull();
        assertThat(lifetime.start(seconds(500))).isTrue();
        assertThat(lifetime.start(seconds(600))).isFalse();
        assertThat(lifetime.expire(seconds(619))).isNull();
        assertThat(lifetime.expire(seconds(620))).isEqualTo(NO_PAGE_CONNECTED);
        assertThat(lifetime.expire(seconds(621))).isNull();
    }

    @Test
    void onlyLastPageStartsCloseGrace() {
        var lifetime = desktop();
        lifetime.start(0);
        lifetime.connect("first");
        lifetime.connect("second");
        lifetime.disconnect("first", seconds(1));
        assertThat(lifetime.expire(seconds(500))).isNull();
        lifetime.disconnect("second", seconds(501));
        assertThat(lifetime.expire(seconds(510))).isNull();
        assertThat(lifetime.expire(seconds(511))).isEqualTo(LAST_PAGE_CLOSED);
    }

    @Test
    void refreshOrReconnectCancelsPreviousCloseDeadline() {
        var lifetime = desktop();
        lifetime.start(0);
        lifetime.connect("old-page");
        lifetime.disconnect("old-page", seconds(1));
        lifetime.connect("new-page");
        assertThat(lifetime.expire(seconds(20))).isNull();
        lifetime.disconnect("old-page", seconds(21));
        assertThat(lifetime.openPages()).isEqualTo(1);
        lifetime.disconnect("new-page", seconds(30));
        assertThat(lifetime.expire(seconds(39))).isNull();
        assertThat(lifetime.expire(seconds(40))).isEqualTo(LAST_PAGE_CLOSED);
    }

    @Test
    void repeatedCloseCallbacksDoNotPostponeShutdown() {
        var lifetime = desktop();
        lifetime.start(0);
        lifetime.connect("page");
        lifetime.disconnect("page", seconds(1));
        lifetime.disconnect("page", seconds(9));
        lifetime.disconnect("unknown", seconds(10));
        assertThat(lifetime.expire(seconds(11))).isEqualTo(LAST_PAGE_CLOSED);
    }

    @Test
    void explicitShutdownIsIdempotentAndRejectsLatePages() {
        var lifetime = desktop();
        lifetime.start(0);
        lifetime.connect("page");
        assertThat(lifetime.requestShutdown(USER_REQUEST)).isTrue();
        assertThat(lifetime.requestShutdown(APPLICATION_STOPPING)).isFalse();
        assertThat(lifetime.connect("too-late")).isFalse();
        assertThat(lifetime.expire(seconds(500))).isNull();
        assertThat(lifetime.reason()).isEqualTo(USER_REQUEST);
    }

    @Test
    void openPageSurvivesLongBackgroundOrComputerSleep() {
        var lifetime = desktop();
        lifetime.start(0);
        lifetime.connect("background-page");
        assertThat(lifetime.expire(seconds(100_000))).isNull();
        assertThat(lifetime.openPages()).isEqualTo(1);
    }

    @Test
    void serverModeNeverExitsBecausePagesDisappear() {
        var lifetime = new DesktopLifetime(new DesktopSettings(false, 10, 120));
        lifetime.start(0);
        assertThat(lifetime.expire(seconds(1000))).isNull();
        lifetime.connect("page");
        lifetime.disconnect("page", seconds(1001));
        assertThat(lifetime.expire(seconds(2000))).isNull();
        assertThat(lifetime.requestShutdown(USER_REQUEST)).isTrue();
    }
}
