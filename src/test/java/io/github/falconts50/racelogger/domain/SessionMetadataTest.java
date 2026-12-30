package io.github.falconts50.racelogger.domain;

import org.junit.jupiter.api.Test;

import static io.github.falconts50.racelogger.domain.SessionMetadata.Origin.*;
import static org.assertj.core.api.Assertions.assertThat;

class SessionMetadataTest {
    @Test
    void nicknameIsOptionalAndSurvivesAllOtherMetadataUpdates() {
        var settings = new SessionMetadata.SteeringSettings(900, true);
        var metadata = SessionMetadata.fromSimulator("Imola", "Porsche").withNickname("  Пилот / 7  ")
                .withOverrides("Test", null).withTyres("Slick", "", "").withSimulatorSteering(settings);

        assertThat(metadata.nickname()).isEqualTo("Пилот / 7");
        var unnamed = new SessionMetadata("Test", "Porsche", USER, SIMULATOR, metadata.tyres(), settings);
        assertThat(metadata.withNickname(null)).isEqualTo(unnamed);
        assertThat(unnamed.nickname()).isEmpty();
        assertThat(metadata.withNickname("Я".repeat(32)).nickname()).isEqualTo("Я".repeat(32));
        for (String invalid : new String[]{"  ", "Пилот\n7", "name\u202e", "x".repeat(66)}) {
            assertThat(metadata.withNickname(invalid)).isEqualTo(unnamed);
        }
    }

    @Test
    void preservesBothFullLengthGameNameFieldsWhenEditingSessionLabels() {
        String driver = "И".repeat(32) + " " + "Ф".repeat(32);
        var metadata = SessionMetadata.fromSimulator("Imola", "Porsche").withNickname(driver);
        assertThat(metadata.withOverrides("Track", "").nickname()).isEqualTo(driver);
        assertThat(metadata.withNickname(driver + "Я").nickname()).isEmpty();
    }

    @Test
    void preservesPrintableUnicodeLabelsAndTheirOriginWithoutEscapingFileNames() {
        SessionMetadata metadata = SessionMetadata.fromSimulator("  Col de la Déroute / 2  ", "Škoda: 130 RS 🏁");

        assertThat(metadata.track()).isEqualTo("Col de la Déroute / 2");
        assertThat(metadata.car()).isEqualTo("Škoda: 130 RS 🏁");
        assertThat(metadata.trackOrigin()).isEqualTo(SIMULATOR);
        assertThat(metadata.carOrigin()).isEqualTo(SIMULATOR);
    }

    @Test
    void absentLabelsAlwaysHaveUnknownOrigin() {
        assertThat(new SessionMetadata(null, "   ", USER, SIMULATOR)).isEqualTo(SessionMetadata.unknown());
        assertThat(SessionMetadata.fromSimulator("\u00a0", "\u2003")).isEqualTo(SessionMetadata.unknown());
    }

    @Test
    void rejectsMalformedOrNonPrintableLabelsWithoutLosingTheOtherField() {
        for (String invalid : new String[]{"stage\n2", "car\tname", "car\0name", "stage\u2028name",
                "stage\u2029name", "name\u202e", "\ud800", "\udc00", "name\uffff"}) {
            SessionMetadata metadata = SessionMetadata.fromSimulator(invalid, "Fiat 131");

            assertThat(metadata.track()).isEmpty();
            assertThat(metadata.trackOrigin()).isEqualTo(UNKNOWN);
            assertThat(metadata.car()).isEqualTo("Fiat 131");
            assertThat(metadata.carOrigin()).isEqualTo(SIMULATOR);
        }
    }

    @Test
    void boundsLabelsWithoutTruncatingIntoAMisleadingName() {
        assertThat(SessionMetadata.fromSimulator("a".repeat(128), "b".repeat(129)))
                .isEqualTo(new SessionMetadata("a".repeat(128), "", SIMULATOR, UNKNOWN));
    }

    @Test
    void overridesAreIndependentAndBlankInputsPreserveSimulatorValues() {
        SessionMetadata simulator = SessionMetadata.fromSimulator("sim-stage", "sim-car");

        assertThat(simulator.withOverrides(" My stage ", null))
                .isEqualTo(new SessionMetadata("My stage", "sim-car", USER, SIMULATOR));
        assertThat(simulator.withOverrides("  ", "My car"))
                .isEqualTo(new SessionMetadata("sim-stage", "My car", SIMULATOR, USER));
        assertThat(SessionMetadata.unknown().withOverrides("Stage", "Car"))
                .isEqualTo(new SessionMetadata("Stage", "Car", USER, USER));
    }

    @Test
    void invalidOverridesDoNotReplaceValidLabels() {
        SessionMetadata simulator = SessionMetadata.fromSimulator("sim-stage", "sim-car");

        assertThat(simulator.withOverrides("x".repeat(129), "invalid\ncar")).isEqualTo(simulator);
    }

    @Test
    void sourcesWithoutMetadataKeepTheExistingContract() throws Exception {
        try (TelemetrySource source = new TelemetrySource() {
            @Override public TelemetryFrame read() { return null; }
            @Override public void close() { }
        }) {
            assertThat(source.metadata()).isEqualTo(SessionMetadata.unknown());
        }
    }
}
