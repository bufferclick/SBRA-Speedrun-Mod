#!/usr/bin/env node
/*
 * Parse-tree gate for the mobile Java sources (no JDK needed).
 *
 *   node mobilemod/tools/jcheck.js mobilemod/java/com/sbramod/*.java
 *
 * java-parser is ESM-only (v3) and is not vendored: install it once into the
 * gitignored build dir —
 *   npm i --prefix build/jcheck java-parser
 * The script skips quietly when the module is missing, because the CI build job
 * compiles these sources with real javac against android.jar; this only saves a
 * ~7 minute round trip for syntax slips.
 */
import { existsSync, readFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';
import path from 'node:path';

const roots = [
  path.resolve(process.cwd(), 'build/jcheck/node_modules/java-parser'),
  path.resolve(import.meta.dirname, '../../build/jcheck/node_modules/java-parser'),
  '/home/user/jcheck/node_modules/java-parser',
];
let parse = null;
for (const root of roots) {
  const entry = path.join(root, 'src/index.js');
  if (!existsSync(entry)) continue;
  try {
    parse = (await import(pathToFileURL(entry).href)).parse;
    if (typeof parse === 'function') break;
    parse = null;
  } catch { /* try next */ }
}
if (!parse) {
  console.log('SKIP jcheck: java-parser not found (npm i --prefix build/jcheck java-parser)');
  process.exit(0);
}

let bad = 0;
for (const f of process.argv.slice(2)) {
  try {
    parse(readFileSync(f, 'utf8'));
    console.log(`OK   ${f}`);
  } catch (e) {
    bad++;
    const line = e?.location?.start?.line ?? '?';
    console.log(`FAIL ${f}:${line} ${String(e.message).split('\n')[0]}`);
  }
}
process.exit(bad ? 1 : 0);
