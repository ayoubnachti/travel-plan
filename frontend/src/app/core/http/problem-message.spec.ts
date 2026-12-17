import { HttpErrorResponse } from '@angular/common/http';

import { CONNECTION_ERROR_MESSAGE, problemMessage } from './problem-message';

describe('problemMessage', () => {
  const fallback = 'Something failed.';

  it('should return the ProblemDetail detail when the API sends one', () => {
    const error = new HttpErrorResponse({
      status: 409,
      error: { type: 'about:blank', title: 'Conflict', status: 409, detail: 'Already booked.' },
    });

    expect(problemMessage(error, fallback)).toBe('Already booked.');
  });

  it('should return the fallback when the response has no detail', () => {
    const error = new HttpErrorResponse({ status: 409, error: { title: 'Conflict' } });

    expect(problemMessage(error, fallback)).toBe(fallback);
  });

  it('should return the fallback when the detail is blank or not a string', () => {
    expect(
      problemMessage(new HttpErrorResponse({ status: 500, error: { detail: '   ' } }), fallback),
    ).toBe(fallback);
    expect(
      problemMessage(new HttpErrorResponse({ status: 500, error: { detail: 42 } }), fallback),
    ).toBe(fallback);
  });

  it('should return the fallback when the body is not JSON', () => {
    const error = new HttpErrorResponse({ status: 502, error: '<html>Bad Gateway</html>' });

    expect(problemMessage(error, fallback)).toBe(fallback);
  });

  it('should return the fallback for a non-HTTP error', () => {
    expect(problemMessage(new Error('boom'), fallback)).toBe(fallback);
    expect(problemMessage(undefined, fallback)).toBe(fallback);
  });

  it('should return the connection message when the server cannot be reached', () => {
    const error = new HttpErrorResponse({ status: 0, error: null });

    expect(problemMessage(error, fallback)).toBe(CONNECTION_ERROR_MESSAGE);
  });
});
