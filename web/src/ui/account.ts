/** Optional account: guests keep full use of the app. */
import { AccountError, authMessages, type SyncStatus } from '../sync/engine';
import { account, app, repository } from './context';
import { confirmDialog, dialog, fill, h } from './dom';

const statusText: Record<SyncStatus, string> = {
  syncing: 'Syncing...',
  synced: 'Progress is synced.',
  offline: 'Not synced: no connection. Your progress is safe here and will sync later.',
  outdated: 'Your account was saved by a newer version. Reload the page to sync.',
  idle: 'Waiting to sync.',
};

export const message = (e: unknown) => (e instanceof AccountError ? e.message : authMessages.UNKNOWN);
let notice = '';
export const clearNotice = () => { notice = ''; };

/** Runs an account action with its button disabled and its error shown in [out]. */
export async function act(button: HTMLButtonElement, out: HTMLElement, work: () => Promise<void>) {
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

async function logOut() {
  notice = '';
  if (!(await app.sync!.signOut(false))) {
    confirmDialog('Not synced yet', 'Some progress has not reached your account. If you log out now, it is lost.',
      'Log out anyway', 'Stay logged in', () => void app.sync!.signOut(true));
  }
}

const initial = (email: string) => (email.trim()[0] ?? '?').toUpperCase();

function accountMenu(email: string) {
  dialog('Account', (close) => [
    h('p', { class: 'address' }, `Logged in as ${email}`),
    h('button', { class: 'outline', onclick: () => { close(); void logOut(); } }, 'Log out'),
    h('div', { class: 'row end' },
      h('button', { class: 'quiet', onclick: close }, 'Close'),
      h('a', { class: 'button', href: '#/profile', onclick: close }, 'Profile')),
  ]);
}

/** "Log in" while logged out, an avatar with the initial while logged in. Used in the header and in the side navigation. */
export function accountEntry() {
  const el = h('div', { class: 'account-entry' });
  let shown = '';
  const draw = () => {
    const user = account().user;
    // Someone who was logged in is not offered "Log in" while the account is still loading.
    const next = user ? `in ${user.email}` : repository.owner !== null && !app.sync && !app.accountUnavailable ? 'loading' : 'out';
    if (next === shown) return;
    shown = next;
    fill(el,
      user ? h('button', { type: 'button', class: 'avatar', 'aria-label': `Account: ${user.email}`, 'aria-haspopup': 'dialog', onclick: () => accountMenu(user.email) },
        h('span', { class: 'initial', 'aria-hidden': 'true' }, initial(user.email)))
        : next === 'out' ? h('a', { class: 'button outline login', href: '#/login' }, 'Log in') : null);
  };
  draw();
  return { el, update: draw };
}

function deleteAccount(google: boolean) {
  const password = h('input', { type: 'password', autocomplete: 'current-password', required: true });
  const out = h('p', { role: 'alert', class: 'error' });
  dialog('Delete account?', (close) => {
    const submit = h('button', { type: 'submit' }, 'Delete');
    const form = h('form', { novalidate: true, class: 'stack' },
      h('p', {}, 'This deletes your login, your progress in the cloud and the copy on this device. It cannot be undone.'),
      google ? h('p', {}, 'Google asks you to confirm.') : h('label', {}, h('span', {}, 'Password'), password),
      out,
      h('div', { class: 'row end' }, h('button', { type: 'button', class: 'quiet', onclick: close }, 'Keep account'), submit));
    form.addEventListener('submit', (e) => {
      e.preventDefault();
      if (!google && !password.value) { out.textContent = 'Enter your password.'; return; }
      void act(submit, out, async () => {
        await app.sync!.deleteAccount(google ? null : password.value);
        notice = 'Your account and its cloud data were deleted.';
        close();
        // The screen may have been redrawn while the notice was still empty.
        repository.notify();
      });
    });
    return [form];
  });
}

/** The account card of the profile. */
export function accountSection() {
  const el = h('section', { class: 'panel account', 'aria-labelledby': 'account-title' });
  const draw = () => {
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
      h('p', { class: 'address' }, `Logged in as ${user.email}`),
      h('p', { class: 'small', id: 'sync-status', role: 'status', 'data-status': state.status }, statusText[state.status]),
      h('div', { class: 'row' },
        h('button', { onclick: (e: Event) => void act(e.currentTarget as HTMLButtonElement, out, logOut) }, 'Log out'),
        h('button', { class: 'outline', onclick: () => void app.sync!.sync() }, 'Sync now'),
        h('button', { class: 'quiet', onclick: () => deleteAccount(user.google) }, 'Delete account')),
    ] : [
      h('p', {}, state.expired
        ? 'Your session ended. Log in again to keep syncing. Progress on this device is kept; logging in with a different account removes it.'
        : 'Optional: log in to keep your progress across devices.'),
      h('div', { class: 'row' },
        h('a', { class: 'button', href: '#/login' }, 'Log in'),
        h('a', { class: 'button outline', href: '#/login/create' }, 'Create account'),
        state.expired ? h('button', {
          class: 'quiet',
          onclick: () => confirmDialog('Remove from this device?', 'Progress that was not synced is lost. The account itself is not changed.',
            'Remove', 'Cancel', () => void app.sync!.removeLocal()),
        }, 'Remove from this device') : null),
    ], out);
    if (focused) [...el.querySelectorAll<HTMLElement>('button, a')].find((b) => b.textContent === focused)?.focus();
  };
  draw();
  return { el, update: draw };
}

/** The short card beside the map on wide screens. */
export function accountCard() {
  const user = account().user;
  return h('section', { class: 'panel', 'aria-labelledby': 'side-account' },
    h('h2', { id: 'side-account' }, 'Account'),
    user ? [h('p', { class: 'address' }, `Logged in as ${user.email}`), h('a', { class: 'button outline', href: '#/profile' }, 'Manage account')]
      : [h('p', {}, 'Keep your progress on every device.'), h('a', { class: 'button', href: '#/login' }, 'Log in')]);
}
