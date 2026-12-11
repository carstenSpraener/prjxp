package de.spraener.prjxp.mcp;

import org.springframework.lang.Nullable;

public record ProjectCreateRequest(
    String name,
    String kind,            // "LIVE" or "SNAPSHOT"
    @Nullable String rootDir,
    @Nullable String chunoWhiteList,
    @Nullable Integer tibedBatchSize,
    @Nullable Boolean fulltext,
    @Nullable String embeddingModel,
    @Nullable String embeddingType,
    @Nullable String embeddingApiBaseURL,
    @Nullable String embeddingApiKey,
    @Nullable Integer embeddingDimension,
    @Nullable Integer embeddingTimeout,
    @Nullable String embeddingQueryPrompt
) {
    /** Backward-compatible form without any embedding override. */
    public ProjectCreateRequest(String name, String kind, @Nullable String rootDir,
                                @Nullable String chunoWhiteList, @Nullable Integer tibedBatchSize,
                                @Nullable Boolean fulltext) {
        this(name, kind, rootDir, chunoWhiteList, tibedBatchSize, fulltext,
                null, null, null, null, null, null, null);
    }
}
