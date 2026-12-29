/** Mirrors content/ at the top of the repository. See docs/CONTENT.md. */
import manifest from '../../content/manifest.json';
import datasetFile from '../../content/datasets.json';
import examFile from '../../content/exams.json';
import type { MeasureSource, VisualFilter } from './engine/dax/matrix';
import type { ModelSpec } from './engine/dax/model';
import { formatNumber } from './engine/numbers';
import { indices } from './engine/steps';

export interface Variant { id: string; sql: string }
export interface Dataset { id: string; description: string; schema: string; data: string; variants?: Variant[]; model?: ModelSpec }
export interface Option { text: string; why: string; correct?: boolean }
export type ExerciseType = 'write' | 'blank' | 'fix' | 'choice' | 'number' | 'dax' | 'build' | 'order';
/** A choice for one box of a "build" exercise. [sql] and [chart] feed the live preview. */
export interface SlotOption { text: string; why: string; sql?: string; chart?: ChartKind }
export interface Slot { id: string; label: string; options: SlotOption[] }
/** Which boxes of a "build" exercise name the chart type and axes, and which must have a drawable choice. */
export interface Preview { from: string; kind: string; x: string; y: string; need?: string[] }
export interface Step { text: string; why: string }
/** A typical wrong result of a "number" exercise, with what went wrong. */
export interface Trap { value: number; feedback: string; tolerance?: number }
export type ChartKind = 'bar' | 'line' | 'scatter' | 'histogram';
/** A chart drawn from a query on the exercise's dataset: label (or x) and value per row. [yMin] cuts the axis. */
export interface ChartSpec { kind: ChartKind; title: string; x: string; y: string; sql: string; yMin?: number }
/** The two courses. Unlocking works inside each one. */
export type Track = 'sql' | 'analyst' | 'powerbi';
export interface Exercise {
  id: string; type: ExerciseType; prompt: string; dataset?: string; solution?: string; ordered?: boolean; checkNames?: boolean;
  starter?: string; template?: string; blanks?: string[]; state?: string[]; planQuery?: string;
  require?: { pattern: string; message: string }; options?: Option[]; sql?: string; verify?: string; hint?: string; explain?: string;
  mistakes?: { pattern: string; feedback: string }[]; allowEmpty?: boolean;
  /** Number exercises: the expected value, how far off it may be and its unit ("%"). */
  answer?: number; tolerance?: number; unit?: string; traps?: Trap[];
  /** Query whose result is shown as a table of data to work with. */
  data?: string; chart?: ChartSpec;
  /** "dax": the matrix's row field, the filters on the visual and the measures the model already has. */
  rows?: string; filters?: VisualFilter[]; measures?: MeasureSource[];
  /** "build": the boxes, the accepted combinations (the first is shown as the solution) and an optional preview. */
  slots?: Slot[]; answers?: number[][]; preview?: Preview;
  /** "order": the steps in a right order, other right orders and the order shown at the start. */
  steps?: Step[]; orders?: number[][]; start?: number[];
}
export interface Card { text: string; example?: string; note?: string }
export interface Unit {
  id: string; title: string; card: Card; exercises: Exercise[]; track?: Track;
  /** Shown as a quiet note; never a lock. */
  advice?: string;
  /** Steps to try the same thing in Power BI Desktop. */
  tryIt?: string[];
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

/** A "build" or "order" answer (indices joined by commas) in words, one line per box or step. */
export function describe(e: Exercise, answer: string): string[] {
  const chosen = indices(answer);
  return e.type === 'build'
    ? e.slots!.map((s, i) => `${s.label}: ${s.options[chosen[i] ?? -1]?.text ?? '-'}`)
    : chosen.flatMap((i) => (e.steps![i] ? [e.steps![i].text] : [])).map((text, i) => `${i + 1}. ${text}`);
}

/** The reference answer as text, for "show solution" and exam review. */
export function answerText(e: Exercise): string {
  if (e.type === 'choice') return e.options!.find((o) => o.correct)!.text;
  if (e.type === 'build') return describe(e, e.answers![0].join()).join('\n');
  if (e.type === 'order') return describe(e, e.steps!.map((_, i) => i).join()).join('\n');
  if (e.type !== 'number') return e.solution ?? '';
  const unit = !e.unit ? '' : e.unit === '%' ? '%' : ` ${e.unit}`;
  return formatNumber(e.answer!) + unit;
}
