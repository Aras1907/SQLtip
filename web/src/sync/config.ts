/** The key and ids come from web/.env.local at build time; access is controlled by firestore.rules. */
const live = {
  projectId: 'sqltip',
  appId: import.meta.env.VITE_FIREBASE_APP_ID,
  apiKey: import.meta.env.VITE_FIREBASE_API_KEY,
  authDomain: 'sqltip.firebaseapp.com',
  messagingSenderId: import.meta.env.VITE_FIREBASE_SENDER_ID,
  storageBucket: 'sqltip.firebasestorage.app',
};

/** "Continue with Google" is shown only when web/.env.local turns it on; see docs/FIREBASE.md. */
export const GOOGLE_SIGN_IN = import.meta.env.VITE_GOOGLE_SIGN_IN === 'true';

/** Set only in the e2e build; the production bundle contains neither the hosts nor the demo project. */
export const emulators = import.meta.env.VITE_EMULATORS === '1' ? { host: '127.0.0.1', auth: 9099, firestore: 8080 } : null;

export const firebaseConfig = import.meta.env.VITE_EMULATORS === '1' ? { ...live, projectId: 'demo-sqltip', apiKey: 'demo-key' } : live;
