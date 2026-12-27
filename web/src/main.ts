import './style.css';
import { exam, exercise, unit, type Exercise } from './content';
import { account, app, clearDrafts, failures, feedback, forgetLocalState, repository, result, revealedInReview, runner, session, shown, type View } from './ui/context';
import { confirmDialog, fill, h } from './ui/dom';
import { SyncEngine } from './sync/engine';
import { discardExam, examView, resultView } from './ui/exam';
import { APK_URL, home } from './ui/home';
import { reviewView, unitView } from './ui/lesson';
import { privacy } from './ui/privacy';
import { profile } from './ui/profile';
import { sandbox } from './ui/sandbox';
import * as rules from './progress/rules';

const title = h('h1', { id: 'title', tabindex: -1 });
const back = h('a', { class: 'back', href: '#/', 'aria-label': 'Back' }, '←');
const links = h('nav', { 'aria-label': 'Main' }, h('a', { href: '#/sandbox' }, 'Sandbox'), h('a', { href: '#/profile' }, 'Profile'));
const main = h('main', { id: 'main' });
fill(document.querySelector('#app')!,
  h('a', { class: 'skip', href: '#main', onclick: (e: Event) => { e.preventDefault(); title.focus(); } }, 'Skip to content'),
  h('header', {}, back, title, links),
  main,
  h('footer', {}, h('a', { href: '#/privacy' }, 'Privacy'), h('a', { href: APK_URL }, 'Android app'), h('a', { href: 'https://github.com/Aras1907/SQLtip' }, 'Source')));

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
      for (const map of [feedback, failures, shown.hint, shown.solution]) for (const key of map.keys()) if (key.startsWith('review:')) map.delete(key);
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
  if (name === 'profile') return profile();
  if (name === 'sandbox') return sandbox();
  if (name === 'privacy') return privacy();
  return home();
}

function render() {
  view?.destroy?.();
  route = current();
  view = build(route);
  title.textContent = view.title;
  document.title = view.title === 'SQLtip' ? 'SQLtip - learn SQL' : `${view.title} - SQLtip`;
  const atHome = view.title === 'SQLtip';
  back.hidden = atHome;
  links.hidden = route.startsWith('exam/') && !!session();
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
  title.focus();
}

window.addEventListener('hashchange', navigate);
repository.subscribe(() => view?.update?.());
// Another tab changed the stored progress.
window.addEventListener('storage', () => repository.notify());

// An exam that was running when the page was closed comes straight back.
const resumed = session();
if (resumed && current() !== `exam/${resumed.examId}`) location.replace(`#/exam/${resumed.examId}`);
history.replaceState({ depth }, '');
render();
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
        // The home screen only depends on whether someone is signed in; the profile shows the status.
        if (route === 'profile' || now !== signedIn || repository.owner !== owner) view?.update?.();
        signedIn = now;
        owner = repository.owner;
      },
      () => {
        forgetLocalState();
        // Stay on the profile screen, where the account is managed; leave anything else.
        if (current() !== 'profile') location.replace('#/');
      });
    app.sync.start();
    const resume = () => { if (document.visibilityState === 'visible') app.sync?.resume(); };
    document.addEventListener('visibilitychange', resume);
    window.addEventListener('focus', resume);
    window.addEventListener('online', resume);
  } catch {
    app.accountUnavailable = true;
  }
  view?.update?.();
}
void startAccount();
