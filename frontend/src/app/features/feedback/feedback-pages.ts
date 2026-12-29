import { DecimalPipe } from '@angular/common';
import { Component, inject, signal } from '@angular/core';
import { ActivatedRoute } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';
import {
  FeedbackService,
  ManagerStats,
  Report,
  TravelerStats,
} from '../../core/feedback/feedback.service';
import { problemMessage } from '../../core/http/problem-message';

@Component({
  selector: 'app-traveler-profile',
  template: ` <main class="container py-4">
    <h1 class="h3">{{ own ? 'My profile' : 'Traveler profile' }}</h1>
    @if (error()) {
      <div class="alert alert-danger">{{ error() }}</div>
    }
    @if (stats(); as s) {
      <section class="card card-body mb-3">
        <h2 class="h5">Trip history</h2>
        <p>
          Cancellations: {{ s.cancellations }} · Preferred payment:
          {{ s.preferredPaymentMethod ?? 'None yet' }}
        </p>
        @for (t of s.pastTrips; track t.travelId) {
          <p class="mb-1">{{ t.title }} · {{ t.startDate }} to {{ t.endDate }}</p>
        } @empty {
          <p>No completed trips.</p>
        }
      </section>
      <section class="card card-body mb-3">
        <h2 class="h5">Feedback given</h2>
        @for (f of s.feedback; track f.id) {
          <p>{{ f.rating }} / 5 · {{ f.comment || 'No comment' }}</p>
        } @empty {
          <p>No feedback yet.</p>
        }
      </section>
      @if (own || isAdmin) {
        <section class="card card-body mb-3">
          <h2 class="h5">Reports made</h2>
          @for (r of s.reports ?? []; track r.id) {
            <p>{{ r.targetName || r.travelTitle || r.targetType }} · {{ r.reason }}</p>
          } @empty {
            <p>No reports made.</p>
          }
        </section>
      }
      @if (!own) {
        <label class="form-label" for="reason">Report this traveler</label
        ><textarea
          id="reason"
          class="form-control"
          maxlength="2000"
          [value]="reason()"
          (input)="reason.set($any($event.target).value)"
        ></textarea
        ><button
          class="btn btn-outline-danger mt-2"
          (click)="sendReport()"
          [disabled]="!reason().trim()"
        >
          Report
        </button>
        @if (reportSent()) {
          <p class="text-success mt-2">Report sent</p>
        }
      }
    }
  </main>`,
})
export class TravelerProfilePage {
  private readonly api = inject(FeedbackService);
  private readonly route = inject(ActivatedRoute);
  private readonly auth = inject(AuthService);
  readonly id =
    this.route.snapshot.paramMap.get('id') ?? this.auth.getCurrentUserSnapshot()?.id ?? '';
  readonly own = !this.route.snapshot.paramMap.has('id');
  readonly isAdmin = this.auth.getCurrentUserSnapshot()?.role === 'ADMIN';
  readonly stats = signal<TravelerStats | null>(null);
  readonly error = signal('');
  readonly reason = signal('');
  readonly reportSent = signal(false);
  constructor() {
    this.api.traveler(this.id).subscribe({
      next: (v) => this.stats.set(v),
      error: (e) => this.error.set(problemMessage(e, 'Unable to load profile.')),
    });
  }
  sendReport() {
    this.api.report('TRAVELER', this.id, this.reason()).subscribe({
      next: () => {
        this.reason.set('');
        this.reportSent.set(true);
      },
      error: (e) => this.error.set(problemMessage(e, 'Unable to submit report.')),
    });
  }
}

@Component({
  selector: 'app-manager-page',
  imports: [DecimalPipe],
  template: ` <main class="container py-4">
    <h1 class="h3">Manager page</h1>
    @if (error()) {
      <div class="alert alert-danger">{{ error() }}</div>
    }
    @if (stats(); as s) {
      <div class="card card-body mb-3">
        <p>Travels: {{ s.travelCount }} · Travelers: {{ s.travelerCount }}</p>
        <p>
          Average rating: {{ s.averageRating | number: '1.1-2' }} / 5 ({{ s.ratingCount }} ratings)
        </p>
        <p>Reports: {{ s.reportCount }}</p>
      </div>
    }
    <h2 class="h5">Ratings</h2>
    @for (f of feedback(); track f.id) {
      <p>{{ f.rating }} / 5 · {{ f.comment || 'No comment' }}</p>
    } @empty {
      <p>No ratings yet.</p>
    }
    <label class="form-label" for="report-manager">Report this manager</label
    ><textarea
      id="report-manager"
      class="form-control"
      maxlength="2000"
      [value]="reason()"
      (input)="reason.set($any($event.target).value)"
    ></textarea
    ><button
      class="btn btn-outline-danger mt-2"
      (click)="sendReport()"
      [disabled]="!reason().trim()"
    >
      Report manager
    </button>
    @if (reportSent()) {
      <p class="text-success mt-2">Report sent</p>
    }
  </main>`,
})
export class ManagerPage {
  private readonly api = inject(FeedbackService);
  private readonly route = inject(ActivatedRoute);
  readonly id = this.route.snapshot.paramMap.get('id')!;
  readonly stats = signal<ManagerStats | null>(null);
  readonly feedback = signal<import('../../core/feedback/feedback.service').Feedback[]>([]);
  readonly error = signal('');
  readonly reason = signal('');
  readonly reportSent = signal(false);
  constructor() {
    this.api.manager(this.id).subscribe({
      next: (v) => this.stats.set(v),
      error: (e) => this.error.set(problemMessage(e, 'Unable to load manager page.')),
    });
    this.api.feedback({ managerId: this.id }).subscribe({
      next: (v) => this.feedback.set(v.content),
      error: (e) => this.error.set(problemMessage(e, 'Unable to load ratings.')),
    });
  }
  sendReport() {
    this.api.report('MANAGER', this.id, this.reason()).subscribe({
      next: () => {
        this.reason.set('');
        this.reportSent.set(true);
      },
      error: (e) => this.error.set(problemMessage(e, 'Unable to submit report.')),
    });
  }
}

@Component({
  selector: 'app-feedback-list',
  template: `<main class="container py-4">
    <h1 class="h3">Feedback</h1>
    @if (error()) {
      <div class="alert alert-danger">{{ error() }}</div>
    }
    @for (f of items(); track f.id) {
      <article class="card card-body mb-2">
        <strong
          >{{ f.travelTitle || 'Travel' }} · {{ f.userName || 'Deleted user' }} · {{ f.rating }} /
          5</strong
        >
        <p class="mb-0">{{ f.comment || 'No comment' }}</p>
        <small>{{ f.createdAt }}</small>
      </article>
    } @empty {
      <p>No feedback yet.</p>
    }
    <nav class="d-flex align-items-center gap-2" aria-label="Feedback pages">
      <button
        class="btn btn-sm btn-outline-secondary"
        (click)="load(page() - 1)"
        [disabled]="page() < 1"
      >
        Previous
      </button>
      <span>Page {{ page() + 1 }} of {{ totalPages() }}</span>
      <button
        class="btn btn-sm btn-outline-secondary"
        (click)="load(page() + 1)"
        [disabled]="page() + 1 >= totalPages()"
      >
        Next
      </button>
    </nav>
  </main>`,
})
export class FeedbackListPage {
  private readonly api = inject(FeedbackService);
  readonly items = signal<import('../../core/feedback/feedback.service').Feedback[]>([]);
  readonly error = signal('');
  readonly page = signal(0);
  readonly totalPages = signal(1);
  private readonly user = inject(AuthService).getCurrentUserSnapshot();
  constructor() {
    this.load(0);
  }
  load(page: number) {
    this.api
      .feedback(this.user?.role === 'ADMIN' ? { page } : { managerId: this.user?.id, page })
      .subscribe({
        next: (v) => {
          this.items.set(v.content);
          this.page.set(v.page);
          this.totalPages.set(Math.max(1, v.totalPages));
        },
        error: (e) => this.error.set(problemMessage(e, 'Unable to load feedback.')),
      });
  }
}

@Component({
  selector: 'app-reports-list',
  template: `<main class="container py-4">
    <h1 class="h3">Reports</h1>
    @if (error()) {
      <div class="alert alert-danger">{{ error() }}</div>
    }
    @for (r of items(); track r.id) {
      <article class="card card-body mb-2">
        <strong
          >{{ r.targetType }} · {{ r.targetName || r.travelTitle || 'Deleted target' }}</strong
        >
        <p class="small">By {{ r.reporterName || 'Deleted user' }}</p>
        <p class="mb-1">{{ r.reason }}</p>
        <small>Reported {{ r.createdAt }}</small>
      </article>
    } @empty {
      <p>No reports yet.</p>
    }
    <nav class="d-flex align-items-center gap-2" aria-label="Report pages">
      <button
        class="btn btn-sm btn-outline-secondary"
        (click)="load(page() - 1)"
        [disabled]="page() < 1"
      >
        Previous
      </button>
      <span>Page {{ page() + 1 }} of {{ totalPages() }}</span>
      <button
        class="btn btn-sm btn-outline-secondary"
        (click)="load(page() + 1)"
        [disabled]="page() + 1 >= totalPages()"
      >
        Next
      </button>
    </nav>
  </main>`,
})
export class ReportsPage {
  private readonly api = inject(FeedbackService);
  readonly items = signal<Report[]>([]);
  readonly error = signal('');
  readonly page = signal(0);
  readonly totalPages = signal(1);
  constructor() {
    this.load(0);
  }
  load(page: number) {
    this.api.reports(page).subscribe({
      next: (v) => {
        this.items.set(v.content);
        this.page.set(v.page);
        this.totalPages.set(Math.max(1, v.totalPages));
      },
      error: (e) => this.error.set(problemMessage(e, 'Unable to load reports.')),
    });
  }
}
