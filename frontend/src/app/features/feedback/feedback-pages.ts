import { DatePipe } from '@angular/common';
import { Component, inject, signal } from '@angular/core';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Observable } from 'rxjs';
import { AuthService } from '../../core/auth/auth.service';
import {
  Feedback,
  FeedbackService,
  ManagerStats,
  Page,
  Report,
  TravelerStats,
} from '../../core/feedback/feedback.service';
import { problemMessage } from '../../core/http/problem-message';
import { StarRating } from '../../shared/star-rating';
import { PageHeader } from '../../shared/page-header';
import { StatTile } from '../../shared/stat-tile';
import { PageNavigation } from './page-navigation';
import { ReportFormComponent } from './report-form';

/** A user id: a UUID, as the API checks it. */
const UUID_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** "Card", "PayPal" or "None yet"; any other value as the API sends it. */
export function paymentLabel(method: string | null | undefined): string {
  switch (method) {
    case 'CARD':
      return 'Card';
    case 'PAYPAL':
      return 'PayPal';
    case null:
    case undefined:
    case '':
      return 'None yet';
    default:
      return method;
  }
}

/** Shared look of the profile and manager pages: page head, tiles, lists, a quiet report form. */
const PROFILE_STYLES = `
  .profile-page {
    max-width: 960px;
    margin: 0 auto;
    padding-block: 0.5rem 1.5rem;
  }

  .page-head__title {
    margin-bottom: 1.5rem;
    font-size: clamp(1.75rem, 1.4rem + 1.5vw, 2.25rem);
    font-weight: 800;
  }

  .stat-grid {
    display: grid;
    grid-template-columns: repeat(auto-fit, minmax(min(100%, 11rem), 1fr));
    gap: 0.75rem;
    margin-bottom: 2rem;
  }

  .profile-block {
    margin-bottom: 2rem;
  }

  .profile-block__title {
    margin-bottom: 0.75rem;
    font-size: 1.125rem;
    font-weight: 700;
  }

  .profile-item {
    margin-bottom: 0.5rem;
    padding: 0.875rem 1rem;
    border: 1px solid var(--bs-border-color);
    border-radius: var(--bs-border-radius);
    background: var(--bs-white);
    overflow-wrap: anywhere;
  }

  .profile-item__head {
    margin: 0;
    font-weight: 600;
  }

  /* Inline, so a long comment flows on after the stars instead of dropping to its own line. */
  .profile-item__head app-star-rating {
    vertical-align: -0.15em;
    margin-right: 0.125rem;
  }

  .profile-item__comment {
    font-weight: 400;
  }

  .profile-item__meta {
    margin: 0.25rem 0 0;
    font-size: 0.8125rem;
    color: var(--bs-secondary-color);
    font-variant-numeric: tabular-nums;
  }

  .profile-report {
    padding-top: 1rem;
    border-top: 1px solid var(--bs-border-color);
    font-size: 0.875rem;
    color: var(--bs-secondary-color);
  }
`;

@Component({
  selector: 'app-traveler-profile',
  imports: [DatePipe, ReportFormComponent, RouterLink, StarRating, StatTile],
  styles: PROFILE_STYLES,
  template: `<section class="profile-page">
    <h1 class="page-head__title">{{ own ? 'My profile' : 'Traveler profile' }}</h1>
    @if (error()) {
      <div class="alert alert-danger">{{ error() }}</div>
    }
    @if (stats(); as s) {
      <div class="stat-grid">
        <app-stat-tile label="Past trips">{{ s.pastTrips.length }}</app-stat-tile>
        <app-stat-tile label="Cancellations">{{ s.cancellations }}</app-stat-tile>
        <app-stat-tile label="Feedback given">{{ s.feedback.length }}</app-stat-tile>
        <app-stat-tile label="Preferred payment">{{
          paymentLabel(s.preferredPaymentMethod)
        }}</app-stat-tile>
      </div>

      <section class="profile-block" aria-labelledby="trip-history-heading">
        <h2 id="trip-history-heading" class="profile-block__title">Trip history</h2>
        @for (t of s.pastTrips; track t.travelId) {
          <article class="profile-item">
            <p class="profile-item__head">{{ t.title }}</p>
            <p class="profile-item__meta">
              <span class="text-nowrap">{{ t.startDate | date: 'mediumDate' }}</span> –
              <span class="text-nowrap">{{ t.endDate | date: 'mediumDate' }}</span>
            </p>
          </article>
        } @empty {
          <p class="text-secondary">No completed trips.</p>
        }
      </section>

      <section class="profile-block" aria-labelledby="feedback-given-heading">
        <h2 id="feedback-given-heading" class="profile-block__title">Feedback given</h2>
        @for (f of s.feedback; track f.id) {
          <article class="profile-item">
            <p class="profile-item__head">
              <app-star-rating [rating]="f.rating" /> ·
              <span class="profile-item__comment">{{ f.comment || 'No comment' }}</span>
            </p>
            <p class="profile-item__meta">
              @if (f.travelTitle) {
                {{ f.travelTitle }} ·
              }
              {{ f.createdAt | date: 'mediumDate' }}
            </p>
          </article>
        } @empty {
          <p class="text-secondary">No feedback yet.</p>
        }
      </section>

      @if (own || isAdmin) {
        <section class="profile-block" aria-labelledby="reports-made-heading">
          <h2 id="reports-made-heading" class="profile-block__title">Reports made</h2>
          @for (r of s.reports ?? []; track r.id) {
            <article class="profile-item">
              <p class="profile-item__head">
                {{ r.targetName || r.travelTitle || r.targetType }} · {{ r.reason }}
              </p>
              <p class="profile-item__meta">{{ r.createdAt | date: 'mediumDate' }}</p>
            </article>
          } @empty {
            <p class="text-secondary">No reports made.</p>
          }
        </section>
      }
      @if (!own) {
        <div class="profile-report">
          <app-report-form
            targetType="TRAVELER"
            [targetId]="id"
            label="Report this traveler"
            buttonLabel="Report"
            reasonId="traveler-report-reason"
          />
        </div>
      }
    }
    @if (own) {
      <section class="profile-block" aria-labelledby="delete-account-heading">
        <h2 id="delete-account-heading" class="profile-block__title">Delete my account</h2>
        @if (confirmingDelete()) {
          <div class="alert alert-warning confirm-panel" role="alert">
            <strong class="confirm-panel__title">Delete your account?</strong>
            <ul class="mb-2 mt-1">
              <li>Your account and your login are deleted, and you are logged out.</li>
              <li>Your upcoming trips are cancelled <strong>without a refund</strong>.</li>
              <li>
                Your past trips, ratings and reports stay, without your name: they become anonymous.
              </li>
            </ul>
            <p class="mb-2">This cannot be undone.</p>
            @if (deleteError()) {
              <div class="alert alert-danger mb-3" role="alert">{{ deleteError() }}</div>
            }
            <div class="confirm-panel__actions">
              <button
                class="btn btn-sm btn-outline-secondary"
                type="button"
                [disabled]="deleting()"
                (click)="cancelDelete()"
              >
                Cancel
              </button>
              <button
                class="btn btn-sm btn-danger"
                type="button"
                [disabled]="deleting()"
                (click)="deleteAccount()"
              >
                {{ deleting() ? 'Deleting…' : 'Delete my account' }}
              </button>
            </div>
          </div>
        } @else {
          <p class="text-secondary">
            What we keep and what we delete is in the
            <a routerLink="/privacy">privacy notice</a>.
          </p>
          <button class="btn btn-outline-danger" type="button" (click)="confirmingDelete.set(true)">
            Delete my account
          </button>
        }
      </section>
    }
  </section>`,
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
  readonly paymentLabel = paymentLabel;
  private readonly router = inject(Router);
  readonly confirmingDelete = signal(false);
  readonly deleting = signal(false);
  readonly deleteError = signal('');
  constructor() {
    this.api.traveler(this.id).subscribe({
      next: (v) => this.stats.set(v),
      error: (e) => this.error.set(problemMessage(e, 'Unable to load profile.')),
    });
  }

  cancelDelete(): void {
    this.confirmingDelete.set(false);
    this.deleteError.set('');
  }

  /** TP-110: 204 → logged out (AuthService clears the session), then the home page. */
  deleteAccount(): void {
    this.deleting.set(true);
    this.deleteError.set('');
    this.auth.deleteAccount().subscribe({
      next: () => void this.router.navigateByUrl('/'),
      error: (e) => {
        this.deleting.set(false);
        this.deleteError.set(problemMessage(e, 'Your account could not be deleted.'));
      },
    });
  }
}

@Component({
  selector: 'app-manager-page',
  imports: [DatePipe, ReportFormComponent, StarRating, StatTile],
  styles: PROFILE_STYLES,
  template: `<section class="profile-page">
    <h1 class="page-head__title">Manager page</h1>
    @if (error()) {
      <div class="alert alert-danger">{{ error() }}</div>
    }
    @if (stats(); as s) {
      <div class="stat-grid">
        <app-stat-tile label="Travels">{{ s.travelCount }}</app-stat-tile>
        <app-stat-tile label="Travelers">{{ s.travelerCount }}</app-stat-tile>
        <app-stat-tile label="Average rating" [hint]="ratingCountText(s.ratingCount)">
          @if (s.ratingCount > 0) {
            <app-star-rating [rating]="s.averageRating" />
          } @else {
            No ratings yet
          }
        </app-stat-tile>
        <app-stat-tile label="Reports">{{ s.reportCount }}</app-stat-tile>
      </div>
    }
    @if (validId) {
      <section class="profile-block" aria-labelledby="manager-ratings-heading">
        <h2 id="manager-ratings-heading" class="profile-block__title">Ratings</h2>
        @for (f of feedback(); track f.id) {
          <article class="profile-item">
            <p class="profile-item__head">
              <app-star-rating [rating]="f.rating" /> ·
              <span class="profile-item__comment">{{ f.comment || 'No comment' }}</span>
            </p>
            <p class="profile-item__meta">
              @if (f.travelTitle) {
                {{ f.travelTitle }} ·
              }
              {{ f.createdAt | date: 'mediumDate' }}
            </p>
          </article>
        } @empty {
          <p class="text-secondary">No ratings yet.</p>
        }
      </section>
      <div class="profile-report">
        <app-report-form
          targetType="MANAGER"
          [targetId]="id"
          label="Report this manager"
          buttonLabel="Report manager"
          reasonId="manager-report-reason"
        />
      </div>
    }
  </section>`,
})
export class ManagerPage {
  private readonly api = inject(FeedbackService);
  private readonly route = inject(ActivatedRoute);
  readonly id = this.route.snapshot.paramMap.get('id')!;
  /** Not a user id (e.g. a typed /managers/abc): no API call, so no answer of another route. */
  readonly validId = UUID_PATTERN.test(this.id);
  readonly stats = signal<ManagerStats | null>(null);
  readonly feedback = signal<Feedback[]>([]);
  readonly error = signal('');
  constructor() {
    if (!this.validId) {
      this.error.set('Manager not found.');
      return;
    }
    this.api.manager(this.id).subscribe({
      next: (v) => this.stats.set(v),
      error: (e) => this.error.set(problemMessage(e, 'Unable to load manager page.')),
    });
    this.api.feedback({ managerId: this.id }).subscribe({
      next: (v) => this.feedback.set(v.content),
      error: (e) => this.error.set(problemMessage(e, 'Unable to load ratings.')),
    });
  }

  ratingCountText(count: number): string {
    return count === 1 ? '1 rating' : `${count} ratings`;
  }
}

abstract class PagedList<T> {
  readonly items = signal<T[]>([]);
  readonly error = signal('');
  readonly page = signal(0);
  readonly totalPages = signal(1);

  protected loadPage(request: Observable<Page<T>>, fallback: string): void {
    request.subscribe({
      next: (result) => {
        this.items.set(result.content);
        this.page.set(result.page);
        this.totalPages.set(Math.max(1, result.totalPages));
      },
      error: (error: unknown) => this.error.set(problemMessage(error, fallback)),
    });
  }
}

/** Feedback and Reports lists (back office): one readable entry per item, pages under the list. */
const LIST_STYLES = `
  .list-page {
    max-width: 960px;
    margin: 0 auto;
    padding-block: 0.5rem 1.5rem;
  }

  .entry-list {
    margin: 0 0 1rem;
    padding: 0;
    list-style: none;
    border: 1px solid var(--bs-border-color);
    border-radius: var(--bs-border-radius-lg);
    background: var(--bs-white);
  }

  .entry {
    padding: 1rem 1.25rem;
    overflow-wrap: anywhere;
  }

  .entry + .entry {
    border-top: 1px solid var(--bs-border-color);
  }

  .entry__head {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    justify-content: space-between;
    gap: 0.25rem 1rem;
    margin-bottom: 0.375rem;
  }

  .entry__date {
    font-size: 0.8125rem;
    color: var(--bs-secondary-color);
    font-variant-numeric: tabular-nums;
    white-space: nowrap;
  }

  .entry__text {
    margin: 0 0 0.375rem;
    white-space: pre-line;
  }

  .entry__text--empty {
    font-style: italic;
    color: var(--bs-secondary-color);
  }

  .entry__meta {
    margin: 0;
    font-size: 0.8125rem;
    color: var(--bs-secondary-color);
  }

  .entry-empty {
    padding: 2rem 1.25rem;
    text-align: center;
    color: var(--bs-secondary-color);
  }
`;

// The shell already has the page's <main>: pages use <section>.
@Component({
  selector: 'app-feedback-list',
  imports: [DatePipe, PageHeader, PageNavigation, StarRating],
  styles: LIST_STYLES,
  template: `<section class="list-page">
    <app-page-header title="Feedback" lead="Ratings and comments travelers left on travels." />
    @if (error()) {
      <div class="alert alert-danger">{{ error() }}</div>
    }
    <ul class="entry-list" aria-label="Feedback">
      @for (f of items(); track f.id) {
        <li class="entry">
          <div class="entry__head">
            <app-star-rating [rating]="f.rating" />
            <span class="entry__date">{{ f.createdAt | date: 'mediumDate' }}</span>
          </div>
          <p class="entry__text" [class.entry__text--empty]="!f.comment">
            {{ f.comment || 'No comment' }}
          </p>
          <p class="entry__meta">
            {{ f.travelTitle || 'Travel' }} · {{ f.userName || 'Deleted user' }}
          </p>
        </li>
      } @empty {
        <li class="entry-empty">No feedback yet.</li>
      }
    </ul>
    <app-page-navigation [page]="page()" [totalPages]="totalPages()" (pageChange)="load($event)" />
  </section>`,
})
export class FeedbackListPage extends PagedList<Feedback> {
  private readonly api = inject(FeedbackService);
  private readonly user = inject(AuthService).getCurrentUserSnapshot();
  constructor() {
    super();
    this.load(0);
  }
  load(page: number) {
    const filters = this.user?.role === 'ADMIN' ? { page } : { managerId: this.user?.id, page };
    this.loadPage(this.api.feedback(filters), 'Unable to load feedback.');
  }
}

@Component({
  selector: 'app-reports-list',
  imports: [DatePipe, PageHeader, PageNavigation],
  styles: LIST_STYLES,
  template: `<section class="list-page">
    <app-page-header
      title="Reports"
      lead="What users reported about travels, managers and travelers."
    />
    @if (error()) {
      <div class="alert alert-danger">{{ error() }}</div>
    }
    <ul class="entry-list" aria-label="Reports">
      @for (r of items(); track r.id) {
        <li class="entry">
          <div class="entry__head">
            <strong
              >{{ r.targetType }} · {{ r.targetName || r.travelTitle || 'Deleted target' }}</strong
            >
            <span class="entry__date">Reported {{ r.createdAt | date: 'mediumDate' }}</span>
          </div>
          <p class="entry__text">{{ r.reason }}</p>
          <p class="entry__meta">By {{ r.reporterName || 'Deleted user' }}</p>
        </li>
      } @empty {
        <li class="entry-empty">No reports yet.</li>
      }
    </ul>
    <app-page-navigation [page]="page()" [totalPages]="totalPages()" (pageChange)="load($event)" />
  </section>`,
})
export class ReportsPage extends PagedList<Report> {
  private readonly api = inject(FeedbackService);
  constructor() {
    super();
    this.load(0);
  }
  load(page: number) {
    this.loadPage(this.api.reports(page), 'Unable to load reports.');
  }
}
