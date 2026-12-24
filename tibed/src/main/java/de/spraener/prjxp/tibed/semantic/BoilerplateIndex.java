package de.spraener.prjxp.tibed.semantic;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Boilerplate fingerprints collected in one streaming pass: normalized content hash → the
 * files it occurs in. A fingerprint that reaches {@code minFiles} distinct files is
 * boilerplate (page preambles, generated headers, license blocks).
 * <p>
 * Holding the fingerprints instead of the chunks keeps the pass bounded: memory is
 * {@code distinct texts × files per text}, not {@code chunks × content}.
 */
public final class BoilerplateIndex {

    /** One shared bucket for chunks without a file name; it can never reach {@code minFiles} alone. */
    private static final String UNKNOWN_FILE = "\u0000unknown-file";

    private final int minFiles;
    private final Map<String, Set<String>> filesByFingerprint = new HashMap<>();
    private Set<String> boilerplate;

    private BoilerplateIndex(int minFiles) {
        this.minFiles = minFiles;
    }

    public static BoilerplateIndex create(int minFiles) {
        return new BoilerplateIndex(minFiles);
    }

    /** Records one chunk. Blank content is never counted (and never suppressed). */
    public void add(String content, String file) {
        addFingerprint(fingerprintOf(content), file);
    }

    /** Same, for a pass that already computed the fingerprint. */
    public void addFingerprint(String fingerprint, String file) {
        if (fingerprint == null) {
            return;
        }
        String resolvedFile = file == null || file.isBlank() ? UNKNOWN_FILE : file;
        filesByFingerprint.computeIfAbsent(fingerprint, key -> new HashSet<>()).add(resolvedFile);
        boilerplate = null;   // invalidate the derived view
    }

    /** True when no fingerprint reached {@code minFiles} — nothing to suppress. */
    public boolean isEmpty() {
        return qualifying().isEmpty();
    }

    public boolean isBoilerplate(String content) {
        return isBoilerplateFingerprint(fingerprintOf(content));
    }

    /** Same test for a fingerprint collected earlier (streaming passes keep only the hash). */
    public boolean isBoilerplateFingerprint(String fingerprint) {
        if (minFiles <= 0 || fingerprint == null) {
            return false;
        }
        return qualifying().contains(fingerprint);
    }

    /** Number of distinct suppressed texts. */
    public int distinctFingerprints() {
        return qualifying().size();
    }

    /** Number of distinct files the suppressed texts occur in. */
    public int excludedFiles() {
        Set<String> files = new HashSet<>();
        for (String fingerprint : qualifying()) {
            files.addAll(filesByFingerprint.get(fingerprint));
        }
        return files.size();
    }

    private Set<String> qualifying() {
        Set<String> result = boilerplate;
        if (result == null) {
            result = new HashSet<>();
            if (minFiles > 0) {
                for (Map.Entry<String, Set<String>> entry : filesByFingerprint.entrySet()) {
                    if (entry.getValue().size() >= minFiles) {
                        result.add(entry.getKey());
                    }
                }
            }
            boilerplate = result;
        }
        return result;
    }

    /** SHA-256 hex of the whitespace-normalized content, or {@code null} for blank content. */
    public static String fingerprintOf(String content) {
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
