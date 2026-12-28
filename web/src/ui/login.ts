/** The full login screen: email or Google, or carry on as a guest. */
import { GOOGLE_SIGN_IN } from '../sync/config';
import { act, clearNotice } from './account';
import { mascot } from './art';
import { account, app, type View } from './context';
import { h } from './dom';

/** Kept while the privacy page is open. A password is never kept. */
let typed = '';

export function login(create: boolean): View {
  let busy = false;
  let left = false;
  const address = h('input', { id: 'email', name: 'email', type: 'email', autocomplete: 'username', autocapitalize: 'off', spellcheck: 'false', required: true });
  address.value = typed;
  address.addEventListener('input', () => { typed = address.value; });
  const password = h('input', { id: 'password', name: 'password', type: 'password', autocapitalize: 'off', required: true });
  const reveal = h('button', { type: 'button', class: 'quiet reveal' });
  const show = (visible: boolean) => {
    password.type = visible ? 'text' : 'password';
    reveal.textContent = visible ? 'Hide' : 'Show';
    reveal.setAttribute('aria-label', visible ? 'Hide password' : 'Show password');
  };
  reveal.addEventListener('click', () => show(password.type === 'password'));
  show(false);
  const out = h('p', { role: 'alert', class: 'error' });
  const unavailable = h('p', { role: 'status', class: 'small' });
  const submit = h('button', { type: 'submit', class: 'primary-action' });
  const google = GOOGLE_SIGN_IN ? h('button', { type: 'button', class: 'outline google' }, 'Continue with Google') : null;
  const forgot = h('button', { type: 'button', class: 'quiet forgot' }, 'Forgot password?');
  const modes = ([[false, 'Log in'], [true, 'Create account']] as const).map(([value, label]) =>
    ({ value, el: h('button', { type: 'button', class: 'segment', onclick: () => { create = value; out.textContent = ''; draw(); } }, label) }));
  const expired = h('p', {}, 'Your session ended. Log in again to keep syncing. Progress on this device is kept; logging in with a different account removes it.');

  /** Back to where the user came from. */
  const leave = () => {
    if (left || !location.hash.startsWith('#/login')) return;
    left = true;
    if ((history.state?.depth ?? 0) > 0) history.back();
    else location.replace('#/');
  };

  const form = h('form', { novalidate: true, class: 'panel stack' },
    h('div', { class: 'switch', role: 'group', 'aria-label': 'Log in or create an account' }, modes.map((m) => m.el)),
    expired,
    google,
    google ? h('p', { class: 'divider' }, 'or') : null,
    h('div', { class: 'field' }, h('label', { for: 'email' }, 'Email'), address),
    h('div', { class: 'field' }, h('label', { for: 'password' }, 'Password'), h('div', { class: 'secret' }, password, reveal)),
    forgot,
    out,
    unavailable,
    submit,
    h('p', { class: 'small' }, 'Your email is used only to log in. ', h('a', { href: '#/privacy' }, 'Privacy')));

  function draw() {
    const title = create ? 'Create account' : 'Log in';
    view.title = title;
    const heading = document.querySelector('#title');
    if (heading && location.hash.startsWith('#/login')) heading.textContent = title;
    for (const m of modes) m.el.setAttribute('aria-pressed', String(m.value === create));
    password.setAttribute('autocomplete', create ? 'new-password' : 'current-password');
    submit.textContent = busy ? (create ? 'Creating account...' : 'Logging in...') : title;
    forgot.hidden = create;
    expired.hidden = !account().expired;
    unavailable.textContent = app.sync ? '' : app.accountUnavailable ? 'Accounts are unavailable right now. You can keep learning as a guest.' : 'Loading...';
    for (const button of [submit, forgot, google, ...modes.map((m) => m.el)]) if (button) button.disabled = busy || (!app.sync && !modes.some((m) => m.el === button));
    form.setAttribute('aria-busy', String(busy));
  }

  async function attempt(work: () => Promise<void>) {
    if (busy || !app.auth) return;
    busy = true;
    draw();
    out.textContent = '';
    out.classList.add('error');
    await act(submit, out, async () => {
      await work();
      clearNotice();
      typed = '';
      password.value = '';
    });
    busy = false;
    draw();
    if (account().user) leave();
  }

  form.addEventListener('submit', (e) => {
    e.preventDefault();
    const email = address.value.trim();
    if (!email || !password.value) { out.classList.add('error'); out.textContent = 'Enter your email and password.'; return; }
    void attempt(() => (create ? app.auth!.signUp(email, password.value) : app.auth!.signIn(email, password.value)));
  });
  // Called straight from the click, or the browser would block the popup.
  google?.addEventListener('click', () => void attempt(() => app.auth!.signInWithGoogle()));
  forgot.addEventListener('click', () => {
    const email = address.value.trim();
    if (!email) { out.classList.add('error'); out.textContent = 'Enter your email address first.'; return; }
    out.classList.add('error');
    void act(forgot, out, async () => {
      await app.auth!.sendPasswordReset(email);
      out.classList.remove('error');
      out.textContent = 'If an account exists for that address, a reset email is on its way.';
    });
  });

  const view: View = {
    title: '',
    el: h('div', { class: 'stack login-screen' },
      h('div', { class: 'centre' }, mascot('happy', 'large')),
      form,
      h('button', { type: 'button', class: 'quiet guest', onclick: leave }, 'Continue as guest')),
    update: () => {
      draw();
      if (account().user && !busy) leave();
    },
  };
  draw();
  return view;
}
