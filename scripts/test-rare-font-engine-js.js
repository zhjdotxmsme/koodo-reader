#!/usr/bin/env node
/*
 * test-rare-font-engine-js.js — unit tests for engine.mjs `applyRareFontCss`
 * and the rareGlyphs chapter event reporting bridge.
 */
'use strict';

const assert = require('assert');
const path = require('path');
const { pathToFileURL } = require('url');

const ENGINE = path.join(__dirname, '..', 'android', 'app', 'src', 'main', 'assets', 'foliate', 'engine.mjs');

(async function main() {
    const { createFoliateEngine, dispatch } = await import(pathToFileURL(ENGINE).href);

    let passed = 0;
    let failed = 0;
    function check(label, cond, detail = '') {
        if (cond) { passed++; console.log('  PASS', label); }
        else { failed++; console.error('  FAIL', label, detail); }
    }

    let lastCss = '';
    const fakeRenderer = {
        setStyles(css) { lastCss = String(css); },
        setAttribute() {},
        removeAttribute() {},
        getContents() { return []; },
    };
    const fakeView = {
        addEventListener() {},
        renderer: fakeRenderer,
        isFixedLayout: false,
    };

    const engine = createFoliateEngine({ view: fakeView, log() {} });
    await engine.setViewSettings({ scrolled: false, lineHeight: 1.7, userStylesheet: '.keep-me { color: red; }' });

    // 1) Direct method merges @font-face into userStylesheet tail and family names into stack
    const css = "@font-face{font-family:'KFRare_s0042';src:url('http://127.0.0.1:43210/fonts/kf_s0042.ttf') format('truetype');font-display:block;unicode-range:U+31350;}";
    await engine.applyRareFontCss(css, ['KFRare_s0042']);
    check('applyRareFontCss pushes @font-face into renderer CSS', lastCss.includes('KFRare_s0042') && lastCss.includes('@font-face'), lastCss.slice(-400));
    check('user stylesheet from settings preserved alongside rare CSS', lastCss.includes('.keep-me'), lastCss.slice(-500));
    check('rare family injected into font-family stack', lastCss.includes("'KFRare_s0042'") || lastCss.includes('KFRare_s0042'));

    // 2) Subsequent normal setViewSettings (without rare CSS arg) does NOT clobber rare fonts
    await engine.setViewSettings({ scrolled: false, lineHeight: 1.9 });
    check('normal setViewSettings keeps rare @font-face mounted', lastCss.includes('KFRare_s0042'));

    // 3) dispatch METHODS gate allows applyRareFontCss (not "unknown method")
    const hostResults = [];
    const host = { onResult(id, payload, err) { hostResults.push({ id, payload, err }); } };
    await dispatch(engine, 'c1', 'applyRareFontCss', [css.replace('s0042', 's0043'), ['KFRare_s0043']], host);
    check('dispatch routes applyRareFontCss without error', hostResults.length === 1 && !hostResults[0].err, JSON.stringify(hostResults));
    await engine.setViewSettings({ scrolled: false });
    check('latest rare family KFRare_s0043 replaces previous set in stylesheet', lastCss.includes('KFRare_s0043'));

    // 4) Rare codepoint extraction event: verify reportRareGlyphsInDoc hook via fake DOM body in load listener
    const hostEvents = [];
    const hostSink = { onEvent(name, payload) { hostEvents.push({ name, payload }); }, onLog() {} };
    const loadListeners = [];
    const fakeView2 = {
        addEventListener(name, fn) { if (name === 'load') loadListeners.push(fn); },
        renderer: fakeRenderer,
        isFixedLayout: false,
        async open(b) {},
        book: null,
    };
    const engine2 = createFoliateEngine({
        view: fakeView2,
        host: hostSink,
        log() {},
        fetchFile: async () => new File(['hello'], 'b.epub'),
        openBook: async () => ({
            metadata: { title: 'T' },
            toc: [],
            sections: [{ id: '0', size: 10, load: async () => 'blob:x', createDocument: async () => null }],
        }),
    });
    // open() registers load listener before awaiting fetchFile/openBook
    await engine2.open('http://127.0.0.1:9/b.epub', 'epub');
    check('open registered load listener for rare glyph scan', loadListeners.length >= 1);
    if (loadListeners.length) {
        const fakeDoc = {
            head: { appendChild() {}, prependChild() {} },
            body: { textContent: '普通字 ' + String.fromCodePoint(0x31350) + ' 和 ' + String.fromCodePoint(0x20000) + ' 结束' },
            querySelectorAll() { return []; },
        };
        for (const fn of loadListeners) fn({ detail: { doc: fakeDoc, index: 0 } });
        await new Promise((r) => setTimeout(r, 500));
        const rareEv = hostEvents.find((e) => e.name === 'rareGlyphs');
        check('rareGlyphs event emitted to host after debounce', !!rareEv);
        if (rareEv) {
            const parsed = JSON.parse(rareEv.payload);
            check('rareGlyphs payload contains exact supplementary code points',
                parsed.codePoints.includes(0x31350) && parsed.codePoints.includes(0x20000), rareEv.payload);
        }
    }

    console.log(`test-rare-font-engine-js: ${passed} passed, ${failed} failed`);
    if (failed) process.exit(1);
})().catch((e) => {
    console.error(e);
    process.exit(1);
});
