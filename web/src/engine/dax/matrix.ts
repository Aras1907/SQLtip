/** A measure shown as a matrix: one row per value of a column, then the total. */
import { Context, Evaluator, type Filter } from './evaluate';
import { isDay, key, type Model, type ModelSpec, type Scalar } from './model';
import { parseMeasure, type Measure } from './parser';

export interface MeasureSource { name: string; dax: string }
export interface VisualFilter { column: string; values: (string | number)[] }
export interface Visual { rows?: string; filters?: VisualFilter[] }
export interface Matrix { rows: { label: string; value: Scalar }[]; total: Scalar }

export const parseSources = (sources: MeasureSource[] = []): Measure[] => sources.map((m) => ({ name: m.name, body: parseMeasure(m.dax).body }));

/** A value as the app shows it. */
export function formatDax(v: Scalar): string {
  if (v === null) return '(Blank)';
  if (typeof v === 'boolean') return v ? 'TRUE' : 'FALSE';
  if (typeof v === 'string') return v;
  if (isDay(v)) return v.day;
  if (!Number.isFinite(v)) return Number.isNaN(v) ? 'NaN' : v > 0 ? 'Infinity' : '-Infinity';
  const rounded = Math.round(v * 1e4) / 1e4;
  return String(rounded === 0 ? 0 : rounded);
}

/** Throws a DaxError. [source] is what the learner wrote: a whole measure. */
export function evaluate(model: Model, source: string, visual: Visual = {}, measures: MeasureSource[] = []): Matrix {
  const { name, body } = parseMeasure(source);
  const all = parseSources(measures);
  // A measure may not be defined in terms of itself; a new one with an existing name replaces it.
  if (name) all.push({ name, body });
  const evaluator = new Evaluator(model, all);
  evaluator.validate(body);
  const filters: Filter[] = (visual.filters ?? []).map((f) => ({ col: model.named(f.column), keys: new Set(f.values.map((v) => key(v))) }));
  const context = new Context(filters);
  const rows: Matrix['rows'] = [];
  if (visual.rows) {
    const col = model.named(visual.rows);
    const by = model.sortColumn(col);
    const table = model.tables[col.t];
    const seen = new Map<string, { value: Scalar; order: Scalar }>();
    for (const i of evaluator.visible(context, col.t)) {
      const value = table.rows[i][col.c];
      if (!seen.has(key(value))) seen.set(key(value), { value, order: table.rows[i][by.c] });
    }
    const rank = (v: Scalar) => (typeof v === 'number' ? v : 0);
    const text = (v: Scalar) => (isDay(v) ? v.day : String(v).toLowerCase());
    const sorted = [...seen.values()].sort((a, b) => (typeof a.order === 'number' ? rank(a.order) - rank(b.order) : text(a.order) < text(b.order) ? -1 : text(a.order) > text(b.order) ? 1 : 0));
    for (const { value } of sorted) {
      const result = evaluator.measure(body, new Context([...filters, { col, keys: new Set([key(value)]) }]));
      // As in a matrix, rows where the measure is BLANK are left out.
      if (result !== null) rows.push({ label: formatDax(value), value: result });
    }
  }
  return { rows, total: evaluator.measure(body, context) };
}

export { Model, type ModelSpec };
