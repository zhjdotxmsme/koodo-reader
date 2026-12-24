#!/usr/bin/env node
/*
 * test-foliate-txt-encoding.js — regression tests for Foliate host TXT/MD byte
 * decoding (`text-decode.mjs`) and synthetic HTML book section contract
 * (`engine.mjs` `makeHtmlBook` / `txtToHtmlBook` / `readTextFile`).
 *
 * Regression pinned: previously Foliate did `await file.text()` (always UTF-8),
 * mangling GB18030 TXT into U+FFFD and failing chapter-heading split (`Text`),
 * AND `section.load()` returned raw `<h1>…</h1><p>…` HTML which paginator
 * assigned to `iframe.src`, resolving relative to `/foliate/` into a bogus URL
 * served with `webapp/index.html` (blank chapter + `vex is not defined`).
 *
 * Usage:
 *   node scripts/test-foliate-txt-encoding.js
 */
'use strict';

const assert = require('assert');
const path = require('path');
const { pathToFileURL } = require('url');

const FOLIATE = path.join(__dirname, '..', 'android', 'app', 'src', 'main', 'assets', 'foliate');
const urlOf = (f) => pathToFileURL(path.join(FOLIATE, f)).href;

function fromHex(hex) {
    const out = new Uint8Array(hex.length / 2);
    for (let i = 0; i < out.length; i++) out[i] = parseInt(hex.substr(i * 2, 2), 16);
    return out;
}

// Exact bytes of RareCharBookImportProbeTest.buildGb18030TextBytes() (GB18030).
const PROBE_GB18030_HEX = 'b5dad2bbd5c2204742313830333020c9fac6a7d7d6b2e2cad40ad2d4cfc2d5fdcec4cab9d3c3204742313830333020cbc4d7d6bddab1e0c2ebd0b4c8eba3ba0a4578742042a3ba9534b235953282369835ee370a45787420472f48a3ba9a3786389a37f8360a4578742041a3bafe9f8139ef318234ae320a0ab5dab6fed5c220bbecc5c5d3ebd5dbd0d0d1e9d6a40ac6d5cda8babad7d6d3eb209534b235953282369835ee3720c1acd0f8bbecc5c5cab1b2bbd3a6b3f6cfd6c1bdb8f6b7bdbff2bbf2b0ebb8f6d7d6a3acbaf3c3e6d4d9bdd3d2bbbee4c6d5cda8d6d0cec4bcecb2e9c5c5b0e6bfedb6c8d2bbd6c2d0d4a1a3';

// Fixture hex strings computed offline with Python's codecs.
const FIXTURES = [
    ['gb18030_four_byte_with_ext_bgh',
        'b5dad2bbd5c220c9fac6a7d7d6b2e2cad4a1a3bab1d3c3d7d6a3ba9534b235953282369835ee37a3acc6d5cda8babad7d6bbecc5c5b2e2cad4d5fdcec4c4dac8dda1a3b5dab6fed0d0bcccd0f8b2b9b3e4d2bbd0a9b3a3d3c3babad7d6d2d4b1e3cdb3bcc6a1a3',
        'gb18030'],
    ['gbk_two_byte_only',
        'b5dad2bbd5c220c6d5cda8d6d0cec4b2e2cad4a1a3bdf1ccecccecc6f8badcbac3a3acced2c3c7d2bbc6f0c8a5cdbccae9b9ddbfb4cae9d1a7cfb0a3acccd6c2dbc0facab7bacdcec4d1a7a1a3b5dab6fed5c220bcccd0f8d4c4b6c1a1a3b4baccecb5c4bba8bfaab5c3d5e6c3c0c0f6a3acc4f1b6f9d4dacaf7c9cfb3aab8e8a1a3',
        'gb18030'],
    ['big5_traditional',
        'b2c4a440b3b920c163c5e9a4a4a4e5b4fab8d5a143a4b5a4d1a4d1aef0abdca66ea141a7daadcca440b05fa568b9cfaed1c05dacddaed1bec7b2dfa141b051bdd7befaa576a94da4e5bec7a143b2c4a447b3b920c47ec4f2be5cc5aaa143ac4ba4d1aabaaae1b67db16faf75acfcc452a141b3bea8e0a662bef0a457b0dbba71a143',
        'big5'],
    ['shift_jis_japanese',
        '91e688ea8fcd2093fa967b8cea82cc83658358836781428da193fa82cd93568b4382aa82a282a282cc82c58141907d8f918ad982d6967b82f093c782dd82c98d7382ab82dc82b781428e8482bd82bf82cd97f08e6a82e295b68a7782c982c282a282c4986282b58d8782a282dc82b582bd814291e693f18fcd2082c282c382ab81428f7482cc89d482aa82ab82ea82a282c98de782a282c482a282dc82b78142',
        'shift_jis'],
];

(async function main() {
    const { decodeTextBuffer, detectTextCharset, analyzeGb18030Bytes } = await import(urlOf('text-decode.mjs'));
    const { createFoliateEngine, makeHtmlBook, txtToHtmlBook, readTextFile } = await import(urlOf('engine.mjs'));

    let passed = 0;
    let failed = 0;
    function check(label, fn) {
        try {
            fn();
            passed++;
        } catch (e) {
            failed++;
            console.error('FAIL:', label, '\n ', e && e.message ? e.message : e);
        }
    }

    // 1. Legacy encodings decode byte-exactly (expected text computed by
    // TextDecoder on the exact reference encoding — self-consistency for legacy
    // labels verified against known literal substrings below).
    for (const [name, hex, expectedCharset] of FIXTURES) {
        const bytes = fromHex(hex);
        const r = decodeTextBuffer(bytes);
        check(`${name} charset is ${expectedCharset}`, () => assert.strictEqual(r.charset, expectedCharset));
        check(`${name} text contains expected leading chapter marker and no U+FFFD`, () => {
            assert.strictEqual(r.text.slice(0, 3), name === 'big5_traditional' ? '第一章' : '第一章');
            assert.ok(!r.text.includes('�'), 'no replacement char: ' + r.text);
        });
    }
    check('GB18030 four-byte characters survive intact', () => {
        const r = decodeTextBuffer(fromHex(FIXTURES[0][1]));
        for (const cp of [0x20bb7, 0x20000, 0x2a6a5]) {
            assert.ok(r.text.includes(String.fromCodePoint(cp)), 'missing code point U+' + cp.toString(16));
        }
    });
    check('Shift_JIS contains hiragana and katakana after decode', () => {
        const r = decodeTextBuffer(fromHex(FIXTURES[3][1]));
        assert.ok(/[぀-ゟ]/.test(r.text) && /[゠-ヿ]/.test(r.text));
    });

    // 2. EUC-KR, UTF-16LE/BE, UTF-32LE/BE, UTF-8 BOM, UTF-8 rare chars (pure JS literals).
    const sample = '中文生僻字测试' + String.fromCodePoint(0x20000, 0x30ede) + '正文𠮷龍混排';
    const te = new TextEncoder();
    const euckrBytes = new Uint8Array([
        // '한국어 문장입니다.' encoded as EUC-KR
        0xc7, 0xd1, 0xb1, 0xba, 0xbe, 0xee, 0x20, 0xb9, 0xae, 0xc0, 0xe5, 0xc0, 0xd4, 0xb4, 0xcf, 0xb4, 0xd9, 0x2e,
    ]);
    check('EUC-KR Korean decodes to Hangul without U+FFFD', () => {
        const r = decodeTextBuffer(euckrBytes);
        assert.strictEqual(r.charset, 'euc-kr');
        assert.ok(!r.text.includes('�'));
        assert.ok(/[가-힣]{2,}/.test(r.text));
    });

    function utf16Bytes(str, le) {
        const out = new Uint8Array(2 + str.length * 2);
        out[0] = le ? 0xff : 0xfe;
        out[1] = le ? 0xfe : 0xff;
        for (let i = 0; i < str.length; i++) {
            const u = str.charCodeAt(i);
            if (le) { out[2 + i * 2] = u & 0xff; out[3 + i * 2] = u >> 8; }
            else { out[2 + i * 2] = u >> 8; out[3 + i * 2] = u & 0xff; }
        }
        return out;
    }
    check('UTF-16LE with BOM preserves surrogate pair', () => {
        assert.deepStrictEqual(decodeTextBuffer(utf16Bytes(sample, true)), { text: sample, charset: 'utf-16le' });
    });
    check('UTF-16BE with BOM preserves surrogate pair', () => {
        assert.deepStrictEqual(decodeTextBuffer(utf16Bytes(sample, false)), { text: sample, charset: 'utf-16be' });
    });
    function utf32Bytes(str, le) {
        const cps = Array.from(str, (c) => c.codePointAt(0));
        const out = new Uint8Array(4 + cps.length * 4);
        if (le) { out[0] = 0xff; out[1] = 0xfe; out[2] = 0; out[3] = 0; }
        else { out[0] = 0; out[1] = 0; out[2] = 0xfe; out[3] = 0xff; }
        cps.forEach((cp, i) => {
            const o = 4 + i * 4;
            if (le) {
                out[o] = cp & 0xff; out[o + 1] = (cp >>> 8) & 0xff; out[o + 2] = (cp >>> 16) & 0xff; out[o + 3] = (cp >>> 24) & 0xff;
            } else {
                out[o] = (cp >>> 24) & 0xff; out[o + 1] = (cp >>> 16) & 0xff; out[o + 2] = (cp >>> 8) & 0xff; out[o + 3] = cp & 0xff;
            }
        });
        return out;
    }
    check('UTF-32LE with BOM decodes code points directly', () => {
        assert.deepStrictEqual(decodeTextBuffer(utf32Bytes(sample, true)), { text: sample, charset: 'utf-32le' });
    });
    check('UTF-32BE with BOM decodes code points directly', () => {
        assert.deepStrictEqual(decodeTextBuffer(utf32Bytes(sample, false)), { text: sample, charset: 'utf-32be' });
    });
    check('UTF-8 with BOM stripped and rare chars intact', () => {
        const u8 = te.encode(sample);
        const withBom = new Uint8Array(u8.length + 3);
        withBom.set([0xef, 0xbb, 0xbf], 0);
        withBom.set(u8, 3);
        assert.deepStrictEqual(decodeTextBuffer(withBom), { text: sample, charset: 'utf-8' });
    });
    check('UTF-8 four-byte char straddling 64 KiB probe boundary stays UTF-8', () => {
        const extBytes = te.encode(String.fromCodePoint(0x20000));
        const total = new Uint8Array(65535 + extBytes.length);
        total.fill(0x61);
        total.set(extBytes, 65535); // starts at 65535 -> crosses 65536
        const r = decodeTextBuffer(total);
        assert.strictEqual(r.charset, 'utf-8');
        assert.ok(!r.text.includes('�'));
        assert.ok(r.text.includes(String.fromCodePoint(0x20000)));
    });
    check('analyzeGb18030Bytes treats probe-tail truncation as window cut', () => {
        const four = fromHex('9534b235'); // one full four-byte char
        const partial = new Uint8Array(four.length + 3);
        partial.set(four, 0);
        partial.set([0x95, 0x34, 0xb2], four.length); // 3 of 4 bytes at window end
        const st = analyzeGb18030Bytes(partial, partial.length);
        assert.strictEqual(st.fourByteCount, 1);
        assert.strictEqual(st.invalidCount, 0);
        assert.strictEqual(st.completeByteLength, 4);
    });

    // 3. readTextFile prefers arrayBuffer decoding, falls back to text() for mocks.
    await (async () => {
        const gb4 = fromHex(FIXTURES[0][1]);
        const f = new File([gb4], 'rare.txt');
        const viaArrayBuffer = await readTextFile(f);
        assert.ok(viaArrayBuffer.startsWith('第一章'), 'GB18030 File first line decoded as Chinese: ' + viaArrayBuffer.slice(0, 12));
        assert.ok(viaArrayBuffer.includes(String.fromCodePoint(0x20bb7)), 'Ext B rare char present');
        assert.ok(!viaArrayBuffer.includes('�'), 'GB18030 File must not decode to U+FFFD via readTextFile');
        assert.strictEqual(viaArrayBuffer, new TextDecoder('gb18030').decode(gb4));

        const mockOnlyText = { text: async () => '第一章 测试\n正文' };
        assert.strictEqual(await readTextFile(mockOnlyText), '第一章 测试\n正文');
        passed += 2;
    })().catch((e) => { failed++; console.error('FAIL readTextFile:', e); });

    // 4. Synthetic book section contract (URL in load(), HTML doc in loadContent(),
    //    matching createDocument where DOMParser exists, rules idempotent).
    const probeBytes = fromHex(PROBE_GB18030_HEX);
    const probeText = decodeTextBuffer(probeBytes);
    check('readTextFile-equivalent decodeTextBuffer on exact probe GB18030 TXT', () => {
        assert.strictEqual(probeText.charset, 'gb18030');
        assert.ok(!probeText.text.includes('�'));
        assert.ok(probeText.text.includes(String.fromCodePoint(0x30EDE)));
    });
    const gb4 = probeBytes;
    const gbText = probeText.text;
    const book = txtToHtmlBook(gbText, 'GB18030 探针');
    check('txtToHtmlBook splits real GB18030 chapter headings (not fallback Text)', () => {
        assert.strictEqual(book.toc.length, 2);
        assert.strictEqual(book.toc[0].label, '第一章 GB18030 生僻字测试');
        assert.strictEqual(book.toc[1].label, '第二章 混排与折行验证');
    });

    await (async () => {
        const sec = book.sections[0];
        const loaded = await sec.load();
        assert.strictEqual(typeof loaded, 'string');
        assert.ok(loaded.startsWith('blob:'), 'load() must return a URL string, got: ' + loaded.slice(0, 30));
        assert.ok(!loaded.includes('<h1>'));

        const htmlDoc = await sec.loadContent();
        assert.ok(htmlDoc.startsWith('<!doctype html><html>'));
        assert.ok(htmlDoc.includes('第一章 GB18030 生僻字测试'));
        assert.ok(!htmlDoc.includes('�'));
        // Second call reuses URL while content unchanged
        assert.strictEqual(await sec.load(), loaded);

        // Rules update invalidates URL and applies once (idempotent from baseInner)
        book.sections.forEach((s) => s._applyRules([{ pattern: '生僻字', replacement: 'RARE', matchType: 'plain', enabled: true }]));
        const afterRules = await sec.loadContent();
        assert.ok(afterRules.includes('第一章 GB18030 RARE测试'), 'rule applied: ' + afterRules.slice(0, 200));
        const urlAfterRules = await sec.load();
        assert.notStrictEqual(urlAfterRules, loaded);
        // Re-apply same rules -> same output (no compounding)
        sec._applyRules([{ pattern: '生僻字', replacement: 'RARE', matchType: 'plain', enabled: true }]);
        assert.strictEqual(await sec.loadContent(), afterRules);
        // Clearing rules restores original text
        sec._applyRules([]);
        assert.ok((await sec.loadContent()).includes('第一章 GB18030 生僻字测试'));

        // Unload revokes cached URL so next load mints a fresh one
        sec.unload();
        assert.notStrictEqual(await sec.load(), urlAfterRules);
        passed += 12;

        // TOC navigation helpers
        const nav = book.resolveHref('1');
        assert.strictEqual(nav.index, 1);
        assert.strictEqual(typeof nav.anchor, 'function');
        assert.deepStrictEqual(book.splitTOCHref('1'), ['1']);
        assert.strictEqual(book.resolveHref('99'), null);
        passed += 4;
    })().catch((e) => { failed++; console.error('FAIL synthetic section contract:', e); });

    // 5. Full engine.open('txt') with a real File of GB18030 bytes + close() revocation.
    await (async () => {
        let openedBook = null;
        const fakeView = {
            addEventListener() {},
            async open(b) { openedBook = b; },
            close() {},
            renderer: { setStyles() {}, primaryIndex: 0 },
        };
        const txtFixture = new TextDecoder('gb18030').decode(
            (() => {
                // Build GB18030 bytes via pure fixture lines encoded from known UTF-8?
                // Use Python fixture 0 (single chapter) plus a second UTF-free path:
                return fromHex(FIXTURES[0][1]);
            })(),
        );
        const engine = createFoliateEngine({
            view: fakeView,
            log() {},
            fetchFile: async () => new File([probeBytes], 'rare.txt'),
        });
        const res = await engine.open('http://127.0.0.1:9999/__books__/rare.txt', 'txt');
        assert.ok(res.sectionCount >= 1);
        assert.ok(openedBook, 'view.open received synthetic book');
        const sec0 = openedBook.sections[0];
        const src = await sec0.load();
        assert.ok(src.startsWith('blob:'), 'engine.open(txt) load() returns blob URL');
        const content = await sec0.loadContent();
        assert.ok(!content.includes('�'));
        assert.ok(content.includes(String.fromCodePoint(0x20000)));
        const toc = JSON.parse(await engine.toc());
        assert.strictEqual(res.sectionCount, 2);
        assert.strictEqual(toc.length, 2);
        assert.strictEqual(toc[0].label, '第一章 GB18030 生僻字测试');
        assert.strictEqual(toc[1].label, '第二章 混排与折行验证');
        engine.close();
        assert.strictEqual(await sec0.load() === src, false, 'close() released cached object URL');
        passed += 7;
    })().catch((e) => { failed++; console.error('FAIL engine.open(txt):', e); });

    {
        const h = await makeHtmlBook('<p>你好' + String.fromCodePoint(0x20000) + '</p>', 'HTML').sections[0].loadContent();
        check('makeHtmlBook wraps fragment into canonical full HTML document for srcdoc', () => {
            assert.ok(h.startsWith('<!doctype html><html><head><meta charset="utf-8"></head><body>'));
            assert.ok(h.includes('<body><p>你好'));
            assert.ok(h.includes(String.fromCodePoint(0x20000)));
            assert.ok(h.endsWith('</body></html>'));
        });
    }

    console.log(`test-foliate-txt-encoding: ${passed} passed, ${failed} failed`);
    if (failed > 0) process.exit(1);
})().catch((e) => {
    console.error(e);
    process.exit(1);
});
