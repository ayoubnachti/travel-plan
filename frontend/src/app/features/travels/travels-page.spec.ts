import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { Subject } from 'rxjs';

import { Travel } from '../../core/travels/travel.models';
import { TravelsService } from '../../core/travels/travels.service';
import { UserPage } from '../../core/users/user.models';
import { UsersService } from '../../core/users/users.service';
import { TravelsPage } from './travels-page';

describe('TravelsPage', () => {
  let fixture: ComponentFixture<TravelsPage>;
  let travelsResponse$: Subject<Travel[]>;
  let managersResponse$: Subject<UserPage>;
  let createResponse$: Subject<Travel>;
  let updateResponse$: Subject<Travel>;
  let deleteResponse$: Subject<void>;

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
    createResponse$ = new Subject<Travel>();
    updateResponse$ = new Subject<Travel>();
    deleteResponse$ = new Subject<void>();

    await TestBed.configureTestingModule({
      imports: [TravelsPage],
      providers: [
        {
          provide: TravelsService,
          useValue: {
            listAll: () => travelsResponse$.asObservable(),
            create: () => createResponse$.asObservable(),
            update: () => updateResponse$.asObservable(),
            delete: () => deleteResponse$.asObservable(),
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

  it('should display travel loading failure and retry', () => {
    fixture.detectChanges();
    travelsResponse$.error(
      new HttpErrorResponse({
        status: 503,
        error: { detail: 'Travel service unavailable.' },
      }),
    );
    fixture.detectChanges();

    expect(fixture.componentInstance.errorMessage()).toBe('Travel service unavailable.');
  });

  it('should display manager loading failure', () => {
    fixture.detectChanges();
    managersResponse$.error(
      new HttpErrorResponse({
        status: 503,
        error: { detail: 'User service unavailable.' },
      }),
    );
    fixture.detectChanges();

    expect(fixture.componentInstance.managersErrorMessage()).toBe('User service unavailable.');
  });

  it('should reject an end date before the start date', () => {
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
    page.openCreate();
    page.createForm.patchValue({
      title: 'Invalid Tour',
      description: '',
      startDate: '2027-06-10',
      endDate: '2027-06-01',
      capacity: 10,
      managerId: 'manager-1',
    });
    page.createForm.controls.destinations.at(0).setValue({ name: 'Marrakech' });

    page.create();

    expect(page.createErrorMessage()).toBe('End date must be on or after start date.');
  });

  it('should create a travel and reload the list', () => {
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
    page.createForm.patchValue({
      title: 'Morocco Tour',
      description: 'Marrakech and Sahara',
      startDate: '2027-01-10',
      endDate: '2027-01-15',
      capacity: 20,
      managerId: 'manager-1',
    });
    page.createForm.controls.destinations.at(0).setValue({ name: 'Marrakech' });
    page.addNamed('create', 'activities');
    page.createForm.controls.activities.at(0).setValue({ type: 'CULTURAL', name: 'Medina' });
    page.addNamed('create', 'accommodations');
    page.createForm.controls.accommodations.at(0).setValue({ type: 'HOTEL', name: 'Riad' });
    page.addNamed('create', 'transports');
    page.createForm.controls.transports.at(0).setValue({ type: 'BUS', name: 'Minibus' });

    page.create();
    createResponse$.next(travel);
    createResponse$.complete();

    expect(page.showCreateForm()).toBe(false);
  });

  it('should display travel create failure', () => {
    fixture.detectChanges();
    const page = fixture.componentInstance;
    page.openCreate();
    page.createForm.patchValue({
      title: 'Morocco Tour',
      description: '',
      startDate: '2027-01-10',
      endDate: '2027-01-15',
      capacity: 20,
      managerId: 'manager-1',
    });
    page.createForm.controls.destinations.at(0).setValue({ name: 'Marrakech' });

    page.create();
    createResponse$.error(
      new HttpErrorResponse({
        status: 409,
        error: { detail: 'Travel data conflicts with an existing record.' },
      }),
    );

    expect(page.createErrorMessage()).toContain('conflicts');
  });

  it('should update a travel with its version', () => {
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
    page.editForm.patchValue({
      title: 'Updated Morocco Tour',
      endDate: '2027-01-16',
    });

    page.update();
    updateResponse$.next({ ...travel, title: 'Updated Morocco Tour', version: 1 });

    expect(page.editingTravel()).toBeNull();
  });

  it('should display optimistic-locking update conflict', () => {
    fixture.detectChanges();
    const page = fixture.componentInstance;
    page.openEdit(travel);

    page.update();
    updateResponse$.error(
      new HttpErrorResponse({
        status: 409,
        error: { detail: 'This travel was changed by another request.' },
      }),
    );

    expect(page.updateErrorMessage()).toContain('another request');
  });

  it('should delete a travel after confirmation', () => {
    fixture.detectChanges();
    const page = fixture.componentInstance;
    page.selectedTravel.set(travel);
    page.openDelete(travel);

    page.delete();
    deleteResponse$.next();
    deleteResponse$.complete();

    expect(page.deletingTravel()).toBeNull();
    expect(page.selectedTravel()).toBeNull();
  });

  it('should display delete failure', () => {
    fixture.detectChanges();
    const page = fixture.componentInstance;
    page.openDelete(travel);

    page.delete();
    deleteResponse$.error(
      new HttpErrorResponse({
        status: 503,
        error: { detail: 'Travel service unavailable.' },
      }),
    );

    expect(page.deleteErrorMessage()).toBe('Travel service unavailable.');
  });

  it('should manage child entities', () => {
    fixture.detectChanges();
    const page = fixture.componentInstance;
    page.openCreate();

    page.addDestination('create');
    page.removeDestination('create', 1);
    page.addNamed('create', 'activities');
    page.removeNamed('create', 'activities', 0);
    page.addNamed('create', 'accommodations');
    page.removeNamed('create', 'accommodations', 0);
    page.addNamed('create', 'transports');
    page.removeNamed('create', 'transports', 0);

    expect(page.createForm.controls.destinations.length).toBe(1);
  });
});
