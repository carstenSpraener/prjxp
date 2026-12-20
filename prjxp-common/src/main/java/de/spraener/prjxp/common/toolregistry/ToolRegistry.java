package de.spraener.prjxp.common.toolregistry;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.mcp.client.McpClient;
import dev.langchain4j.model.chat.request.json.JsonSchemaElement;
import dev.langchain4j.model.chat.request.json.JsonStringSchema;
import dev.langchain4j.service.tool.ToolExecutionResult;
import lombok.extern.java.Log;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Central registry for all tools (MCP clients + Groovy script tools).
 * Single source of truth: provides tool descriptions for prompt injection and executes tools on demand.
 */
@Component
@Log
public class ToolRegistry {

    private final List<ToolDefinition> tools = new ArrayList<>();
    /**
     * MCP clients whose tool listing failed during bean initialization. The hub registers its
     * own {@code /mcp} endpoint before the embedded server accepts requests, so an eager
     * listing always fails on the first start; these clients are retried once the application
     * is ready.
     */
    private final List<McpClient> pendingClients = new CopyOnWriteArrayList<>();
    private final GroovyToolExecutor groovyToolExecutor;

    public ToolRegistry(GroovyToolExecutor groovyToolExecutor) {
        this.groovyToolExecutor = groovyToolExecutor;
    }

    /**
     * Register a ToolDefinition directly. The first registration of a name wins; any further
     * registration of the same name is rejected with an exception.
     */
    public void register(ToolDefinition tool) {
        if (tool == null) {
            throw new IllegalArgumentException("Tool definition must not be null");
        }
        tools.stream()
                .filter(t -> t.getName().equals(tool.getName()))
                .findFirst()
                .ifPresent(existing -> {
                    throw new IllegalStateException("Tool '" + tool.getName()
                            + "' is already registered — the first registration wins.");
                });
        tools.add(tool);
    }

    /**
     * Registers a tool, but turns a name collision into a logged error instead of an exception.
     * Used when loading tools from external sources (MCP servers, Groovy scripts) where a single
     * bad tool must not abort the whole startup.
     */
    private void registerLenient(ToolDefinition tool) {
        try {
            register(tool);
        } catch (RuntimeException e) {
            log.severe("Skipping tool registration: " + e.getMessage());
        }
    }

    /** Register an MCP client — extracts its tool definitions and wraps them. */
    public void registerMcpClient(McpClient client) {
        if (!registerMcpTools(client)) {
            pendingClients.add(client);
        }
    }

    /**
     * Second attempt for MCP clients that were not reachable during initialization
     * (most importantly the hub's own server, which starts after the beans). Runs once the
     * application is fully started; a still-failing client stays silent apart from a warning.
     */
    @EventListener(ApplicationReadyEvent.class)
    @Order(2)
    public void retryPendingMcpClients() {
        for (McpClient client : List.copyOf(pendingClients)) {
            if (registerMcpTools(client)) {
                pendingClients.remove(client);
                log.info("MCP tools registered after application start.");
            }
        }
    }

    private boolean registerMcpTools(McpClient client) {
        try {
            List<ToolSpecification> mcpTools = client.listTools();
            for (ToolSpecification spec : mcpTools) {
                ToolDefinition wrapped = new ToolDefinition(
                        spec.name(),
                        spec.description() != null ? spec.description() : "",
                        describeParameters(spec),
                        params -> {
                            ToolExecutionRequest request = ToolExecutionRequest.builder()
                                    .name(spec.name())
                                    .arguments(toJson(params))
                                    .build();
                            ToolExecutionResult result = client.executeTool(request);
                            return result != null ? String.valueOf(result) : "";
                        },
                        spec // keep the original schema for native function calling
                );
                registerLenient(wrapped);
            }
            return true;
        } catch (Exception e) {
            log.warning("MCP tools not available yet (" + e.getMessage()
                    + ") — will retry when the application is ready.");
            return false;
        }
    }

    /** Derives the human-readable parameter map (for prompt injection) from an MCP tool schema. */
    private Map<String, String> describeParameters(ToolSpecification spec) {
        if (spec.parameters() == null || spec.parameters().properties() == null) {
            return Map.of();
        }
        Map<String, String> described = new LinkedHashMap<>();
        for (Map.Entry<String, JsonSchemaElement> entry : spec.parameters().properties().entrySet()) {
            JsonSchemaElement element = entry.getValue();
            String description = (element instanceof JsonStringSchema s && s.description() != null)
                    ? s.description()
                    : String.valueOf(element);
            described.put(entry.getKey(), description);
        }
        return described;
    }

    /** Convert a Map to a simple JSON-like string for MCP tool arguments. */
    private String toJson(Map<String, Object> params) {
        if (params == null || params.isEmpty()) return "{}";
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> entry : params.entrySet()) {
            if (!first) sb.append(",");
            first = false;
            sb.append("\"").append(entry.getKey()).append("\":\"")
              .append(String.valueOf(entry.getValue()).replace("\"", "\\\""))
              .append("\"");
        }
        sb.append("}");
        return sb.toString();
    }

    /** Load Groovy script tools from a directory. Each .groovy file defines one tool. */
    public void loadGroovyTools(Path scriptDir) {
        groovyToolExecutor.loadAndRegister(scriptDir, this::registerLenient);
    }

    /** Get all tool descriptions for prompt injection. */
    public List<String> getToolDescriptions() {
        return tools.stream().map(ToolDefinition::toDescription).toList();
    }

    /** Get the schemas of all registered tools for native function calling. */
    public List<ToolSpecification> specifications() {
        return tools.stream().map(ToolDefinition::toSpecification).toList();
    }

    /** Execute a tool by name with the given parameters. */
    public String execute(String toolName, Map<String, Object> params) {
        return tools.stream()
                .filter(t -> t.getName().equals(toolName))
                .findFirst()
                .map(t -> {
                    try {
                        return t.getExecute().apply(params);
                    } catch (Exception e) {
                        log.severe("Tool execution failed for " + toolName + ": " + e.getMessage());
                        return "Error executing tool '" + toolName + "': " + e.getMessage();
                    }
                })
                .orElseThrow(() -> new IllegalArgumentException("Unknown tool: " + toolName));
    }

    /** Get all registered tools (for testing). */
    public List<ToolDefinition> getTools() {
        return new ArrayList<>(tools);
    }
}
