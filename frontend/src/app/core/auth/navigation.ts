import { Role } from './roles';

/** Names of the inline SVG icons drawn by `app-nav-icon`. */
export type NavigationIcon =
  | 'dashboard'
  | 'travels'
  | 'subscribers'
  | 'feedback'
  | 'reports'
  | 'users'
  | 'payment-methods'
  | 'browse'
  | 'my-trips'
  | 'profile';

export interface NavigationLink {
  path: string;
  label: string;
  icon: NavigationIcon;
}

export interface NavigationGroup {
  /** Small heading above the links; null when the role has a single short list (travelers). */
  heading: string | null;
  links: readonly NavigationLink[];
}

const TRAVELER_LINKS: readonly NavigationLink[] = [
  { path: '/browse', label: 'Browse', icon: 'browse' },
  { path: '/my-trips', label: 'My trips', icon: 'my-trips' },
  { path: '/profile', label: 'My profile', icon: 'profile' },
];

const MANAGER_MANAGE_LINKS: readonly NavigationLink[] = [
  { path: '/dashboard', label: 'Dashboard', icon: 'dashboard' },
  { path: '/travels', label: 'Travels', icon: 'travels' },
  { path: '/travelers', label: 'Subscribers', icon: 'subscribers' },
  { path: '/feedback', label: 'Feedback', icon: 'feedback' },
];

const ADMIN_MANAGE_LINKS: readonly NavigationLink[] = [
  ...MANAGER_MANAGE_LINKS,
  { path: '/reports', label: 'Reports', icon: 'reports' },
  { path: '/users', label: 'Users', icon: 'users' },
  { path: '/payment-methods', label: 'Payment methods', icon: 'payment-methods' },
];

const ROLE_GROUPS: Record<Role, readonly NavigationGroup[]> = {
  TRAVELER: [{ heading: null, links: TRAVELER_LINKS }],
  TRAVEL_MANAGER: [
    { heading: 'Manage', links: MANAGER_MANAGE_LINKS },
    { heading: 'My travel', links: TRAVELER_LINKS },
  ],
  ADMIN: [
    { heading: 'Manage', links: ADMIN_MANAGE_LINKS },
    { heading: 'My travel', links: TRAVELER_LINKS },
  ],
};

export function navigationGroupsForRole(role: Role): readonly NavigationGroup[] {
  return ROLE_GROUPS[role];
}

export function navigationLinksForRole(role: Role): readonly NavigationLink[] {
  return ROLE_GROUPS[role].flatMap((group) => group.links);
}
