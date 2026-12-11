import { Component, Input, Output, EventEmitter, signal } from '@angular/core';
import { FormBuilder, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { PrjxpYamlConfig, DEFAULT_YAML_CONFIG } from '../../models/prjxp-yaml-config.model';
import { ProjectInfo } from '../../models/project-info.model';
import { DialogOverlayComponent } from '../dialog-overlay/dialog-overlay.component';
import { GlobalsService } from '../../services/globals.service';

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
      // The project list is polled every 10 s and yields a NEW object reference on every
      // poll. Only re-patch the form when the *identity* (name) actually changes; ignore
      // subsequent objects for the same project so unsaved user edits are not reverted.
      if (project.name === this.loadedProjectName) {
        this.currentProject = project;   // refresh the read-only preview, never the form
        return;
      }
      this.loadedProjectName = project.name;
      this.currentProject = project;
      this.isEditing = true;
      const usesGlobalEmbedding = !project.embeddingModelDeclared;
      // emitEvent:false keeps the useGlobalEmbedding valueChanges subscription (and its
      // prefill logic) from firing on a programmatic re-patch.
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
      }, { emitEvent: false });
      this.applyEmbeddingEnabled(usesGlobalEmbedding);
    } else {
      this.isEditing = false;
      this.loadedProjectName = null;
      this.currentProject = null;
      this.form.reset({
        name: '',
        ...DEFAULT_YAML_CONFIG,
        prompt: '',
        useGlobalEmbedding: true
      }, { emitEvent: false });
      this.applyEmbeddingEnabled(true);
    }
  }

  form: FormGroup;

  isEditing = false;

  /** Name of the project currently loaded into the form (null = create mode). */
  private loadedProjectName: string | null = null;

  /** The most recent project object for the loaded name (read-only preview source). */
  private currentProject: ProjectInfo | null = null;

  /** The global embedding model name, loaded once from the backend (null = unknown). */
  globalEmbeddingModel = signal<string | null>(null);

  constructor(private fb: FormBuilder, private globalsService: GlobalsService) {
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
      // When the user switches to a project-specific model and the field is still empty,
      // start from the currently inherited value so the required field is not blank.
      // This only fires on user interaction — programmatic re-patches use emitEvent:false.
      if (!useGlobal) {
        const modelControl = this.form.get('embeddingModel');
        if (modelControl && (modelControl.value === '' || modelControl.value == null)) {
          const prefill = this.globalEmbeddingModel() ?? this.currentProject?.embeddingModelEffective ?? '';
          if (prefill) {
            modelControl.setValue(prefill, { emitEvent: false });
          }
        }
      }
    });
    this.applyEmbeddingEnabled(true);
    // Load the global embedding model once (for the placeholder / hint). Failures leave it null.
    this.globalsService.getEmbeddingConfig().subscribe({
      next: (config) => this.globalEmbeddingModel.set(config.modelName ?? null),
      error: () => this.globalEmbeddingModel.set(null)
    });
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
    // After a successful save the backend data is the source of truth again: allow the next
    // poll to re-read the project instead of being ignored as "same name".
    this.loadedProjectName = null;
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
    // Forgetting the loaded project so that reopening it re-reads the backend values.
    this.loadedProjectName = null;
    this.currentProject = null;
    this.close.emit();
  }
}
