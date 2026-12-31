import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Observable, Subject, of, throwError } from 'rxjs';

import { ManagerDashboard as ManagerDashboardData } from '../../core/stats/stats.models';
import { StatsService } from '../../core/stats/stats.service';
import { EMPTY_MANAGER_DATA, MANAGER_DATA } from './dashboard-test-data';
import { ManagerDashboard } from './manager-dashboard';

describe('ManagerDashboard', () => {
  let answers: Observable<ManagerDashboardData>[];
  let calls: number;

  function render(
    ...responses: Observable<ManagerDashboardData>[]
  ): ComponentFixture<ManagerDashboard> {
    answers = responses;
    calls = 0;
    const stats = {
      managerDashboard: () => answers[Math.min(calls++, answers.length - 1)],
    };
    TestBed.configureTestingModule({
      imports: [ManagerDashboard],
      providers: [provideRouter([]), { provide: StatsService, useValue: stats }],
    });
    const fixture = TestBed.createComponent(ManagerDashboard);
    fixture.detectChanges();
    return fixture;
  }

  const page = (fixture: ComponentFixture<ManagerDashboard>) =>
    fixture.nativeElement as HTMLElement;
  const text = (fixture: ComponentFixture<ManagerDashboard>, selector: string) =>
    page(fixture).querySelector(selector)?.textContent?.replace(/\s+/g, ' ').trim();

  it('shows the totals with their periods', () => {
    const fixture = render(of(MANAGER_DATA));

    expect(text(fixture, '[data-testid="total-income"]')).toBe('€350.00');
    expect(text(fixture, '[data-testid="travel-count"]')).toBe('2');
    expect(text(fixture, '[data-testid="traveler-count"]')).toBe('2');
    expect(page(fixture).textContent).toContain('Total income · last 12 months');
    expect(page(fixture).textContent).toContain('Travelers · all time');
  });

  it('shows 12 income bars, each with its amount as text', () => {
    const fixture = render(of(MANAGER_DATA));
    const bars = Array.from(page(fixture).querySelectorAll<HTMLElement>('.income-bar'));

    expect(bars).toHaveLength(12);
    expect(bars[0].textContent?.replace(/\s+/g, ' ').trim()).toBe('Mar 2026 €0.00');
    expect(bars[9].textContent?.replace(/\s+/g, ' ').trim()).toBe('Dec 2026 €100.00');
    expect(bars[11].textContent?.replace(/\s+/g, ' ').trim()).toBe('Feb 2027 €200.00');
    const width = (bar: HTMLElement) =>
      bar.querySelector<HTMLElement>('.income-bar-fill')!.style.width;
    expect(width(bars[11])).toBe('100%');
    expect(width(bars[9])).toBe('50%');
    expect(width(bars[0])).toBe('0%');
  });

  it('lists the travels with income, rating and links', () => {
    const fixture = render(of(MANAGER_DATA));
    const rows = Array.from(page(fixture).querySelectorAll('tbody tr')).map((row) =>
      Array.from(row.querySelectorAll('td')).map((cell) =>
        cell.textContent?.replace(/\s+/g, ' ').trim(),
      ),
    );

    expect(rows).toEqual([
      ['Atlas spring', 'Mar 10, 2027 to Mar 20, 2027', '€200.00', 'No ratings yet'],
      ['Desert new year', 'Dec 20, 2026 to Jan 5, 2027', '€150.00', '4.5 / 5 (2)'],
    ]);
    expect(page(fixture).querySelector('tbody a')?.getAttribute('href')).toBe('/browse/travel-2');
    expect(page(fixture).textContent).toContain('Rating · all time');
  });

  it('shows empty states without travels or income', () => {
    const fixture = render(of(EMPTY_MANAGER_DATA));

    expect(text(fixture, '[data-testid="total-income"]')).toBe('€0.00');
    expect(page(fixture).textContent).toContain('No income in the last 12 months yet.');
    expect(page(fixture).textContent).toContain('You have no travels yet.');
    expect(page(fixture).querySelectorAll('.income-bar')).toHaveLength(12);
    expect(page(fixture).querySelector('table')).toBeNull();
  });

  it('shows a loading state while waiting', () => {
    const fixture = render(new Subject<ManagerDashboardData>());

    expect(page(fixture).textContent).toContain('Loading your dashboard...');
  });

  it('shows the error and loads again on Retry', () => {
    const fixture = render(
      throwError(() => new HttpErrorResponse({ status: 503, statusText: 'Service Unavailable' })),
      of(MANAGER_DATA),
    );

    expect(text(fixture, '.alert-danger')).toContain('Unable to load your dashboard.');
    page(fixture).querySelector<HTMLButtonElement>('.alert-danger button')!.click();
    fixture.detectChanges();

    expect(calls).toBe(2);
    expect(page(fixture).querySelector('.alert-danger')).toBeNull();
    expect(text(fixture, '[data-testid="total-income"]')).toBe('€350.00');
  });
});
