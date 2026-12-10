# Chat

The Chat panel in the PRJXP Hub web UI lets you ask questions about indexed project source code. It combines a large-language-model (LLM) backend with optional retrieval-augmented generation (RAG) over your project's code chunks and optional tool execution, all delivered via server-sent events (SSE) streaming.

## Selecting a Model

The chat uses a model selected from the list returned by the Hub backend. Each model entry exposes three properties:

| Property | Example | Purpose |
|---|---|---|
| `stereoType` | `default`, `coder` | Identifier used for selection and persistence |
| `serverType` | `ollama` | Backend server type |
| `modelName` | `llama3` | Concrete model name on the server |

On page load the component calls `getChatModels()` and applies the following logic:

1. If a previously persisted model (from `localStorage`) still exists in the returned list, it is restored.
2. Otherwise the **first** model in the list is selected.
3. If the backend returns an empty list, the current selection is left unchanged.

The selected model name is displayed in the status bar at the top of the chat panel.

## Project Context and RAG Retrieval

The `projectContext` signal (a project name string or `null`) controls whether retrieval-augmented generation is active for a given question.

- **`projectContext` is `null`** – the request is sent without a project. The thinking indicator shows *"Verabeite…"* (Processing).
- **`projectContext` is set** (e.g. `"prjxp"`) – the backend performs a RAG search over that project's indexed chunks before generating an answer. The thinking indicator shows *"RAG-Suche läuft…"* (RAG search running).

When the final `complete` SSE event arrives, the assistant message carries a `ragContext` array containing the retrieved chunks that informed the answer. You can inspect this context in the rendered message.

The project context is passed as the third argument to the streaming call:

```ts
chatService.sendStreaming(text, modelName, projectContext, useTools, history)
```

## Tool Execution

The `useTools` boolean flag (default `false`) enables the LLM to call PRJXP tools such as `vectorSearch`, `grep`, `readFile`, `readBySignature`, `graphNode`, and others during a conversation turn.

When enabled, the backend may emit a `phase` SSE event with `phase: "tools"`. The UI updates the thinking bubble to display the tool-execution message and any `toolCalls` data returned by the backend. The final assistant message also includes the `toolCalls` array so you can see which tools were invoked.

## Sending Messages and Streaming

When you type a question and press send, the following sequence occurs:

1. **History is assembled.** The last **10** messages (excluding internal `thinking`-role messages) are mapped to `{ role, content }` pairs and passed to the backend.
2. **User message is appended** to the visible conversation.
3. **A thinking bubble** is inserted with an initial status text (see Project Context above).
4. **`isSending` is set to `true`**, disabling the input.
5. **`sendStreaming`** is called with five arguments:

   ```ts
   sendStreaming(
     text,            // the user's question
     modelName,       // selected model stereoType
     projectContext,  // project name or null
     useTools,        // boolean
     history          // last 10 { role, content } pairs
   )
   ```

6. **SSE events** update the UI in real time:

   | SSE event | Effect |
   |---|---|
   | `phase` | Updates the thinking bubble text (and `toolCalls` if `phase === "tools"`). |
   | `complete` | Replaces the thinking bubble with the final assistant message (includes `ragContext` and `toolCalls`). Sets `isSending` to `false`. |
   | `error` | Replaces the thinking bubble with an error message. Sets `isSending` to `false`. |

7. **Auto-scroll.** After every message change the message area scrolls to the bottom so the newest content is visible.

If the HTTP request itself fails (network error, etc.), the thinking bubble is replaced with an `Error: …` message and `isSending` is reset.

## Chat Settings

Open the settings dialog by clicking the **settings (gear) icon** button in the chat header. The dialog lets you change three values:

| Setting | Type | Description |
|---|---|---|
| **Model** | string | Select from the available chat models (see *Selecting a Model*). |
| **Project context** | string or *none* | The project whose code chunks are used for RAG retrieval. |
| **Use tools** | checkbox | Toggle LLM tool execution on or off. |

When you close the dialog, the selected values are applied to the active chat session and **persisted to `localStorage`** so they survive page reloads.

## Persistence and Clearing

- **Messages** are saved to `localStorage` via the panel-state service every time the message list changes. On page reload, previously saved messages are restored and the view scrolls to the bottom.
- **Settings** (model, project context, use-tools) are persisted separately and restored on load.
- **Clear chat.** Clicking the **clear** button removes all messages from the current session and deletes the persisted copy from `localStorage`. The conversation starts fresh with an empty state.

_This document was generated with Doc|Pipe._

