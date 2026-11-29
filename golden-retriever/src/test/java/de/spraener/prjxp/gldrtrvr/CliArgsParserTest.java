package de.spraener.prjxp.gldrtrvr;

import de.spraener.prjxp.common.config.CliArgsParsingEvent;
import de.spraener.prjxp.common.config.PrjXPConfig;
import de.spraener.prjxp.common.errorlog.PxLogService;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.Environment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Tests for {@link CliArgsParser}.
 * <p>
 * Deliberately NOT covered: the {@code -h/--help} branch and the {@code catch} branch of
 * {@code parseArgs} — both end in {@code System.exit(...)} and would terminate the test JVM.
 * Only valid argument combinations (plus unknown tokens that {@code PxDefaultArgsParser}
 * resolves via the Spring {@link Environment}) are exercised.
 */
class CliArgsParserTest {
    private final PxLogService logService = mock(PxLogService.class);
    private final Environment env = mock(Environment.class);
    private final PrjXPConfig cfg = new PrjXPConfig();

    private CliArgsParser uut() {
        return new CliArgsParser(logService, cfg, env);
    }

    private CliArgsParsingEvent event(String... args) {
        return new CliArgsParsingEvent(args, cfg);
    }

    @Test
    void parseArgs_withoutArgs_doesNotThrow() {
        uut().parseArgs(event());

        verifyNoInteractions(logService);
    }

    @Test
    void parseArgs_withInputOption_doesNotThrow() {
        uut().parseArgs(event("-i", "in.jsonl"));

        verifyNoInteractions(logService);
    }

    @Test
    void parseArgs_withQuestionOption_doesNotThrow() {
        uut().parseArgs(event("-q", "Was macht der Golden Retriever?"));

        verifyNoInteractions(logService);
    }

    @Test
    void parseArgs_withBatchSizeOption_doesNotThrow() {
        uut().parseArgs(event("-bs", "100"));

        verifyNoInteractions(logService);
    }

    @Test
    void parseArgs_withProjectSourceOption_doesNotThrow() {
        uut().parseArgs(event("-src", "src/main/java"));

        verifyNoInteractions(logService);
    }

    @Test
    void parseArgs_withLongOptions_doesNotThrow() {
        uut().parseArgs(event("--input", "in.jsonl", "--question", "q", "--batch-size", "10", "--project-source", "src"));

        verifyNoInteractions(logService);
    }

    @Test
    void parseArgs_withLongOptionEqualsForm_doesNotThrow() {
        uut().parseArgs(event("--input=in.jsonl", "--question=foo"));

        verifyNoInteractions(logService);
    }

    @Test
    void parseArgs_withPositionalArgument_doesNotThrow() {
        uut().parseArgs(event("somefile.jsonl"));

        verifyNoInteractions(logService);
    }

    @Test
    void parseArgs_withMixedOptionsAndPositionalArgs_doesNotThrow() {
        uut().parseArgs(event("-i", "in.jsonl", "-q", "q", "-bs", "5", "-src", "src", "extra.txt"));

        verifyNoInteractions(logService);
    }

    @Test
    void parseArgs_unknownLongOptionThatIsSpringProperty_isIgnored() {
        when(env.containsProperty("foo")).thenReturn(true);

        uut().parseArgs(event("--foo"));

        verifyNoInteractions(logService);
    }

    @Test
    void parseArgs_unknownLongOptionWithEqualsThatIsSpringProperty_isIgnored() {
        when(env.containsProperty("foo")).thenReturn(true);

        uut().parseArgs(event("--foo=bar"));

        verifyNoInteractions(logService);
    }

    @Test
    void parseArgs_unknownShortOptionThatIsSpringProperty_isIgnored() {
        when(env.containsProperty("-x")).thenReturn(true);

        uut().parseArgs(event("-x"));

        verifyNoInteractions(logService);
    }

    @Test
    void parseArgs_calledTwice_reusesLazyOptions() {
        CliArgsParser parser = uut();

        parser.parseArgs(event("-i", "a.jsonl"));
        parser.parseArgs(event("-q", "q"));

        verifyNoInteractions(logService);
    }

    @Test
    void parseArgs_doesNotModifyConfig() {
        uut().parseArgs(event("-i", "in.jsonl", "-q", "q"));

        assertThat(cfg.getActiveProjectName()).isEqualTo("cwd");
    }
}
