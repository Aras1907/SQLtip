/** Mirrors content/ at the top of the repository. See docs/CONTENT.md. */
import manifest from '../../content/manifest.json';
import datasetFile from '../../content/datasets.json';
import examFile from '../../content/exams.json';
import { formatNumber } from './engine/numbers';

export interface Variant { id: string; sql: string }
export interface Dataset { id: string; description: string; schema: string; data: string; variants?: Variant[] }
export interface Option { text: string; why: string; correct?: boolean }
export type ExerciseType = 'write' | 'blank' | 'fix' | 'choice' | 'number';
/** A typical wrong result of a "number" exercise, with what went wrong. */
export interface Trap { value: number; feedback: string; tolerance?: number }
export type ChartKind = 'bar' | 'line' | 'scatter' | 'histogram';
/** A chart drawn from a query on the exercise's dataset: label (or x) and value per row. [yMin] cuts the axis. */
export interface ChartSpec { kind: ChartKind; title: string; x: string; y: string; sql: string; yMin?: number }
/** The two courses. Unlocking works inside each one. */
export type Track = 'sql' | 'analyst';
export interface Exercise {
  id: string; type: ExerciseType; prompt: string; dataset?: string; solution?: string; ordered?: boolean; checkNames?: boolean;
  starter?: string; template?: string; blanks?: string[]; state?: string[]; planQuery?: string;
  require?: { pattern: string; message: string }; options?: Option[]; sql?: string; verify?: string; hint?: string; explain?: string;
  mistakes?: { pattern: string; feedback: string }[]; allowEmpty?: boolean;
  /** Number exercises: the expected value, how far off it may be and its unit ("%"). */
  answer?: number; tolerance?: number; unit?: string; traps?: Trap[];
  /** Query whose result is shown as a table of data to work with. */
  data?: string; chart?: ChartSpec;
}
export interface Card { text: string; example: string; note?: string }
export interface Unit {
  id: string; title: string; card: Card; exercises: Exercise[]; track?: Track;
  /** Shown as a quiet note; never a lock. */
  advice?: string;
}
export interface Exam { id: string; title: string; minutes: number; passPercent: number; units: string[]; xp: number; questions: Exercise[]; track?: Track }

const unitFiles = import.meta.glob('../../content/units/*.json', { eager: true, import: 'default' }) as Record<string, Unit>;

export const units: Unit[] = manifest.units.map((path) => unitFiles[`../../content/${path}`]);
export const exams = examFile.exams as Exam[];
export const datasets = new Map<string, Dataset>((datasetFile.datasets as Dataset[]).map((d) => [d.id, d]));

const byId = new Map<string, Exercise>(
  [...units.flatMap((u) => u.exercises), ...exams.flatMap((e) => e.questions)].map((e) => [e.id, e]),
);

export const exercise = (id: string) => byId.get(id);
export const unit = (id: string) => units.find((u) => u.id === id);
export const exam = (id: string) => exams.find((e) => e.id === id);
export const trackOf = (x: Unit | Exam): Track => x.track ?? 'sql';
export const unitsOf = (track: Track) => units.filter((u) => trackOf(u) === track);
export const examsOf = (track: Track) => exams.filter((e) => trackOf(e) === track);
export const datasetOf = (e: Exercise) => datasets.get(e.dataset ?? 'shop')!;

export function assemble(e: Exercise, filled: string[]): string {
  const parts = (e.template ?? '').split('___');
  return parts.map((p, i) => (i < parts.length - 1 ? p + (filled[i] ?? '') : p)).join('');
}

/** The reference answer as text, for "show solution" and exam review. */
export function answerText(e: Exercise): string {
  if (e.type === 'choice') return e.options!.find((o) => o.correct)!.text;
  if (e.type !== 'number') return e.solution ?? '';
  const unit = !e.unit ? '' : e.unit === '%' ? '%' : ` ${e.unit}`;
  return formatNumber(e.answer!) + unit;
}
