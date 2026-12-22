import { TestBed } from '@angular/core/testing';
import { ActivatedRoute } from '@angular/router';

import { ComingSoonPage } from './coming-soon-page';

describe('ComingSoonPage', () => {
  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [ComingSoonPage],
      providers: [
        {
          provide: ActivatedRoute,
          useValue: { snapshot: { data: { title: 'Manage travels' } } },
        },
      ],
    }).compileComponents();
  });

  it('should show the configured page title and Coming soon message', () => {
    const fixture = TestBed.createComponent(ComingSoonPage);
    fixture.detectChanges();

    expect((fixture.nativeElement as HTMLElement).textContent).toContain('Manage travels');
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('Coming soon');
  });
});
