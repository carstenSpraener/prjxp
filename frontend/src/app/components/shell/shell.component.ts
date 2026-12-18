import { Component, OnDestroy, OnInit, ChangeDetectionStrategy, computed, signal } from '@angular/core';
import { Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { Subscription } from 'rxjs';
import { NavSidebarComponent } from '../nav-sidebar/nav-sidebar.component';
import { PrjxpApiService } from '../../services/prjxp-api.service';
import { SetupService } from '../../services/setup.service';
import { VersionInfo } from '../../models/version-info.model';

/**
 * Application chrome (top bar + sidebar + content area) for every route except the setup wizard,
 * which renders standalone so it cannot be left through the navigation.
 *
 * Also owns the connection heartbeat and the "setup incomplete -> back to the wizard" redirect,
 * because both only matter while the shell is visible.
 */
@Component({
  selector: 'app-shell',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.Eager,
  imports: [RouterLink, RouterLinkActive, RouterOutlet, NavSidebarComponent],
  templateUrl: './shell.component.html',
  styleUrl: './shell.component.css'
})
export class ShellComponent implements OnInit, OnDestroy {
  sidebarCollapsed = signal(false);
  isOnline = signal(false);
  versionInfo = signal<VersionInfo | null>(null);
  versionLabel = computed(() => {
    const info = this.versionInfo();
    if (!info) return '';
    const version = info.version.startsWith('v') ? info.version : `v${info.version}`;
    const date = this.buildDateLabel(info.buildDate);
    return date ? `${version} · ${date}` : version;
  });
  versionTitle = computed(() => {
    const info = this.versionInfo();
    return info ? `Hub-Build ${info.version} (${info.buildDate})` : '';
  });

  private heartbeatInterval: ReturnType<typeof setInterval> | null = null;
  private subscriptions = new Subscription();

  constructor(
    private api: PrjxpApiService,
    private router: Router,
    private setup: SetupService
  ) {
    this.refreshSetup();
    this.checkConnection(true);
  }

  ngOnInit(): void {
    // Check connection every 5 seconds (heartbeat)
    this.heartbeatInterval = setInterval(() => {
      this.checkConnection();
    }, 5000);
  }

  ngOnDestroy(): void {
    this.subscriptions.unsubscribe();
    if (this.heartbeatInterval) {
      clearInterval(this.heartbeatInterval);
      this.heartbeatInterval = null;
    }
  }

  toggleSidebar(): void {
    this.sidebarCollapsed.update(v => !v);
  }

  private checkConnection(initial = false): void {
    this.subscriptions.add(this.api.ping().subscribe({
      next: () => {
        const wasOnline = this.isOnline();
        const reconnect = !wasOnline && !initial;
        this.isOnline.set(true);
        if (!wasOnline) this.loadVersion();
        if (reconnect) this.refreshSetup();
      },
      error: () => this.isOnline.set(false)
    }));
  }

  private loadVersion(): void {
    this.subscriptions.add(this.api.getVersion().subscribe({
      next: info => this.versionInfo.set(info),
      error: () => {}
    }));
  }

  private buildDateLabel(buildDate: string | null | undefined): string {
    if (!buildDate || buildDate === 'unknown') return '';
    const match = /^(\d{4}-\d{2}-\d{2})/.exec(buildDate);
    return match ? match[1] : buildDate;
  }

  private refreshSetup(): void {
    this.subscriptions.add(this.setup.getStatus().subscribe({
      next: status => {
        if (status.completed === false && this.setup.status()?.configVersion === status.configVersion &&
          this.setup.status()?.completed === false && !/^\/setup(?:[/?#]|$)/.test(this.router.url)) {
          void this.router.navigate(['/setup'], {replaceUrl: true});
        }
      }, error: () => {}
    }));
  }
}
