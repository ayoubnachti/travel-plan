import {
  COVER_TONES,
  coverTone,
  destinationKey,
  destinationLabel,
  photoForDestination,
} from './travel-photo';

describe('travel photos', () => {
  it.each([
    ['Imlil, Morocco', 'imlil'],
    ['Merzouga, Morocco', 'merzouga'],
    ['Fes, Morocco', 'fes'],
    ['Fès, Morocco', 'fes'],
    ['Fez', 'fes'],
    ['  FÈS  ,  Maroc', 'fes'],
    ['Essaouira, Morocco', 'essaouira'],
    ['Chefchaouen, Morocco', 'chefchaouen'],
    ['Chaouen', 'chefchaouen'],
  ])('should give "%s" the %s photo', (name, key) => {
    expect(photoForDestination(name)?.src).toBe(`/img/destinations/${key}.webp`);
  });

  it.each(['Paris, France', 'Marrakech', 'Fessenheim', '', null, undefined])(
    'should give "%s" no photo',
    (name) => {
      expect(photoForDestination(name)).toBeNull();
    },
  );

  it('should give every photo its size, author, source and licence', () => {
    const photo = photoForDestination('Merzouga')!;

    expect(photo).toEqual(
      expect.objectContaining({
        width: 1440,
        height: 810,
        author: 'Bjørn Christian Tørrissen',
        license: 'CC BY-SA 3.0',
      }),
    );
    expect(photo.sourceUrl).toMatch(/^https:\/\/commons\.wikimedia\.org\/wiki\/File:/);
    expect(photo.licenseUrl).toMatch(/^https:\/\/creativecommons\.org\/licenses\//);
  });

  it('should keep the shown name before the first comma, accents kept', () => {
    expect(destinationLabel('  Fès ,  Morocco')).toBe('Fès');
    expect(destinationLabel('Saint   Petersburg')).toBe('Saint Petersburg');
    expect(destinationLabel(null)).toBe('');
    expect(destinationKey('Fès, Morocco')).toBe('fes');
  });

  it('should pick the same cover colour for the same place, whatever the spelling', () => {
    expect(coverTone('Paris, France')).toBe(coverTone('  PARIS'));
    expect(coverTone('Zürich')).toBe(coverTone('zurich, Switzerland'));
  });

  it('should spread places over the cover colours', () => {
    const names = ['Paris', 'Lisbon', 'Rome', 'Oslo', 'Cairo', 'Tokyo', 'Lima', 'Quebec', 'Dakar'];
    const tones = new Set(names.map((name) => coverTone(name)));

    tones.forEach((tone) => expect(tone).toBeGreaterThanOrEqual(0));
    tones.forEach((tone) => expect(tone).toBeLessThan(COVER_TONES));
    expect(tones.size).toBeGreaterThan(1);
  });
});
