// prjxp-embed-gateway exposes one OpenAI-compatible embedding endpoint in front
// of several single-model TEI processes running inside the same container.
//
// Routes:
//
//	GET  /v1/models     lists the active models (TEI has no such route)
//	POST /v1/embeddings routes by the request's "model" field to the right TEI
//	GET  /health        aggregates the TEI /health checks
package main

import (
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"net/http"
	"os"
	"sort"
	"strings"
	"time"
)

const maxRequestBody = 32 << 20 // 32 MiB; TEI enforces its own (2 MiB) payload limit

type modelSpec struct {
	key     string
	aliases []string
	port    int
}

// The ports match entrypoint.sh, which starts one TEI process per model.
var registry = []modelSpec{
	{key: "bge-m3", aliases: []string{"baai/bge-m3", "bge-m3"}, port: 8080},
	{key: "mxbai-embed-large-v1", aliases: []string{
		"mixedbread-ai/mxbai-embed-large-v1",
		"mxbai-embed-large-v1",
		"mxbai-embed-large",
	}, port: 8081},
}

type activeModel struct {
	modelSpec
}

func main() {
	models, err := parseModels(os.Getenv("EMBEDDING_MODELS"))
	if err != nil {
		log.Fatalf("invalid EMBEDDING_MODELS: %v", err)
	}

	gw := &gateway{
		models: models,
		byName: map[string]*activeModel{},
		client: &http.Client{
			Transport: &http.Transport{
				MaxIdleConns:          16,
				IdleConnTimeout:       90 * time.Second,
				ResponseHeaderTimeout: 10 * time.Minute,
			},
		},
	}
	for i := range models {
		m := &models[i]
		for _, alias := range m.aliases {
			gw.byName[strings.ToLower(alias)] = m
		}
	}

	mux := http.NewServeMux()
	mux.HandleFunc("/v1/models", gw.handleModels)
	mux.HandleFunc("/v1/embeddings", gw.handleEmbeddings)
	mux.HandleFunc("/health", gw.handleHealth)

	listen := os.Getenv("GATEWAY_LISTEN")
	if listen == "" {
		listen = ":80"
	}
	names := make([]string, 0, len(models))
	for _, m := range models {
		names = append(names, fmt.Sprintf("%s->127.0.0.1:%d", m.key, m.port))
	}
	log.Printf("prjxp-embed-gateway listening on %s (%s)", listen, strings.Join(names, ", "))
	server := &http.Server{
		Addr:              listen,
		Handler:           withLogging(mux),
		ReadHeaderTimeout: 30 * time.Second,
	}
	if err := server.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
		log.Fatalf("gateway failed: %v", err)
	}
}

// parseModels resolves EMBEDDING_MODELS (comma-separated keys or aliases) to the
// active models. Empty means both baked-in models; unknown names are an error so
// a typo fails fast at container start instead of silently hiding a model.
func parseModels(raw string) ([]activeModel, error) {
	if strings.TrimSpace(raw) == "" {
		out := make([]activeModel, 0, len(registry))
		for _, spec := range registry {
			out = append(out, activeModel{modelSpec: spec})
		}
		return out, nil
	}

	lookup := map[string]modelSpec{}
	for _, spec := range registry {
		for _, alias := range spec.aliases {
			lookup[strings.ToLower(alias)] = spec
		}
	}

	seen := map[string]bool{}
	var out []activeModel
	for _, part := range strings.Split(raw, ",") {
		name := strings.TrimSpace(part)
		if name == "" {
			continue
		}
		spec, ok := lookup[strings.ToLower(name)]
		if !ok {
			known := make([]string, 0, len(registry))
			for _, s := range registry {
				known = append(known, s.key)
			}
			return nil, fmt.Errorf("unknown model %q (known: %s)", name, strings.Join(known, ", "))
		}
		if seen[spec.key] {
			continue
		}
		seen[spec.key] = true
		out = append(out, activeModel{modelSpec: spec})
	}
	if len(out) == 0 {
		return nil, errors.New("no models selected")
	}
	return out, nil
}

type gateway struct {
	models []activeModel
	byName map[string]*activeModel
	client *http.Client
}

type openAIError struct {
	Message string `json:"message"`
	Type    string `json:"type"`
	Code    string `json:"code"`
}

type openAIErrorEnvelope struct {
	Error openAIError `json:"error"`
}

func writeJSON(w http.ResponseWriter, status int, payload any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(payload)
}

func writeError(w http.ResponseWriter, status int, message, errType, code string) {
	writeJSON(w, status, openAIErrorEnvelope{Error: openAIError{
		Message: message,
		Type:    errType,
		Code:    code,
	}})
}

func (g *gateway) handleModels(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		w.Header().Set("Allow", http.MethodGet)
		writeError(w, http.StatusMethodNotAllowed, "Method not allowed", "invalid_request_error", "method_not_allowed")
		return
	}
	type modelEntry struct {
		ID      string `json:"id"`
		Object  string `json:"object"`
		Created int64  `json:"created"`
		OwnedBy string `json:"owned_by"`
	}
	data := make([]modelEntry, 0, len(g.models))
	for _, m := range g.models {
		data = append(data, modelEntry{ID: m.key, Object: "model", Created: 0, OwnedBy: "prjxp"})
	}
	writeJSON(w, http.StatusOK, struct {
		Object string       `json:"object"`
		Data   []modelEntry `json:"data"`
	}{Object: "list", Data: data})
}

func (g *gateway) handleEmbeddings(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		w.Header().Set("Allow", http.MethodPost)
		writeError(w, http.StatusMethodNotAllowed, "Method not allowed", "invalid_request_error", "method_not_allowed")
		return
	}

	body, err := io.ReadAll(io.LimitReader(r.Body, maxRequestBody+1))
	if err != nil {
		writeError(w, http.StatusBadRequest, "Could not read request body", "invalid_request_error", "invalid_request")
		return
	}
	if len(body) > maxRequestBody {
		writeError(w, http.StatusRequestEntityTooLarge, "Request body too large", "invalid_request_error", "request_too_large")
		return
	}

	var fields map[string]json.RawMessage
	if err := json.Unmarshal(body, &fields); err != nil || fields == nil {
		writeError(w, http.StatusBadRequest, "Request body must be a JSON object", "invalid_request_error", "invalid_json")
		return
	}

	var requested string
	if rawModel, ok := fields["model"]; ok {
		if err := json.Unmarshal(rawModel, &requested); err != nil {
			writeError(w, http.StatusBadRequest, "Field 'model' must be a string", "invalid_request_error", "invalid_model")
			return
		}
		requested = strings.TrimSpace(requested)
	}
	if requested == "" {
		if len(g.models) != 1 {
			writeError(w, http.StatusBadRequest,
				"Field 'model' is required; available: "+g.availableModels(),
				"invalid_request_error", "model_required")
			return
		}
		requested = g.models[0].key
	}

	target, ok := g.byName[strings.ToLower(requested)]
	if !ok {
		writeError(w, http.StatusNotFound,
			fmt.Sprintf("The model '%s' does not exist or is not enabled. Available: %s", requested, g.availableModels()),
			"invalid_request_error", "model_not_found")
		return
	}

	// Normalise the model field to the canonical TEI served-model-name so TEI
	// does not log alias warnings. All other fields stay untouched.
	canonical, _ := json.Marshal(target.key)
	fields["model"] = canonical
	upstreamBody, err := json.Marshal(fields)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "Could not prepare request", "server_error", "internal_error")
		return
	}

	upstreamURL := fmt.Sprintf("http://127.0.0.1:%d/v1/embeddings", target.port)
	req, err := http.NewRequestWithContext(r.Context(), http.MethodPost, upstreamURL, bytes.NewReader(upstreamBody))
	if err != nil {
		writeError(w, http.StatusInternalServerError, "Could not prepare request", "server_error", "internal_error")
		return
	}
	req.Header.Set("Content-Type", "application/json")
	if auth := r.Header.Get("Authorization"); auth != "" {
		req.Header.Set("Authorization", auth)
	}

	resp, err := g.client.Do(req)
	if err != nil {
		if r.Context().Err() != nil {
			return // client disconnected
		}
		writeError(w, http.StatusBadGateway,
			fmt.Sprintf("Embedding backend for model '%s' is not reachable", target.key),
			"server_error", "upstream_unavailable")
		return
	}
	defer resp.Body.Close()

	if ct := resp.Header.Get("Content-Type"); ct != "" {
		w.Header().Set("Content-Type", ct)
	}
	w.WriteHeader(resp.StatusCode)
	_, _ = io.Copy(w, resp.Body)
}

func (g *gateway) handleHealth(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet && r.Method != http.MethodHead {
		w.Header().Set("Allow", "GET, HEAD")
		writeError(w, http.StatusMethodNotAllowed, "Method not allowed", "invalid_request_error", "method_not_allowed")
		return
	}
	statuses := map[string]string{}
	allOK := true
	for _, m := range g.models {
		client := &http.Client{Timeout: 3 * time.Second}
		resp, err := client.Get(fmt.Sprintf("http://127.0.0.1:%d/health", m.port))
		if err == nil {
			_ = resp.Body.Close()
		}
		switch {
		case err != nil || resp == nil:
			statuses[m.key] = "unreachable"
			allOK = false
		case resp.StatusCode == http.StatusOK:
			statuses[m.key] = "ok"
		default:
			statuses[m.key] = "loading"
			allOK = false
		}
	}
	status := http.StatusOK
	overall := "ok"
	if !allOK {
		status = http.StatusServiceUnavailable
		overall = "loading"
	}
	writeJSON(w, status, struct {
		Status string            `json:"status"`
		Models map[string]string `json:"models"`
	}{Status: overall, Models: statuses})
}

func (g *gateway) availableModels() string {
	names := make([]string, 0, len(g.models))
	for _, m := range g.models {
		names = append(names, m.key)
	}
	sort.Strings(names)
	return strings.Join(names, ", ")
}

type statusRecorder struct {
	http.ResponseWriter
	status int
}

func (s *statusRecorder) WriteHeader(code int) {
	s.status = code
	s.ResponseWriter.WriteHeader(code)
}

func withLogging(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		start := time.Now()
		rec := &statusRecorder{ResponseWriter: w, status: http.StatusOK}
		next.ServeHTTP(rec, r)
		log.Printf("%s %s -> %d (%s)", r.Method, r.URL.Path, rec.status, time.Since(start).Round(time.Millisecond))
	})
}
