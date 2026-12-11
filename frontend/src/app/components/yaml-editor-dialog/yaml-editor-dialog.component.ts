import { Component, Input, Output, EventEmitter } from '@angular/core';
import { FormBuilder, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { PrjxpYamlConfig, DEFAULT_YAML_CONFIG } from '../../models/prjxp-yaml-config.model';
import { ProjectInfo } from '../../models/project-info.model';
import { DialogOverlayComponent } from '../dialog-overlay/dialog-overlay.component';

@Component({
  selector: 'yaml-editor-dialog',
  standalone: true,
  imports: [ReactiveFormsModule, DialogOverlayComponent],
  templateUrl: './yaml-editor-dialog.component.html',
  styleUrl: './yaml-editor-dialog.component.css'
})
export class YamlEditorDialogComponent {
  @Output() save = new EventEmitter<PrjxpYamlConfig>();
  @Output() close = new EventEmitter<void>();

  /** Index dimension of the shared Lucene store (informational; the backend enforces it). */
  @Input() indexDimension = 1024;

  @Input() set projectToEdit(project: ProjectInfo | null) {
    if (project) {
      this.isEditing = true;
      const usesGlobalEmbedding = !project.embeddingModelDeclared;
      this.form.patchValue({
        name: project.name,
        rootDir: project.rootDir || DEFAULT_YAML_CONFIG.rootDir,
        jsonlFile: project.jsonlFile || DEFAULT_YAML_CONFIG.jsonlFile,
        chunoWhiteList: project.chunoWhiteList || DEFAULT_YAML_CONFIG.chunoWhiteList,
        tibedBatchSize: project.tibedBatchSize ?? DEFAULT_YAML_CONFIG.tibedBatchSize,
        embeddingsFile: project.embeddingsFile || null,
        tibedResetStore: project.tibedResetStore ?? DEFAULT_YAML_CONFIG.tibedResetStore,
        prompt: project.prompt || '',
        fulltext: project.fulltext ?? DEFAULT_YAML_CONFIG.fulltext,
        embedDependencies: project.embedDependencies ?? DEFAULT_YAML_CONFIG.embedDependencies,
        useGlobalEmbedding: usesGlobalEmbedding,
        embeddingModel: project.embeddingModelDeclared ?? '',
        embeddingType: project.embeddingTypeDeclared ?? 'OPEN_AI',
        embeddingApiBaseURL: project.embeddingApiBaseURLDeclared ?? '',
        // The API key is write-only: an empty field means "keep / inherit".
        embeddingApiKey: '',
        embeddingDimension: project.embeddingDimensionDeclared ?? null,
        embeddingTimeout: project.embeddingTimeoutDeclared ?? null,
        // "" must stay "" (no query prefix) — never fall back to the global prompt here.
        embeddingQueryPrompt: project.embeddingQueryPromptDeclared ?? ''
      });
      this.applyEmbeddingEnabled(usesGlobalEmbedding);
    } else {
      this.isEditing = false;
      this.form.reset({
        name: '',
        ...DEFAULT_YAML_CONFIG,
        prompt: '',
        useGlobalEmbedding: true
      });
      this.applyEmbeddingEnabled(true);
    }
  }

  form: FormGroup;

  isEditing = false;

  constructor(private fb: FormBuilder) {
    this.form = this.fb.group({
      name: ['', [Validators.required, Validators.minLength(1)]],
      rootDir: [DEFAULT_YAML_CONFIG.rootDir],
      jsonlFile: [DEFAULT_YAML_CONFIG.jsonlFile],
      chunoWhiteList: [DEFAULT_YAML_CONFIG.chunoWhiteList],
      tibedBatchSize: [DEFAULT_YAML_CONFIG.tibedBatchSize],
      embeddingsFile: [DEFAULT_YAML_CONFIG.embeddingsFile],
      tibedResetStore: [DEFAULT_YAML_CONFIG.tibedResetStore],
      prompt: [''],
      fulltext: [DEFAULT_YAML_CONFIG.fulltext],
      embedDependencies: [DEFAULT_YAML_CONFIG.embedDependencies],
      useGlobalEmbedding: [true],
      embeddingModel: [''],
      embeddingType: ['OPEN_AI'],
      embeddingApiBaseURL: [''],
      embeddingApiKey: [''],
      embeddingDimension: [null],
      embeddingTimeout: [null],
      embeddingQueryPrompt: ['']
    });
    this.form.get('useGlobalEmbedding')?.valueChanges.subscribe((useGlobal: boolean) => {
      this.applyEmbeddingEnabled(useGlobal);
    });
    this.applyEmbeddingEnabled(true);
  }

  private applyEmbeddingEnabled(useGlobal: boolean): void {
    const controls = ['embeddingModel', 'embeddingType', 'embeddingApiBaseURL', 'embeddingApiKey',
      'embeddingDimension', 'embeddingTimeout', 'embeddingQueryPrompt'];
    for (const name of controls) {
      const control = this.form.get(name);
      if (!control) {
        continue;
      }
      if (name === 'embeddingModel') {
        if (useGlobal) {
          control.clearValidators();
        } else {
          control.setValidators([Validators.required]);
        }
        control.updateValueAndValidity({ emitEvent: false });
      }
      if (useGlobal) {
        control.disable({ emitEvent: false });
      } else {
        control.enable({ emitEvent: false });
      }
    }
  }

  /** True when the declared dimension cannot fit the shared index. */
  dimensionMismatch(): boolean {
    const dimension = this.form.get('embeddingDimension')?.value;
    return dimension != null && dimension !== '' && Number(dimension) !== this.indexDimension;
  }

  onSave(): void {
    if (!this.form.valid) {
      this.form.markAllAsTouched();
      return;
    }
    const useGlobal = this.form.get('useGlobalEmbedding')!.value === true;
    const config: PrjxpYamlConfig = {
      name: this.form.get('name')!.value,
      rootDir: this.form.get('rootDir')!.value || undefined,
      jsonlFile: this.form.get('jsonlFile')!.value || undefined,
      chunoWhiteList: this.form.get('chunoWhiteList')!.value || undefined,
      tibedBatchSize: this.form.get('tibedBatchSize')!.value || undefined,
      embeddingsFile: this.form.get('embeddingsFile')!.value || undefined,
      tibedResetStore: this.form.get('tibedResetStore')!.value || false,
      prompt: this.form.get('prompt')!.value || null,
      fulltext: this.form.get('fulltext')!.value || false,
      embedDependencies: this.form.get('embedDependencies')!.value || false
    };
    if (!useGlobal) {
      config.embeddingModel = this.form.get('embeddingModel')!.value || null;
      config.embeddingType = this.form.get('embeddingType')!.value || null;
      config.embeddingApiBaseURL = this.form.get('embeddingApiBaseURL')!.value || null;
      config.embeddingApiKey = this.form.get('embeddingApiKey')!.value || null;
      config.embeddingDimension = this.toNumberOrNull(this.form.get('embeddingDimension')!.value);
      config.embeddingTimeout = this.toNumberOrNull(this.form.get('embeddingTimeout')!.value);
      // Keep "" — an empty query prompt is a valid, meaningful configuration.
      config.embeddingQueryPrompt = this.form.get('embeddingQueryPrompt')!.value ?? '';
    }
    this.save.emit(config);
  }

  private toNumberOrNull(value: unknown): number | null {
    if (value === null || value === undefined || value === '') {
      return null;
    }
    const parsed = Number(value);
    return Number.isFinite(parsed) ? parsed : null;
  }

  onClose(): void {
    this.close.emit();
  }
}
