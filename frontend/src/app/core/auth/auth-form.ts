import { WritableSignal } from '@angular/core';
import { Router } from '@angular/router';
import { Observable } from 'rxjs';

import { CurrentUser } from './auth.models';
import { homePathForRole } from './roles';

export function submitAuthRequest(
  request: Observable<CurrentUser>,
  router: Router,
  loading: WritableSignal<boolean>,
  errorMessage: WritableSignal<string | null>,
  getErrorMessage: (error: unknown) => string,
): void {
  loading.set(true);
  errorMessage.set(null);

  request.subscribe({
    next: (user) => {
      loading.set(false);
      void router.navigate([homePathForRole(user.role)]);
    },
    error: (error: unknown) => {
      errorMessage.set(getErrorMessage(error));
      loading.set(false);
    },
  });
}
