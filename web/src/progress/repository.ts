import type { Track } from '../content';
import type { ExamResult, ExamSession } from './exams';
import { empty, parse, stringify, type Progress } from './progress';

export interface KeyValueStore {
  get(key: string): string | null;
  put(key: string, value: string | null): void;
}

/** Reads from the store every time, so that two open tabs cannot overwrite each other with stale copies. */
export class Repository {
  private listeners = new Set<() => void>();
  private cache: { text: string | null; value: Progress } | null = null;

  constructor(private store: KeyValueStore) {}

  get progress(): Progress {
    const text = this.store.get('progress');
    if (!this.cache || this.cache.text !== text) {
      let value = empty();
      try {
        if (text !== null) value = parse(text);
      } catch {
        // corrupt storage starts clean
      }
      this.cache = { text, value };
    }
    return this.cache.value;
  }

  subscribe(listener: () => void) {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  }

  /** Also called when another tab changed the store. */
  notify() {
    this.listeners.forEach((l) => l());
  }

  update(change: (p: Progress) => Progress) {
    this.store.put('progress', stringify(change(this.progress)));
    this.notify();
  }

  reset(now: number) {
    this.examSession = null;
    this.lastResult = null;
    this.update(() => ({ ...empty(), resetAt: now }));
  }

  /** The account this device's progress belongs to, or null for a guest. */
  get owner() {
    return this.store.get('owner');
  }
  set owner(uid: string | null) {
    this.store.put('owner', uid);
  }

  /** The course shown on the home screen. A choice of this device: never synced, kept on reset. */
  get track(): Track {
    const value = this.store.get('track');
    return value === 'analyst' || value === 'powerbi' ? value : 'sql';
  }
  set track(value: Track) {
    this.store.put('track', value);
  }

  /** Returns to an empty guest state. Unlike reset, this is never synced. */
  clear() {
    this.examSession = null;
    this.lastResult = null;
    this.owner = null;
    this.update(() => empty());
  }

  get examSession(): ExamSession | null {
    return this.json('exam');
  }
  set examSession(value: ExamSession | null) {
    this.store.put('exam', value && JSON.stringify(value));
  }

  get lastResult(): ExamResult | null {
    return this.json('result');
  }
  set lastResult(value: ExamResult | null) {
    this.store.put('result', value && JSON.stringify(value));
  }

  private json<T>(key: string): T | null {
    try {
      return JSON.parse(this.store.get(key) ?? 'null') as T | null;
    } catch {
      return null;
    }
  }
}
