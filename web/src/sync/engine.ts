/** The same behaviour as sync/SyncEngine.kt in the Android app. */
import { equal, merge, parse, stringify, VERSION, type Progress } from '../progress/progress';
import type { Repository } from '../progress/repository';

export interface AccountUser { uid: string; email: string; google: boolean }

/** Messages never say whether an email address is registered. */
export const authMessages = {
  BAD_CREDENTIALS: 'Email or password is incorrect.',
  CANNOT_CREATE: 'Could not create an account with these details. If you already have one, log in or reset your password.',
  WEAK_PASSWORD: 'Choose a longer password (at least 6 characters).',
  BAD_EMAIL: 'That does not look like an email address.',
  NETWORK: 'No connection. Check your network and try again.',
  TOO_MANY: 'Too many attempts. Wait a little and try again.',
  RECENT_LOGIN: 'Log in again, then retry.',
  EXPIRED: 'Your session has ended. Log in again.',
  CANCELLED: 'Log in was cancelled.',
  POPUP_BLOCKED: 'Your browser blocked the Google window. Allow pop-ups for this site, then try again.',
  NO_GOOGLE_ACCOUNT: 'No Google account on this device. Add one in Android settings, or use email.',
  OTHER_METHOD: 'This email already has a password account. Log in with your password instead.',
  USER_MISMATCH: 'That is a different Google account. Choose the one you are logged in with.',
  UNKNOWN: 'Something went wrong. Please try again.',
} as const;
export type AuthError = keyof typeof authMessages;

export class AccountError extends Error {
  constructor(public error: AuthError) {
    super(authMessages[error]);
  }
}

/** All promises reject with AccountError. */
export interface AuthGateway {
  observe(listener: (user: AccountUser | null) => void): void;
  signUp(email: string, password: string): Promise<void>;
  signIn(email: string, password: string): Promise<void>;
  signInWithGoogle(): Promise<void>;
  sendPasswordReset(email: string): Promise<void>;
  reauthenticate(password: string | null): Promise<void>;
  /** Rejects with EXPIRED if the login was revoked or deleted elsewhere. */
  verify(): Promise<void>;
  delete(): Promise<void>;
  signOut(): Promise<void>;
}

export interface CloudDoc { progress: string; schemaVersion: number }

export interface CloudStore {
  /** Atomically reads the user's document and writes what change returns; null writes nothing. */
  update(uid: string, change: (doc: CloudDoc | null) => CloudDoc | null): Promise<void>;
  delete(uid: string): Promise<void>;
}

export type SyncStatus = 'idle' | 'syncing' | 'synced' | 'offline' | 'outdated';
export interface AccountState {
  user: AccountUser | null;
  /** The login ended but this device still holds that account's progress. */
  expired: boolean;
  status: SyncStatus;
}

export const DEBOUNCE_MS = 1500;
export const RETRY_MS = 20_000;
export const TIMEOUT_MS = 15_000;

function withTimeout<T>(promise: Promise<T>): Promise<T> {
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new AccountError('NETWORK')), TIMEOUT_MS);
    promise.then(resolve, reject).finally(() => clearTimeout(timer));
  });
}

export class SyncEngine {
  state: AccountState = { user: null, expired: false, status: 'idle' };
  private generation = 0;
  private synced: Progress | null = null;
  private timer: ReturnType<typeof setTimeout> | undefined;
  private queue: Promise<unknown> = Promise.resolve();

  constructor(
    private repository: Repository,
    private auth: AuthGateway,
    private cloud: CloudStore,
    private onChange: () => void = () => {},
    /** Called whenever local data is thrown away, so the UI can forget drafts and screens. */
    private onCleared: () => void = () => {},
  ) {}

  start() {
    this.auth.observe((user) => this.onUser(user));
    this.repository.subscribe(() => {
      if (this.state.user && !equal(this.repository.progress, this.synced)) this.schedule(DEBOUNCE_MS);
    });
  }

  private set(state: Partial<AccountState>) {
    this.state = { ...this.state, ...state };
    this.onChange();
  }

  private lock<T>(block: () => Promise<T>): Promise<T> {
    const result = this.queue.then(block);
    this.queue = result.catch(() => {});
    return result;
  }

  private onUser(user: AccountUser | null) {
    if (user && user.uid === this.state.user?.uid) return;
    this.generation++;
    this.synced = null;
    clearTimeout(this.timer);
    if (!user) {
      // Another tab signed out and emptied the storage: forget what this tab still shows.
      if (this.state.user && this.repository.owner === null) this.onCleared();
      this.set({ user: null, expired: this.repository.owner !== null, status: 'idle' });
      return;
    }
    this.adopt(user.uid);
    this.set({ user, expired: false, status: 'idle' });
    void this.sync();
  }

  /** Guest progress joins the account; another account's progress never does. */
  private adopt(uid: string) {
    const owner = this.repository.owner;
    if (owner === uid) return;
    // A guest's own reset must not wipe what the account already holds.
    if (owner === null) this.repository.update((p) => ({ ...p, resetAt: 0 }));
    else this.clearLocal();
    this.repository.owner = uid;
  }

  private clearLocal() {
    this.repository.clear();
    this.onCleared();
  }

  /** App start, tab shown again or network back. */
  resume() {
    if (this.state.user) void this.sync();
  }

  private schedule(delay: number) {
    clearTimeout(this.timer);
    this.timer = setTimeout(() => void this.sync(), delay);
  }

  /** Resolves true when the cloud holds everything this device has. */
  sync(): Promise<boolean> {
    return this.lock(async () => {
      const user = this.state.user;
      if (!user) return false;
      const mine = this.generation;
      const stale = () => mine !== this.generation || this.repository.owner !== user.uid;
      this.set({ status: 'syncing' });
      let result: Progress | null = null;
      let outdated = false;
      try {
        await withTimeout(
          this.auth.verify().then(() =>
            this.cloud.update(user.uid, (doc) => {
              outdated = false;
              result = null;
              if (stale()) return null;
              if (doc && doc.schemaVersion > VERSION) {
                outdated = true;
                return null;
              }
              // An unreadable document throws here and is left alone.
              const remote = doc ? parse(doc.progress) : null;
              const local = this.repository.progress;
              const merged = remote ? merge(remote, local) : local;
              result = merged;
              return equal(merged, remote) ? null : { progress: stringify(merged), schemaVersion: VERSION };
            }),
          ),
        );
      } catch (e) {
        if (mine !== this.generation) return false;
        if (e instanceof AccountError && e.error === 'EXPIRED') {
          await this.auth.signOut();
          this.onUser(null);
        } else {
          this.set({ status: 'offline' });
          this.schedule(RETRY_MS);
        }
        return false;
      }
      if (stale()) return false;
      if (outdated) {
        this.set({ status: 'outdated' });
        return false;
      }
      const merged = result as Progress | null;
      if (!merged) return false;
      // Progress may have moved on while the transaction ran.
      const combined = merge(merged, this.repository.progress);
      this.synced = merged;
      if (!equal(combined, this.repository.progress)) this.repository.update(() => combined);
      this.set({ status: 'synced' });
      if (!equal(combined, merged)) this.schedule(DEBOUNCE_MS);
      return true;
    });
  }

  /** Signs out and empties the device. Without force it refuses when progress is not yet in the cloud. */
  async signOut(force: boolean): Promise<boolean> {
    if (this.state.user && !(await this.sync()) && !force) return false;
    await this.removeLocal();
    return true;
  }

  /** Drops the login and this device's copy of the account's progress. */
  async removeLocal() {
    this.generation++;
    clearTimeout(this.timer);
    this.synced = null;
    this.clearLocal();
    this.set({ user: null, expired: false, status: 'idle' });
    await this.auth.signOut();
  }

  /** Deletes the cloud document and then the login. Needs a fresh password (or Google popup). */
  deleteAccount(password: string | null): Promise<void> {
    const user = this.state.user;
    if (!user) return Promise.reject(new AccountError('EXPIRED'));
    // Before the lock: a browser only allows the Google popup shortly after the click, so a running sync must not delay it.
    const confirmed = this.auth.reauthenticate(password);
    confirmed.catch(() => {}); // reported by the await below
    return this.lock(async () => {
      await confirmed;
      if (this.state.user?.uid !== user.uid) throw new AccountError('EXPIRED');
      try {
        await withTimeout(this.cloud.delete(user.uid));
      } catch (e) {
        throw e instanceof AccountError ? e : new AccountError('NETWORK');
      }
      clearTimeout(this.timer);
      await this.auth.delete();
      this.generation++;
      this.synced = null;
      this.clearLocal();
      this.set({ user: null, expired: false, status: 'idle' });
    });
  }
}
