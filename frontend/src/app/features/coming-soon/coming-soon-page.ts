import { Component, inject } from '@angular/core';
import { ActivatedRoute } from '@angular/router';

@Component({
  selector: 'app-coming-soon-page',
  template: `
    <h1 class="h3">{{ title }}</h1>
    <p>Coming soon</p>
  `,
})
export class ComingSoonPage {
  readonly title = inject(ActivatedRoute).snapshot.data['title'] as string;
}
