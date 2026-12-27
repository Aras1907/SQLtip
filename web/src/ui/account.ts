/** Optional account: guests keep full use of the app. */
import { GOOGLE_SIGN_IN } from '../sync/config';
import { AccountError, authMessages, type SyncStatus } from '../sync/engine';
import { account, app } from './context';
import { confirmDialog, dialog, fill, h } from './dom';

const statusText: Record<SyncStatus, string> = {
  syncing: 'Syncing...',
  synced: 'Progress is synced.',
  offline: 'Not synced: no connection. Your progress is safe here and will sync later.',
  outdated: 'Your account was saved by a newer version. Reload the page to sync.',
  idle: 'Waiting to sync.',
};

const message = (e: unknown) => (e instanceof AccountError ? e.message : authMessages.UNKNOWN);
let notice = '';
let draw = () => {};

/** Runs an account action with its buttons disabled and its error shown in [out]. */
async function act(button: HTMLButtonElement, out: HTMLElement, work: () => Promise<void>) {
  button.disabled = true;
  out.textContent = '';
  try {
    await work();
  } catch (e) {
    out.textContent = message(e);
  } finally {
    button.disabled = false;
  }
}

function field(label: string, type: string, autocomplete: string) {
  const input = h('input', { type, autocomplete, required: true, autocapitalize: 'off' });
  return { input, el: h('label', {}, h('span', {}, label), input) };
}

function credentials(create: boolean) {
  const email = field('Email', 'email', 'username');
  const password = field('Password', 'password', create ? 'new-password' : 'current-password');
  const out = h('p', { role: 'alert' });
  dialog(create ? 'Create account' : 'Sign in', (close) => {
    const submit = h('button', { type: 'submit' }, create ? 'Create' : 'Sign in');
    const form = h('form', { novalidate: true, class: 'stack' },
      email.el, password.el,
      create ? h('p', { class: 'small' }, 'Your email is used only to sign in. ', h('a', { href: '#/privacy', onclick: close }, 'Privacy')) : null,
      !create ? h('button', {
        type: 'button', class: 'quiet',
        onclick: (e: Event) => {
          if (!email.input.value.trim()) { out.textContent = 'Enter your email address first.'; return; }
          void act(e.target as HTMLButtonElement, out, async () => {
            await app.auth!.sendPasswordReset(email.input.value.trim());
            out.textContent = 'If an account exists for that address, a reset email is on its way.';
          });
        },
      }, 'Forgot password?') : null,
      GOOGLE_SIGN_IN ? h('button', {
        type: 'button', class: 'outline',
        onclick: (e: Event) => void act(e.target as HTMLButtonElement, out, async () => { await app.auth!.signInWithGoogle(); close(); }),
      }, 'Continue with Google') : null,
      out,
      h('div', { class: 'row end' }, h('button', { type: 'button', class: 'quiet', onclick: close }, 'Cancel'), submit));
    form.addEventListener('submit', (e) => {
      e.preventDefault();
      const address = email.input.value.trim();
      if (!address || !password.input.value) { out.textContent = 'Enter your email and password.'; return; }
      void act(submit, out, async () => {
        await (create ? app.auth!.signUp(address, password.input.value) : app.auth!.signIn(address, password.input.value));
        notice = '';
        close();
        draw();
      });
    });
    return [form];
  });
}

function deleteAccount(google: boolean) {
  const password = field('Password', 'password', 'current-password');
  const out = h('p', { role: 'alert' });
  dialog('Delete account?', (close) => {
    const submit = h('button', { type: 'submit' }, 'Delete');
    const form = h('form', { novalidate: true, class: 'stack' },
      h('p', {}, 'This deletes your login, your progress in the cloud and the copy on this device. It cannot be undone.'),
      google ? null : password.el,
      out,
      h('div', { class: 'row end' }, h('button', { type: 'button', class: 'quiet', onclick: close }, 'Keep account'), submit));
    form.addEventListener('submit', (e) => {
      e.preventDefault();
      if (!google && !password.input.value) { out.textContent = 'Enter your password.'; return; }
      void act(submit, out, async () => {
        await app.sync!.deleteAccount(google ? null : password.input.value);
        notice = 'Your account and its cloud data were deleted.';
        close();
        draw();
      });
    });
    return [form];
  });
}

export function accountSection() {
  const el = h('section', { class: 'stack', 'aria-labelledby': 'account-title' });
  draw = () => {
    const state = account();
    const user = state.user;
    const focused = el.contains(document.activeElement) ? document.activeElement!.textContent : null;
    const title = h('h2', { id: 'account-title' }, 'Account');
    if (!app.sync) {
      fill(el, title, h('p', {}, app.accountUnavailable ? 'Accounts are unavailable right now. You can keep learning as a guest.' : 'Loading...'));
      return;
    }
    const out = h('p', { role: 'status' }, notice);
    fill(el, title, user ? [
      h('p', {}, `Signed in as ${user.email}`),
      h('p', { class: 'small', id: 'sync-status', role: 'status', 'data-status': state.status }, statusText[state.status]),
      h('div', { class: 'row' },
        h('button', { class: 'outline', onclick: () => void app.sync!.sync() }, 'Sync now'),
        h('button', {
          class: 'outline',
          onclick: (e: Event) => void act(e.target as HTMLButtonElement, out, async () => {
            notice = '';
            if (!(await app.sync!.signOut(false))) {
              confirmDialog('Not synced yet', 'Some progress has not reached your account. If you sign out now, it is lost.',
                'Sign out anyway', 'Stay signed in', () => void app.sync!.signOut(true));
            }
          }),
        }, 'Sign out'),
        h('button', { class: 'quiet', onclick: () => deleteAccount(user.google) }, 'Delete account')),
    ] : [
      h('p', {}, state.expired
        ? 'Your session ended. Sign in again to keep syncing. Progress on this device is kept; signing in with a different account removes it.'
        : 'Optional: sign in to keep your progress across devices.'),
      h('div', { class: 'row' },
        h('button', { onclick: () => credentials(false) }, 'Sign in'),
        h('button', { class: 'outline', onclick: () => credentials(true) }, 'Create account'),
        state.expired ? h('button', {
          class: 'quiet',
          onclick: () => confirmDialog('Remove from this device?', 'Progress that was not synced is lost. The account itself is not changed.',
            'Remove', 'Cancel', () => void app.sync!.removeLocal()),
        }, 'Remove from this device') : null),
    ], out);
    if (focused) [...el.querySelectorAll('button')].find((b) => b.textContent === focused)?.focus();
  };
  draw();
  return { el, update: () => draw() };
}
