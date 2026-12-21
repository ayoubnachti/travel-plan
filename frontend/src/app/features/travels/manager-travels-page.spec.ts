import { ComponentFixture, TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import type { Mock } from 'vitest';

import { AuthService } from '../../core/auth/auth.service';
import { CurrentUser } from '../../core/auth/auth.models';
import { Travel } from '../../core/travels/travel.models';
import { TravelsService } from '../../core/travels/travels.service';
import { UsersService } from '../../core/users/users.service';
import { TravelsPage } from './travels-page';

describe('TravelsPage for a manager', () => {
  let fixture: ComponentFixture<TravelsPage>;
  let travelsService: {
    listAll: Mock<TravelsService['listAll']>;
    listByManager: Mock<TravelsService['listByManager']>;
    get: Mock<TravelsService['get']>;
    create: Mock<TravelsService['create']>;
    update: Mock<TravelsService['update']>;
    delete: Mock<TravelsService['delete']>;
  };

  const manager: CurrentUser = {
    id: 'manager-1',
    username: 'manager',
    role: 'TRAVEL_MANAGER',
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
    managerId: manager.id,
    version: 2,
    destinations: [{ id: 'destination-1', name: 'Marrakech' }],
    activities: [],
    accommodations: [],
    transports: [],
  };

  beforeEach(async () => {
    travelsService = {
      listAll: vi.fn<TravelsService['listAll']>(() => of([])),
      listByManager: vi.fn<TravelsService['listByManager']>(() => of([travel])),
      get: vi.fn<TravelsService['get']>(() => of(travel)),
      create: vi.fn<TravelsService['create']>(() => of(travel)),
      update: vi.fn<TravelsService['update']>(() => of(travel)),
      delete: vi.fn<TravelsService['delete']>(() => of(undefined)),
    };

    await TestBed.configureTestingModule({
      imports: [TravelsPage],
      providers: [
        { provide: AuthService, useValue: { getCurrentUser: () => of(manager) } },
        { provide: TravelsService, useValue: travelsService },
        {
          provide: UsersService,
          useValue: { listTravelManagers: vi.fn(() => of([])) },
        },
      ],
    }).compileComponents();

    fixture = TestBed.createComponent(TravelsPage);
    fixture.detectChanges();
  });

  it('shows only owned travels and omits the manager selector when editing', () => {
    expect(travelsService.listByManager).toHaveBeenCalledWith(manager.id);
    expect(travelsService.listAll).not.toHaveBeenCalled();
    expect(fixture.nativeElement.textContent).toContain('Morocco Tour');

    const buttons = Array.from(
      fixture.nativeElement.querySelectorAll('button'),
    ) as HTMLButtonElement[];
    buttons.find((button) => button.textContent?.trim() === 'Edit')?.click();
    fixture.detectChanges();

    expect(fixture.nativeElement.querySelector('#edit-manager')).toBeNull();
    expect(fixture.nativeElement.querySelector('#edit-price')).not.toBeNull();
  });

  it('submits edits without a client-selected manager ID', () => {
    fixture.componentInstance.openEdit(travel);
    expect(fixture.componentInstance.editForm.valid).toBe(true);
    fixture.componentInstance.update();

    expect(travelsService.update).toHaveBeenCalledWith(
      travel.id,
      expect.objectContaining({
        title: travel.title,
        price: travel.price,
        version: travel.version,
      }),
    );
    expect(travelsService.update.mock.calls[0][1]).not.toHaveProperty('managerId');
  });
});
