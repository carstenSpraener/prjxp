package de.spraener.prjxp.common.embedding;

import de.spraener.prjxp.common.config.PrjXPConfig;
import de.spraener.prjxp.common.config.ProjectDefinition;
import dev.langchain4j.model.embedding.EmbeddingModel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Single source of truth for "which embedding model belongs to this project".
 * Both the hub (ingest + query) and the tibed CLI resolve through this class, so
 * an index written by the CLI is queried with exactly the same model.
 *
 * <p>Merge rule: every project field is optional; an absent field inherits the
 * global {@code prjxp.embedding} / {@code prjxp.embeddingStoreLucene} value.
 * The global configuration is never mutated.
 */
@Component
public class ProjectEmbeddingModelResolver {

    private static final Logger log = LoggerFactory.getLogger(ProjectEmbeddingModelResolver.class);

    private final PrjXPConfig cfg;
    private final EmbeddingModelFactory factory;
    /**
     * The application-wide model bean (built from {@code prjxp.embedding}). Reused for every project
     * without an override, so Spring-level overrides (setup wizard, tests, custom beans) keep working.
     */
    private final EmbeddingModel globalModel;
    /** One client per distinct effective configuration (several projects may share a model). */
    private final ConcurrentMap<String, EmbeddingModel> models = new ConcurrentHashMap<>();

    public ProjectEmbeddingModelResolver(PrjXPConfig cfg, EmbeddingModelFactory factory) {
        this(cfg, factory, (EmbeddingModel) null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ProjectEmbeddingModelResolver(PrjXPConfig cfg, EmbeddingModelFactory factory,
                                         org.springframework.beans.factory.ObjectProvider<EmbeddingModel> globalModel) {
        this(cfg, factory, globalModel == null ? null : globalModel.getIfAvailable());
    }

    /** Test/standalone seam: an explicit global model (no Spring ObjectProvider needed). */
    public ProjectEmbeddingModelResolver(PrjXPConfig cfg, EmbeddingModelFactory factory, EmbeddingModel globalModel) {
        this.cfg = cfg;
        this.factory = factory;
        this.globalModel = globalModel;
    }

    /** The profile of the given project (never null; {@code def == null} yields the global profile). */
    public EmbeddingProfile profileOf(ProjectDefinition def) {
        PrjXPConfig.EmbeddingConfig global = cfg.getEmbedding();
        // Parsed (not just stringified): an unknown project type must fail loudly, not fall through.
        String serverType = parseType(mergeType(def == null ? null : def.getEmbeddingType(), global.getType())).name();
        String apiBaseURL = firstNonNull(defValue(def, ProjectDefinition::getEmbeddingApiBaseURL), global.getApiBaseURL());
        String apiKey = firstNonNull(defValue(def, ProjectDefinition::getEmbeddingApiKey), global.getApiKey());
        String modelName = firstNonNull(defValue(def, ProjectDefinition::getEmbeddingModel), global.getModelName());
        Integer projectDimension = def == null ? null : def.getEmbeddingDimension();
        int dimension = projectDimension != null
                ? projectDimension
                : cfg.getEmbeddingStoreLucene().getVectorDimension();
        Integer projectTimeout = def == null ? null : def.getEmbeddingTimeout();
        int timeout = projectTimeout != null ? projectTimeout : global.getTimeout();
        // null inherits the global prompt; "" stays "" (a valid, meaningful value).
        String projectPrompt = def == null ? null : def.getEmbeddingQueryPrompt();
        String queryPrompt = projectPrompt != null
                ? projectPrompt
                : (global.getQueryPrompt() == null ? "" : global.getQueryPrompt());
        boolean inherited = def == null || !def.hasEmbeddingOverride();
        String clientKey = clientKey(serverType, apiBaseURL, modelName, dimension, apiKey);
        return new EmbeddingProfile(serverType, modelName, apiBaseURL, dimension, timeout,
                queryPrompt, clientKey, inherited);
    }

    /** The global profile (fallback for single-project mode / CLI without a project definition). */
    public EmbeddingProfile globalProfile() {
        return profileOf(null);
    }

    /** Cached embedding model for the project's effective configuration. */
    public EmbeddingModel modelFor(ProjectDefinition def) {
        EmbeddingProfile profile = profileOf(def);
        // A project without an override shares the application-wide model bean (Spring overrides,
        // setup wizard and tests all keep influencing the global path).
        if (globalModel != null && !hasModelOverride(def)) {
            return globalModel;
        }
        return models.computeIfAbsent(profile.clientKey(), key -> {
            log.debug("Creating embedding client '{}' (model '{}', {}d)", key, profile.modelName(), profile.dimension());
            return factory.create(effectiveConfig(def));
        });
    }

    /** Drops the cached client for a configuration (config change / tests). */
    public void evict(String clientKey) {
        if (clientKey != null) {
            models.remove(clientKey);
        }
    }

    public void evictAll() {
        models.clear();
    }

    // ------------------------------------------------------------------ effective config

    /**
     * A COPY of the global embedding config with the project overrides applied. The
     * global config is never mutated (several projects resolve concurrently).
     */
    private PrjXPConfig.EmbeddingConfig effectiveConfig(ProjectDefinition def) {
        PrjXPConfig.EmbeddingConfig global = cfg.getEmbedding();
        PrjXPConfig.EmbeddingConfig effective = new PrjXPConfig.EmbeddingConfig();
        effective.setType(parseType(mergeType(defValue(def, ProjectDefinition::getEmbeddingType), global.getType())));
        effective.setApiBaseURL(firstNonNull(defValue(def, ProjectDefinition::getEmbeddingApiBaseURL), global.getApiBaseURL()));
        effective.setApiKey(firstNonNull(defValue(def, ProjectDefinition::getEmbeddingApiKey), global.getApiKey()));
        effective.setModelName(firstNonNull(defValue(def, ProjectDefinition::getEmbeddingModel), global.getModelName()));
        effective.setTimeout(defValue(def, ProjectDefinition::getEmbeddingTimeout) != null
                ? def.getEmbeddingTimeout() : global.getTimeout());
        effective.setMaxSegmentsPerBatch(global.getMaxSegmentsPerBatch());
        effective.setTrustAllCerts(global.isTrustAllCerts());
        effective.setCustomHeaders(global.getCustomHeaders());
        effective.setCustomQueryParams(global.getCustomQueryParams());
        // The provider-level "dimensions" parameter belongs to the global model; applying it
        // to a project model could send an unsupported parameter to that provider.
        effective.setDimensions(def != null && def.hasEmbeddingOverride() ? null : global.getDimensions());
        // The value is irrelevant for the factory (it only embeds documents), keep the
        // effective one for completeness.
        effective.setQueryPrompt(profileOf(def).queryPrompt());
        return effective;
    }

    /**
     * True when the project changes the embedding <em>model</em> (name, provider, dimension or key).
     * A query-prompt-only override keeps using the global model bean — the prompt is applied at
     * query time, not by the model.
     */
    private static boolean hasModelOverride(ProjectDefinition def) {
        return def != null && (def.getEmbeddingModel() != null || def.getEmbeddingType() != null
                || def.getEmbeddingApiBaseURL() != null || def.getEmbeddingApiKey() != null
                || def.getEmbeddingDimension() != null || def.getEmbeddingTimeout() != null);
    }

    private static <T> T defValue(ProjectDefinition def, java.util.function.Function<ProjectDefinition, T> getter) {
        return def == null ? null : getter.apply(def);
    }

    private static <T> T firstNonNull(T value, T fallback) {
        return value != null ? value : fallback;
    }

    private static String mergeType(String projectType, PrjXPConfig.EmbeddingModelType globalType) {
        return projectType != null && !projectType.isBlank()
                ? projectType.trim().toUpperCase(Locale.ROOT)
                : globalType.name();
    }

    private static PrjXPConfig.EmbeddingModelType parseType(String value) {
        try {
            return PrjXPConfig.EmbeddingModelType.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new IllegalArgumentException("Unsupported embedding type '" + value
                    + "' — expected OLLAMA or OPEN_AI");
        }
    }

    /** Stable, secret-free identity of the client configuration. */
    static String clientKey(String serverType, String apiBaseURL, String modelName, int dimension, String apiKey) {
        return serverType + "|" + apiBaseURL + "|" + modelName + "|" + dimension + "|" + digest(apiKey);
    }

    private static String digest(String value) {
        if (value == null || value.isEmpty()) {
            return "none";
        }
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
