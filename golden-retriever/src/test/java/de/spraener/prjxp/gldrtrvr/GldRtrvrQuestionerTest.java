package de.spraener.prjxp.gldrtrvr;

import de.spraener.prjxp.common.chat.KIChat;
import de.spraener.prjxp.common.chat.KIChatProvider;
import de.spraener.prjxp.common.config.PrjXPConfig;
import de.spraener.prjxp.common.config.ProjectDefinition;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.retrieval.SearchParams;
import de.spraener.prjxp.common.store.PxChunkDaoProvider;
import de.spraener.prjxp.gldrtrvr.enrichment.GRPromptEnrichment;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link GldRtrvrQuestioner} with mocked collaborators — no Spring context,
 * no network, no real LLM calls.
 *
 * <p>All overloads work: the 1-arg and 2-arg {@code ask} overloads derive the store name
 * from {@code cfg.getActiveProject()} and delegate to the storeName overload
 * {@code ask(storeName, question, chunks, validators)}; {@code askForJavaDoc} formats its
 * template and delegates to the 1-arg overload.
 *
 * <p><b>Mockito varargs note:</b> when no context validator is passed, the production code
 * hands an empty {@code Function[0]} array to {@code GRPromptEnrichment.enrich(...)} and
 * Mockito expands (and thereby drops) it — the recorded invocation has 6 arguments. Stubs
 * and verifications for the no-validator case must therefore carry exactly 6 matchers; a
 * 7th matcher (or a typed {@code any(Function.class)} against the raw array) would never
 * match. With one validator the array is expanded into a single element, so the recorded
 * invocation has 7 arguments, the 7th matcher is {@code any()}, and argument index 6 is
 * the validator itself (not the array).
 */
class GldRtrvrQuestionerTest {
    private final PxChunkDaoProvider chunkDao = mock(PxChunkDaoProvider.class);
    private final KIChatProvider chatProvider = mock(KIChatProvider.class);
    private final GRPromptEnrichment promptEnrichment = mock(GRPromptEnrichment.class);
    private final PrjXPConfig cfg = new PrjXPConfig();
    private final KIChat kiChat = mock(KIChat.class);

    private GldRtrvrQuestioner uut() {
        return new GldRtrvrQuestioner(chunkDao, chatProvider, promptEnrichment, cfg);
    }

    /**
     * Stubs the enrichment for calls <b>without</b> a context validator — exactly 6 matchers,
     * see the class-level varargs note.
     */
    private void stubEnrichmentWithoutValidator(String enrichedContext) {
        when(promptEnrichment.enrich(anyString(), anyString(), anyList(), any(SearchParams.class),
                any(Function.class), any(Function.class)))
                .thenReturn(enrichedContext);
    }

    private void stubDefaultChat(String answer) {
        when(chatProvider.getByName("default")).thenReturn(Optional.of(kiChat));
        when(kiChat.chat(anyString())).thenReturn(answer);
    }

    private static PxChunk testChunk() {
        return PxChunk.create(c -> {
            c.setId("chunk-1");
            c.setFile("src/main/java/com/example/Foo.java");
            c.setContent("class Foo {}");
        });
    }

    // ------------------------------------------------------------------
    // Happy paths via the working storeName overload
    // ------------------------------------------------------------------

    @Test
    void ask_withStoreName_returnsChatAnswer() {
        stubEnrichmentWithoutValidator("ENRICHED-CONTEXT");
        stubDefaultChat("THE-ANSWER");

        String result = uut().ask("my-store", "Wie funktioniert der Retriever?", List.of());

        assertThat(result).isEqualTo("THE-ANSWER");
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(kiChat).chat(prompt.capture());
        assertThat(prompt.getValue())
                .contains("ENRICHED-CONTEXT")
                .contains("FRAGE: Wie funktioniert der Retriever?");
        verify(chatProvider).getByName("default");
    }

    @Test
    void ask_withStoreName_passesGivenStoreNameToEnrichment() {
        stubEnrichmentWithoutValidator("ENRICHED");
        stubDefaultChat("A");

        uut().ask("my-store", "q", List.of());

        ArgumentCaptor<String> store = ArgumentCaptor.forClass(String.class);
        verify(promptEnrichment).enrich(store.capture(), eq("q"), anyList(), any(SearchParams.class),
                any(Function.class), any(Function.class));
        assertThat(store.getValue()).isEqualTo("my-store");
    }

    @Test
    void ask_withPrefetchedChunks_passesThemToEnrichment() {
        stubEnrichmentWithoutValidator("ENRICHED");
        stubDefaultChat("A");
        PxChunk chunk = testChunk();

        String result = uut().ask("my-store", "q", List.of(chunk));

        assertThat(result).isEqualTo("A");
        verify(promptEnrichment).enrich(eq("my-store"), eq("q"), eq(List.of(chunk)), any(SearchParams.class),
                any(Function.class), any(Function.class));
    }

    @Test
    void ask_passesDefaultSearchParamsToEnrichment() {
        stubEnrichmentWithoutValidator("ENRICHED");
        stubDefaultChat("A");

        uut().ask("my-store", "q", List.of());

        ArgumentCaptor<SearchParams> params = ArgumentCaptor.forClass(SearchParams.class);
        verify(promptEnrichment).enrich(anyString(), anyString(), anyList(), params.capture(),
                any(Function.class), any(Function.class));
        assertThat(params.getValue().getMaxResult()).isEqualTo(8);
        assertThat(params.getValue().getMinScore()).isEqualTo(0.85);
    }

    @Test
    void ask_withAcceptingValidator_passesValidatorToEnrichment() {
        Function<String, Boolean> validator = c -> c.length() > 0;
        AtomicReference<Function<String, Boolean>> captured = new AtomicReference<>();
        when(promptEnrichment.enrich(anyString(), anyString(), anyList(), any(SearchParams.class),
                any(Function.class), any(Function.class), any()))
                .thenAnswer(inv -> {
                    // Mockito expands the non-empty varargs array, so argument 6 is the
                    // validator itself, not the array.
                    captured.set(inv.getArgument(6));
                    return "ENRICHED";
                });
        stubDefaultChat("A");

        uut().ask("my-store", "q", List.of(), validator);

        assertThat(captured.get()).isSameAs(validator);
    }

    @Test
    void ask_withRejectingValidator_passesValidatorToEnrichment() {
        Function<String, Boolean> validator = c -> false;
        AtomicReference<Function<String, Boolean>> captured = new AtomicReference<>();
        when(promptEnrichment.enrich(anyString(), anyString(), anyList(), any(SearchParams.class),
                any(Function.class), any(Function.class), any()))
                .thenAnswer(inv -> {
                    captured.set(inv.getArgument(6));
                    return "ENRICHED";
                });
        stubDefaultChat("A");

        uut().ask("my-store", "q", List.of(), validator);

        assertThat(captured.get()).isSameAs(validator);
    }

    @Test
    void ask_promptFormatterBuildsJavaDocArchitectPrompt() {
        when(promptEnrichment.enrich(anyString(), anyString(), anyList(), any(SearchParams.class),
                any(Function.class), any(Function.class)))
                .thenAnswer(inv -> {
                    Function<String, String> formatter = inv.getArgument(5);
                    return formatter.apply("RAW-CONTEXT");
                });
        stubDefaultChat("A");

        uut().ask("my-store", "q", List.of());

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(kiChat).chat(prompt.capture());
        assertThat(prompt.getValue())
                .contains("Software-Architekt")
                .contains("KONTEXT AUS DEN PROJEKT-MODULEN")
                .contains("RAW-CONTEXT")
                .contains("FRAGE: q");
    }

    @Test
    void ask_withoutKiChat_throwsNoSuchElementException() {
        when(chatProvider.getByName("default")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> uut().ask("my-store", "q", List.of()))
                .isInstanceOf(NoSuchElementException.class);
    }

    // ------------------------------------------------------------------
    // The 1-arg and 2-arg ask overloads and askForJavaDoc: they derive the store
    // name from cfg.getActiveProject() and delegate to the storeName overload.
    // ------------------------------------------------------------------

    @Test
    void ask_withQuestionOnly_derivesStoreNameFromActiveProject() {
        stubEnrichmentWithoutValidator("ENRICHED-CONTEXT");
        stubDefaultChat("THE-ANSWER");

        String result = uut().ask("Wie funktioniert der Retriever?");

        assertThat(result).isEqualTo("THE-ANSWER");
        ArgumentCaptor<String> store = ArgumentCaptor.forClass(String.class);
        verify(promptEnrichment).enrich(store.capture(), eq("Wie funktioniert der Retriever?"),
                anyList(), any(SearchParams.class), any(Function.class), any(Function.class));
        assertThat(store.getValue()).isEqualTo("cwd");
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(kiChat).chat(prompt.capture());
        assertThat(prompt.getValue())
                .contains("ENRICHED-CONTEXT")
                .contains("FRAGE: Wie funktioniert der Retriever?");
    }

    @Test
    void ask_withQuestionOnly_usesConfiguredActiveProjectName() {
        ProjectDefinition project = new ProjectDefinition();
        project.setName("my-proj");
        cfg.setActiveProject("my-proj");
        cfg.setProjects(List.of(project));
        stubEnrichmentWithoutValidator("ENRICHED");
        stubDefaultChat("A");

        uut().ask("q");

        ArgumentCaptor<String> store = ArgumentCaptor.forClass(String.class);
        verify(promptEnrichment).enrich(store.capture(), eq("q"), anyList(), any(SearchParams.class),
                any(Function.class), any(Function.class));
        assertThat(store.getValue()).isEqualTo("my-proj");
    }

    @Test
    void ask_withQuestionAndPrefetchedChunks_passesChunksToEnrichment_withoutDaoAccess() {
        stubEnrichmentWithoutValidator("ENRICHED");
        stubDefaultChat("A");
        PxChunk chunk = testChunk();

        String result = uut().ask("q", List.of(chunk));

        assertThat(result).isEqualTo("A");
        verify(promptEnrichment).enrich(eq("cwd"), eq("q"), eq(List.of(chunk)),
                any(SearchParams.class), any(Function.class), any(Function.class));
        verifyNoInteractions(chunkDao);
    }

    @Test
    void askForJavaDoc_replacesPlaceholdersInPrompt() {
        stubEnrichmentWithoutValidator("ENRICHED");
        stubDefaultChat("A");

        uut().askForJavaDoc("Erkläre %s in %s", "doStuff()", "com.example.Foo");

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(kiChat).chat(prompt.capture());
        assertThat(prompt.getValue())
                .contains("FRAGE: Erkläre doStuff() in com.example.Foo")
                .doesNotContain("%s");
    }

    @Test
    void ask_withQuestionOnly_andAcceptingValidator_passesValidatorToEnrichment() {
        Function<String, Boolean> validator = c -> c.length() > 0;
        AtomicReference<Function<String, Boolean>> captured = new AtomicReference<>();
        when(promptEnrichment.enrich(anyString(), anyString(), anyList(), any(SearchParams.class),
                any(Function.class), any(Function.class), any()))
                .thenAnswer(inv -> {
                    // Mockito expands the non-empty varargs array, so argument 6 is the
                    // validator itself, not the array.
                    captured.set(inv.getArgument(6));
                    return "ENRICHED";
                });
        stubDefaultChat("A");

        uut().ask("q", validator);

        assertThat(captured.get()).isSameAs(validator);
    }

    @Test
    void ask_withQuestionOnly_andRejectingValidator_passesValidatorToEnrichment() {
        Function<String, Boolean> validator = c -> false;
        AtomicReference<Function<String, Boolean>> captured = new AtomicReference<>();
        when(promptEnrichment.enrich(anyString(), anyString(), anyList(), any(SearchParams.class),
                any(Function.class), any(Function.class), any()))
                .thenAnswer(inv -> {
                    captured.set(inv.getArgument(6));
                    return "ENRICHED";
                });
        stubDefaultChat("A");

        uut().ask("q", validator);

        assertThat(captured.get()).isSameAs(validator);
    }
}
