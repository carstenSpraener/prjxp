package de.spraener.prjxp.lpvisualbasic;

import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.ScoredChunk;
import de.spraener.prjxp.common.model.SearchHit;
import de.spraener.prjxp.common.store.PxChunkDao;
import de.spraener.prjxp.common.util.ValueContainer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Stream;

public class VisualBasicPromptSession {
    static final String METADATA_KEY = "visualbasic_code_section";

    public interface PromptModifier {
        String modifyPrompt(PxChunkDao chunkDao, PxChunk chunk, String prompt);
    }

    private Map<String, PxChunk> chunkStore = new HashMap<>();
    private PxChunkDao chunkDao;
    private List<PxChunk> chunks;
    private List<ChunkNode> rootForrest = new ArrayList<>();
    private int maxContentLength = 50000;
    private final VisualBasicRankingService rankingService;

    public VisualBasicPromptSession(PxChunkDao chunkDao, VisualBasicRankingService rankingService) {
        this.chunkDao = chunkDao;
        this.rankingService = rankingService;
    }

    record RankedPrompt(double rootRank, String treeContext, PxChunk rootChunk) {
    }

    public void setChunks(List<PxChunk> chunks) {
        this.chunks = chunks;
        this.rootForrest.clear();
        for (var chunk : chunks) {
            ChunkNode root = findRootForChunk(chunk);
            if (root == null) {
                root = buildGraphToRoot(chunk).root();
                rootForrest.add(root);
            }
            root.rank(chunk, rankingService);
        }
    }

    public void setChunksByScore(List<ScoredChunk> scoredChunks) {
        this.chunks = scoredChunks.stream().map(ScoredChunk::chunk).toList();
        this.rootForrest.clear();
        for (var scoredChunk : scoredChunks) {
            PxChunk chunk = scoredChunk.chunk();
            ChunkNode root = findRootForChunk(chunk);
            if (root == null) {
                root = buildGraphToRoot(chunk).root();
                rootForrest.add(root);
            }
            root.rank(chunk, rankingService, scoredChunk.score());
        }
    }

    public String buildPrompt(PromptModifier promptModifier, Function<String, Boolean>... contextValidator) {
        List<RankedPrompt> rankedPrompts = new ArrayList<>();
        for (var r : this.rootForrest) {
            final ValueContainer<String> vcPrompt = new ValueContainer<>("");
            r.visit(c -> vcPrompt.setValue(promptModifier.modifyPrompt(chunkDao, c.getChunk(), vcPrompt.getValue())));
            String treeContext = vcPrompt.getValue();
            if (contextValidator != null) {
                boolean valid = true;
                for (var v : contextValidator) {
                    valid &= v.apply(treeContext);
                }
                if (!valid) {
                    continue;
                }
            }
            rankedPrompts.add(new RankedPrompt(r.getRootRank(), treeContext, r.getChunk()));
        }
        rankedPrompts.sort(Comparator.comparingDouble(RankedPrompt::rootRank).reversed());
        StringBuilder contextBuilder = new StringBuilder();
        int skippedByBudget = 0;
        for (var rp : rankedPrompts) {
            if (rp.rootRank() == 0) {
                continue;
            }
            if (contextBuilder.length() + rp.treeContext().length() > maxContentLength) {
                skippedByBudget++;
                continue;
            }
            contextBuilder.append(rp.treeContext());
        }
        if (skippedByBudget > 0) {
            contextBuilder.append("\n[weitere %d Klassen wegen Groessenlimit nicht enthalten]\n".formatted(skippedByBudget));
        }
        return contextBuilder.toString();
    }


    public List<SearchHit> buildSearchHits(PromptModifier promptModifier, Function<String, Boolean>[] contextValidator) {
        List<SearchHit> result = new ArrayList<>();
        List<RankedPrompt> rankedPrompts = new ArrayList<>();
        for (var r : this.rootForrest) {
            final ValueContainer<String> vcPrompt = new ValueContainer<String>("");
            r.visit(c -> {
                vcPrompt.setValue(promptModifier.modifyPrompt(chunkDao,
                        c.getChunk(), vcPrompt.getValue()));
            });
            String treeContext = vcPrompt.getValue();
            if (contextValidator != null) {
                boolean valid = true;
                for (var v : contextValidator) {
                    valid &= v.apply(treeContext);
                }
                if (!valid) {
                    continue;
                }
            }
            rankedPrompts.add(new RankedPrompt(r.getRootRank(), treeContext, r.getChunk()));
        }
        rankedPrompts.sort(Comparator.comparingDouble(RankedPrompt::rootRank).reversed());
        for (var rp : rankedPrompts) {
            if (rp.rootRank() == 0) {
                continue;
            }
            result.add(SearchHit.from(rp.rootChunk, rp.rootRank(), "", rp.treeContext));
        }
        return result;
    }

    private ChunkNode findRootForChunk(PxChunk chunk) {
        for (var r : rootForrest) {
            if (findChunkNodeInTree(r, chunk) != null) {
                return r;
            }
        }
        if (chunk.getParent() != null) {
            PxChunk parent = readChunk(chunk.getParent());
            if (parent == null) {
                return null;
            }
            ChunkNode root = findRootForChunk(parent);
            if (root != null) {
                ChunkNode parentNode = findChunkNodeInTree(root, parent);
                if (parentNode != null) {
                    parentNode.addChild(new ChunkNode(chunk.getId(), chunk.getMetadata().get(METADATA_KEY), this::readChunk));
                }
            }
            return root;
        }
        return null;
    }

    private ChunkNode findChunkNodeInTree(ChunkNode r, PxChunk chunk) {
        if (r.getChunkID().equals(chunk.getId())) {
            return r;
        }
        for (var child : r.getChilds()) {
            ChunkNode found = findChunkNodeInTree(child, chunk);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    public PxChunk readChunk(String id) {
        return chunkStore.computeIfAbsent(id, this::loadAndCombine);
    }

    private PxChunk loadAndCombine(String id) {
        return PxChunk.combine(chunkDao.findById(id));
    }

    private ChunkNode buildGraphToRoot(PxChunk c) {
        if (c.getParent() == null || c.getParent().isBlank()) {
            return new ChunkNode(c.getId(), c.getMetadata().get(METADATA_KEY), this::readChunk);
        } else {
            List<PxChunk> parentChunk = chunkDao.findById(c.getParent());
            if (parentChunk == null || parentChunk.isEmpty()) {
                c.setParent(null);
                return buildGraphToRoot(c);
            }
            ChunkNode parent = buildGraphToRoot(PxChunk.combine(parentChunk));
            ChunkNode child = new ChunkNode(c.getId(), c.getMetadata().get(METADATA_KEY), this::readChunk);
            parent.addChild(child);
            return child;
        }
    }

    public Stream<PxChunk> getRootChunks() {
        return rootForrest.stream().map(ChunkNode::getChunk);
    }

    public Map<String, PxChunk> getChunkStore() {
        return chunkStore;
    }

    public void setChunkStore(Map<String, PxChunk> chunkStore) {
        this.chunkStore = chunkStore;
    }

    public PxChunkDao getChunkDao() {
        return chunkDao;
    }

    public void setChunkDao(PxChunkDao chunkDao) {
        this.chunkDao = chunkDao;
    }

    public List<PxChunk> getChunks() {
        return chunks;
    }

    public List<ChunkNode> getRootForrest() {
        return rootForrest;
    }

    public void setRootForrest(List<ChunkNode> rootForrest) {
        this.rootForrest = rootForrest;
    }

    public int getMaxContentLength() {
        return maxContentLength;
    }

    public void setMaxContentLength(int maxContentLength) {
        this.maxContentLength = maxContentLength;
    }

    public VisualBasicRankingService getRankingService() {
        return rankingService;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof VisualBasicPromptSession other)) {
            return false;
        }
        return maxContentLength == other.maxContentLength
                && Objects.equals(chunkStore, other.chunkStore)
                && Objects.equals(chunkDao, other.chunkDao)
                && Objects.equals(chunks, other.chunks)
                && Objects.equals(rootForrest, other.rootForrest)
                && Objects.equals(rankingService, other.rankingService);
    }

    @Override
    public int hashCode() {
        return Objects.hash(chunkStore, chunkDao, chunks, rootForrest, maxContentLength, rankingService);
    }

    @Override
    public String toString() {
        return "VisualBasicPromptSession(chunkStore=" + chunkStore + ", chunkDao=" + chunkDao
                + ", chunks=" + chunks + ", rootForrest=" + rootForrest
                + ", maxContentLength=" + maxContentLength + ", rankingService=" + rankingService + ")";
    }
}
