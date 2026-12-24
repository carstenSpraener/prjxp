package de.spraener.prjxp.mcp;

import de.spraener.prjxp.common.model.SearchHit;
import de.spraener.prjxp.common.retrieval.ContentLevel;
import de.spraener.prjxp.gldrtrvr.enrichment.GRPromptEnrichment;
import de.spraener.prjxp.mcp.rest.QueryStatsCollector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.lenient;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * The grep surface follows {@code grep -n}, not {@code grep -l}: a caller who knows a text needs
 * its location, so {@code file:line} is the default. The bare file list stays available as
 * {@code contentLevel=names}.
 */
@ExtendWith(MockitoExtension.class)
class PrjxpToolServiceGrepTest {

    @Mock GRPromptEnrichment enrichment;
    @Mock GrepSearchService grepSearchService;
    @Mock ReaderService readerService;
    @Mock SymbolReaderService symbolReaderService;
    @Mock ProjectRegistry projectRegistry;
    @Mock FileListService fileListService;
    @Mock FileGraphService fileGraphService;
    @Mock SemanticGraphService semanticGraphService;
    @Mock de.spraener.prjxp.common.store.PxChunkDaoProvider chunkDaoProvider;
    @Mock GraphSearchService graphSearchService;
    @Mock ConfigCatalogService configCatalogService;
    @Mock QueryStatsCollector queryStats;
    @Mock de.spraener.prjxp.mcp.cache.SearchResultCache searchCache;
    @Mock SourceTypeFilter sourceTypeFilter;

    PrjxpToolService service;

    private static SearchHit fileHit(String file) {
        return new SearchHit("c-" + file, 0.0, file, null, null, null, "grep", Map.of());
    }

    @BeforeEach
    void setUp() {
        service = new PrjxpToolService(enrichment, grepSearchService, readerService, symbolReaderService,
                projectRegistry, fileListService, fileGraphService, semanticGraphService,
                chunkDaoProvider, graphSearchService, configCatalogService, queryStats, searchCache,
                sourceTypeFilter);
        lenient().when(sourceTypeFilter.mimeFilters(any())).thenReturn(java.util.Map.of());
    }

    /**
     * grep -n is the model. Returning only file names forced a second, expensive pass over the
     * file: finding one theorem in a 4 800-line chapter took 40 ranged reads.
     */
    @Test
    void grepDefaultsToFileLineAndTheMatchingLine() {
        SearchHit hit = new SearchHit("a/A.java", 0.0, "a/A.java", 10, 10, "public void run()", "grep", Map.of());
        when(grepSearchService.searchMatches(eq("run"), eq("p"), isNull(), anyInt(), anyBoolean(), eq(GrepMode.SUBSTRING)))
                .thenReturn(new GrepResult(List.of(hit), 1, null));

        String out = service.grep("run", "p", null, null, 20, true, null);

        assertThat(out).isEqualTo("1 hit(s) for \"run\" (mode=substring):\na/A.java:10: public void run()\n");
        // grep is counted by GrepSearchService, not here — no double counting
        verifyNoInteractions(queryStats);
    }

    /**
     * A unit-addressed hit carries the statement in its id ({@code <file>#<label>}). Printing the
     * suffix turns the location into an address: file + '#' + unit is the readChunks id.
     */
    @Test
    void grepShowsTheUnitOfAUnitAddressedHit() {
        SearchHit hit = new SearchHit("ch-der.tex#thm:mvt", 0.0, "ch-der.tex", 3485, 3485,
                "\\begin{thm}[Mean value theorem]", "grep", Map.of());
        when(grepSearchService.searchMatches(eq("mean value"), eq("p"), isNull(), anyInt(), anyBoolean(),
                eq(GrepMode.SUBSTRING))).thenReturn(new GrepResult(List.of(hit), 1, null));

        String out = service.grep("mean value", "p", null, null, 20, true, null);

        assertThat(out).contains("ch-der.tex:3485: \\begin{thm}[Mean value theorem]   [#thm:mvt]");
    }

    @Test
    void grepRendersSynthesizedProseHitWithoutLineAndPointsToReadChunks() {
        SearchHit hit = new SearchHit("sgb_2/BJNR295500003.xml#norm:BJNR295500003BJNE000926126",
                0.0, "sgb_2/BJNR295500003.xml", null, null,
                "Leistungsberechtigte sind ...", "grep", Map.of());
        when(grepSearchService.searchMatches(eq("Leistungsberechtigte"), eq("p"), isNull(), anyInt(),
                anyBoolean(), eq(GrepMode.SUBSTRING)))
                .thenReturn(new GrepResult(List.of(hit), 1, null));

        String out = service.grep("Leistungsberechtigte", "p", null, null, 20, true, null);

        assertThat(out)
                .contains("sgb_2/BJNR295500003.xml: Leistungsberechtigte sind ...")
                .contains("[#norm:BJNR295500003BJNE000926126]")
                .contains("hits without ':line'")
                .contains("readChunks(ids=\"<file>#<unit>\")")
                .doesNotContain("sgb_2/BJNR295500003.xml:1")
                .doesNotContain("offset=1");
    }

    @Test
    void grepWithNamesReturnsTheFileListWithoutLines() {
        when(grepSearchService.searchFiles(eq("run"), eq("p"), isNull(), anyInt(), anyBoolean(), eq(GrepMode.SUBSTRING)))
                .thenReturn(new GrepResult(List.of(fileHit("a/A.java"), fileHit("b/B.java")), 2, null));

        String out = service.grep("run", "p", null, null, 20, true, "names");

        assertThat(out).contains("a/A.java");
        assertThat(out).contains("b/B.java");
        assertThat(out).doesNotContain(":12");
        verify(grepSearchService).searchFiles(eq("run"), eq("p"), isNull(), eq(20), eq(true), eq(GrepMode.SUBSTRING));
    }

    @Test
    void grepFileListWithoutMatchesSaysSo() {
        when(grepSearchService.searchFiles(anyString(), anyString(), isNull(), anyInt(), anyBoolean(),
                eq(GrepMode.SUBSTRING))).thenReturn(new GrepResult(List.of(), 0, null));

        String out = service.grep("zzz", "p", null, null, 20, true, "names");

        assertThat(out).contains("No matches for \"zzz\"");
    }

    @Test
    void grepWithLinesLevelReturnsAnchoredHits() {
        SearchHit lineHit = new SearchHit("c1", 0.0, "a/A.java", 12, 12, "run();", "grep", Map.of());
        when(grepSearchService.searchMatches(anyString(), anyString(), isNull(), anyInt(), anyBoolean(), eq(GrepMode.SUBSTRING)))
                .thenReturn(new GrepResult(List.of(lineHit), 1, null));

        String out = service.grep("run", "p", null, null, 20, true, "lines");

        assertThat(out).contains("a/A.java:12: run();");
        verify(grepSearchService).searchMatches(eq("run"), eq("p"), isNull(), eq(20), eq(true), eq(GrepMode.SUBSTRING));
    }

    @Test
    void grepKeepsTheTruncationNote() {
        when(grepSearchService.searchFiles(anyString(), anyString(), isNull(), anyInt(), anyBoolean(), eq(GrepMode.SUBSTRING)))
                .thenReturn(new GrepResult(List.of(fileHit("a/A.java")), 5,
                        "Note: showing 1 of 5 files with matches; raise 'limit'."));

        String out = service.grep("run", "p", null, null, 20, true, "names");

        assertThat(out).contains("1 of 5 files");
    }

    @Test
    void bothGrepSurfacesShareTheRankedFileList() {
        GrepResult ranked = new GrepResult(List.of(fileHit("a/A.java"), fileHit("b/B.java")), 2, null);
        when(grepSearchService.searchFiles(eq("run"), eq("p"), isNull(), anyInt(), anyBoolean(),
                eq(GrepMode.SUBSTRING))).thenReturn(ranked);

        String annotated = service.grep("run", "p", null, null, 20, true, "names");
        GrepResult registry = service.grepResult("run", "p", null, 20, true, ContentLevel.NAMES);

        assertThat(registry.hits()).isEqualTo(ranked.hits());
        assertThat(annotated).contains("a/A.java").contains("b/B.java");
        verify(grepSearchService, org.mockito.Mockito.times(2))
                .searchFiles(eq("run"), eq("p"), isNull(), eq(20), eq(true), eq(GrepMode.SUBSTRING));
    }

    @Test
    void grepResultLinesUseTheAnchoredSearch() {
        SearchHit lineHit = new SearchHit("c1", 0.0, "a/A.java", 12, 12, "run();", "grep", Map.of());
        when(grepSearchService.searchMatches(eq("run"), eq("p"), isNull(), anyInt(), anyBoolean(),
                eq(GrepMode.SUBSTRING))).thenReturn(new GrepResult(List.of(lineHit), 1, null));

        GrepResult result = service.grepResult("run", "p", null, 20, true, ContentLevel.FULL);

        assertThat(result.hits()).containsExactly(lineHit);
        verify(grepSearchService).searchMatches(eq("run"), eq("p"), isNull(), eq(20), eq(true), eq(GrepMode.SUBSTRING));
    }
}
