import { NgTemplateOutlet } from '@angular/common';
import { Component, TemplateRef, inject, signal } from '@angular/core';
import { Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { NgbOffcanvas } from '@ng-bootstrap/ng-bootstrap/offcanvas';

import { AuthService } from '../core/auth/auth.service';
import { NavigationLink, navigationLinksForRole } from '../core/auth/navigation';
import { Role, homePathForRole } from '../core/auth/roles';

@Component({
  imports: [NgTemplateOutlet, RouterLink, RouterLinkActive, RouterOutlet],
  selector: 'app-shell',
  styleUrl: './app-shell.scss',
  templateUrl: './app-shell.html',
})
export class AppShell {
  private readonly authService = inject(AuthService);
  private readonly router = inject(Router);
  private readonly offcanvas = inject(NgbOffcanvas);

  readonly links = signal<readonly NavigationLink[]>([]);
  readonly homePath = signal('/');
  readonly roleName = signal('');
  readonly loggingOut = signal(false);
  readonly menuOpen = signal(false);

  constructor() {
    const user = this.authService.getCurrentUserSnapshot();
    if (user) {
      this.links.set(navigationLinksForRole(user.role));
      this.homePath.set(homePathForRole(user.role));
      this.roleName.set(this.roleLabel(user.role));
    }
  }

  openMenu(content: TemplateRef<unknown>): void {
    if (this.menuOpen()) {
      return;
    }

    const drawer = this.offcanvas.open(content, {
      position: 'start',
      ariaLabelledBy: 'menu-drawer-title',
      panelClass: 'app-menu-drawer',
    });
    this.menuOpen.set(true);
    drawer.closed.subscribe(() => this.menuOpen.set(false));
    drawer.dismissed.subscribe(() => this.menuOpen.set(false));
  }

  closeMenu(): void {
    if (this.menuOpen()) {
      this.offcanvas.dismiss();
    }
  }

  logout(): void {
    if (this.loggingOut()) {
      return;
    }

    this.loggingOut.set(true);
    this.authService.logout().subscribe(() => {
      this.loggingOut.set(false);
      void this.router.navigate(['/login']);
    });
  }

  private roleLabel(role: Role): string {
    switch (role) {
      case 'TRAVELER':
        return 'Traveler';
      case 'TRAVEL_MANAGER':
        return 'Travel manager';
      case 'ADMIN':
        return 'Admin';
    }
  }
}
