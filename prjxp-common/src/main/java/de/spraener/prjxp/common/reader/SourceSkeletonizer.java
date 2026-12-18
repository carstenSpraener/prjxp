package de.spraener.prjxp.common.reader;

import java.io.File;

/** Reduces a source file to its declarations (bodies omitted). Provided by language packs. */
public interface SourceSkeletonizer {
    boolean supports(File sourceFile, String ending);

    String skeletonize(File sourceFile) throws Exception;
}
