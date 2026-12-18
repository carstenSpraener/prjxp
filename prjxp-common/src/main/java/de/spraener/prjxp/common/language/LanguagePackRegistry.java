package de.spraener.prjxp.common.language;

import de.spraener.prjxp.common.store.PxChunkDaoProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The single source of truth for all {@link LanguagePack}s at runtime:
 * built-in Spring-managed packs plus externally loaded plugin packs,
 * resolved once at startup.
 *
 * <p>Conflict rule: a plugin pack wins over a built-in pack with the same
 * {@code language()} value; a warning names both packs. Built-in split
 * halves (chunker half + retriever half) of one language coexist.
 *
 * <p>Consumed by {@code LanguagePackBroker} (chunk-norris),
 * {@code RetrieverRegistry} (golden-retriever) and {@code GrepSearchService}
 * (mcp-server) — all of them read the same resolved view, so a plugin pack
 * is visible to chunking, retrieval and the grep language filter alike.
 */
@Component
public class LanguagePackRegistry {

    private static final Logger log = LoggerFactory.getLogger(LanguagePackRegistry.class);

    private final List<LanguagePack> packs;
    private final Map<String, String> mimeByLanguage;
    /** MIME type -> packs that declare it (a language may be split across two packs). */
    private final Map<String, List<LanguagePack>> packsByMime;
    /** Normalized languages provided by an external plugin (not a built-in Spring pack). */
    private final Set<String> pluginLanguages;

    /**
     * Spring wiring: resolves built-in beans + plugin packs, then binds the
     * {@link PxChunkDaoProvider} (when present) into every pack so plugin
     * retrievers gain store access. The provider is optional — hosts without an
     * embedding store (or without the bean) simply skip the binding.
     */
    @Autowired
    public LanguagePackRegistry(ObjectProvider<LanguagePack> builtInPacks,
                                ObjectProvider<LanguagePackPluginLoader> pluginLoader,
                                ObjectProvider<PxChunkDaoProvider> chunkDaoProvider) {
        this(builtInPacks.orderedStream().toList(),
                pluginLoader.stream().map(LanguagePackPluginLoader::loadedPacks).flatMap(List::stream).toList());
        PxChunkDaoProvider provider = chunkDaoProvider.getIfAvailable();
        if (provider != null) {
            for (LanguagePack pack : packs) {
                pack.bind(provider);
            }
        }
    }

    /**
     * Resolves the given packs into the registry view.
     *
     * <p>Result order: built-in packs in the given order (minus those
     * overridden by a plugin), then the winning plugin packs in the given
     * order. A plugin pack wins over built-in packs with the same
     * {@code language()} value (a warning names both); among multiple plugin
     * packs for one language the first wins.
     */
    public LanguagePackRegistry(List<LanguagePack> builtInPacks, List<LanguagePack> pluginPacks) {
        Map<String, List<LanguagePack>> pluginByLanguage = groupByLanguage(pluginPacks);

        List<LanguagePack> resolved = new ArrayList<>();
        for (LanguagePack pack : builtInPacks) {
            List<LanguagePack> plugins = pluginByLanguage.get(normalize(pack.language()));
            if (plugins == null) {
                resolved.add(pack);
            } else {
                log.warn("Plugin LanguagePack '{}' overrides built-in LanguagePack '{}' for language '{}'",
                        plugins.get(0).getClass().getName(), pack.getClass().getName(), pack.language());
            }
        }
        for (List<LanguagePack> plugins : pluginByLanguage.values()) {
            LanguagePack winner = plugins.get(0);
            resolved.add(winner);
            for (int i = 1; i < plugins.size(); i++) {
                log.warn("Ignoring plugin LanguagePack '{}' for language '{}': plugin '{}' already provides it",
                        plugins.get(i).getClass().getName(), winner.language(), winner.getClass().getName());
            }
        }
        this.packs = List.copyOf(resolved);
        this.pluginLanguages = Set.copyOf(pluginByLanguage.keySet());

        Map<String, String> mimes = new HashMap<>();
        for (LanguagePack pack : resolved) {
            mimes.put(normalize(pack.language()), pack.mimeType());
        }
        this.mimeByLanguage = Map.copyOf(mimes);

        Map<String, List<LanguagePack>> byMime = new LinkedHashMap<>();
        for (LanguagePack pack : resolved) {
            String mime = pack.mimeType();
            if (mime != null && !mime.isBlank()) {
                byMime.computeIfAbsent(mime, m -> new ArrayList<>()).add(pack);
            }
        }
        this.packsByMime = Map.copyOf(byMime);
    }

    /** All resolved packs: built-ins (minus overridden ones) + winning plugins. */
    public List<LanguagePack> all() {
        return packs;
    }

    /** Normalized (lower-case) language -> MIME type of the winning pack. */
    public Map<String, String> mimeByLanguage() {
        return mimeByLanguage;
    }

    /**
     * All packs that declare the given MIME type, in resolved order (built-ins, then plugins).
     *
     * <p>The result is a list, not a single pack, because one language can be split into two
     * packs with the same {@link LanguagePack#mimeType()} — a chunker half and a retriever
     * half (Java is built that way). Picking "the" pack for a MIME would be arbitrary and
     * order-dependent. Callers that need a yes/no decision ask every pack and combine the
     * answers.
     *
     * @return the matching packs; an empty list when no pack declares {@code mimeType},
     *         never {@code null}
     */
    public List<LanguagePack> packsForMime(String mimeType) {
        if (mimeType == null) {
            return List.of();
        }
        return packsByMime.getOrDefault(mimeType, List.of());
    }

    /** Normalized languages that are provided by an external plugin pack. */
    public Set<String> pluginLanguages() {
        return pluginLanguages;
    }

    /**
     * All file extensions (lower-case, without dot) the resolved packs can chunk — the union of
     * {@link LanguagePack#fileExtensions()} over built-ins and plugins, de-duplicated and sorted.
     * This is the basis for a fresh project's default {@code chunoWhiteList}: everything the host
     * can actually process, not a hard-coded handful.
     */
    public List<String> supportedFileExtensions() {
        return packs.stream()
                .flatMap(pack -> pack.fileExtensions().stream())
                .filter(ext -> ext != null && !ext.isBlank())
                .map(ext -> ext.startsWith(".") ? ext.substring(1) : ext)
                .map(ext -> ext.toLowerCase(Locale.ROOT))
                .distinct()
                .sorted()
                .toList();
    }

    /**
     * Comma-separated default whitelist for a new project, e.g. {@code "cs,gd,java,ts"}.
     * Empty when no loaded pack declares extensions (callers then keep their own fallback).
     */
    public String defaultChunoWhiteList() {
        return String.join(",", supportedFileExtensions());
    }

    private static Map<String, List<LanguagePack>> groupByLanguage(List<LanguagePack> packs) {
        Map<String, List<LanguagePack>> byLanguage = new LinkedHashMap<>();
        for (LanguagePack pack : packs) {
            byLanguage.computeIfAbsent(normalize(pack.language()), l -> new ArrayList<>()).add(pack);
        }
        return byLanguage;
    }

    private static String normalize(String language) {
        return language.toLowerCase(Locale.ROOT);
    }
}
