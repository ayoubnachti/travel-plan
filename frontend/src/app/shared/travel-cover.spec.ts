import { ComponentFixture, TestBed } from '@angular/core/testing';

import { TravelCover } from './travel-cover';

describe('TravelCover', () => {
  let fixture: ComponentFixture<TravelCover>;

  function render(inputs: Record<string, unknown>): HTMLElement {
    fixture = TestBed.createComponent(TravelCover);
    Object.entries(inputs).forEach(([name, value]) => fixture.componentRef.setInput(name, value));
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  it('should show the destination photo, lazy, with its size and an empty alt on cards', () => {
    const img = render({ destination: 'Merzouga, Morocco' }).querySelector('img')!;

    expect(img.getAttribute('src')).toBe('/img/destinations/merzouga.webp');
    expect(img.getAttribute('width')).toBe('1440');
    expect(img.getAttribute('height')).toBe('810');
    expect(img.getAttribute('loading')).toBe('lazy');
    expect(img.getAttribute('alt')).toBe('');
  });

  it('should show the photo for "Fès, Morocco" with the alt text it is given', () => {
    const img = render({ destination: 'Fès, Morocco', alt: 'Fès' }).querySelector('img')!;

    expect(img.getAttribute('src')).toBe('/img/destinations/fes.webp');
    expect(img.alt).toBe('Fès');
  });

  it('should generate a cover for Paris: pattern, colour and the name hidden from screen readers', () => {
    const host = render({ destination: 'Paris, France' });
    const generated = host.querySelector('.cover-generated')!;
    const name = host.querySelector('.cover-name')!;

    expect(host.querySelector('img')).toBeNull();
    expect(generated.querySelector('app-zellige-pattern')).toBeTruthy();
    expect(generated.getAttribute('data-tone')).toMatch(/^[0-3]$/);
    expect(name.textContent).toBe('Paris');
    expect(name.getAttribute('aria-hidden')).toBe('true');
    expect(name.classList).not.toContain('cover-name--long');
  });

  it('should shrink a very long name instead of letting it overflow', () => {
    const name = render({
      destination: 'Llanfairpwllgwyngyllgogerychwyrndrobwllllantysiliogogogoch, Wales',
    }).querySelector('.cover-name')!;

    expect(name.textContent).toBe('Llanfairpwllgwyngyllgogerychwyrndrobwllllantysiliogogogoch');
    expect(name.classList).toContain('cover-name--long');
    expect(name.classList).toContain('cover-name--very-long');
  });

  it('should fall back to the generated cover when the photo fails to load', () => {
    const host = render({ destination: 'Imlil, Morocco', credit: true });
    expect(host.querySelector('.cover-credit')).toBeTruthy();

    host.querySelector('img')!.dispatchEvent(new Event('error'));
    fixture.detectChanges();

    expect(host.querySelector('img')).toBeNull();
    expect(host.querySelector('.cover-name')?.textContent).toBe('Imlil');
    expect(host.querySelector('.cover-credit')).toBeNull();
  });

  it('should try the photo again when the destination changes', () => {
    const host = render({ destination: 'Imlil' });
    host.querySelector('img')!.dispatchEvent(new Event('error'));
    fixture.detectChanges();

    fixture.componentRef.setInput('destination', 'Essaouira');
    fixture.detectChanges();

    expect(host.querySelector('img')?.getAttribute('src')).toBe('/img/destinations/essaouira.webp');
  });

  it('should credit the author and licence, linked, only when asked and only for a photo', () => {
    const credit = render({ destination: 'Chaouen', credit: true }).querySelector('.cover-credit')!;
    const links = Array.from(credit.querySelectorAll('a'));

    expect(credit.textContent?.replace(/\s+/g, ' ').trim()).toBe(
      'Photo: Fbrandao.1963, CC BY-SA 4.0',
    );
    expect(links.map((link) => link.getAttribute('href'))).toEqual([
      'https://commons.wikimedia.org/wiki/File:2018_01_(Blue)_-_Chaouen.jpg',
      'https://creativecommons.org/licenses/by-sa/4.0/',
    ]);
    expect(render({ destination: 'Chaouen' }).querySelector('.cover-credit')).toBeNull();
    expect(
      render({ destination: 'Paris', credit: true }).querySelector('.cover-credit'),
    ).toBeNull();
  });

  it('should show only the pattern when the travel has no destination', () => {
    const host = render({ destination: null });

    expect(host.querySelector('app-zellige-pattern')).toBeTruthy();
    expect(host.querySelector('.cover-name')).toBeNull();
  });
});
