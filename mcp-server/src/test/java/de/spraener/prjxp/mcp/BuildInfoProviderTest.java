package de.spraener.prjxp.mcp;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BuildInfoProviderTest {

    @Test
    void readsVersionAndBuildDateFromTheGeneratedResource() {
        SystemVersion version = new BuildInfoProvider().version();

        assertThat(version.version()).isNotBlank().isNotEqualTo("unknown");
        assertThat(version.buildDate()).isNotBlank().isNotEqualTo("unknown");
    }

    @Test
    void fallsBackToUnknownWhenTheResourceIsMissing() {
        SystemVersion version = new BuildInfoProvider("/missing/prjxp-build-info.properties").version();

        assertThat(version).isEqualTo(new SystemVersion("unknown", "unknown"));
    }
}
