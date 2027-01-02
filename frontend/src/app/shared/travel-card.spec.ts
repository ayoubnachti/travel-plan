import { Component, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { TravelCard, TravelCardData } from './travel-card';

@Component({
  imports: [TravelCard],
  template: `<app-travel-card [travel]="travel()"
    ><p class="reason">Because you liked it</p></app-travel-card
  >`,
})
class Host {
  readonly travel = signal<TravelCardData>({
    id: 'travel-1',
    title: 'Sahara nights',
    startDate: '2027-01-10',
    endDate: '2027-01-15',
    price: 1290,
    destinations: [{ name: 'Merzouga, Morocco' }, { name: 'Fes, Morocco' }],
  });
}

describe('TravelCard', () => {
  function render(travel?: Partial<TravelCardData>): HTMLElement {
    TestBed.configureTestingModule({ providers: [provideRouter([])] });
    const fixture = TestBed.createComponent(Host);
    if (travel) fixture.componentInstance.travel.update((current) => ({ ...current, ...travel }));
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  it('should show the title, destinations, dates, price and the slot content', () => {
    const text = render().textContent?.replace(/\s+/g, ' ');

    expect(text).toContain('Sahara nights');
    expect(text).toContain('Merzouga, Morocco, Fes, Morocco');
    expect(text).toContain('Jan 10, 2027 – Jan 15, 2027');
    expect(text).toContain('€1,290.00');
    expect(text).toContain('Because you liked it');
  });

  it.each(['<script>alert(1)</script>', '<img src=x onerror=alert(1)>'])(
    'TP-110 XSS: shows the title %s as text and creates no element',
    (payload) => {
      const card = render({ title: payload });

      expect(card.querySelector('.travel-card__title')?.textContent).toBe(payload);
      expect(card.querySelector('script, [onerror], img[src="x"]')).toBeNull();
    },
  );

  it('should have one link, "View details", stretched over the card', () => {
    const links = render().querySelectorAll('a');

    expect(links).toHaveLength(1);
    expect(links[0].getAttribute('href')).toBe('/browse/travel-1');
    expect(links[0].textContent?.trim()).toBe('View details');
    expect(links[0].classList).toContain('stretched-link');
  });

  it('should use the first destination for the cover, with an empty alt', () => {
    const img = render().querySelector('app-travel-cover img')!;

    expect(img.getAttribute('src')).toBe('/img/destinations/merzouga.webp');
    expect(img.getAttribute('alt')).toBe('');
  });

  it('should give a travel without destinations a generated cover and no destination line', () => {
    const host = render({ destinations: [] });

    expect(host.querySelector('.cover-generated')).toBeTruthy();
    expect(host.querySelector('.travel-card__destinations')).toBeNull();
  });
});
