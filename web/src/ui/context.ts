/** State shared by the screens. */
import type { Answer, ExamResult, ExamSession } from '../progress/exams';
import { Repository, type KeyValueStore } from '../progress/repository';
import { Runner } from '../engine/runner';
import type { Grade } from '../engine/grader';
import type { SandboxOutput } from '../engine/protocol';
import type { AccountState, AuthGateway, SyncEngine } from '../sync/engine';

const memory = new Map<string, string>();

function storage(area: () => Storage, prefix: string): KeyValueStore {
  return {
    get(key) {
      try {
        return area().getItem(prefix + key);
      } catch {
        return memory.get(prefix + key) ?? null;
      }
    },
    put(key, value) {
      try {
        if (value === null) area().removeItem(prefix + key);
        else area().setItem(prefix + key, value);
      } catch {
        if (value === null) memory.delete(prefix + key);
        else memory.set(prefix + key, value);
      }
    },
  };
}

export const repository = new Repository(storage(() => localStorage, 'sqltip.'));
const drafts = storage(() => sessionStorage, 'sqltip.draft.');
export const runner = new Runner(() => new Worker(new URL('../engine/worker.ts', import.meta.url), { type: 'module' }));

export const draft = (key: string) => drafts.get(key);
export const setDraft = (key: string, value: string) => drafts.put(key, value);
export function clearDrafts(prefix: string) {
  try {
    for (const key of Object.keys(sessionStorage)) if (key.startsWith(`sqltip.draft.${prefix}`)) sessionStorage.removeItem(key);
  } catch {
    // storage is unavailable; drafts then live only in memory
    for (const key of memory.keys()) if (key.startsWith(`sqltip.draft.${prefix}`)) memory.delete(key);
  }
}

export const feedback = new Map<string, Grade>();
/** Wrong checks per exercise screen, to decide when to offer the solution. */
export const failures = new Map<string, number>();
export const revealedInReview = new Set<string>();
export const shown = { hint: new Set<string>() };
/** What was checked last, for the answer sheet. */
export const submitted = new Map<string, Answer>();

export const app = {
  sandbox: null as SandboxOutput | null,
  /** Null until Firebase has loaded; guests never need it. */
  sync: null as SyncEngine | null,
  auth: null as AuthGateway | null,
  accountUnavailable: false,
};

export const account = (): AccountState => app.sync?.state ?? { user: null, expired: false, status: 'idle' };
export const session = (): ExamSession | null => repository.examSession;
export const result = (): ExamResult | null => repository.lastResult;

export function forgetLocalState() {
  app.sandbox = null;
  failures.clear();
  feedback.clear();
  revealedInReview.clear();
  shown.hint.clear();
  submitted.clear();
  clearDrafts('');
}

export const now = () => Date.now();
/** Days since 1970 in local time, like LocalDate.toEpochDay() on Android. */
export const today = () => {
  const d = new Date();
  return Math.floor(Date.UTC(d.getFullYear(), d.getMonth(), d.getDate()) / 86_400_000);
};

export interface View {
  title: string;
  el: HTMLElement;
  /** Which of the four tabs this is; other screens are full screen with a close button. */
  tab?: 'learn' | 'practice' | 'trophies' | 'profile';
  /** Shown beside the title. */
  header?: HTMLElement;
  /** The chapter colour of the screen (an exam id). */
  accent?: string;
  /** Called once the screen is on the page. */
  ready?(): void;
  /** Progress or account state changed. */
  update?(): void;
  destroy?(): void;
}
