import '../src/engine/quiet';
import sqlite3InitModule from '@sqlite.org/sqlite-wasm';

export const sqlite = await sqlite3InitModule();
