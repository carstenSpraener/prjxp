/**
 * Prompt template resolution for the DocPipe documentation pipeline.
 *
 * <p>This package provides the mechanism for transforming Handlebars-based prompt
 * templates into fully resolved prompts that are sent to a Large Language Model (LLM).
 * It implements a plugin architecture where project-specific data—such as source code
 * skeletons, raw file dumps, tool descriptions, and dynamically computed values—is
 * injected into templates at resolution time.</p>
 *
 * <h2>Architecture</h2>
 *
 * <p>The package is built around two central abstractions:</p>
 * <ul>
 *   <li><b>{@link TemplateResolver}</b> — the core SPI (Service Provider Interface).
 *       Each implementation declares a unique helper ID (and optional aliases) and a
 *       {@code resolve} method that produces a string fragment for a given Handlebars
 *       invocation. All resolvers are Spring-managed components discovered automatically.</li>
 *   <li><b>{@link PromptResolvingService}</b> — the orchestrating service. It reads a
 *       template file from the project's {@code .docpipe} configuration directory,
 *       registers every {@code TemplateResolver} as a Handlebars helper (via an internal
 *       {@code TRHelper} adapter), compiles the template, and applies it with the
 *       {@code DPContentCreation} argument map as the execution context.</li>
 * </ul>
 *
 * <h2>Built-in Resolvers</h2>
 *
 * <p>The following resolvers are provided out of the box:</p>
 * <ul>
 *   <li><b>{@link SourceSkeletonResolver}</b> ({@code src-skeleton}) — generates
 *       simplified, language-agnostic skeletons of source files using pluggable
 *       {@code SourceSkeletonizer} strategies.</li>
 *   <li><b>{@link SourceDumpResolver}</b> ({@code src-dump}, alias {@code java-src-dump})
 *       — dumps the raw content of source files from a directory into Markdown code
 *       blocks, with optional recursive scanning and extension filtering.</li>
 *   <li><b>{@link GRResolver}</b> ({@code gr}) — enriches a block of prompt text using
 *       {@code GRPromptEnrichment} keyed by a project identifier.</li>
 *   <li><b>{@link URLResolver}</b> ({@code URL}) — reads and inlines the content of a
 *       file addressed by a URL path relative to the configuration directory.</li>
 *   <li><b>{@link GroovyResolver}</b> ({@code groovy}) — executes an inline Groovy script
 *       with access to the base directory, Handlebars options, Spring application
 *       context, and the current template context, returning the script's result.</li>
 *   <li><b>{@link McpProjectResolver}</b> ({@code mcp-project}, alias {@code mcpProject})
 *       — injects MCP tool descriptions and the active project name so the LLM can
 *       invoke tools for project exploration.</li>
 *   <li><b>{@link CurrentFileResolver}</b> ({@code currentFile}) — reads and inlines the
 *       content of the file identified in the template context.</li>
 * </ul>
 *
 * <h2>Primary Entry Point</h2>
 *
 * <p>Callers interact with this package through
 * {@link PromptResolvingService#resolve(de.spraener.prjxp.docpipe.content.ContentCreationTask)}.
 * This method locates the template file, performs full Handlebars resolution with all
 * registered resolvers, optionally persists the resolved prompt to disk, and returns
 * the final prompt string ready for LLM consumption.</p>
 *
 * <h2>Error Handling</h2>
 *
 * <p>Failures during individual resolver execution are wrapped in
 * {@link TemplateException} (a {@link RuntimeException}), which propagates up through
 * the Handlebars helper invocation. Resolvers that support graceful degradation
 * (e.g., {@code SourceSkeletonResolver}) may fall back to a raw file dump and log a
 * warning instead of throwing.</p>
 *
 * <h2>Extending the Package</h2>
 *
 * <p>To add a new dynamic data source to prompts, implement {@link TemplateResolver},
 * annotate the class with {@code @Component}, and return a unique ID from
 * {@link TemplateResolver#getID()}. The resolver will be automatically registered as a
 * Handlebars helper by {@code PromptResolvingService}—no further wiring is required.</p>
 *
 * @see PromptResolvingService
 * @see TemplateResolver
 * @see TemplateException
 */
package de.spraener.prjxp.docpipe.prompt;

//_This document was generated with Doc|Pipe and qwen3.6-27b-ud-mlx_

