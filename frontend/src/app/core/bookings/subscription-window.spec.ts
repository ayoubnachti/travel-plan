import { daysLeft, subscriptionsOpen } from './subscription-window';

describe('subscription window', () => {
  // Today in UTC is 2027-01-07.
  const now = new Date('2027-01-07T12:00:00Z');

  it.each([
    ['2027-01-11', 4, true],
    ['2027-01-10', 3, true],
    ['2027-01-09', 2, false],
    ['2027-01-07', 0, false],
    ['2027-01-06', -1, false],
  ])('a travel starting on %s has %i days left, open: %s', (startDate, days, open) => {
    expect(daysLeft(startDate, now)).toBe(days);
    expect(subscriptionsOpen(startDate, now)).toBe(open);
  });

  it('uses the UTC date just before midnight UTC', () => {
    // Still January 7 in UTC, although it is already January 8 east of UTC.
    const lateUtc = new Date('2027-01-07T23:59:59Z');

    expect(daysLeft('2027-01-10', lateUtc)).toBe(3);
    expect(subscriptionsOpen('2027-01-10', lateUtc)).toBe(true);
  });

  it('moves to the next UTC day at midnight UTC', () => {
    const justAfterMidnight = new Date('2027-01-08T00:00:00Z');

    expect(daysLeft('2027-01-10', justAfterMidnight)).toBe(2);
    expect(subscriptionsOpen('2027-01-10', justAfterMidnight)).toBe(false);
  });

  it('ignores the local time zone offset of the date it is given', () => {
    // 2027-01-07T22:30 at UTC-05:00 is already January 8 in UTC.
    const lateInNewYork = new Date('2027-01-07T22:30:00-05:00');

    expect(daysLeft('2027-01-10', lateInNewYork)).toBe(2);
  });
});
