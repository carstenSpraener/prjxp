package de.spraener.prjxp.common.chat;

import de.spraener.prjxp.common.config.PrjXPChatModelReference;
import de.spraener.prjxp.common.config.PrjXPConfig;
import de.spraener.prjxp.common.config.EnvPlaceholderResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Optional;
import java.util.function.Predicate;

@Component
@RequiredArgsConstructor
public class KIChatProvider {
    private final PrjXPConfig config;
    private final KIChatModelProvider modelProvider;

    public Optional<KIChat> getByName(String name) {
        return config.getChatModels().stream()
                .filter(m -> name.equals(EnvPlaceholderResolver.resolve(m.getModelName())))
                .findFirst()
                .map(this::resolveModelReference)
                .map(this::requireUsable)
                .map(modelProvider::createKIChat);
    }

    public Optional<KIChat> getByStereotype(String stereotype) {
        return findByStereotype(stereotype)
                .map(this::resolveModelReference)
                .map(this::requireUsable)
                .map(modelProvider::createKIChat);
    }

    public Optional<KIChat> apply(Predicate<PrjXPChatModelReference> p) {
        return config.getChatModels().stream()
                .filter(p)
                .findFirst()
                .map(this::resolveModelReference)
                .map(modelProvider::createKIChat);
    }

    /**
     * Explains why a stereotype cannot be used for a chat request: no configured model, or a
     * provider URL / model name that still contains an unresolvable {@code ${...}} placeholder.
     * Callers can use this to skip LLM-dependent work with a clear message instead of failing
     * per request. Returns an empty Optional when the model is usable.
     */
    public Optional<String> unavailabilityReason(String stereotype) {
        return findByStereotype(stereotype)
                .map(this::resolveModelReference)
                .map(this::usabilityProblem)
                .orElseGet(() -> Optional.of("no chat model configured for stereotype '" + stereotype + "'"));
    }

    private Optional<PrjXPChatModelReference> findByStereotype(String stereotype) {
        return config.getChatModels().stream()
                .filter(m -> stereotype != null && stereotype.equals(EnvPlaceholderResolver.resolve(m.getStereoType())))
                .findFirst();
    }

    /**
     * Rejects references whose placeholders could not be resolved. Without this check the broken
     * value only surfaces much later as a puzzling {@code URISyntaxException} (or a 404).
     */
    private PrjXPChatModelReference requireUsable(PrjXPChatModelReference ref) {
        usabilityProblem(ref).ifPresent(reason -> {
            throw new IllegalStateException("Chat model cannot be used: " + reason
                    + ". Check prjxp.chatModels in application.yaml and the referenced environment variables.");
        });
        return ref;
    }

    private Optional<String> usabilityProblem(PrjXPChatModelReference ref) {
        String stereotype = ref.getStereoType();
        if (containsPlaceholder(ref.getProviderUrl())) {
            return Optional.of("stereotype '" + stereotype + "' has an unresolved placeholder in its providerUrl ("
                    + ref.getProviderUrl() + ") — define the environment variable or provide a default");
        }
        if (containsPlaceholder(ref.getModelName())) {
            return Optional.of("stereotype '" + stereotype + "' has an unresolved placeholder in its modelName ("
                    + ref.getModelName() + ")");
        }
        return Optional.empty();
    }

    private static boolean containsPlaceholder(String value) {
        return value != null && value.contains("${");
    }

    private PrjXPChatModelReference resolveModelReference(PrjXPChatModelReference source) {
        PrjXPChatModelReference resolved = new PrjXPChatModelReference();
        resolved.setStereoType(EnvPlaceholderResolver.resolve(source.getStereoType()));
        resolved.setServerType(EnvPlaceholderResolver.resolve(source.getServerType()));
        resolved.setModelName(EnvPlaceholderResolver.resolve(source.getModelName()));
        resolved.setApiKey(EnvPlaceholderResolver.resolve(source.getApiKey()));
        resolved.setProviderUrl(EnvPlaceholderResolver.resolve(source.getProviderUrl()));
        resolved.setTimeoutSecs(source.getTimeoutSecs());
        resolved.setTemperature(source.getTemperature());
        resolved.setPrompt(EnvPlaceholderResolver.resolve(source.getPrompt()));
        resolved.setSupportsTools(source.getSupportsTools());
        if (source.getArgs() != null && !source.getArgs().isEmpty()) {
            resolved.setArgs(new HashMap<>(EnvPlaceholderResolver.resolveMap(source.getArgs())));
        }
        if (source.getBodyProperties() != null && !source.getBodyProperties().isEmpty()) {
            resolved.setBodyProperties(new HashMap<>(source.getBodyProperties()));
        }
        return resolved;
    }
}
