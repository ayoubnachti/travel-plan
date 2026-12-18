import { HttpErrorResponse } from '@angular/common/http';

import { isHttpStatus } from './http-status';

describe('isHttpStatus', () => {
  it('should match the status of an HTTP error response', () => {
    const error = new HttpErrorResponse({ status: 409 });

    expect(isHttpStatus(error, 409)).toBe(true);
    expect(isHttpStatus(error, 404)).toBe(false);
  });

  it('should not match anything that is not an HTTP error response', () => {
    expect(isHttpStatus(new Error('boom'), 409)).toBe(false);
    expect(isHttpStatus({ status: 409 }, 409)).toBe(false);
    expect(isHttpStatus(undefined, 409)).toBe(false);
  });
});
