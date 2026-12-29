/** The data model a measure is evaluated on: tables and many-to-one, single-direction relationships. */
export interface Day { day: string }
export type Scalar = number | string | boolean | Day | null;
export type ColumnType = 'number' | 'text' | 'date';

export interface ModelSpec {
  relationships: { from: string; to: string }[];
  dateTable?: string;
  dateColumns?: string[];
  sortBy?: Record<string, string>;
}

export interface Table { name: string; columns: string[]; types: ColumnType[]; rows: Scalar[][] }
export interface Column { t: number; c: number }
export interface Relationship { from: Column; to: Column }

export const isDay = (v: Scalar): v is Day => typeof v === 'object' && v !== null;

/** Text compares without case, as in DAX. */
export const key = (v: Scalar): string =>
  v === null ? '~' : typeof v === 'string' ? `s${v.toLowerCase()}` : isDay(v) ? `d${v.day}` : `${v}`;

const columnName = /^([^[\]]+)\[([^[\]]+)\]$/;

export class Model {
  readonly relationships: Relationship[];
  readonly date?: Column;
  private indexes = new Map<string, Map<string, number[]>>();
  private sorts = new Map<string, Column>();

  constructor(readonly tables: Table[], spec: ModelSpec) {
    const dates = new Set(spec.dateColumns ?? []);
    for (const table of tables) {
      table.types = table.columns.map((name, c) => {
        if (dates.has(`${table.name}[${name}]`)) {
          for (const row of table.rows) if (typeof row[c] === 'string') row[c] = { day: row[c] as string };
          return 'date';
        }
        return typeof table.rows.find((r) => r[c] !== null)?.[c] === 'string' ? 'text' : 'number';
      });
    }
    this.relationships = spec.relationships.map((r) => ({ from: this.named(r.from), to: this.named(r.to) }));
    if (spec.dateTable) this.date = this.named(spec.dateTable);
    for (const [column, by] of Object.entries(spec.sortBy ?? {})) {
      const at = this.named(column);
      this.sorts.set(`${at.t}.${at.c}`, this.named(by));
    }
  }

  table(name: string): number {
    const wanted = name.toLowerCase();
    return this.tables.findIndex((t) => t.name.toLowerCase() === wanted);
  }

  column(t: number, name: string): number {
    const wanted = name.toLowerCase();
    return this.tables[t].columns.findIndex((c) => c.toLowerCase() === wanted);
  }

  /** `Table[Column]` from the content, which must exist. */
  named(text: string): Column {
    const match = columnName.exec(text);
    const t = match ? this.table(match[1]) : -1;
    const c = t < 0 ? -1 : this.column(t, match![2]);
    if (c < 0) throw new Error(`no column ${text}`);
    return { t, c };
  }

  title(col: Column) {
    return `${this.tables[col.t].name}[${this.tables[col.t].columns[col.c]}]`;
  }

  sortColumn(col: Column): Column {
    return this.sorts.get(`${col.t}.${col.c}`) ?? col;
  }

  /** Row numbers by value of one column. */
  index(col: Column): Map<string, number[]> {
    const id = `${col.t}.${col.c}`;
    let index = this.indexes.get(id);
    if (!index) {
      index = new Map();
      for (const [i, row] of this.tables[col.t].rows.entries()) {
        const k = key(row[col.c]);
        const list = index.get(k);
        if (list) list.push(i);
        else index.set(k, [i]);
      }
      this.indexes.set(id, index);
    }
    return index;
  }

  /** The table and every table on the one side of its relationships, directly or through others. */
  expanded(t: number): number[] {
    const out = [t];
    for (let i = 0; i < out.length; i++) {
      for (const r of this.relationships) if (r.from.t === out[i] && !out.includes(r.to.t)) out.push(r.to.t);
    }
    return out;
  }

  /** The row of a one-side table that belongs to [row] of [t], following relationships. */
  related(t: number, row: number, target: number): number | undefined {
    if (t === target) return row;
    for (const r of this.relationships) {
      if (r.from.t !== t || !this.expanded(r.to.t).includes(target)) continue;
      const match = this.index(r.to).get(key(this.tables[t].rows[row][r.from.c]))?.[0];
      return match === undefined ? undefined : this.related(r.to.t, match, target);
    }
    return undefined;
  }
}
