package de.spraener.prjxp.lpcobol;

import de.spraener.prjxp.common.graph.GraphMetadata;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.PxChunker;
import de.spraener.prjxp.common.model.SymbolMetadata;
import de.spraener.prjxp.common.util.ContentSplitter;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Tiles a CICS BMS mapset file ({@code .bms}) into a {@code bmsMapset} frame plus one
 * {@code bmsMap} chunk per {@code DFHMDI} map.
 *
 * <ul>
 *   <li>The mapset name is the first token of the first {@code DFHMSD} line (upper-cased);
 *       without one it falls back to the file base.</li>
 *   <li>A map starts at its {@code DFHMDI} line and its content runs through the last
 *       {@code DFHMDF} line of that map (fields stay inside the map chunk; no
 *       field-level chunks). The map ends before the next {@code DFHMDI} or before the
 *       final {@code DFHMSD}.</li>
 *   <li>The frame contains every raw line outside the maps — the {@code DFHMSD} header,
 *       its continuation lines and the final {@code DFHMSD}.</li>
 * </ul>
 *
 * <p>BMS line continuations ({@code -} in column 72) need no special handling for
 * chunking: the frame simply takes every line a map does not claim.
 */
public class CobolBmsChunker implements PxChunker {

    public static final int CHUNK_SIZE = 1200;
    public static final String COBOL_CODE_MIME_TYPE = "text/x-cobol-code";
    public static final String MDKEY_CODESECTION = CobolCodeSection.METADATA_KEY;

    private static final int OVERLAP = 100;

    private static final Pattern MAPSET = Pattern.compile(
            "^\\s*([A-Z0-9@#$]+)\\s+DFHMSD\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern MAP = Pattern.compile(
            "^\\s*([A-Z0-9@#$]+)\\s+DFHMDI\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern FIELD = Pattern.compile("\\bDFHMDF\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern DFHMSD = Pattern.compile("\\bDFHMSD\\b", Pattern.CASE_INSENSITIVE);

    @Override
    public boolean matches(File f) {
        return f.getName().toLowerCase(Locale.ROOT).endsWith(".bms");
    }

    @Override
    public Stream<PxChunk> chunk(File f) {
        String content;
        try {
            content = Files.readString(f.toPath(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        String[] rawLines = CobolCodeChunker.stripTrailingEmpty(content.split("\r\n|\r|\n", -1));

        String mapset = mapsetName(rawLines, f);
        List<MapRange> maps = mapRanges(rawLines);

        boolean[] covered = new boolean[rawLines.length];
        for (MapRange map : maps) {
            for (int i = map.start(); i <= map.contentEnd() && i < rawLines.length; i++) {
                covered[i] = true;
            }
        }

        List<PxChunk> chunks = new ArrayList<>();
        ContentSplitter splitter = new ContentSplitter(CHUNK_SIZE, OVERLAP);

        StringBuilder frame = new StringBuilder();
        for (int i = 0; i < rawLines.length; i++) {
            if (!covered[i]) {
                frame.append(rawLines[i]).append('\n');
            }
        }
        if (frame.length() > 0) {
            chunks.addAll(splitter.splitContent(frame, 0, rawLines.length, () -> {
                PxChunk c = newChunk(f, CobolMemberIds.fileScoped(f, mapset), null,
                        CobolCodeSection.BMS_MAPSET, mapset);
                SymbolMetadata.applyClass(c.getMetadata(),
                        CobolCodeSection.BMS_MAPSET.getName(), mapset, mapset);
                c.getMetadata().put(GraphMetadata.GRAPH_NODE, mapset);
                return c;
            }));
        }

        for (MapRange map : maps) {
            String id = CobolMemberIds.bmsMapId(mapset, map.name());
            StringBuilder sb = new StringBuilder();
            for (int i = map.start(); i <= map.contentEnd() && i < rawLines.length; i++) {
                sb.append(rawLines[i]).append('\n');
            }
            chunks.addAll(splitter.splitContent(sb, map.start(), map.contentEnd() + 1, () -> {
                PxChunk c = newChunk(f, CobolMemberIds.fileScoped(f, id), mapset,
                        CobolCodeSection.BMS_MAP, mapset);
                SymbolMetadata.applyClass(c.getMetadata(),
                        CobolCodeSection.BMS_MAP.getName(), id, map.name());
                c.getMetadata().put(GraphMetadata.GRAPH_NODE, id);
                return c;
            }));
        }
        return chunks.stream();
    }

    /** First token of the first {@code DFHMSD} line, upper-cased; file base as fallback. */
    private static String mapsetName(String[] rawLines, File f) {
        for (String line : rawLines) {
            Matcher m = MAPSET.matcher(line);
            if (m.find()) {
                return m.group(1).toUpperCase(Locale.ROOT);
            }
        }
        return CobolMemberIds.fileBase(f);
    }

    /**
     * One entry per {@code DFHMDI}: the map name (first token), the {@code DFHMDI} line
     * and the last {@code DFHMDF} line of the map (or the map end when the map has no
     * {@code DFHMDF}).
     */
    private static List<MapRange> mapRanges(String[] rawLines) {
        List<MapRange> maps = new ArrayList<>();
        String openName = null;
        int openStart = -1;
        int openContentEnd = -1;
        for (int i = 0; i < rawLines.length; i++) {
            String line = rawLines[i];
            Matcher map = MAP.matcher(line);
            if (map.find()) {
                close(maps, openName, openStart, openContentEnd, i - 1);
                openName = map.group(1).toUpperCase(Locale.ROOT);
                openStart = i;
                openContentEnd = -1;
            } else if (openName != null) {
                if (FIELD.matcher(line).find()) {
                    openContentEnd = i;
                }
                // any DFHMSD line after a map has started is the final DFHMSD
                if (DFHMSD.matcher(line).find()) {
                    close(maps, openName, openStart, openContentEnd, i - 1);
                    openName = null;
                }
            }
        }
        close(maps, openName, openStart, openContentEnd, rawLines.length - 1);
        return maps;
    }

    private static void close(List<MapRange> maps, String name, int start, int contentEnd,
                              int mapEnd) {
        if (name == null || start < 0) {
            return;
        }
        int end = contentEnd >= 0 ? contentEnd : Math.max(start, mapEnd);
        maps.add(new MapRange(name, start, end));
    }

    private static PxChunk newChunk(File f, String id, String parent,
                                    CobolCodeSection section, String embeddingPrefix) {
        return PxChunk.create(c -> {
            c.setId(id);
            c.setParent(parent);
            c.setMimeType(COBOL_CODE_MIME_TYPE);
            c.setFile(f.getAbsolutePath());
            c.setEmbeddingPrefix(embeddingPrefix);
            c.getMetadata().put(MDKEY_CODESECTION, section.getName());
        });
    }

    /** A {@code DFHMDI} map: name, start line and last {@code DFHMDF} line (0-based). */
    private record MapRange(String name, int start, int contentEnd) {
    }
}
