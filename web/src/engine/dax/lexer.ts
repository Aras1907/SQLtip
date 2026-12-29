import { DaxError } from './errors';

export type DaxKind = 'word' | 'table' | 'bracket' | 'string' | 'number' | 'op' | 'comment' | 'space';
/** [value] is the name or text without its quotes. */
export interface DaxToken { kind: DaxKind; text: string; value: string; start: number }

const operators = ['==', '<>', '<=', '>=', '&&', '||', ':=', '!=', '=', '<', '>', '+', '-', '*', '/', '^', '&', '(', ')', ',', '{', '}', ';', '.', ':', '%', '!', '|'];
const wordStart = /[\p{L}_]/u;
const wordPart = /[\p{L}\p{N}_.]/u;

/** Splits text into tokens, spaces and comments included. Never throws: an unclosed quote runs to the end. */
export function daxTokens(source: string): DaxToken[] {
  const out: DaxToken[] = [];
  let i = 0;
  const push = (kind: DaxKind, end: number, value?: string) => {
    const text = source.slice(i, end);
    out.push({ kind, text, value: value ?? text, start: i });
    i = end;
  };
  const quoted = (kind: DaxKind, close: string) => {
    let j = i + 1;
    let value = '';
    while (j < source.length) {
      if (source[j] === close) {
        if (source[j + 1] !== close) return push(kind, j + 1, value);
        j++;
      }
      value += source[j++];
    }
    out.push({ kind, text: source.slice(i), value: `\u0000${value}`, start: i });
    i = source.length;
  };
  while (i < source.length) {
    const c = source[i];
    const two = source.slice(i, i + 2);
    if (/\s/.test(c)) {
      let j = i + 1;
      while (j < source.length && /\s/.test(source[j])) j++;
      push('space', j);
    } else if (two === '//' || two === '--') {
      const end = source.indexOf('\n', i);
      push('comment', end < 0 ? source.length : end);
    } else if (two === '/*') {
      const end = source.indexOf('*/', i + 2);
      push('comment', end < 0 ? source.length : end + 2);
    } else if (c === '"') quoted('string', '"');
    else if (c === "'") quoted('table', "'");
    else if (c === '[') quoted('bracket', ']');
    else if (/[0-9]/.test(c) || (c === '.' && /[0-9]/.test(source[i + 1] ?? ''))) {
      const match = /^[0-9]*(\.[0-9]+)?([eE][+-]?[0-9]+)?/.exec(source.slice(i))!;
      push('number', i + match[0].length);
    } else if (wordStart.test(c)) {
      let j = i + 1;
      while (j < source.length && wordPart.test(source[j])) j++;
      push('word', j);
    } else push('op', i + (operators.find((o) => source.startsWith(o, i))?.length ?? 1));
  }
  return out;
}

/** The tokens that matter, with unclosed quotes reported. */
export function significant(source: string): DaxToken[] {
  const tokens = daxTokens(source).filter((t) => t.kind !== 'space' && t.kind !== 'comment');
  for (const t of tokens) {
    if (t.value.startsWith('\u0000') && t.kind !== 'word') {
      const close = t.kind === 'string' ? '"' : t.kind === 'table' ? "'" : ']';
      throw new DaxError('SYNTAX_ERROR', `A closing ${close} is missing.`);
    }
  }
  return tokens;
}
