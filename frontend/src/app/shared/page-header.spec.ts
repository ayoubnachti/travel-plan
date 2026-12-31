import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';

import { PageHeader } from './page-header';

@Component({
  imports: [PageHeader],
  template: `
    <app-page-header id="with-action" title="Travels" lead="Manage travel plans.">
      <button type="button">Create travel</button>
    </app-page-header>
    <app-page-header id="bare" title="Subscribers" />
  `,
})
class Host {}

describe('PageHeader', () => {
  function render(): HTMLElement {
    const fixture = TestBed.createComponent(Host);
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  it('should show the title as the h1, the line under it and the action', () => {
    const header = render().querySelector('#with-action')!;

    expect(header.querySelector('h1')?.textContent).toBe('Travels');
    expect(header.querySelector('.page-header__lead')?.textContent).toBe('Manage travel plans.');
    expect(header.querySelector('.page-header__action button')?.textContent).toBe('Create travel');
  });

  it('should leave out the line and keep the action slot empty when there are none', () => {
    const header = render().querySelector('#bare')!;

    expect(header.querySelector('.page-header__lead')).toBeNull();
    expect(header.querySelector('.page-header__action')?.children).toHaveLength(0);
  });
});
