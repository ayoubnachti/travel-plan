import { TestBed } from '@angular/core/testing';

import { NavIcon } from './nav-icon';

describe('NavIcon', () => {
  function render(name: string): HTMLElement {
    const fixture = TestBed.createComponent(NavIcon);
    fixture.componentRef.setInput('name', name);
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  it('should draw a 24×24 stroke icon hidden from screen readers', () => {
    const svg = render('dashboard').querySelector('svg')!;

    expect(svg.getAttribute('viewBox')).toBe('0 0 24 24');
    expect(svg.getAttribute('stroke')).toBe('currentColor');
    expect(svg.getAttribute('fill')).toBe('none');
    expect(svg.getAttribute('aria-hidden')).toBe('true');
    expect(svg.querySelectorAll('path')).toHaveLength(4);
  });

  it.each([
    'dashboard',
    'travels',
    'subscribers',
    'feedback',
    'reports',
    'users',
    'payment-methods',
    'browse',
    'my-trips',
    'profile',
    'logout',
  ])('should draw the %s icon', (name) => {
    const paths = Array.from(render(name).querySelectorAll('path'));

    expect(paths.length).toBeGreaterThan(0);
    paths.forEach((path) => expect(path.getAttribute('d')).toMatch(/^M/));
  });
});
