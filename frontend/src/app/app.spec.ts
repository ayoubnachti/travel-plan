import { TestBed } from '@angular/core/testing';
import { App } from './app';

describe('App', () => {
  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [App],
    }).compileComponents();
  });

  it('should render the TravelPlan navbar and router outlet', () => {
    const fixture = TestBed.createComponent(App);
    fixture.detectChanges();

    const compiled = fixture.nativeElement as HTMLElement;

    expect(compiled.querySelector('nav.navbar')).toBeTruthy();
    expect(compiled.querySelector('.navbar-brand')?.textContent?.trim()).toBe('TravelPlan');
    expect(compiled.textContent).toContain('Admin Dashboard');
    expect(compiled.querySelector('router-outlet')).toBeTruthy();
  });
});
