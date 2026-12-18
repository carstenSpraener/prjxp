import { TestBed } from '@angular/core/testing';
import { GlobalsComponent } from './globals.component';
import { GlobalsService } from '../../services/globals.service';
import { ChatModelCardComponent } from '../../components/chat-model-card/chat-model-card.component';
import { ChatModelEditorDialogComponent } from '../../components/chat-model-editor-dialog/chat-model-editor-dialog.component';
import { EmbeddingModelCardComponent } from '../../components/embedding-model-card/embedding-model-card.component';
import { EmbeddingModelEditorDialogComponent } from '../../components/embedding-model-editor-dialog/embedding-model-editor-dialog.component';
import { ChatModelReference } from '../../models/chat-model-reference.model';
import { EmbeddingConfig } from '../../models/embedding-config.model';
import { of } from 'rxjs';
import { vi } from 'vitest';
import { SetupService } from '../../services/setup.service';
import { ProjectManagementService } from '../../services/project-management.service';
import { signal } from '@angular/core';
import { provideRouter } from '@angular/router';

describe('GlobalsComponent', () => {
  let component: GlobalsComponent;
  let fixture: any;
  let mockGlobalsService: any;

  const sampleModel: ChatModelReference = {
    stereoType: 'default',
    serverType: 'ollama',
    modelName: 'llama3',
    providerUrl: 'http://localhost:11434',
    timeoutSecs: 60,
    temperature: 0.7
  };

  const sampleEmbeddingModel: EmbeddingConfig = {
    type: 'OLLAMA',
    modelName: 'mxbai-embed-large',
    apiBaseURL: 'http://localhost:11434',
    timeout: 20
  };

  beforeEach(async () => {
    mockGlobalsService = {
      getChatModels: vi.fn().mockReturnValue(of([sampleModel])),
      createChatModel: vi.fn().mockReturnValue(of(sampleModel)),
      updateChatModel: vi.fn().mockReturnValue(of(sampleModel)),
      deleteChatModel: vi.fn().mockReturnValue(of(undefined)),
      getEmbeddingConfig: vi.fn().mockReturnValue(of(sampleEmbeddingModel)),
      updateEmbeddingConfig: vi.fn().mockReturnValue(of(sampleEmbeddingModel)),
      getServerTypes: vi.fn().mockReturnValue(of(['ollama'])),
      chatVersion: 'v1', embeddingVersion: 'v1'
    };

    await TestBed.configureTestingModule({
      imports: [GlobalsComponent],
      providers: [
        { provide: GlobalsService, useValue: mockGlobalsService },
        { provide: ProjectManagementService, useValue: {
            getProjects: vi.fn().mockReturnValue(of([
              { name: 'a', status: 'READY' },
              { name: 'b', status: 'READY', embeddingModelDeclared: 'own-model' }
            ]))
          } },
        provideRouter([]),
        {provide: SetupService, useValue: {status: signal(null), error: signal(null), loading: signal(false), getStatus: () => of(null)}}
      ]
    }).compileComponents();

    fixture = TestBed.createComponent(GlobalsComponent);
    component = fixture.componentInstance;
    component.ngOnInit();
    vi.spyOn(window, 'confirm').mockReturnValue(true);
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });

  it('ngOnInit should load models', () => {
    component.ngOnInit();
    expect(mockGlobalsService.getChatModels).toHaveBeenCalled();
  });

  it('counts the projects that inherit the global embedding model', () => {
    component.ngOnInit();

    expect(component.projectCount()).toBe(2);
    expect(component.inheritingCount()).toBe(1);   // one project declares its own model
  });

  it('should have correct initial state', () => {
    expect(component.chatModels()).toEqual([sampleModel]);
    expect(component.searchFilter()).toBe('');
    expect(component.isEditing()).toBe(false);
  });

  it('openEditor without model should set editing to new mode', () => {
    component.openEditor();
    expect(component.isEditing()).toBe(true);
    expect(component.editingModel()).toBeNull();
  });

  it('openEditor with model should set editing to edit mode', () => {
    component.openEditor(sampleModel);
    expect(component.isEditing()).toBe(true);
    expect(component.editingModel()?.stereoType).toBe('default');
  });

  it('closeEditor should stop editing', () => {
    component.openEditor(sampleModel);
    component.closeEditor();
    expect(component.isEditing()).toBe(false);
  });

  it('onSearchChange should filter models', () => {
    component.chatModels.set([sampleModel]);
    component.onSearchChange('llama');
    expect(component.filteredModels()).toHaveLength(1);

    component.onSearchChange('nonexistent');
    expect(component.filteredModels()).toHaveLength(0);
  });

  it('should render search input', () => {
    fixture.detectChanges();
    const searchInput = fixture.nativeElement.querySelector('.search-input');
    expect(searchInput).toBeTruthy();
  });

  it('should render add model button', () => {
    fixture.detectChanges();
    // The Embedding Model section comes first, so the Chat Models
    // "Add Model" button is the second .btn-add element.
    const addButtons = fixture.nativeElement.querySelectorAll('.btn-add');
    const addButton = addButtons[1];
    expect(addButton).toBeTruthy();
    expect(addButton.textContent).toContain('Add Model');
  });

  it('should show empty state when no models', () => {
    mockGlobalsService.getChatModels.mockReturnValue(of([]));
    component.ngOnInit();
    fixture.detectChanges();

    const emptyState = fixture.nativeElement.querySelector('.empty-state');
    expect(emptyState).toBeTruthy();
  });

  it('should render chat model cards', () => {
    fixture.detectChanges();
    const cards = fixture.nativeElement.querySelectorAll('chat-model-card');
    expect(cards.length).toBe(1);
  });

  it('handleDelete should call service and reload', () => {
    component.handleDelete(sampleModel);
    expect(mockGlobalsService.deleteChatModel).toHaveBeenCalledWith('default', 'v1');
  });

  it('onModelSaved with existing model should call update', () => {
    component.openEditor(sampleModel);
    component.onModelSaved(sampleModel);
    expect(mockGlobalsService.updateChatModel).toHaveBeenCalledWith('default', sampleModel, 'v1');
  });

  it('onModelSaved with new model should call create', () => {
    component.openEditor(); // null = new
    component.onModelSaved(sampleModel);
    expect(mockGlobalsService.createChatModel).toHaveBeenCalledWith(sampleModel, 'v1');
  });

  it('should have globals title with neon glow', () => {
    fixture.detectChanges();
    const title = fixture.nativeElement.querySelector('h1');
    expect(title).toBeTruthy();
    expect(title.textContent).toContain('Globals');
    expect(title.classList).toContain('neon-glow');
  });

  // Embedding Model tests
  it('ngOnInit should load embedding model', () => {
    component.ngOnInit();
    expect(mockGlobalsService.getEmbeddingConfig).toHaveBeenCalled();
  });

  it('should have correct initial embedding model state', () => {
    expect(component.embeddingModel()).toEqual(sampleEmbeddingModel);
    expect(component.isEditingEmbedding()).toBe(false);
  });

  it('openEmbeddingEditor should set editing to true', () => {
    component.openEmbeddingEditor();
    expect(component.isEditingEmbedding()).toBe(true);
  });

  it('closeEmbeddingEditor should set editing to false', () => {
    component.openEmbeddingEditor();
    component.closeEmbeddingEditor();
    expect(component.isEditingEmbedding()).toBe(false);
  });

  it('onEmbeddingSaved should call update service', () => {
    component.openEmbeddingEditor();
    component.onEmbeddingSaved(sampleEmbeddingModel);
    expect(mockGlobalsService.updateEmbeddingConfig).toHaveBeenCalledWith(sampleEmbeddingModel, 'v1', undefined);
  });

  it('should render embedding model card', () => {
    fixture.detectChanges();
    const cards = fixture.nativeElement.querySelectorAll('embedding-model-card');
    expect(cards.length).toBe(1);
  });

  it('should render embedding model section header', () => {
    fixture.detectChanges();
    const headers = fixture.nativeElement.querySelectorAll('.section-header h2');
    expect(headers.length).toBe(2); // Embedding Model + Chat Models
    expect(headers[0].textContent).toContain('Embedding Model');
  });

  it('should render edit configuration button for embedding model', () => {
    fixture.detectChanges();
    const buttons = fixture.nativeElement.querySelectorAll('.btn-add');
    expect(buttons.length).toBe(2); // Edit Configuration + Add Model
    expect(buttons[0].textContent).toContain('Edit Configuration');
  });

  it('should show embedding editor dialog when editing', () => {
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('embedding-model-editor-dialog')).toBeFalsy();

    component.openEmbeddingEditor();
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('embedding-model-editor-dialog')).toBeTruthy();
  });

  it('should hide embedding editor dialog when closed', () => {
    component.openEmbeddingEditor();
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('embedding-model-editor-dialog')).toBeTruthy();

    component.closeEmbeddingEditor();
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('embedding-model-editor-dialog')).toBeFalsy();
  });
});
