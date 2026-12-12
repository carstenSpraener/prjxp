package de.spraener.prjxp.lpmathematics;

import de.spraener.prjxp.common.language.LanguagePack;
import de.spraener.prjxp.common.model.PxChunker;

import java.io.File;
import java.util.stream.Stream;

/**
 * Language pack for mathematical texts: LaTeX or Markdown lecture notes, textbooks and
 * proofs with intact notation.
 *
 * <p>This is a <em>prose</em> pack: it chunks documents, it does not build a code graph and
 * it ships no retriever. The {@code prose()} flag is what keeps its MIME type on the
 * documentation side of {@code sourceType=code|docs} — without it a mathematics corpus
 * would be classified as code and be invisible for prose searches.
 *
 * <p>The pack knows <em>structure</em> (Definition/Satz/Beweis markers and display math),
 * not a subject. Analysis is the proving ground, not the implementation.
 */
public class MathematicsLanguagePack implements LanguagePack {

    public static final String LANGUAGE = "mathematics";

    /** The single source of truth for this pack's MIME type. */
    public static final String MIME = "text/x-mathematics";

    private final MathematicsChunker chunker = new MathematicsChunker();

    @Override
    public String language() {
        return LANGUAGE;
    }

    @Override
    public String mimeType() {
        return MIME;
    }

    @Override
    public java.util.Set<String> fileExtensions() {
        return java.util.Set.of("tex");
    }

    @Override
    public boolean prose() {
        return true;
    }

    @Override
    public Stream<PxChunker> findPxChunkers(File f) {
        return chunker.matches(f) ? Stream.of(chunker) : Stream.empty();
    }
}
