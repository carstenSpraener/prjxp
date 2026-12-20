package de.spraener.prjxp.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.util.StreamUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;

@Component
@ConditionalOnProperty(name = "prjxp.hub.enabled", havingValue = "true")
public class McpCompatibilityFilter extends OncePerRequestFilter {

    private static final String MCP_PATH = "/mcp";
    private static final String SUPPORTED_PROTOCOL_VERSION = "2025-11-25";
    private static final int UNSUPPORTED_PROTOCOL_VERSION = -32022;

    private final ObjectMapper objectMapper;

    public McpCompatibilityFilter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !"POST".equalsIgnoreCase(request.getMethod()) || !request.getRequestURI().endsWith(MCP_PATH);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        byte[] requestBody = StreamUtils.copyToByteArray(request.getInputStream());
        JsonNode message = parseJson(requestBody);

        if (message == null || !message.isObject()) {
            filterChain.doFilter(new BufferedRequestWrapper(request, requestBody), response);
            return;
        }

        String method = message.path("method").asText();
        if ("server/discover".equals(method)) {
            writeUnsupportedProtocolError(response, message.path("id"));
            return;
        }

        if ("initialize".equals(method)) {
            JsonNode capabilities = message.path("params").path("capabilities");
            if (capabilities.isObject()) {
                ((ObjectNode) capabilities).remove("elicitation");
                requestBody = objectMapper.writeValueAsBytes(message);
            }
        }

        filterChain.doFilter(new BufferedRequestWrapper(request, requestBody), response);
    }

    private JsonNode parseJson(byte[] body) {
        if (body.length == 0) {
            return null;
        }
        try {
            return objectMapper.readTree(body);
        } catch (IOException ex) {
            // Keep invalid payload handling in the MCP endpoint layer.
            return null;
        }
    }

    /**
     * The server implements the legacy protocol only. A successful {@code server/discover}
     * would make modern clients (langchain4j &gt;= 1.20) skip the session-based
     * {@code initialize} handshake, so subsequent requests arrive without
     * {@code Mcp-Session-Id} and are rejected with HTTP 400. Reporting the supported
     * legacy version as an error makes those clients negotiate down instead.
     */
    private void writeUnsupportedProtocolError(HttpServletResponse response, JsonNode idNode) throws IOException {
        ObjectNode errorResponse = objectMapper.createObjectNode();
        errorResponse.put("jsonrpc", "2.0");
        if (idNode == null || idNode.isMissingNode() || idNode.isNull()) {
            errorResponse.putNull("id");
        } else {
            errorResponse.set("id", idNode);
        }

        ObjectNode error = errorResponse.putObject("error");
        error.put("code", UNSUPPORTED_PROTOCOL_VERSION);
        error.put("message", "Unsupported protocol version");
        error.putObject("data").putArray("supported").add(SUPPORTED_PROTOCOL_VERSION);

        response.setStatus(HttpServletResponse.SC_OK);
        response.setContentType("application/json");
        response.getWriter().write(objectMapper.writeValueAsString(errorResponse));
    }

    private static class BufferedRequestWrapper extends HttpServletRequestWrapper {
        private final byte[] body;

        BufferedRequestWrapper(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream inputStream = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public int read() {
                    return inputStream.read();
                }

                @Override
                public boolean isFinished() {
                    return inputStream.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener readListener) {
                    throw new UnsupportedOperationException("Async read is not supported");
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
        }

        @Override
        public int getContentLength() {
            return body.length;
        }

        @Override
        public long getContentLengthLong() {
            return body.length;
        }

        @Override
        public String getHeader(String name) {
            if ("Content-Length".equalsIgnoreCase(name)) {
                return String.valueOf(body.length);
            }
            if ("Transfer-Encoding".equalsIgnoreCase(name)) {
                return null;
            }
            return super.getHeader(name);
        }

        @Override
        public Enumeration<String> getHeaders(String name) {
            if ("Content-Length".equalsIgnoreCase(name)) {
                return Collections.enumeration(List.of(String.valueOf(body.length)));
            }
            if ("Transfer-Encoding".equalsIgnoreCase(name)) {
                return Collections.emptyEnumeration();
            }
            return super.getHeaders(name);
        }
    }
}
