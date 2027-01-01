import { TestBed } from '@angular/core/testing';

import { StarRating } from './star-rating';

describe('StarRating', () => {
  function render(rating: number): HTMLElement {
    const fixture = TestBed.createComponent(StarRating);
    fixture.componentRef.setInput('rating', rating);
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  it.each([
    [4.5, '4.5 / 5', '90%'],
    [5, '5 / 5', '100%'],
    [3.25, '3.3 / 5', '65%'],
    [0, '0 / 5', '0%'],
  ])('should show %s as "%s" with %s of the stars filled', (rating, text, width) => {
    const host = render(rating);

    expect(host.textContent?.trim()).toBe(text);
    expect(host.querySelector<HTMLElement>('.stars-full')!.style.width).toBe(width);
  });

  it('should keep the rating between 0 and 5', () => {
    expect(render(7).textContent?.trim()).toBe('5 / 5');
    expect(render(-1).textContent?.trim()).toBe('0 / 5');
  });

  it('should hide the stars from screen readers', () => {
    const host = render(4);

    expect(host.querySelector('.stars')?.getAttribute('aria-hidden')).toBe('true');
    expect(host.querySelectorAll('.stars-empty svg')).toHaveLength(5);
  });
});
