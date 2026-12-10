## What is Doc|Pipe and what problem does it solve?

Doc|Pipe is a pipeline-driven documentation generation system. It automates the production of technical documentation (architecture assessments, API references, data-model descriptions, READMEs) by combining **project-structure awareness** with **LLM-based content synthesis**.

The core problem it addresses: in legacy or organically grown codebases, documentation is either absent, stale, or requires hours of manual effort to produce. Doc|Pipe eliminates that cost by:

1. **Discovering** documentation jobs from a declarative `.dp/` directory in the project tree.
2. **Resolving** Handlebars prompt templates with actual project data (source files, directory listings, file contents).
3. **Generating** content via a configurable LLM (selected by *stereotype*).
4. **Caching** results via SHA-256 prompt hashing so unchanged inputs never trigger a redundant LLM call.
5. **Writing** output files in parallel through a fixed thread pool.

### Project layout

A Doc|Pipe-enabled project contains a `.dp/` directory:

```
my-project/
├── .dp/
│   ├── documents.json          ← job definition (array of DPContentCreation)
│   ├── content-hashes.properties  ← SHA-256 cache (auto-managed)
│   └── prompts/
│       ├── architecture.prompt.txt
│       └── src-doc.prompt.txt
├── src/
│   └── main/java/...
└── ...
```

The `documents.json` file is a JSON array of `DPContentCreation` objects:

```json
[
  {
    "forEach": "**/*.java",
    "outputFile": ".md",
    "outputDir": "docs/api",
    "stereotype": "doc-writer",
    "prompt": "prompts/src-doc.prompt.txt",
    "filterList": "noSurroundingCodeBlock"
  },
  {
    "outputFile": "ARCHITECTURE.md",
    "stereotype": "arch-assessor",
    "prompt": "prompts/architecture.prompt.txt"
  }
]
```

The `forEach` field accepts a glob pattern. At job-creation time, `JobCreationService` walks the project root, matches every file against the pattern, and **clones** the `DPContentCreation` entry once per match—injecting the matched path into `args["currentFile"]`. This is how a single template entry produces one document per source file.

### Execution flow

```
DocPipeCliApp.main()
  → DocPipeArgsParser.parseArgs()
  → DocPipeRunner.run()
      → JobCreationService.readJobs()       // discover .dp/ dirs
      → for each DPContentCreation:
          ContentCreationService.createContent(task)
            → PromptResolvingService.resolve()   // Handlebars + resolvers
            → ContentUpdateRequiredController    // hash check
            → LLMService.chat()                  // model call
            → ContentFilter chain                // post-processing
            → OutputSink (FileOutputSink)        // write file
```

Tasks are submitted to a `FixedThreadPool` (size configurable via `prjxp.docpipe.maxthreads`, default 5).

---

## How does the template resolution mechanism work?

Prompt resolution is handled by `PromptResolvingService`. It uses the **Handlebars** templating engine and treats every registered `TemplateResolver` bean as a Handlebars helper. The resolution pipeline is:

1. **Read** the raw template file from `.dp/<prompt-filename>`.
2. **Register** all `TemplateResolver` implementations as named helpers (by `getID()` and any `getAliases()`).
3. **Compile** the template inline (`handlebars.compileInline(...)`).
4. **Apply** the template with the task's `args` map as the Handlebars context.
5. **Return** the fully resolved prompt string.

### Template syntax example

A prompt template file (`.dp/prompts/src-doc.prompt.txt`):

```handlebars
You are a technical documentation writer.

Here is the source file {{currentFile}}:

{{#src-dump "../src" ending="java" scanSubs=false}}
{{/src-dump}}

Write a concise API reference for the class above.
Include: purpose, public methods, parameters, return types, and exceptions.
Format the output as Markdown.
```

When the `forEach` glob matches `src/main/java/com/acme/OrderService.java`, the `currentFile` context entry is set to `src/main/java/com/acme/OrderService.java`, and the `src-dump` helper injects the actual file content. The final prompt sent to the LLM is a single, fully-resolved string.

### Built-in resolvers

| Helper ID | Aliases | Purpose |
|-----------|---------|---------|
| `src-dump` | `java-src-dump` | Dumps raw source files (filtered by extension) into fenced code blocks |
| `src-skeleton` | — | Dumps *skeletonized* source (implementation lines stripped) via `SourceSkeletonizer` |
| `currentFile` | — | Reads the file identified by `args["currentFile"]` |
| `groovy` | — | Executes an inline Groovy script with bindings (`dir`, `options`, `applicationContext`, `dpContext`, `currentFile`) |
| `URL` | — | Reads a file referenced by a `file:` URL relative to the `.dp/` directory |
| `gr` | — | Delegates to `GRPromptEnrichment` for project-specific enrichment |
| `mcp-project` | `mcpProject` | Injects MCP tool descriptions and the active project name |

### Resolution code path

```java
// PromptResolvingService.java (simplified)
public String resolve(DPContentCreation dpcc, String promptTemplate, File cfgDir)
        throws IOException {
    Handlebars handlebars = new Handlebars();
    handlebars.setStringParams(true);

    for (var tr : templateResolvers) {
        TRHelper trh = new TRHelper(cfgDir, tr);
        handlebars.registerHelper(tr.getID(), trh);
        for (String alias : tr.getAliases()) {
            handlebars.registerHelper(alias, trh);
        }
    }

    var template = handlebars.compileInline(promptTemplate);
    return template.apply(dpcc.getArgs());
}
```

The `TRHelper` adapter wraps each `TemplateResolver.resolve(baseDir, context, options)` call and returns a `Handlebars.SafeString` (preventing HTML-escaping of the injected content). If a resolver throws, the exception is wrapped in a `TemplateException`.

### Optional: storing the resolved prompt

If `DPContentCreation.storePrompt` is set, the fully-resolved prompt is written to that path before the LLM call. This is useful for debugging or auditing what the model actually received.

---

## How can developers extend Doc|Pipe?

Doc|Pipe is designed for open extension at two seams: **prompt-time** (via `TemplateResolver`) and **output-time** (via `ContentFilter`). Both are Spring-managed interfaces—implement the interface, annotate with `@Component`, and the framework auto-discovers your bean.

### Extending prompt resolution: `TemplateResolver`

```java
package com.acme.docpipe;

import com.github.jknack.handlebars.Options;
import de.spraener.prjxp.docpipe.prompt.TemplateResolver;
import org.springframework.stereotype.Component;

import java.io.File;
import java.util.List;

@Component
public class DependencyGraphResolver implements TemplateResolver {

    @Override
    public String getID() {
        return "dep-graph";
    }

    @Override
    public List<String> getAliases() {
        return List.of("dependencies");
    }

    @Override
    public String resolve(File baseDir, Object context, Options options)
            throws Exception {
        // baseDir is the .dp/ directory; its parent is the project root
        File projectRoot = baseDir.getParentFile();
        String path = options.param(0).toString(); // e.g. "pom.xml"

        // ... read the build file, parse dependencies, return a formatted string
        return "Dependencies for " + path + ":\n- org.springframework:spring-core:6.1.0\n- ...";
    }
}
```

Usage in a Handlebars template:

```handlebars
{{dep-graph "pom.xml"}}
```

Or via the alias:

```handlebars
{{dependencies "build.gradle"}}
```

The `resolve` method receives:

- **`baseDir`** – the `.dp/` configuration directory (its parent is the project root).
- **`context`** – the Handlebars context object (typically the `DPContentCreation.args` map, which includes `currentFile` when `forEach` is active).
- **`options`** – Handlebars `Options` for accessing positional params (`options.param(0)`) and named hash params (`options.hash("key", default)`).

### Extending output post-processing: `ContentFilter`

```java
package com.acme.docpipe;

import de.spraener.prjxp.docpipe.content.ContentFilter;
import org.springframework.stereotype.Component;

@Component
public class StripLicenseHeader implements ContentFilter {

    @Override
    public String name() {
        return "stripLicenseHeader";
    }

    @Override
    public String filter(String content) {
        // Remove a leading "/* ... */" block if present
        if (content.startsWith("/*")) {
            int end = content.indexOf("*/");
            if (end > 0) {
                return content.substring(end + 2).stripLeading();
            }
        }
        return content;
    }
}
```

Reference it in `documents.json`:

```json
{
  "outputFile": "README.md",
  "stereotype": "doc-writer",
  "prompt": "prompts/readme.prompt.txt",
  "filterList": "noSurroundingCodeBlock,stripLicenseHeader"
}
```

Filters are applied in the order listed (comma-separated). Unknown filter names are silently skipped.

### The full pipeline per task

```
PromptResolvingService.resolve(task)
    → ContentUpdateRequiredController.onUpdateRequired(prompt, task, updater)
        → [hash matches? skip]
        → LLMService.chat(task, prompt)
        → ContentFilter chain (if filterList set)
        → append ps (post-script suffix, if set)
        → OutputSink.println(content)
        → write hash to content-hashes.properties
```

---

## What are the key benefits for team onboarding and system assessments?

### Zero-time architecture assessments

A single `DPContentCreation` entry with a `src-dump` or `src-skeleton` helper can produce a full architecture document from the actual codebase:

```json
{
  "outputFile": "docs/ARCHITECTURE.md",
  "stereotype": "arch-assessor",
  "prompt": "prompts/architecture.prompt.txt"
}
```

```handlebars
<!-- .dp/prompts/architecture.prompt.txt -->
Analyze the following codebase and produce an architecture assessment.

{{src-dump "../src/main/java" ending="java"}}

Cover:
1. Module/package structure and responsibilities
2. Key design patterns in use
3. External dependencies and their roles
4. Data flow between layers
5. Technical debt observations

Format as a structured Markdown document.
```

The `src-dump` helper walks the directory tree, reads every `.java` file, and injects them as fenced code blocks. The LLM receives the *actual* source—not a description—and produces a grounded assessment. No manual summarization required.

### Per-file API documentation at scale

The `forEach` glob eliminates the need to enumerate files:

```json
{
  "forEach": "src/main/java/**/*.java",
  "outputFile": ".md",
  "outputDir": "docs/api",
  "stereotype": "doc-writer",
  "prompt": "prompts/src-doc.prompt.txt",
  "filterList": "noSurroundingCodeBlock"
}
```

For a project with 200 Java files, this single entry expands into 200 `ContentCreationTask` instances at job-creation time. Each task's `currentFile` arg is set to the relative path, and the `currentFile` resolver in the template reads the actual source. Output files are written as `docs/api/<BaseName>.md`.

### Incremental regeneration (no wasted LLM calls)

`ContentUpdateRequiredController` computes a SHA-256 hash of the *resolved prompt* before each LLM call. The hash is stored in `.dp/content-hashes.properties` keyed by output file path:

```properties
# Generated by DocPipe - Do not modify manually
docs/api/OrderService.md=a3f2b8c1...
docs/api/PaymentGateway.md=7e91d4f0...
docs/ARCHITECTURE.md=c04e2a1b...
```

On subsequent runs, if the prompt hash is unchanged (same template, same source files, same args), the LLM call is **skipped entirely**. Only files whose source or template changed trigger regeneration. This makes CI integration cheap: you can run Doc|Pipe on every commit and pay LLM costs only for files that actually changed.

### Onboarding a new engineer

A new team member can:

1. Clone the repository.
2. Run `docpipe -p my-project` (or let the hub trigger it in-process).
3. Browse the generated `docs/` directory for up-to-date architecture, API references, and data-model descriptions—grounded in the *current* source, not a stale wiki page.

The `DocPipeManifestWriter` writes a `.prjxp-data/docpipe/manifest.json` listing all generated file paths, which the PrjXP hub consumes to surface the documents in its UI.

### In-process hub integration

For IDE-embedded or web-based usage, `DocPipeRunner.runForProject(ProjectDefinition)` executes the same pipeline in-process:

- No `System.exit`—failures throw `DocPipeRunException`.
- A `DocPipeRunResult` collects outputs and failures in thread-safe lists.
- The manifest is written in a `finally` block, so even a partial failure (e.g., one LLM timeout) still exposes the documents that *were* generated.

```java
// Hub-side invocation
try {
    docPipeRunner.runForProject(projectDef);
} catch (DocPipeRunException e) {
    // Partial results are still available via the manifest
    log.warn("DocPipe run had failures: {}", e.getMessage());
}
```

This allows the hub to embed generated documentation directly into its document viewer without a separate CLI step.

_This document was generated with .dp and gemini-3-flash-preview_

