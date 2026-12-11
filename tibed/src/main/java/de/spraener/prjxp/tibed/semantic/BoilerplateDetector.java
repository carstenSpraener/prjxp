package de.spraener.prjxp.tibed.semantic;

import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.lucene.VectorChunk;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Detects boilerplate chunks: text that is byte-identical (after whitespace normalization)
 * in at least {@code minFiles} distinct files — page preambles, generated headers, license
 * blocks. Such chunks have near-identical embeddings and would otherwise form large,
 * topic-less clusters in the semantic graph, so they are excluded from it.
 *
 * <p>This is a structural rule, not a project-specific one. Blank or {@code null} content is
 * never suppressed and never counted. A missing file name counts as one shared "unknown"
 * file, so chunks without a file can never trigger suppression on their own.
 */
@Component
public class BoilerplateDetector {

    /** One shared bucket for chunks without a file name; it can never reach {@code minFiles} alone. */
    private static final String UNKNOWN_FILE = "\u0000unknown-file";

    /**
     * @param graphInput       the input without the suppressed chunks, in original order
     * @param excludedChunks   number of suppressed chunks
     * @param distinctFingerprints number of distinct boilerplate texts (normalized)
     * @param excludedFiles    number of distinct files the suppressed chunks come from
     */
    public record Result(List<VectorChunk> graphInput, int excludedChunks,
                         int distinctFingerprints, int excludedFiles) {}

    /**
     * Filters {@code input} to the chunks that belong in the semantic graph.
     *
     * @param input    the graph input (already limited to prose chunks and class frames)
     * @param minFiles a fingerprint qualifies as boilerplate when it occurs in at least this
     *                 many distinct files; {@code <= 0} disables the suppression
     */
    public Result filter(List<VectorChunk> input, int minFiles) {
        if (minFiles <= 0) {
            return new Result(input, 0, 0, 0);
        }

        Map<String, Set<String>> filesByFingerprint = new HashMap<>();
        for (VectorChunk chunk : input) {
            String fingerprint = fingerprintOf(chunk.content());
            if (fingerprint == null) {
                continue;   // blank/null content: never suppress, never count
            }
            filesByFingerprint
                    .computeIfAbsent(fingerprint, key -> new HashSet<>())
                    .add(fileOf(chunk));
        }

        Set<String> boilerplate = new HashSet<>();
        for (Map.Entry<String, Set<String>> entry : filesByFingerprint.entrySet()) {
            if (entry.getValue().size() >= minFiles) {
                boilerplate.add(entry.getKey());
            }
        }
        if (boilerplate.isEmpty()) {
            return new Result(input, 0, 0, 0);
        }

        List<VectorChunk> kept = new ArrayList<>(input.size());
        int excludedChunks = 0;
        Set<String> excludedFiles = new HashSet<>();
        for (VectorChunk chunk : input) {
            if (boilerplate.contains(fingerprintOf(chunk.content()))) {
                excludedChunks++;
                excludedFiles.add(fileOf(chunk));
            } else {
                kept.add(chunk);
            }
        }
        return new Result(kept, excludedChunks, boilerplate.size(), excludedFiles.size());
    }

    /** The chunk's file, or the shared unknown-file bucket when the name is missing/blank. */
    private static String fileOf(VectorChunk chunk) {
        String file = chunk.metadata() == null ? null : chunk.metadata().get(PxChunk.PXCHUNK_FILE);
        return file == null || file.isBlank() ? UNKNOWN_FILE : file;
    }

    /** SHA-256 hex of the whitespace-normalized content, or {@code null} for blank content. */
    private static String fingerprintOf(String content) {
        if (content == null) {
            return null;
        }
        String normalized = content.replaceAll("\\s+", " ").trim();
        return normalized.isEmpty() ? null : sha256Hex(normalized);
    }

    private static String sha256Hex(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
