/** The same facts as PRIVACY.md. */
import type { View } from './context';
import { h } from './dom';

const list = (...items: string[]) => h('ul', {}, items.map((i) => h('li', {}, i)));

export function privacy(): View {
  const el = h('article', { class: 'stack prose narrow' },
    h('h2', {}, 'As a guest'),
    h('p', {}, 'Your progress, and the text you type into exercises, stay in this browser (or on your Android device). Nothing about you is sent to us. SQL runs on your own device.'),
    h('h2', {}, 'With an account'),
    h('p', {}, 'An account is optional. If you create one, two things are stored:'),
    list(
      'your login, kept by Firebase Authentication: your email address and password (we never see your password), or, if you continue with Google, your email address and the name, profile picture and account id that Google sends. SQLtip shows only the email address;',
      'your progress: solved exercises, mistakes, exam scores and the days you practised, in Cloud Firestore in the eur3 (Europe) location, readable and writable only by your account.'),
    h('p', {}, 'Your SQL answers are not uploaded.'),
    h('h2', {}, 'Who processes it'),
    h('p', {}, 'Google, through Firebase (authentication, database and website hosting), under Google\'s own privacy terms. Like any web host and login service, Google processes technical data such as your IP address and keeps security logs. Authentication data may be processed outside Europe.'),
    h('p', {}, 'There are no ads, no analytics, no tracking cookies and no third-party fonts or scripts. The login state is kept in your browser\'s storage. Where "Continue with Google" is offered, the site may load Google\'s sign-in script, mainly on phones and in Safari.'),
    h('h2', {}, 'Deleting it'),
    list(
      'Profile, Delete account: removes your cloud progress and your login.',
      'Profile, Reset progress: erases your progress, also in your account.',
      'Clearing this site\'s data in your browser, or uninstalling the Android app, removes the local copy.'),
    h('h2', {}, 'Contact'),
    h('p', {}, 'Open an issue at ', h('a', { href: 'https://github.com/Aras1907/SQLtip/issues' }, 'github.com/Aras1907/SQLtip/issues'),
      '. Issues are public: do not post your email address or other personal details there.'));
  return { title: 'Privacy', el };
}
