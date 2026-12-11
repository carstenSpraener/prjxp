export interface ProjectInfo {
  name: string;
  status: 'IMPORTING' | 'CHUNKING' | 'EMBEDDING' | 'READY' | 'FAILED';
  kind?: 'LIVE' | 'SNAPSHOT';
  lastError?: string;
  chunkCount?: number;
  embeddingCount?: number;
  fileCount?: number;
  // YAML configuration fields (from backend)
  rootDir?: string;
  jsonlFile?: string;
  chunoWhiteList?: string;
  tibedBatchSize?: number;
  embeddingsFile?: string | null;
  tibedResetStore?: boolean;
  // Reindex progress tracking
  reindexStatus?: string;   // "IDLE", "CHUNKING", "EMBEDDING", "IMPORTING", "DOCPIPE", "ENRICHING", "COMPLETE", "FAILED"
  // 0-100 (10% chunking, 70% embedding, 20% storing). The bar is per-phase: it resets to 0
  // when a new phase starts (e.g. ENRICHING runs its own 0-100 while the graph/signatures build).
  reindexProgress?: number;
  prompt?: string | null;   // standing instructions (from prjxp.yaml)
  fulltext?: boolean;       // lossless fulltext copy switch (from prjxp.yaml)
  embedDependencies?: boolean;   // dependency-embedding switch (from prjxp.yaml)
  mavenDependency?: string | null;  // origin marker: "g:a:v" for hub-generated libraries
  gitUrl?: string | null;           // origin marker: git URL for hub-cloned GitHub projects
  gitTokenPresent?: boolean | null; // true when an encrypted PAT is stored (private repository)
  // Embedding profile (project-specific model, see prjxp.yaml)
  embeddingModelDeclared?: string | null;  // null = inherits the global model
  embeddingModelEffective?: string | null; // the model documents/queries actually use
  embeddingModelIndexed?: string | null;   // model the index was built with (null = unknown)
  embeddingModelMismatch?: boolean | null; // true = search blocked until a reindex
  embeddingTypeDeclared?: string | null;
  embeddingApiBaseURLDeclared?: string | null;
  embeddingDimensionDeclared?: number | null;
  embeddingTimeoutDeclared?: number | null;
  embeddingQueryPromptDeclared?: string | null;
  // Live-update freshness block (null for SNAPSHOT projects).
  // status UPDATING = a live update is actively running (icon + progress bar shown);
  // IDLE = up to date, including a queued-but-not-yet-running update; DISABLED = per-project opt-out.
  // progress is the 0-100 progress of the running update (only set while UPDATING).
  liveUpdate?: { status: 'IDLE' | 'UPDATING' | 'DISABLED'; lastGeneratedAt?: number; nextScanAt?: number; progress?: number } | null;
}
