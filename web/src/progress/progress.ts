/**
 * Everything worth syncing, in the same JSON shape as the Android app. Only facts are stored;
 * XP, levels, streaks, stars, badges and medals are derived, so merging never double-counts.
 */
export const VERSION = 1;

export interface Solve { xp: number; penalty: number; at: number }
export interface Tries { wrong: number; hint: boolean; revealed: boolean; at: number }
export interface Mistaken { wrongAt: number; clearedAt: number }
export interface ExamRecord { best: number; passedAt: number; xp: number; at: number }

export interface Progress {
  version: number;
  /** When the profile was last reset (epoch ms). Older facts are dropped on merge. */
  resetAt: number;
  solved: Record<string, Solve>;
  tries: Record<string, Tries>;
  mistakes: Record<string, Mistaken>;
  exams: Record<string, ExamRecord>;
  /** Epoch day to the last activity time on that day. */
  activeDays: Record<string, number>;
  reviewed: Record<string, number>;
}

export const empty = (): Progress => ({ version: VERSION, resetAt: 0, solved: {}, tries: {}, mistakes: {}, exams: {}, activeDays: {}, reviewed: {} });

export const emptyTries: Tries = { wrong: 0, hint: false, revealed: false, at: 0 };
export const emptyMistaken: Mistaken = { wrongAt: 0, clearedAt: 0 };
export const emptyExam: ExamRecord = { best: 0, passedAt: 0, xp: 0, at: 0 };

export const has = <T>(map: Record<string, T>, key: string) => Object.hasOwn(map, key);
export const get = <T>(map: Record<string, T>, key: string): T | undefined => (has(map, key) ? map[key] : undefined);

type Shape = Record<string, 'number' | 'boolean'>;

/** Reads stored JSON, filling in defaults. Throws on anything that is not progress. */
export function parse(text: string): Progress {
  const object = (v: unknown): Record<string, unknown> => {
    if (typeof v !== 'object' || v === null || Array.isArray(v)) throw new Error('not progress');
    return v as Record<string, unknown>;
  };
  const value = (v: unknown, type: 'number' | 'boolean', fallback?: number | boolean) => {
    if (v === undefined && fallback !== undefined) return fallback;
    if (typeof v !== type) throw new Error('not progress');
    return v;
  };
  const raw = object(JSON.parse(text));
  const records = <T>(name: string, shape: Shape, required: string[] = []): Record<string, T> =>
    Object.fromEntries(
      Object.entries(object(raw[name] ?? {})).map(([id, record]) => {
        const source = object(record);
        return [id, Object.fromEntries(Object.entries(shape).map(([key, type]) =>
          [key, value(source[key], type, required.includes(key) ? undefined : type === 'number' ? 0 : false)])) as T];
      }),
    );
  const times = (name: string): Record<string, number> =>
    Object.fromEntries(Object.entries(object(raw[name] ?? {})).map(([k, v]) => [k, value(v, 'number') as number]));
  return {
    version: value(raw.version, 'number', VERSION) as number,
    resetAt: value(raw.resetAt, 'number', 0) as number,
    solved: records('solved', { xp: 'number', penalty: 'number', at: 'number' }, ['xp', 'penalty', 'at']),
    tries: records('tries', { wrong: 'number', hint: 'boolean', revealed: 'boolean', at: 'number' }),
    mistakes: records('mistakes', { wrongAt: 'number', clearedAt: 'number' }),
    exams: records('exams', { best: 'number', passedAt: 'number', xp: 'number', at: 'number' }),
    activeDays: times('activeDays'),
    reviewed: times('reviewed'),
  };
}

export const stringify = (p: Progress) => JSON.stringify(p);

export function equal(a: unknown, b: unknown): boolean {
  if (a === b) return true;
  if (typeof a !== 'object' || typeof b !== 'object' || a === null || b === null) return false;
  const keys = Object.keys(a);
  return keys.length === Object.keys(b).length && keys.every((k) => Object.hasOwn(b, k) && equal((a as Record<string, unknown>)[k], (b as Record<string, unknown>)[k]));
}

function union<V>(a: Record<string, V>, b: Record<string, V>, combine: (p: V, q: V) => V): Record<string, V> {
  const out = new Map(Object.entries(a));
  for (const [k, v] of Object.entries(b)) out.set(k, out.has(k) ? combine(out.get(k)!, v) : v);
  return Object.fromEntries(out);
}

const filter = <V>(map: Record<string, V>, keep: (v: V) => boolean): Record<string, V> =>
  Object.fromEntries(Object.entries(map).filter(([, v]) => keep(v)));

/** Drops everything recorded at or before [resetAt]. */
function after(p: Progress, resetAt: number): Progress {
  if (resetAt <= 0) return p;
  return {
    version: p.version,
    resetAt,
    solved: filter(p.solved, (v) => v.at > resetAt),
    tries: filter(p.tries, (v) => v.at > resetAt),
    mistakes: filter(p.mistakes, (v) => Math.max(v.wrongAt, v.clearedAt) > resetAt),
    exams: filter(p.exams, (v) => v.at > resetAt),
    activeDays: filter(p.activeDays, (v) => v > resetAt),
    reviewed: filter(p.reviewed, (v) => v > resetAt),
  };
}

/** Pure, commutative and idempotent. */
export function merge(a: Progress, b: Progress): Progress {
  const reset = Math.max(a.resetAt, b.resetAt);
  const x = after(a, reset);
  const y = after(b, reset);
  return {
    version: Math.max(a.version, b.version),
    resetAt: reset,
    solved: union(x.solved, y.solved, (p, q) => ({ xp: Math.max(p.xp, q.xp), penalty: Math.min(p.penalty, q.penalty), at: Math.max(p.at, q.at) })),
    tries: union(x.tries, y.tries, (p, q) => ({ wrong: Math.max(p.wrong, q.wrong), hint: p.hint || q.hint, revealed: p.revealed || q.revealed, at: Math.max(p.at, q.at) })),
    mistakes: union(x.mistakes, y.mistakes, (p, q) => ({ wrongAt: Math.max(p.wrongAt, q.wrongAt), clearedAt: Math.max(p.clearedAt, q.clearedAt) })),
    exams: union(x.exams, y.exams, (p, q) => {
      const passes = [p.passedAt, q.passedAt].filter((t) => t > 0);
      return { best: Math.max(p.best, q.best), passedAt: passes.length ? Math.min(...passes) : 0, xp: Math.max(p.xp, q.xp), at: Math.max(p.at, q.at) };
    }),
    activeDays: union(x.activeDays, y.activeDays, Math.max),
    reviewed: union(x.reviewed, y.reviewed, Math.max),
  };
}
