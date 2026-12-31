import { ComponentFixture, TestBed } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { Subject, of } from 'rxjs';
import type { Mock } from 'vitest';

import { AuthService } from '../../core/auth/auth.service';
import { CurrentUser } from '../../core/auth/auth.models';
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
  let currentUser: CurrentUser;
  let travelsServiceMock: {
    listAll: Mock<TravelsService['listAll']>;
    listByManager: Mock<TravelsService['listByManager']>;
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
    price: 499.99,
    managerId: 'manager-1',
    version: 0,
    destinations: [{ id: 'destination-1', name: 'Marrakech' }],
    activities: [{ id: 'activity-1', type: 'CULTURAL', name: 'Medina' }],
    accommodations: [{ id: 'accommodation-1', type: 'HOTEL', name: 'Riad' }],
    transports: [{ id: 'transport-1', type: 'BUS', name: 'Minibus' }],
  };

  // GatewayErrorHandler.UNAVAILABLE: the service has no live replica.
  const unavailableDetail = 'The service is not available right now. Try again in a few seconds.';

  const problem = (status: number, detail: string) =>
    new HttpErrorResponse({ status, error: { type: 'about:blank', status, detail } });

  beforeEach(async () => {
    travelsResponse$ = new Subject<Travel[]>();
    managersResponse$ = new Subject<User[]>();
    createResponse$ = new Subject<Travel>();
    updateResponse$ = new Subject<Travel>();
    deleteResponse$ = new Subject<void>();
    getResponse$ = new Subject<Travel>();
    currentUser = { id: 'admin-1', username: 'admin', role: 'ADMIN' };
    travelsServiceMock = {
      listAll: vi.fn<TravelsService['listAll']>(() => travelsResponse$.asObservable()),
      listByManager: vi.fn<TravelsService['listByManager']>(() => travelsResponse$.asObservable()),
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
          provide: AuthService,
          useValue: { getCurrentUser: () => of(currentUser) },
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

  const field = <T extends Element>(selector: string, root: ParentNode = host()) => {
    const element = root.querySelector<T>(selector);
    if (!element) {
      throw new Error(`Nothing matches ${selector}`);
    }
    return element;
  };

  const choose = (selector: string, value: string) => {
    const select = field<HTMLSelectElement>(selector);
    select.value = value;
    select.dispatchEvent(new Event('change'));
  };

  const submitButton = () => field<HTMLButtonElement>('form button[type="submit"]');

  const detailItems = () =>
    Array.from(host().querySelectorAll('aside li')).map((item) => item.textContent?.trim());

  describe('list and detail', () => {
    it('should list the travels and show the selected one with its child entities', () => {
      renderList();

      expect(
        Array.from(host().querySelectorAll('tbody tr td'))
          .slice(0, 3)
          .map((cell) => cell.textContent?.trim()),
      ).toEqual(['Morocco Tour', 'Jan 10, 2027 – Jan 15, 2027', '20']);

      button('Morocco Tour').click();
      fixture.detectChanges();

      expect(detailItems()).toEqual([
        'Marrakech',
        'CULTURAL — Medina',
        'HOTEL — Riad',
        'BUS — Minibus',
      ]);
    });

    it('should render an empty state', () => {
      fixture.detectChanges();
      travelsResponse$.next([]);
      fixture.detectChanges();

      expect(host().textContent).toContain('No travels found.');
    });

    it('should show "None" for empty child lists', () => {
      fixture.detectChanges();
      travelsResponse$.next([{ ...travel, activities: [], accommodations: [], transports: [] }]);
      managersResponse$.next([manager]);
      fixture.detectChanges();
      button('Morocco Tour').click();
      fixture.detectChanges();

      expect(detailItems()).toEqual(['Marrakech', 'None', 'None', 'None']);
    });

    it('should show a failed load with Retry, and load again', () => {
      fixture.detectChanges();
      travelsResponse$.error(problem(503, unavailableDetail));
      fixture.detectChanges();

      expect(alertTexts()[0]).toContain(unavailableDetail);

      travelsResponse$ = new Subject<Travel[]>();
      button('Retry').click();
      travelsResponse$.next([travel]);
      fixture.detectChanges();

      expect(travelsServiceMock.listAll).toHaveBeenCalledTimes(2);
      expect(alertTexts()).toEqual([]);
      expect(host().querySelector('tbody')?.textContent).toContain('Morocco Tour');
    });
  });

  describe('table and layout (TP-129)', () => {
    afterEach(() => {
      vi.restoreAllMocks();
      delete (Element.prototype as Partial<Element>).scrollIntoView;
      delete (window as Partial<Window>).matchMedia;
    });

    it('should give the table explicit roles and label each data cell for the phone cards', () => {
      renderList();

      const table = field('table');
      expect(table.getAttribute('role')).toBe('table');
      expect(
        Array.from(table.querySelectorAll('thead, tbody')).map((group) =>
          group.getAttribute('role'),
        ),
      ).toEqual(['rowgroup', 'rowgroup']);
      expect(
        Array.from(table.querySelectorAll('th')).every(
          (header) => header.getAttribute('role') === 'columnheader',
        ),
      ).toBe(true);
      const cells = Array.from(table.querySelectorAll('tbody tr td'));
      expect(cells.map((cell) => cell.getAttribute('role'))).toEqual(Array(5).fill('cell'));
      expect(cells.map((cell) => cell.getAttribute('data-label'))).toEqual([
        null,
        'Dates',
        'Capacity',
        'Price',
        null,
      ]);
      expect(table.classList).toContain('data-table--stack');
    });

    it('should keep one full-width empty row when there are no travels', () => {
      fixture.detectChanges();
      travelsResponse$.next([]);
      fixture.detectChanges();

      const cell = field('tbody tr td');
      expect(cell.textContent?.trim()).toBe('No travels found.');
      expect(cell.getAttribute('colspan')).toBe('5');
      expect(cell.classList).toContain('cell-empty');
      expect(cell.getAttribute('role')).toBe('cell');
    });

    function stubLayout(stacked: boolean, reduceMotion: boolean) {
      const scrollIntoView = vi.fn();
      Element.prototype.scrollIntoView = scrollIntoView;
      window.matchMedia = ((query: string) => ({
        media: query,
        matches: reduceMotion,
      })) as unknown as typeof window.matchMedia;
      vi.spyOn(Element.prototype, 'getBoundingClientRect').mockImplementation(function (
        this: Element,
      ) {
        const isDetails = this.classList.contains('travels-details');
        // Stacked: the details start under the table. Side by side: both start at the top.
        const top = isDetails && stacked ? 600 : 0;
        return { top, bottom: isDetails ? top + 300 : 500 } as DOMRect;
      });
      return scrollIntoView;
    }

    async function selectTravel() {
      button('Morocco Tour').click();
      fixture.detectChanges();
      await fixture.whenStable();
    }

    it('should scroll to the details and focus their title when the layout is stacked', async () => {
      renderList();
      const scrollIntoView = stubLayout(true, false);

      await selectTravel();

      expect(scrollIntoView).toHaveBeenCalledWith({ behavior: 'smooth', block: 'start' });
      expect(document.activeElement?.id).toBe('travel-details-title');
    });

    it('should scroll without animation when reduced motion is asked for', async () => {
      renderList();
      const scrollIntoView = stubLayout(true, true);

      await selectTravel();

      expect(scrollIntoView).toHaveBeenCalledWith({ behavior: 'auto', block: 'start' });
    });

    it('should not scroll when the table and the details are side by side', async () => {
      renderList();
      const scrollIntoView = stubLayout(false, false);

      await selectTravel();

      expect(scrollIntoView).not.toHaveBeenCalled();
      expect(field('aside h2').textContent?.trim()).toBe('Morocco Tour');
    });
  });

  describe('create', () => {
    const openCreateForm = () => {
      button('Create travel').click();
      fixture.detectChanges();
    };

    const fillCreateForm = () => {
      openCreateForm();
      typeInto(field('#create-title'), 'Morocco Tour');
      choose('#create-manager', 'manager-1');
      typeInto(field('#create-description'), 'Marrakech and Sahara');
      typeInto(field('#create-start-date'), '2027-01-10');
      typeInto(field('#create-end-date'), '2027-01-15');
      typeInto(field('#create-capacity'), '20');
      typeInto(field('[placeholder="Destination name"]'), 'Marrakech');
      for (const label of ['Add activities', 'Add accommodations', 'Add transports']) {
        button(label).click();
        fixture.detectChanges();
      }
      const types = host().querySelectorAll<HTMLInputElement>('[placeholder="Type"]');
      const names = host().querySelectorAll<HTMLInputElement>('[placeholder="Name"]');
      ['CULTURAL', 'HOTEL', 'BUS'].forEach((value, index) => typeInto(types[index], value));
      ['Medina', 'Riad', 'Minibus'].forEach((value, index) => typeInto(names[index], value));
    };

    it('should open the create form', () => {
      renderList();

      expect(host().querySelector('form')).toBeNull();

      openCreateForm();

      const form = field('form');
      expect(field('section.card h2').textContent?.trim()).toBe('Create travel');
      expect(form.querySelector('#create-title')).not.toBeNull();
      expect(form.querySelectorAll('[placeholder="Destination name"]')).toHaveLength(1);
      expect(submitButton().textContent?.trim()).toBe('Create travel');
    });

    it('should send the travel with its child entities, then close and reload', () => {
      renderList();
      fillCreateForm();

      submitForm();

      expect(travelsServiceMock.create).toHaveBeenCalledWith({
        title: 'Morocco Tour',
        description: 'Marrakech and Sahara',
        startDate: '2027-01-10',
        endDate: '2027-01-15',
        capacity: 20,
        price: 0,
        managerId: 'manager-1',
        destinations: [{ name: 'Marrakech' }],
        activities: [{ type: 'CULTURAL', name: 'Medina' }],
        accommodations: [{ type: 'HOTEL', name: 'Riad' }],
        transports: [{ type: 'BUS', name: 'Minibus' }],
      });
      expect(submitButton().textContent?.trim()).toBe('Creating...');
      expect(submitButton().disabled).toBe(true);

      createResponse$.next(travel);
      fixture.detectChanges();

      expect(host().querySelector('#create-title')).toBeNull();
      expect(travelsServiceMock.listAll).toHaveBeenCalledTimes(2);
    });

    it('should show the server 409 on the form and keep it open', () => {
      // TravelService.requireTravelManager: the chosen user lost the role meanwhile.
      const notManagerDetail = "User 'manager-1' is not a TRAVEL_MANAGER.";
      renderList();
      fillCreateForm();
      submitForm();

      createResponse$.error(problem(409, notManagerDetail));
      fixture.detectChanges();

      expect(alertTexts()).toEqual([notManagerDetail]);
      expect(field<HTMLInputElement>('#create-title').value).toBe('Morocco Tour');
      expect(submitButton().disabled).toBe(false);
    });

    it('should refuse an end date before the start date and send nothing', () => {
      renderList();
      fillCreateForm();
      typeInto(field('#create-end-date'), '2027-01-05');

      submitForm();

      expect(alertTexts()).toEqual(['End date must be on or after start date.']);
      expect(travelsServiceMock.create).not.toHaveBeenCalled();
    });

    it('should close the form on Cancel without sending anything', () => {
      renderList();
      openCreateForm();

      button('Cancel').click();
      fixture.detectChanges();

      expect(host().querySelector('form')).toBeNull();
      expect(travelsServiceMock.create).not.toHaveBeenCalled();
    });

    it('should add and remove destination and child rows', () => {
      renderList();
      openCreateForm();
      const destinations = () =>
        Array.from(host().querySelectorAll<HTMLInputElement>('[placeholder="Destination name"]'));
      const removeIn = (input: HTMLInputElement) =>
        button('Remove', input.closest('.row') ?? host());

      expect(removeIn(destinations()[0]).disabled).toBe(true);

      button('Add destination').click();
      fixture.detectChanges();
      typeInto(destinations()[1], 'Fes');
      fixture.detectChanges();

      expect(destinations()).toHaveLength(2);
      expect(removeIn(destinations()[0]).disabled).toBe(false);

      removeIn(destinations()[0]).click();
      fixture.detectChanges();

      // The row left on screen is bound to the control left in the form (not the removed one).
      expect(destinations().map((input) => input.value)).toEqual(['Fes']);
      typeInto(destinations()[0], 'Fez');
      expect(fixture.componentInstance.createForm.controls.destinations.getRawValue()).toEqual([
        { name: 'Fez' },
      ]);

      const activityTypes = () =>
        Array.from(host().querySelectorAll<HTMLInputElement>('[placeholder="Type"]'));
      button('Add activities').click();
      button('Add activities').click();
      fixture.detectChanges();
      typeInto(activityTypes()[1], 'SPORT');

      expect(host().textContent).not.toContain('No activities added.');

      removeIn(activityTypes()[0]).click();
      fixture.detectChanges();

      expect(activityTypes().map((input) => input.value)).toEqual(['SPORT']);

      removeIn(activityTypes()[0]).click();
      fixture.detectChanges();

      expect(host().textContent).toContain('No activities added.');
    });
  });

  describe('edit', () => {
    const openEditForm = () => {
      renderList();
      button('Edit').click();
      fixture.detectChanges();
    };

    it('should fill the form from the travel', () => {
      openEditForm();

      expect(field('section.card h2').textContent?.trim()).toBe('Edit travel: Morocco Tour');
      expect(editTitle()?.value).toBe('Morocco Tour');
      expect(field<HTMLSelectElement>('#edit-manager').value).toBe('manager-1');
      expect(
        Array.from(host().querySelectorAll<HTMLInputElement>('[placeholder="Type"]')).map(
          (input) => input.value,
        ),
      ).toEqual(['CULTURAL', 'HOTEL', 'BUS']);
    });

    it('should send the travel with its version and children, then close and reload', () => {
      openEditForm();
      typeInto(editTitle(), 'Morocco Tour 2027');
      typeInto(field('#edit-capacity'), '25');

      submitForm();

      expect(travelsServiceMock.update).toHaveBeenCalledWith('travel-1', {
        title: 'Morocco Tour 2027',
        description: 'Marrakech and Sahara',
        startDate: '2027-01-10',
        endDate: '2027-01-15',
        capacity: 25,
        price: 499.99,
        managerId: 'manager-1',
        version: 0,
        destinations: [{ name: 'Marrakech' }],
        activities: [{ type: 'CULTURAL', name: 'Medina' }],
        accommodations: [{ type: 'HOTEL', name: 'Riad' }],
        transports: [{ type: 'BUS', name: 'Minibus' }],
      });
      expect(submitButton().textContent?.trim()).toBe('Saving...');
      expect(submitButton().disabled).toBe(true);

      updateResponse$.next({ ...travel, title: 'Morocco Tour 2027', capacity: 25, version: 1 });
      fixture.detectChanges();

      expect(editTitle()).toBeNull();
      expect(travelsServiceMock.listAll).toHaveBeenCalledTimes(2);
    });

    it('should refuse an end date before the start date and send nothing', () => {
      openEditForm();
      typeInto(field('#edit-end-date'), '2027-01-05');

      submitForm();

      expect(alertTexts()).toEqual(['End date must be on or after start date.']);
      expect(travelsServiceMock.update).not.toHaveBeenCalled();
    });
  });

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
    // Texts from TravelService and TravelNotFoundException.
    const conflictDetail =
      'Travel was modified by another request. Please reload it and try again.';
    const notFoundDetail = "Travel 'travel-1' was not found.";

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

  describe('delete', () => {
    const confirmation = () => host().querySelector('.alert-warning');

    const openConfirmation = () => {
      renderList();
      button('Morocco Tour').click();
      button('Delete', host().querySelector('tbody') ?? host()).click();
      fixture.detectChanges();
    };

    const confirmButton = (text: string) => {
      const box = confirmation();
      if (!box) {
        throw new Error('Delete confirmation is not open');
      }
      return button(text, box);
    };

    it('should ask first, show the busy buttons, then delete, clear the detail and reload', () => {
      openConfirmation();

      expect(travelsServiceMock.delete).not.toHaveBeenCalled();

      confirmButton('Delete').click();
      fixture.detectChanges();

      expect(travelsServiceMock.delete).toHaveBeenCalledWith('travel-1');
      expect(confirmButton('Deleting...').disabled).toBe(true);
      expect(confirmButton('Cancel').disabled).toBe(true);

      deleteResponse$.next();
      fixture.detectChanges();

      expect(confirmation()).toBeNull();
      expect(host().textContent).toContain('Select a travel to view details.');
      expect(travelsServiceMock.listAll).toHaveBeenCalledTimes(2);
    });

    it('should show the error in the confirmation and keep it open', () => {
      openConfirmation();
      confirmButton('Delete').click();

      deleteResponse$.error(
        new HttpErrorResponse({ status: 503, error: { status: 503, detail: unavailableDetail } }),
      );
      fixture.detectChanges();

      expect(host().querySelector('.alert-warning .alert-danger')?.textContent?.trim()).toBe(
        unavailableDetail,
      );
      expect(confirmButton('Delete').disabled).toBe(false);
      expect(travelsServiceMock.listAll).toHaveBeenCalledTimes(1);
    });

    it('should close the confirmation on Cancel without deleting', () => {
      openConfirmation();

      confirmButton('Cancel').click();
      fixture.detectChanges();

      expect(confirmation()).toBeNull();
      expect(travelsServiceMock.delete).not.toHaveBeenCalled();
    });
  });
});
