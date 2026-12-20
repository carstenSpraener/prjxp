package de.spraener.prjxp.common.mcp;

import de.spraener.prjxp.common.chat.KIChat;
import de.spraener.prjxp.common.config.PrjXPConfig;
import de.spraener.prjxp.common.config.McpServerReference;
import de.spraener.prjxp.common.toolregistry.ToolRegistry;
import dev.langchain4j.mcp.client.McpClient;
import dev.langchain4j.mcp.client.DefaultMcpClient;
import dev.langchain4j.mcp.client.transport.McpTransport;
import dev.langchain4j.mcp.client.transport.stdio.StdioMcpTransport;
import dev.langchain4j.mcp.client.transport.http.StreamableHttpMcpTransport;
import lombok.RequiredArgsConstructor;
import lombok.extern.java.Log;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

@Component
@RequiredArgsConstructor
@Log
public class McpClientManager {
    private final PrjXPConfig cfg;
    private final ToolRegistry toolRegistry;
    private final List<McpClient> activeClients = new ArrayList<>();
    /**
     * Servers that could not be connected during bean initialization — typically the hub's
     * own {@code /mcp} endpoint, which only accepts requests after the web server starts.
     * They are retried once the application is ready.
     */
    private final List<McpServerReference> pendingServers = new CopyOnWriteArrayList<>();

    @PostConstruct
    public void init() {
        if (cfg.getMcpServers() == null) return;

        for (McpServerReference ref : cfg.getMcpServers()) {
            if (!initialize(ref)) {
                pendingServers.add(ref);
            }
        }
    }

    /**
     * Second attempt after the embedded server is listening. Without this, the hub's own MCP
     * tools would stay unavailable for the whole process and the first start would log a
     * connection error for a purely internal race.
     */
    @EventListener(ApplicationReadyEvent.class)
    @Order(1)
    public void retryPendingServers() {
        for (McpServerReference ref : List.copyOf(pendingServers)) {
            if (initialize(ref)) {
                pendingServers.remove(ref);
                log.info("MCP-Server '" + ref.getName() + "' nach dem Start verbunden.");
            }
        }
    }

    /** Returns true when the server was initialized (or deliberately skipped), false when it should be retried. */
    private boolean initialize(McpServerReference ref) {
        try {
            log.info("Initialisiere MCP Server: " + ref.getName() + " (type=" + ref.getType() + ")");

            if ("groovy".equalsIgnoreCase(ref.getType())) {
                // Groovy script tools: load from scriptDir into ToolRegistry
                String scriptDir = ref.getScriptDir();
                if (scriptDir == null || scriptDir.isBlank()) {
                    scriptDir = "./groovyTools"; // default relative to project root
                }
                Path dirPath = Path.of(System.getProperty("user.dir")).resolve(scriptDir);
                toolRegistry.loadGroovyTools(dirPath);
            } else if ("stdio".equalsIgnoreCase(ref.getType())) {
                // 1. Baue die vollständige Command-Liste zusammen (Befehl + Argumente)
                List<String> fullCommand = new ArrayList<>();
                fullCommand.add(ref.getCommand()); // z.B. "npx"
                if (ref.getArgs() != null) {
                    fullCommand.addAll(ref.getArgs()); // z.B. ["-y", "@modelcontextprotocol/server-filesystem", ...]
                }

                // 2. Übergib die gesamte Liste direkt an .command(...)
                McpTransport transport = StdioMcpTransport.builder()
                        .command(fullCommand)
                        .logEvents(false)
                        .build();

                // 3. MCP Client erzeugen
                McpClient client;
                try {
                    client = DefaultMcpClient.builder()
                            .key(ref.getName())
                            .transport(transport)
                            .toolExecutionTimeout(Duration.ofSeconds(60))
                            .build();
                } catch (RuntimeException e) {
                    closeQuietly(transport);
                    throw e;
                }

                activeClients.add(client);
                toolRegistry.registerMcpClient(client); // Register in ToolRegistry
            } else if ("http".equalsIgnoreCase(ref.getType())) {
                String url = ref.getUrl();
                if (url == null || url.isBlank()) {
                    log.severe("HTTP MCP Server '" + ref.getName() + "' has no URL configured. Skipping.");
                    return true;
                }

                McpTransport httpTransport = StreamableHttpMcpTransport.builder()
                        .url(url)
                        .logRequests(false)
                        .logResponses(false)
                        .build();

                McpClient httpClient;
                try {
                    httpClient = DefaultMcpClient.builder()
                            .key(ref.getName())
                            .transport(httpTransport)
                            .toolExecutionTimeout(Duration.ofSeconds(60))
                            .build();
                } catch (RuntimeException e) {
                    closeQuietly(httpTransport);
                    throw e;
                }

                activeClients.add(httpClient);
                toolRegistry.registerMcpClient(httpClient); // Register in ToolRegistry
            } else {
                log.warning("Unknown MCP server type '" + ref.getType() + "' for server '" + ref.getName() + "'. Skipping.");
            }
            return true;
        } catch (Exception e) {
            log.warning("MCP-Server '" + ref.getName() + "' noch nicht erreichbar (" + e.getMessage()
                    + ") — neuer Versuch, sobald die Anwendung gestartet ist.");
            return false;
        }
    }

    private void closeQuietly(McpTransport transport) {
        try {
            transport.close();
        } catch (Exception ignored) {
            // Best effort cleanup of a client that failed to initialize.
        }
    }

    public List<McpClient> getActiveClients() {
        return activeClients;
    }

    /**
     * Wraps the given chat in a {@link McPEnablingKIChatDecorator} so the LLM can call the
     * configured MCP tools. Returns the input unchanged when it is {@code null} or no MCP
     * client is active, so callers can apply this unconditionally.
     */
    public KIChat decorate(KIChat chat) {
        if (chat == null) {
            return null;
        }
        if (activeClients.isEmpty()) {
            return chat;
        }

        String project = cfg.getMcpServers().stream()
                .filter(ref -> ref.getDefaultProject() != null && !ref.getDefaultProject().isBlank())
                .map(McpServerReference::getDefaultProject)
                .findFirst()
                .orElse(null);

        log.info("Verpacke KIChat in McPEnablingKIChatDecorator mit " + activeClients.size() + " aktiven MCP-Servern.");
        return new McPEnablingKIChatDecorator(chat, activeClients, project);
    }

    @PreDestroy
    public void shutdown() {
        log.info("Fahre MCP-Server herunter...");
        for (McpClient client : activeClients) {
            try {
                client.close();
            } catch (Exception ignored) {}
        }
    }
}
