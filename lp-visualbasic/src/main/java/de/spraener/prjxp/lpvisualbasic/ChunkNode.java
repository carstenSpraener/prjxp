package de.spraener.prjxp.lpvisualbasic;

import de.spraener.prjxp.common.model.PxChunk;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Plugin-local port of the golden-retriever {@code ChunkNode} (Lombok removed,
 * explicit accessors/equals/hashCode/toString). A node of the chunk parent tree
 * used by {@link VisualBasicPromptSession}; {@code rootRank} is only maintained
 * for root nodes (parent == null).
 */
public class ChunkNode {
    private Function<String, PxChunk> chunkReader;
    private ChunkNode parent;
    private String type;
    private String chunkID;
    private double rootRank = 0; // only maintained for root nodes (parent == null)
    private Set<String> childIDs = new HashSet<>();
    private List<ChunkNode> childs = new ArrayList<>();

    public ChunkNode(String chunkId, String type, Function<String, PxChunk> chunkReader) {
        this.type = type;
        this.chunkID = chunkId;
        this.chunkReader = chunkReader;
    }

    public PxChunk getChunk() {
        return this.chunkReader.apply(chunkID);
    }

    public void addChild(ChunkNode child) {
        this.childs.add(child);
        if (child.parent != null && child.parent != this) {
            child.parent.childs.remove(child);
        }
        child.parent = this;
    }

    public ChunkNode root() {
        ChunkNode root = this;
        while (root.parent != null) {
            root = root.parent;
        }
        return root;
    }

    public void visit(Consumer<ChunkNode> visitor) {
        visitor.accept(this);
        Collections.sort(childs, (c1, c2) -> c1.chunkID.compareTo(c2.chunkID));
        for (var child : childs) {
            child.visit(visitor);
        }
    }

    public ChunkNode rank(PxChunk hitChunk, VisualBasicRankingService rankingService, double similarityScore) {
        if (this.parent == null) {
            double weightedScore = Math.max(0.0, Math.min(1.0, similarityScore));
            this.rootRank += rankingService.rank(hitChunk) * weightedScore;
        }
        return this;
    }

    public ChunkNode rank(PxChunk hitChunk, VisualBasicRankingService rankingService) {
        return rank(hitChunk, rankingService, 1.0);
    }

    public Function<String, PxChunk> getChunkReader() {
        return chunkReader;
    }

    public void setChunkReader(Function<String, PxChunk> chunkReader) {
        this.chunkReader = chunkReader;
    }

    public ChunkNode getParent() {
        return parent;
    }

    public void setParent(ChunkNode parent) {
        this.parent = parent;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public String getChunkID() {
        return chunkID;
    }

    public void setChunkID(String chunkID) {
        this.chunkID = chunkID;
    }

    public double getRootRank() {
        return rootRank;
    }

    public void setRootRank(double rootRank) {
        this.rootRank = rootRank;
    }

    public Set<String> getChildIDs() {
        return childIDs;
    }

    public void setChildIDs(Set<String> childIDs) {
        this.childIDs = childIDs;
    }

    public List<ChunkNode> getChilds() {
        return childs;
    }

    public void setChilds(List<ChunkNode> childs) {
        this.childs = childs;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ChunkNode other)) {
            return false;
        }
        return rootRank == other.rootRank
                && Objects.equals(chunkReader, other.chunkReader)
                && Objects.equals(parent, other.parent)
                && Objects.equals(type, other.type)
                && Objects.equals(chunkID, other.chunkID)
                && Objects.equals(childIDs, other.childIDs)
                && Objects.equals(childs, other.childs);
    }

    @Override
    public int hashCode() {
        return Objects.hash(chunkReader, parent, type, chunkID, rootRank, childIDs, childs);
    }

    @Override
    public String toString() {
        return "ChunkNode(type=" + type + ", chunkID=" + chunkID + ", rootRank=" + rootRank
                + ", childIDs=" + childIDs + ", childs=" + childs + ")";
    }
}
