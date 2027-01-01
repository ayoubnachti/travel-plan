/**
 * Cover photos for the demo destinations (TP-129). Credits: `public/img/CREDITS.md`. Any other
 * destination gets a generated cover (zellige pattern and the name), never an unrelated photo.
 */
export interface TravelPhoto {
  src: string;
  width: number;
  height: number;
  author: string;
  sourceUrl: string;
  license: string;
  licenseUrl: string;
}

/** Number of generated cover colours: `--tp-cover-0` to `--tp-cover-3` in `styles.scss`. */
export const COVER_TONES = 4;

const PHOTO_SIZE = { width: 1440, height: 810 };

const PHOTOS: Record<string, TravelPhoto> = {
  imlil: {
    src: '/img/destinations/imlil.webp',
    ...PHOTO_SIZE,
    author: 'Alexander Klink',
    sourceUrl:
      'https://commons.wikimedia.org/wiki/File:Morocco_Toubkal_National_Park_Imlil_Valley.jpg',
    license: 'CC BY 4.0',
    licenseUrl: 'https://creativecommons.org/licenses/by/4.0/',
  },
  merzouga: {
    src: '/img/destinations/merzouga.webp',
    ...PHOTO_SIZE,
    author: 'Bjørn Christian Tørrissen',
    sourceUrl: 'https://commons.wikimedia.org/wiki/File:Merzouga_Dunes_2011.jpg',
    license: 'CC BY-SA 3.0',
    licenseUrl: 'https://creativecommons.org/licenses/by-sa/3.0/',
  },
  fes: {
    src: '/img/destinations/fes.webp',
    ...PHOTO_SIZE,
    author: 'Petar Milošević',
    sourceUrl: 'https://commons.wikimedia.org/wiki/File:Medina_of_Fes,_Marocco.jpg',
    license: 'CC BY-SA 4.0',
    licenseUrl: 'https://creativecommons.org/licenses/by-sa/4.0/',
  },
  essaouira: {
    src: '/img/destinations/essaouira.webp',
    ...PHOTO_SIZE,
    author: 'Kayaky',
    sourceUrl: 'https://commons.wikimedia.org/wiki/File:Ramparts_of_Essaouira.JPG',
    license: 'CC BY 3.0',
    licenseUrl: 'https://creativecommons.org/licenses/by/3.0/',
  },
  chefchaouen: {
    src: '/img/destinations/chefchaouen.webp',
    ...PHOTO_SIZE,
    author: 'Fbrandao.1963',
    sourceUrl: 'https://commons.wikimedia.org/wiki/File:2018_01_(Blue)_-_Chaouen.jpg',
    license: 'CC BY-SA 4.0',
    licenseUrl: 'https://creativecommons.org/licenses/by-sa/4.0/',
  },
};

/** Common spellings of the same place. */
const ALIASES: Record<string, string> = {
  fez: 'fes',
  chaouen: 'chefchaouen',
};

/** The place name as shown: the part before the first comma, spaces collapsed. */
export function destinationLabel(name: string | null | undefined): string {
  return (name ?? '').split(',')[0].replaceAll(/\s+/g, ' ').trim();
}

/** Lower case, no accents, single spaces: "  Fès , Morocco" and "fes" give the same key. */
export function destinationKey(name: string | null | undefined): string {
  return destinationLabel(name).normalize('NFD').replaceAll(/\p{M}/gu, '').toLowerCase();
}

export function photoForDestination(name: string | null | undefined): TravelPhoto | null {
  const key = destinationKey(name);
  return PHOTOS[ALIASES[key] ?? key] ?? null;
}

/** Stable colour for a generated cover: FNV-1a of the key, so a place always looks the same. */
export function coverTone(name: string | null | undefined): number {
  let hash = 0x811c9dc5;
  for (const char of destinationKey(name)) {
    hash ^= char.codePointAt(0)!;
    hash = Math.imul(hash, 0x01000193);
  }
  return (hash >>> 0) % COVER_TONES;
}
