import { FormControl } from '@angular/forms';

import { notBlank } from './validators';

describe('notBlank', () => {
  it.each([null, '', ' ', '\t\n  '])('should refuse %j', (value) => {
    expect(notBlank(new FormControl<string | null>(value))).toEqual({ notBlank: true });
  });

  it.each(['a', ' Marrakech '])('should accept %j', (value) => {
    expect(notBlank(new FormControl<string | null>(value))).toBeNull();
  });
});
