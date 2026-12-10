# Projects

The **Projects** page is the central management view in the PRJXP Hub web UI. It lists every project that has been imported into your Hub, shows its current pipeline status, and provides the actions you need to keep the index current: reindexing, reimporting, embedding dependencies, and pulling updates from GitHub.

The page loads the project list on open and refreshes it automatically every **10 seconds** so that counts, statuses, and the live-update indicator stay in sync with the backend.

---

## Project Status & Lifecycle

Each project carries two independent status fields:

| Field | Meaning | Observed values |
|---|---|---|
| `status` | Overall project health | `READY`, `FAILED`, `IMPORTING` (any other value renders with a neutral badge) |
| `reindexStatus` | Current phase of the indexing pipeline | `IDLE`, `IMPORTING`, `CHUNKING`, `EMBEDDING`, `DOCPIPE`, `COMPLETE`, `FAILED` |

The UI renders a **status badge** next to each project name:

- `READY` → green badge (`status-ready`)
- `FAILED` → red badge (`status-failed`)
- All other values → neutral badge (`status-default`)

A reindex is considered **active** when `reindexStatus` is one of `CHUNKING`, `EMBEDDING`, `IMPORTING`, or `DOCPIPE`. While active, the project row displays a **progress bar** whose width equals `reindexProgress` (0–100 %).

When a reindex finishes (`COMPLETE` or `FAILED`), the UI:

1. Stops the 2-second status poll.
2. Reloads the project list to pick up updated `chunkCount` / `embeddingCount`.
3. Resets `reindexStatus` to `IDLE` and `reindexProgress` to `0` after **5 seconds**, so the list returns to a clean state.

---

## Viewing & Filtering Projects

### Project list

On page load the component calls `getProjects()` and renders every returned `ProjectInfo` as a row. Each row shows:

- Project **name**
- **Status** badge
- **Chunk count** and **embedding count**
- A **progress bar** (only while a reindex is active)
- Action buttons (see below)

Clicking a row selects the project and opens the **project detail card** panel.

### Search filter

A text input at the top of the list filters projects by name. The match is **case-insensitive** and uses substring matching:

```
project-a   →  matches "project-a"
PROJECT-A   →  also matches "project-a"
```

An empty filter returns all projects.

### Periodic refresh

The list re-fetches every **10 seconds** via an internal timer. This keeps the live-update indicator and counts current without requiring a manual reload. The timer is cleared when you navigate away from the page.

If a project is found with an active reindex on any refresh (for example after a browser tab reload), the component **resumes** the 2-second reindex-status poll automatically.

---

## Creating & Editing Projects

Both creation and editing use the same **YAML editor dialog**.

### Create

Click **Create Project** to open the editor with a blank form. The form fields correspond to the `PrjxpYamlConfig` model:

| Field | Type | Example |
|---|---|---|
| `name` | string | `my-service` |
| `rootDir` | string | `.` |
| `chunoWhiteList` | string (comma-separated) | `java,ts` |
| `tibedBatchSize` | number | `32` |
| `prompt` | string or null | *(optional)* |
| `fulltext` | boolean | *(optional)* |
| `embedDependencies` | boolean | *(optional)* |

On save the component calls `createProject(config)`, reloads the list, and closes the dialog.

### Edit

Select a project, then click **Edit**. The editor opens pre-filled with the project's current configuration. On save the component calls `updateProject(name, { rootDir, chunoWhiteList, tibedBatchSize, prompt, fulltext, embedDependencies })`, reloads the list, and closes the dialog.

### Close without saving

Clicking **Close** (or the dialog's dismiss control) hides the editor without persisting changes.

---

## Reindexing

Reindexing re-runs the full pipeline (import → chunk → embed) for a project.

### Trigger

Click **Reindex** on a project row. A **confirmation dialog** appears showing the project name.

- **Confirm** → calls `reindexProject(name)`, closes the dialog, and starts a **2-second poll** on `getReindexStatus(name)`.
- **Cancel** → closes the dialog and clears the pending project name. No reindex is started.

### Progress tracking

While the poll is active the component updates the project row in place:

```
reindexStatus:  IMPORTING → CHUNKING → EMBEDDING → (DOCPIPE) → COMPLETE
reindexProgress:  0 → 25 → 42 → … → 100
```

The progress bar in the list reflects `reindexProgress` in real time. Polling stops automatically when the status reaches `COMPLETE` or `FAILED`.

### Cleanup

Five seconds after the terminal status, the UI resets `reindexStatus` to `IDLE` and `reindexProgress` to `0`, and the progress bar disappears.

---

## GitHub Import & Update

### Import a new project from GitHub

Click **Import from GitHub** to open a dialog with two fields:

| Field | Description |
|---|---|
| **URL** | The repository URL, e.g. `https://github.com/foo/bar.git` |
| **Token** *(optional)* | A GitHub personal access token for private repositories |

After you submit:

1. The dialog switches to a **running** state and the component calls `importGithub(url, token)`.
2. A new project appears in the list with status `IMPORTING`.
3. The component polls `getGithubOperations()` every **2 seconds**, looking for an entry whose `key` matches the URL.
4. **Success** (`status: "SUCCESS"`) → the dialog shows the success message (e.g. *"Imported bar"*) and **auto-closes after 1.5 seconds**. The list reloads.
5. **Failure** (`status: "FAILED"`) → the dialog shows the error message (e.g. *"git clone exited with code 128"*) and **stays open** so you can retry.
6. **Timeout** → if the operation is still `PENDING` after **300 seconds**, the poll stops and the dialog shows *"Timed out waiting for the GitHub operation"*. The dialog stays open.
7. **Transient poll error** (network hiccup) → polling continues; the dialog is unaffected.

You can also close the dialog manually at any time; this stops the poll and resets the status to `idle`.

### Update an existing GitHub project

Select a project that was imported from GitHub, then click **Update from GitHub**. The component calls `updateGithub(name)` and polls `getGithubOperations()` using the project name as the key (same 2-second interval, 300-second deadline).

- **Success** → a **success toast** appears with the operation message (e.g. *"Updated project-a"*).
- **Failure** → an **error toast** appears with the message (e.g. *"git pull exited with code 1"*).

The list reloads after the request is accepted.

---

## Additional Actions

These actions operate on the **currently selected** project. If no project is selected, the button is a no-op.

| Action | What it does |
|---|---|
| **Embed Dependencies** | Calls `embedDependencies(name)`. Triggers materialisation of dependency libraries into the index. The list reloads when the call returns. |
| **Reimport** | Calls `reimportProject(name)`. Re-runs the import phase for the project. The list reloads when the call returns. |
| **DocPipe** | Calls `docpipeProject(name)`. Starts the documentation pipeline phase. The component begins polling reindex status (the `DOCPIPE` phase is tracked the same way as other reindex phases). |
| **Delete** | Calls `deleteProject(name)`. The project is removed from the list. If the deleted project was selected, the selection is cleared. |

---

## Polling & Timers at a Glance

The Projects page runs three independent timers. All are cleaned up when you leave the page (`ngOnDestroy`).

| Timer | Interval | Stops when |
|---|---|---|
| List refresh (`loadProjects`) | 10 s | Page unmount |
| Reindex status poll | 2 s | Status reaches `COMPLETE` or `FAILED`; page unmount |
| GitHub operation poll | 2 s | Operation leaves `PENDING`; 300 s deadline; dialog closed; page unmount |

No user-facing configuration is required for any of these intervals; they are fixed in the component.

_This document was generated with Doc|Pipe._

