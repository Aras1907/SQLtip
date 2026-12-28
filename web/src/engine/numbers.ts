/** Reading and writing the numbers of "number" exercises and charts. */
export type Parsed =
  | { kind: 'value'; value: number }
  | { kind: 'nan' }
  /** `1,250`: a thousands separator or a decimal comma? */
  | { kind: 'ambiguous'; whole: string; fraction: string };

const shape = /^([+-])? *([0-9]*)(?:([.,])([0-9]+))?(?: *%)?$/;

/** Accepts `12.5`, `12,5`, a sign, spaces around and a trailing `%`. */
export function parseNumber(text: string): Parsed {
  const match = shape.exec(text.trim().replace('\u2212', '-'));
  if (!match) return { kind: 'nan' };
  const [, sign = '', whole = '', separator, fraction = ''] = match;
  if (!whole && !fraction) return { kind: 'nan' };
  if (separator === ',' && fraction.length === 3 && /^[1-9][0-9]{0,2}$/.test(whole)) return { kind: 'ambiguous', whole: sign + whole, fraction };
  const value = Number(`${whole || '0'}.${fraction || '0'}`);
  return { kind: 'value', value: sign === '-' ? -value : value };
}

/** Up to six decimals, no trailing zeros. */
export const formatNumber = (value: number) => String(Math.round(value * 1e6) / 1e6);
