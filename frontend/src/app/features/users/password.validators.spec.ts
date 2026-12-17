import { FormControl } from '@angular/forms';

import { maxUtf8Bytes, passwordValidators } from './password.validators';

describe('password validators', () => {
  const control = (value: string) => new FormControl(value, { validators: passwordValidators });

  it('should accept a 12 to 72 character password', () => {
    expect(control('a'.repeat(12)).valid).toBe(true);
    expect(control('a'.repeat(72)).valid).toBe(true);
  });

  it('should accept an empty value so the edit form can keep the password', () => {
    expect(control('').valid).toBe(true);
  });

  it('should reject a password shorter than 12 characters', () => {
    expect(control('a'.repeat(11)).hasError('minlength')).toBe(true);
  });

  it('should reject a password longer than 72 characters', () => {
    expect(control('a'.repeat(73)).hasError('maxlength')).toBe(true);
  });

  it('should reject 72 characters or fewer that take more than 72 UTF-8 bytes', () => {
    const value = 'é'.repeat(37);

    expect(control(value).hasError('maxlength')).toBe(false);
    expect(control(value).hasError('maxUtf8Bytes')).toBe(true);
  });

  it('should treat a null value as empty', () => {
    expect(maxUtf8Bytes(72)(new FormControl<string | null>(null))).toBeNull();
  });
});
