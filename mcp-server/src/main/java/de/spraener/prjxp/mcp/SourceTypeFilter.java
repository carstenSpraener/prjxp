package de.spraener.prjxp.mcp;

import de.spraener.prjxp.common.language.LanguagePack;
import de.spraener.prjxp.common.language.LanguagePackRegistry;
import de.spraener.prjxp.common.model.PxChunk;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Translates {@code sourceType=code|docs|all} into a MIME filter.
 *
 * <p>The boundary is <em>derived from the language packs</em>: a MIME type is code exactly
 * when a registered pack claims it. Every other MIME type - {@code text/plain},
 * {@code text/markdown}, {@code application/pdf}, and any format added later - is prose.
 * A fixed list here would silently hide whole projects from {@code sourceType=docs} (a
 * pure documentation project with {@code text/plain} chunks was unsearchable), and would
 * have to be edited for every new document format.
 *
 * <p>Without any pack there is no boundary to draw, so no filter is produced rather than a
 * meaningless one.
 */
@Service
@ConditionalOnProperty(name = "prjxp.hub.enabled", havingValue = "true")
@RequiredArgsConstructor
public class SourceTypeFilter {
    public static final String ALL = "all";
    public static final String CODE = "code";
    public static final String DOCS = "docs";

    private final LanguagePackRegistry languagePacks;

    /** Mime filters for the vector search; empty map for {@code all} (and for unknown values). */
    public Map<String, String> mimeFilters(String sourceType) {
        String normalized = sourceType == null ? ALL : sourceType.trim().toLowerCase(Locale.ROOT);
        List<String> codeMimes = codeMimes();
        return switch (normalized) {
            case CODE -> mimeFilter(codeMimes, false);
            case DOCS -> mimeFilter(codeMimes, true);
            default -> Map.of();
        };
    }

    /** The MIME types the loaded language packs claim, sorted for a deterministic filter spec. */
    private List<String> codeMimes() {
        return languagePacks.all().stream()
                .map(LanguagePack::mimeType)
                .filter(StringUtils::isNotBlank)
                .map(String::trim)
                .filter(mime -> !mime.contains("|") && !mime.startsWith("!"))
                .distinct()
                .sorted()
                .toList();
    }

    /**
     * Builds the {@code a|b|c} / {@code !a|b|c} spec understood by the store
     * ({@link PxChunk#PXCHUNK_MIME_TYPE}): equals-any for code, not-equals-any for docs.
     */
    private static Map<String, String> mimeFilter(List<String> codeMimes, boolean negate) {
        if (codeMimes.isEmpty()) {
            return Map.of();
        }
        String spec = String.join("|", codeMimes);
        return Map.of(PxChunk.PXCHUNK_MIME_TYPE, negate ? "!" + spec : spec);
    }
}
