import { CurrentUser } from './auth.models';

export type Role = CurrentUser['role'];

/** Roles allowed to access the admin-only pages. */
export const ADMIN_DASHBOARD_ROLES: readonly Role[] = ['ADMIN'];

export const TRAVEL_MANAGEMENT_ROLES: readonly Role[] = ['TRAVEL_MANAGER', 'ADMIN'];

export const ALL_ROLES: readonly Role[] = ['TRAVELER', 'TRAVEL_MANAGER', 'ADMIN'];

export const ROLE_HOME_PATH: Record<Role, string> = {
  TRAVELER: '/browse',
  TRAVEL_MANAGER: '/dashboard',
  ADMIN: '/dashboard',
};

const ROLE_HIERARCHY: Record<Role, readonly Role[]> = {
  TRAVELER: ['TRAVELER'],
  TRAVEL_MANAGER: ['TRAVEL_MANAGER', 'TRAVELER'],
  ADMIN: ['ADMIN', 'TRAVEL_MANAGER', 'TRAVELER'],
};

/** True when the user's role includes one of the route's required minimum roles. */
export function hasRole(user: CurrentUser, roles?: readonly Role[]): boolean {
  return !roles?.length || roles.some((role) => ROLE_HIERARCHY[user.role].includes(role));
}

export function homePathForRole(role: Role): string {
  return ROLE_HOME_PATH[role];
}
