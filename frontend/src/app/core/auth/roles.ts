import { CurrentUser } from './auth.models';

export type Role = CurrentUser['role'];

/** Roles that may sign in to this dashboard. Phase 2 adds roles here and on their routes. */
export const ADMIN_DASHBOARD_ROLES: readonly Role[] = ['ADMIN'];

/** True when no roles are required (any signed-in user) or the user has one of them. */
export function hasRole(user: CurrentUser, roles?: readonly Role[]): boolean {
  return !roles?.length || roles.includes(user.role);
}

/** True when the user may sign in to this dashboard at all. */
export function hasDashboardAccess(user: CurrentUser): boolean {
  return hasRole(user, ADMIN_DASHBOARD_ROLES);
}
