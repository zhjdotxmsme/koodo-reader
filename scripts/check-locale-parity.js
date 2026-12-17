#!/usr/bin/env node
// check-locale-parity.js — guard: the maintained Android locale (zh-CN) must
// define every key en.json defines, so a shipped string can never fall back to
// raw English in the Chinese UI.
//
//   node scripts/check-locale-parity.js        # verify, exit 0/2
//   node scripts/check-locale-parity.js --verbose
//
// Other locales are intentionally partial (see locales/manifest.json) and are
// only summarised. Keys are compared as a flat dotted tree, so a nested object
// missing one leaf is reported by its leaf path.
'use strict';

const fs = require('fs');
const path = require('path');

const ROOT = path.join(__dirname, '..');
const LOCALES_DIR = path.join(
  ROOT, 'android', 'app', 'src', 'main', 'assets', 'locales',
);
const REFERENCE = 'en.json';
/** Locales that must be complete. */
const REQUIRED = ['zh-CN.json'];

/** Flatten a JSON object into its leaf key paths. */
function flatten(value, prefix = '') {
  if (value === null || typeof value !== 'object' || Array.isArray(value)) {
    return [prefix];
  }
  return Object.entries(value).flatMap(([key, child]) =>
    flatten(child, prefix ? `${prefix}.${key}` : key),
  );
}

function loadKeys(file) {
  return new Set(flatten(JSON.parse(fs.readFileSync(file, 'utf8'))));
}

function main() {
  const verbose = process.argv.includes('--verbose');
  const reference = loadKeys(path.join(LOCALES_DIR, REFERENCE));
  const locales = fs
    .readdirSync(LOCALES_DIR)
    .filter((name) => name.endsWith('.json') && name !== REFERENCE && name !== 'manifest.json')
    .sort();

  const problems = [];
  for (const locale of locales) {
    const keys = loadKeys(path.join(LOCALES_DIR, locale));
    const missing = [...reference].filter((key) => !keys.has(key));
    const extra = [...keys].filter((key) => !reference.has(key));
    const required = REQUIRED.includes(locale);

    if (required && missing.length > 0) {
      problems.push(`${locale} is missing ${missing.length} key(s) of ${REFERENCE}:`);
      for (const key of missing) problems.push(`    - ${key}`);
    } else if (verbose || missing.length === 0) {
      console.log(
        `[check-locale-parity] ${locale}: ${keys.size} keys, ` +
          `${missing.length} missing${extra.length ? `, ${extra.length} extra` : ''}` +
          `${required ? ' (required)' : ''}`,
      );
    } else {
      console.log(
        `[check-locale-parity] ${locale}: ${keys.size} keys, ${missing.length} missing (partial, allowed)`,
      );
    }
    if (verbose && extra.length > 0) {
      console.log(`[check-locale-parity] ${locale} has ${extra.length} key(s) not in ${REFERENCE}:`);
      for (const key of extra) console.log(`    + ${key}`);
    }
  }

  if (problems.length > 0) {
    console.error('[check-locale-parity] MISMATCH:');
    for (const problem of problems) console.error(`  ${problem}`);
    console.error('[check-locale-parity] add the missing translations (or remove the stale reference key).');
    process.exit(2);
  }
  console.log(
    `[check-locale-parity] OK — ${REQUIRED.join(', ')} cover all ${reference.size} keys of ${REFERENCE}`,
  );
}

if (require.main === module) main();
module.exports = { flatten };
