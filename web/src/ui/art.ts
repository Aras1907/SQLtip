/** Icons and the mascot, drawn as SVG. The outlines are the same as in the app (ui/Art.kt). */
const ns = 'http://www.w3.org/2000/svg';

export function svg<K extends keyof SVGElementTagNameMap>(tag: K, attributes: Record<string, string | number> = {}, ...children: Node[]): SVGElementTagNameMap[K] {
  const el = document.createElementNS(ns, tag);
  for (const [key, value] of Object.entries(attributes)) el.setAttribute(key, String(value));
  el.append(...children);
  return el;
}

const glyphs = {
  learn: 'M9 3 3 5.5V21l6-2.5 6 2.5 6-2.5V3l-6 2.5L9 3Zm.5 2.3 5 2.1v11.3l-5-2.1V5.3Z',
  practice: 'M2 10h2V7h4v4h8V7h4v3h2v4h-2v3h-4v-4H8v4H4v-3H2v-4Z',
  trophy: 'M7 3h10v2h4v3a4 4 0 0 1-4.2 4A5 5 0 0 1 13 14.9V18h3v3H8v-3h3v-3.1A5 5 0 0 1 7.2 12 4 4 0 0 1 3 8V5h4V3Zm0 4H5v1a2 2 0 0 0 2 2V7Zm10 0v3a2 2 0 0 0 2-2V7h-2Z',
  person: 'M12 12a5 5 0 1 0 0-10 5 5 0 0 0 0 10Zm0 2c-5 0-9 2.500-9 6v2h18v-2c0-3.500-4-6-9-6Z',
  flame: 'M13 2c1 4-3 5.500-3 9 0 1 .5 2 1.500 2.500C11 11 13 9.500 14 8c3 2.500 5 5 5 8a7 7 0 0 1-14 0c0-3 1.500-4.500 3-6 0 1.500.5 2.500 1 3C8 8 11 6 13 2Z',
  star: 'M12 17.300 18.200 21l-1.600-7L22 9.200l-7.200-.6L12 2 9.200 8.600 2 9.200 7.500 14l-1.700 7 6.200-3.700Z',
  lock: 'M18 8h-1V6A5 5 0 0 0 7 6v2H6a2 2 0 0 0-2 2v10a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V10a2 2 0 0 0-2-2ZM9 6a3 3 0 0 1 6 0v2H9V6Z',
  check: 'M9.500 19 3 12.500 5.800 9.700l3.700 3.700L18.200 4.700 21 7.500Z',
  play: 'M8 5v14l11-7L8 5Z',
  warn: 'M1 21h22L12 2 1 21Zm12-3h-2v-2h2v2Zm0-4h-2v-4h2v4Z',
  close: 'M19 6.400 17.600 5 12 10.600 6.400 5 5 6.400 10.600 12 5 17.600 6.400 19 12 13.400 17.600 19 19 17.600 13.400 12Z',
};

export type Glyph = keyof typeof glyphs;

export function icon(name: Glyph, label?: string) {
  const el = svg('svg', { viewBox: '0 0 24 24', class: `icon icon-${name}` }, svg('path', { d: glyphs[name] }));
  if (label) {
    el.setAttribute('role', 'img');
    el.setAttribute('aria-label', label);
  } else el.setAttribute('aria-hidden', 'true');
  return el;
}

export type Mood = 'idle' | 'happy' | 'thinking' | 'celebrating' | 'defeated';

const shape = {
  body: 'M18 27V76C18 84 32 90 50 90S82 84 82 76V27Z',
  lid: 'M18 27C18 19 32 14 50 14S82 19 82 27S68 40 50 40S18 35 18 27Z',
  band: 'M18 70C22 77 35 80 50 80S78 77 82 70',
  arms: 'M18 56 6 40M82 56 94 40',
  sparks: 'M8 16v10M3 21h10M91 8v10M86 13h10',
  horns: 'M22 22 14 3 36 16ZM78 22 86 3 64 16Z',
  brows: 'M29 39 45 45M71 39 55 45',
  raised: 'M30 40 44 39M56 36 70 38',
  happyEyes: 'M31 54Q38 44 45 54M55 54Q62 44 69 54',
  crossEyes: 'M33 46 43 56M43 46 33 56M57 46 67 56M67 46 57 56',
  smile: 'M41 64Q50 71 59 64',
  grin: 'M38 61H62Q60 74 50 74T38 61Z',
  hmm: 'M41 68Q46 63 50 67T59 65',
  fangs: 'M36 62H64L60 71 55 65 50 72 45 65 40 71Z',
  question: 'M86 12q0-7 6-7t5 7q-1 3-5 5v3M92 27v1',
};

/**
 * The mascot: a database with a face. A boss is the same shape with horns and a scowl, in the colour of its
 * accent class. Decorative, so screen readers skip it.
 */
export function mascot(mood: Mood, size: 'small' | 'medium' | 'large' = 'medium', boss = false) {
  const path = (name: keyof typeof shape, cls: string) => svg('path', { d: shape[name], class: cls });
  const eyes = (dx: number, dy: number) => [38, 62].flatMap((x) => [
    svg('circle', { cx: x, cy: 51, r: 9, class: 'white' }),
    svg('circle', { cx: x + dx, cy: 51 + dy, r: 4.5, class: 'pupil' }),
  ]);
  const face: Node[] =
    mood === 'happy' || mood === 'celebrating' ? [path('happyEyes', 'line'), path('grin', 'white')]
      : mood === 'thinking' ? [...eyes(-2, -3), path('raised', 'line thin'), path('hmm', 'line'), path('question', 'line spark')]
        : mood === 'defeated' ? [path('crossEyes', 'line'), path('hmm', 'line')]
          : boss ? [...eyes(0, 1), path('brows', 'line'), path('fangs', 'white')] : [...eyes(0, 1), path('smile', 'line')];
  return svg('svg', { viewBox: '0 0 100 100', class: `mascot ${size}${boss ? ' boss' : ''}`, 'data-mood': mood, 'aria-hidden': 'true' },
    ...(mood === 'celebrating' ? [path('arms', 'limb'), path('sparks', 'line spark')] : []),
    ...(boss ? [path('horns', 'lid')] : []),
    path('body', 'body'), path('lid', 'lid'), path('band', 'band'),
    svg('rect', { x: 25, y: 39, width: 50, height: 37, rx: 16, class: 'mask' }),
    ...face);
}
