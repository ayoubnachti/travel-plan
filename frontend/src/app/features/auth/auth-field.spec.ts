import { Component } from '@angular/core';
import { FormControl } from '@angular/forms';
import { TestBed } from '@angular/core/testing';

import { AuthField } from './auth-field';

@Component({
  imports: [AuthField],
  template: `<app-auth-field id="username" label="Username" [control]="control" />`,
})
class Host {
  readonly control = new FormControl('', { nonNullable: true });
}

describe('AuthField', () => {
  function render(): HTMLElement {
    const fixture = TestBed.createComponent(Host);
    fixture.detectChanges();
    document.body.appendChild(fixture.nativeElement);
    return fixture.nativeElement as HTMLElement;
  }

  afterEach(() => {
    document.body.innerHTML = '';
  });

  it('should keep the id only on the input, once', () => {
    const host = render();

    expect(host.querySelector('app-auth-field')?.hasAttribute('id')).toBe(false);
    expect(document.querySelectorAll('#username')).toHaveLength(1);
    expect(document.getElementById('username')?.tagName).toBe('INPUT');
  });

  it('should point the label at the input', () => {
    const host = render();
    const label = host.querySelector('label')!;
    const input = host.querySelector('input')!;

    expect(label.htmlFor).toBe('username');
    expect(label.control).toBe(input);
    expect(input.labels?.[0]).toBe(label);
  });
});
