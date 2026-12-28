import { initializeApp } from 'firebase/app';
import {
  browserLocalPersistence, browserPopupRedirectResolver, connectAuthEmulator, createUserWithEmailAndPassword, deleteUser, EmailAuthProvider,
  GoogleAuthProvider, indexedDBLocalPersistence, initializeAuth, onAuthStateChanged, reauthenticateWithCredential, reauthenticateWithPopup,
  sendPasswordResetEmail, signInWithEmailAndPassword, signInWithPopup, signOut, type Auth,
} from 'firebase/auth';
import { connectFirestoreEmulator, doc, getFirestore, runTransaction, serverTimestamp, type Firestore } from 'firebase/firestore/lite';
import { emulators, firebaseConfig, GOOGLE_SIGN_IN } from './config';
import { AccountError, type AccountUser, type AuthError, type AuthGateway, type CloudStore } from './engine';

const known: Record<string, AuthError> = {
  'auth/invalid-email': 'BAD_EMAIL',
  'auth/missing-email': 'BAD_EMAIL',
  'auth/weak-password': 'WEAK_PASSWORD',
  'auth/network-request-failed': 'NETWORK',
  'auth/too-many-requests': 'TOO_MANY',
  'auth/requires-recent-login': 'RECENT_LOGIN',
  'auth/user-token-expired': 'EXPIRED',
  'auth/invalid-user-token': 'EXPIRED',
  'auth/user-disabled': 'EXPIRED',
  'auth/popup-closed-by-user': 'CANCELLED',
  'auth/cancelled-popup-request': 'CANCELLED',
  'auth/user-cancelled': 'CANCELLED',
  'auth/popup-blocked': 'POPUP_BLOCKED',
  'auth/account-exists-with-different-credential': 'OTHER_METHOD',
  'auth/user-mismatch': 'USER_MISMATCH',
  'auth/invalid-credential': 'BAD_CREDENTIALS',
  'auth/wrong-password': 'BAD_CREDENTIALS',
  'auth/user-not-found': 'BAD_CREDENTIALS',
  'auth/missing-password': 'BAD_CREDENTIALS',
};

async function translated<T>(work: () => Promise<T>, creating = false): Promise<T> {
  try {
    return await work();
  } catch (e) {
    if (e instanceof AccountError) throw e;
    const code = (e as { code?: string }).code ?? '';
    const error = known[code];
    throw new AccountError(creating && (!error || error === 'BAD_CREDENTIALS') ? 'CANNOT_CREATE' : (error ?? 'UNKNOWN'));
  }
}

class Gateway implements AuthGateway {
  constructor(private auth: Auth) {}

  observe(listener: (user: AccountUser | null) => void) {
    onAuthStateChanged(this.auth, (u) =>
      listener(u && { uid: u.uid, email: u.email ?? '', google: !u.providerData.some((p) => p.providerId === 'password') }),
    );
  }

  private user() {
    const user = this.auth.currentUser;
    if (!user) throw new AccountError('EXPIRED');
    return user;
  }

  signUp = (email: string, password: string) =>
    translated(async () => void (await createUserWithEmailAndPassword(this.auth, email, password)), true);

  signIn = (email: string, password: string) =>
    translated(async () => void (await signInWithEmailAndPassword(this.auth, email, password)));

  signInWithGoogle = () => translated(async () => void (await signInWithPopup(this.auth, new GoogleAuthProvider())));

  async sendPasswordReset(email: string) {
    try {
      await translated(() => sendPasswordResetEmail(this.auth, email));
    } catch (e) {
      // An unknown address must look the same as a known one.
      if (!(e instanceof AccountError) || e.error !== 'BAD_CREDENTIALS') throw e;
    }
  }

  reauthenticate = (password: string | null) =>
    translated(async () => {
      const user = this.user();
      if (password === null) await reauthenticateWithPopup(user, new GoogleAuthProvider());
      else await reauthenticateWithCredential(user, EmailAuthProvider.credential(user.email ?? '', password));
    });

  async verify() {
    try {
      await translated(() => this.user().reload());
    } catch (e) {
      // A deleted user comes back as "user not found".
      throw e instanceof AccountError && e.error === 'BAD_CREDENTIALS' ? new AccountError('EXPIRED') : e;
    }
  }

  delete = () => translated(() => deleteUser(this.user()));

  signOut = () => translated(() => signOut(this.auth));
}

class Store implements CloudStore {
  constructor(private db: Firestore) {}

  async update(uid: string, change: Parameters<CloudStore['update']>[1]) {
    const ref = doc(this.db, 'users', uid);
    await runTransaction(this.db, async (tx) => {
      const snapshot = await tx.get(ref);
      const data = snapshot.data();
      const next = change(data ? { progress: String(data.progress ?? ''), schemaVersion: Number(data.schemaVersion ?? 0) } : null);
      if (next) tx.set(ref, { ...next, updatedAt: serverTimestamp() });
    });
  }

  // In a transaction, so that offline it fails instead of staying queued.
  async delete(uid: string) {
    await runTransaction(this.db, async (tx) => void tx.delete(doc(this.db, 'users', uid)));
  }
}

export function createFirebase() {
  const app = initializeApp(firebaseConfig);
  const auth = initializeAuth(app, {
    persistence: [indexedDBLocalPersistence, browserLocalPersistence],
    ...(GOOGLE_SIGN_IN ? { popupRedirectResolver: browserPopupRedirectResolver } : {}),
  });
  const db = getFirestore(app);
  if (emulators) {
    connectAuthEmulator(auth, `http://${emulators.host}:${emulators.auth}`, { disableWarnings: true });
    connectFirestoreEmulator(db, emulators.host, emulators.firestore);
  }
  return { auth: new Gateway(auth), cloud: new Store(db) };
}
