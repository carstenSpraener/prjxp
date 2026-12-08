package de.spraener.prjxp.lptypescript;

import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.ScoredChunk;
import de.spraener.prjxp.common.model.SearchHit;
import de.spraener.prjxp.common.store.PxChunkDao;
import de.spraener.prjxp.common.store.PxChunkDaoProvider;
import de.spraener.prjxp.common.retrieval.ContentLevel;
import de.spraener.prjxp.common.retrieval.GoldenRetriever;
import de.spraener.prjxp.common.retrieval.PointerRenderer;
import de.spraener.prjxp.common.retrieval.SearchParams;

import java.util.*;
import java.util.function.Function;
import java.util.logging.Logger;

public class TypeScriptRetriever implements GoldenRetriever {
    private static final Logger log = Logger.getLogger(TypeScriptRetriever.class.getName());
    private final PxChunkDaoProvider chunkDaoProvider;
    private final TypeScriptRankingService rankingService;
    private final PointerRenderer pointerRenderer = new PointerRenderer();
    private final int maxDependencyEntries = Integer.getInteger("prjxp.gldrtrvr.max-dependency-entries", 10);

    public TypeScriptRetriever(PxChunkDaoProvider chunkDaoProvider) {
        this(chunkDaoProvider, new TypeScriptRankingService());
    }

    public TypeScriptRetriever(PxChunkDaoProvider chunkDaoProvider, TypeScriptRankingService rankingService) {
        this.chunkDaoProvider = chunkDaoProvider;
        this.rankingService = rankingService;
    }

    /**
     * A plugin cannot assume that the host registered a DAO for every project, so a
     * missing DAO is tolerated (WARNING + empty result) instead of the host's
     * {@code orElseThrow()}.
     */
    private PxChunkDao resolveDao(String projectName) {
        if (chunkDaoProvider == null) {
            log.warning("No PxChunkDaoProvider available; returning an empty prompt for project " + projectName);
            return null;
        }
        return chunkDaoProvider.get(projectName).orElseGet(() -> {
            log.warning("No chunk DAO registered for project " + projectName + "; returning an empty prompt");
            return null;
        });
    }

    @SafeVarargs
    public final StringBuilder buildPromptForFindings(String projectName, List<ScoredChunk> chunks, SearchParams params, Function<String, Boolean>... contextValidators) {
        StringBuilder prompt = new StringBuilder();
        PxChunkDao chunkDao = resolveDao(projectName);
        if (chunkDao == null) {
            return prompt;
        }
        List<ScoredChunk> tsChunks = combineScoredChunksByID(chunkDao, chunks);
        if( tsChunks.isEmpty() ) {
            return prompt;
        }
        if (params.effectiveContentLevel() == ContentLevel.POINTERS) {
            return buildPointersPrompt(projectName, tsChunks, params);
        }
        ContentLevel level = params.effectiveContentLevel();
        TypeScriptPromptSession session = new TypeScriptPromptSession(chunkDao, rankingService);
        session.setMaxContentLength(params.getMaxContentLength());
        session.setChunksByScore(tsChunks);
        prompt.append(session.buildPrompt((dao, chunk, p) -> modifyPromptByChunk(dao, chunk, p, level), contextValidators));
        return prompt;
    }

    /**
     * POINTERS layer: one dual-graph reference block per hit, without the session tree.
     * A dependency chunk (no file, no {@code graph_node}) points at the type node it belongs to;
     * repeated dependency chunks of the same type are emitted once.
     */
    private StringBuilder buildPointersPrompt(String projectName, List<ScoredChunk> chunks, SearchParams params) {
        StringBuilder prompt = new StringBuilder();
        int budget = params.getMaxContentLength();
        // combineScoredChunksByID returns a HashMap order: sort by score so the block per file
        // is the best-ranked chunk of that file.
        List<ScoredChunk> sorted = new ArrayList<>(chunks);
        sorted.sort(Comparator.comparingDouble(ScoredChunk::score).reversed());
        Map<String, Integer> hitsByFile = new HashMap<>();
        for (var sc : sorted) {
            String file = sc.chunk().getFile();
            if (file != null && !file.isBlank()) {
                hitsByFile.merge(file, 1, Integer::sum);
            }
        }
        Set<String> emittedFiles = new HashSet<>();
        Set<String> emittedDependencyTargets = new HashSet<>();
        int skipped = 0;
        for (var sc : sorted) {
            String file = sc.chunk().getFile();
            String dependencyTarget = dependencyTarget(sc.chunk());
            if (dependencyTarget != null && !emittedDependencyTargets.add(dependencyTarget)) {
                continue;   // this type's dependency pointer was already emitted
            }
            int hits = 1;
            if (file != null && !file.isBlank()) {
                if (!emittedFiles.add(file)) {
                    continue;   // one pointer block per file
                }
                hits = hitsByFile.getOrDefault(file, 1);
            }
            String block = pointerRenderer.render(projectName, sc.chunk(), sc.score(), dependencyTarget, hits,
                    params.getSnippetChars(), params.isReadChunksHint());
            if (prompt.length() + block.length() > budget) {
                skipped++;
                continue;
            }
            prompt.append(block);
        }
        if (skipped > 0) {
            prompt.append("\n[weitere ").append(skipped).append(" Klassen wegen Groessenlimit nicht enthalten]\n");
        }
        return prompt;
    }

    /** The parent type of a file-less dependency chunk, otherwise {@code null}. */
    private String dependencyTarget(PxChunk chunk) {
        if (chunk.getFile() != null && !chunk.getFile().isBlank()) {
            return null;
        }
        String parent = chunk.getParent();
        return parent == null || parent.isBlank() ? null : parent;
    }

    private List<ScoredChunk> combineScoredChunksByID(PxChunkDao chunkDao, List<ScoredChunk> chunks) {
        Map<String, List<ScoredChunk>> chunkMap = new HashMap<>();
        for (var c : chunks) {
            if (isTypeScriptChunk(c.chunk())) {
                List<ScoredChunk> idList = chunkMap.computeIfAbsent(c.chunk().getId(), k -> new ArrayList<>());
                idList.add(c);
            }
        }
        List<ScoredChunk> result = new ArrayList<>();
        for (var chunkList : chunkMap.values()) {
            ScoredChunk c = chunkList.getFirst();
            double bestScore = chunkList.stream().mapToDouble(ScoredChunk::score).max().orElse(0.0);
            if (c.chunk().getTotal() > chunkList.size()) {
                result.add(new ScoredChunk(combineChunks(chunkDao.findById(c.chunk().getId())), bestScore));
            } else {
                result.add(new ScoredChunk(combineChunks(new ArrayList<>(chunkList.stream().map(ScoredChunk::chunk).toList())), bestScore));
            }
        }
        return result;
    }

    @Override
    @SafeVarargs
    // TODO: Implement this method
    public final List<SearchHit> retrieveSearchHits(String projectName, List<ScoredChunk> chunks, Function<String, Boolean>... contextValidators) {
        return Collections.EMPTY_LIST;
    }

    private String modifyPromptByChunk(PxChunkDao chunkDao, PxChunk pxChunk, String prompt, ContentLevel level) {
        String nextPrompt = prompt;
        if (isTypeScriptChunk(pxChunk)) {
            TypeScriptCodeSection section = TypeScriptCodeSection.fromName(pxChunk.getMetadata().get("typescript_code_section"));
            switch (section) {
                case METHOD:
                    PxChunk jsDoc = PxChunk.combine(chunkDao.findById(pxChunk.getId() + ".jsdoc"));
                    if (jsDoc != null) {
                        nextPrompt = insertBefore(prompt, toMethodName(pxChunk), jsDoc.getContent());
                        prompt = nextPrompt;
                    }
                    nextPrompt = replaceInPrompt(prompt, toMethodName(pxChunk), pxChunk.getContent());
                    break;
                case DEPENDENCIE_INFO:
                    if (level == ContentLevel.POINTERS) {
                        String parent = pxChunk.getParent();
                        // Check the emitted pointer, not the bare name: a superstring path
                        // (e.g. com/example/OtherFactory.ts) must not suppress the pointer for Other.ts.
                        if (parent != null && !parent.isBlank() && !prompt.contains("→ graphNode(\"" + parent + "\")")) {
                            nextPrompt = prompt + "\n\n## Dependencies of " + parent + "\n→ graphNode(\"" + parent + "\")\n";
                        }
                    } else {
                        nextPrompt = prompt + pxChunk.getContent();
                    }
                    break;
                case METHOD_DOC:
                    nextPrompt = insertBefore(prompt, toMethodName(pxChunk), pxChunk.getContent());
                    break;
                case CLASS_FRAME:
                    String className = pxChunk.getId();
                    nextPrompt = prompt + "\n\n## Hier ein Rumpf der Klasse " + className + ":\n\n```typescript\n" + pxChunk.getContent() + "\n```\n";
                    PxChunk dependencyChunk = PxChunk.combine(chunkDao.findById(pxChunk.getId() + ".dependencies"));
                    if (dependencyChunk != null) {
                        nextPrompt += "\n\n### Hier noch Infos zu den Dependencies innerhalb des Projekts:\n\n"
                                + DependencyCompactor.compact(dependencyChunk.getContent(), maxDependencyEntries);
                    }
                    break;
                default:
                    break;
            }
        }
        return nextPrompt;
    }

    private String insertBefore(String prompt, String methodName, String content) {
        int splittIdx = prompt.indexOf(methodName);
        if (splittIdx < 0) {
            log.warning("Methodenname %s nicht gefunden in Prompt: %s".formatted(methodName, prompt));
        }
        String prefix = prompt.substring(0, splittIdx);
        String postFix = prompt.substring(splittIdx);
        return prefix + content + postFix;
    }

    private String replaceInPrompt(String prompt, String methodName, String content) {
        return prompt.replace(methodName, content);
    }

    private String toMethodName(PxChunk c) {
        return c.getId().substring(c.getId().lastIndexOf('.') + 1);
    }

    private boolean isTypeScriptChunk(PxChunk c) {
        return c.getMetadata().containsKey("typescript_code_section");
    }

    private PxChunk combineChunks(List<PxChunk> chunkList) {
        return PxChunk.combine(chunkList);
    }
}
