/** XP, levels, streaks, stars, unlocking and badges: all pure functions of Progress. */
import { exam, examsOf, exercise, trackOf, unit, units, unitsOf, type Exam, type Exercise, type ExerciseType, type Track, type Unit } from '../content';
import { emptyExam, emptyMistaken, emptyTries, get, has, type Progress } from './progress';

export const HINT_COST = 5;
export const REVIEW_XP = 5;
export const REVIEW_SIZE = 5;
export const REVEAL_AFTER = 3;

export const baseXp = (type: ExerciseType) => ({ write: 20, dax: 20, fix: 15, number: 15, blank: 10, build: 10, order: 10, choice: 5 })[type];

const withKey = <T>(map: Record<string, T>, key: string | number, value: T): Record<string, T> => ({ ...map, [key]: value });

export function recordWrong(p: Progress, id: string, now: number, day: number): Progress {
  const t = get(p.tries, id) ?? emptyTries;
  const m = get(p.mistakes, id) ?? emptyMistaken;
  // Wrong tries after solving do not change the stored result.
  const tries = has(p.solved, id) ? p.tries : withKey(p.tries, id, { ...t, wrong: t.wrong + 1, at: now });
  return { ...p, tries, mistakes: withKey(p.mistakes, id, { ...m, wrongAt: now }), activeDays: withKey(p.activeDays, day, now) };
}

export function recordHint(p: Progress, id: string, now: number): Progress {
  return { ...p, tries: withKey(p.tries, id, { ...(get(p.tries, id) ?? emptyTries), hint: true, at: now }) };
}

export function recordReveal(p: Progress, id: string, now: number): Progress {
  return {
    ...p,
    tries: withKey(p.tries, id, { ...(get(p.tries, id) ?? emptyTries), revealed: true, at: now }),
    mistakes: withKey(p.mistakes, id, { ...(get(p.mistakes, id) ?? emptyMistaken), wrongAt: now }),
  };
}

/** One exercise in a round of a level that was already finished. Kept while the lesson is open, never stored. */
export interface Attempt { wrong: number; hint: boolean; revealed: boolean; solved: boolean }
export const freshAttempt: Attempt = { wrong: 0, hint: false, revealed: false, solved: false };

type Help = Pick<Attempt, 'wrong' | 'hint' | 'revealed'>;
const earned = (e: Exercise, t: Help) => (t.revealed ? 0 : t.hint ? Math.max(0, baseXp(e.type) - HINT_COST) : baseXp(e.type));
const penaltyOf = (t: Help) => t.wrong + (t.hint ? 1 : 0) + (t.revealed ? 3 : 0);

/** The first solve. Solving again in the same round changes nothing; a new round goes through [recordReplay]. */
export function recordSolved(p: Progress, e: Exercise, now: number, day: number): Progress {
  const active = { ...p, activeDays: withKey(p.activeDays, day, now) };
  if (has(p.solved, e.id)) return active;
  const t = get(p.tries, e.id) ?? emptyTries;
  return { ...active, solved: withKey(active.solved, e.id, { xp: earned(e, t), penalty: penaltyOf(t), at: now }) };
}

/** Solved again in a new round: the better result counts, as in [merge], so a worse round loses nothing. */
export function recordReplay(p: Progress, e: Exercise, attempt: Attempt, now: number, day: number): Progress {
  const old = get(p.solved, e.id);
  if (!old) return recordSolved(p, e, now, day);
  const best = { xp: Math.max(old.xp, earned(e, attempt)), penalty: Math.min(old.penalty, penaltyOf(attempt)), at: old.at };
  return { ...p, solved: withKey(p.solved, e.id, best), activeDays: withKey(p.activeDays, day, now) };
}

export function recordReviewCorrect(p: Progress, e: Exercise, now: number, day: number): Progress {
  const m = get(p.mistakes, e.id) ?? emptyMistaken;
  return {
    ...p,
    mistakes: withKey(p.mistakes, e.id, { ...m, clearedAt: Math.max(now, m.wrongAt) }),
    reviewed: has(p.reviewed, e.id) ? p.reviewed : withKey(p.reviewed, e.id, now),
    activeDays: withKey(p.activeDays, day, now),
  };
}

export function recordExam(p: Progress, exam: Exam, percent: number, now: number, day: number): Progress {
  const old = get(p.exams, exam.id) ?? emptyExam;
  const pass = percent >= exam.passPercent;
  const wasPassed = old.passedAt > 0;
  const record = {
    best: Math.max(old.best, percent),
    passedAt: wasPassed ? old.passedAt : pass ? now : 0,
    xp: wasPassed || pass ? exam.xp : 0,
    at: now,
  };
  return { ...p, exams: withKey(p.exams, exam.id, record), activeDays: withKey(p.activeDays, day, now) };
}

export function reviewQueue(p: Progress): string[] {
  return Object.entries(p.mistakes)
    .filter(([id, m]) => m.wrongAt > m.clearedAt && exercise(id))
    .sort(([a, x], [b, y]) => x.wrongAt - y.wrongAt || (a < b ? -1 : a > b ? 1 : 0))
    .slice(0, REVIEW_SIZE)
    .map(([id]) => id);
}

const sum = (values: number[]) => values.reduce((a, b) => a + b, 0);

export const xp = (p: Progress) =>
  sum(Object.values(p.solved).map((s) => s.xp)) + sum(Object.values(p.exams).map((e) => e.xp)) + Object.keys(p.reviewed).length * REVIEW_XP;

/** Level n starts at 25·n·(n−1) XP: 0, 50, 150, 300, ... */
export const levelStart = (level: number) => 25 * level * (level - 1);

export function level(points: number): number {
  let n = 1;
  while (levelStart(n + 1) <= points) n++;
  return n;
}

const daySet = (p: Progress) => new Set(Object.keys(p.activeDays).map(Number));

/** Days in a row ending today, or yesterday if nothing has been done yet today. */
export function streak(p: Progress, today: number): number {
  const days = daySet(p);
  let d = days.has(today) ? today : today - 1;
  let n = 0;
  while (days.has(d)) {
    n++;
    d--;
  }
  return n;
}

export function longestStreak(p: Progress): number {
  const days = daySet(p);
  let best = 0;
  for (const d of days) {
    if (days.has(d - 1)) continue;
    let n = 1;
    while (days.has(d + n)) n++;
    best = Math.max(best, n);
  }
  return best;
}

export const solvedCount = (p: Progress, u: Unit) => u.exercises.filter((e) => has(p.solved, e.id)).length;
export const complete = (p: Progress, u: Unit) => u.exercises.every((e) => has(p.solved, e.id));

/** 0 until complete, then 1 to 3 depending on wrong tries and help used. */
export function stars(p: Progress, u: Unit): number {
  if (!complete(p, u)) return 0;
  return starsFor(sum(u.exercises.map((e) => p.solved[e.id].penalty)), u.exercises.length);
}

const starsFor = (penalty: number, size: number) => (penalty <= 1 ? 3 : penalty <= size ? 2 : 1);

/** The stars of one finished round, whatever the best result is. */
export const roundStars = (attempts: Attempt[]) => starsFor(sum(attempts.map(penaltyOf)), attempts.length);

export const passed = (p: Progress, examId: string) => (get(p.exams, examId)?.passedAt ?? 0) > 0;

/** Each track unlocks on its own: its first unit is always open. */
export function unitUnlocked(p: Progress, unitId: string): boolean {
  const target = unit(unitId);
  if (!target) return false;
  const list = unitsOf(trackOf(target));
  const index = list.indexOf(target);
  if (index === 0) return true;
  const previous = list[index - 1];
  if (!complete(p, previous)) return false;
  // An exam that ends with the previous unit gates this one.
  return examsOf(trackOf(target)).filter((e) => e.units.at(-1) === previous.id).every((e) => passed(p, e.id));
}

export function examUnlocked(p: Progress, exam: Exam): boolean {
  const exams = examsOf(trackOf(exam));
  return (
    exams.slice(0, exams.indexOf(exam)).every((e) => passed(p, e.id)) &&
    exam.units.every((id) => {
      const u = units.find((x) => x.id === id);
      return !!u && complete(p, u);
    })
  );
}

export interface Badge { id: string; title: string; description: string; earned: boolean }

export function badges(p: Progress): Badge[] {
  const solved = Object.keys(p.solved).length;
  const best = longestStreak(p);
  const badge = (id: string, title: string, description: string, earned: boolean) => ({ id, title, description, earned });
  return [
    badge('first', 'First query', 'Solve your first exercise', solved >= 1),
    badge('twenty_five', 'Warming up', 'Solve 25 exercises', solved >= 25),
    badge('sixty', 'Query machine', 'Solve 60 exercises', solved >= 60),
    badge('flawless', 'Flawless', 'Earn 3 stars on a unit', units.some((u) => stars(p, u) === 3)),
    badge('streak3', 'Habit', 'Practise 3 days in a row', best >= 3),
    badge('streak7', 'Dedicated', 'Practise 7 days in a row', best >= 7),
    badge('comeback', 'Comeback', 'Fix a past mistake in daily review', Object.keys(p.reviewed).length > 0),
    badge('pro', 'SQL Pro', 'Pass the Pro exam', passed(p, 'pro')),
    badge('analyst', 'Analyst', 'Pass the Analyst I exam', passed(p, 'analyst-1')),
    badge('analyst_pro', 'Analyst Pro', 'Pass the Analyst Pro exam', passed(p, 'analyst-pro')),
    badge('bi', 'Report builder', 'Pass the Power BI I exam', passed(p, 'bi-1')),
    badge('bi_pro', 'Power BI Pro', 'Pass the Power BI Pro exam', passed(p, 'bi-pro')),
  ];
}

/** A small goal for today, derived from Progress; it stores nothing and earns no XP. */
export interface Quest { id: string; title: string; done: number; target: number }

/** Levels of the map that end in one exam. */
export interface Chapter { units: Unit[]; exam: Exam | null }

/** A track as the map shows it: runs of units, each closed by the exam that follows them. */
export function chapters(track: Track): Chapter[] {
  const exams = examsOf(track);
  const out: Chapter[] = [];
  let list: Unit[] = [];
  for (const u of unitsOf(track)) {
    list.push(u);
    for (const e of exams.filter((x) => x.units.at(-1) === u.id)) {
      out.push({ units: list, exam: e });
      list = [];
    }
  }
  if (list.length) out.push({ units: list, exam: null });
  return out;
}

/** The unit or exam to play next on a track, or null when the track is done. */
export function current(p: Progress, track: Track): string | null {
  for (const chapter of chapters(track)) {
    const open = chapter.units.find((u) => !complete(p, u) && unitUnlocked(p, u.id));
    if (open) return open.id;
    if (chapter.exam && !passed(p, chapter.exam.id) && examUnlocked(p, chapter.exam)) return chapter.exam.id;
  }
  return null;
}

const boss = (e: Exam) => `Beat the ${e.title.replace(/ exam$/, '')} boss to unlock.`;

/** Why a unit or exam is locked, or null if it is open. */
export function lockReason(p: Progress, id: string): string | null {
  const u = unit(id);
  if (u) {
    if (unitUnlocked(p, id)) return null;
    const list = unitsOf(trackOf(u));
    const previous = list[list.indexOf(u) - 1];
    if (!complete(p, previous)) return `Finish ${previous.title} to unlock.`;
    return boss(examsOf(trackOf(u)).find((e) => e.units.at(-1) === previous.id && !passed(p, e.id))!);
  }
  const e = exam(id);
  if (!e || examUnlocked(p, e)) return null;
  const list = examsOf(trackOf(e));
  const earlier = list.slice(0, list.indexOf(e)).find((x) => !passed(p, x.id));
  if (earlier) return boss(earlier);
  const open = e.units.map((x) => unit(x)!).find((x) => !complete(p, x))!;
  return `Finish ${open.title} to unlock.`;
}

/** XP earned by the solved exercises of a unit. */
export const unitXp = (p: Progress, u: Unit) => sum(u.exercises.map((e) => get(p.solved, e.id)?.xp ?? 0));

/** The smallest number of right answers that reaches the pass mark. */
export const needed = (e: Exam) => Math.floor((e.passPercent * e.questions.length + 99) / 100);

export function rank(n: number): string {
  if (n >= 12) return 'Grandmaster';
  if (n >= 10) return 'Data Sage';
  if (n >= 7) return 'Join Ranger';
  if (n >= 5) return 'Query Crafter';
  if (n >= 3) return 'Row Scout';
  return 'Rookie';
}

/** Today's quests. [from] (inclusive) and [to] (exclusive) are the bounds of the local day in epoch ms. */
export function quests(p: Progress, from: number, to: number): Quest[] {
  const today = (at: number) => at >= from && at < to;
  const solved = Object.values(p.solved).filter((s) => today(s.at));
  const flawless = solved.filter((s) => s.penalty === 0).length;
  const left = sum(units.map((u) => u.exercises.length - solvedCount(p, u)));
  const fixed = Object.values(p.mistakes).filter((m) => today(m.clearedAt)).length;
  const earned = sum(solved.map((s) => s.xp)) + sum(Object.values(p.exams).filter((e) => today(e.passedAt)).map((e) => e.xp))
    + Object.values(p.reviewed).filter(today).length * REVIEW_XP;
  const solve = Math.min(5, left + solved.length);
  const clean = Math.min(3, left + flawless);
  const list: Quest[] = [
    { id: 'solve', title: `Solve ${solve} ${solve === 1 ? 'exercise' : 'exercises'}`, done: Math.min(solved.length, solve), target: solve },
    { id: 'clean', title: `Solve ${clean} without a mistake or hint`, done: Math.min(flawless, clean), target: clean },
  ];
  if (fixed > 0 || (earned < 50 && reviewQueue(p).length > 0)) {
    list.push({ id: 'fix', title: 'Fix a past mistake in daily review', done: Math.min(fixed, 1), target: 1 });
  } else if (left > 0 || earned >= 50) list.push({ id: 'xp', title: 'Earn 50 XP', done: Math.min(earned, 50), target: 50 });
  return list.filter((q) => q.target > 0);
}
