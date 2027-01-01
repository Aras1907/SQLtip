/**
 * Explains a wrong answer to an ordered task whose only fault is the order, or the rows that LIMIT and
 * OFFSET keep. It reads the outermost ORDER BY of both queries and says nothing when it is unsure.
 * It only words the message: the verdict is decided before.
 */
import type { QueryResult } from './database';
import { split, tokenize, type Token } from './sql';

interface Word { token: Token; depth: number; text: string }
/** [column] is the place in the result, or -1 for a column that is not selected, then named [name]. */
interface Key { column: number; name: string; descending: boolean }

function words(sql: string): Word[] {
  let depth = 0;
  return tokenize(sql).filter((t) => t.kind !== 'space' && t.kind !== 'comment').map((token) => {
    if (token.text === ')') depth--;
    const word = { token, depth, text: token.text.toLowerCase() };
    if (token.text === '(') depth++;
    return word;
  });
}

const top = (list: Word[], text: string) => list.reduce((found, w, i) => (w.depth === 0 && w.text === text ? i : found), -1);

/** The query without its ORDER BY, LIMIT and OFFSET: every row it could have shown. */
export function unlimited(sql: string): string | null {
  const statements = split(sql);
  if (statements.length !== 1) return null;
  const all = words(statements[0]);
  const cuts = [top(all, 'order'), top(all, 'limit')].filter((i) => i >= 0);
  return cuts.length ? statements[0].slice(0, all[Math.min(...cuts)].token.start) : statements[0];
}

export const limits = (sql: string) => top(words(sql), 'limit') >= 0;

/** Splits at the commas that are not inside parentheses. */
function list(all: Word[]): Word[][] {
  const parts: Word[][] = [[]];
  for (const w of all) {
    if (w.depth === 0 && w.text === ',') parts.push([]);
    else parts[parts.length - 1].push(w);
  }
  return parts;
}

const isName = (t: Token) => t.kind === 'word' || t.kind === 'quoted';
const bare = (t: Token) => (t.kind === 'quoted' ? t.text.slice(1, -1) : t.text).toLowerCase();

/** The column an expression names, such as price or p."price", or null if it is something else. */
function columnName(e: Word[]): string | null {
  if (e.length === 1 && isName(e[0].token)) return bare(e[0].token);
  if (e.length === 3 && e[1].text === '.' && isName(e[0].token) && isName(e[2].token)) return bare(e[2].token);
  return null;
}

const joined = (e: Word[]) => e.map((w) => w.text).join(' ');

/** The expressions of the outermost SELECT without their aliases, or null if `*` hides the places. */
function selected(all: Word[]): Word[][] | null {
  const select = all.findIndex((w) => w.depth === 0 && w.text === 'select');
  if (select < 0) return null;
  let rest = all.slice(select + 1);
  if (rest[0]?.text === 'distinct' || rest[0]?.text === 'all') rest = rest.slice(1);
  const end = rest.findIndex((w) => w.depth === 0 && ['from', 'where', 'group', 'order', 'limit'].includes(w.text));
  if (end >= 0) rest = rest.slice(0, end);
  const items: Word[][] = [];
  for (const item of list(rest)) {
    const last = item[item.length - 1];
    const before = item[item.length - 2];
    if (!last || (last.text === '*' && (item.length === 1 || before.text === '.'))) return null;
    if (!before) items.push(item);
    else if (before.text === 'as') items.push(item.slice(0, -2));
    else if (isName(last.token) && (isName(before.token) || before.token.kind === 'number' || before.token.kind === 'string' || before.text === ')' || before.text === 'end')) items.push(item.slice(0, -1));
    else items.push(item);
  }
  return items;
}

/** The keys of the outermost ORDER BY, an empty list without one, or null if one cannot be read. */
function keys(sql: string, columns: string[]): Key[] | null {
  const statements = split(sql);
  if (statements.length !== 1) return null;
  const all = words(statements[0]);
  const order = top(all, 'order');
  if (order < 0) return [];
  if (all[order + 1]?.text !== 'by') return null;
  let rest = all.slice(order + 2);
  const limit = rest.findIndex((w) => w.depth === 0 && w.text === 'limit');
  if (limit >= 0) rest = rest.slice(0, limit);
  const items = selected(all);
  const names = columns.map((c) => c.toLowerCase());
  const found: Key[] = [];
  for (const term of list(rest)) {
    const end = term[term.length - 1]?.text;
    const descending = end === 'desc';
    const e = descending || end === 'asc' ? term.slice(0, -1) : term;
    if (!e.length || e.some((w) => w.text === 'nulls' || w.text === 'collate')) return null;
    const name = columnName(e);
    let column = -1;
    if (e.length === 1 && e[0].token.kind === 'number') {
      column = /^\d+$/.test(e[0].text) ? Number(e[0].text) - 1 : -1;
      if (column < 0 || column >= names.length) return null;
    } else {
      if (name !== null && e.length === 1) column = names.indexOf(name);
      if (column < 0 && items) {
        const matches = items.map((_, i) => i).filter((i) => joined(items[i]) === joined(e) || (name !== null && columnName(items[i]) === name));
        if (matches.length > 1) return null;
        column = matches[0] ?? -1;
      }
      // An expression that is not selected cannot be compared.
      if ((column < 0 && name === null) || column >= names.length) return null;
    }
    found.push({ column, name: column >= 0 ? columns[column] : name!, descending });
  }
  return found;
}

function direction(key: Key, expected: QueryResult): string {
  const value = key.column < 0 ? null : (expected.rows.map((r) => r.v[key.column]).find((v) => v !== null) ?? null);
  const [up, down] = typeof value === 'number' || typeof value === 'bigint' ? ['from low to high', 'from high to low']
    : typeof value === 'string' && /^\d{4}-\d\d/.test(value) ? ['oldest first', 'newest first']
      : typeof value === 'string' ? ['from A to Z', 'from Z to A']
        : ['in ascending order', 'in descending order'];
  return key.descending ? `${down}: DESC` : `${up}: ASC`;
}

/** What is wrong with the sort keys of [sql] compared with [solution], or null if that is not clear. */
export function orderAdvice(sql: string, solution: string, expected: QueryResult): string | null {
  const mine = keys(sql, expected.columns);
  const wanted = keys(solution, expected.columns);
  if (!mine || !wanted) return null;
  const same = (a: Key, b: Key) => (a.column >= 0 || b.column >= 0 ? a.column === b.column : a.name === b.name);
  for (const [i, want] of wanted.entries()) {
    const got = mine[i];
    if (!got) {
      return i === 0 ? `There is no ORDER BY, so the rows come in no set order. Sort by ${want.name} ${direction(want, expected)}.`
        : `Rows with the same ${wanted[i - 1].name} have no set order yet. Add ${want.name} as the next column in ORDER BY, ${direction(want, expected)}.`;
    }
    if (same(got, want)) {
      if (got.descending !== want.descending) return `${want.name} should go ${direction(want, expected)}.`;
      continue;
    }
    const swapped = wanted.slice(i + 1).some((k) => same(k, got)) || mine.slice(i + 1).some((k) => same(k, want));
    if (swapped) {
      return i === 0 ? `You sort by ${got.name} first, so ${want.name} only matters when two rows have the same ${got.name}. The first column in ORDER BY decides the main order.`
        : `After ${wanted[i - 1].name}, rows with equal values must be sorted by ${want.name} before ${got.name}. Change the order of the columns in ORDER BY.`;
    }
    if (got.column < 0) return null;
    return i === 0 ? `Sort by ${want.name} first, not by ${got.name}. The first column in ORDER BY decides the main order.`
      : `Rows with the same ${wanted[i - 1].name} should be sorted by ${want.name}, not by ${got.name}.`;
  }
  return null;
}
