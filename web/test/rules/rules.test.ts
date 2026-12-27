/** firestore.rules against the Firestore emulator: npm run test:rules */
import { readFileSync } from 'node:fs';
import { assertFails, assertSucceeds, initializeTestEnvironment, type RulesTestEnvironment } from '@firebase/rules-unit-testing';
import { collection, deleteDoc, doc, getDoc, getDocs, serverTimestamp, setDoc, Timestamp, updateDoc } from 'firebase/firestore';
import { afterAll, beforeAll, beforeEach, describe, it } from 'vitest';

let env: RulesTestEnvironment;
const good = () => ({ progress: '{}', schemaVersion: 1, updatedAt: serverTimestamp() });
const as = (uid: string, provider: 'password' | 'anonymous' = 'password') =>
  env.authenticatedContext(uid, { firebase: { sign_in_provider: provider, identities: {} } }).firestore();
const seed = () => env.withSecurityRulesDisabled((c) => setDoc(doc(c.firestore(), 'users/ann'), { progress: '{}', schemaVersion: 2, updatedAt: Timestamp.now() }));

beforeAll(async () => {
  env = await initializeTestEnvironment({
    projectId: 'demo-sqltip',
    firestore: { rules: readFileSync(new URL('../../../firestore.rules', import.meta.url), 'utf8') },
  });
});
beforeEach(() => env.clearFirestore());
afterAll(() => env.cleanup());

describe('owner', () => {
  it('can create, read, update and delete their own document', async () => {
    const ref = doc(as('ann'), 'users/ann');
    await assertSucceeds(getDoc(ref));
    await assertSucceeds(setDoc(ref, good()));
    await assertSucceeds(getDoc(ref));
    await assertSucceeds(setDoc(ref, { ...good(), schemaVersion: 2 }));
    await assertSucceeds(deleteDoc(ref));
  });

  it('can delete a document of a newer format but not downgrade it', async () => {
    await seed();
    const ref = doc(as('ann'), 'users/ann');
    await assertFails(setDoc(ref, good()));
    await assertFails(updateDoc(ref, { schemaVersion: 1, updatedAt: serverTimestamp() }));
    await assertSucceeds(deleteDoc(ref));
  });
});

describe('everyone else', () => {
  it.each([
    ['another user', () => as('bob')],
    ['a signed-out visitor', () => env.unauthenticatedContext().firestore()],
    ['an anonymous login with the same id', () => as('ann', 'anonymous')],
  ])('denies %s', async (_, db) => {
    await seed();
    const ref = doc(db(), 'users/ann');
    await assertFails(getDoc(ref));
    await assertFails(setDoc(ref, { ...good(), schemaVersion: 2 }));
    await assertFails(deleteDoc(ref));
  });

  it('denies listing and other paths, also to the owner', async () => {
    const db = as('ann');
    await assertFails(getDocs(collection(db, 'users')));
    await assertFails(setDoc(doc(db, 'other/ann'), good()));
    await assertFails(setDoc(doc(db, 'users/ann/extra/x'), good()));
  });
});

describe('document shape', () => {
  it.each<[string, Record<string, unknown>]>([
    ['an extra field', { ...good(), email: 'x' }],
    ['a missing field', { progress: '{}', schemaVersion: 1 }],
    ['progress that is not text', { ...good(), progress: { a: 1 } }],
    ['oversized progress', { ...good(), progress: 'x'.repeat(200_001) }],
    ['a version that is not a whole number', { ...good(), schemaVersion: '1' }],
    ['version zero', { ...good(), schemaVersion: 0 }],
    ['a client-chosen time', { ...good(), updatedAt: Timestamp.fromMillis(0) }],
  ])('rejects %s', async (_, data) => {
    await assertFails(setDoc(doc(as('ann'), 'users/ann'), data));
  });

  it('accepts progress at the size limit', async () => {
    await assertSucceeds(setDoc(doc(as('ann'), 'users/ann'), { ...good(), progress: 'x'.repeat(200_000) }));
  });
});
