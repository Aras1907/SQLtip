import { DaxError, unsupported } from './errors';
import { significant, type DaxToken } from './lexer';

export type Node =
  | { kind: 'number'; value: number }
  | { kind: 'string'; value: string }
  | { kind: 'bool'; value: boolean }
  /** Table[name]: a column, or a measure written with its table. */
  | { kind: 'column'; table: string; name: string }
  /** [name]: a measure, or a column of the current row. */
  | { kind: 'name'; name: string }
  /** A bare word: a table or a variable. */
  | { kind: 'ref'; name: string }
  | { kind: 'call'; fn: string; args: (Node | null)[] }
  | { kind: 'binary'; op: string; left: Node; right: Node }
  | { kind: 'unary'; op: string; value: Node }
  | { kind: 'in'; value: Node; list: Node[] | Node }
  | { kind: 'vars'; vars: { name: string; value: Node }[]; body: Node };

export interface Measure { name: string; body: Node }

export const MAX_LENGTH = 4000;
const MAX_DEPTH = 40;
const MAX_TOKENS = 800;
const comparisons = new Set(['=', '==', '<>', '<', '>', '<=', '>=']);

const syntax = (message: string) => new DaxError('SYNTAX_ERROR', message);

/** Reads `Name = expression` or just the expression. */
export function parseMeasure(source: string): Measure {
  if (source.length > MAX_LENGTH) throw unsupported(`a measure longer than ${MAX_LENGTH} characters`);
  let tokens = significant(source);
  if (tokens.length > MAX_TOKENS) throw unsupported('a measure this long');
  const first = tokens[0]?.text.toUpperCase();
  if (first === 'SELECT' || first === 'WITH') throw syntax('That is SQL. A DAX measure is an expression such as `SUM(Sales[Amount])`, not a query.');
  if (first === 'EVALUATE' || first === 'DEFINE') throw unsupported(`\`${first}\` queries: write just the measure`);
  if (first === '=') throw syntax('Write a name before `=`, as in `Total = SUM(Sales[Amount])`, or leave the `=` out.');
  if (tokens.some((t) => t.text === ';')) throw syntax('Separate arguments with a comma `,`, not a semicolon `;`.');

  // The name, if there is one: whatever stands before the first "=" outside brackets, if it looks like a name.
  let name = '';
  const equals = tokens.findIndex((t) => t.text === '=' || t.text === ':=' || t.text === '(' || t.text === '{');
  if (equals > 0 && (tokens[equals].text === '=' || tokens[equals].text === ':=')) {
    const head = tokens.slice(0, equals);
    const plain = head.every((t) => t.kind === 'word' || t.kind === 'number' || ['%', '-', '.', '&', '/'].includes(t.text));
    if (head.length === 1 && head[0].kind === 'bracket') throw syntax('Write the measure name without square brackets before `=`.');
    if (plain && head[0].kind === 'word' && !['VAR', 'NOT', 'TRUE', 'FALSE', 'RETURN'].includes(head[0].text.toUpperCase())) {
      name = source.slice(head[0].start, tokens[equals].start).trim();
      tokens = tokens.slice(equals + 1);
      if (!tokens.length) throw syntax('Nothing follows `=`. Write the expression after it.');
      if (tokens[0].text === '=') throw syntax('One `=` is enough after the measure name.');
    }
  }
  checkBrackets(tokens);

  let at = 0;
  let depth = 0;
  const peek = () => tokens[at];
  const is = (text: string) => tokens[at]?.text.toUpperCase() === text;
  const take = () => tokens[at++];
  const expect = (text: string, message: string) => {
    if (!is(text)) throw syntax(message);
    at++;
  };

  function expression(): Node {
    if (++depth > MAX_DEPTH) throw unsupported('nesting this deep');
    const node = is('VAR') ? variables() : or();
    depth--;
    return node;
  }

  function variables(): Node {
    const vars: { name: string; value: Node }[] = [];
    while (is('VAR')) {
      take();
      const id = take();
      if (!id || id.kind !== 'word') throw syntax('A variable name must follow `VAR`.');
      if (['VAR', 'RETURN'].includes(id.text.toUpperCase())) throw syntax(`\`${id.text}\` cannot be a variable name.`);
      expect('=', `Write \`=\` after \`VAR ${id.text}\`.`);
      vars.push({ name: id.text.toLowerCase(), value: or() });
    }
    expect('RETURN', 'After the variables, write `RETURN` and the result.');
    return { kind: 'vars', vars, body: expression() };
  }

  function chain(next: () => Node, ops: string[]): Node {
    let left = next();
    let count = 0;
    while (peek() && ops.includes(peek().text)) {
      const op = take().text;
      if (++count > 200) throw unsupported('an expression this long');
      left = { kind: 'binary', op, left, right: next() };
    }
    return left;
  }

  const or = (): Node => chain(and, ['||']);
  const and = (): Node => chain(not, ['&&']);

  function not(): Node {
    if (is('NOT') && tokens[at + 1]?.text !== '(') {
      take();
      if (++depth > MAX_DEPTH) throw unsupported('nesting this deep');
      const grouped = is('(');
      const value = not();
      depth--;
      if (!grouped && value.kind === 'binary' && comparisons.has(value.op)) throw unsupported('`NOT` before a comparison without parentheses; write `NOT (a = b)`');
      return { kind: 'unary', op: 'NOT', value };
    }
    return comparison();
  }

  function comparison(): Node {
    const left = sum();
    const t = peek();
    if (!t) return left;
    if (t.text === '!=') throw syntax('DAX writes "not equal" as `<>`.');
    if (comparisons.has(t.text)) {
      take();
      const node: Node = { kind: 'binary', op: t.text, left, right: sum() };
      if (peek() && comparisons.has(peek().text)) throw unsupported('two comparisons in a row without parentheses');
      return node;
    }
    if (t.text.toUpperCase() === 'IN') {
      take();
      if (!is('{')) return { kind: 'in', value: left, list: sum() };
      take();
      const list: Node[] = [expression()];
      while (is(',')) { take(); list.push(expression()); }
      expect('}', 'A closing brace `}` is missing after the list.');
      return { kind: 'in', value: left, list };
    }
    return left;
  }

  const sum = (): Node => {
    const node = chain(product, ['+', '-']);
    if (is('&')) throw unsupported('joining text with `&`');
    return node;
  };
  const product = (): Node => chain(unary, ['*', '/']);

  function unary(): Node {
    if (is('-') || is('+')) {
      const op = take().text;
      if (++depth > MAX_DEPTH) throw unsupported('nesting this deep');
      const value = unary();
      depth--;
      return op === '-' ? { kind: 'unary', op, value } : value;
    }
    return chain(primary, ['^']);
  }

  function primary(): Node {
    const t: DaxToken | undefined = take();
    if (!t) throw syntax('The expression stops too early: something is missing at the end.');
    if (t.kind === 'number') return { kind: 'number', value: Number(t.text) };
    if (t.kind === 'string') return { kind: 'string', value: t.value };
    if (t.kind === 'bracket') return { kind: 'name', name: t.value };
    if (t.kind === 'table') {
      if (peek()?.kind === 'bracket') return { kind: 'column', table: t.value, name: take().value };
      return { kind: 'ref', name: t.value };
    }
    if (t.text === '(') {
      const node = expression();
      expect(')', 'A closing parenthesis `)` is missing.');
      return node;
    }
    if (t.text === '{') throw unsupported('a table written with `{ }` outside `IN`');
    if (t.kind === 'word') {
      const upper = t.text.toUpperCase();
      if (is('(')) {
        take();
        const args: (Node | null)[] = [];
        if (!is(')')) {
          for (;;) {
            args.push(is(',') || is(')') ? null : expression());
            if (args.length > 60) throw unsupported('this many arguments');
            if (!is(',')) break;
            take();
          }
        }
        infix();
        expect(')', peek() ? `A comma or \`)\` is missing before \`${peek().text}\`.` : 'A closing parenthesis `)` is missing.');
        return { kind: 'call', fn: upper, args };
      }
      if (peek()?.kind === 'bracket') return { kind: 'column', table: t.value, name: take().value };
      if (upper === 'TRUE' || upper === 'FALSE') return { kind: 'bool', value: upper === 'TRUE' };
      if (upper === 'RETURN') throw syntax('`RETURN` needs at least one `VAR` before it.');
      if (peek()?.text === '.') throw syntax(`Write a column as \`Table[Column]\`, not with a dot.`);
      return { kind: 'ref', name: t.text };
    }
    throw syntax(`\`${t.text}\` is not expected here.`);
  }

  /** AND and OR between two conditions are not DAX operators. */
  function infix() {
    const word = peek()?.text.toUpperCase();
    if (word === 'AND' || word === 'OR') throw syntax(`Between two conditions, write \`${word === 'AND' ? '&&' : '||'}\` instead of \`${word}\`.`);
  }

  if (!tokens.length) throw syntax('Write the measure first.');
  const body = expression();
  const rest = peek();
  if (rest) {
    infix();
    const word = rest.text.toUpperCase();
    if (['FROM', 'WHERE', 'GROUP', 'AS'].includes(word)) throw syntax(`\`${word}\` is SQL. In DAX, filter with \`CALCULATE\` or \`FILTER\`.`);
    if (!name && body.kind === 'ref' && (rest.kind === 'word' || rest.text === '(')) throw syntax('Is `=` missing after the measure name?');
    if (rest.text === ':') throw syntax('Write `=` after the measure name, not `:`.');
    throw syntax(`\`${rest.text}\` is not expected here. Is an operator, a comma or a parenthesis missing?`);
  }
  return { name, body };
}

function checkBrackets(tokens: DaxToken[]) {
  let open = 0;
  for (const t of tokens) {
    if (t.text === '(') open++;
    else if (t.text === ')' && --open < 0) throw syntax('There is a `)` without a matching `(`.');
  }
  if (open > 0) throw syntax(open === 1 ? 'A closing parenthesis `)` is missing.' : `${open} closing parentheses \`)\` are missing.`);
}
