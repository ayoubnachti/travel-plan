import { Component, inject, input, signal } from '@angular/core';
import { FeedbackService, Report } from '../../core/feedback/feedback.service';
import { problemMessage } from '../../core/http/problem-message';

@Component({
  selector: 'app-report-form',
  template: `<section class="mt-3">
    <label class="form-label" [for]="reasonId()">{{ label() }}</label>
    <textarea
      class="form-control"
      [id]="reasonId()"
      maxlength="2000"
      [value]="reason()"
      (input)="reason.set($any($event.target).value)"
    ></textarea>
    <button
      type="button"
      class="btn btn-outline-danger mt-2"
      (click)="submit()"
      [disabled]="!reason().trim()"
    >
      {{ buttonLabel() }}
    </button>
    @if (error()) {
      <p class="alert alert-danger mt-2">{{ error() }}</p>
    }
    @if (sent()) {
      <p class="text-success mt-2">Report sent</p>
    }
  </section>`,
})
export class ReportFormComponent {
  private readonly api = inject(FeedbackService);

  readonly targetType = input.required<Report['targetType']>();
  readonly targetId = input.required<string>();
  readonly label = input.required<string>();
  readonly buttonLabel = input.required<string>();
  readonly reasonId = input.required<string>();
  readonly reason = signal('');
  readonly error = signal('');
  readonly sent = signal(false);

  submit(): void {
    if (!this.reason().trim()) return;

    this.error.set('');
    this.sent.set(false);
    this.api.report(this.targetType(), this.targetId(), this.reason()).subscribe({
      next: () => {
        this.reason.set('');
        this.sent.set(true);
      },
      error: (error: unknown) => this.error.set(problemMessage(error, 'Unable to submit report.')),
    });
  }
}
