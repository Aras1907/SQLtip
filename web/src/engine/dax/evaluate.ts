/** Evaluates a measure in a filter context, following DAX where the course relies on it. */
import { addMonths, dayNumber, isMonthEnd, isMonthStart, isoOf, monthEnd, monthStart } from './dates';
import { closestName, DaxError, unsupported } from './errors';
import { isDay, key, type Column, type Model, type Scalar } from './model';
import type { Measure, Node } from './parser';

/** A filter on one column, or on the rows of a table and everything related to it. */
export type Filter =
  | { col: Column; keys: Set<string> }
  | { t: number; rows: Set<number>; without: number[] };

export class Context {
  readonly cache = new Map<number, number[]>();
  constructor(readonly filters: Filter[] = []) {}
}

/** Whole rows of a model table ([base] set), or distinct values of some columns. */
interface TableValue { base: number | null; columns: Column[]; rows: number[]; tuples: Scalar[][] }
type Value = Scalar | TableValue;
interface RowContext { table: TableValue; i: number }

interface Scope { ctx: Context; rows: RowContext[]; vars: Map<string, Value> }

const MAX_STEPS = 3_000_000;
const MAX_DEPTH = 40;

const isTable = (v: Value): v is TableValue => typeof v === 'object' && v !== null && 'base' in v;
const sameColumn = (a: Column, b: Column) => a.t === b.t && a.c === b.c;
const sizeOf = (t: TableValue) => (t.base === null ? t.tuples.length : t.rows.length);

const supported = ['SUM', 'AVERAGE', 'MIN', 'MAX', 'COUNTROWS', 'DISTINCTCOUNT', 'DIVIDE', 'CALCULATE', 'FILTER', 'ALL', 'REMOVEFILTERS',
  'KEEPFILTERS', 'VALUES', 'SUMX', 'AVERAGEX', 'RELATED', 'RANKX', 'IF', 'SWITCH', 'BLANK', 'ISBLANK', 'HASONEVALUE', 'SELECTEDVALUE',
  'TOTALYTD', 'SAMEPERIODLASTYEAR', 'DATEADD', 'NOT', 'TRUE', 'FALSE'];
/** Real DAX functions outside the subset, so they are never called mistakes. */
const real = new Set(('ABS ADDCOLUMNS ALLEXCEPT ALLNOBLANKROW ALLSELECTED AND APPROXIMATEDISTINCTCOUNT AVERAGEA CALCULATETABLE CALENDAR CALENDARAUTO CEILING '
  + 'CLOSINGBALANCEMONTH COALESCE COMBINEVALUES CONCATENATE CONCATENATEX CONTAINS CONTAINSSTRING CONVERT COUNT COUNTA COUNTAX COUNTBLANK COUNTX '
  + 'CROSSFILTER CROSSJOIN CURRENCY DATATABLE DATE DATEDIFF DATESBETWEEN DATESINPERIOD DATESMTD DATESQTD DATESYTD DATEVALUE DAY DISTINCT EARLIER '
  + 'EARLIEST EDATE ENDOFMONTH ENDOFQUARTER ENDOFYEAR EOMONTH ERROR EVEN EXACT EXCEPT EXP FACT FIND FIRSTDATE FIRSTNONBLANK FIXED FLOOR FORMAT '
  + 'GENERATE GENERATESERIES GEOMEAN GROUPBY HASONEFILTER HOUR IFERROR INDEX INT INTERSECT ISCROSSFILTERED ISEMPTY ISERROR ISFILTERED ISINSCOPE '
  + 'ISNUMBER ISONORAFTER ISSELECTEDMEASURE ISTEXT LASTDATE LASTNONBLANK LEFT LEN LN LOG LOOKUPVALUE LOWER MAXA MAXX MEDIAN MEDIANX MID MINA MINX '
  + 'MINUTE MOD MONTH MROUND NATURALINNERJOIN NATURALLEFTOUTERJOIN NEXTDAY NEXTMONTH NEXTQUARTER NEXTYEAR NOW ODD OFFSET OPENINGBALANCEMONTH OR '
  + 'PARALLELPERIOD PATH PERCENTILE PERCENTILEX POWER PREVIOUSDAY PREVIOUSMONTH PREVIOUSQUARTER PREVIOUSYEAR PRODUCT PRODUCTX QUARTER QUOTIENT RAND '
  + 'RANDBETWEEN RANK RELATEDTABLE REPLACE REPT RIGHT ROUND ROUNDDOWN ROUNDUP ROW ROWNUMBER SEARCH SECOND SELECTCOLUMNS SELECTEDMEASURE SIGN SQRT '
  + 'STARTOFMONTH STARTOFQUARTER STARTOFYEAR STDEV.P STDEV.S STDEVX.P STDEVX.S SUBSTITUTE SUBSTITUTEWITHINDEX SUMMARIZE SUMMARIZECOLUMNS TIME '
  + 'TODAY TOPN TOTALMTD TOTALQTD TREATAS TRIM TRUNC UNICHAR UNION UPPER USERELATIONSHIP USERNAME USERPRINCIPALNAME VALUE VAR.P VAR.S WEEKDAY '
  + 'WEEKNUM WINDOW XIRR XNPV YEAR YEARFRAC').split(' '));

const naked = (name: string) => new DaxError('NAKED_COLUMN',
  `\`${name}\` has many values here, and a measure must return one. Combine them into one, for example with \`SUM\`, \`MIN\` or \`COUNTROWS\`.`);
const general = (message: string) => new DaxError('DAX_ERROR', message);

export class Evaluator {
  private steps = 0;
  private depth = 0;
  private byName = new Map<string, Measure>();

  constructor(private model: Model, measures: Measure[] = []) {
    for (const m of measures) this.byName.set(m.name.toLowerCase(), m);
  }

  private step(n = 1) {
    if ((this.steps += n) > MAX_STEPS) throw new DaxError('TIMEOUT', 'Stopped: this measure takes too long. Check for a function such as SUMX inside another one, both going through a large table.');
  }

  /** Reports unknown names anywhere in a measure, as DAX does before anything is calculated. */
  validate(node: Node, vars: Set<string> = new Set()) {
    if (++this.depth > 200) throw unsupported('nesting this deep');
    const all = (nodes: (Node | null)[], v = vars) => nodes.forEach((n) => n && this.validate(n, v));
    switch (node.kind) {
      case 'column': if (!this.isMeasure(node)) this.columnNamed(node.table, node.name); break;
      case 'name':
        if (!this.byName.has(node.name.toLowerCase()) && !this.model.tables.some((_, t) => this.model.column(t, node.name) >= 0)) throw this.unknownMeasure(node.name);
        break;
      case 'ref': if (!vars.has(node.name.toLowerCase()) && this.model.table(node.name) < 0) this.value(node, { ctx: new Context(), rows: [], vars: new Map() }); break;
      case 'unary': this.validate(node.value, vars); break;
      case 'binary': all([node.left, node.right]); break;
      case 'in': all([node.value, ...(Array.isArray(node.list) ? node.list : [node.list])]); break;
      case 'vars': {
        const inner = new Set(vars);
        for (const { name, value } of node.vars) {
          this.validate(value, inner);
          inner.add(name);
        }
        this.validate(node.body, inner);
        break;
      }
      case 'call':
        if (!supported.includes(node.fn)) this.unknownFunction(node.fn);
        // The last words of these name a period or an order, not a table.
        all(node.fn === 'DATEADD' ? node.args.slice(0, 2) : node.fn === 'RANKX' ? node.args.slice(0, 3) : node.args);
        break;
    }
    this.depth--;
  }

  /** The value of a measure in a filter context. */
  measure(body: Node, ctx: Context): Scalar {
    return this.scalar(body, { ctx, rows: [], vars: new Map() });
  }

  /* Visibility: which rows of a table a filter context leaves. */

  private restricted(ctx: Context, t: number): boolean {
    return ctx.filters.some((f) => ('col' in f ? f.col.t === t : f.t === t || (!f.without.includes(t) && this.model.expanded(f.t).includes(t))))
      || this.model.relationships.some((r) => r.from.t === t && this.restricted(ctx, r.to.t));
  }

  visible(ctx: Context, t: number): number[] {
    const cached = ctx.cache.get(t);
    if (cached) return cached;
    const table = this.model.tables[t];
    const own = ctx.filters.filter((f): f is Extract<Filter, { col: Column }> => 'col' in f && f.col.t === t);
    const whole = ctx.filters.filter((f): f is Extract<Filter, { rows: Set<number> }> => !('col' in f));
    // Start from the narrowest filter, so that a single row is found without reading the table.
    let best: number[] | null = null;
    let size = table.rows.length;
    for (const f of own) {
      const index = this.model.index(f.col);
      let n = 0;
      for (const k of f.keys) n += index.get(k)?.length ?? 0;
      if (n < size) {
        size = n;
        best = [];
        for (const k of f.keys) for (const i of index.get(k) ?? []) best.push(i);
        best.sort((a, b) => a - b);
      }
    }
    let rows = best ?? table.rows.map((_, i) => i);
    this.step(rows.length + 1);
    rows = rows.filter((i) => own.every((f) => f.keys.has(key(table.rows[i][f.col.c]))) && whole.every((f) => f.t !== t || f.rows.has(i)));
    for (const r of this.model.relationships) {
      if (r.from.t !== t || !this.restricted(ctx, r.to.t)) continue;
      const allowed = new Set(this.visible(ctx, r.to.t).map((i) => key(this.model.tables[r.to.t].rows[i][r.to.c])));
      rows = rows.filter((i) => allowed.has(key(table.rows[i][r.from.c])));
    }
    // A filter on whole fact rows also narrows the tables they point to.
    for (const f of whole) {
      if (f.t === t || f.without.includes(t) || !this.model.expanded(f.t).includes(t)) continue;
      const reached = new Set<number>();
      this.step(f.rows.size);
      for (const i of f.rows) {
        const at = this.model.related(f.t, i, t);
        if (at !== undefined) reached.add(at);
      }
      rows = rows.filter((i) => reached.has(i));
    }
    ctx.cache.set(t, rows);
    return rows;
  }

  private cell(col: Column, row: number) {
    return this.model.tables[col.t].rows[row][col.c];
  }

  /** The distinct combinations of some columns of one table among [rows]. */
  private distinct(columns: Column[], rows: number[]): TableValue {
    const seen = new Set<string>();
    const tuples: Scalar[][] = [];
    this.step(rows.length);
    for (const i of rows) {
      const tuple = columns.map((c) => this.cell(c, i));
      const id = tuple.map(key).join('\u0001');
      if (!seen.has(id)) {
        seen.add(id);
        tuples.push(tuple);
      }
    }
    return { base: null, columns, rows: [], tuples };
  }

  private baseTable(t: number, rows: number[]): TableValue {
    return { base: t, columns: this.model.tables[t].columns.map((_, c) => ({ t, c })), rows, tuples: [] };
  }

  /* Names. */

  private tableNamed(name: string): number {
    const t = this.model.table(name);
    if (t >= 0) return t;
    const guess = closestName(name, this.model.tables.map((x) => x.name));
    throw new DaxError('UNKNOWN_TABLE', `There is no table called \`${name}\`.${guess ? ` Did you mean \`${guess}\`?` : ''}`);
  }

  private columnNamed(table: string, name: string): Column {
    const t = this.tableNamed(table);
    const c = this.model.column(t, name);
    if (c >= 0) return { t, c };
    const guess = closestName(name, this.model.tables[t].columns);
    const owners = this.model.tables.filter((x, i) => this.model.column(i, name) >= 0).map((x) => `\`${x.name}\``);
    throw new DaxError('UNKNOWN_COLUMN', `\`${this.model.tables[t].name}\` has no column \`${name}\`.`
      + (guess ? ` Did you mean \`${guess}\`?` : owners.length ? ` It is in ${owners.join(', ')}.` : ''));
  }

  private column(node: Node | null | undefined, fn: string): Column {
    if (node?.kind === 'column') {
      if (this.model.table(node.table) >= 0 && this.byName.has(node.name.toLowerCase()) && this.model.column(this.model.table(node.table), node.name) < 0) {
        throw general(`\`${fn}\` needs a column, and \`${node.name}\` is a measure.`);
      }
      return this.columnNamed(node.table, node.name);
    }
    if (node?.kind === 'name') throw general(`\`${fn}\` needs a column written with its table, as in \`Sales[Amount]\`.`);
    const hint = fn === 'SUM' || fn === 'AVERAGE' ? ` To calculate row by row, use \`${fn}X\`.` : '';
    throw general(`\`${fn}\` needs one column, such as \`Sales[Amount]\`.${hint}`);
  }

  /** The value of a column in the innermost row context that has it. */
  private current(col: Column, scope: Scope): { value: Scalar } | null {
    for (let n = scope.rows.length - 1; n >= 0; n--) {
      const { table, i } = scope.rows[n];
      if (table.base === col.t) return { value: this.cell(col, table.rows[i]) };
      const at = table.base === null ? table.columns.findIndex((c) => sameColumn(c, col)) : -1;
      if (at >= 0) return { value: table.tuples[i][at] };
    }
    return null;
  }

  private columnValue(col: Column, scope: Scope): Scalar {
    const found = this.current(col, scope);
    if (found) return found.value;
    if (scope.rows.some((r) => r.table.base !== null && this.model.expanded(r.table.base).includes(col.t))) {
      throw new DaxError('NAKED_COLUMN', `\`${this.model.title(col)}\` is in a related table. When you work row by row, get it with \`RELATED(${this.model.title(col)})\`.`);
    }
    throw naked(this.model.title(col));
  }

  private call(name: string, scope: Scope): Scalar {
    const measure = this.byName.get(name.toLowerCase())!;
    if (++this.depth > MAX_DEPTH) throw general('This measure refers to itself, directly or through another measure.');
    // A measure used inside an iterator filters by the current row: context transition.
    const ctx = scope.rows.length ? this.transition(scope) : scope.ctx;
    const value = this.measure(measure.body, ctx);
    this.depth--;
    return value;
  }

  private unknownMeasure(name: string): DaxError {
    for (const [t, table] of this.model.tables.entries()) {
      if (this.model.column(t, name) >= 0) return naked(`${table.name}[${table.columns[this.model.column(t, name)]}]`);
    }
    const guess = closestName(name, [...this.byName.values()].map((m) => m.name));
    return new DaxError('UNKNOWN_MEASURE', `There is no measure called \`[${name}]\` in this model.${guess ? ` Did you mean \`[${guess}]\`?` : ''}`);
  }

  /* Filter changes. */

  /** Adds [added] to a context, each replacing what filtered the same columns unless it is to be kept. */
  private apply(ctx: Context, added: { filter: Filter; keep: boolean }[]): Context {
    let filters = ctx.filters;
    for (const { filter, keep } of added) {
      if (keep) continue;
      if ('col' in filter) {
        const date = this.model.date;
        // Filtering the date column of a date table clears the table's other filters.
        const clearsDates = date && sameColumn(filter.col, date);
        filters = filters.filter((f) => !('col' in f && (sameColumn(f.col, filter.col) || (clearsDates && f.col.t === date.t))));
        if (clearsDates) filters = this.without(filters, date.t);
      } else filters = this.without(filters, filter.t);
    }
    return new Context([...filters, ...added.map((a) => a.filter)]);
  }

  /** Removes every filter from a table and the tables it points to. */
  private without(filters: Filter[], t: number): Filter[] {
    const gone = this.model.expanded(t);
    return filters.flatMap((f): Filter[] => {
      if ('col' in f) return gone.includes(f.col.t) ? [] : [f];
      if (f.t === t) return [];
      return [{ ...f, without: [...f.without, ...gone] }];
    });
  }

  /** Turns the current rows into filters on all their columns, related tables included. */
  private transition(scope: Scope): Context {
    const added: { filter: Filter; keep: boolean }[] = [];
    const set = (col: Column, value: Scalar) => {
      for (let i = added.length - 1; i >= 0; i--) {
        const f = added[i].filter;
        if ('col' in f && sameColumn(f.col, col)) added.splice(i, 1);
      }
      added.push({ filter: { col, keys: new Set([key(value)]) }, keep: false });
    };
    for (const { table, i } of scope.rows) {
      if (table.base === null) table.columns.forEach((col, n) => set(col, table.tuples[i][n]));
      else {
        for (const t of this.model.expanded(table.base)) {
          const row = this.model.related(table.base, table.rows[i], t);
          if (row !== undefined) this.model.tables[t].columns.forEach((_, c) => set({ t, c }, this.cell({ t, c }, row)));
        }
      }
    }
    this.step(added.length);
    // Each replaces what filtered its own column; the date table rule must not undo the row's other columns.
    const columns = added.map((a) => (a.filter as { col: Column }).col);
    const date = this.model.date;
    const byDate = date && columns.some((c) => sameColumn(c, date));
    let filters = scope.ctx.filters.filter((f) => !('col' in f && (columns.some((c) => sameColumn(c, f.col)) || (byDate && f.col.t === date.t))));
    if (byDate) filters = this.without(filters, date.t);
    return new Context([...filters, ...added.map((a) => a.filter)]);
  }

  private calculate(expression: Node, args: (Node | null)[], scope: Scope): Scalar {
    const added: { filter: Filter; keep: boolean }[] = [];
    const cleared: Node[] = [];
    // Filter arguments are evaluated first, in the context outside.
    for (let arg of args) {
      if (!arg) throw general('`CALCULATE` has an empty filter argument: check the commas.');
      if (arg.kind === 'call' && (arg.fn === 'ALL' || arg.fn === 'REMOVEFILTERS')) {
        cleared.push(arg);
        continue;
      }
      let keep = false;
      if (arg.kind === 'call' && arg.fn === 'KEEPFILTERS') {
        if (arg.args.length !== 1 || !arg.args[0]) throw general('`KEEPFILTERS` takes one filter.');
        keep = true;
        arg = arg.args[0];
      }
      added.push({ filter: this.filterArgument(arg, scope), keep });
    }
    let ctx = scope.rows.length ? this.transition(scope) : scope.ctx;
    for (const node of cleared) ctx = this.clear(ctx, node as Extract<Node, { kind: 'call' }>);
    if (added.length) ctx = this.apply(ctx, added);
    return this.scalar(expression, { ctx, rows: [], vars: scope.vars });
  }

  private clear(ctx: Context, node: Extract<Node, { kind: 'call' }>): Context {
    if (!node.args.length) return new Context();
    let filters = ctx.filters;
    for (const arg of node.args) {
      if (arg?.kind === 'ref') filters = this.without(filters, this.tableNamed(arg.name));
      else {
        const col = this.column(arg, node.fn);
        filters = filters.filter((f) => !('col' in f && sameColumn(f.col, col)));
      }
    }
    return new Context(filters);
  }

  private filterArgument(node: Node, scope: Scope): Filter {
    const boolean = node.kind === 'binary' || node.kind === 'in' || node.kind === 'bool' || (node.kind === 'unary' && node.op === 'NOT')
      || (node.kind === 'call' && (node.fn === 'NOT' || node.fn === 'ISBLANK'));
    if (boolean) {
      const columns: Column[] = [];
      this.filterColumns(node, columns, scope);
      if (!columns.length) throw general('A filter in `CALCULATE` must test a column, as in `Product[Category] = "Audio"`.');
      if (columns.some((c) => c.t !== columns[0].t)) throw general('One true/false filter cannot test columns of two tables. Use two filters, or `FILTER`.');
      if (columns.length > 1) throw unsupported('one true/false filter on several columns (write one filter per column)');
      const col = columns[0];
      const keys = new Set<string>();
      for (const [k, rows] of this.model.index(col)) {
        const table: TableValue = { base: null, columns: [col], rows: [], tuples: [[this.cell(col, rows[0])]] };
        this.step();
        if (this.truth(this.scalar(node, { ctx: scope.ctx, rows: [...scope.rows, { table, i: 0 }], vars: scope.vars }))) keys.add(k);
      }
      return { col, keys };
    }
    const value = this.value(node, scope);
    if (!isTable(value)) throw general('A filter in `CALCULATE` must be a condition or a table, not a single value.');
    if (value.base !== null) return { t: value.base, rows: new Set(value.rows), without: [] };
    if (value.columns.length !== 1) throw unsupported('a filter table with several columns');
    return { col: value.columns[0], keys: new Set(value.tuples.map((t) => key(t[0]))) };
  }

  /** The columns a true/false filter tests. An aggregation in it is worked out in the filters around `CALCULATE`; a measure is not allowed. */
  private filterColumns(node: Node, out: Column[], scope: Scope) {
    const measure = () => general('A true/false filter in `CALCULATE` cannot use a measure. Put it in a `VAR` first, or use `FILTER`.');
    if (node.kind === 'column') {
      if (this.isMeasure(node)) throw measure();
      const col = this.columnNamed(node.table, node.name);
      if (!out.some((c) => sameColumn(c, col))) out.push(col);
    } else if (node.kind === 'name') throw this.byName.has(node.name.toLowerCase()) ? measure() : this.unknownMeasure(node.name);
    else if (node.kind === 'binary') { this.filterColumns(node.left, out, scope); this.filterColumns(node.right, out, scope); }
    else if (node.kind === 'unary') this.filterColumns(node.value, out, scope);
    else if (node.kind === 'in') {
      this.filterColumns(node.value, out, scope);
      if (Array.isArray(node.list)) node.list.forEach((n) => this.filterColumns(n, out, scope));
    } else if (node.kind === 'call') {
      if (!['NOT', 'ISBLANK', 'BLANK', 'TRUE', 'FALSE', 'IF', 'SWITCH', 'DIVIDE'].includes(node.fn)) {
        const [arg] = node.args;
        if (['SUM', 'AVERAGE', 'MIN', 'MAX', 'DISTINCTCOUNT', 'COUNTROWS'].includes(node.fn)
          && (arg?.kind === 'name' || (arg?.kind === 'column' && !this.isMeasure(arg)))) return;
        if (supported.includes(node.fn)) throw unsupported(`\`${node.fn}\` inside a true/false filter (put it in a \`VAR\` first)`);
        this.unknownFunction(node.fn);
      }
      node.args.forEach((n) => n && this.filterColumns(n, out, scope));
    } else if (node.kind === 'vars') throw unsupported('`VAR` inside a `CALCULATE` filter');
  }

  private isMeasure(node: Extract<Node, { kind: 'column' }>) {
    const t = this.model.table(node.table);
    return t >= 0 && this.model.column(t, node.name) < 0 && this.byName.has(node.name.toLowerCase());
  }

  /* Time intelligence. */

  private dateColumn(node: Node | null | undefined, fn: string): Column {
    const col = this.column(node, fn);
    if (!this.model.date || !sameColumn(col, this.model.date)) {
      throw unsupported(`\`${fn}\` on anything but the date table column \`${this.model.date ? this.model.title(this.model.date) : 'Dates[Date]'}\``);
    }
    return col;
  }

  private visibleDays(col: Column, ctx: Context): string[] {
    return this.visible(ctx, col.t).map((i) => (this.cell(col, i) as { day: string }).day).sort();
  }

  private dateSet(col: Column, days: string[]): TableValue {
    const index = this.model.index(col);
    return { base: null, columns: [col], rows: [], tuples: days.filter((d) => index.has(`d${d}`)).map((d) => [{ day: d }]) };
  }

  private shift(col: Column, amount: number, unit: string, scope: Scope): TableValue {
    if (scope.rows.length) throw unsupported('moving dates inside a row context');
    const days = this.visibleDays(col, scope.ctx);
    if (!days.length) return this.dateSet(col, []);
    if (unit === 'DAY') return this.dateSet(col, days.map((d) => isoOf(dayNumber(d) + amount)));
    const months = amount * (unit === 'MONTH' ? 1 : unit === 'QUARTER' ? 3 : 12);
    const first = days[0];
    const last = days[days.length - 1];
    if (dayNumber(last) - dayNumber(first) !== days.length - 1) throw unsupported('time intelligence over dates with gaps between them');
    let from: string;
    let to: string;
    if (isMonthStart(first) && isMonthEnd(last)) {
      // Whole months move to whole months, so February gets all its days.
      from = monthStart(addMonths(first, months));
      to = monthEnd(addMonths(monthStart(last), months));
    } else {
      if (isMonthEnd(last) || isMonthEnd(first)) throw unsupported('moving a part of a month that touches its last day');
      from = addMonths(first, months);
      to = addMonths(last, months);
    }
    const out: string[] = [];
    for (let n = dayNumber(from); n <= dayNumber(to); n++) out.push(isoOf(n));
    this.step(out.length);
    return this.dateSet(col, out);
  }

  private yearToDate(col: Column, ctx: Context): TableValue {
    const days = this.visibleDays(col, ctx);
    const last = days[days.length - 1];
    if (!last) return this.dateSet(col, []);
    const out: string[] = [];
    for (let n = dayNumber(`${last.slice(0, 4)}-01-01`); n <= dayNumber(last); n++) out.push(isoOf(n));
    return this.dateSet(col, out);
  }

  /* Expressions. */

  scalar(node: Node, scope: Scope): Scalar {
    return this.single(this.value(node, scope));
  }

  /** A table of one column and one row stands for its value; anything larger does not. */
  private single(value: Value): Scalar {
    if (!isTable(value)) return value;
    const n = sizeOf(value);
    if (value.base === null && value.columns.length === 1 && n <= 1) return n ? value.tuples[0][0] : null;
    if (value.base === null && value.columns.length === 1) throw general(`\`${this.model.title(value.columns[0])}\` has several values here, but one value is needed. \`SELECTEDVALUE\` returns it only when there is one.`);
    throw general('This returns a table where one value is needed. Count it with `COUNTROWS` or add it up with `SUMX`.');
  }

  private table(node: Node | null | undefined, scope: Scope, fn: string): TableValue {
    const value = node ? this.value(node, scope) : null;
    if (!isTable(value)) throw general(`\`${fn}\` needs a table, such as \`Sales\` or \`VALUES(Product[Category])\`.`);
    return value;
  }

  truth(v: Scalar): boolean {
    if (v === null) return false;
    if (typeof v === 'boolean') return v;
    if (typeof v === 'number') return v !== 0;
    throw general('A condition must be true or false, not text or a date.');
  }

  private number(v: Scalar): number {
    if (v === null) return 0;
    if (typeof v === 'number') return v;
    throw unsupported(typeof v === 'string' ? 'arithmetic with text' : isDay(v) ? 'arithmetic with dates' : 'arithmetic with TRUE and FALSE');
  }

  private compare(a: Scalar, b: Scalar): number {
    const blank = (other: Scalar): Scalar => {
      if (typeof other === 'number') return 0;
      if (typeof other === 'string') return '';
      if (typeof other === 'boolean') return false;
      if (other === null) return null;
      throw unsupported('comparing a date with BLANK');
    };
    const x = a === null ? blank(b) : a;
    const y = b === null ? blank(a) : b;
    if (x === null || y === null) return 0;
    if (typeof x === 'number' && typeof y === 'number') return x === y || Math.abs(x - y) <= 1e-9 * Math.max(1, Math.abs(x)) ? 0 : x < y ? -1 : 1;
    if (typeof x === 'string' && typeof y === 'string') {
      const p = x.toLowerCase();
      const q = y.toLowerCase();
      return p === q ? 0 : p < q ? -1 : 1;
    }
    if (typeof x === 'boolean' && typeof y === 'boolean') return Number(x) - Number(y);
    if (isDay(x) && isDay(y)) return x.day === y.day ? 0 : x.day < y.day ? -1 : 1;
    const kind = (v: Scalar) => (typeof v === 'number' ? 'a number' : typeof v === 'string' ? 'text' : typeof v === 'boolean' ? 'TRUE/FALSE' : 'a date');
    throw general(`Cannot compare ${kind(x)} with ${kind(y)}.`);
  }

  private binary(node: Extract<Node, { kind: 'binary' }>, scope: Scope): Scalar {
    const { op } = node;
    if (op === '&&' || op === '||') {
      const left = this.truth(this.scalar(node.left, scope));
      if (op === '&&' ? !left : left) return left;
      return this.truth(this.scalar(node.right, scope));
    }
    const a = this.scalar(node.left, scope);
    const b = this.scalar(node.right, scope);
    switch (op) {
      case '=': return this.compare(a, b) === 0;
      case '==': return a === null || b === null ? a === b : this.compare(a, b) === 0;
      case '<>': return this.compare(a, b) !== 0;
      case '<': return this.compare(a, b) < 0;
      case '>': return this.compare(a, b) > 0;
      case '<=': return this.compare(a, b) <= 0;
      case '>=': return this.compare(a, b) >= 0;
    }
    const x = this.number(a);
    const y = this.number(b);
    // BLANK counts as zero when added, and makes a product or quotient BLANK when it is the thing multiplied.
    if (op === '+') return a === null && b === null ? null : x + y;
    if (op === '-') return a === null && b === null ? null : x - y;
    if (op === '*') return a === null || b === null ? null : x * y;
    if (op === '/') return a === null ? null : x / y;
    return a === null ? null : x ** y;
  }

  value(node: Node, scope: Scope): Value {
    this.step();
    switch (node.kind) {
      case 'number':
      case 'string':
      case 'bool': return node.value;
      case 'column': {
        if (this.isMeasure(node)) return this.call(node.name, scope);
        return this.columnValue(this.columnNamed(node.table, node.name), scope);
      }
      case 'name': {
        if (this.byName.has(node.name.toLowerCase())) return this.call(node.name, scope);
        // [Column] alone means the column of the current row.
        for (let n = scope.rows.length - 1; n >= 0; n--) {
          const t = scope.rows[n].table.base;
          if (t !== null && this.model.column(t, node.name) >= 0) return this.columnValue({ t, c: this.model.column(t, node.name) }, scope);
        }
        throw this.unknownMeasure(node.name);
      }
      case 'ref': {
        const variable = scope.vars.get(node.name.toLowerCase());
        if (variable !== undefined) return variable;
        if (this.model.table(node.name) >= 0) {
          const t = this.model.table(node.name);
          return this.baseTable(t, this.visible(scope.ctx, t));
        }
        if (this.byName.has(node.name.toLowerCase())) throw new DaxError('SYNTAX_ERROR', `Write the measure in square brackets: \`[${node.name}]\`.`);
        const owner = this.model.tables.find((x, i) => this.model.column(i, node.name) >= 0);
        if (owner) throw new DaxError('SYNTAX_ERROR', `Write a column with its table and square brackets: \`${owner.name}[${node.name}]\`.`);
        const guess = closestName(node.name, this.model.tables.map((x) => x.name));
        throw new DaxError('UNKNOWN_TABLE', `\`${node.name}\` is not a table or a variable here.${guess ? ` Did you mean \`${guess}\`?` : ' Text goes in double quotes, like "Audio".'}`);
      }
      case 'unary': {
        const v = this.scalar(node.value, scope);
        if (node.op === 'NOT') return !this.truth(v);
        return v === null ? null : -this.number(v);
      }
      case 'binary': return this.binary(node, scope);
      case 'in': {
        const v = this.scalar(node.value, scope);
        if (Array.isArray(node.list)) return node.list.some((n) => this.compare(v, this.scalar(n, scope)) === 0);
        const table = this.table(node.list, scope, 'IN');
        if (table.base !== null || table.columns.length !== 1) throw general('`IN` needs a list in `{ }` or a table with one column.');
        return table.tuples.some((t) => this.compare(v, t[0]) === 0);
      }
      case 'vars': {
        const vars = new Map(scope.vars);
        for (const { name, value } of node.vars) {
          if (this.model.table(name) >= 0) throw general(`\`${name}\` is a table name and cannot be a variable.`);
          vars.set(name, this.value(value, { ...scope, vars: new Map(vars) }));
        }
        return this.value(node.body, { ...scope, vars });
      }
      case 'call': return this.invoke(node.fn, node.args, scope);
    }
  }

  private unknownFunction(fn: string): never {
    if (real.has(fn)) throw unsupported(`\`${fn}\``);
    const guess = closestName(fn, supported);
    if (guess) throw new DaxError('UNKNOWN_FUNCTION', `There is no function called \`${fn}\`. Did you mean \`${guess}\`?`);
    throw new DaxError('UNSUPPORTED', `SQLtip does not support a function called \`${fn}\` here. Check the spelling.`);
  }

  private arity(fn: string, args: (Node | null)[], min: number, max: number, shape: string): Node[] {
    if (args.length < min || args.length > max || args.slice(0, min).some((a) => !a)) throw general(`\`${fn}\` is written \`${fn}(${shape})\`.`);
    return args as Node[];
  }

  private invoke(fn: string, args: (Node | null)[], scope: Scope): Value {
    switch (fn) {
      case 'SUM':
      case 'AVERAGE':
      case 'MIN':
      case 'MAX': {
        if ((fn === 'MIN' || fn === 'MAX') && args.length === 2) throw unsupported(`\`${fn}\` with two values`);
        this.arity(fn, args, 1, 1, 'Table[Column]');
        const col = this.column(args[0], fn);
        const type = this.model.tables[col.t].types[col.c];
        if (type === 'text') {
          if (fn === 'MIN' || fn === 'MAX') throw unsupported(`\`${fn}\` of text`);
          throw general(`\`${fn}\` needs numbers, but \`${this.model.title(col)}\` holds text.`);
        }
        if (type === 'date' && (fn === 'SUM' || fn === 'AVERAGE')) throw unsupported(`\`${fn}\` of dates`);
        const rows = this.visible(scope.ctx, col.t);
        this.step(rows.length);
        const values = rows.map((i) => this.cell(col, i)).filter((v) => v !== null);
        if (!values.length) return null;
        if (fn === 'MIN') return values.reduce((a, b) => (this.compare(b, a) < 0 ? b : a));
        if (fn === 'MAX') return values.reduce((a, b) => (this.compare(b, a) > 0 ? b : a));
        const sum = values.reduce<number>((a, b) => a + (b as number), 0);
        return fn === 'SUM' ? sum : sum / values.length;
      }
      case 'COUNTROWS': {
        this.arity(fn, args, 1, 1, 'Table');
        return sizeOf(this.table(args[0], scope, fn)) || null;
      }
      case 'DISTINCTCOUNT': {
        this.arity(fn, args, 1, 1, 'Table[Column]');
        const col = this.column(args[0], fn);
        return this.distinct([col], this.visible(scope.ctx, col.t)).tuples.length || null;
      }
      case 'VALUES': {
        this.arity(fn, args, 1, 1, 'Table[Column]');
        const arg = args[0]!;
        if (arg.kind === 'ref') {
          const t = this.tableNamed(arg.name);
          return this.baseTable(t, this.visible(scope.ctx, t));
        }
        const col = this.column(arg, fn);
        return this.distinct([col], this.visible(scope.ctx, col.t));
      }
      case 'ALL': {
        if (!args.length) throw general('`ALL()` with nothing inside only works as a filter in `CALCULATE`.');
        const first = args[0];
        if (first?.kind === 'ref') {
          if (args.length > 1) throw unsupported('`ALL` with several tables');
          const t = this.tableNamed(first.name);
          return this.baseTable(t, this.model.tables[t].rows.map((_, i) => i));
        }
        const columns = args.map((a) => this.column(a, fn));
        if (columns.some((c) => c.t !== columns[0].t)) throw general('The columns in `ALL` must be from one table.');
        return this.distinct(columns, this.model.tables[columns[0].t].rows.map((_, i) => i));
      }
      case 'FILTER': {
        this.arity(fn, args, 2, 2, 'Table, condition');
        const table = this.table(args[0], scope, fn);
        const out: TableValue = { ...table, rows: [], tuples: [] };
        for (let i = 0; i < sizeOf(table); i++) {
          this.step();
          if (!this.truth(this.scalar(args[1]!, { ...scope, rows: [...scope.rows, { table, i }] }))) continue;
          if (table.base === null) out.tuples.push(table.tuples[i]);
          else out.rows.push(table.rows[i]);
        }
        return out;
      }
      case 'SUMX':
      case 'AVERAGEX': {
        this.arity(fn, args, 2, 2, 'Table, expression');
        const table = this.table(args[0], scope, fn);
        let sum = 0;
        let n = 0;
        for (let i = 0; i < sizeOf(table); i++) {
          this.step();
          const v = this.scalar(args[1]!, { ...scope, rows: [...scope.rows, { table, i }] });
          if (v === null) continue;
          sum += this.number(v);
          n++;
        }
        if (!n) return null;
        return fn === 'SUMX' ? sum : sum / n;
      }
      case 'RANKX': return this.rank(args, scope);
      case 'RELATED': {
        this.arity(fn, args, 1, 1, 'Table[Column]');
        const col = this.column(args[0], fn);
        for (let n = scope.rows.length - 1; n >= 0; n--) {
          const { table, i } = scope.rows[n];
          if (table.base === null) continue;
          if (table.base === col.t || !this.model.expanded(table.base).includes(col.t)) continue;
          const row = this.model.related(table.base, table.rows[i], col.t);
          return row === undefined ? null : this.cell(col, row);
        }
        throw general(`\`RELATED\` needs to work row by row on a table that has a many-to-one relationship to \`${this.model.tables[col.t].name}\`, for example inside SUMX over \`Sales\`.`);
      }
      case 'CALCULATE': {
        if (!args[0]) throw general('`CALCULATE` is written `CALCULATE(expression, filter, ...)`.');
        return this.calculate(args[0], args.slice(1), scope);
      }
      case 'DIVIDE': {
        this.arity(fn, args, 2, 3, 'numerator, denominator, alternate');
        const a = this.scalar(args[0]!, scope);
        const b = this.scalar(args[1]!, scope);
        const y = this.number(b);
        if (y === 0) return args[2] ? this.scalar(args[2], scope) : null;
        return a === null ? null : this.number(a) / y;
      }
      case 'IF': {
        this.arity(fn, args, 2, 3, 'condition, then, else');
        if (this.truth(this.scalar(args[0]!, scope))) return this.scalar(args[1]!, scope);
        return args[2] ? this.scalar(args[2], scope) : null;
      }
      case 'SWITCH': {
        this.arity(fn, args, 3, 60, 'expression, value, result, ..., else');
        const subject = this.scalar(args[0]!, scope);
        let i = 1;
        for (; i + 1 < args.length; i += 2) {
          if (!args[i] || !args[i + 1]) throw general('`SWITCH` has an empty argument: check the commas.');
          const value = this.scalar(args[i]!, scope);
          const other = subject === null ? value : subject;
          if ((subject === null) !== (value === null) && (other === 0 || other === '' || other === false)) throw unsupported('`SWITCH` between BLANK and zero');
          if (subject === null || value === null ? subject === value : this.compare(subject, value) === 0) return this.scalar(args[i + 1]!, scope);
        }
        return i < args.length && args[i] ? this.scalar(args[i]!, scope) : null;
      }
      case 'BLANK': this.arity(fn, args, 0, 0, ''); return null;
      case 'TRUE': this.arity(fn, args, 0, 0, ''); return true;
      case 'FALSE': this.arity(fn, args, 0, 0, ''); return false;
      case 'ISBLANK': this.arity(fn, args, 1, 1, 'value'); return this.scalar(args[0]!, scope) === null;
      case 'NOT': this.arity(fn, args, 1, 1, 'condition'); return !this.truth(this.scalar(args[0]!, scope));
      case 'HASONEVALUE':
      case 'SELECTEDVALUE': {
        this.arity(fn, args, 1, fn === 'HASONEVALUE' ? 1 : 2, fn === 'HASONEVALUE' ? 'Table[Column]' : 'Table[Column], alternate');
        const col = this.column(args[0], fn);
        const values = this.distinct([col], this.visible(scope.ctx, col.t)).tuples;
        if (fn === 'HASONEVALUE') return values.length === 1;
        if (values.length === 1) return values[0][0];
        return args[1] ? this.scalar(args[1], scope) : null;
      }
      case 'TOTALYTD': {
        if (args.length > 2) throw unsupported('a filter or year end in `TOTALYTD`');
        this.arity(fn, args, 2, 2, 'expression, Dates[Date]');
        const col = this.dateColumn(args[1], fn);
        const ctx = scope.rows.length ? this.transition(scope) : scope.ctx;
        const dates = this.yearToDate(col, ctx);
        const filter: Filter = { col, keys: new Set(dates.tuples.map((t) => key(t[0]))) };
        return this.scalar(args[0]!, { ctx: this.apply(ctx, [{ filter, keep: false }]), rows: [], vars: scope.vars });
      }
      case 'SAMEPERIODLASTYEAR': {
        this.arity(fn, args, 1, 1, 'Dates[Date]');
        return this.shift(this.dateColumn(args[0], fn), -1, 'YEAR', scope);
      }
      case 'DATEADD': {
        this.arity(fn, args, 3, 3, 'Dates[Date], number, DAY/MONTH/QUARTER/YEAR');
        const col = this.dateColumn(args[0], fn);
        const amount = this.number(this.scalar(args[1]!, scope));
        if (!Number.isInteger(amount) || Math.abs(amount) > 4000) throw general('`DATEADD` moves by a whole number of periods.');
        const unit = args[2]!.kind === 'ref' ? args[2]!.name.toUpperCase() : '';
        if (!['DAY', 'MONTH', 'QUARTER', 'YEAR'].includes(unit)) throw general('The third argument of `DATEADD` is `DAY`, `MONTH`, `QUARTER` or `YEAR`.');
        return this.shift(col, amount, unit, scope);
      }
      case 'REMOVEFILTERS': throw general('`REMOVEFILTERS` only works as a filter in `CALCULATE`.');
      case 'KEEPFILTERS': throw unsupported('`KEEPFILTERS` outside a `CALCULATE` filter');
      default: return this.unknownFunction(fn);
    }
  }

  private rank(args: (Node | null)[], scope: Scope): Scalar {
    this.arity('RANKX', args, 2, 5, 'Table, expression, , order, ties');
    if (args[2]) throw unsupported('a value argument in `RANKX`');
    const word = (n: Node | null | undefined) => (!n ? '' : n.kind === 'ref' ? n.name.toUpperCase() : n.kind === 'number' ? String(n.value) : n.kind === 'bool' ? (n.value ? '1' : '0') : '?');
    const order = word(args[3]);
    const ties = word(args[4]);
    if (!['', 'ASC', 'DESC', '0', '1'].includes(order) || !['', 'SKIP', 'DENSE'].includes(ties)) throw general('`RANKX` takes `ASC` or `DESC`, then `Skip` or `Dense`.');
    const table = this.table(args[0], scope, 'RANKX');
    const values: number[] = [];
    for (let i = 0; i < sizeOf(table); i++) {
      this.step();
      values.push(this.number(this.scalar(args[1]!, { ...scope, rows: [...scope.rows, { table, i }] })));
    }
    const own = this.number(this.scalar(args[1]!, scope));
    const ascending = order === 'ASC' || order === '1';
    let better = values.filter((v) => (ascending ? v < own : v > own) && this.compare(v, own) !== 0);
    if (ties === 'DENSE') better = better.filter((v, i) => better.findIndex((w) => this.compare(v, w) === 0) === i);
    return better.length + 1;
  }
}
