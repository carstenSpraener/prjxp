package de.spraener.prjxp.common.embedding;

import de.spraener.prjxp.common.config.*;
import dev.langchain4j.http.client.jdk.JdkHttpClient;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.ollama.OllamaEmbeddingModel;
import dev.langchain4j.model.openai.OpenAiEmbeddingModel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.net.ssl.*;
import java.io.IOException;
import java.net.http.HttpClient;
import java.security.*;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.*;

@Component
public class EmbeddingModelFactory {
    private static final Logger log = LoggerFactory.getLogger(EmbeddingModelFactory.class);

    private final ConfigSecretResolver secrets;

    public EmbeddingModelFactory() {
        this(new ConfigSecretResolver(new ConfigFileLocator().getEnvFilePath()));
    }

    public EmbeddingModelFactory(ConfigSecretResolver secrets) { this.secrets = secrets; }

    public EmbeddingModel create(PrjXPConfig.EmbeddingConfig candidate) {
        if (candidate == null || candidate.getType() == null || candidate.getTimeout() <= 0
                || candidate.getMaxSegmentsPerBatch() <= 0) throw new IllegalArgumentException("Invalid embedding configuration");
        String url = resolve(candidate.getApiBaseURL());
        String name = resolve(candidate.getModelName());
        int cap = candidate.getMaxSegmentsPerBatch();
        EmbeddingModel model = switch (candidate.getType()) {
            case OPEN_AI -> OpenAiEmbeddingModel.builder().apiKey(resolveApiKey(candidate.getApiKey())).baseUrl(url).modelName(name)
                    .dimensions(candidate.getDimensions()).timeout(Duration.ofSeconds(candidate.getTimeout()))
                    .customHeaders(resolve(candidate.getCustomHeaders()))
                    .customQueryParams(resolve(candidate.getCustomQueryParams()))
                    .httpClientBuilder(JdkHttpClient.builder().httpClientBuilder(HttpClient.newBuilder()
                            .sslContext(sslContext(candidate.isTrustAllCerts()))))
                    .maxSegmentsPerBatch(cap).build();
            case OLLAMA -> OllamaEmbeddingModel.builder().baseUrl(url).modelName(name)
                    .timeout(Duration.ofSeconds(candidate.getTimeout())).build();
        };
        return new CappedEmbeddingModel(model, cap);
    }

    private String resolve(String value) {
        try { return secrets.resolve(value); }
        catch (IOException error) { throw new IllegalStateException("Cannot read embedding configuration secrets"); }
    }

    /**
     * Resolves the API key for an OpenAI-compatible endpoint. A missing secret must not abort
     * startup: the hub has to come up so the setup wizard (or a corrected {@code .env}) can
     * configure the key. We log a warning and use a placeholder; real embedding requests then
     * fail with the provider's own authentication error. Ollama never needs a key.
     */
    private String resolveApiKey(String value) {
        try {
            return resolve(value);
        } catch (IllegalArgumentException error) {
            String message = String.valueOf(error.getMessage());
            if (!message.startsWith("MISSING_SECRET:")) throw error;
            log.warn("Embedding API key is not set ({}). Starting with a placeholder so the setup wizard stays reachable;"
                    + " embeddings will fail until a key is configured.", message);
            return "dummy";
        }
    }

    private Map<String, String> resolve(Map<String, String> values) {
        Map<String, String> resolved = new LinkedHashMap<>();
        if (values != null) values.forEach((key, value) -> resolved.put(key, resolve(value)));
        return resolved;
    }

    private SSLContext sslContext(boolean insecure) {
        try {
            if (insecure) {
                SSLContext context = SSLContext.getInstance("TLS");
                context.init(null, new TrustManager[]{new TrustAllCertificates()}, new SecureRandom());
                return context;
            }
            if (!System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win")) return SSLContext.getDefault();
            KeyStore roots = KeyStore.getInstance("Windows-ROOT");
            roots.load(null, null);
            TrustManagerFactory managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            managers.init(roots);
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, managers.getTrustManagers(), null);
            return context;
        } catch (GeneralSecurityException | IOException error) {
            throw new IllegalStateException("Unable to initialize the embedding TLS truststore", error);
        }
    }

    static final class TrustAllCertificates implements X509TrustManager {
        @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        @Override public void checkClientTrusted(X509Certificate[] chain, String authType) { }
        @Override public void checkServerTrusted(X509Certificate[] chain, String authType) { }
    }
}
