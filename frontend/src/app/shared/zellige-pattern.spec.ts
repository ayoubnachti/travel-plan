import { TestBed } from '@angular/core/testing';

import { ZelligePattern } from './zellige-pattern';

describe('ZelligePattern', () => {
  function render(): HTMLElement {
    const fixture = TestBed.createComponent(ZelligePattern);
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  it('should fill its box with a decorative pattern hidden from screen readers', () => {
    const host = render();
    const svg = host.querySelector('svg')!;
    const pattern = svg.querySelector('pattern')!;

    expect(svg.getAttribute('aria-hidden')).toBe('true');
    expect(svg.querySelector('rect[fill]')?.getAttribute('fill')).toBe(`url(#${pattern.id})`);
  });

  it('should give each instance its own pattern id', () => {
    const first = render().querySelector('pattern')!.id;
    const second = render().querySelector('pattern')!.id;

    expect(first).toMatch(/^tp-zellige-\d+$/);
    expect(second).not.toBe(first);
  });
});
