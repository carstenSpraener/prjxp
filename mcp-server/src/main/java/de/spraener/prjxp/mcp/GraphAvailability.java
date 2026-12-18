package de.spraener.prjxp.mcp;

import de.spraener.prjxp.common.language.LanguagePack;
import de.spraener.prjxp.common.language.LanguagePackRegistry;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.lucene.LuceneEmbeddingStore;
import dev.langchain4j.store.embedding.filter.Filter;
import dev.langchain4j.store.embedding.filter.comparison.IsEqualTo;
import lombok.RequiredArgsConstructor;
import lombok.extern.java.Log;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Explains <em>why</em> the typed code graph is unavailable.
 * <p>
 * The old single message ("Graph nicht verfügbar, bitte reindexieren") is wrong for a
 * documentation project: it has no code graph by design, so a reindex can never produce one.
 * An agent that reads that message burns a full reindex on a 30k-chunk corpus and learns
 * nothing. This service distinguishes the two cases from the project's own chunk MIME types:
 * a project containing a MIME type of a language pack that builds a code graph is merely
 * <em>not indexed yet</em>; every other project simply has <em>no code</em>.
 */
@Service
@ConditionalOnProperty(name = "prjxp.hub.enabled", havingValue = "true")
@RequiredArgsConstructor
@Log
public class GraphAvailability {

    /** Fallback used when the project's content cannot be inspected (never a wrong reindex hint). */
    static final String GENERIC_MESSAGE = "Graph nicht verfügbar, bitte reindexieren";

    private final LuceneEmbeddingStore store;
    private final LanguagePackRegistry languagePacks;

    /**
     * A project-specific reason why the typed code graph cannot be served, or the generic
     * message when the content cannot be inspected.
     */
    public String unavailableReason(String project) {
        try {
            Map<String, Long> chunksByMime = store.countByMetadata(
                    PxChunk.PXCHUNK_MIME_TYPE, projectFilter(project));
            if (chunksByMime.isEmpty()) {
                return "Code-Graph nicht indiziert: für dieses Projekt liegt kein graph.json vor "
                        + "— bitte neu indizieren.";
            }
            Set<String> codeMimes = codeGraphMimes();
            boolean hasCode = chunksByMime.keySet().stream().anyMatch(codeMimes::contains);
            if (hasCode) {
                return "Code-Graph nicht indiziert: das Projekt enthält Code-Dateien, aber kein "
                        + "graph.json — bitte neu indizieren.";
            }
            return "Dieses Projekt enthält keine Code-Dateien (" + summarize(chunksByMime)
                    + "). Der typisierte Code-Graph existiert nur für Code-Projekte. Nutze "
                    + "vectorSearch/grep/readFile für Inhalte und semanticGraphOverview für "
                    + "thematische Nachbarschaft.";
        } catch (RuntimeException e) {
            log.fine("Could not classify project '" + project + "': " + e.getMessage());
            return GENERIC_MESSAGE;
        }
    }

    /** MIME types whose language pack actually builds a typed code graph. */
    private Set<String> codeGraphMimes() {
        return languagePacks.all().stream()
                .filter(GraphAvailability::buildsCodeGraph)
                .map(LanguagePack::mimeType)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    private static boolean buildsCodeGraph(LanguagePack pack) {
        try {
            return pack.codeGraph().isPresent();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static String summarize(Map<String, Long> chunksByMime) {
        String mimes = chunksByMime.keySet().stream()
                .filter(Objects::nonNull)
                .sorted()
                .limit(4)
                .collect(Collectors.joining(", "));
        return mimes.isEmpty() ? "nur Nicht-Code-Inhalte" : mimes;
    }

    private static Filter projectFilter(String project) {
        return new IsEqualTo(PxChunk.PXCHUNK_PROJECT, project);
    }
}
