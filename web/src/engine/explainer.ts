import { tokenize } from './sql';
import type { Code } from './grader';

export interface Explanation { code: Code; message: string }

/** Turns raw SQLite errors into plain English with a suggestion where possible. */
export function explain(message: string, sql: string, tables: Map<string, string[]>): Explanation {
  const names = [...tables.keys()];
  const allColumns = [...new Set([...tables.values()].flat())];
  const after = (prefix: string) => (message.startsWith(prefix) ? message.slice(prefix.length).trim() : null);
  const of = (code: Code, text: string): Explanation => ({ code, message: text });
  let name: string | null;

  if ((name = after('no such table:')) !== null) {
    const guess = closest(name.slice(name.lastIndexOf('.') + 1), names);
    return of(
      'UNKNOWN_TABLE',
      `There is no table called \`${name}\`.` + (guess ? ` Did you mean \`${guess}\`?` : ` Available tables: ${names.join(', ')}.`),
    );
  }
  if ((name = after('no such column:')) !== null) {
    const full = name.split(' - ')[0].trim().replace(/^"+|"+$/g, '');
    const column = full.slice(full.lastIndexOf('.') + 1);
    const owners = names.filter((t) => tables.get(t)!.some((c) => c.toLowerCase() === column.toLowerCase()));
    const guess = closest(column, allColumns);
    const tip = owners.length
      ? ` \`${column}\` exists in ${owners.map((o) => `\`${o}\``).join(', ')} - check your FROM/JOIN and table aliases.`
      : guess
        ? ` Did you mean \`${guess}\`?`
        : " Text values need single quotes, like 'Paris'. Open the schema to see column names.";
    return of('UNKNOWN_COLUMN', `There is no column called \`${full}\` here.${tip}`);
  }
  if ((name = after('ambiguous column name:')) !== null) {
    return of('AMBIGUOUS_COLUMN', `\`${name}\` exists in more than one of your tables. Say which one, for example \`table_alias.${name}\`.`);
  }
  if ((name = after('no such function:')) !== null) {
    return of('UNKNOWN_FUNCTION', `SQLite has no function called \`${name}\`. Check the spelling. (SQLite uses strftime, substr, length, and || to join text.)`);
  }
  if (message.includes('misuse of aggregate') || message.includes('misuse of window function')) {
    return of('MISUSED_AGGREGATE', 'COUNT, SUM, AVG or a window function is in a place where it cannot be used. WHERE works before the rows are grouped. To filter groups, use HAVING. To filter window results, use an outer query or a CTE.');
  }
  if (message.includes('aggregate functions are not allowed in the GROUP BY')) {
    return of('MISUSED_AGGREGATE', 'You cannot GROUP BY a total such as COUNT or SUM. Group by normal columns, and use COUNT or SUM in SELECT or HAVING.');
  }
  if (message.includes('HAVING clause on a non-aggregate')) {
    return of('MISSING_GROUP_BY', 'HAVING filters groups, but this query has no groups. Add GROUP BY, or use WHERE to filter rows.');
  }
  if (message.includes('constraint failed')) {
    const kind = message.split(' constraint')[0];
    const what = message.includes('failed:') ? message.slice(message.indexOf('failed:') + 7).trim() : '';
    const tip =
      kind === 'UNIQUE' ? 'This value already exists, and each value may appear only once. To change the existing row instead, use ON CONFLICT.'
        : kind === 'NOT NULL' ? 'A column that must have a value got none.'
          : kind === 'FOREIGN KEY' ? 'A row refers to another row that does not exist, or you deleted a row that other rows still use. Change or delete those other rows first.'
            : 'The value breaks a rule defined on the table.';
    return of('CONSTRAINT_VIOLATION', `${kind} constraint failed${what ? ` on \`${what}\`` : ''}. ${tip}`);
  }
  const near = /near "(.*)": syntax error/.exec(message)?.[1];
  if (near !== undefined) {
    return of('SYNTAX_ERROR', `Syntax error near \`${near}\`. ` + syntaxTip(sql, near, tables));
  }
  if (message.includes('incomplete input')) {
    return of('SYNTAX_ERROR', 'The query ends too early. Check for a missing closing bracket, quote or END, or a keyword with nothing after it.');
  }
  if (message.includes('unrecognized token')) {
    return of('SYNTAX_ERROR', `SQLite could not read part of the query (${message}). Check for an unclosed quote or a stray character.`);
  }
  if (message.includes('do not have the same number of result columns')) {
    return of('SQL_ERROR', 'The two queries joined by UNION, INTERSECT or EXCEPT must show the same number of columns.');
  }
  if (message.includes('sub-select returns')) {
    return of('SQL_ERROR', 'A query inside your query is used as one value, so it must show exactly one column.');
  }
  return of('SQL_ERROR', `The database rejected the query: ${message}`);
}

const common = [
  'select', 'from', 'where', 'group', 'order', 'having', 'limit', 'join', 'inner', 'left', 'distinct',
  'between', 'like', 'count', 'union', 'insert', 'update', 'delete', 'values', 'over', 'partition', 'with', 'case', 'when', 'then',
];

function syntaxTip(sql: string, near: string, tables: Map<string, string[]>): string {
  const known = new Set([...tables.keys(), ...[...tables.values()].flat()].map((s) => s.toLowerCase()));
  const tokens = tokenize(sql).filter((t) => t.kind !== 'space' && t.kind !== 'comment');
  for (const t of tokens) {
    const w = t.text.toLowerCase();
    if (t.kind !== 'word' || known.has(w) || w.length < 3) continue;
    const kw = common.find((k) => distance(w, k) === 1);
    if (kw) return `\`${t.text}\` looks like a typo for ${kw.toUpperCase()}.`;
  }
  for (let i = 1; i < tokens.length; i++) {
    const cur = tokens[i].text.toLowerCase();
    if (tokens[i - 1].text === ',' && (cur === 'from' || cur === 'where' || cur === ')')) return `There is an extra comma before \`${tokens[i].text}\`.`;
  }
  switch (near.toLowerCase()) {
    case 'where': return 'WHERE goes after FROM and any JOINs, and only once.';
    case 'from': return 'Check the column list before FROM: a missing column or an extra comma.';
    case 'order': case 'group': case 'limit': case 'having':
      return 'Clause order is: SELECT, FROM, WHERE, GROUP BY, HAVING, ORDER BY, LIMIT.';
    default: return 'Look at the word just before it. Usually a comma, keyword or bracket is missing there.';
  }
}

export function closest(name: string, candidates: string[]): string | null {
  const n = name.toLowerCase();
  let best: string | null = null;
  let d = Infinity;
  for (const c of candidates) {
    const next = distance(n, c.toLowerCase());
    if (next < d) [best, d] = [c, next];
  }
  if (best === null) return null;
  const partial = n.length >= 4 && (best.toLowerCase().includes(n) || n.includes(best.toLowerCase()));
  return d <= Math.max(1, Math.floor(n.length / 3)) || partial ? best : null;
}

/** Edit distance where swapping two neighbouring letters counts as one. */
export function distance(a: string, b: string): number {
  const d = Array.from({ length: a.length + 1 }, () => new Array<number>(b.length + 1).fill(0));
  for (let i = 0; i <= a.length; i++) d[i][0] = i;
  for (let j = 0; j <= b.length; j++) d[0][j] = j;
  for (let i = 1; i <= a.length; i++) {
    for (let j = 1; j <= b.length; j++) {
      const cost = a[i - 1] === b[j - 1] ? 0 : 1;
      d[i][j] = Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost);
      if (i > 1 && j > 1 && a[i - 1] === b[j - 2] && a[i - 2] === b[j - 1]) d[i][j] = Math.min(d[i][j], d[i - 2][j - 2] + 1);
    }
  }
  return d[a.length][b.length];
}
