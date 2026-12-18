# prjxp-common

The shared foundation of the prjxp ecosystem: data structures, retrieval contracts
and utilities used by every engine module and by the external language packs.

## The PxChunk core

The central entity is the `PxChunk`, which is much more than a simple text
fragment. It is designed for structural reconstruction:

* **Logical identity** — chunks that belong to the same logical unit (for example a
  single long method) share the same **ID**. This lets
  [golden-retriever](../golden-retriever/README.md) reconstruct the original source
  even when it was split across multiple entries.
* **Hierarchical metadata** — fields such as `parent` allow the system to rebuild
  complex tree structures from flat store hits.
* **Vector references** — each `PxChunk` can carry a `reference` (for example a
  fully qualified class name plus method signature), giving the embedding process
  the context of where the chunk logically belongs.

## Structural utilities

The module contains the lifecycle utilities for these chunks:

* **Decomposition** — split long text blocks into a sequence of `PxChunk`s while
  keeping their logical links.
* **Recomposition** — merge a list of `PxChunk`s sharing an ID back into a coherent
  text block.

## Language pack contract

`prjxp-common` also defines the `LanguagePack` SPI that the host and the external
plugin JARs share — language and MIME type, chunker, retriever, file extensions and
semantic-graph participation. The contract is described in
[doc/LanguagePack_Plugin_Guide.md](../doc/LanguagePack_Plugin_Guide.md).
