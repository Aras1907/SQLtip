/** Must be imported before SQLite starts: failed user queries are expected and must not log to the console. */
(globalThis as { sqlite3ApiConfig?: unknown }).sqlite3ApiConfig = {
  warn: () => {},
  error: () => {},
  disable: { vfs: { opfs: true, 'opfs-wl': true, kvvfs: true } },
};
