import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';

import { StatTile } from './stat-tile';

@Component({
  imports: [StatTile],
  template: `
    <app-stat-tile label="Cancellations">1</app-stat-tile>
    <app-stat-tile label="Average rating" hint="4 ratings">4.5</app-stat-tile>
  `,
})
class Host {}

describe('StatTile', () => {
  function tiles(): HTMLElement[] {
    const fixture = TestBed.createComponent(Host);
    fixture.detectChanges();
    return Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('app-stat-tile'));
  }

  it('should show the label above the projected value', () => {
    const [tile] = tiles();

    expect(tile.classList).toContain('stat-tile');
    expect(tile.querySelector('.stat-tile__label')?.textContent).toBe('Cancellations');
    expect(tile.querySelector('.stat-tile__value')?.textContent?.trim()).toBe('1');
    expect(tile.querySelector('.stat-tile__hint')).toBeNull();
  });

  it('should show the hint only when there is one', () => {
    const [, tile] = tiles();

    expect(tile.querySelector('.stat-tile__hint')?.textContent).toBe('4 ratings');
  });
});
