import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter } from '@angular/router';
import { of, throwError } from 'rxjs';
import { signal } from '@angular/core';
import { ShellComponent } from './shell.component';
import { PrjxpApiService } from '../../services/prjxp-api.service';
import { SetupService } from '../../services/setup.service';
import { setupConfiguration } from '../../features/setup/setup-fixtures';

describe('ShellComponent', () => {
  function configure(api: { ping: ReturnType<typeof vi.fn>; getVersion?: ReturnType<typeof vi.fn> },
                     status = setupConfiguration().status) {
    const statusSignal = signal(status);
    const version = api.getVersion ?? vi.fn(() => of({ version: '0.9.4-SNAPSHOT', buildDate: '2026-12-18T10:15:30Z' }));
    TestBed.configureTestingModule({
      imports: [ShellComponent],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: PrjxpApiService, useValue: { ...api, getVersion: version } },
        { provide: SetupService, useValue: { status: statusSignal, getStatus: () => of(status) } }
      ]
    });
    return TestBed.createComponent(ShellComponent);
  }

  it('renders the top bar with title, menu toggle, status indicator and the sidebar', () => {
    const fixture = configure({ ping: vi.fn(() => of('pong')) });
    fixture.detectChanges();

    const el = fixture.nativeElement as HTMLElement;
    expect(el.querySelector('.top-bar')).not.toBeNull();
    expect(el.querySelector('.title')?.textContent).toContain('PRJXP');
    expect(el.querySelector('.menu-toggle')).not.toBeNull();
    expect(el.querySelector('.status-indicator')).not.toBeNull();
    expect(el.querySelector('nav-sidebar')).not.toBeNull();
    expect(el.querySelector('.logo img')?.getAttribute('src')).toContain('assets/favicon.svg');
    expect(el.querySelector('router-outlet')).not.toBeNull();
  });

  it('shows the hub build version and build date next to the connection status', () => {
    const getVersion = vi.fn(() => of({ version: '0.9.4-SNAPSHOT', buildDate: '2026-12-18T10:15:30Z' }));
    const fixture = configure({ ping: vi.fn(() => of('pong')), getVersion });
    fixture.detectChanges();

    expect(getVersion).toHaveBeenCalledTimes(1);
    const el = fixture.nativeElement as HTMLElement;
    const version = el.querySelector('.version-info');
    expect(version?.textContent).toContain('v0.9.4-SNAPSHOT');
    expect(version?.textContent).toContain('2026-12-18');
    expect(el.querySelector('.status-indicator')?.getAttribute('title')).toContain('0.9.4-SNAPSHOT');
  });

  it('keeps the shell online when the version endpoint fails', () => {
    const fixture = configure({
      ping: vi.fn(() => of('pong')),
      getVersion: vi.fn(() => throwError(() => new Error('version unavailable')))
    });
    fixture.detectChanges();

    expect(fixture.componentInstance.isOnline()).toBe(true);
    expect(fixture.nativeElement.querySelector('.version-info')).toBeNull();
  });

  it('does not request the version while offline', () => {
    const getVersion = vi.fn(() => of({ version: '0.9.4-SNAPSHOT', buildDate: '2026-12-18T10:15:30Z' }));
    configure({ ping: vi.fn(() => throwError(() => new Error('offline'))), getVersion });

    expect(getVersion).not.toHaveBeenCalled();
  });

  it('toggleSidebar() flips the collapsed signal', () => {
    const fixture = configure({ ping: vi.fn(() => of('pong')) });
    const shell = fixture.componentInstance;

    expect(shell.sidebarCollapsed()).toBe(false);
    shell.toggleSidebar();
    expect(shell.sidebarCollapsed()).toBe(true);
    shell.toggleSidebar();
    expect(shell.sidebarCollapsed()).toBe(false);
  });

  it('passes the collapsed signal to nav-sidebar', () => {
    const fixture = configure({ ping: vi.fn(() => of('pong')) });
    fixture.detectChanges();

    fixture.componentInstance.toggleSidebar();
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('nav-sidebar')).not.toBeNull();
  });

  it('isOnline is true when ping succeeds', () => {
    const fixture = configure({ ping: vi.fn(() => of('pong')) });
    expect(fixture.componentInstance.isOnline()).toBe(true);
  });

  it('isOnline is false when ping fails', () => {
    const fixture = configure({ ping: vi.fn(() => throwError(() => new Error('offline'))) });
    expect(fixture.componentInstance.isOnline()).toBe(false);
  });
});
