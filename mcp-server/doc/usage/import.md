# Import

The Import page in the PRJXP Hub web UI is where you add projects to the platform. It provides three tabs—**Upload**, **Live**, and **Embedded**—each covering a different way to bring source code into PRJXP for chunking, embedding, and retrieval.

## Import Tabs

The Import page presents three tabs, selectable via the tab bar at the top of the page:

| Tab | Purpose |
|-----|---------|
| **Upload** | Upload a project archive (e.g. `.tar.gz`) from your local machine. |
| **Live** | Scan the host filesystem for existing project directories and register them in place. |
| **Embedded** | Upload a file that contains an embedded project (e.g. a `.tgz` bundle). |

The page defaults to the **Upload** tab. Switching tabs does not discard previously imported projects; each tab maintains its own list of imported projects.

## Uploading a Project Archive

The **Upload** tab displays a file-upload zone (drag-and-drop or click-to-browse). When you select an archive file:

1. The UI calls the `uploadArchive` endpoint with the selected file.
2. On success, the returned `ProjectInfo` (name, status) is appended to the list of uploaded projects shown as cards below the zone.
3. On failure, an alert is shown with the server-provided error message.

```
// Example: uploading a project archive
$ tar -czf my-project.tar.gz my-project/
```

After a successful upload the project appears in the list with a status such as `READY` or `IMPORTING` (see [Project Statuses](#project-statuses)).

## Registering a Live Project

The **Live** tab is for projects that already exist on the host filesystem (for example, a directory mounted into the Docker container).

1. Click **Scan** to trigger a filesystem scan. A scanning indicator is shown while the scan runs.
2. The scan returns a list of **live project candidates**, each showing:
   - `name` – the project name (derived from the directory)
   - `directory` – the absolute path on the host
   - `hasConfigFile` – whether a PRJXP configuration file was detected
   - `languages` – detected source-code languages (e.g. `Java`, `Kotlin`)
3. For each candidate you want to import, click **Register**. This sends a `ProjectCreateRequest` with:
   - `name` – the candidate's name
   - `kind` – set to `LIVE`
   - `rootDir` – the candidate's directory path

After registration the candidate is removed from the candidate list and the project becomes available for indexing.

## Uploading an Embedded Project

The **Embedded** tab works like the Upload tab but targets a different endpoint (`uploadEmbedded`). Use it when your project is packaged as a self-contained bundle (e.g. a `.tgz` that includes both source and configuration). The flow is identical:

1. Select or drop the embedded archive into the upload zone.
2. On success the project card appears in the embedded-projects list.
3. On failure an alert displays the error.

## Project Statuses

Each imported project carries a `status` field that reflects its lifecycle:

| Status | Meaning |
|--------|---------|
| `IMPORTING` | The archive has been received and extraction / initial processing has begun. |
| `READY` | The project has been fully indexed (chunked, embedded) and is available for Q&A. |

The status is displayed on the project card in the list. While a project is `IMPORTING` it is not yet searchable; once it transitions to `READY` you can query it with the Q&A tools.

## Removing a Project

To remove a project from the Hub, use the **Projects** page (not the Import page). Each project card exposes a delete action. Removing a project:

- Deletes the project's chunks and embeddings from the vector store.
- Removes the project from the searchable project list.
- Does **not** delete the source files on disk for `LIVE` projects (the directory remains; only the PRJXP index is removed).

> **Note:** The Import page itself does not provide a delete control. It is dedicated to adding projects.

## Troubleshooting

| Symptom | Likely cause |
|---------|-------------|
| Alert: *"Upload fehlgeschlagen: …"* | The archive is malformed, exceeds the size limit, or the server returned an error. Check the message for details. |
| Scan returns no candidates | The scanned directory contains no sub-directories that look like projects (no source files or config). Verify the mount path inside the container. |
| Project stuck in `IMPORTING` | Indexing is still running (large projects take longer) or the background worker failed. Check the Hub container logs. |

_This document was generated with Doc|Pipe._

