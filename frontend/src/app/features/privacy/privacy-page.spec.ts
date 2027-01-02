import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';

import { PrivacyPage } from './privacy-page';

describe('TP-110 PrivacyPage', () => {
  function render(): HTMLElement {
    TestBed.configureTestingModule({ imports: [PrivacyPage], providers: [provideRouter([])] });
    const fixture = TestBed.createComponent(PrivacyPage);
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  it('covers every topic of the audit line, in this order', () => {
    const headings = Array.from(render().querySelectorAll('h1, h2')).map((h) => h.textContent);

    expect(headings).toEqual([
      'Privacy notice',
      'What we store',
      'Why',
      'Who sees what',
      'Card payments and PayPal',
      'The login cookie',
      'Delete your account',
      'What stays, without your name',
      'Contact',
    ]);
  });

  it('says what the code does: PayPal card fields, the cookie, no refund, anonymous history', () => {
    const text = render().textContent?.replace(/\s+/g, ' ') ?? '';

    expect(text).toContain('our servers never see or store your card number');
    expect(text).toContain('refresh_token');
    expect(text).toContain('BCrypt hash');
    expect(text).toContain('cancelled without a refund');
    expect(text).toContain('shown as "Deleted user"');
    expect(text).toContain('It is not a legal certification.');
  });

  it('links back to the app', () => {
    const back = render().querySelector('a');

    expect(back?.getAttribute('href')).toBe('/');
  });

  it('gives a contact link', () => {
    const contact = Array.from(render().querySelectorAll('a')).find(
      (link) => link.getAttribute('href') === 'https://ayoubnachti.dev',
    );

    expect(contact?.textContent).toBe('https://ayoubnachti.dev');
  });
});
