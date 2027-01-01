import { TestBed } from '@angular/core/testing';

import { TripDateTile } from './trip-date-tile';

describe('TripDateTile', () => {
  function render(startDate: string | null, muted = false): HTMLElement {
    const fixture = TestBed.createComponent(TripDateTile);
    fixture.componentRef.setInput('startDate', startDate);
    fixture.componentRef.setInput('muted', muted);
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  it('should show the short month and day of the start date, hidden from screen readers', () => {
    const tile = render('2027-01-10');

    expect(tile.querySelector('.trip-date-tile__month')?.textContent).toBe('Jan');
    expect(tile.querySelector('.trip-date-tile__day')?.textContent).toBe('10');
    expect(tile.getAttribute('aria-hidden')).toBe('true');
    expect(tile.classList).not.toContain('trip-date-tile--muted');
  });

  it('should read a date-only value as a local date: the first of the month stays the first', () => {
    const tile = render('2027-03-01');

    expect(tile.querySelector('.trip-date-tile__month')?.textContent).toBe('Mar');
    expect(tile.querySelector('.trip-date-tile__day')?.textContent).toBe('1');
  });

  it('should be muted for past and cancelled trips', () => {
    expect(render('2026-05-02', true).classList).toContain('trip-date-tile--muted');
  });

  it('should show a neutral icon and no date without travel details', () => {
    const tile = render(null);

    expect(tile.querySelector('svg')).toBeTruthy();
    expect(tile.querySelector('.trip-date-tile__day')).toBeNull();
    expect(tile.textContent?.trim()).toBe('');
  });
});
