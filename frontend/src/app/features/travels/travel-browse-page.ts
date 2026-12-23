import { CommonModule } from '@angular/common';
import { Component, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';

import { problemMessage } from '../../core/http/problem-message';
import { Travel, TravelPage } from '../../core/travels/travel.models';
import { TravelsService } from '../../core/travels/travels.service';

const PAGE_SIZE = 12;

@Component({
  selector: 'app-travel-browse-page',
  imports: [CommonModule, RouterLink],
  styleUrl: './travel-browse-page.scss',
  templateUrl: './travel-browse-page.html',
})
export class TravelBrowsePage {
  private readonly travelsService = inject(TravelsService);

  readonly travels = signal<Travel[]>([]);
  readonly page = signal(0);
  readonly totalPages = signal(0);
  readonly loading = signal(false);
  readonly errorMessage = signal('');

  constructor() {
    this.load();
  }

  load(page = this.page()): void {
    this.loading.set(true);
    this.errorMessage.set('');

    this.travelsService.upcoming(page, PAGE_SIZE).subscribe({
      next: (result: TravelPage) => {
        this.travels.set(result.content);
        this.page.set(result.page);
        this.totalPages.set(result.totalPages);
        this.loading.set(false);
      },
      error: (error: unknown) => {
        this.errorMessage.set(problemMessage(error, 'Unable to load travels.'));
        this.loading.set(false);
      },
    });
  }

  previousPage(): void {
    if (this.page() > 0) {
      this.load(this.page() - 1);
    }
  }

  nextPage(): void {
    if (this.page() + 1 < this.totalPages()) {
      this.load(this.page() + 1);
    }
  }

  destinationNames(travel: Travel): string {
    return travel.destinations.map((destination) => destination.name).join(', ');
  }
}
