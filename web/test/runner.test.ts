import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { datasets, exercise } from '../src/content';
import { handle } from '../src/engine/handle';
import { Runner, type WorkerLike } from '../src/engine/runner';
import { sqlite } from './sqlite';

const dataset = datasets.get('shop')!;

/** Answers like the real worker, except that SQL containing "forever" never returns. */
class FakeWorker implements WorkerLike {
  onmessage: WorkerLike['onmessage'] = null;
  onerror: WorkerLike['onerror'] = null;
  terminated = false;
  constructor() {
    queueMicrotask(() => this.onmessage?.({ data: { type: 'ready' } } as MessageEvent));
  }
  postMessage(request: any) {
    if ((request.sql ?? request.answer?.text ?? '').includes('forever')) return;
    queueMicrotask(() => this.onmessage?.({ data: { type: 'result', value: handle(sqlite, request) } } as MessageEvent));
  }
  terminate() {
    this.terminated = true;
  }
}

beforeEach(() => vi.useFakeTimers());
afterEach(() => vi.useRealTimers());

describe('runner', () => {
  it('terminates a runaway worker and uses a new one afterwards', async () => {
    const workers: FakeWorker[] = [];
    const runner = new Runner(() => (workers.push(new FakeWorker()), workers.at(-1)!), 1000);
    const slow = runner.run({ kind: 'sandbox', dataset, sql: 'forever' });
    const next = runner.run({ kind: 'sandbox', dataset, sql: 'SELECT 41 + 1' });
    await vi.advanceTimersByTimeAsync(1100);
    expect((await slow).message).toContain('ran longer than');
    expect((await next).result!.rows[0].t).toEqual(['42']);
    expect(workers.map((w) => w.terminated)).toEqual([true, false]);
  });

  it('reports a runaway answer with the timeout code', async () => {
    const runner = new Runner(() => new FakeWorker(), 1000);
    const grade = runner.run({ kind: 'grade', exercise: exercise('u01-1')!, dataset, answer: { text: 'forever', blanks: [], choice: -1 } });
    await vi.advanceTimersByTimeAsync(1100);
    expect((await grade).code).toBe('TIMEOUT');
  });

  it('runs scripts in the sandbox', () => {
    const run = (sql: string) => handle(sqlite, { kind: 'sandbox', dataset, sql }) as { message: string; failed?: boolean };
    expect(run('DELETE FROM visits; SELECT * FROM visits').message).toBe('0 row(s).');
    expect(run('SELECT * FROM nope').message).toContain('no table called');
    expect(run('  ').failed).toBe(true);
  });
});
