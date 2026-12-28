// Builds the e2e bundle and runs Playwright against it, served by the Firebase emulators with the
// production headers. The only difference: the CSP also allows the local emulators.
// Needs the Firebase CLI on PATH (and the Java version it asks for).
import { spawnSync } from 'node:child_process';
import { readFileSync, writeFileSync, rmSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

const web = fileURLToPath(new URL('..', import.meta.url));
const root = fileURLToPath(new URL('../..', import.meta.url));
const config = JSON.parse(readFileSync(`${root}/firebase.json`, 'utf8'));
config.hosting.public = 'web/dist-e2e';
delete config.hosting.predeploy;
for (const header of config.hosting.headers[0].headers) {
  if (header.key === 'Content-Security-Policy') {
    header.value = header.value.replace("connect-src 'self'", "connect-src 'self' http://127.0.0.1:9099 http://127.0.0.1:8080")
      // The emulator serves the sign-in frame itself.
      .replace('frame-src ', 'frame-src http://127.0.0.1:9099 ');
  }
}
writeFileSync(`${root}/firebase.e2e.json`, JSON.stringify(config, null, 2));

const run = (command, args, cwd) => spawnSync(command, args, { cwd, stdio: 'inherit' }).status ?? 1;
let status = run('npm', ['run', '--silent', 'build:e2e'], web);
if (status === 0) {
  const test = `npm exec --prefix web -- playwright test -c web/playwright.config.ts ${process.argv.slice(2).join(' ')}`;
  status = run('firebase', ['emulators:exec', '--project', 'demo-sqltip', '--config', 'firebase.e2e.json', test], root);
}
rmSync(`${root}/firebase.e2e.json`);
process.exit(status);
