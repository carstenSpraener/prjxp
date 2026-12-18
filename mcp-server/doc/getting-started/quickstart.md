# Quickstart

This chapter walks you through the three things you will do first after the PRJXP Hub container is running: import a project, watch it finish indexing, and ask your first question in the chat.

## Accessing the Web UI

The Hub exposes a web interface (Angular single-page app). Open the URL printed by the Docker container in your browser. The **Import** page is the landing surface; it presents three tabs:

| Tab | Purpose |
|-----|---------|
| **Upload** | Upload a project archive (e.g. `.tar.gz`) from your local machine. |
| **Embedded** | Upload a single embedded source file. |
| **Live** | Scan the host filesystem for existing project directories and register them in place. |

The **Upload** tab is selected by default.

## Importing Your First Project

Choose the tab that matches how your source code lives.

### Upload an archive

1. Click the **Upload** tab.
2. Select an archive file (for example `my-project.tar.gz`).
3. The Hub unpacks it, creates a project, and returns a `ProjectInfo` object containing the project **name** and its current **status**.
4. The new project card appears in the project list below the upload zone.

### Upload an embedded file

1. Click the **Embedded** tab.
2. Select a single source file.
3. The Hub registers it as a project with status `IMPORTING` while it is processed.

### Register a live project

1. Click the **Live** tab.
2. Press **Scan**. The Hub walks the host filesystem and returns a list of *candidates*, each showing:
   - `name` – directory name
   - `directory` – absolute path on the host
   - `hasConfigFile` – whether a PRJXP config file was detected
   - `languages` – detected source languages (e.g. `["Java"]`, `["Kotlin"]`)
3. For each candidate you want to index, press **Register**. The Hub records the project with `kind: "LIVE"` and the candidate's `rootDir`, then removes it from the candidate list.

> **Tip:** A live project is indexed *in place*; the Hub reads from the directory you registered. You do not need to copy files into the container.

## The Indexing Lifecycle

After a project is created (by any of the three methods above) it moves through a short lifecycle:

```
IMPORTING  ──►  READY
```

| Status | Meaning |
|--------|---------|
| `IMPORTING` | The Hub is chunking source files, computing embeddings, and building the code graph. The project is not yet searchable. |
| `READY` | Indexing is complete. The project appears in `listProjects()` and all query tools accept it as a `projectName`. |

You can check progress at any time:

- **In the UI:** the project card shows the current status.
- **In the chat:** ask the assistant to call `listProjects()`. The response lists every searchable project together with its **last index update** timestamp.

While a project is still `IMPORTING`, query tools that require a `projectName` will not return results for it. Wait until the status flips to `READY` before asking questions.

## Asking Your First Question

Once at least one project shows `READY`, open the **Chat** view and type a natural-language question. Under the hood the assistant selects from a toolbox of retrieval and navigation tools. The most common first-call pattern is:

1. **Discover** – `vectorSearch(projectName, userQuestion)`
   Returns up to 10 file hits, each with a `chunk_id`, a relevance `score`, and a short snippet.

2. **Read** – `readChunks(projectName, ids)`
   Pass 1–3 `chunk_id` values from the previous step to retrieve the full chunk text.

3. **Refine** – `grep(project, query)` or `readBySignature(project, method)`
   Narrow down to an exact identifier, error string, or a single method body.

### Example session

```
You:  How does the import flow handle a failed archive upload?

Assistant (tool call):  vectorSearch(projectName="my-project",
                                     userQuestion="archive upload error handling")
                        → 3 hits, top score 0.87, file: import.component.ts

Assistant (tool call):  readChunks(projectName="my-project",
                                   ids="chunk-0042,chunk-0043")

Assistant:  In `ImportComponent.onFileSelected`, the `uploadArchive`
            observable emits an error branch that logs to the console
            and shows an alert with the server-provided message.
```

### Choosing the right tool at a glance

| You know… | Use |
|-----------|-----|
| A concept or "where is X handled?" | `vectorSearch` → `readChunks` |
| An exact identifier, string, or error message | `grep` |
| A single method or class you want to read | `readBySignature` |
| Several symbols in one file | `readFile` |
| What a file imports / what depends on it | `graphFile` |
| Call / inheritance edges of one symbol | `graphNode` |
| "What is X wired to?" (bounded subgraph) | `graphSearch` |
| Which configuration property controls a behaviour | `listConfig` |
| High-level architecture, no starting class | `graphClusterOverview` / `semanticGraphOverview` |

All tools require the **project name** exactly as it appears in `listProjects()`. If you are unsure of the name, ask the assistant to call `listProjects()` first.

## What to Do Next

- Import a second project (or register another live directory) to compare results across codebases.
- Experiment with `graphSearch` and `semanticGraphOverview` to explore architecture without naming a specific class.
- Re-import after a code change: the Hub re-indexes the project and updates the **last index update** timestamp visible in `listProjects()`.

_This document was generated with Doc|Pipe._

