# lucene-store

The file-based **Lucene** storage of prjxp: one index that serves vector (kNN),
full-text and metadata search in the same place. It is exposed as a Spring Boot
auto-configuration (`LuceneStoreAutoConfiguration`), so host modules and the hub only
have to inject `LuceneEmbeddingStore` / `LucenePxChunkDao`.

* **One index, many projects** — every chunk is stamped with its project, so a
  shared hub index answers strictly project-scoped queries.
* **Single writer** — all writes go through one store instance; readers see a
  consistent snapshot per commit.
* **Filtered vector search** — a `BooleanQuery` with a kNN clause and a project
  filter is widened automatically when the globally nearest `k` vectors all belong
  to other projects, so a filtered search cannot silently return zero hits.
* **Metadata round trip** — the full `PxChunk` metadata is stored next to the text
  and the embedding, which is what makes reconstruction and graph queries possible
  in [golden-retriever](../golden-retriever/README.md) and the MCP server.

The store is written by [tibed](../tibed/README.md) and read by the
[mcp-server](../mcp-server/README.md).
