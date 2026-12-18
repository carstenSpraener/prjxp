# mcp-proxy

A **stdio → streamable-http bridge** for MCP clients. Some AI agents (for example
**Kiro**) require HTTPS for the streamable-http transport and reject self-signed
certificates. The proxy runs as a plain Java process that speaks **stdio** to the
agent and **streamable-http** to the [mcp-server](../mcp-server/README.md).

## Architecture

```
Agent (stdio) ──stdin/stdout──> java -jar mcp-proxy-all.jar ──HTTP──> http://localhost:7007/mcp
```

The proxy is a **transparent JSON-RPC relay**: it reads newline-delimited messages
from stdin, forwards them as HTTP POST to the upstream MCP server and relays the
responses back to stdout. All logs go to stderr only.

## Usage

```bash
java -jar mcp-proxy/build/libs/mcp-proxy-all.jar \
  --server-url http://localhost:7007/mcp \
  [--timeout-seconds 300]
```

## Agent configuration (Kiro example)

```json
{
  "mcpServers": {
    "prjxp": {
      "command": "java",
      "args": [
        "-jar", "/path/to/mcp-proxy-all.jar",
        "--server-url", "http://localhost:7007/mcp"
      ]
    }
  }
}
```

## Build

```bash
./gradlew :mcp-proxy:shadowJar   # produces mcp-proxy-all.jar
```

The proxy is a **plain Java** application — no Spring Boot, no web server. Startup
time < 200 ms, JAR size ~2–3 MB.
