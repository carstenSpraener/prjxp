export interface PrjxpYamlConfig {
  name: string;
  rootDir?: string;           // default "."
  jsonlFile?: string;         // default "px-chunks.jsonl"
  chunoWhiteList?: string;    // default "java,ts"
  tibedBatchSize?: number;    // default 32
  embeddingsFile?: string;     // nullable, for pre-computed embeddings
  tibedResetStore?: boolean;  // default false
  prompt?: string | null;   // optional standing instructions, supports ${ENV} placeholders
  fulltext?: boolean;       // default false, lossless fulltext copy for readFile
  embedDependencies?: boolean;  // default false, resolve & embed build dependencies as libraries
  // Project-specific embedding profile. null = inherit the global prjxp.embedding block.
  embeddingModel?: string | null;
  embeddingType?: 'OLLAMA' | 'OPEN_AI' | null;
  embeddingApiBaseURL?: string | null;
  embeddingApiKey?: string | null;
  embeddingDimension?: number | null;
  embeddingTimeout?: number | null;
  /** null = inherit the global prompt, "" = explicitly no prefix (bge-m3, e5). */
  embeddingQueryPrompt?: string | null;
}

/** UI-only flag: true = the project inherits the global embedding configuration. */
export interface PrjxpYamlConfigForm extends PrjxpYamlConfig {
  useGlobalEmbedding?: boolean;
}

export const DEFAULT_YAML_CONFIG: Omit<PrjxpYamlConfig, 'name'> = {
  rootDir: '.',
  jsonlFile: 'px-chunks.jsonl',
  chunoWhiteList: 'java,ts',
  tibedBatchSize: 32,
  embeddingsFile: undefined,
  tibedResetStore: false,
  prompt: null,
  fulltext: false,
  embedDependencies: false,
  embeddingModel: null,
  embeddingType: null,
  embeddingApiBaseURL: null,
  embeddingApiKey: null,
  embeddingDimension: null,
  embeddingTimeout: null,
  embeddingQueryPrompt: null
};

export interface ProjectUpdateRequest {
  rootDir?: string;
  chunoWhiteList?: string;
  tibedBatchSize?: number;
  prompt?: string | null;
  fulltext?: boolean;
  embedDependencies?: boolean;
  embeddingModel?: string | null;
  embeddingType?: 'OLLAMA' | 'OPEN_AI' | null;
  embeddingApiBaseURL?: string | null;
  embeddingApiKey?: string | null;
  embeddingDimension?: number | null;
  embeddingTimeout?: number | null;
  embeddingQueryPrompt?: string | null;
}

export interface ProjectStats {
  name: string;
  chunkCount: number;
  embeddingCount: number;
  fileCount: number;
  rootDir: string;
  languages: string[];
}

export interface ProjectCreateRequest {
  name: string;
  kind: 'LIVE' | 'SNAPSHOT';
  rootDir?: string;
  chunoWhiteList?: string;
  tibedBatchSize?: number;
  fulltext?: boolean;
  embeddingModel?: string | null;
  embeddingType?: 'OLLAMA' | 'OPEN_AI' | null;
  embeddingApiBaseURL?: string | null;
  embeddingApiKey?: string | null;
  embeddingDimension?: number | null;
  embeddingTimeout?: number | null;
  embeddingQueryPrompt?: string | null;
}
