/** Fewest days left on which a traveler can still subscribe (docs/contracts.md section 1). */
export const MIN_DAYS_LEFT_TO_SUBSCRIBE = 3;

const DAY_MS = 24 * 60 * 60 * 1000;

/** Days left = `startDate` minus today, both as UTC dates. Negative once the travel has started. */
export function daysLeft(startDate: string, now: Date): number {
  const [year, month, day] = startDate.split('-').map(Number);
  const start = Date.UTC(year, month - 1, day);
  const today = Date.UTC(now.getUTCFullYear(), now.getUTCMonth(), now.getUTCDate());
  return Math.round((start - today) / DAY_MS);
}

/**
 * The 3-day rule as the web app shows it: open when 3 or more days are left. The API has no
 * flag for it, and it still decides on `POST /api/bookings`.
 */
export function subscriptionsOpen(startDate: string, now: Date): boolean {
  return daysLeft(startDate, now) >= MIN_DAYS_LEFT_TO_SUBSCRIBE;
}
