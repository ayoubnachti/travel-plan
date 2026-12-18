import { AbstractControl, ValidationErrors } from '@angular/forms';

/**
 * Same rule as the backend's `@NotBlank`: null, empty and whitespace-only text are refused.
 * `Validators.required` lets "   " through, and the API would answer 400.
 */
export function notBlank(control: AbstractControl<string | null>): ValidationErrors | null {
  return (control.value ?? '').trim() === '' ? { notBlank: true } : null;
}
