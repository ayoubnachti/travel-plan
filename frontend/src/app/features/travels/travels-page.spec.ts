import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { Subject } from 'rxjs';
import type { Mock } from 'vitest';

import { Travel } from '../../core/travels/travel.models';
import { TravelsService } from '../../core/travels/travels.service';
import { User } from '../../core/users/user.models';
import { UsersService } from '../../core/users/users.service';
import { TravelsPage } from './travels-page';

describe('TravelsPage', () => {
  let fixture: ComponentFixture<TravelsPage>;
  let travelsResponse$: Subject<Travel[]>;
  let managersResponse$: Subject<User[]>;
  let createResponse$: Subject<Travel>;
  let updateResponse$: Subject<Travel>;
  let deleteResponse$: Subject<void>;
  let getResponse$: Subject<Travel>;
  let travelsServiceMock: {
    listAll: Mock<TravelsService['listAll']>;
    get: Mock<TravelsService['get']>;
    create: Mock<TravelsService['create']>;
    update: Mock<TravelsService['update']>;
    delete: Mock<TravelsService['delete']>;
  };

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
    managersResponse$ = new Subject<User[]>();
    createResponse$ = new Subject<Travel>();
    updateResponse$ = new Subject<Travel>();
    deleteResponse$ = new Subject<void>();
    getResponse$ = new Subject<Travel>();
    travelsServiceMock = {
      listAll: vi.fn<TravelsService['listAll']>(() => travelsResponse$.asObservable()),
      get: vi.fn<TravelsService['get']>(() => getResponse$.asObservable()),
      create: vi.fn<TravelsService['create']>(() => createResponse$.asObservable()),
      update: vi.fn<TravelsService['update']>(() => updateResponse$.asObservable()),
      delete: vi.fn<TravelsService['delete']>(() => deleteResponse$.asObservable()),
    };

    await TestBed.configureTestingModule({
      imports: [TravelsPage],
      providers: [
        {
          provide: TravelsService,
          useValue: travelsServiceMock,
        },
        {
          provide: UsersService,
          useValue: {
            listTravelManagers: () => managersResponse$.asObservable(),
          },
        },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(TravelsPage);
  });

  it('should render travels and details', () => {
    fixture.detectChanges();
    travelsResponse$.next([travel]);
    managersResponse$.next([]);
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
    managersResponse$.next([]);

    const page = fixture.componentInstance;
    page.openCreate();
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('Create travel');
  });

  it('should open edit and delete confirmations', () => {
    fixture.detectChanges();
    travelsResponse$.next([travel]);
    managersResponse$.next([]);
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

  it('should reject an end date before the start date', () => {
    fixture.detectChanges();
    travelsResponse$.next([travel]);
    managersResponse$.next([]);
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
    managersResponse$.next([]);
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
    managersResponse$.next([]);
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

  // DOM helpers for the tests that drive the page through its template.
  const manager: User = {
    id: 'manager-1',
    username: 'manager',
    email: 'manager@example.com',
    fullName: 'Travel Manager',
    role: 'TRAVEL_MANAGER',
    createdAt: '2026-12-01T10:00:00Z',
    updatedAt: '2026-12-01T10:00:00Z',
  };

  const host = () => fixture.nativeElement as HTMLElement;

  const alertTexts = () =>
    Array.from(host().querySelectorAll('[role="alert"]')).map((alert) => alert.textContent?.trim());

  const button = (text: string, root: ParentNode = host()) => {
    const found = Array.from(root.querySelectorAll('button')).find(
      (candidate) => candidate.textContent?.trim() === text,
    );
    if (!found) {
      throw new Error(`No button "${text}"`);
    }
    return found;
  };

  const editTitle = () => host().querySelector<HTMLInputElement>('#edit-title');

  const renderList = () => {
    fixture.detectChanges();
    travelsResponse$.next([travel]);
    fixture.detectChanges();
    managersResponse$.next([manager]);
    fixture.detectChanges();
  };

  const typeInto = (field: HTMLInputElement | HTMLTextAreaElement | null, value: string) => {
    if (!field) {
      throw new Error('Field is not rendered');
    }
    field.value = value;
    field.dispatchEvent(new Event('input'));
  };

  const feedbackTexts = () =>
    Array.from(host().querySelectorAll('.invalid-feedback')).map((feedback) =>
      feedback.textContent?.trim(),
    );

  const submitForm = () => {
    const submit = host().querySelector<HTMLButtonElement>('form button[type="submit"]');
    if (!submit) {
      throw new Error('No form is open');
    }
    submit.click();
    fixture.detectChanges();
  };

  describe('form validation', () => {
    it('should show every create field error and send nothing', () => {
      renderList();
      button('Create travel').click();
      fixture.detectChanges();
      button('Add activities').click();
      fixture.detectChanges();
      typeInto(host().querySelector<HTMLInputElement>('#create-capacity'), '0');

      submitForm();

      expect(feedbackTexts()).toEqual([
        'Title is required (maximum 255 characters).',
        'Select a travel manager.',
        'Start date is required.',
        'End date is required.',
        'Capacity must be at least 1.',
        'Destination name is required (maximum 255 characters).',
        'Type is required (maximum 100 characters).',
        'Name is required (maximum 255 characters).',
      ]);
      expect(host().querySelector('#create-title')?.classList).toContain('is-invalid');
      expect(travelsServiceMock.create).not.toHaveBeenCalled();
    });

    it('should refuse whitespace-only text and a description over 5000 characters', () => {
      renderList();
      button('Create travel').click();
      fixture.detectChanges();
      typeInto(host().querySelector<HTMLInputElement>('#create-title'), '   ');
      typeInto(host().querySelector<HTMLTextAreaElement>('#create-description'), 'x'.repeat(5001));
      typeInto(host().querySelector<HTMLInputElement>('[placeholder="Destination name"]'), ' ');

      submitForm();

      expect(feedbackTexts()).toContain('Title is required (maximum 255 characters).');
      expect(feedbackTexts()).toContain('Description must be at most 5000 characters.');
      expect(feedbackTexts()).toContain('Destination name is required (maximum 255 characters).');
      expect(travelsServiceMock.create).not.toHaveBeenCalled();
    });

    it('should show the edit errors on fields and child rows and send nothing', () => {
      renderList();
      button('Edit').click();
      fixture.detectChanges();
      typeInto(editTitle(), ' ');
      typeInto(host().querySelector<HTMLInputElement>('[placeholder="Type"]'), '');

      submitForm();

      expect(feedbackTexts()).toEqual([
        'Title is required (maximum 255 characters).',
        'Type is required (maximum 100 characters).',
      ]);
      expect(travelsServiceMock.update).not.toHaveBeenCalled();
    });

    it('should send the request once the errors are fixed', () => {
      renderList();
      button('Edit').click();
      fixture.detectChanges();
      typeInto(editTitle(), ' ');
      submitForm();

      typeInto(editTitle(), 'Fixed title');
      submitForm();

      expect(feedbackTexts()).toEqual([]);
      expect(travelsServiceMock.update).toHaveBeenCalledWith(
        'travel-1',
        expect.objectContaining({ title: 'Fixed title' }),
      );
    });
  });

  describe('travel managers', () => {
    // GatewayErrorHandler.UNAVAILABLE: the user service has no live replica.
    const unavailableDetail = 'The service is not available right now. Try again in a few seconds.';

    const managerSelect = (kind: 'create' | 'edit') => {
      const select = host().querySelector<HTMLSelectElement>(`#${kind}-manager`);
      if (!select) {
        throw new Error(`No ${kind} manager select`);
      }
      return select;
    };

    const detailText = () => host().querySelector('aside')?.textContent ?? '';

    it("should show the manager's name in the detail pane", () => {
      renderList();
      button('Morocco Tour').click();
      fixture.detectChanges();

      expect(detailText()).toContain('Travel Manager (manager)');
      expect(detailText()).not.toContain('manager-1');
    });

    it('should keep the form open, show the error with Retry, and load again', () => {
      fixture.detectChanges();
      travelsResponse$.next([travel]);
      managersResponse$.error(
        new HttpErrorResponse({ status: 503, error: { status: 503, detail: unavailableDetail } }),
      );
      button('Create travel').click();
      fixture.detectChanges();

      expect(alertTexts().some((text) => text?.startsWith(unavailableDetail))).toBe(true);
      expect(host().querySelector('#create-title')).not.toBeNull();

      managersResponse$ = new Subject<User[]>();
      button('Retry').click();
      fixture.detectChanges();

      expect(host().querySelector('output')?.textContent?.trim()).toBe(
        'Loading travel managers...',
      );

      managersResponse$.next([manager]);
      fixture.detectChanges();

      expect(alertTexts().some((text) => text?.startsWith(unavailableDetail))).toBe(false);
      expect(
        Array.from(managerSelect('create').options).map((option) => option.textContent?.trim()),
      ).toEqual(['Select a travel manager', 'Travel Manager (manager)']);
    });

    it("should keep the travel's manager selected and sent when it is not in the loaded list", () => {
      const otherTravel: Travel = { ...travel, managerId: 'manager-9' };
      fixture.detectChanges();
      travelsResponse$.next([otherTravel]);
      managersResponse$.next([manager]);
      fixture.detectChanges();

      button('Morocco Tour').click();
      button('Edit').click();
      fixture.detectChanges();

      const select = managerSelect('edit');
      expect(select.value).toBe('manager-9');
      expect(select.selectedOptions[0]?.textContent?.trim()).toBe('Current manager (manager-9)');
      expect(detailText()).toContain('manager-9');

      button('Save changes').click();

      expect(travelsServiceMock.update).toHaveBeenCalledWith(
        'travel-1',
        expect.objectContaining({ managerId: 'manager-9' }),
      );
    });
  });

  describe('when the travel changed or disappeared on the server', () => {
    // Texts from TravelService, TravelNotFoundException and GatewayErrorHandler.
    const conflictDetail =
      'Travel was modified by another request. Please reload it and try again.';
    const notFoundDetail = "Travel 'travel-1' was not found.";
    const unavailableDetail = 'The service is not available right now. Try again in a few seconds.';

    const problem = (status: number, detail: string) =>
      new HttpErrorResponse({ status, error: { type: 'about:blank', status, detail } });

    const editAndSave = (title: string) => {
      button('Edit').click();
      fixture.detectChanges();
      const input = editTitle();
      if (!input) {
        throw new Error('Edit form is not open');
      }
      input.value = title;
      input.dispatchEvent(new Event('input'));
      button('Save changes').click();
      fixture.detectChanges();
    };

    it('should show the 409 detail, reload, and send the current version on the next save', () => {
      renderList();
      editAndSave('My edit');
      expect(travelsServiceMock.update).toHaveBeenCalledWith(
        'travel-1',
        expect.objectContaining({ title: 'My edit', version: 0 }),
      );

      updateResponse$.error(problem(409, conflictDetail));
      fixture.detectChanges();

      expect(alertTexts()).toContain(conflictDetail);
      expect(travelsServiceMock.listAll).toHaveBeenCalledTimes(2);
      expect(travelsServiceMock.get).toHaveBeenCalledWith('travel-1');

      const current: Travel = { ...travel, title: 'Changed elsewhere', version: 4 };
      travelsResponse$.next([current]);
      getResponse$.next(current);
      fixture.detectChanges();

      expect(editTitle()?.value).toBe('Changed elsewhere');
      expect(alertTexts()).toContain(conflictDetail);

      const secondUpdate$ = new Subject<Travel>();
      travelsServiceMock.update.mockReturnValueOnce(secondUpdate$.asObservable());
      button('Save changes').click();
      fixture.detectChanges();

      expect(travelsServiceMock.update).toHaveBeenLastCalledWith(
        'travel-1',
        expect.objectContaining({ title: 'Changed elsewhere', version: 4 }),
      );

      secondUpdate$.next({ ...current, version: 5 });
      fixture.detectChanges();

      expect(editTitle()).toBeNull();
    });

    it('should not reopen the form when the admin cancelled before the reload arrived', () => {
      renderList();
      editAndSave('My edit');
      updateResponse$.error(problem(409, conflictDetail));
      fixture.detectChanges();

      button('Cancel').click();
      getResponse$.next({ ...travel, version: 4 });
      fixture.detectChanges();

      expect(editTitle()).toBeNull();
    });

    it('should close the form when the travel is gone by the time it is reloaded', () => {
      renderList();
      editAndSave('My edit');
      updateResponse$.error(problem(409, conflictDetail));
      fixture.detectChanges();

      getResponse$.error(problem(404, notFoundDetail));
      fixture.detectChanges();

      expect(editTitle()).toBeNull();
      expect(alertTexts()).toContain(notFoundDetail);
      expect(travelsServiceMock.listAll).toHaveBeenCalledTimes(3);
    });

    it('should keep the 409 detail and add the reason when the reload fails', () => {
      renderList();
      editAndSave('My edit');
      updateResponse$.error(problem(409, conflictDetail));
      fixture.detectChanges();

      getResponse$.error(problem(503, unavailableDetail));
      fixture.detectChanges();

      expect(alertTexts()).toContain(`${conflictDetail} ${unavailableDetail}`);
      expect(editTitle()).not.toBeNull();
    });

    it('should close the form, clear the details and reload on 404 when saving', () => {
      renderList();
      button('Morocco Tour').click();
      fixture.detectChanges();
      editAndSave('My edit');

      updateResponse$.error(problem(404, notFoundDetail));
      fixture.detectChanges();

      expect(editTitle()).toBeNull();
      expect(alertTexts()).toContain(notFoundDetail);
      expect(host().textContent).toContain('Select a travel to view details.');
      expect(travelsServiceMock.listAll).toHaveBeenCalledTimes(2);
      expect(travelsServiceMock.get).not.toHaveBeenCalled();
    });

    it('should close the confirmation and reload on 404 when deleting', () => {
      renderList();
      button('Delete').click();
      fixture.detectChanges();
      const confirmation = host().querySelector('.alert-warning');
      if (!confirmation) {
        throw new Error('Delete confirmation is not open');
      }
      button('Delete', confirmation).click();
      expect(travelsServiceMock.delete).toHaveBeenCalledWith('travel-1');

      deleteResponse$.error(problem(404, notFoundDetail));
      fixture.detectChanges();

      expect(host().textContent).not.toContain('Confirm deletion');
      expect(alertTexts()).toContain(notFoundDetail);
      expect(travelsServiceMock.listAll).toHaveBeenCalledTimes(2);

      button('Create travel').click();
      fixture.detectChanges();

      expect(alertTexts()).not.toContain(notFoundDetail);
    });
  });

  describe('detail pane duration', () => {
    const detailWithDuration = (durationDays: number | null) => {
      fixture.detectChanges();
      travelsResponse$.next([{ ...travel, durationDays }]);
      managersResponse$.next([manager]);
      fixture.detectChanges();
      button('Morocco Tour').click();
      fixture.detectChanges();
      return host().querySelector('aside')?.textContent ?? '';
    };

    it('should show the duration in days', () => {
      const detail = detailWithDuration(6);

      expect(detail).toContain('Duration');
      expect(detail).toContain('6 days');
    });

    it('should show no duration row when the travel has none', () => {
      const detail = detailWithDuration(null);

      expect(detail).not.toContain('Duration');
      expect(detail).not.toContain('days');
    });
  });

  describe('after a save or a delete', () => {
    const sahara: Travel = {
      ...travel,
      id: 'travel-2',
      title: 'Sahara Trek',
      destinations: [{ id: 'destination-2', name: 'Merzouga' }],
    };

    const renderTwoTravels = () => {
      fixture.detectChanges();
      travelsResponse$.next([travel, sahara]);
      managersResponse$.next([manager]);
      fixture.detectChanges();
    };

    const rowButton = (title: string, text: string) => {
      const row = Array.from(host().querySelectorAll('tbody tr')).find((candidate) =>
        candidate.textContent?.includes(title),
      );
      if (!row) {
        throw new Error(`No row for ${title}`);
      }
      return button(text, row);
    };

    const confirmDelete = () => {
      const confirmation = host().querySelector('.alert-warning');
      if (!confirmation) {
        throw new Error('Delete confirmation is not open');
      }
      button('Delete', confirmation).click();
    };

    const detailTitle = () => host().querySelector('aside h2')?.textContent?.trim();

    it('should close the edit form when the travel being edited is deleted', () => {
      renderTwoTravels();
      rowButton('Morocco Tour', 'Edit').click();
      fixture.detectChanges();
      rowButton('Morocco Tour', 'Delete').click();
      fixture.detectChanges();
      confirmDelete();

      deleteResponse$.next();
      fixture.detectChanges();

      expect(editTitle()).toBeNull();
      expect(travelsServiceMock.delete).toHaveBeenCalledWith('travel-1');
    });

    it('should keep the edit form open when another travel is deleted', () => {
      renderTwoTravels();
      rowButton('Morocco Tour', 'Edit').click();
      fixture.detectChanges();
      rowButton('Sahara Trek', 'Delete').click();
      fixture.detectChanges();
      confirmDelete();

      deleteResponse$.next();
      fixture.detectChanges();

      expect(editTitle()?.value).toBe('Morocco Tour');
      expect(travelsServiceMock.delete).toHaveBeenCalledWith('travel-2');
    });

    it('should keep the selected travel when another one is saved', () => {
      renderTwoTravels();
      button('Sahara Trek').click();
      rowButton('Morocco Tour', 'Edit').click();
      fixture.detectChanges();
      button('Save changes').click();

      updateResponse$.next({ ...travel, title: 'Morocco Tour 2027', version: 1 });
      fixture.detectChanges();

      expect(detailTitle()).toBe('Sahara Trek');
      expect(host().querySelector('aside')?.textContent).toContain('Merzouga');
    });

    it('should show the saved data when the selected travel is the one saved', () => {
      renderTwoTravels();
      button('Morocco Tour').click();
      rowButton('Morocco Tour', 'Edit').click();
      fixture.detectChanges();
      button('Save changes').click();

      updateResponse$.next({ ...travel, title: 'Morocco Tour 2027', version: 1 });
      fixture.detectChanges();

      expect(detailTitle()).toBe('Morocco Tour 2027');
    });

    it('should say what else the delete removes', () => {
      renderTwoTravels();
      rowButton('Morocco Tour', 'Delete').click();
      fixture.detectChanges();

      const text = host().querySelector('.alert-warning p')?.textContent?.replaceAll(/\s+/g, ' ');
      expect(text?.trim()).toBe(
        'Delete Morocco Tour? Its destinations, activities, accommodations and transports are ' +
          'deleted with it, and its bookings are removed shortly after. This cannot be undone.',
      );
    });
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
