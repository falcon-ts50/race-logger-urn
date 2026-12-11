package io.github.falconts50.racelogger.web;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.info.BuildProperties;

import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class VersionControllerTest {
    @SuppressWarnings("unchecked")
    private static ObjectProvider<BuildProperties> buildProvider(BuildProperties value) {
        ObjectProvider<BuildProperties> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(value);
        return provider;
    }

    @Test
    void exposesVersionFromPackagedBuildInfo() {
        var entries = new Properties();
        entries.setProperty("version", "0.1.3");
        var controller = new VersionController(buildProvider(new BuildProperties(entries)));
        assertThat(controller.version().version()).isEqualTo("0.1.3");
    }

    @Test
    void handlesRunsWithoutMavenGeneratedBuildInfo() {
        var controller = new VersionController(buildProvider(null));
        assertThat(controller.version().version()).isEqualTo("dev");
    }
}
