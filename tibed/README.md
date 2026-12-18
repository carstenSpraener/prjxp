# Tibed

![Tibed](doc/images/tibed.jpg)

**Tibed** is the batch-oriented embedding engine of prjxp: the bridge between raw
chunks and searchable vectors.

* **Input** — it consumes the JSONL output written by
  [Chunk-Norris](../chunk-norris/README.md).
* **Metadata persistence** — tibed processes every line as a `PxChunk`; all
  attributes and metadata are mapped and stored in the Lucene index
  ([lucene-store](../lucene-store/README.md)).
* **Compatibility** — preserving the structured metadata keeps the data fully
  usable by [golden-retriever](../golden-retriever/README.md); chunk ids, parents
  and references survive the round trip.
* **Enrichment** — after embedding, tibed builds the semantic graph (kNN edges,
  Leiden clusters, boilerplate suppression) and the signature index. The hub
  reports this as the `ENRICHING` phase between `IMPORTING` and `READY`.

## Per-project embedding models

Every project is embedded with the model its `prjxp.yaml` declares (default: the
global `prjxp.embedding` model), and the model is recorded with the index. A
successful ingestion writes `index-meta-<project>.json` (model, dimension, chunk
count) and stamps `pxchunk_metadata.embedding_model` on every chunk.

If a project is reconfigured for a different model, the hub blocks its search until
the project is fully reindexed — a project's documents and queries always share one
vector space. Legacy indexes without metadata only produce a warning; live updates
never write the meta file.
