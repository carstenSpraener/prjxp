# Golden-Retriever

![Golden-Retriever](doc/images/golden-retriever.jpg)

**Golden-Retriever** is the retrieval and progressive-disclosure engine of prjxp.
Unlike simple vector-search tools it implements an enrichment and filtering
pipeline: it does not fill the prompt with everything it found, it prepares the next
rung of the ladder so the agent climbs exactly as far as the question demands.

Retrievers are provided **per language** through Language Packs (Java built-in;
TypeScript, Visual Basic, C#, GDScript and the legacy packs via their plugin JARs).

## Specialized JavaCodeRetriever

At its heart the module features a specialized `JavaCodeRetriever` designed for
technical analysis:

* **Context enrichment** — when a `PxChunk` with the MIME type `text/x-java-code`
  is matched, the retriever reconstructs an abstract description of the affected
  class.
* **Data synthesis** — it merges retrieved chunks with additional data from the
  store into a meaningful context and deduplicates overlapping information.

## Forest of Trees and the Veto System

To handle queries where multiple vector hits refer to different parts of a system,
Golden-Retriever manages a **"Forest of Trees"** — the refinement of the pointer and
graph rungs, so the agent climbs into the *right* structure instead of into all of
them:

* **Tree management** — multiple hits can produce several distinct logical
  structures (trees); the module manages them collectively as a forest.
* **Granular enrichment** — for each individual tree a specific context enrichment
  is generated.
* **Veto mechanism** — every enrichment passes through **veto predicates**. They
  reject noise or irrelevant trees before they reach the LLM, so only precise and
  relevant information is used for the final generation.

## Ranking and content levels

The enrichment is the host side of the search ladder: it wires the semantic channel
into reciprocal-rank fusion, applies chunk rankers (including the Leiden weight of
the code graph) and honours the requested `ContentLevel`
(`FULL` | `SKELETON` | `POINTERS`) and the token budget. Chunk rankers and
language-specific prompt sessions live in the language packs.
