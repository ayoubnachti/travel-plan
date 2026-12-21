import { CurrentUser } from './auth.models';

export type Role = CurrentUser['role'];

/** Roles allowed to access the admin-only pages. */
export const ADMIN_DASHBOARD_ROLES: readonly Role[] = ['ADMIN'];
export const TRAVEL_MANAGEMENT_ROLES: readonly Role[] = ['TRAVEL_MANAGER', 'ADMIN'];
export const ALL_ROLES: readonly Role[] = ['TRAVELER', 'TRAVEL_MANAGER', 'ADMIN'];

const ROLE_HOMEPAGE: Readonly<Record<Role, string>> = {
  TRAVELER: '/browse',
  TRAVEL_MANAGER: '/travels',
  ADMIN: '/users',
};

/** True when no roles are required (any signed-in user) or the user has one of them. */
export function hasRole(user: CurrentUser, roles?: readonly Role[]): boolean {
  return !roles?.length || roles.includes(user.role);
}

export function homepageForRole(role: Role): string {
  return ROLE_HOMEPAGE[role];
}
