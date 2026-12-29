/** A problem with a measure, with the feedback category it belongs to. */
export class DaxError extends Error {
  constructor(public code: DaxCode, message: string) {
    super(message);
  }
}
export type DaxCode = 'SYNTAX_ERROR' | 'UNKNOWN_TABLE' | 'UNKNOWN_COLUMN' | 'UNKNOWN_MEASURE' | 'UNKNOWN_FUNCTION'
  | 'NAKED_COLUMN' | 'UNSUPPORTED' | 'DAX_ERROR' | 'TIMEOUT';

export const unsupported = (what: string) => new DaxError('UNSUPPORTED', `SQLtip does not support ${what} here.`);

/** The closest of [options] to [name] if it is near enough to be a typo. */
export function closestName(name: string, options: Iterable<string>): string | undefined {
  const a = name.toLowerCase();
  let best: string | undefined;
  let score = 3;
  for (const option of options) {
    const b = option.toLowerCase();
    let row = Array.from({ length: b.length + 1 }, (_, i) => i);
    for (let i = 1; i <= a.length; i++) {
      const next = [i];
      for (let j = 1; j <= b.length; j++) next.push(Math.min(next[j - 1] + 1, row[j] + 1, row[j - 1] + (a[i - 1] === b[j - 1] ? 0 : 1)));
      row = next;
    }
    const d = row[b.length];
    if (d < score && d < Math.max(a.length, b.length)) {
      best = option;
      score = d;
    }
  }
  return best;
}
