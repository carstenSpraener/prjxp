package de.spraener.prjxp.mcp;

/**
 * The project exists and is indexed, but the configured embedding model no longer matches the
 * model the stored vectors were produced with. Searching would return noise, so the hub refuses
 * instead of pretending the project is searchable.
 */
public class EmbeddingMismatchException extends RuntimeException {

    private final String project;
    private final String configured;
    private final String indexed;

    public EmbeddingMismatchException(String project, String configured, String indexed) {
        super("Project '" + project + "' was indexed with embedding model '" + indexed
                + "' but is configured for '" + configured
                + "'. A full reindex of this project is required.");
        this.project = project;
        this.configured = configured;
        this.indexed = indexed;
    }

    public String getProject() {
        return project;
    }

    public String getConfigured() {
        return configured;
    }

    public String getIndexed() {
        return indexed;
    }
}
