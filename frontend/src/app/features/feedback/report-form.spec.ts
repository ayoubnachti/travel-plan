import { HttpErrorResponse } from '@angular/common/http';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Subject, throwError } from 'rxjs';
import type { Mock } from 'vitest';

import { FeedbackService, Report } from '../../core/feedback/feedback.service';
import { ReportFormComponent } from './report-form';

describe('ReportFormComponent', () => {
  let fixture: ComponentFixture<ReportFormComponent>;
  let reportRequest: Mock<FeedbackService['report']>;

  beforeEach(async () => {
    reportRequest = vi.fn<FeedbackService['report']>();
    await TestBed.configureTestingModule({
      imports: [ReportFormComponent],
      providers: [{ provide: FeedbackService, useValue: { report: reportRequest } }],
    }).compileComponents();

    fixture = TestBed.createComponent(ReportFormComponent);
    fixture.componentRef.setInput('targetType', 'TRAVELER');
    fixture.componentRef.setInput('targetId', 'traveler-1');
    fixture.componentRef.setInput('label', 'Report this traveler');
    fixture.componentRef.setInput('buttonLabel', 'Report');
    fixture.componentRef.setInput('reasonId', 'traveler-report-reason');
    fixture.detectChanges();
  });

  function reasonInput(): HTMLTextAreaElement {
    return fixture.nativeElement.querySelector('textarea') as HTMLTextAreaElement;
  }

  function reportButton(): HTMLButtonElement {
    return fixture.nativeElement.querySelector('button') as HTMLButtonElement;
  }

  it('requires a nonblank reason and limits it to 2000 characters', () => {
    const textarea = reasonInput();
    expect(textarea.maxLength).toBe(2000);
    expect(reportButton().disabled).toBe(true);

    textarea.value = '   ';
    textarea.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    expect(reportButton().disabled).toBe(true);
    reportButton().click();
    expect(reportRequest).not.toHaveBeenCalled();
  });

  it('sends the configured target and shows success only after the API responds', () => {
    const response = new Subject<Report>();
    reportRequest.mockReturnValue(response.asObservable());
    const textarea = reasonInput();
    textarea.value = 'Unsafe behavior';
    textarea.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    reportButton().click();
    fixture.detectChanges();

    expect(reportRequest).toHaveBeenCalledWith('TRAVELER', 'traveler-1', 'Unsafe behavior');
    expect(fixture.nativeElement.textContent).not.toContain('Report sent');

    response.next({
      id: 'report-1',
      reporterId: 'reporter-1',
      targetType: 'TRAVELER',
      targetId: 'traveler-1',
      reason: 'Unsafe behavior',
      createdAt: '2027-01-18T08:00:00Z',
    });
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Report sent');
    expect(textarea.value).toBe('');
  });

  it('keeps the reason and displays the API error when submission fails', () => {
    reportRequest.mockReturnValue(
      throwError(
        () => new HttpErrorResponse({ status: 503, error: { detail: 'Reports are unavailable.' } }),
      ),
    );
    const textarea = reasonInput();
    textarea.value = 'Unsafe behavior';
    textarea.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    reportButton().click();
    fixture.detectChanges();

    expect(fixture.nativeElement.textContent).toContain('Reports are unavailable.');
    expect(fixture.nativeElement.textContent).not.toContain('Report sent');
    expect(textarea.value).toBe('Unsafe behavior');
  });

  it('clears an earlier error when a later submission succeeds', () => {
    const response = new Subject<Report>();
    reportRequest
      .mockReturnValueOnce(
        throwError(
          () => new HttpErrorResponse({ status: 503, error: { detail: 'Try again later.' } }),
        ),
      )
      .mockReturnValueOnce(response.asObservable());
    const textarea = reasonInput();
    textarea.value = 'Unsafe behavior';
    textarea.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    reportButton().click();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Try again later.');

    reportButton().click();
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).not.toContain('Try again later.');
    expect(fixture.nativeElement.textContent).not.toContain('Report sent');

    response.next({
      id: 'report-2',
      reporterId: 'reporter-1',
      targetType: 'TRAVELER',
      targetId: 'traveler-1',
      reason: 'Unsafe behavior',
      createdAt: '2027-01-18T08:00:00Z',
    });
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('Report sent');
    expect(fixture.nativeElement.textContent).not.toContain('Try again later.');
  });
});
