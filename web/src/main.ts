import './style.css';
import { exam, exercise, unit, type Exercise } from './content';
import { account, app, clearDrafts, failures, feedback, forgetLocalState, repository, result, revealedInReview, runner, session, shown, submitted, type View } from './ui/context';
import { icon, mascot } from './ui/art';
import { confirmDialog, fill, h } from './ui/dom';
import { SyncEngine } from './sync/engine';
import { discardExam, examView, resultView } from './ui/exam';
import { home } from './ui/home';
import { practice } from './ui/practice';
import { trophies } from './ui/trophies';
import { reviewView, unitView } from './ui/lesson';
import { privacy } from './ui/privacy';
import { profile } from './ui/profile';
import { sandbox } from './ui/sandbox';
import { accountEntry } from './ui/account';
import { login } from './ui/login';
import * as rules from './progress/rules';

const title = h('h1', { id: 'title', tabindex: -1 });
const back = h('a', { class: 'back', href: '#/', 'aria-label': 'Close' }, icon('close'));
const headerAccount = accountEntry();
const navAccount = accountEntry();
const header = h('header', {}, back, title, headerAccount.el);
const main = h('main', { id: 'main' });
const tabs = ([['learn', '', 'Learn'], ['practice', 'practice', 'Practice'], ['trophies', 'trophies', 'Trophies'], ['profile', 'profile', 'Profile']] as const)
  .map(([id, path, label]) => ({ id, el: h('a', { href: `#/${path}` }, h('span', { class: 'pill' }, icon(id === 'profile' ? 'person' : id === 'trophies' ? 'trophy' : id)), label) }));
const nav = h('nav', { class: 'tabs', 'aria-label': 'Main' },
  h('p', { class: 'brand', 'aria-hidden': 'true' }, mascot('idle', 'small'), 'SQLtip'),
  tabs.map((t) => t.el),
  navAccount.el);
const app_ = document.querySelector('#app')!;
fill(app_,
  h('a', { class: 'skip', href: '#main', onclick: (e: Event) => { e.preventDefault(); title.focus(); } }, 'Skip to content'),
  nav, header, main);

let view: View | null = null;
let route = '';
/** How many in-app pages are behind this one, so that "back" never leaves the site. */
let depth = Number(history.state?.depth ?? 0);

const current = () => location.hash.replace(/^#\/?/, '');

back.addEventListener('click', (e) => {
  if (depth > 0) {
    e.preventDefault();
    history.back();
  }
});

function build(path: string): View {
  const [name, argument = ''] = path.split('/');
  const p = repository.progress;
  if (name === 'unit' && unit(argument) && rules.unitUnlocked(p, argument)) return unitView(unit(argument)!);
  if (name === 'review') {
    const list = argument.split(',').map(exercise).filter((e): e is Exercise => !!e);
    if (list.length) {
      // A review must be answered from memory, not from last time's text.
      clearDrafts('review:');
      revealedInReview.clear();
      for (const map of [feedback, failures, shown.hint, submitted]) for (const key of map.keys()) if (key.startsWith('review:')) map.delete(key);
      return reviewView(list);
    }
  }
  if (name === 'exam') {
    const e = exam(argument);
    if (e && (rules.examUnlocked(p, e) || session()?.examId === e.id)) return examView(e, render);
  }
  if (name === 'result') {
    const r = result();
    const e = r && exam(r.examId);
    if (r && e) return resultView(e, r);
  }
  if (name === 'practice') return practice();
  if (name === 'trophies') return trophies();
  if (name === 'profile') return profile();
  if (name === 'sandbox') return sandbox();
  if (name === 'login') return account().user ? profile() : login(argument === 'create');
  if (name === 'privacy') return privacy();
  return home();
}

/** Where the close button leads when there is no earlier page. */
const parent = (path: string) => (path === 'sandbox' ? '#/practice' : path === 'privacy' ? '#/profile' : '#/');

function render() {
  view?.destroy?.();
  route = current();
  view = build(route);
  title.textContent = view.title;
  document.title = view.title === 'SQLtip' ? 'SQLtip - learn SQL' : `${view.title} - SQLtip`;
  back.hidden = !!view.tab;
  back.setAttribute('href', parent(route));
  nav.hidden = !view.tab;
  for (const t of tabs) {
    if (t.id === view.tab) t.el.setAttribute('aria-current', 'page');
    else t.el.removeAttribute('aria-current');
  }
  app_.className = `accent-${view.accent ?? 'bronze'}${view.tab ? ' tabbed' : ''}${view.tab === 'learn' ? ' learn' : ''}`;
  header.querySelector('.top')?.remove();
  if (view.header) title.after(view.header);
  headerAccount.el.hidden = !view.tab;
  headerAccount.update();
  navAccount.update();
  fill(main, view.el);
}

function navigate() {
  const next = current();
  const running = session();
  if (running && route === `exam/${running.examId}` && next !== route) {
    // Stay on the exam until the user has agreed to discard it.
    history.pushState({ depth }, '', `#/${route}`);
    // A second attempt to leave replaces the question instead of stacking another one.
    document.querySelectorAll('dialog').forEach((d) => d.remove());
    confirmDialog('Leave the exam?', 'This attempt and its answers will be discarded.', 'Leave', 'Stay', () => {
      discardExam();
      location.replace(`#/${next}`);
    });
    return;
  }
  feedback.clear();
  if (history.state?.depth === undefined) history.replaceState({ depth: ++depth }, '');
  else depth = history.state.depth;
  document.querySelectorAll('dialog').forEach((d) => d.close());
  render();
  window.scrollTo(0, 0);
  title.focus({ preventScroll: true });
  view?.ready?.();
}

// The map places itself at the current level, so the browser's own scroll memory must not.
history.scrollRestoration = 'manual';
window.addEventListener('hashchange', navigate);
const updateAccount = () => {
  headerAccount.update();
  navAccount.update();
};
repository.subscribe(() => {
  updateAccount();
  view?.update?.();
});
// Another tab changed the stored progress.
window.addEventListener('storage', () => repository.notify());

// An exam that was running when the page was closed comes straight back.
const resumed = session();
if (resumed && current() !== `exam/${resumed.examId}`) location.replace(`#/exam/${resumed.examId}`);
history.replaceState({ depth }, '');
render();
view!.ready?.();
void runner.start();

async function startAccount() {
  try {
    const { createFirebase } = await import('./sync/firebase');
    const firebase = createFirebase();
    app.auth = firebase.auth;
    let owner = repository.owner;
    let signedIn = false;
    app.sync = new SyncEngine(repository, firebase.auth, firebase.cloud,
      () => {
        const now = !!account().user;
        updateAccount();
        // The other screens only depend on whether someone is logged in; the profile shows the status.
        if (route === 'profile' || now !== signedIn || repository.owner !== owner) view?.update?.();
        signedIn = now;
        owner = repository.owner;
      },
      () => {
        forgetLocalState();
        // Stay where the account is managed; leave anything else.
        if (current() !== 'profile' && !current().startsWith('login')) location.replace('#/');
      });
    app.sync.start();
    const resume = () => { if (document.visibilityState === 'visible') app.sync?.resume(); };
    document.addEventListener('visibilitychange', resume);
    window.addEventListener('focus', resume);
    window.addEventListener('online', resume);
  } catch {
    app.accountUnavailable = true;
  }
  updateAccount();
  view?.update?.();
}
void startAccount();
