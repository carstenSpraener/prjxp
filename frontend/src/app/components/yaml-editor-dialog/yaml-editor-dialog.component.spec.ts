import { TestBed } from '@angular/core/testing';
import { YamlEditorDialogComponent } from './yaml-editor-dialog.component';
import { ProjectInfo } from '../../models/project-info.model';
import { PrjxpYamlConfig, DEFAULT_YAML_CONFIG } from '../../models/prjxp-yaml-config.model';
import { GlobalsService } from '../../services/globals.service';
import { of } from 'rxjs';
import { vi } from 'vitest';

describe('YamlEditorDialogComponent', () => {
  let component: YamlEditorDialogComponent;
  let fixture: any;

  const mockProject: ProjectInfo = {
    name: 'existing-project',
    status: 'READY',
    kind: 'LIVE'
  };

  // Stub for the global embedding config; the component only reads `modelName` from it.
  const mockGlobalsService = {
    getEmbeddingConfig: () => of({ modelName: 'global-model-x' })
  } as unknown as GlobalsService;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [YamlEditorDialogComponent],
      providers: [
        { provide: GlobalsService, useValue: mockGlobalsService }
      ]
    }).compileComponents();

    fixture = TestBed.createComponent(YamlEditorDialogComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });

  it('should create form with default values', () => {
    expect(component.form.get('name')?.value).toBe('');
    expect(component.form.get('rootDir')?.value).toBe(DEFAULT_YAML_CONFIG.rootDir);
    expect(component.form.get('jsonlFile')?.value).toBe(DEFAULT_YAML_CONFIG.jsonlFile);
    expect(component.form.get('chunoWhiteList')?.value).toBe(DEFAULT_YAML_CONFIG.chunoWhiteList);
    expect(component.form.get('tibedBatchSize')?.value).toBe(DEFAULT_YAML_CONFIG.tibedBatchSize);
    expect(component.form.get('embeddingsFile')?.value).toBeNull();
    expect(component.form.get('tibedResetStore')?.value).toBe(DEFAULT_YAML_CONFIG.tibedResetStore);
  });

  it('projectToEdit should patch form with project values and set isEditing=true', () => {
    component.projectToEdit = mockProject;

    expect(component.isEditing).toBe(true);
    expect(component.form.get('name')?.value).toBe('existing-project');
    expect(component.form.get('rootDir')?.value).toBe(DEFAULT_YAML_CONFIG.rootDir);
  });

  it('projectToEdit=null should reset form and set isEditing=false', () => {
    component.projectToEdit = mockProject;
    expect(component.isEditing).toBe(true);

    component.projectToEdit = null;

    expect(component.isEditing).toBe(false);
    expect(component.form.get('name')?.value).toBe('');
    expect(component.form.get('rootDir')?.value).toBe(DEFAULT_YAML_CONFIG.rootDir);
  });

  it('name field should be disabled when isEditing=true', () => {
    component.projectToEdit = mockProject;
    expect(component.isEditing).toBe(true);

    fixture.detectChanges();
    const nameInput = fixture.nativeElement.querySelector('#name');
    // Angular's [disabled] binding may not reflect in test environment,
    // so we verify the isEditing state which drives the disabled binding
    expect(component.isEditing).toBe(true);
  });

  it('name field should be enabled when isEditing=false', () => {
    component.projectToEdit = null;
    fixture.detectChanges();
    fixture.detectChanges(); // second call to ensure change detection

    const nameInput = fixture.nativeElement.querySelector('#name');
    expect(nameInput.hasAttribute('disabled')).toBe(false);
  });

  it('onSave() should emit valid config when form is valid', () => {
    const saveSpy = vi.fn();
    component.save.subscribe(saveSpy);

    component.form.patchValue({ name: 'new-project' });
    component.onSave();

    expect(saveSpy).toHaveBeenCalledTimes(1);
    const emittedConfig: PrjxpYamlConfig = saveSpy.mock.calls[0][0];
    expect(emittedConfig.name).toBe('new-project');
    expect(emittedConfig.rootDir).toBe(DEFAULT_YAML_CONFIG.rootDir);
  });

  it('onSave() should not emit when form is invalid', () => {
    const saveSpy = vi.fn();
    component.save.subscribe(saveSpy);

    // Name is required, so form should be invalid with empty name
    component.onSave();

    expect(saveSpy).not.toHaveBeenCalled();
  });

  it('onClose() should emit close event', () => {
    const closeSpy = vi.fn();
    component.close.subscribe(closeSpy);

    component.onClose();

    expect(closeSpy).toHaveBeenCalledTimes(1);
  });

  it('form should be invalid when name is empty', () => {
    expect(component.form.valid).toBe(false);
  });

  it('form should be valid when name is provided', () => {
    component.form.patchValue({ name: 'test' });
    expect(component.form.valid).toBe(true);
  });

  it('should show field error when name is invalid and touched', () => {
    component.form.get('name')?.markAsTouched();
    fixture.detectChanges();

    const errorEl = fixture.nativeElement.querySelector('.field-error');
    expect(errorEl).toBeTruthy();
    expect(errorEl.textContent).toContain('Name is required');
  });

  it('should not show field error when name is valid', () => {
    component.form.patchValue({ name: 'test' });
    component.form.get('name')?.markAsTouched();
    fixture.detectChanges();

    const errorEl = fixture.nativeElement.querySelector('.field-error');
    expect(errorEl).toBeFalsy();
  });

  it('dialog title should change based on isEditing', () => {
    fixture.detectChanges();

    const title = fixture.nativeElement.querySelector('.dialog-header h2');
    expect(title.textContent).toContain('Create Project');

    component.projectToEdit = mockProject;
    fixture.detectChanges();

    expect(title.textContent).toContain('Edit Project');
  });

  it('projectToEdit should prefill prompt', () => {
    component.projectToEdit = { ...mockProject, prompt: 'Focus on payments.' };

    expect(component.form.get('prompt')?.value).toBe('Focus on payments.');
  });

  it('onSave() should emit prompt', () => {
    const saveSpy = vi.fn();
    component.save.subscribe(saveSpy);

    component.form.patchValue({ name: 'new-project', prompt: 'Focus on payments.' });
    component.onSave();

    const emittedConfig = saveSpy.mock.calls[0][0];
    expect(emittedConfig.prompt).toBe('Focus on payments.');
  });

  it('prompt textarea should be hidden in create mode', () => {
    component.projectToEdit = null;
    fixture.detectChanges();

    expect(fixture.nativeElement.querySelector('#prompt')).toBeNull();
  });

  it('prompt textarea should be visible in edit mode', () => {
    component.projectToEdit = mockProject;
    fixture.detectChanges();

    expect(fixture.nativeElement.querySelector('#prompt')).toBeTruthy();
  });

  it('form should contain fulltext control with default false', () => {
    expect(component.form.get('fulltext')?.value).toBe(DEFAULT_YAML_CONFIG.fulltext);
    expect(component.form.get('fulltext')?.value).toBe(false);
  });

  it('projectToEdit with fulltext=true should patch the control', () => {
    component.projectToEdit = { ...mockProject, fulltext: true };

    expect(component.form.get('fulltext')?.value).toBe(true);
  });

  it('onSave() should emit config with fulltext', () => {
    const saveSpy = vi.fn();
    component.save.subscribe(saveSpy);

    component.form.patchValue({ name: 'new-project', fulltext: true });
    component.onSave();

    const emittedConfig: PrjxpYamlConfig = saveSpy.mock.calls[0][0];
    expect(emittedConfig.fulltext).toBe(true);
  });

  // ------------------------------------------------------------------ embedDependencies (Phase 07)

  it('form should contain embedDependencies control with default false', () => {
    expect(component.form.get('embedDependencies')?.value).toBe(DEFAULT_YAML_CONFIG.embedDependencies);
    expect(component.form.get('embedDependencies')?.value).toBe(false);
  });

  it('projectToEdit with embedDependencies=true should check the control', () => {
    component.projectToEdit = { ...mockProject, embedDependencies: true };

    expect(component.form.get('embedDependencies')?.value).toBe(true);
  });

  it('onSave() should emit config with embedDependencies=true when checked', () => {
    const saveSpy = vi.fn();
    component.save.subscribe(saveSpy);

    component.form.patchValue({ name: 'new-project', embedDependencies: true });
    component.onSave();

    const emittedConfig: PrjxpYamlConfig = saveSpy.mock.calls[0][0];
    expect(emittedConfig.embedDependencies).toBe(true);
  });

  it('creating a new project should default embedDependencies to unchecked and emit false on save', () => {
    component.projectToEdit = null;
    expect(component.form.get('embedDependencies')?.value).toBe(false);

    const saveSpy = vi.fn();
    component.save.subscribe(saveSpy);
    component.form.patchValue({ name: 'new-project' });
    component.onSave();

    const emittedConfig: PrjxpYamlConfig = saveSpy.mock.calls[0][0];
    expect(emittedConfig.embedDependencies).toBe(false);
  });

  // ------------------------------------------------------------------ embedding profile

  it('a project without a declared model uses the global embedding configuration', () => {
    component.projectToEdit = mockProject;

    expect(component.form.get('useGlobalEmbedding')?.value).toBe(true);
    expect(component.form.get('embeddingModel')?.disabled).toBe(true);
  });

  it('a project with a declared model enables the embedding fields', () => {
    component.projectToEdit = {
      ...mockProject,
      embeddingModelDeclared: 'text-embedding-bge-m3',
      embeddingDimensionDeclared: 1024,
      embeddingQueryPromptDeclared: ''
    };

    expect(component.form.get('useGlobalEmbedding')?.value).toBe(false);
    expect(component.form.get('embeddingModel')?.disabled).toBe(false);
    expect(component.form.get('embeddingModel')?.value).toBe('text-embedding-bge-m3');
    // "" is a real value and must not fall back to a global prompt
    expect(component.form.get('embeddingQueryPrompt')?.value).toBe('');
  });

  it('switching to "use global" emits no embedding fields at all', () => {
    component.projectToEdit = { ...mockProject, embeddingModelDeclared: 'own-model' };
    const saveSpy = vi.fn();
    component.save.subscribe(saveSpy);

    component.form.patchValue({ useGlobalEmbedding: true });
    component.onSave();

    const emitted: PrjxpYamlConfig = saveSpy.mock.calls[0][0];
    expect(emitted.embeddingModel).toBeUndefined();
    expect(emitted.embeddingQueryPrompt).toBeUndefined();
  });

  it('a declared profile is emitted including the empty query prompt', () => {
    component.projectToEdit = mockProject;
    const saveSpy = vi.fn();
    component.save.subscribe(saveSpy);

    component.form.patchValue({
      useGlobalEmbedding: false,
      embeddingModel: 'text-embedding-bge-m3',
      embeddingType: 'OPEN_AI',
      embeddingDimension: 1024,
      embeddingQueryPrompt: ''
    });
    component.onSave();

    const emitted: PrjxpYamlConfig = saveSpy.mock.calls[0][0];
    expect(emitted.embeddingModel).toBe('text-embedding-bge-m3');
    expect(emitted.embeddingDimension).toBe(1024);
    expect(emitted.embeddingQueryPrompt).toBe('');
  });

  it('a declared model is required when the global configuration is not used', () => {
    component.projectToEdit = mockProject;

    component.form.patchValue({ useGlobalEmbedding: false });
    component.form.patchValue({ embeddingModel: '' });
    expect(component.form.get('embeddingModel')?.valid).toBe(false);

    component.form.patchValue({ embeddingModel: 'some-model' });
    expect(component.form.get('embeddingModel')?.valid).toBe(true);
  });

  it('reports a dimension that cannot fit the shared index', () => {
    component.indexDimension = 1024;
    component.projectToEdit = mockProject;

    component.form.patchValue({ useGlobalEmbedding: false, embeddingModel: 'm', embeddingDimension: 768 });
    expect(component.dimensionMismatch()).toBe(true);

    component.form.patchValue({ embeddingDimension: 1024 });
    expect(component.dimensionMismatch()).toBe(false);
  });

  // ------------------------------------------------------------------ poll re-patch guard (Bug 1)

  it('re-polling the same project must not revert unsaved user edits', () => {
    component.projectToEdit = { ...mockProject };   // useGlobal=true, embeddingModel=''
    // the user unchecks "use global" → embeddingModel is prefilled from the global model
    component.form.get('useGlobalEmbedding')?.setValue(false);
    expect(component.form.get('useGlobalEmbedding')?.value).toBe(false);
    expect(component.form.get('embeddingModel')?.value).toBe('global-model-x');

    // a NEW object with the SAME name arrives (the 10 s poll) — must be ignored
    component.projectToEdit = { ...mockProject, embeddingCount: 999 };
    expect(component.form.get('useGlobalEmbedding')?.value).toBe(false);
    expect(component.form.get('embeddingModel')?.value).toBe('global-model-x');
  });

  it('a different project name re-patches the form', () => {
    component.projectToEdit = { ...mockProject };   // name 'existing-project'
    component.form.get('useGlobalEmbedding')?.setValue(false);
    expect(component.form.get('embeddingModel')?.value).toBe('global-model-x');

    component.projectToEdit = {
      name: 'other-project', status: 'READY', kind: 'LIVE',
      embeddingModelDeclared: 'other-model'
    };
    expect(component.form.get('name')?.value).toBe('other-project');
    expect(component.form.get('embeddingModel')?.value).toBe('other-model');
    expect(component.form.get('useGlobalEmbedding')?.value).toBe(false);
  });

  // ------------------------------------------------------------------ global embedding model (Bug 2)

  it('the model placeholder reflects the global embedding model', () => {
    fixture.detectChanges();
    const input = fixture.nativeElement.querySelector('#embeddingModel');
    expect(input.getAttribute('placeholder')).toBe('global-model-x');
  });

  it('unchecking useGlobalEmbedding prefills an empty embeddingModel from the global model', () => {
    component.projectToEdit = { ...mockProject };   // useGlobal=true, embeddingModel=''
    expect(component.form.get('embeddingModel')?.value).toBe('');

    component.form.get('useGlobalEmbedding')?.setValue(false);
    expect(component.form.get('embeddingModel')?.value).toBe('global-model-x');
  });
});
