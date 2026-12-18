import { Component, TemplateRef, inject, signal } from '@angular/core';
import { Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { NgbOffcanvas } from '@ng-bootstrap/ng-bootstrap/offcanvas';

import { AuthService } from '../core/auth/auth.service';

@Component({
  imports: [RouterLink, RouterLinkActive, RouterOutlet],
  selector: 'app-shell',
  styleUrl: './app-shell.scss',
  templateUrl: './app-shell.html',
})
export class AppShell {
  private readonly authService = inject(AuthService);
  private readonly router = inject(Router);
  private readonly offcanvas = inject(NgbOffcanvas);

  /** Shown inline from the lg breakpoint up, and in the drawer below it. */
  readonly links = [
    { path: '/users', label: 'Users' },
    { path: '/travelers', label: 'Travelers' },
    { path: '/travels', label: 'Travels' },
    { path: '/payment-methods', label: 'Payment methods' },
  ] as const;

  readonly loggingOut = signal(false);

  /** Small screens: open the navigation drawer from the left. */
  openMenu(content: TemplateRef<unknown>): void {
    this.offcanvas.open(content, {
      position: 'start',
      ariaLabelledBy: 'menu-drawer-title',
      panelClass: 'app-menu-drawer',
    });
  }

  /** AuthService.logout() always clears the local session, even if the API call fails. */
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
}
