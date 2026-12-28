import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { empty, parse, stringify, type Progress } from '../src/progress/progress';
import { Repository } from '../src/progress/repository';
import {
  AccountError, DEBOUNCE_MS, RETRY_MS, SyncEngine, type AccountUser, type AuthGateway, type CloudDoc, type CloudStore,
} from '../src/sync/engine';

class FakeAuth implements AuthGateway {
  listener: (u: AccountUser | null) => void = () => {};
  current: AccountUser | null = null;
  revoked = false;
  become(uid: string | null) {
    this.current = uid ? { uid, email: `${uid}@example.com`, google: false } : null;
    this.listener(this.current);
  }
  observe(listener: (u: AccountUser | null) => void) {
    this.listener = listener;
    listener(this.current);
  }
  async signUp() {}
  async signIn() {}
  async signInWithGoogle() {}
  async sendPasswordReset() {}
  async reauthenticate(password: string | null) {
    if (password !== 'right') throw new AccountError('BAD_CREDENTIALS');
  }
  async verify() {
    if (this.revoked) throw new AccountError('EXPIRED');
  }
  async delete() {
    this.become(null);
  }
  async signOut() {
    this.become(null);
  }
}

class FakeCloud implements CloudStore {
  docs = new Map<string, CloudDoc>();
  online = true;
  async update(uid: string, change: (d: CloudDoc | null) => CloudDoc | null) {
    if (!this.online) throw new AccountError('NETWORK');
    const next = change(this.docs.get(uid) ?? null);
    if (next) this.docs.set(uid, next);
  }
  async delete(uid: string) {
    if (!this.online) throw new AccountError('NETWORK');
    this.docs.delete(uid);
  }
}

let auth: FakeAuth, cloud: FakeCloud, repo: Repository, engine: SyncEngine, cleared: number;
const solve = (id: string, at = 10) => repo.update((p) => ({ ...p, solved: { ...p.solved, [id]: { xp: 20, penalty: 0, at } } }));
const inCloud = (uid: string) => Object.keys(parse(cloud.docs.get(uid)!.progress).solved).sort();
const local = () => Object.keys(repo.progress.solved).sort();
const put = (uid: string, p: Progress, schemaVersion = 1) => cloud.docs.set(uid, { progress: stringify(p), schemaVersion });
const wait = (ms = 10) => vi.advanceTimersByTimeAsync(ms);
const signIn = async (uid: string | null) => {
  auth.become(uid);
  await wait();
};

beforeEach(() => {
  vi.useFakeTimers();
  const map = new Map<string, string>();
  repo = new Repository({ get: (k) => map.get(k) ?? null, put: (k, v) => void (v === null ? map.delete(k) : map.set(k, v)) });
  [auth, cloud, cleared] = [new FakeAuth(), new FakeCloud(), 0];
  engine = new SyncEngine(repo, auth, cloud, undefined, () => cleared++);
  engine.start();
});
afterEach(() => vi.useRealTimers());

const withCloud = (id: string) => ({ ...empty(), solved: { [id]: { xp: 20, penalty: 0, at: 5 } } });

describe('account sync', () => {
  it('merges guest progress into the account', async () => {
    put('a', withCloud('cloud'));
    solve('guest');
    await signIn('a');
    expect(local()).toEqual(['cloud', 'guest']);
    expect(inCloud('a')).toEqual(['cloud', 'guest']);
    expect([repo.owner, engine.state.status]).toEqual(['a', 'synced']);
  });

  it('does not let a guest reset wipe the account', async () => {
    put('a', withCloud('cloud'));
    repo.reset(100);
    await signIn('a');
    expect(inCloud('a')).toEqual(['cloud']);
  });

  it('saves changes after a short delay', async () => {
    await signIn('a');
    solve('x');
    await wait(DEBOUNCE_MS + 10);
    expect(inCloud('a')).toEqual(['x']);
  });

  it('keeps records of exercises and exams it does not know', async () => {
    const newer = { ...withCloud('z99-1'), exams: { 'z-final': { best: 90, passedAt: 5, xp: 50, at: 5 } } };
    put('a', newer);
    solve('u01-1');
    await signIn('a');
    await wait(DEBOUNCE_MS + 10);
    expect(inCloud('a')).toEqual(['u01-1', 'z99-1']);
    expect(parse(cloud.docs.get('a')!.progress).exams).toEqual(newer.exams);
    expect(local()).toEqual(['u01-1', 'z99-1']);
  });

  it('empties the device on sign-out and gives the next user nothing', async () => {
    solve('mine');
    await signIn('a');
    expect(await engine.signOut(false)).toBe(true);
    expect([repo.progress, repo.owner, engine.state.expired, cleared]).toEqual([empty(), null, false, 1]);
    await signIn('b');
    expect(inCloud('b')).toEqual([]);
    expect(inCloud('a')).toEqual(['mine']);
  });

  it('forgets drafts when another tab signs out', async () => {
    await signIn('a');
    repo.clear();
    await signIn(null);
    expect([cleared, engine.state.user, engine.state.expired]).toEqual([1, null, false]);
  });

  it('warns instead of signing out when not synced', async () => {
    await signIn('a');
    cloud.online = false;
    solve('offline');
    expect(await engine.signOut(false)).toBe(false);
    expect([local(), repo.owner]).toEqual([['offline'], 'a']);
    expect(await engine.signOut(true)).toBe(true);
    expect(repo.progress).toEqual(empty());
  });

  it('catches up after being offline', async () => {
    await signIn('a');
    cloud.online = false;
    solve('later');
    await wait(DEBOUNCE_MS + 10);
    expect(engine.state.status).toBe('offline');
    cloud.online = true;
    await wait(RETRY_MS + 10);
    expect([inCloud('a'), engine.state.status]).toEqual([['later'], 'synced']);
  });

  it('keeps progress on an expired session and never leaks it to another user', async () => {
    solve('a-work');
    await signIn('a');
    auth.revoked = true;
    engine.resume();
    await wait();
    expect([engine.state.expired, engine.state.user, local()]).toEqual([true, null, ['a-work']]);
    auth.revoked = false;
    await signIn('b');
    expect(local()).toEqual([]);
    expect(inCloud('b')).toEqual([]);
  });

  it('gives the same user their offline work back', async () => {
    await signIn('a');
    await signIn(null);
    solve('while-expired');
    await signIn('a');
    expect(inCloud('a')).toEqual(['while-expired']);
  });

  it('never overwrites a newer or unreadable document', async () => {
    put('a', withCloud('new'), 9);
    const before = cloud.docs.get('a');
    solve('x');
    await signIn('a');
    expect([engine.state.status, cloud.docs.get('a'), local()]).toEqual(['outdated', before, ['x']]);
    cloud.docs.set('b', { progress: '{oops', schemaVersion: 1 });
    await engine.removeLocal();
    solve('y');
    await signIn('b');
    expect([cloud.docs.get('b')!.progress, local()]).toEqual(['{oops', ['y']]);
  });

  it('carries a reset to the cloud and keeps older data gone', async () => {
    solve('old', 10);
    await signIn('a');
    repo.reset(50);
    await wait(DEBOUNCE_MS + 10);
    expect(parse(cloud.docs.get('a')!.progress)).toEqual({ ...empty(), resetAt: 50 });
    solve('old', 10); // another device still holding the old record
    await engine.sync();
    expect([local(), inCloud('a')]).toEqual([[], []]);
  });

  it('needs the password to delete, then removes everything', async () => {
    solve('x');
    await signIn('a');
    await expect(engine.deleteAccount('wrong')).rejects.toThrow('incorrect');
    expect(cloud.docs.has('a')).toBe(true);
    await engine.deleteAccount('right');
    await wait(DEBOUNCE_MS + 10);
    expect([cloud.docs.has('a'), auth.current, repo.progress, engine.state.expired]).toEqual([false, null, empty(), false]);
  });

  it('asks for the confirmation at once, even while a sync is stuck', async () => {
    await signIn('a');
    let release = () => {};
    cloud.update = () => new Promise<void>((resolve) => (release = resolve));
    void engine.sync();
    await wait();
    const asked = vi.spyOn(auth, 'reauthenticate');
    const done = engine.deleteAccount('right');
    // Not queued behind the sync: a browser only allows the Google popup right after the click.
    expect(asked).toHaveBeenCalledTimes(1);
    release();
    await wait();
    await done;
    expect(auth.current).toBeNull();
  });
});
