import { CommonModule, DOCUMENT } from '@angular/common';
import {
  Component,
  ElementRef,
  Injector,
  afterNextRender,
  computed,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { AbstractControl, FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';

import { notBlank } from '../../core/forms/validators';
import { CurrentUser } from '../../core/auth/auth.models';
import { AuthService } from '../../core/auth/auth.service';
import { isHttpStatus } from '../../core/http/http-status';
import { problemMessage } from '../../core/http/problem-message';
import { CreateTravelRequest, Travel, UpdateTravelRequest } from '../../core/travels/travel.models';
import { TravelsService } from '../../core/travels/travels.service';
import { User } from '../../core/users/user.models';
import { UsersService } from '../../core/users/users.service';
import { PageHeader } from '../../shared/page-header';

type TravelFormKind = 'create' | 'edit';
type TravelNamedList = 'activities' | 'accommodations' | 'transports';

interface TravelNamedSection {
  key: TravelNamedList;
  label: string;
}

@Component({
  selector: 'app-travels-page',
  imports: [CommonModule, PageHeader, ReactiveFormsModule],
  styleUrl: './travels-page.scss',
  templateUrl: './travels-page.html',
})
export class TravelsPage {
  private readonly authService = inject(AuthService);
  private readonly travelsService = inject(TravelsService);
  private readonly usersService = inject(UsersService);
  private readonly formBuilder = inject(FormBuilder);
  private readonly injector = inject(Injector);
  private readonly document = inject(DOCUMENT);
  private readonly tableBox = viewChild<ElementRef<HTMLElement>>('travelsTable');
  private readonly detailsBox = viewChild<ElementRef<HTMLElement>>('travelDetails');

  readonly travels = signal<Travel[]>([]);
  readonly currentUser = signal<CurrentUser | null>(null);
  readonly isAdmin = computed(() => this.currentUser()?.role === 'ADMIN');
  readonly managers = signal<User[]>([]);
  private readonly managersById = computed(
    () => new Map(this.managers().map((manager) => [manager.id, manager])),
  );
  readonly loading = signal(false);
  readonly managersLoading = signal(false);
  readonly errorMessage = signal('');
  readonly managersErrorMessage = signal('');
  /** Shown above the list when an action closed its form, e.g. the travel no longer exists. */
  readonly noticeMessage = signal('');

  readonly selectedTravel = signal<Travel | null>(null);

  readonly showCreateForm = signal(false);
  readonly creating = signal(false);
  readonly createErrorMessage = signal('');

  readonly editingTravel = signal<Travel | null>(null);
  readonly updating = signal(false);
  readonly updateErrorMessage = signal('');

  readonly deletingTravel = signal<Travel | null>(null);
  readonly deleting = signal(false);
  readonly deleteErrorMessage = signal('');
  readonly namedSections: TravelNamedSection[] = [
    { key: 'activities', label: 'Activities' },
    { key: 'accommodations', label: 'Accommodations' },
    { key: 'transports', label: 'Transports' },
  ];

  readonly createForm = this.travelForm();
  readonly editForm = this.travelForm();

  constructor() {
    this.authService.getCurrentUser().subscribe({
      next: (user) => {
        this.currentUser.set(user);
        this.configureManagerFields();
        this.load();
        if (this.isAdmin()) {
          this.loadManagers();
        }
      },
      error: (error: unknown) =>
        this.errorMessage.set(problemMessage(error, 'Unable to load travels.')),
    });
  }

  load(): void {
    this.loading.set(true);
    this.errorMessage.set('');

    const user = this.currentUser();
    const request =
      user?.role === 'TRAVEL_MANAGER'
        ? this.travelsService.listByManager(user.id)
        : this.travelsService.listAll();

    request.subscribe({
      next: (travels) => {
        this.travels.set(travels);
        this.loading.set(false);
      },
      error: (error: unknown) => {
        this.errorMessage.set(problemMessage(error, 'Unable to load travels.'));
        this.loading.set(false);
      },
    });
  }

  loadManagers(): void {
    this.managersLoading.set(true);
    this.managersErrorMessage.set('');

    this.usersService.listTravelManagers().subscribe({
      next: (managers) => {
        this.managers.set(managers);
        this.managersLoading.set(false);
      },
      error: (error: unknown) => {
        this.managersErrorMessage.set(problemMessage(error, 'Unable to load travel managers.'));
        this.managersLoading.set(false);
      },
    });
  }

  /** "Full Name (username)" for a loaded manager, otherwise the id. */
  managerLabel(managerId: string): string {
    const manager = this.managersById().get(managerId);
    return manager ? `${manager.fullName} (${manager.username})` : managerId;
  }

  /** The selected manager id when it is not in the loaded list, so the select can still show it. */
  missingManagerId(managerId: string): string {
    return managerId && !this.managersById().has(managerId) ? managerId : '';
  }

  select(travel: Travel): void {
    this.selectedTravel.set(travel);
    afterNextRender(() => this.revealDetails(), { injector: this.injector });
  }

  /**
   * When the details panel is under the table (narrow content area), bring it into view and move
   * the focus to its title. Side by side, nothing moves. No animation with prefers-reduced-motion.
   */
  private revealDetails(): void {
    const details = this.detailsBox()?.nativeElement;
    const table = this.tableBox()?.nativeElement;
    if (!details || !table) {
      return;
    }
    const stacked = details.getBoundingClientRect().top >= table.getBoundingClientRect().bottom - 1;
    if (!stacked) {
      return;
    }
    const reduceMotion =
      this.document.defaultView?.matchMedia?.('(prefers-reduced-motion: reduce)').matches ?? false;
    details.scrollIntoView?.({ behavior: reduceMotion ? 'auto' : 'smooth', block: 'start' });
    details.querySelector<HTMLElement>('#travel-details-title')?.focus({ preventScroll: true });
  }

  openCreate(): void {
    this.noticeMessage.set('');
    this.createErrorMessage.set('');
    this.createForm.reset({
      title: '',
      description: '',
      startDate: '',
      endDate: '',
      capacity: 1,
      price: 0,
      managerId: this.isAdmin() ? '' : (this.currentUser()?.id ?? ''),
    });
    this.resetCreateChildren();
    this.showCreateForm.set(true);
  }

  closeCreate(): void {
    if (!this.creating()) {
      this.showCreateForm.set(false);
      this.createErrorMessage.set('');
    }
  }

  create(): void {
    if (this.createForm.invalid || this.creating()) {
      this.createForm.markAllAsTouched();
      return;
    }

    const values = this.createForm.getRawValue();
    if (values.endDate < values.startDate) {
      this.createErrorMessage.set('End date must be on or after start date.');
      return;
    }

    this.creating.set(true);
    this.createErrorMessage.set('');
    const request: CreateTravelRequest = {
      title: values.title,
      description: values.description || null,
      startDate: values.startDate,
      endDate: values.endDate,
      capacity: values.capacity,
      price: values.price,
      ...(this.isAdmin() ? { managerId: values.managerId } : {}),
      destinations: values.destinations,
      activities: values.activities,
      accommodations: values.accommodations,
      transports: values.transports,
    };

    this.travelsService.create(request).subscribe({
      next: () => {
        this.creating.set(false);
        this.showCreateForm.set(false);
        this.load();
      },
      error: (error: unknown) => {
        this.createErrorMessage.set(problemMessage(error, 'Unable to create travel.'));
        this.creating.set(false);
      },
    });
  }

  openEdit(travel: Travel): void {
    this.noticeMessage.set('');
    this.updateErrorMessage.set('');
    this.fillEditForm(travel);
  }

  private fillEditForm(travel: Travel): void {
    this.editForm.reset({
      title: travel.title,
      description: travel.description ?? '',
      startDate: travel.startDate,
      endDate: travel.endDate,
      capacity: travel.capacity,
      price: travel.price,
      managerId: this.isAdmin() ? travel.managerId : (this.currentUser()?.id ?? ''),
    });
    this.editForm.controls.destinations.clear();
    travel.destinations.forEach((item) =>
      this.editForm.controls.destinations.push(this.destinationGroup(item.name)),
    );
    this.populateEditNamedChildren(travel);
    if (this.editForm.controls.destinations.length === 0) {
      this.editForm.controls.destinations.push(this.destinationGroup());
    }
    this.editingTravel.set(travel);
  }

  closeEdit(): void {
    if (!this.updating()) {
      this.editingTravel.set(null);
      this.updateErrorMessage.set('');
    }
  }

  update(): void {
    const travel = this.editingTravel();
    if (!travel || this.editForm.invalid || this.updating()) {
      this.editForm.markAllAsTouched();
      return;
    }

    const values = this.editForm.getRawValue();
    if (values.endDate < values.startDate) {
      this.updateErrorMessage.set('End date must be on or after start date.');
      return;
    }

    this.updating.set(true);
    this.updateErrorMessage.set('');
    const request: UpdateTravelRequest = {
      title: values.title,
      description: values.description || null,
      startDate: values.startDate,
      endDate: values.endDate,
      capacity: values.capacity,
      price: values.price,
      ...(this.isAdmin() ? { managerId: values.managerId } : {}),
      version: travel.version,
      destinations: values.destinations,
      activities: values.activities,
      accommodations: values.accommodations,
      transports: values.transports,
    };

    this.travelsService.update(travel.id, request).subscribe({
      next: (updated) => {
        this.updating.set(false);
        this.editingTravel.set(null);
        if (this.selectedTravel()?.id === updated.id) {
          this.selectedTravel.set(updated);
        }
        this.load();
      },
      error: (error: unknown) => this.handleUpdateError(travel.id, error),
    });
  }

  private handleUpdateError(id: string, error: unknown): void {
    this.updating.set(false);
    if (isHttpStatus(error, 404)) {
      this.handleMissingTravel(id, error);
      return;
    }

    const message = problemMessage(error, 'Unable to update travel.');
    this.updateErrorMessage.set(message);
    if (isHttpStatus(error, 409)) {
      this.reloadAfterConflict(id, message);
    }
  }

  /** Edit conflict (stale version): reload the list and rebuild the form from the current travel. */
  private reloadAfterConflict(id: string, conflictMessage: string): void {
    this.load();
    this.travelsService.get(id).subscribe({
      next: (current) => {
        if (this.editingTravel()?.id === id) {
          this.fillEditForm(current);
        }
      },
      error: (error: unknown) => {
        if (isHttpStatus(error, 404)) {
          this.handleMissingTravel(id, error);
          return;
        }
        const reloadMessage = problemMessage(error, 'Unable to reload the travel.');
        this.updateErrorMessage.set(`${conflictMessage} ${reloadMessage}`);
      },
    });
  }

  /** The travel was deleted elsewhere: close what was open for it and show the server's message. */
  private handleMissingTravel(id: string, error: unknown): void {
    this.noticeMessage.set(problemMessage(error, 'This travel no longer exists.'));
    if (this.editingTravel()?.id === id) {
      this.editingTravel.set(null);
      this.updateErrorMessage.set('');
    }
    if (this.deletingTravel()?.id === id) {
      this.deletingTravel.set(null);
      this.deleteErrorMessage.set('');
    }
    if (this.selectedTravel()?.id === id) {
      this.selectedTravel.set(null);
    }
    this.load();
  }

  openDelete(travel: Travel): void {
    this.noticeMessage.set('');
    this.deleteErrorMessage.set('');
    this.deletingTravel.set(travel);
  }

  closeDelete(): void {
    if (!this.deleting()) {
      this.deletingTravel.set(null);
      this.deleteErrorMessage.set('');
    }
  }

  delete(): void {
    const travel = this.deletingTravel();
    if (!travel || this.deleting()) {
      return;
    }

    this.deleting.set(true);
    this.deleteErrorMessage.set('');
    this.travelsService.delete(travel.id).subscribe({
      next: () => {
        this.deleting.set(false);
        this.deletingTravel.set(null);
        if (this.selectedTravel()?.id === travel.id) {
          this.selectedTravel.set(null);
        }
        if (this.editingTravel()?.id === travel.id) {
          this.editingTravel.set(null);
          this.updateErrorMessage.set('');
        }
        this.load();
      },
      error: (error: unknown) => {
        this.deleting.set(false);
        if (isHttpStatus(error, 404)) {
          this.handleMissingTravel(travel.id, error);
          return;
        }
        this.deleteErrorMessage.set(problemMessage(error, 'Unable to delete travel.'));
      },
    });
  }

  addDestination(kind: TravelFormKind): void {
    this.form(kind).controls.destinations.push(this.destinationGroup());
  }

  removeDestination(kind: TravelFormKind, index: number): void {
    if (this.form(kind).controls.destinations.length > 1) {
      this.form(kind).controls.destinations.removeAt(index);
    }
  }

  addNamed(kind: TravelFormKind, list: TravelNamedList): void {
    this.form(kind).controls[list].push(this.namedTypeGroup());
  }

  removeNamed(kind: TravelFormKind, list: TravelNamedList, index: number): void {
    this.form(kind).controls[list].removeAt(index);
  }

  /** True when the control should show its error: invalid and already touched (or submitted). */
  showError(control: AbstractControl): boolean {
    return control.invalid && control.touched;
  }

  private form(kind: TravelFormKind) {
    return kind === 'create' ? this.createForm : this.editForm;
  }

  /** Create and edit share the same rules (backend CreateTravelRequest / UpdateTravelRequest). */
  private travelForm() {
    return this.formBuilder.nonNullable.group({
      title: ['', [notBlank, Validators.maxLength(255)]],
      description: ['', [Validators.maxLength(5000)]],
      startDate: ['', [Validators.required]],
      endDate: ['', [Validators.required]],
      capacity: [1, [Validators.required, Validators.min(1)]],
      price: [
        0,
        [
          Validators.required,
          Validators.min(0),
          Validators.max(100000),
          Validators.pattern(/^\d+(\.\d{1,2})?$/),
        ],
      ],
      managerId: [''],
      destinations: this.formBuilder.nonNullable.array([this.destinationGroup()]),
      activities: this.formBuilder.nonNullable.array<ReturnType<typeof this.namedTypeGroup>>([]),
      accommodations: this.formBuilder.nonNullable.array<ReturnType<typeof this.namedTypeGroup>>(
        [],
      ),
      transports: this.formBuilder.nonNullable.array<ReturnType<typeof this.namedTypeGroup>>([]),
    });
  }

  private configureManagerFields(): void {
    const validators = this.isAdmin() ? [Validators.required] : [];
    for (const form of [this.createForm, this.editForm]) {
      form.controls.managerId.setValidators(validators);
      form.controls.managerId.updateValueAndValidity({ emitEvent: false });
    }
  }

  private destinationGroup(name = '') {
    return this.formBuilder.nonNullable.group({
      name: [name, [notBlank, Validators.maxLength(255)]],
    });
  }

  private namedTypeGroup(type = '', name = '') {
    return this.formBuilder.nonNullable.group({
      type: [type, [notBlank, Validators.maxLength(100)]],
      name: [name, [notBlank, Validators.maxLength(255)]],
    });
  }

  private resetCreateChildren(): void {
    this.createForm.controls.destinations.clear();
    this.createForm.controls.destinations.push(this.destinationGroup());
    for (const section of this.namedSections) {
      this.createForm.controls[section.key].clear();
    }
  }

  private populateEditNamedChildren(travel: Travel): void {
    for (const section of this.namedSections) {
      const source = this.namedChildrenSource(travel, section.key);
      this.editForm.controls[section.key].clear();
      source.forEach((item) =>
        this.editForm.controls[section.key].push(this.namedTypeGroup(item.type, item.name)),
      );
    }
  }

  private namedChildrenSource(
    travel: Travel,
    list: TravelNamedList,
  ): { type: string; name: string }[] {
    switch (list) {
      case 'activities':
        return travel.activities;
      case 'accommodations':
        return travel.accommodations;
      case 'transports':
        return travel.transports;
    }
  }
}
