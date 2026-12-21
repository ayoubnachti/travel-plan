import { Role } from './roles';

export interface NavigationLink {
  path: string;
  label: string;
}

const TRAVELER_LINKS: readonly NavigationLink[] = [
  { path: '/browse', label: 'Browse' },
  { path: '/my-trips', label: 'My trips' },
  { path: '/profile', label: 'My profile' },
];

const MANAGER_LINKS: readonly NavigationLink[] = [
  { path: '/dashboard', label: 'Dashboard' },
  { path: '/travels', label: 'Travels' },
  { path: '/travelers', label: 'Subscribers' },
  { path: '/feedback', label: 'Feedback' },
  ...TRAVELER_LINKS,
];

const ADMIN_LINKS: readonly NavigationLink[] = [
  ...MANAGER_LINKS.slice(0, 4),
  { path: '/reports', label: 'Reports' },
  { path: '/users', label: 'Users' },
  { path: '/payment-methods', label: 'Payment methods' },
  ...TRAVELER_LINKS,
];

const ROLE_LINKS: Record<Role, readonly NavigationLink[]> = {
  TRAVELER: TRAVELER_LINKS,
  TRAVEL_MANAGER: MANAGER_LINKS,
  ADMIN: ADMIN_LINKS,
};

export function navigationLinksForRole(role: Role): readonly NavigationLink[] {
  return ROLE_LINKS[role];
}
