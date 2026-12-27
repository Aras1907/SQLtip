export type TokenKind = 'keyword' | 'word' | 'string' | 'number' | 'comment' | 'symbol' | 'quoted' | 'space';
export interface Token { kind: TokenKind; text: string; start: number }

export const keywords = new Set(
  ('select from where group by having order limit offset as distinct all and or not in like between is null ' +
    'join inner left right full outer cross on using union intersect except exists case when then else end ' +
    'insert into values update set delete create table index view drop alter add column primary key foreign ' +
    'references unique check default constraint begin commit rollback savepoint release transaction conflict ' +
    'do nothing returning with recursive over partition rows range preceding following current row unbounded ' +
    'asc desc nulls first last explain query plan pragma if replace window filter cast glob escape collate').split(' '),
);

const space = /\s/;
const digit = /\p{Nd}/u;
const letter = /[\p{L}_]/u;
const wordChar = /[\p{L}\p{Nd}_]/u;
const numberChar = /[\p{L}\p{Nd}.]/u;

/** A small SQL tokenizer used for statement splitting, highlighting and feedback. */
export function tokenize(sql: string): Token[] {
  const out: Token[] = [];
  const n = sql.length;
  let i = 0;
  const add = (kind: TokenKind, end: number) => {
    out.push({ kind, text: sql.slice(i, end), start: i });
    i = end;
  };
  const run = (from: number, re: RegExp) => {
    let e = from;
    while (e < n && re.test(sql[e])) e++;
    return e;
  };
  while (i < n) {
    const c = sql[i];
    if (space.test(c)) add('space', run(i + 1, space));
    else if (sql.startsWith('--', i)) {
      const e = sql.indexOf('\n', i);
      add('comment', e < 0 ? n : e);
    } else if (sql.startsWith('/*', i)) {
      const e = sql.indexOf('*/', i + 2);
      add('comment', e < 0 ? n : e + 2);
    } else if (c === "'" || c === '"' || c === '`' || c === '[') {
      const close = c === '[' ? ']' : c;
      let e = i + 1;
      while (e < n) {
        if (sql[e] === close) {
          if (close !== ']' && sql[e + 1] === close) e += 2;
          else break;
        } else e++;
      }
      add(c === "'" ? 'string' : 'quoted', Math.min(e + 1, n));
    } else if (digit.test(c)) add('number', run(i + 1, numberChar));
    else if (letter.test(c)) {
      const e = run(i + 1, wordChar);
      add(keywords.has(sql.slice(i, e).toLowerCase()) ? 'keyword' : 'word', e);
    } else add('symbol', i + 1);
  }
  return out;
}

/** Splits a script into statements, dropping empty and comment-only ones. */
export function split(sql: string): string[] {
  const result: string[] = [];
  let current = '';
  let words: string[] = [];
  let depth = 0; // BEGIN/CASE ... END nesting inside CREATE TRIGGER
  let hasCode = false;
  const flush = () => {
    if (hasCode) result.push(current.trim());
    current = '';
    words = [];
    depth = 0;
    hasCode = false;
  };
  for (const t of tokenize(sql)) {
    if (t.kind === 'symbol' && t.text === ';' && depth === 0) {
      flush();
      continue;
    }
    current += t.text;
    if (t.kind === 'space' || t.kind === 'comment') continue;
    hasCode = true;
    if (t.kind === 'keyword' || t.kind === 'word') {
      const w = t.text.toLowerCase();
      words.push(w);
      const trigger = words[0] === 'create' && words.slice(0, 3).includes('trigger');
      if (trigger && (w === 'begin' || w === 'case')) depth++;
      if (trigger && w === 'end') depth--;
    }
  }
  flush();
  return result;
}

/** Lower-cased code with comments removed and string literals blanked, for pattern checks. */
export const codeOnly = (sql: string): string =>
  tokenize(sql)
    .map((t) => (t.kind === 'comment' || t.kind === 'space' ? ' ' : t.kind === 'string' ? "''" : t.text.toLowerCase()))
    .join('')
    .replace(/\s+/g, ' ')
    .trim();

export function firstWord(statement: string): string {
  return tokenize(statement).find((t) => t.kind === 'keyword' || t.kind === 'word')?.text.toLowerCase() ?? '';
}
