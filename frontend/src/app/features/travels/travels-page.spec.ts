import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Subject, of } from 'rxjs';

import { Travel } from '../../core/travels/travel.models';
import { TravelsService } from '../../core/travels/travels.service';
import { UserPage } from '../../core/users/user.models';
import { UsersService } from '../../core/users/users.service';
import { TravelsPage } from './travels-page';

describe('TravelsPage', () => {
  let fixture: ComponentFixture<TravelsPage>;
  let travelsResponse$: Subject<Travel[]>;
  let managersResponse$: Subject<UserPage>;

  const travel: Travel = {
    id: 'travel-1',
    title: 'Morocco Tour',
    description: 'Marrakech and Sahara',
    startDate: '2027-01-10',
    endDate: '2027-01-15',
    durationDays: 6,
    capacity: 20,
    managerId: 'manager-1',
    version: 0,
    destinations: [{ id: 'destination-1', name: 'Marrakech' }],
    activities: [{ id: 'activity-1', type: 'CULTURAL', name: 'Medina' }],
    accommodations: [{ id: 'accommodation-1', type: 'HOTEL', name: 'Riad' }],
    transports: [{ id: 'transport-1', type: 'BUS', name: 'Minibus' }],
  };

  beforeEach(async () => {
    travelsResponse$ = new Subject<Travel[]>();
    managersResponse$ = new Subject<UserPage>();

    await TestBed.configureTestingModule({
      imports: [TravelsPage],
      providers: [
        {
          provide: TravelsService,
          useValue: {
            listAll: () => travelsResponse$.asObservable(),
            create: () => of(travel),
            update: () => of(travel),
            delete: () => of(undefined),
          },
        },
        {
          provide: UsersService,
          useValue: {
            list: () => managersResponse$.asObservable(),
          },
        },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(TravelsPage);
  });

  it('should render travels and details', () => {
    fixture.detectChanges();
    travelsResponse$.next([travel]);
    managersResponse$.next({
      content: [],
      page: 0,
      size: 100,
      totalElements: 0,
      totalPages: 0,
    });
    fixture.detectChanges();

    const page = fixture.componentInstance;
    page.select(travel);
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('Morocco Tour');
    expect(fixture.nativeElement.textContent).toContain('Marrakech');
  });

  it('should render an empty state', () => {
    fixture.detectChanges();
    travelsResponse$.next([]);
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('No travels found.');
  });

  it('should open the create form', () => {
    fixture.detectChanges();
    travelsResponse$.next([]);
    managersResponse$.next({
      content: [],
      page: 0,
      size: 100,
      totalElements: 0,
      totalPages: 0,
    });

    const page = fixture.componentInstance;
    page.openCreate();
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('Create travel');
  });

  it('should open edit and delete confirmations', () => {
    fixture.detectChanges();
    travelsResponse$.next([travel]);
    managersResponse$.next({
      content: [],
      page: 0,
      size: 100,
      totalElements: 0,
      totalPages: 0,
    });
    const page = fixture.componentInstance;

    page.openEdit(travel);
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Edit travel');

    page.closeEdit();
    page.openDelete(travel);
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Confirm deletion');
  });
});
