import { DOCUMENT, NgTemplateOutlet } from '@angular/common';
import {
  Component,
  DestroyRef,
  ElementRef,
  TemplateRef,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { NgbOffcanvas } from '@ng-bootstrap/ng-bootstrap/offcanvas';

import { AuthService } from '../core/auth/auth.service';
import { NavigationGroup, navigationGroupsForRole } from '../core/auth/navigation';
import { Role, homePathForRole } from '../core/auth/roles';
import { NavIcon } from './nav-icon';

/** Bootstrap's lg breakpoint: the sidebar or top bar links show, the hamburger and drawer don't. */
export const DESKTOP_MEDIA_QUERY = '(min-width: 992px)';

@Component({
  imports: [NgTemplateOutlet, RouterLink, RouterLinkActive, RouterOutlet, NavIcon],
  selector: 'app-shell',
  styleUrl: './app-shell.scss',
  templateUrl: './app-shell.html',
  host: { '[class.app-shell--back-office]': 'backOffice()' },
})
export class AppShell {
  private readonly authService = inject(AuthService);
  private readonly router = inject(Router);
  private readonly offcanvas = inject(NgbOffcanvas);
  private readonly mainContent = viewChild.required<ElementRef<HTMLElement>>('mainContent');

  readonly groups = signal<readonly NavigationGroup[]>([]);
  readonly homePath = signal('/');
  readonly roleName = signal('');
  /** Managers and the admin get the back-office layout (sidebar), on every page. */
  readonly backOffice = signal(false);
  readonly loggingOut = signal(false);
  readonly menuOpen = signal(false);

  constructor() {
    const user = this.authService.getCurrentUserSnapshot();
    if (user) {
      this.groups.set(navigationGroupsForRole(user.role));
      this.homePath.set(homePathForRole(user.role));
      this.roleName.set(this.roleLabel(user.role));
      this.backOffice.set(user.role !== 'TRAVELER');
    }

    this.closeMenuOnDesktop();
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

  /** Moves focus to the page, past the navigation. Avoids the `<base href>` turning the link into
   * a navigation to "/#main-content". */
  skipToContent(event: Event): void {
    event.preventDefault();
    this.mainContent().nativeElement.focus();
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

  /** Only one navigation at a time: if the window grows to lg with the drawer open, close it. */
  private closeMenuOnDesktop(): void {
    const view = inject(DOCUMENT).defaultView;
    if (typeof view?.matchMedia !== 'function') {
      return;
    }

    const desktop = view.matchMedia(DESKTOP_MEDIA_QUERY);
    const onChange = (event: MediaQueryListEvent) => {
      if (event.matches) {
        this.closeMenu();
      }
    };
    desktop.addEventListener('change', onChange);
    inject(DestroyRef).onDestroy(() => desktop.removeEventListener('change', onChange));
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
