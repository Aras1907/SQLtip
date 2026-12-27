import './quiet';
import sqlite3InitModule from '@sqlite.org/sqlite-wasm';
import { handle } from './handle';
import type { Request } from './protocol';

const scope = self as unknown as Worker;

sqlite3InitModule().then(
  (sqlite) => {
    scope.onmessage = (event: MessageEvent<Request>) => {
      try {
        scope.postMessage({ type: 'result', value: handle(sqlite, event.data) });
      } catch (e) {
        scope.postMessage({ type: 'error', message: String(e) });
      }
    };
    scope.postMessage({ type: 'ready' });
  },
  (e) => scope.postMessage({ type: 'failed', message: String(e) }),
);
