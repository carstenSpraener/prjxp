# Dashboard

The Dashboard is the primary monitoring view of the PRJXP Hub web UI. It displays real-time system health, query statistics, and a project overview, all refreshed automatically via polling—no manual reload required.

The page is organized into three sections:

| Section | Content |
|---------|---------|
| **System Health** | Four metric cards (CPU, Memory, Disk, Connections) |
| **Query Stats** | Two chart panels (Response Times, Cache Performance) plus a cache hit-rate figure |
| **Projects** | A table of indexed projects with chunk/embedding counts and live-update status |

The page title reads **Dashboard** and carries a `neon-glow` CSS class for visual emphasis.

## System Health

The System Health section renders four `metric-card` elements inside a `.metrics-grid` container:

| Card | Data fields (from `SystemHealth`) |
|------|-----------------------------------|
| CPU | `cpuUsage` (fraction, e.g. `0.2` = 20 %) |
| Memory | `usedMemory` / `totalMemory` (GiB) |
| Disk | `freeDiskSpace` / `totalDiskSpace` (GiB) |
| Connections | `activeConnections` (count) |

The component polls the backend every **5 000 ms** (`pollHealth(5000)`). While the first response has not yet arrived, the section displays the placeholder text **"Loading system health"**. If the poll fails, the error is swallowed and an empty `SystemHealth` object is rendered, so the cards simply show zero/blank values rather than an error banner.

## Query Statistics

The Query Stats section contains two `chart-panel` elements inside a `.charts-grid` container:

### Response Times chart

Two data points are plotted:

| Label | Source field |
|-------|-------------|
| Avg | `avgResponseTimeMs` |
| P95 | `p95ResponseTimeMs` |

### Cache Performance chart

Two data points are plotted:

| Label | Source field |
|-------|-------------|
| Hits | `cacheHits` |
| Misses | `cacheMisses` |

A **cache hit rate** percentage is also displayed, computed as:

```
hitRate = round( cacheHits / (cacheHits + cacheMisses) × 100 )
```

If both counters are zero the rate is reported as **0**.

The component polls the backend every **10 000 ms** (`pollQueryStats(10000)`). Each successful response triggers an internal `updateChartData` call that repopulates the chart signals.

### Empty state

When no queries have been recorded yet (`totalQueries` is 0 or absent), both charts are hidden and the hint **"Noch keine Queries erfasst"** is shown instead. Once the first query data arrives, the hint disappears and the charts render.

## Projects Table

The Projects section renders a table (one row per project) inside a `.dashboard-section` container. Each row exposes the following `ProjectInfo` fields:

| Column | Description |
|--------|-------------|
| Name | Project name (e.g. `demo`) |
| Status | Indexing status (e.g. `READY`) |
| Chunks | `chunkCount` |
| Embeddings | `embeddingCount` |
| Files | `fileCount` |
| Live update | A `LiveUpdateIndicatorComponent` showing the current `liveUpdate.status` (e.g. `IDLE`) |

The component polls the backend every **10 000 ms** (`pollProjects(10000)`) so that counts and the live-update indicator stay current without a page reload.

### Loading and empty states

- While the first poll is in flight: **"Loading projects"**
- If the poll returns an empty list or fails: **"No projects found"**

## Language Packs Table

Below the project table, the Dashboard lists the **resolved language packs** (`LanguagePackRegistry`):
every built-in pack plus every plugin JAR loaded from `./language-packs`, grouped by language.
The data comes from `GET /api/system/language-packs`. Because the set is fixed at startup,
it is fetched **once** (no polling); failures degrade to an empty list.

| Column | Description |
|--------|-------------|
| Language | Normalized identifier (e.g. `java`, `csharp`, `mathematics`) |
| MIME type | MIME the pack stamps on its chunks (e.g. `text/x-csharp-code`) |
| Kind | `code`, or `prose` for documentation corpora such as `mathematics` |
| Source | `built-in` (Spring bean in the host) or `plugin` (external JAR) |

If no pack resolves, the section shows **"No language packs loaded."**; while the single
request is in flight it shows **"Loading language packs..."**.

## Polling and Error Handling

All four data sources are wrapped in RxJS `Observable`s stored as Angular signals. The `ngOnInit` lifecycle hook subscribes to each:

```ts
this.health$.set(
  this.dashboardService.pollHealth(5000).pipe(
    catchError(() => of({} as SystemHealth))
  )
);

this.queryStats$.set(
  this.dashboardService.pollQueryStats(10000).pipe(
    catchError(() => of({} as QueryStats)),
    tap(stats => this.updateChartData(stats))
  )
);

this.projects$.set(
  this.dashboardService.pollProjects(10000).pipe(
    catchError(() => of([]))
  )
);
```

Key behaviours:

- **Polling intervals** – Health: 5 s; Query stats: 10 s; Projects: 10 s.
- **Error tolerance** – Every stream uses `catchError` to emit an empty/default object on failure, so a transient backend outage degrades gracefully to zero values instead of crashing the UI.
- **Chart updates** – The `tap` operator on the query-stats stream calls `updateChartData` on every emission, keeping the chart signals in sync with the latest response.

## Setup Status Banner

The Dashboard imports `SetupStatusBannerComponent` and renders it at the top of the page. It surfaces the current setup state (exposed via `SetupService` as `status`, `error`, and `loading` signals). This allows operators to see at a glance whether the Hub has completed its initial configuration or is still in a degraded state.

## Layout Summary

```
┌─────────────────────────────────────────────────────┐
│  Dashboard  (h1.neon-glow)                         │
│  [SetupStatusBanner]                               │
├─────────────────────────────────────────────────────┤
│  .dashboard-section  –  System Health              │
│  ┌───────────────────────────────────────────────┐ │
│  │ .metrics-grid                                │ │
│  │ [CPU] [Memory] [Disk] [Connections]          │ │
│  └───────────────────────────────────────────────┘ │
├─────────────────────────────────────────────────────┤
│  .dashboard-section  –  Query Stats                │
│  ┌───────────────────────────────────────────────┐ │
│  │ .charts-grid                                 │ │
│  │ [Response Times chart] [Cache chart]         │ │
│  │ Cache hit rate: NN %                         │ │
│  └───────────────────────────────────────────────┘ │
├─────────────────────────────────────────────────────┤
│  .dashboard-section  –  Projects                   │
│  ┌───────────────────────────────────────────────┐ │
│  │ <table>  (one <tr> per project)              │ │
│  └───────────────────────────────────────────────┘ │
├─────────────────────────────────────────────────────┤
│  .dashboard-section  –  Language Packs             │
│  ┌───────────────────────────────────────────────┐ │
│  │ <table>  (Language/MIME/Kind/Source)          │ │
│  └───────────────────────────────────────────────┘ │
└─────────────────────────────────────────────────────┘
```

All four sections are always present in the DOM; their inner content transitions between loading, populated, and empty states as data arrives (the language packs are loaded once, the other three are polled).

_This document was generated with Doc|Pipe._

