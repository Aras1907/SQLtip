import { timeoutGrade } from './grader';
import { assemble } from '../content';
import { TIMEOUT_MS } from './database';
import type { Request, Response } from './protocol';

export interface WorkerLike {
  onmessage: ((event: MessageEvent) => void) | null;
  onerror: ((event: ErrorEvent) => void) | null;
  postMessage(message: unknown): void;
  terminate(): void;
}

export const DAX_TIMEOUT_MS = 12_000;

/**
 * Sends one request at a time to a worker. A request that takes too long is a runaway query:
 * the worker is terminated, a new one is started and the request resolves as timed out.
 */
export class Runner {
  private worker: WorkerLike | null = null;
  private ready: Promise<void> = Promise.resolve();
  private settle: ((message: { type: string; value?: unknown; message?: string }) => void) | null = null;
  private queue: Promise<unknown> = Promise.resolve();

  constructor(private create: () => WorkerLike, private timeoutMs = TIMEOUT_MS) {}

  /** Starts the worker early, so the first query does not wait for SQLite to load. */
  start() {
    if (this.worker) return this.ready;
    const worker = this.create();
    this.worker = worker;
    this.ready = new Promise((resolve, reject) => {
      const fail = () => {
        this.stop();
        reject(new Error('The SQL engine could not start. Reload the page.'));
      };
      worker.onmessage = (event) => {
        if (event.data.type === 'ready') resolve();
        else if (event.data.type === 'failed') fail();
        else this.settle?.(event.data);
      };
      worker.onerror = () => {
        this.settle?.({ type: 'error', message: 'The SQL engine stopped.' });
        fail();
      };
    });
    this.ready.catch(() => {});
    return this.ready;
  }

  private stop() {
    this.worker?.terminate();
    this.worker = null;
  }

  run<R extends Request>(request: R): Promise<Response<R>> {
    const result = this.queue.then(() => this.send(request));
    this.queue = result.catch(() => {});
    return result;
  }

  private async send<R extends Request>(request: R): Promise<Response<R>> {
    await this.start();
    // A measure is evaluated on every variant and bounds its own work, so it gets longer than one query.
    const limit = request.kind === 'grade' && request.exercise.type === 'dax' ? Math.max(this.timeoutMs, DAX_TIMEOUT_MS) : this.timeoutMs;
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        this.settle = null;
        this.stop();
        void this.start();
        resolve(timedOut(request) as Response<R>);
      }, limit);
      this.settle = (message) => {
        clearTimeout(timer);
        this.settle = null;
        if (message.type === 'result') resolve(message.value as Response<R>);
        else {
          this.stop();
          reject(new Error(message.message));
        }
      };
      this.worker!.postMessage(request);
    });
  }
}

function timedOut(request: Request): unknown {
  if (request.kind === 'grade') {
    const { exercise, answer } = request;
    return timeoutGrade(exercise, exercise.type === 'blank' ? assemble(exercise, answer.blanks) : answer.text);
  }
  const message = `Stopped: the query ran longer than ${TIMEOUT_MS / 1000} seconds.`;
  if (request.kind === 'sandbox') return { message, failed: true };
  throw new Error(message);
}
