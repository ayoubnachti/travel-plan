import { AbstractControl, ValidationErrors, ValidatorFn, Validators } from '@angular/forms';

const MAX_PASSWORD_BYTES = 72;

/** BCrypt only uses the first 72 bytes, so the API rejects longer passwords. */
export function maxUtf8Bytes(limit: number): ValidatorFn {
  return (control: AbstractControl<string>): ValidationErrors | null =>
    new TextEncoder().encode(control.value ?? '').length > limit ? { maxUtf8Bytes: true } : null;
}

/** Password rules shared by the create and edit forms (12-72 characters, at most 72 bytes). */
export const passwordValidators: ValidatorFn[] = [
  Validators.minLength(12),
  Validators.maxLength(MAX_PASSWORD_BYTES),
  maxUtf8Bytes(MAX_PASSWORD_BYTES),
];
