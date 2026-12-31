/** content/progress-cases.json is shared with the Android app, to keep progress behaviour identical. */
import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { exam, exams, exercise, unit, units, type Track } from '../src/content';
import { empty, merge, parse, stringify, type Progress } from '../src/progress/progress';
import { Repository } from '../src/progress/repository';
import * as rules from '../src/progress/rules';

const cases = JSON.parse(readFileSync(new URL('../../content/progress-cases.json', import.meta.url), 'utf8'));
const read = (value: unknown) => parse(JSON.stringify(value));

describe('merge', () => {
  it.each<any>(cases.merge)('$name', (c) => {
    expect(merge(read(c.a), read(c.b))).toEqual(read(c.expected));
    expect(merge(read(c.b), read(c.a))).toEqual(read(c.expected));
  });

  it('is idempotent and commutative on random profiles', () => {
    let seed = 7;
    const next = (n: number) => (seed = (seed * 48271) % 2147483647) % n;
    const some = <T>(make: () => T) => Object.fromEntries(['a', 'b', 'c', 'd'].filter(() => next(2)).map((k) => [k, make()]));
    const time = () => 1 + next(99);
    const random = (): Progress => {
      const p = read({
        resetAt: next(4) === 0 ? time() : 0,
        solved: some(() => ({ xp: next(20), penalty: next(5), at: time() })),
        tries: some(() => ({ wrong: next(5), hint: !next(2), revealed: !next(2), at: time() })),
        mistakes: some(() => ({ wrongAt: time(), clearedAt: time() })),
        exams: some(() => ({ best: next(101), passedAt: next(2) ? time() : 0, xp: next(2) * 100, at: time() })),
        activeDays: some(time),
        reviewed: some(time),
      });
      return merge(p, p);
    };
    for (let i = 0; i < 300; i++) {
      const a = random();
      const b = random();
      const ab = merge(a, b);
      expect(merge(a, a)).toEqual(a);
      expect(merge(b, a)).toEqual(ab);
      expect(merge(ab, b)).toEqual(ab);
      expect(merge(ab, a)).toEqual(ab);
    }
  });
});

describe('rules', () => {
  it.each<any>(cases.rules)('$name', (c) => {
    const p = read(c.progress);
    const e = c.expect;
    const got: Record<string, () => unknown> = {
      xp: () => rules.xp(p),
      level: () => rules.level(rules.xp(p)),
      streak: () => rules.streak(p, c.today),
      longestStreak: () => rules.longestStreak(p),
      stars: () => Object.fromEntries(Object.keys(e.stars).map((id) => [id, rules.stars(p, unit(id)!)])),
      unlockedUnits: () => units.filter((u) => rules.unitUnlocked(p, u.id)).map((u) => u.id),
      unlockedExams: () => exams.filter((x) => rules.examUnlocked(p, x)).map((x) => x.id),
      badges: () => rules.badges(p).filter((b) => b.earned).map((b) => b.id),
      review: () => rules.reviewQueue(p),
      rank: () => rules.rank(rules.level(rules.xp(p))),
      current: () => Object.fromEntries(Object.keys(e.current).map((t) => [t, rules.current(p, t as Track)])),
      locks: () => Object.fromEntries(Object.keys(e.locks).map((id) => [id, rules.lockReason(p, id)])),
      chapters: () => Object.fromEntries(Object.keys(e.chapters).map((t) =>
        [t, rules.chapters(t as Track).map((ch) => `${ch.units.map((u) => u.id).join('+')} ${ch.exam?.id}`)])),
      quests: () => rules.quests(p, c.from, c.to).map((q) => `${q.title}: ${q.done}/${q.target}`),
    };
    for (const key of Object.keys(e)) expect(got[key](), key).toEqual(e[key]);
  });

  it.each<any>(cases.actions)('$name', (c) => {
    let p = empty();
    for (const s of c.steps) {
      const e = exercise(s.id)!;
      if (s.op === 'wrong') p = rules.recordWrong(p, s.id, s.now, s.day);
      else if (s.op === 'hint') p = rules.recordHint(p, s.id, s.now);
      else if (s.op === 'reveal') p = rules.recordReveal(p, s.id, s.now);
      else if (s.op === 'solved') p = rules.recordSolved(p, e, s.now, s.day);
      else if (s.op === 'replay') p = rules.recordReplay(p, e, { wrong: s.wrong ?? 0, hint: !!s.hint, revealed: !!s.revealed, solved: false }, s.now, s.day);
      else if (s.op === 'reviewCorrect') p = rules.recordReviewCorrect(p, e, s.now, s.day);
      else if (s.op === 'exam') p = rules.recordExam(p, exam(s.id)!, s.percent, s.now, s.day);
      else throw new Error(s.op);
    }
    expect(p).toEqual(read(c.expected));
  });
});

describe('the course switch', () => {
  it('is remembered on the device: kept across restart, reset and sign-out, never synced', () => {
    const map = new Map<string, string>();
    const store = { get: (k: string) => map.get(k) ?? null, put: (k: string, v: string | null) => void (v === null ? map.delete(k) : map.set(k, v)) };
    const repo = new Repository(store);
    expect(repo.track).toBe('sql');
    repo.track = 'analyst';
    repo.reset(1);
    repo.clear();
    expect(new Repository(store).track).toBe('analyst');
    expect(map.get('progress')).not.toContain('analyst');
  });
});

describe('the largest possible profile', () => {
  it('stays far below the 200000 characters the rules allow', () => {
    const ids = [...units.flatMap((u) => u.exercises), ...exams.flatMap((e) => e.questions)].map((e) => e.id);
    const at = 1_900_000_000_000;
    const all = <T>(value: T) => Object.fromEntries(ids.map((id) => [id, value]));
    const p: Progress = {
      version: 1,
      resetAt: at - 1,
      solved: all({ xp: 20, penalty: 1000, at }),
      tries: all({ wrong: 1000, hint: true, revealed: true, at }),
      mistakes: all({ wrongAt: at, clearedAt: at }),
      exams: Object.fromEntries(exams.map((e) => [e.id, { best: 100, passedAt: at, xp: 500, at }])),
      activeDays: Object.fromEntries(Array.from({ length: 1100 }, (_, i) => [20000 + i, at])),
      reviewed: all(at),
    };
    expect(stringify(p).length).toBeLessThan(100_000);
  });
});

describe('stored JSON', () => {
  it('reads what Android writes, with defaults left out', () => {
    const p = parse('{"solved":{"u01-1":{"xp":20,"penalty":0,"at":5}},"activeDays":{"100":5},"future":1}');
    expect([p.version, p.resetAt, p.solved['u01-1'].xp, p.activeDays['100']]).toEqual([1, 0, 20, 5]);
    expect(parse(stringify(p))).toEqual(p);
  });

  it('rejects what is not progress', () => {
    for (const bad of ['{oops', '[]', '{"solved":1}', '{"solved":{"a":{}}}', '{"activeDays":{"1":"x"}}']) expect(() => parse(bad), bad).toThrow();
  });
});
