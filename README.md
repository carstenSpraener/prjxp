# prjxp

[![prjxp MCP server](https://glama.ai/mcp/servers/carstenSpraener/prjxp/badges/score.svg)](https://glama.ai/mcp/servers/carstenSpraener/prjxp)

**Knowledge means knowing where it lives.**

prjxp gives LLM coding assistants precise knowledge about *your* project —
progressive disclosure over context flooding: compact pointers first, graph
neighbours second, exact source last. No subgraph dumping, no LLM in the index
path.

🌐 [Homepage](https://prjxp.spraener.de) · 📊 [Benchmarks](https://prjxp.spraener.de/benchmarks/overview.html) · 💻 [GitHub](https://github.com/carstenSpraener/prjxp) · 🏗 [Architecture (arc42)](doc/arc42/README.md)

## 🔍 What makes prjxp different

A classic RAG pipeline decides *before* the prompt what is relevant and pours the
result into the context window — the agent has to live with that guess. prjxp
inverts the decision: it hands the agent a map and lets it decide *while* it
explores how much context it actually needs.

The MCP server exposes that as a three-level ladder:

1. **Pointers — `vectorSearch`, `readChunks`.** Compact references: project, chunk
   ID, file, score, plus TF-IDF / c-TF-IDF keywords that tell the agent what a hit
   is about before it reads a single line. Only the chosen IDs are materialised.
2. **Graph — `graphSearch`, `graphCluster`.** Climb to callers, implementations,
   AST neighbours or the macro context of a Leiden cluster — on demand.
3. **Source — `readFile`, `readBySignature`.** Escalate to the complete source of
   a file, class or method, reconstructed exactly from the structured index.

### Why not just RAG?

| | Classic RAG | prjxp |
|---|---|---|
| Context decision | made once, before the prompt | made by the agent, step by step |
| Prompt content | retrieved text and subgraphs | pointers that resolve to text |
| Context window | grows with corpus and graph | grows only with the question |
| Index path | often LLM-based extraction | deterministic, zero LLM calls |

The result is a context window that stays small while the answer stays exact:
the agent reads a signature when a signature is enough, and the full method only
when it truly has to.

### 🤖 Don't take our word for it — ask your AI

> [!TIP]
> Let an AI with web access (ChatGPT, Claude, Gemini, Perplexity, …) research
> the sources and explain the difference itself. Copy the prompt below and
> compare its answer with the table above.

```text
Research the links below, then explain what makes this project different from
classic RAG systems. Base every claim on these sources, compare it explicitly
with a classic retrieve-then-prompt pipeline, and say so if something cannot be
verified from them.

https://github.com/carstenSpraener/prjxp
https://prjxp.spraener.de/full-paper.html
https://prjxp.spraener.de/benchmarks/
https://prjxp.spraener.de/benchmarks/setup.html
```

### Example: one question, four calls

A typical session against a small Java project. Every numbered step is a tool
call the LLM made over MCP; the `→` lines are a shortened view of the result.

```text
User: how are login sessions created?

1) vectorSearch(userQuestion="session token creation", project="shop", maxResults=3)
   → 3 pointers, ~90 tokens
     AuthService.java:112#1   score 0.91  "...creates a session token after..."
     SessionToken.java:14#1   score 0.84  "...token value, expiry..."
     AuthController.java:38#1 score 0.79  "...POST /login..."

2) readChunks(project="shop", ids="AuthService.java:112#1")
   → class frame + field/method signatures, ~400 tokens
     class AuthService { LoginRepository repo; SessionToken createSession(...) }

3) graphSearch(question="createSession", project="shop", mode="bfs", depth=1)
   → typed neighbours, ~150 tokens
     AuthController.login → CALL → AuthService.createSession
     AuthService.createSession → FIELD → LoginRepository

4) readBySignature(method="createSession",
                   container="de.spraener.shop.auth.AuthService",
                   project="shop", maxBodies=1)
   → javadoc + the complete method body, ~250 tokens

Answer: three sentences about login, one code reference, no guessing.
Context read: ~900 tokens. A "dump the subgraph" pipeline sends 40–90k.
```

The agent never asked prjxp "give me everything about auth". It asked four
narrow questions, each answered with the next rung of the ladder — and it stops
climbing as soon as the answer is certain.

### The tools on the ladder

All 16 MCP tools, grouped by what they answer. Every tool is project-scoped and
respects a token budget; nothing returns an unbounded result.

| Rung | Tools | Use it for |
|---|---|---|
| Discover | `listProjects`, `vectorSearch`, `grep`, `listFiles`, `listConfig` | *Where is this?* — concept, identifier, file path, configuration key |
| Read | `readChunks`, `readFile`, `readBySignature` | *What exactly does it say?* — a chunk, a file range, one symbol |
| Code graph | `graphFile`, `graphNode`, `graphSearch`, `graphCluster`, `graphClusterOverview` | *What is it wired to?* — imports, inheritance, calls, clusters |
| Semantic graph | `semanticGraphOverview`, `semanticGraphCluster`, `semanticGraphNode` | *What belongs together?* — docs and code across community boundaries |

The intended path is one tool per rung, not one tool that returns everything. The
full generated reference lives in [mcp-server](mcp-server/README.md).

## 🎯 What it is for — and what it is not

**prjxp is built for**

- grown codebases that outgrow a single prompt: many modules, several repos, a hub;
- legacy languages (COBOL, PL/I, JCL, Visual Basic, plus C#, TypeScript and
  GDScript) where structural cues matter more than trendy tooling;
- **context dilution as the risk, not the window size:** long prompts padded with
  irrelevant code or whole subgraphs invite *lost in the middle* and hallucination
  even in large windows — focused excerpts keep attention on the code that matters;
- **local and resource-constrained setups:** for local models or tight
  token/latency budgets, every superfluous token costs speed, memory or quality;
- answers that must cite real source instead of a plausible summary.

**prjxp is not meant for**

- a project small enough to hold in one or two files;
- exact-string lookups where you already know the file — plain `grep` and file
  reading are faster and simpler;
- raw content search without structure: there is no graph, no chunk contract, no
  ladder to climb.

prjxp does not replace the file system — it is what the agent uses once reading
everything has become the expensive option.

## 🚀 Quick Start

The shortest path to a running instance is Docker Compose. You need:

- **Docker** with Compose;
- an **OpenAI-compatible embedding endpoint** (LM Studio, Ollama, TEI, OpenAI,
  AOAI, …) — or the optional bundled embed container below;
- a chat model is only needed for the optional hub chat and documentation features.

```bash
git clone https://github.com/carstenSpraener/prjxp.git
cd prjxp
cp .env.example .env         # set EMBEDDING_API_BASE_URL / EMBEDDING_MODEL_NAME if needed
docker compose pull && docker compose up -d
```

**No embedding server at hand?** The opt-in `prjxp-embed` convenience image
bundles `bge-m3` and `mxbai-embed-large-v1` (1024 dimensions, weights included,
no downloads at runtime) behind one OpenAI-compatible endpoint:

```bash
docker compose -f docker-compose.yml -f docker-compose.embed.yml up -d       # CPU (amd64/arm64)
docker compose -f docker-compose.yml -f docker-compose.embed-gpu.yml up -d   # NVIDIA GPU
```

The default external-provider setup above stays unchanged. Model presets,
memory/GPU requirements and image tags are documented in
[docker/embeddings/README.md](docker/embeddings/README.md).

Then open the **setup wizard** at <http://localhost/prjxp/> and point it at your
embedding endpoint. The **MCP server** is available at
<http://localhost:7007/mcp>; register that URL in your MCP client (opencode,
GitHub Copilot, Kiro, …). Projects can be imported as a tar archive, by GitHub URL
or as mounted live directories — see
[doc/Docker_Compose_Installation_Guide.md](doc/Docker_Compose_Installation_Guide.md).

Pin a release with `PRJXP_VERSION=v0.9.0` in `.env` (default: `latest`). Without
registry access, `docker compose build` builds the images locally.

### Other ways to start

**Single project with the control script** — one container per project, chunk,
embed and serve in one command (needs the embedding endpoint in `.env`):

```bash
./prjxp /path/to/your-project mcp    # chunk + embed + hub — MCP on :7007
```

👉 [doc/Docker_Setup_Guide.md](doc/Docker_Setup_Guide.md)

**Standalone distribution (no Docker)** — Java 21 required:

```bash
./gradlew distHub        # -> build/dist/hub/
./gradlew distHubZip     # -> build/dist/prjxp-hub-<version>.zip
cd build/dist/hub && ./start.sh      # UI: http://localhost:7007/prjxp/
```

The hub serves the UI itself under `/prjxp/`. `application.yaml` and `.env` live
next to the JAR and are writable, so the setup wizard persists its values there.
`distHub` also rebuilds the plugin JARs into `language-packs/` and bundles the
production Angular build and the in-app docs.

## 🏗 How it works

![prjxp hub overview](doc/images/Overview.png)

One hub container serves any number of projects from one shared, project-stamped
Lucene index:

1. **[Chunk-Norris](chunk-norris/README.md)** decomposes sources and documents into
   structured `PxChunk`s and writes JSONL.
2. **[Tibed](tibed/README.md)** embeds each project with the model its `prjxp.yaml`
   declares, stores the chunks with all metadata, and builds the semantic graph and
   signature index.
3. **[Golden-Retriever](golden-retriever/README.md)** turns store hits into the
   progressive-disclosure ladder: ranking, dual-graph enrichment, context budgets.
4. **[mcp-server](mcp-server/README.md)** hosts the pipeline in hub mode and exposes
   the MCP tools, the REST API and the web UI.

Supporting modules: **[prjxp-common](prjxp-common/README.md)** (shared `PxChunk`
model and language-pack contract), **[lucene-store](lucene-store/README.md)**
(vector + full-text index), **[docpipe](docpipe/README.md)** (LLM documentation
pipeline), **[mcp-proxy](mcp-proxy/README.md)** (stdio → HTTP bridge for agents
that require HTTPS) and the **[frontend](frontend/README.md)** (Angular dashboard).

## 🧩 Language Packs

A `LanguagePack` bundles everything prjxp needs for one language: chunker,
retriever, file extensions, and — where supported — a code graph that feeds
Leiden-based re-ranking. Java is built in as Spring beans; every other language
ships as an **external pack (plugin JAR)** in [`./language-packs`](language-packs)
and is loaded at startup into isolating class loaders. That directory is the source
of truth: a dropped-in pack is available without a code change, and a pack also
declares the file extensions used as the default whitelist for new projects.

Available packs: [C#](lp-csharp/README.md), [GDScript](lp-gdscript/README.md),
[Visual Basic](lp-visualbasic/README.md),
[TypeScript](lp-typescript/README.md),
[Mathematics](lp-mathematics/README.md), [COBOL](lp-cobol/README.md),
[JCL](lp-jcl/README.md) and [PL/I](lp-pl1/README.md).

👉 Full plugin contract: [doc/LanguagePack_Plugin_Guide.md](doc/LanguagePack_Plugin_Guide.md)

## 📚 Where to go next

| Topic | Where |
|---|---|
| Deployment, hub operations, environment | [Docker Compose Guide](doc/Docker_Compose_Installation_Guide.md) · [Docker Setup Guide](doc/Docker_Setup_Guide.md) |
| MCP tools and REST API | [mcp-server/README.md](mcp-server/README.md) |
| Architecture and design decisions | [doc/arc42/README.md](doc/arc42/README.md) |
| Writing a language pack | [doc/LanguagePack_Plugin_Guide.md](doc/LanguagePack_Plugin_Guide.md) |
| Benchmarks and comparison with classic RAG | [Benchmarks](https://prjxp.spraener.de/benchmarks/overview.html) · [doc/comparison](doc/comparison) |

---

> **Disclaimer, in passing:** $\{ \langle M \rangle \mid \mathcal{P}(L(M)) = \text{true} \}$
> is undecidable. prjxp therefore never claims to decide what your program does —
> it only knows where to look.
