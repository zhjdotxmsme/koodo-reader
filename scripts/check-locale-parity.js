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

/**
 * Keys looked up dynamically (e.g. `t(state.reasonKey)` in LibraryScreen) that a
 * literal-only scanner cannot see. Keep them registered in en + REQUIRED locales.
 */
const DYNAMIC_KEY_REGISTRATIONS = [
  'Configure an AI model in Settings first',
  'No books to organize',
  'AI returned an unusable answer',
  'AI request failed',
];

/** en.json values allowed to contain CJK (language examples in a key label). */
const EN_CJK_VALUE_ALLOWLIST = new Set([
  'Suitable for most Chinese novels, eg. 第一章，第2回',
]);

/** value === key debug codes ending in one of these suffixes are never valid UI copy. */
const DEBUG_CODE_SUFFIX_RE = /(?: hint| label| unit| message)$/;

/** Flatten a JSON object into its leaf key paths. */
function flatten(value, prefix = '') {
  if (value === null || typeof value !== 'object' || Array.isArray(value)) {
    return [prefix];
  }
  return Object.entries(value).flatMap(([key, child]) =>
    flatten(child, prefix ? `${prefix}.${key}` : key),
  );
}

/** Flatten into a Map of leaf path -> value. */
function flattenEntries(value, prefix = '', out = new Map()) {
  if (value === null || typeof value !== 'object' || Array.isArray(value)) {
    out.set(prefix, value);
    return out;
  }
  for (const [key, child] of Object.entries(value)) {
    flattenEntries(child, prefix ? `${prefix}.${key}` : key, out);
  }
  return out;
}

function loadJson(file) {
  return JSON.parse(fs.readFileSync(file, 'utf8'));
}

function loadKeys(file) {
  return new Set(flatten(loadJson(file)));
}

function placeholdersOf(text) {
  if (typeof text !== 'string') return [];
  const matches = text.match(/\{[a-zA-Z_]\w*\}/g);
  return matches ? [...new Set(matches)].sort() : [];
}

/**
 * Strip Kotlin `//` and `/* ... *\/` comments while preserving string literals
 * (including raw `"""..."""` strings, escaped quotes and `http://` URLs inside
 * strings), char literals, and newlines (so reported line numbers stay true).
 */
function stripKotlinComments(src) {
  let out = '';
  let i = 0;
  const n = src.length;
  const NORMAL = 0, LINE_C = 1, BLOCK_C = 2, STR = 3, RAW_STR = 4, CHAR = 5;
  let state = NORMAL;
  let blockDepth = 0;

  while (i < n) {
    const c = src[i];
    const nxt = i + 1 < n ? src[i + 1] : '';
    if (state === NORMAL) {
      if (c === '/' && nxt === '/') {
        state = LINE_C; out += '  '; i += 2; continue;
      }
      if (c === '/' && nxt === '*') {
        state = BLOCK_C; blockDepth = 1; out += '  '; i += 2; continue;
      }
      if (src.startsWith('"""', i)) {
        state = RAW_STR; out += '"""'; i += 3; continue;
      }
      if (c === '"') {
        state = STR; out += c; i += 1; continue;
      }
      if (c === "'") {
        state = CHAR; out += c; i += 1; continue;
      }
      out += c; i += 1; continue;
    }
    if (state === LINE_C) {
      if (c === '\n') { state = NORMAL; out += '\n'; } else { out += ' '; }
      i += 1; continue;
    }
    if (state === BLOCK_C) {
      if (c === '/' && nxt === '*') { blockDepth += 1; out += '  '; i += 2; continue; }
      if (c === '*' && nxt === '/') {
        blockDepth -= 1; out += '  '; i += 2;
        if (blockDepth === 0) state = NORMAL;
        continue;
      }
      out += (c === '\n' ? '\n' : ' '); i += 1; continue;
    }
    if (state === RAW_STR) {
      if (src.startsWith('"""', i)) {
        state = NORMAL; out += '"""'; i += 3; continue;
      }
      out += c; i += 1; continue;
    }
    if (state === STR || state === CHAR) {
      const close = state === STR ? '"' : "'";
      if (c === '\\' && i + 1 < n) {
        out += c + nxt; i += 2; continue;
      }
      if (c === close) state = NORMAL;
      out += c; i += 1; continue;
    }
  }
  return out;
}

const STR_TOKEN = '"""(?:[\\s\\S]*?)"""|"(?:[^"\\\\]|\\\\.)*"';
const CONCAT_SEQ = `(?:${STR_TOKEN})(?:\\s*\\+\\s*(?:${STR_TOKEN}))*`;

function decodeKotlinStringToken(token) {
  if (token.startsWith('"""') && token.endsWith('"""')) {
    return token.slice(3, -3);
  }
  try {
    return JSON.parse(token);
  } catch (_) {
    return token.slice(1, -1)
      .replace(/\\u([0-9a-fA-F]{4})/g, (_, h) => String.fromCharCode(parseInt(h, 16)))
      .replace(/\\n/g, '\n')
      .replace(/\\t/g, '\t')
      .replace(/\\r/g, '\r')
      .replace(/\\"/g, '"')
      .replace(/\\'/g, "'")
      .replace(/\\\\/g, '\\');
  }
}

/**
 * Extract literal keys passed to t(...), localization.t(...), translate(...).
 * Adjacent string literals joined by `+` (possibly across lines) are merged into
 * one key — only the complete key is returned, never a fragment. String templates
 * containing `$` interpolation are skipped.
 */
function extractCodeLiteralKeys(source) {
  const clean = stripKotlinComments(source);
  const callRe = new RegExp(`\\b(?:t|localization\\.t|translate)\\s*\\(\\s*(${CONCAT_SEQ})`, 'g');
  const tokenRe = new RegExp(STR_TOKEN, 'g');
  const keys = new Set();
  let m;
  while ((m = callRe.exec(clean)) !== null) {
    const expr = m[1];
    tokenRe.lastIndex = 0;
    let parts = [];
    let tm;
    while ((tm = tokenRe.exec(expr)) !== null) {
      parts.push(decodeKotlinStringToken(tm[0]));
    }
    const key = parts.join('');
    if (!key || key.includes('$')) continue;
    keys.add(key);
  }
  return keys;
}

/** Scan Kotlin main-source sets for literal t("...") / translate("..." + "...") keys. */
function findCodeLiteralKeysMissing(referenceKeys, requiredKeySets) {
  const roots = [
    path.join(ROOT, 'android', 'app', 'src', 'main', 'java'),
    path.join(ROOT, 'android', 'feature'),
    path.join(ROOT, 'android', 'core'),
    path.join(ROOT, 'android', 'engine'),
  ];
  const skipDirs = new Set(['build', 'bin', 'test', 'androidTest', 'testFixtures']);
  const used = new Map();

  function walk(dir) {
    if (!fs.existsSync(dir)) return;
    for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
      const full = path.join(dir, entry.name);
      if (entry.isDirectory()) {
        if (!skipDirs.has(entry.name)) walk(full);
      } else if (entry.name.endsWith('.kt') && full.includes(`${path.sep}src${path.sep}main${path.sep}`)) {
        const text = fs.readFileSync(full, 'utf8');
        const clean = stripKotlinComments(text);
        const callRe = new RegExp(`\\b(?:t|localization\\.t|translate)\\s*\\(\\s*(${CONCAT_SEQ})`, 'g');
        const tokenRe = new RegExp(STR_TOKEN, 'g');
        let m;
        while ((m = callRe.exec(clean)) !== null) {
          tokenRe.lastIndex = 0;
          const parts = [];
          let tm;
          while ((tm = tokenRe.exec(m[1])) !== null) {
            parts.push(decodeKotlinStringToken(tm[0]));
          }
          const key = parts.join('');
          if (!key || key.includes('$')) continue;
          const line = clean.slice(0, m.index).split('\n').length;
          if (!used.has(key)) used.set(key, `${path.relative(ROOT, full)}:${line}`);
        }
      }
    }
  }
  roots.forEach(walk);

  const missing = [];
  for (const key of [...used.keys()].sort()) {
    if (!referenceKeys.has(key)) {
      missing.push(`${key}  [missing in ${REFERENCE}; first used at ${used.get(key)}]`);
    } else {
      for (const { name, keys } of requiredKeySets) {
        if (!keys.has(key)) {
          missing.push(`${key}  [missing in ${name}; first used at ${used.get(key)}]`);
        }
      }
    }
  }
  return missing;
}

function main() {
  const verbose = process.argv.includes('--verbose');
  const referenceJson = loadJson(path.join(LOCALES_DIR, REFERENCE));
  const reference = new Set(flatten(referenceJson));
  const referenceEntries = flattenEntries(referenceJson);
  const locales = fs
    .readdirSync(LOCALES_DIR)
    .filter((name) => name.endsWith('.json') && name !== REFERENCE && name !== 'manifest.json')
    .sort();

  const problems = [];
  const requiredKeySets = [];

  for (const locale of locales) {
    const localeJson = loadJson(path.join(LOCALES_DIR, locale));
    const keys = new Set(flatten(localeJson));
    const missing = [...reference].filter((key) => !keys.has(key));
    const extra = [...keys].filter((key) => !reference.has(key));
    const required = REQUIRED.includes(locale);
    if (required) requiredKeySets.push({ name: locale, keys, json: localeJson });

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

  // 1. Placeholder parity between en.json and each REQUIRED locale.
  for (const { name, json } of requiredKeySets) {
    const entries = flattenEntries(json);
    const mismatches = [];
    for (const [key, enVal] of referenceEntries) {
      if (typeof enVal !== 'string' || !entries.has(key)) continue;
      const locVal = entries.get(key);
      if (typeof locVal !== 'string') continue;
      const a = placeholdersOf(enVal);
      const b = placeholdersOf(locVal);
      if (a.join(',') !== b.join(',')) {
        mismatches.push(`    - "${key}": en ${JSON.stringify(a)} vs ${name} ${JSON.stringify(b)}`);
      }
    }
    if (mismatches.length > 0) {
      problems.push(`${name} has ${mismatches.length} placeholder mismatch(es) with ${REFERENCE}:`);
      for (const line of mismatches) problems.push(line);
    }
  }

  // 2. Dynamic keys registered for t(variable) lookups must exist in en and REQUIRED.
  for (const key of DYNAMIC_KEY_REGISTRATIONS) {
    if (!reference.has(key)) {
      problems.push(`Dynamic key "${key}" is missing from ${REFERENCE}`);
    }
    for (const { name, keys } of requiredKeySets) {
      if (!keys.has(key)) problems.push(`Dynamic key "${key}" is missing from ${name}`);
    }
  }

  // 3. Value quality for en.json.
  const enCjkViolations = [];
  const enDebugViolations = [];
  for (const [key, value] of Object.entries(referenceJson)) {
    if (typeof value !== 'string') continue;
    if (/[\u4e00-\u9fff]/.test(value) && !EN_CJK_VALUE_ALLOWLIST.has(key)) {
      enCjkViolations.push(`    - ${key}: ${JSON.stringify(value)}`);
    }
    if (value === key && DEBUG_CODE_SUFFIX_RE.test(key)) {
      enDebugViolations.push(`    - ${key}`);
    }
  }
  if (enCjkViolations.length > 0) {
    problems.push(`${REFERENCE} has ${enCjkViolations.length} value(s) containing Chinese characters:`);
    for (const line of enCjkViolations) problems.push(line);
  }
  if (enDebugViolations.length > 0) {
    problems.push(`${REFERENCE} has ${enDebugViolations.length} untranslated debug-code value(s) (value === key with hint/label/unit/message suffix):`);
    for (const line of enDebugViolations) problems.push(line);
  }

  // 4. Code-level guard: literal keys used in Kotlin must exist in en + REQUIRED.
  const codeMissing = findCodeLiteralKeysMissing(reference, requiredKeySets);

  if (problems.length > 0 || codeMissing.length > 0) {
    if (problems.length > 0) {
      console.error('[check-locale-parity] MISMATCH:');
      for (const problem of problems) console.error(`  ${problem}`);
    }
    if (codeMissing.length > 0) {
      console.error(
        `[check-locale-parity] ${codeMissing.length} literal translation key(s) used in code ` +
          `are missing from locale catalogs:`,
      );
      for (const item of codeMissing) console.error(`    - ${item}`);
    }
    process.exit(2);
  }

  console.log(
    `[check-locale-parity] OK — ${REQUIRED.join(', ')} cover all ${reference.size} keys of ${REFERENCE}` +
      '; placeholders match; value quality OK; all literal code t()/translate() keys and dynamic registrations present',
  );
}

if (require.main === module) main();
module.exports = {
  flatten,
  stripKotlinComments,
  extractCodeLiteralKeys,
  DYNAMIC_KEY_REGISTRATIONS,
};
