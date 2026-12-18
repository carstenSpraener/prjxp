package de.spraener.prjxp.mcp;

import org.springframework.lang.Nullable;

/**
 * Partial project update. Every {@code null} field means "leave unchanged"; the
 * embedding fields additionally treat {@code ""} as a real value where it is one
 * ({@code embeddingQueryPrompt}, {@code embeddingModel} = "drop the override").
 */
public record ProjectUpdateRequest(
    @Nullable String rootDir,
    @Nullable String chunoWhiteList,
    @Nullable Integer tibedBatchSize,
    @Nullable String prompt,
    @Nullable Boolean fulltext,
    @Nullable Boolean embedDependencies,
    @Nullable String embeddingModel,
    @Nullable String embeddingType,
    @Nullable String embeddingApiBaseURL,
    @Nullable String embeddingApiKey,
    @Nullable Integer embeddingDimension,
    @Nullable Integer embeddingTimeout,
    @Nullable String embeddingQueryPrompt
) {
    /** Backward-compatible form without any embedding override. */
    public ProjectUpdateRequest(@Nullable String rootDir, @Nullable String chunoWhiteList,
                                @Nullable Integer tibedBatchSize, @Nullable String prompt,
                                @Nullable Boolean fulltext, @Nullable Boolean embedDependencies) {
        this(rootDir, chunoWhiteList, tibedBatchSize, prompt, fulltext, embedDependencies,
                null, null, null, null, null, null, null);
    }
}
