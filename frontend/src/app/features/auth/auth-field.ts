import { Component, Input } from '@angular/core';
import { FormControl, ReactiveFormsModule } from '@angular/forms';

@Component({
  selector: 'app-auth-field',
  imports: [ReactiveFormsModule],
  // `id` is an input for the <input> inside. Without this, the host keeps id="..." too: two
  // elements with one id, and <label for> then points at the host instead of the input.
  host: { '[attr.id]': 'null' },
  template: `
    <div [class.mb-3]="!last" [class.mb-4]="last">
      <label [for]="id" class="form-label">{{ label }}</label>
      <input
        [id]="id"
        [type]="type"
        class="form-control"
        [formControl]="control"
        [autocomplete]="autocomplete"
        [class.is-invalid]="control.invalid && control.touched"
      />
      @if (control.invalid && control.touched) {
        <div class="invalid-feedback">{{ errorMessage }}</div>
      }
    </div>
  `,
})
export class AuthField {
  @Input() id = '';
  @Input() label = '';
  @Input() type = 'text';
  @Input() autocomplete = '';
  @Input() errorMessage = '';
  @Input() control!: FormControl<string>;
  @Input() last = false;
}
