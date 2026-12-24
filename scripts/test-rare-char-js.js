#!/usr/bin/env node
/*
 * test-rare-char-js.js — unit tests for rare CJK / UTF-16 boundary handling in
 * the Foliate host (`text-boundaries.mjs`, `engine.mjs` wordRangeAtPoint, `search.js` excerpts).
 *
 * Run from repo root with Node 22+:
 *   "C:/Users/54389/AppData/Roaming/nvm/v24.18.0/node.exe" scripts/test-rare-char-js.js
 */
'use strict';

const path = require('path');
const { pathToFileURL } = require('url');

const ROOT = path.join(__dirname, '..');
const FOL = (name) => path.join(ROOT, 'android', 'app', 'src', 'main', 'assets', 'foliate', name);

let passed = 0;
const failures = [];

function check(name, cond, detail) {
    if (cond) {
        passed++;
        if (!process.argv.includes('--quiet')) console.log(`  PASS  ${name}`);
    } else {
        failures.push(name);
        console.log(`  FAIL  ${name}${detail ? ' — ' + detail : ''}`);
    }
}

function eq(name, actual, expected) {
    const a = typeof actual === 'string' ? actual : JSON.stringify(actual);
    const b = typeof expected === 'string' ? expected : JSON.stringify(expected);
    check(name, a === b, `expected ${b}, got ${a}`);
}

function hasUnpairedSurrogates(s) {
    for (let i = 0; i < s.length; i++) {
        const c = s.charCodeAt(i);
        if (c >= 0xd800 && c <= 0xdbff) {
            if (i + 1 < s.length) {
                const n = s.charCodeAt(i + 1);
                if (n >= 0xdc00 && n <= 0xdfff) { i++; continue; }
            }
            return true;
        }
        if (c >= 0xdc00 && c <= 0xdfff) return true;
    }
    return false;
}

(async () => {
    const tb = await import(pathToFileURL(FOL('text-boundaries.mjs')).href);
    const eng = await import(pathToFileURL(FOL('engine.mjs')).href);
    const se = await import(pathToFileURL(FOL('search.js')).href);

    const cp = (v) => String.fromCodePoint(v);
    const sample = 'A' + cp(0x20000) + cp(0x30EDE) + '䶮'
        + 'e\u0301' + '葛\uFE00' + '葛' + cp(0xE0100) + '字' + '\uD840\uDC00'.slice(0, 1); // include lone surrogate only in dedicated tests below

    const cleanSample = 'A' + cp(0x20000) + cp(0x30EDE) + '䶮'
        + 'e\u0301' + '葛\uFE00' + '葛' + cp(0xE0100) + '字';

    // 1. Cluster boundary math invariants
    const bounds = [];
    for (let i = 0; i < cleanSample.length; ) {
        const n = tb.nextClusterEnd(cleanSample, i);
        if (i === 0) bounds.push(0);
        bounds.push(n);
        i = n;
    }
    check('cluster boundaries unique ascending ending at length',
        bounds[bounds.length - 1] === cleanSample.length && bounds.every((v, k) => k === 0 || v > bounds[k - 1]),
        JSON.stringify(bounds));

    let snapOk = true;
    for (let i = 0; i <= cleanSample.length; i++) {
        const s = tb.snapToClusterStart(cleanSample, i);
        if (!bounds.includes(s) || s > i) snapOk = false;
        if (i < cleanSample.length && !(i < tb.nextClusterEnd(cleanSample, s))) snapOk = false;
    }
    check('snapToClusterStart maps every index down to its containing cluster start', snapOk);

    let prevNextOk = true;
    for (let k = 1; k < bounds.length; k++) {
        if (tb.prevClusterStart(cleanSample, bounds[k]) !== bounds[k - 1]) prevNextOk = false;
        if (tb.nextClusterEnd(cleanSample, bounds[k - 1]) !== bounds[k]) prevNextOk = false;
    }
    check('prevClusterStart and nextClusterEnd mutually inverse on boundaries', prevNextOk);

    let safeOk = true;
    for (let n = -1; n <= cleanSample.length + 2; n++) {
        const a = tb.takeSafe(cleanSample, n);
        const b = tb.takeLastSafe(cleanSample, n);
        if (hasUnpairedSurrogates(a) || hasUnpairedSurrogates(b)) safeOk = false;
        if (a.length > Math.max(0, n) || b.length > Math.max(0, n)) safeOk = false;
    }
    check('takeSafe and takeLastSafe never cut surrogate pairs and respect bounds', safeOk);

    // 2. CFI offset snap (only protects surrogate pair, leaves VS offsets alone)
    eq('snapUtf16OffsetForCfi moves out of surrogate middle', tb.snapUtf16OffsetForCfi('a' + cp(0x20000) + 'b', 2), 3);
    eq('snapUtf16OffsetForCfi leaves normal boundary untouched', tb.snapUtf16OffsetForCfi('a' + cp(0x20000) + 'b', 3), 3);
    eq('snapUtf16OffsetForCfi leaves FE00 boundary untouched', tb.snapUtf16OffsetForCfi('葛\uFE00后', 1), 1);

    // 3. Pure word range offsets (baseline parity + rare chars)
    eq('wordRangeOffsetsAt BMP CJK selects one ideograph', tb.wordRangeOffsetsAt('陶寺的兴衰', 2), [2, 3]);
    eq('wordRangeOffsetsAt hello world pos 2 selects whole word', tb.wordRangeOffsetsAt('hello world, ok', 2), [0, 5]);
    eq('wordRangeOffsetsAt touch at word-punctuation junction selects prior word', tb.wordRangeOffsetsAt('hello, world', 5), [0, 5]);
    eq('wordRangeOffsetsAt empty returns null', tb.wordRangeOffsetsAt('', 0), null);

    const rareText = '前' + cp(0x20000) + '后';
    eq('wordRangeOffsetsAt touching Ext B high surrogate selects whole pair', tb.wordRangeOffsetsAt(rareText, 1), [1, 3]);
    eq('wordRangeOffsetsAt touching Ext B low surrogate selects whole pair', tb.wordRangeOffsetsAt(rareText, 2), [1, 3]);

    const ivsText = '前' + '葛' + cp(0xE0100) + '后';
    eq('wordRangeOffsetsAt touching IVS sequence selects base+selector together', tb.wordRangeOffsetsAt(ivsText, 3), [1, 4]);

    // 4. engine.mjs wordRangeAtPoint (actual exported function with fake DOM)
    const fakeDoc = (text, offset) => ({
        caretRangeFromPoint: () => ({ startContainer: { nodeType: 3, textContent: text }, startOffset: offset }),
        createRange: () => {
            const r = { s: 0, e: 0 };
            r.setStart = (n, o) => { r.s = o; };
            r.setEnd = (n, o) => { r.e = o; };
            return r;
        },
    });
    const wr = (text, off) => {
        const r = eng.wordRangeAtPoint(fakeDoc(text, off), 0, 0);
        return r && r.setStart ? text.slice(r.s, r.e) : null;
    };
    eq('engine.wordRangeAtPoint selects whole Ext B ideograph', wr(rareText, 2), cp(0x20000));
    eq('engine.wordRangeAtPoint includes IVS selector with base char', wr(ivsText, 3), '葛' + cp(0xE0100));
    eq('engine.wordRangeAtPoint baseline CJK unchanged', wr('陶寺的兴衰', 1), '寺');
    eq('engine.wordRangeAtPoint baseline Latin unchanged', wr('hello world, ok', 2), 'hello');

    // 5. appendFallbackFamilies CSS list append
    eq('appendFallbackFamilies inserts before trailing generic',
        tb.appendFallbackFamilies('Georgia, "Source Han Serif CN", serif', ['KF_s1'], 'serif'),
        'Georgia, "Source Han Serif CN", "KF_s1", serif');
    eq('appendFallbackFamilies appends generic when list had none',
        tb.appendFallbackFamilies('"FontA"', ['KF_s1'], 'serif'),
        '"FontA", "KF_s1", serif');
    eq('appendFallbackFamilies skips icon font stacks',
        tb.appendFallbackFamilies('iconfont, sans-serif', ['KF_s1'], 'sans-serif'),
        'iconfont, sans-serif');
    const once = tb.appendFallbackFamilies('Georgia, serif', ['KF_s1', 'KF_s2'], 'serif');
    eq('appendFallbackFamilies is idempotent', tb.appendFallbackFamilies(once, ['KF_s1', 'KF_s2'], 'serif'), once);

    // 6. search.js excerpt pre/post never contains half surrogate around Ext B matches
    const longPre = '背景文字'.repeat(30) + cp(0x30EDE) + '前文继续'.repeat(30);
    const hay = longPre + '命中词' + '后文延续'.repeat(40) + cp(0x20000) + '尾';
    const hits = [...se.search([hay], '命中词', { mode: 'contains', granularity: 'grapheme', sensitivity: 'variant' })];
    check('search() found the needle', hits.length >= 1);
    if (hits.length > 0) {
        const ex = hits[0].excerpt;
        check('search excerpt pre has no unpaired surrogate', ex && !hasUnpairedSurrogates(ex.pre), ex && ex.pre.slice(0, 20));
        check('search excerpt post has no unpaired surrogate', ex && !hasUnpairedSurrogates(ex.post), ex && ex.post.slice(-20));
        eq('search excerpt match intact', ex && ex.match, '命中词');
    }

    // Zero-width regex search advances by whole code points and terminates
    const zeroHits = [...se.search([cp(0x20000) + cp(0x20000)], '(?:)', { mode: 'regex', matchCase: true })];
    check('zero-width regex terminates without hanging', zeroHits.length <= 4, `got ${zeroHits.length} hits`);

    // PUA & IVS helper checks
    check('isPuaCodePoint detects BMP and supplementary PUA',
        tb.isPuaCodePoint(0xE3EE) && tb.isPuaCodePoint(0xF0100) && !tb.isPuaCodePoint(0x20000));
    check('isIdeographicCodePoint detects supplementary Han and rejects surrogates',
        tb.isIdeographicCodePoint(0x20000) && tb.isIdeographicCodePoint(0x30EDE) && !tb.isIdeographicCodePoint(0xD840));

    // B5: readest-style font family stacks and fallback family injection
    const rs = await import(pathToFileURL(FOL('readest-style.mjs')).href);
    const lists = rs.buildFontFamilyLists('Noto Serif', 'Noto Sans', 'monospace', 'Noto Serif CJK SC', 'koodo_font_abc', ['KF_s01', 'KF_s02']);
    check('custom font is first in serif and sans lists when provided as customFont',
        lists.serif.startsWith('"koodo_font_abc"') && lists.sansSerif.startsWith('"koodo_font_abc"'),
        lists.serif + ' | ' + lists.sansSerif);
    check('serif and sans stacks end with bare generic keywords (no quotes)',
        lists.serif.endsWith(', serif') && lists.sansSerif.endsWith(', sans-serif') && lists.monospace.endsWith(', monospace'),
        JSON.stringify(lists));
    check('sans stack does not insert Noto Serif CJK unless chosen',
        lists.sansSerif.indexOf('"Noto Serif CJK SC"') === -1, lists.sansSerif);
    check('fallback slice families are injected before trailing generic',
        lists.serif.includes('"KF_s01"') && lists.serif.indexOf('"KF_s01"') < lists.serif.lastIndexOf('serif'),
        lists.serif);
    eq('defaultFontVariable maps concrete family to --serif and monospace to --monospace',
        [rs.defaultFontVariable('koodo_font_abc'), rs.defaultFontVariable('monospace'), rs.defaultFontVariable('sans-serif')],
        ['--serif', '--monospace', '--sans-serif']);

    const customCss = rs.getStyles({
        marginTopPx: 16, marginRightPx: 16, marginBottomPx: 16, marginLeftPx: 16,
        writingMode: 'auto', vertical: false, useBookLayout: false, overrideLayout: true,
        paragraphMargin: 1, lineHeight: 1.5, wordSpacing: 0, letterSpacing: 0,
        textIndent: 0, fullJustification: false, hyphenation: false,
        serifFont: 'Noto Serif', sansSerifFont: 'Noto Sans', monospaceFont: 'monospace',
        defaultFont: 'koodo_font_abc', defaultCJKFont: 'Noto Serif CJK SC', defaultFontSize: 13.6,
        minimumFontSize: 12, fontWeight: 400, overrideFont: false,
        fontFallbackFamilies: ['KF_s09'],
        overrideColor: true, invertImgColorInDark: false, backgroundTextureId: '',
        isEink: false, userStylesheet: '', zoomLevel: 100,
    }, { bg: '#fff', fg: '#000', isDarkMode: false, primary: '#111', base100: '#fff' });
    check('getStyles includes custom family in --serif var and fontFallbackFamilies in stack',
        customCss.includes('--serif: "koodo_font_abc"') && customCss.includes('"KF_s09"'), customCss.slice(0, 400));
    check('getStyles emits monospace variable for monospace defaultFont',
        rs.getStyles({
            marginTopPx: 16, marginRightPx: 16, marginBottomPx: 16, marginLeftPx: 16,
            writingMode: 'auto', vertical: false, useBookLayout: false, overrideLayout: true,
            paragraphMargin: 1, lineHeight: 1.5, wordSpacing: 0, letterSpacing: 0,
            textIndent: 0, fullJustification: false, hyphenation: false,
            serifFont: 'Noto Serif', sansSerifFont: 'Noto Sans', monospaceFont: 'monospace',
            defaultFont: 'monospace', defaultCJKFont: 'Noto Serif CJK SC', defaultFontSize: 13.6,
            minimumFontSize: 12, fontWeight: 400, overrideFont: false,
            overrideColor: true, invertImgColorInDark: false, backgroundTextureId: '',
            isEink: false, userStylesheet: '', zoomLevel: 100,
        }, { bg: '#fff', fg: '#000', isDarkMode: false }).includes('font-family: var(--monospace)'));

    void sample;
    console.log(`\n${failures.length === 0 ? 'OK' : 'FAILED'}  ${passed} passed, ${failures.length} failed`);
    if (failures.length > 0) process.exit(1);
})().catch((e) => {
    console.error(e);
    process.exit(1);
});
