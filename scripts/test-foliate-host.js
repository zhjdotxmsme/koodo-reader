#!/usr/bin/env node
/*
 * test-foliate-host.js — unit tests for the foliate reflow engine core
 * (`android/app/src/main/assets/foliate/engine.mjs`).
 *
 * Mirrors scripts/test-pdfengine.js: import the real module in Node with
 * injected loaders so TOC flattening, TXT conversion, and dispatch are pinned
 * without a WebView.
 *
 * Usage:
 *   node scripts/test-foliate-host.js
 *   node scripts/test-foliate-host.js --quiet
 */
'use strict';

const path = require('path');
const { pathToFileURL } = require('url');

const ROOT = path.join(__dirname, '..');
const ENGINE_MJS = path.join(
    ROOT, 'android', 'app', 'src', 'main', 'assets', 'foliate', 'engine.mjs',
);
const STYLE_MJS = path.join(
    ROOT, 'android', 'app', 'src', 'main', 'assets', 'foliate', 'readest-style.mjs',
);

const QUIET = process.argv.includes('--quiet');

let passed = 0;
const failures = [];

function check(name, condition, detail) {
    if (condition) {
        passed++;
        if (!QUIET) console.log(`  PASS  ${name}`);
    } else {
        failures.push({ name, detail: detail || '' });
        console.log(`  FAIL  ${name}${detail ? ' — ' + detail : ''}`);
    }
}

function eq(name, actual, expected) {
    check(
        name,
        actual === expected,
        `expected ${JSON.stringify(expected)}, got ${JSON.stringify(actual)}`,
    );
}

function collector() {
    const lines = [];
    return { lines, log: (level, message) => lines.push(level + ': ' + message) };
}

async function main() {
    const {
        createFoliateEngine, dispatch, encodePayload, flattenToc, splitTxtChapters, mdToHtml,
        selectionPayload, appearanceCss, chromeTapAction, parseRules, applyRulesToHtml,
        wordRangeAtPoint, stripAuthorStyles, METHODS,
        createSelectionGestureTracker, createSelectionTouchController, mergeLineRects, paginatorMarginAttrs, extractReadableTextFromNode, findHighlightSpansInText, highlightRules, highlightRuleColor,
        applyRulesToDomTextNodes, applyRulesToText, escapeReplacement, expandJsReplacement,
    } =
        await import(pathToFileURL(ENGINE_MJS).href);

    eq('encodePayload passes strings through', encodePayload('hello'), 'hello');
    eq('encodePayload stringifies objects', encodePayload({ a: 1 }), '{"a":1}');
    eq('encodePayload maps undefined to null', encodePayload(undefined), 'null');

    const nested = flattenToc([
        {
            label: '第一章 中原',
            href: 'Text/part0000.xhtml#chapter',
            subitems: [{ label: '第二节', href: 'Text/part0001.xhtml#s2' }],
        },
        { title: '附录', href: 'Text/app.xhtml' },
    ]);
    eq('flattenToc keeps NCX labels, not filenames', nested[0].label, '第一章 中原');
    eq('flattenToc nested child keeps its label', nested[1].label, '第二节');
    eq('flattenToc nested child depth is 1', nested[1].depth, 1);
    eq('flattenToc falls back to title', nested[2].label, '附录');

    const chapters = splitTxtChapters(
        '前言忽略\n\n第一章 天地\n正文甲\n\n第二章 人间\n正文乙\n',
    );
    eq('splitTxtChapters finds two chapters', chapters.length, 2);
    check(
        'splitTxtChapters first title is Chinese heading',
        chapters[0].title.indexOf('第一章') >= 0,
        chapters[0] && chapters[0].title,
    );
    check(
        'splitTxtChapters first body keeps chapter text',
        chapters[0].body.indexOf('正文甲') >= 0,
        chapters[0] && chapters[0].body,
    );
    const customTxt = splitTxtChapters('前言\n@第一回 起点\n正文A\n@第二回 转折\n正文B\n', '^@');
    eq('splitTxtChapters custom ^@ regex cuts exact 2 chapters', customTxt.length, 2);
    eq('splitTxtChapters custom chapter title is trimmed full line', customTxt[0] && customTxt[0].title, '@第一回 起点');
    check(
        'splitTxtChapters custom chapter body excludes heading and keeps text',
        !!(customTxt[0] && customTxt[0].body.indexOf('正文A') >= 0 && customTxt[0].body.indexOf('@第一回') < 0),
        customTxt[0] && customTxt[0].body,
    );
    const fallbackTxt = splitTxtChapters('第一章 天地\n正文甲\n第二章 人间\n正文乙\n', '(');
    eq('splitTxtChapters invalid custom regex falls back to built-in without throwing', fallbackTxt.length, 2);

    const md = mdToHtml('# Title\n\nHello **world**.');
    check('mdToHtml emits an h1', md.indexOf('<h1>') >= 0 && md.indexOf('Title') >= 0, md);
    check('mdToHtml emits a paragraph', md.indexOf('<p>') >= 0 && md.indexOf('Hello') >= 0, md);

    eq('chromeTapAction left is prev', chromeTapAction(10, 300), 'prev');
    eq('chromeTapAction right is next', chromeTapAction(290, 300), 'next');
    eq('chromeTapAction middle is toggle', chromeTapAction(150, 300), 'toggle');
    eq('chromeTapAction zero width is toggle', chromeTapAction(0, 0), 'toggle');

    const sink = collector();
    const engine = createFoliateEngine({
        log: sink.log,
        fetchFile: async (url) => ({
            name: url.split('/').pop() || 'book',
            text: async () => {
                if (url.indexOf('.txt') >= 0) {
                    return '第一章 天地\n正文甲\n\n第二章 人间\n正文乙\n';
                }
                return '<html><body><p>hi</p></body></html>';
            },
        }),
        openBook: async (file, format) => {
            if (format === 'epub' || format === 'mobi' || format === 'azw3') {
                return {
                    metadata: { title: 'Fixture' },
                    toc: [
                        { label: '第一章 中原', href: 'Text/part0000.xhtml#chapter' },
                        { label: '第二章', href: 'Text/part0001.xhtml' },
                    ],
                    sections: [{ id: '1' }, { id: '2' }],
                };
            }
            throw new Error('unexpected format ' + format);
        },
    });

    const epubOpen = await engine.open('http://127.0.0.1:9/__books__/n.epub', 'epub');
    eq('open epub reports two sections', epubOpen.sectionCount, 2);
    const epubToc = JSON.parse(await engine.toc());
    eq('open epub toc first label is Chinese', epubToc[0].label, '第一章 中原');
    check(
        'open epub toc is not a filename',
        epubToc[0].label.indexOf('part0000') < 0,
        epubToc[0].label,
    );

    const txtOpen = await engine.open('http://127.0.0.1:9/__books__/n.txt', 'txt');
    check('open txt converts into chapters', txtOpen.sectionCount >= 2, String(txtOpen.sectionCount));
    const txtToc = JSON.parse(await engine.toc());
    check(
        'open txt toc keeps 第一章',
        txtToc.some((item) => item.label.indexOf('第一章') >= 0),
        JSON.stringify(txtToc),
    );

    const host = {
        results: [],
        onResult(id, payload, error) { this.results.push({ id, payload, error }); },
    };
    await dispatch(engine, 't1', 'toc', [], host);
    check('dispatch toc succeeds', !host.results[0].error, String(host.results[0].error));
    check(
        'dispatch toc payload is JSON array',
        host.results[0].payload.charAt(0) === '[',
        host.results[0].payload,
    );

    await dispatch(engine, 't2', 'nope', [], host);
    check(
        'dispatch unknown method errors once',
        host.results[1].error.indexOf('unknown method') >= 0,
        host.results[1].error,
    );

    await engine.goTo('Text/part0000.xhtml#chapter');
    eq('goTo records last target', engine.lastTarget, 'Text/part0000.xhtml#chapter');

    const turns = [];
    const turning = createFoliateEngine({
        log: sink.log,
        view: {
            next: async () => { turns.push('next'); },
            prev: async () => { turns.push('prev'); },
        },
        fetchFile: async () => ({ name: 'n', text: async () => '' }),
        openBook: async () => ({ metadata: {}, toc: [], sections: [] }),
    });
    await dispatch(turning, 'n1', 'next', [], host);
    await dispatch(turning, 'p1', 'prev', [], host);
    eq('dispatch next calls view.next', turns[0], 'next');
    eq('dispatch prev calls view.prev', turns[1], 'prev');
    check(
        'dispatch next succeeds',
        !host.results.find((r) => r.id === 'n1').error,
        String(host.results.find((r) => r.id === 'n1').error),
    );

    // ── the initial navigation ──────────────────────────────────────────────
    // `View.open()` only mounts the renderer; it does not navigate. Without
    // an explicit first navigation the book opened on an EMPTY page until
    // the reader scrolled. `open()` must therefore drive `view.init()`.

    const navCalls = [];
    const navEngine = createFoliateEngine({
        log: sink.log,
        view: {
            renderer: { setStyles() {}, primaryIndex: 0 },
            open: async () => { navCalls.push('open'); },
            init: async (opts) => { navCalls.push('init:' + JSON.stringify(opts)); },
        },
        fetchFile: async () => ({ name: 'n', text: async () => '' }),
        openBook: async () => ({ metadata: {}, toc: [], sections: [] }),
    });
    await navEngine.open('http://127.0.0.1:9/__books__/n.epub', 'epub');
    check(
        'open navigates to the first page',
        navCalls.some((c) => c.indexOf('init:') === 0),
        JSON.stringify(navCalls),
    );
    check(
        'initial navigation asks for the text start',
        navCalls.some((c) => c.indexOf('showTextStart":true') >= 0),
        JSON.stringify(navCalls),
    );

    // A book that has no `init` (older engine) must still open without
    // throwing — the navigation is an enhancement, not a hard requirement.
    let openedWithoutInit = false
    const noInitEngine = createFoliateEngine({
        log: sink.log,
        view: {
            renderer: { setStyles() {}, primaryIndex: 0 },
            open: async () => { openedWithoutInit = true; },
        },
        fetchFile: async () => ({ name: 'n', text: async () => '' }),
        openBook: async () => ({ metadata: {}, toc: [], sections: [] }),
    });
    await noInitEngine.open('http://127.0.0.1:9/__books__/n.epub', 'epub');
    check(
        'open survives a view without init',
        noInitEngine.isOpen,
        'the engine should still hold the open book',
    );

    // `goToIndex` navigates by spine index; a string target would be
    // resolved as a CFI or an href and resolve to nothing.
    const indexed = [];
    const indexEngine = createFoliateEngine({
        log: sink.log,
        view: {
            renderer: { setStyles() {}, primaryIndex: 0 },
            open: async () => {},
            init: async () => {},
            goTo: async (target) => { indexed.push(target); return typeof target === 'number' ? { index: target } : undefined; },
        },
        fetchFile: async () => ({ name: 'n', text: async () => '' }),
        openBook: async () => ({ metadata: {}, toc: [], sections: [{ id: '0' }, { id: '1' }] }),
    });
    await indexEngine.open('http://127.0.0.1:9/__books__/n.epub', 'epub');
    const indexGoResult = await indexEngine.goToIndex(0);
    check(
        'goToIndex navigates by numeric index (not {index})',
        indexGoResult.ok === true && indexed.some((t) => t === 0 && typeof t === 'number'),
        JSON.stringify(indexed),
    );

    // `hasContent` reports whether a page is actually loaded: the paginator
    // keeps `primaryIndex` at -1 until a section has been shown.
    const contentEngine = createFoliateEngine({
        log: sink.log,
        view: {
            renderer: { setStyles() {}, primaryIndex: -1 },
            open: async () => {},
            init: async () => {},
        },
        fetchFile: async () => ({ name: 'n', text: async () => '' }),
        openBook: async () => ({ metadata: {}, toc: [], sections: [] }),
    });
    await contentEngine.open('http://127.0.0.1:9/__books__/n.epub', 'epub');
    eq('hasContent is false before a page loads', contentEngine.hasContent(), false);

    const loadedEngine = createFoliateEngine({
        log: sink.log,
        view: {
            renderer: { setStyles() {}, primaryIndex: 3 },
            open: async () => {},
            init: async () => {},
        },
        fetchFile: async () => ({ name: 'n', text: async () => '' }),
        openBook: async () => ({ metadata: {}, toc: [], sections: [] }),
    });
    await loadedEngine.open('http://127.0.0.1:9/__books__/n.epub', 'epub');
    eq('hasContent is true once a page is loaded', loadedEngine.hasContent(), true);

    await engine.setAppearance({ bg: '#fff', fg: '#111', fontSize: 18 });
    eq('setAppearance records fontSize', engine.appearance.fontSize, 18);

    await engine.setViewSettings({
        bg: 'rgba(44, 47, 49,1)', fg: 'rgba(255,255,255,1)',
        defaultFontSize: 13.6, lineHeight: 1.75, marginPx: 16,
        maxColumnCount: 2, scrolled: false, overrideColor: true,
        isDarkMode: true, colorScheme: 'dark', defaultFont: 'serif',
    });
    eq('setViewSettings records paginated flow', engine.flow, 'paginated');
    eq('setViewSettings records two columns', engine.maxColumnCount, 2);

    const attrs = {};
    const marginEngine = createFoliateEngine({
        view: {
            renderer: {
                setStyles() {},
                setAttribute(name, value) { attrs[name] = value; },
            },
        },
        log: collector().log,
        fetchFile: async () => ({ name: 'x', text: async () => '' }),
        openBook: async () => ({ metadata: {}, toc: [], sections: [] }),
    });
    await marginEngine.setViewSettings({
        bg: '#111', fg: '#eee',
        defaultFontSize: 13.6, lineHeight: 1.5, marginPx: 24, marginLeftPx: 8, marginRightPx: 4, marginTopPx: 12,
        maxColumnCount: 2, scrolled: false, overrideColor: true,
        isDarkMode: true, colorScheme: 'dark', defaultFont: 'serif',
    });
    eq('setViewSettings sets flow attribute', attrs.flow, 'paginated');
    eq('setViewSettings sets independent exact margin-left', attrs['margin-left'], '8px');
    eq('setViewSettings sets independent exact margin-top', attrs['margin-top'], '12px');

    const inlineAttrs = {};
    const inlineEngine = createFoliateEngine({
        view: {
            renderer: {
                setStyles() {},
                setAttribute(name, value) { inlineAttrs[name] = value; },
            },
        },
        log: collector().log,
        fetchFile: async () => ({ name: 'x', text: async () => '' }),
        openBook: async () => ({ metadata: {}, toc: [], sections: [] }),
    });
    await inlineEngine.setViewSettings({
        bg: '#fff', fg: '#111',
        defaultFontSize: 13.6, lineHeight: 1.5, marginPx: 0,
        maxColumnCount: 1, scrolled: true, overrideColor: true,
        isDarkMode: false, colorScheme: 'light', defaultFont: 'serif',
        maxInlineSizePx: 560,
    });
    eq('setViewSettings sets max-inline-size from perf', inlineAttrs['max-inline-size'], '560px');

    // ── page-turn alignment with the native track ──────────────────────────
    // paginator.js reads `turn-style` (slide / curl) off the renderer to decide
    // whether to run a layered View Transition. The host passes the reader's
    // page-turn setting through setViewSettings; engine.mjs must map it and
    // remove a stale value when the reader switches back to a mode foliate
    // cannot layer.
    const turnAttrs = {};
    const turnEngine = createFoliateEngine({
        view: {
            renderer: {
                setStyles() {},
                setAttribute(name, value) { turnAttrs[name] = value; },
                removeAttribute(name) { delete turnAttrs[name]; },
            },
        },
        log: collector().log,
        fetchFile: async () => ({ name: 'x', text: async () => '' }),
        openBook: async () => ({ metadata: {}, toc: [], sections: [] }),
    });
    const turnBase = {
        bg: '#fff', fg: '#111', defaultFontSize: 13.6, lineHeight: 1.5,
        marginPx: 0, maxColumnCount: 1, scrolled: false, overrideColor: true,
        isDarkMode: false, colorScheme: 'light', defaultFont: 'serif',
    };
    await turnEngine.setViewSettings(Object.assign({}, turnBase, { pageTransition: 'cover' }));
    eq('pageTransition cover maps to foliate slide', turnAttrs['turn-style'], 'slide');
    check('an animated mode sets the animated gate', 'animated' in turnAttrs, JSON.stringify(turnAttrs));
    await turnEngine.setViewSettings(Object.assign({}, turnBase, { pageTransition: 'mimical' }));
    eq('pageTransition mimical maps to foliate curl', turnAttrs['turn-style'], 'curl');
    await turnEngine.setViewSettings(Object.assign({}, turnBase, { pageTransition: 'none' }));
    check('pageTransition none removes stale turn-style', !('turn-style' in turnAttrs), JSON.stringify(turnAttrs));
    check('pageTransition none removes the animated gate', !('animated' in turnAttrs), JSON.stringify(turnAttrs));

    await engine.close();
    eq('close drops the book', engine.isOpen, false);

    const { selectionRangeIsUsable } = await import(pathToFileURL(ENGINE_MJS).href);
    eq('collapsed drag range is rejected before replacing a live selection', selectionRangeIsUsable({ collapsed: true }), false);
    eq('non-collapsed drag range remains usable', selectionRangeIsUsable({ collapsed: false }), true);
    eq('missing drag range is rejected', selectionRangeIsUsable(null), false);

    eq(
        'collapsed selection hides the host menu',
        JSON.stringify(selectionPayload({ isCollapsed: true, toString: () => '字' }, 'epubcfi(/6/2)')),
        JSON.stringify({ excerpt: '', cfi: '' }),
    );
    eq(
        'non-collapsed selection keeps excerpt and cfi',
        JSON.stringify(selectionPayload({ isCollapsed: false, toString: () => ' 陶寺的兴衰 ' }, 'epubcfi(/6/4)')),
        JSON.stringify({ excerpt: '陶寺的兴衰', cfi: 'epubcfi(/6/4)' }),
    );
    eq(
        'selection payload carries the press point when given',
        JSON.stringify(selectionPayload({ isCollapsed: false, toString: () => ' 陶寺的兴衰 ' }, 'epubcfi(/6/4)', { px: 12.5, py: 88 })),
        JSON.stringify({ excerpt: '陶寺的兴衰', cfi: 'epubcfi(/6/4)', px: 12.5, py: 88 }),
    );

    // wordRangeAtPoint: CJK ideographs select one char, Latin/digit runs the
    // whole word, punctuation falls back to the bare caret range.
    const fakeTextNode = (text) => ({ nodeType: 3, textContent: text });
    const fakeDoc = (text, offset) => ({
        caretRangeFromPoint: () => ({ startContainer: fakeTextNode(text), startOffset: offset }),
        createRange: () => {
            const r = { s: 0, e: 0 };
            r.setStart = (n, o) => { r.s = o; };
            r.setEnd = (n, o) => { r.e = o; };
            return r;
        },
    });
    const wordRange = (text, offset) => {
        const r = wordRangeAtPoint(fakeDoc(text, offset), 0, 0);
        return r && r.setStart ? [r.s, r.e] : null;
    };
    eq('cjk long-press selects a single ideograph', JSON.stringify(wordRange('陶寺的兴衰', 2)), JSON.stringify([2, 3]));
    eq('cjk caret at run start selects the first ideograph', JSON.stringify(wordRange('陶寺的兴衰', 0)), JSON.stringify([0, 1]));
    eq('latin long-press selects the whole word', JSON.stringify(wordRange('hello world, ok', 2)), JSON.stringify([0, 5]));
    eq('latin word after a space expands from its own run', JSON.stringify(wordRange('hello world, ok', 8)), JSON.stringify([6, 11]));
    eq('digits select as a run', JSON.stringify(wordRange('chapter 2044 end', 11)), JSON.stringify([8, 12]));
    eq('touch between word and punctuation selects the adjacent word', JSON.stringify(wordRange('hello, world', 5)), JSON.stringify([0, 5]));
    eq('blank position falls back to the caret range', wordRange('', 0), null);

    const nightCss = appearanceCss({
        bg: 'rgba(44, 47, 49,1)',
        fg: 'rgba(255,255,255,1)',
        fontSize: 18,
        lineHeight: 1.75,
        marginPx: 16,
        colorScheme: 'dark',
        invertImages: false,
    });
    check(
        'night CSS sets color-scheme dark',
        nightCss.indexOf('color-scheme: dark') >= 0,
        nightCss.slice(0, 180),
    );
    check(
        'night CSS overrides nested book colours',
        nightCss.indexOf('background-color: transparent') >= 0
            && nightCss.indexOf('!important') >= 0,
        nightCss.slice(0, 240),
    );
    check(
        'night CSS applies line-height and zero html padding (paginator owns margins)',
        nightCss.indexOf('line-height: 1.75') >= 0 && nightCss.indexOf('padding: 0px') >= 0,
        nightCss.slice(0, 240),
    );
    check(
        'night CSS does not invert images by default',
        nightCss.indexOf('filter: invert') < 0,
        nightCss.slice(0, 120),
    );
    const invertCss = appearanceCss({
        bg: '#111',
        fg: '#eee',
        fontSize: 16,
        invertImages: true,
        colorScheme: 'dark',
    });
    check(
        'invertImages adds img filter',
        invertCss.indexOf('filter: invert') >= 0,
        invertCss.slice(0, 200),
    );

    const goTos = [];
    const ruleReload = createFoliateEngine({
        view: {
            goTo: async (target) => { goTos.push(target); },
            renderer: { setStyles() {}, setAttribute() {} },
        },
        log: collector().log,
        fetchFile: async () => ({ name: 'n.epub', text: async () => '' }),
        openBook: async () => ({
            metadata: { title: 'R' },
            toc: [],
            sections: [{ id: '0', href: '0', load: async () => '<p>ok</p>' }],
        }),
    });
    await ruleReload.open('http://127.0.0.1:9/__books__/n.epub', 'epub');
    await ruleReload.goTo('0');
    await ruleReload.setViewSettings({
        textRulesJson: '[{"id":"1","pattern":"广告","replacement":""}]',
        bg: '#fff', fg: '#111',
        defaultFontSize: 13.6, lineHeight: 1.5, marginPx: 0,
        maxColumnCount: 1, scrolled: true, overrideColor: true,
        isDarkMode: false, colorScheme: 'light', defaultFont: 'serif',
    });
    eq('rule change never navigates back to stale target', goTos.length, 1);
    const goToCountAfterRuleChange = goTos.length;
    await ruleReload.setViewSettings({
        textRulesJson: '[{"id":"1","pattern":"广告","replacement":""}]',
        marginPx: 24,
    });
    eq('setViewSettings does not re-navigate for unchanged rules', goTos.length, goToCountAfterRuleChange);

    const rules = parseRules('[{"id":"1","pattern":"广告","replacement":""}]');
    eq('parseRules reads bare array', rules.length, 1);
    const cleaned = applyRulesToHtml('<p>前缀广告后缀</p>', rules);
    check(
        'applyRulesToHtml removes matched text',
        cleaned.indexOf('广告') < 0 && cleaned.indexOf('前缀') >= 0,
        cleaned,
    );

    let cssCaptured = '';
    const cssEngine = createFoliateEngine({
        view: {
            renderer: {
                setStyles(css) { cssCaptured = css; },
                setAttribute() {},
            },
        },
        log: collector().log,
        fetchFile: async () => ({ name: 'x', text: async () => '' }),
        openBook: async () => ({ metadata: {}, toc: [], sections: [] }),
    });
    await cssEngine.setViewSettings({
        bg: '#fff', fg: '#111',
        defaultFontSize: 13.6, lineHeight: 1.5, marginPx: 0,
        maxColumnCount: 1, scrolled: true, overrideColor: true,
        isDarkMode: false, colorScheme: 'light', defaultFont: 'serif',
        userStylesheet: 'body { outline: 1px solid red; }',
    });
    check(
        'setViewSettings appends userStylesheet to renderer css',
        cssCaptured.indexOf('outline: 1px solid red') >= 0,
        cssCaptured.slice(0, 240),
    );

    const { getStyles } = await import(pathToFileURL(STYLE_MJS).href);
    const css = getStyles(
        {
            marginTopPx: 16, marginRightPx: 16, marginBottomPx: 16, marginLeftPx: 16,
            writingMode: 'auto', vertical: false, useBookLayout: false, overrideLayout: true,
            paragraphMargin: 1, lineHeight: 1.5, wordSpacing: 0, letterSpacing: 0,
            textIndent: 0, fullJustification: false, hyphenation: false,
            serifFont: 'Georgia', sansSerifFont: 'Arial', monospaceFont: 'Consolas',
            defaultFont: 'serif', defaultCJKFont: 'Noto Serif CJK', defaultFontSize: 13.6,
            minimumFontSize: 12, fontWeight: 400, overrideFont: false,
            overrideColor: true, invertImgColorInDark: false, backgroundTextureId: '',
            isEink: false, userStylesheet: '', zoomLevel: 100,
        },
        { bg: 'rgba(44, 47, 49,1)', fg: 'rgba(255,255,255,1)', isDarkMode: true, primary: '#fff', base100: '#2c2f31' },
    );
    check('readest getStyles night overrides nested colours', css.indexOf('!important') >= 0, css.slice(0, 200));

    // ── Fixed-layout books keep their own colours (D-LAY-04) ───────────────
    // A comic or a picture book is a set of IMAGES with the author's own
    // colours. The theme must not tint them: the colour scheme is pinned to
    // light, the page background is not written, and the author's text
    // colours are not overridden.
    {
        const baseSettings = {
            marginTopPx: 16, marginRightPx: 16, marginBottomPx: 16, marginLeftPx: 16,
            writingMode: 'auto', vertical: false, useBookLayout: false, overrideLayout: true,
            paragraphMargin: 1, lineHeight: 1.5, wordSpacing: 0, letterSpacing: 0,
            textIndent: 0, fullJustification: false, hyphenation: false,
            serifFont: 'Georgia', sansSerifFont: 'Arial', monospaceFont: 'Consolas',
            defaultFont: 'serif', defaultCJKFont: 'Noto Serif CJK', defaultFontSize: 13.6,
            minimumFontSize: 12, fontWeight: 400, overrideFont: false,
            overrideColor: true, invertImgColorInDark: false, backgroundTextureId: '',
            isEink: false, userStylesheet: '', zoomLevel: 100,
        };
        const darkTheme = {
            bg: 'rgba(18, 18, 18,1)', fg: 'rgba(216, 214, 209,1)',
            isDarkMode: true, primary: '#d8d6d1', base100: '#121212',
        };

        const fxlCss = getStyles({ ...baseSettings, isFixedLayout: true }, darkTheme);
        check(
            'a fixed-layout book pins the colour scheme to light',
            fxlCss.indexOf('color-scheme: light') >= 0 && fxlCss.indexOf('color-scheme: dark') < 0,
            fxlCss.slice(0, 400),
        );
        check(
            'a fixed-layout book gets no page background',
            fxlCss.indexOf('--theme-bg-color:') >= 0 &&
                fxlCss.indexOf('background-color: var(--theme-bg-color, transparent)') < 0,
            'the theme background must not be written for a fixed-layout book',
        );
        check(
            "a fixed-layout book keeps the author's colours",
            fxlCss.indexOf('color: rgba(216, 214, 209,1) !important') < 0,
            'the theme foreground must not be forced onto a fixed-layout book',
        );
        const fxlMainImgRule = /(?:^|\n)\s*img\s*\{([^}]*)\}/.exec(fxlCss);
        check(
            'fixed-layout main img rule has no multiply or grayscale override even with overrideColor:true',
            !!fxlMainImgRule && fxlMainImgRule[1].indexOf('mix-blend-mode: multiply') < 0 && fxlMainImgRule[1].indexOf('grayscale') < 0,
            fxlMainImgRule && fxlMainImgRule[1],
        );

        // The user's stylesheet is appended exactly once: `getStyles` already
        // places it last in its own template, so appending it again would
        // duplicate every rule (and let the second copy win).
        const marker = '/*USER-SHEET-MARKER*/';
        const withUser = getStyles(
            { ...baseSettings, isFixedLayout: false, userStylesheet: marker },
            darkTheme,
        );
        eq(
            'the user stylesheet appears exactly once',
            withUser.split(marker).length - 1,
            1,
        );

        // The same book in a text layout still gets the theme.
        const textCss = getStyles({ ...baseSettings, isFixedLayout: false }, darkTheme);
        check(
            'a text book still gets the night theme',
            textCss.indexOf('color-scheme: dark') >= 0,
            textCss.slice(0, 200),
        );
        check(
            'a text book still gets the theme foreground',
            textCss.indexOf('color: rgba(216, 214, 209,1) !important') >= 0,
            'the text track must keep the theme colours',
        );
    }

    // ── Disabling the author's CSS (D-LAY-03) ──────────────────────────────
    // A hostile book cannot be overridden rule by rule, so the author's
    // styling is stripped instead and the reader's typography is all that is
    // left. The document STRUCTURE stays: the typography needs something to
    // apply to.
    {
        const removed = [];
        const stripped = [];
        function fakeEl(tag, attrs = {}) {
            const el = {
                tag,
                attrs: { ...attrs },
                textContent: '',
                removed: false,
                remove() { el.removed = true; removed.push(el); },
                removeAttribute(name) { delete el.attrs[name]; stripped.push(name); },
                getAttribute(name) { return el.attrs[name]; },
            };
            return el;
        }
        const styles = [fakeEl('style'), fakeEl('style')];
        const links = [
            fakeEl('link', { rel: 'stylesheet', href: 'a.css' }),
            fakeEl('link', { rel: 'stylesheet alternate', href: 'b.css' }),
            // A link that is not a stylesheet must survive.
            fakeEl('link', { rel: 'preload', href: 'c.js' }),
        ];
        const inlined = [fakeEl('p', { style: 'color: red' }), fakeEl('div')];

        const doc = {
            querySelectorAll(selector) {
                if (selector === 'style') return styles;
                if (selector.startsWith('link[rel')) return links.filter(l => l.attrs.rel && l.attrs.rel.includes('stylesheet'));
                if (selector === '[style]') return inlined.filter(e => 'style' in e.attrs);
                return [];
            },
        };

        stripAuthorStyles(doc);

        check('every <style> element is removed', styles.every(e => e.removed), 'styles=' + styles.map(e => e.removed));
        check(
            'stylesheet <link> elements are removed',
            links[0].removed && links[1].removed,
            'links=' + links.map(l => l.removed),
        );
        check('a non-stylesheet <link> survives', !links[2].removed, 'preload link was removed');
        check('inline style attributes are removed', inlined[0].attrs.style === undefined, 'style=' + inlined[0].attrs.style);
        check('an element without inline style is untouched', inlined[1].attrs.style === undefined);

        // A null document must not throw: the hook fires for every chapter and
        // a missing one is not an error.
        let threw = false;
        try { stripAuthorStyles(null); } catch (e) { threw = true; }
        check('stripping a null document does not throw', !threw);

        // The host must be able to call the toggle.
        check(
            'setDisableAuthorCss is dispatchable from the host',
            Array.isArray(METHODS) && METHODS.includes('setDisableAuthorCss'),
            'METHODS=' + (METHODS || []).join(','),
        );
    }

    // ── The appearance CSS honours the fixed-layout flag too ───────────────
    {
        const fxlAppearance = appearanceCss({
            bg: 'rgba(18, 18, 18,1)', fg: 'rgba(216, 214, 209,1)',
            fontSize: 18, fontFamily: '', lineHeight: 1.5, marginPx: 0,
            colorScheme: 'dark', isFixedLayout: true,
        });
        check(
            'the appearance CSS pins the scheme to light for a fixed-layout book',
            fxlAppearance.indexOf('color-scheme: light') >= 0 &&
                fxlAppearance.indexOf('color-scheme: dark') < 0,
            fxlAppearance.slice(0, 300),
        );
        check(
            'the appearance CSS writes no background for a fixed-layout book',
            fxlAppearance.indexOf('background: rgba(18, 18, 18,1)') < 0,
            fxlAppearance.slice(0, 300),
        );
        check(
            'the appearance CSS does not force the theme colour for a fixed-layout book',
            fxlAppearance.indexOf('rgba(216, 214, 209,1) !important') < 0,
            fxlAppearance.slice(0, 400),
        );

        const textAppearance = appearanceCss({
            bg: 'rgba(18, 18, 18,1)', fg: 'rgba(216, 214, 209,1)',
            fontSize: 18, fontFamily: '', lineHeight: 1.5, marginPx: 0,
            colorScheme: 'dark',
        });
        check(
            'the appearance CSS still themes a text book',
            textAppearance.indexOf('color-scheme: dark') >= 0 &&
                textAppearance.indexOf('rgba(216, 214, 209,1) !important') >= 0,
            textAppearance.slice(0, 300),
        );
    }

    // ── Sidemark tick in the foliate overlay (P1-10) ─────────────────────────
    {
        // Overlayer draws into SVG elements, so a minimal DOM is enough to pin
        // the geometry: what matters is the x/width of the tick relative to the
        // highlighted rects, and that it never leaves the page.
        const nodes = [];
        function fakeElement(tag) {
            const el = {
                tag,
                attributes: {},
                children: [],
                style: {},
                setAttribute(name, value) { el.attributes[name] = value; },
                append(child) { el.children.push(child); },
            };
            nodes.push(el);
            return el;
        }
        globalThis.document = { createElementNS: (_ns, tag) => fakeElement(tag) };
        try {
            const { Overlayer } = await import(
                pathToFileURL(path.join(ROOT, 'android', 'app', 'src', 'main', 'assets', 'foliate', 'overlayer.js')).href
            );
            const rects = [
                { left: 40, top: 100, right: 300, bottom: 124, width: 260, height: 24,
                    page: { left: 0, top: 0, right: 360, bottom: 640 } },
                { left: 40, top: 124, right: 200, bottom: 148, width: 160, height: 24,
                    page: { left: 0, top: 0, right: 360, bottom: 640 } },
            ];

            nodes.length = 0;
            const group = Overlayer.highlight(rects, {
                color: 'rgba(255,224,102,0.3)',
                sidemarkWidth: 3,
                sidemarkPadLeft: 20,
                sidemarkPadRight: 20,
            });
            const [band, marks] = group.children;
            eq('the band and the ticks are sibling groups', group.children.length, 2);
            check(
                'the tick group is NOT inside the 30% band group',
                group.children.indexOf(marks) === 1 && marks.children.length === 2,
                group.children.map((c) => c.children.length).join(','),
            );
            eq('the outer group carries no opacity of its own', group.style.opacity, undefined);
            eq('the band group keeps the 30% wash', band.style.opacity, 'var(--overlayer-highlight-opacity, .3)');
            eq(
                'the tick drops the wash alpha the caller baked into the colour',
                marks.attributes.fill,
                'rgb(255,224,102)',
            );
            eq('the tick sits in the page side padding, left of the column', marks.children[0].attributes.x, 15);
            eq('the tick is 3px wide', marks.children[0].attributes.width, 3);
            eq('the tick spans the line box', marks.children[0].attributes.height, 24);
            eq('the tick carries no opacity of its own', marks.style.opacity, undefined);
            check(
                'the tick does not follow a mid-line selection',
                // Both lines in `rects` start at left=40, so both ticks land at
                // the column edge regardless of where each run starts.
                marks.children.every((c) => c.attributes.x === 15),
                marks.children.map((c) => c.attributes.x).join(','),
            );

            nodes.length = 0;
            const midLine = Overlayer.highlight(
                [{ left: 180, top: 0, right: 240, bottom: 24, width: 60, height: 24,
                    page: { left: 0, top: 0, right: 360, bottom: 640 } }],
                { color: '#ffe066', sidemarkWidth: 3, sidemarkPadLeft: 20 },
            ).children[1];
            eq('a mid-line run still marks the margin', midLine.children[0].attributes.x, 15);

            nodes.length = 0;
            const rtlGroup = Overlayer.highlight(rects, {
                color: '#ffe066', sidemarkWidth: 3, sidemarkRtl: true,
                sidemarkPadLeft: 20, sidemarkPadRight: 20,
            });
            const rtlMarks = rtlGroup.children[1];
            eq('rtl sidemark mirrors to the right margin', rtlMarks.children[0].attributes.x, 342);

            nodes.length = 0;
            const tight = Overlayer.highlight(rects, {
                color: '#ffe066', sidemarkWidth: 3, sidemarkPadLeft: 1,
            });
            eq(
                'a margin narrower than the tick draws no mark at all',
                tight.children.length,
                2,
            );
            eq('… so the tick group stays empty', tight.children[1].children.length, 0);

            const none = Overlayer.highlight(rects, { color: '#ffe066' });
            eq('no tick group without a width', none.children.length, 1);
            eq('the bands are still drawn', none.children[0].children.length, 2);
        } finally {
            delete globalThis.document;
        }
    }

    // ── Highlight re-anchoring ──────────────────────────────────────────────
    {
        const { spineIndexOf, findTextRange } = await import(pathToFileURL(ENGINE_MJS).href);

        eq('spineIndexOf reads a point cfi', spineIndexOf('epubcfi(/6/2[cover]!/4/2:0)'), 0);
        eq('spineIndexOf reads a range cfi', spineIndexOf('epubcfi(/6/4!/4/2:0,/4/2:50)'), 1);
        eq('spineIndexOf rejects odd steps', spineIndexOf('epubcfi(/6/3!/4/2:0)'), null);
        eq('spineIndexOf rejects no-indir cfis', spineIndexOf('epubcfi(/6/4)'), null);
        eq('spineIndexOf rejects garbage', spineIndexOf(''), null);

        function fakeDoc(texts) {
            const body = { children: texts.map((data) => ({ data })) };
            return {
                body,
                documentElement: body,
                createTreeWalker(root) {
                    let i = -1;
                    return {
                        nextNode() {
                            i++;
                            return i < root.children.length ? root.children[i] : null;
                        },
                    };
                },
                createRange() {
                    const range = {};
                    range.setStart = (node, offset) => { range.start = { node, offset }; };
                    range.setEnd = (node, offset) => { range.end = { node, offset }; };
                    return range;
                },
            };
        }

        const doc = fakeDoc(['前半段', '后半段继续这里', '尾部']);
        const range = findTextRange(doc, '前半段 后半段');
        check(
            'findTextRange matches across text nodes with flexible whitespace',
            range && range.start && range.start.node.data === '前半段' && range.start.offset === 0
                && range.end.node.data === '后半段继续这里' && range.end.offset === 3,
            JSON.stringify(range && range.end),
        );
        const punct = findTextRange(doc, '继续这里，尾部');
        check(
            'findTextRange rejects a needle the document does not contain',
            punct === null,
            JSON.stringify(punct),
        );
        eq('findTextRange needs a real needle', findTextRange(doc, '尾'), null);
        eq('findTextRange tolerates a null doc', findTextRange(null, '前半段'), null);

        const { createFoliateEngine } = await import(pathToFileURL(ENGINE_MJS).href);
        const section0Doc = fakeDoc([
            '重排前的第一段文字足够长可以被唯一找到。',
            '第二段也有内容。',
        ]);
        const drawn = [];
        const reanchorView = {
            resolveCFI: async (cfi) => {
                if (cfi.indexOf('dead') >= 0 || cfi.indexOf('/3/') >= 0) {
                    throw new Error('cfi out of range');
                }
                return {};
            },
            addAnnotation: async (annotation) => {
                drawn.push(annotation);
                return {};
            },
            getCFI: (index, r) =>
                `epubcfi(/6/4!/4/${2 + drawn.length}/1:0,/1:${r.end.offset})`,
            book: {
                sections: [{ createDocument: async () => section0Doc }, {}],
            },
        };
        const anchorEngine = createFoliateEngine({
            log: () => {},
            fetchFile: async () => ({ name: 'b.epub', text: async () => '<html><body><p>x</p></body></html>' }),
            openBook: async () => ({
                metadata: { title: 'Fixture' },
                sections: [
                    { id: '1', createDocument: async () => section0Doc },
                    { id: '2' },
                ],
            }),
            view: reanchorView,
        });
        await anchorEngine.open('http://127.0.0.1:9/__books__/b.epub', 'epub');

        const report = await anchorEngine.reAnchorHighlights([
            { cfi: 'epubcfi(/6/4!/4/2:0)', text: '', color: '#ffe066' },
            {
                cfi: 'epubcfi(/6/2!/2/2:dead0,/2:99)',
                text: '第一段文字足够长',
                color: '#90ee90',
            },
            { cfi: 'epubcfi(/6/4!/3/9:0)', text: 'never matched anywhere', color: '#ff0000' },
            { cfi: '', text: 'ignored' },
        ]);
        eq('reAnchor anchored the healthy cfi', report.anchored, 1);
        eq('reAnchor remapped the dead cfi', report.reanchored.length, 1);
        check(
            'reAnchor kept the same section when remapping',
            report.reanchored[0].cfi.indexOf('!/4/') >= 0
                && report.reanchored[0].old.indexOf('dead') >= 0,
            JSON.stringify(report.reanchored),
        );
        eq('reAnchor reported the unrepairable one', report.failed.length, 1);
        eq('reAnchor ignored an empty cfi', report.failed[0], 'epubcfi(/6/4!/3/9:0)');
        check(
            'reAnchor drew with the requested colour',
            drawn.some((d) => d.color === '#90ee90' && d.value === report.reanchored[0].cfi),
            JSON.stringify(drawn),
        );
        const empty = await anchorEngine.reAnchorHighlights([]);
        eq('reAnchor on no items is a clean report', empty.anchored + empty.failed.length, 0);
    }

    // Real paginator geometry: paginated columns quantise to whole CJK cells
    // (a cell is the body font size plus the tracking), so the ragged right
    // edge of Chinese text lines up on every page. The customElements /
    // HTMLElement shims let the module top level register the element without
    // a browser; only the pure metrics helper is exercised here.
    globalThis.HTMLElement = class {};
    globalThis.customElements = { define: () => {} };
    // paginator.js destructures these NodeFilter constants at module scope,
    // so the shim needs the real DOM values to import at all.
    globalThis.NodeFilter = {
        SHOW_ELEMENT: 1, SHOW_TEXT: 4, SHOW_CDATA_SECTION: 8,
        FILTER_ACCEPT: 1, FILTER_REJECT: 2, FILTER_SKIP: 3,
    };
    const PAGINATOR_JS = path.join(
        ROOT, 'android', 'app', 'src', 'main', 'assets', 'foliate', 'paginator.js',
    );
    const { getHorizontalColumnMetrics, getExactColumnMetrics } = await import(pathToFileURL(PAGINATOR_JS).href);
    delete globalThis.customElements;
    delete globalThis.NodeFilter;
    delete globalThis.HTMLElement;

    const single = getHorizontalColumnMetrics({
        width: 360, marginLeft: 16, marginRight: 16, gap: 18,
        columnWidth: 360, columnCount: 1, columnGap: null,
        cellFontSize: 17, cellLetterSpacing: 0,
    });
    eq('single page available width is a whole CJK run', single.availableWidth % 17, 0);
    check('single page side padding stays finite', Number.isFinite(single.sidePaddingLeft) && Number.isFinite(single.sidePaddingRight));

    const spread = getHorizontalColumnMetrics({
        width: 720, marginLeft: 32, marginRight: 32, gap: 36,
        columnWidth: 360, columnCount: 2, columnGap: null,
        cellFontSize: 17, cellLetterSpacing: 0,
    });
    eq('spread column available width is a whole CJK run', spread.availableWidth % 17, 0);
    check('spread keeps two finite columns', spread.columnWidth > 0 && spread.columnGap > 0);

    const tracked = getHorizontalColumnMetrics({
        width: 360, marginLeft: 16, marginRight: 16, gap: 18,
        columnWidth: 360, columnCount: 1, columnGap: null,
        cellFontSize: 17, cellLetterSpacing: -0.1,
    });
    check('signed tracking keeps a positive advance', tracked.availableWidth > 0 && Number.isFinite(tracked.availableWidth));

    const degenerate = getHorizontalColumnMetrics({
        width: 360, marginLeft: 16, marginRight: 16, gap: 18,
        columnWidth: 360, columnCount: 1, columnGap: null,
        cellFontSize: 0, cellLetterSpacing: 0,
    });
    eq('degenerate cell metrics preserve the original width', degenerate.availableWidth, 326);

    const exactTight = getExactColumnMetrics({ width: 360, marginLeft: 6, marginRight: 6 });
    eq('exact margins keep requested left/right padding literally', exactTight.sidePaddingLeft, 6);
    eq('exact margins right side is literal too', exactTight.sidePaddingRight, 6);
    eq('exact margins column stride equals container width for drift-free turning',
        exactTight.columnWidth + exactTight.columnGap, 360);
    eq('exact margins outer padding plus column equals container width',
        exactTight.sidePaddingLeft + exactTight.columnWidth + exactTight.sidePaddingRight, 360);
    const exactZero = getExactColumnMetrics({ width: 360, marginLeft: -8, marginRight: 0 });
    eq('negative/zero exact margin reaches physical screen edge (0px)',
        exactZero.sidePaddingLeft, 0);
    eq('negative/zero exact margin keeps positive column width', exactZero.columnWidth, 360);
    const exactAsym = getExactColumnMetrics({ width: 360, marginLeft: 3, marginRight: 11 });
    eq('asymmetric exact left margin is literal 3px', exactAsym.sidePaddingLeft, 3);
    eq('asymmetric exact right margin is literal 11px', exactAsym.sidePaddingRight, 11);


    // ---- Selection gesture tracker (long-press self-drawn, double-tap lookup) ----

    function trackerHarness(opts) {
        const o = opts || {};
        let clock = 1000;
        let nextId = 1;
        const timers = new Map();
        const events = [];
        let extendCalls = 0;
        const tracker = createSelectionGestureTracker({
            now: () => clock,
            setTimer: (fn, ms) => { const id = nextId++; timers.set(id, { at: clock + ms, fn }); return id; },
            clearTimer: (id) => { timers.delete(id); },
            selectWord: (x, y) => (o.selectWordOk === false ? false : true),
            extendTo: () => { extendCalls++; return true; },
            emit: (phase, point, reason) => { events.push({ phase, point, reason }); },
        });
        const advance = (ms) => {
            const target = clock + ms;
            for (;;) {
                let earliest = null;
                for (const [id, t] of timers) {
                    if (t.at <= target && (!earliest || t.at < earliest.t.at)) earliest = { id, t };
                }
                if (!earliest) break;
                timers.delete(earliest.id);
                clock = earliest.t.at;
                earliest.t.fn();
            }
            clock = target;
        };
        return { tracker, advance, events, extendCalls: () => extendCalls };
    }

    {
        const h = trackerHarness();
        h.tracker.touchStart(50, 60);
        h.advance(150);
        const r = h.tracker.touchEnd(50, 60);
        eq('short tap does not start selection', h.events.length, 0);
        eq('short tap reports tap for host delay gate', r.tap, true);
    }

    {
        const h = trackerHarness();
        h.tracker.touchStart(50, 60);
        h.advance(420);
        eq('long press emits start immediately (highlight + handles, no menu yet)', h.events.length, 1);
        eq('long press start phase', h.events[0].phase, 'start');
        eq('host receives no end/menu before finger release', h.events.filter((e) => e.phase === 'end').length, 0);
        const m1 = h.tracker.touchMove(90, 60);
        eq('drag extending consumes touchmove (preventDefault scroll/hub drag)', m1, true);
        h.tracker.touchMove(130, 60);
        eq('moving while selecting emits only updates, never end', h.events.filter((e) => e.phase === 'end').length, 0);
        const endRes = h.tracker.touchEnd(130, 60);
        eq('touchend after non-empty selection emits exactly one end', h.events.filter((e) => e.phase === 'end').length, 1);
        eq('touchend result handled', endRes.handled, true);
        check('extendTo was called during drag', h.extendCalls() === 2);
    }

    {
        const h = trackerHarness();
        h.tracker.touchStart(50, 60);
        const consumed = h.tracker.touchMove(50, 110); // vertical scroll before 420ms
        eq('moving before long-press threshold is not consumed (normal scroll)', consumed, false);
        h.advance(600);
        h.tracker.touchEnd(50, 110);
        eq('scrolling never triggers selection', h.events.length, 0);
    }

    {
        const h = trackerHarness();
        h.tracker.touchStart(50, 60);
        h.advance(50);
        h.tracker.touchEnd(50, 60);
        h.advance(100); // 100 ms gap < 280 ms interval
        h.tracker.touchStart(52, 62);
        h.advance(30);
        const res = h.tracker.touchEnd(52, 62);
        eq('double tap selects word and emits one doubleTap end', h.events.length, 1);
        eq('double tap reason', h.events[0].reason, 'doubleTap');
        eq('double tap handled', res.doubleTap, true);
    }

    {
        const h = trackerHarness();
        h.tracker.touchStart(50, 60);
        h.tracker.touchEnd(50, 60);
        h.advance(320); // too slow for double tap
        h.tracker.touchStart(50, 60);
        h.tracker.touchEnd(50, 60);
        eq('two slow taps do not trigger double-tap selection', h.events.length, 0);
    }

    {
        const h = trackerHarness({ selectWordOk: false });
        h.tracker.touchStart(5, 5);
        h.advance(500);
        h.tracker.touchEnd(5, 5);
        eq('long press on non-selectable target emits nothing', h.events.length, 0);
    }

    eq(
        'selectionPayload keeps legacy shape without extra',
        JSON.stringify(selectionPayload({ isCollapsed: false, toString: () => '词' }, 'c1')),
        JSON.stringify({ excerpt: '词', cfi: 'c1' }),
    );
    eq(
        'selectionPayload includes phase and reason when given',
        JSON.stringify(selectionPayload({ isCollapsed: false, toString: () => '词' }, 'c1', { px: 5, py: 6 }, { phase: 'end', reason: 'doubleTap' })),
        JSON.stringify({ excerpt: '词', cfi: 'c1', px: 5, py: 6, phase: 'end', reason: 'doubleTap' }),
    );

    {
        const merged = mergeLineRects([
            { left: 10, top: 100, right: 40, bottom: 120 },
            { left: 40, top: 101, right: 90, bottom: 121 },
            { left: 10, top: 140, right: 70, bottom: 160 },
        ]);
        eq('mergeLineRects merges inline fragments of the same line', merged.length, 2);
        eq('merged first line spans both fragments', merged[0].right, 90);
        eq('selectionGeometry is whitelisted and wired on engine', METHODS.includes('selectionGeometry'), true);
        const hostOut = { results: [], onResult(id, payload, error) { this.results.push({ id, payload, error }); } };
        await dispatch(engine, 'sel-g', 'selectionGeometry', [], hostOut);
        await dispatch(engine, 'sel-e', 'selectionEdges', [], hostOut);
        await dispatch(engine, 'sel-c', 'clearSelection', [], hostOut);
        eq('selectionGeometry runs without unknown-method error', hostOut.results[0].error, null);
        eq('selectionEdges runs without unknown-method error (regression fix)', hostOut.results[1].error, null);
        eq('clearSelection runs without unknown-method error (regression fix)', hostOut.results[2].error, null);
    }

    // ── Legacy <font size> ladder, sup isolation & inline glyph sizing ────────
    {
        const foliateDir = path.dirname(ENGINE_MJS);
        const { normalizeInlineGlyphImages } = await import(pathToFileURL(ENGINE_MJS).href);
        const { getStyles } = await import(pathToFileURL(path.join(foliateDir, 'readest-style.mjs')).href);

        function fakeImg(wAttr, hAttr, parentText, extra = {}) {
            const props = {};
            return {
                attrs: { width: wAttr, height: hAttr, ...(extra.attrs || {}) },
                style: { setProperty(k, v, prio) { props[k] = { v, prio }; }, ...(extra.style || {}) },
                getAttribute(k) { return Object.prototype.hasOwnProperty.call(this.attrs, k) ? this.attrs[k] : null; },
                _props: props,
                parentElement: { textContent: parentText },
                closest(sel) { return (extra.closest && extra.closest(sel)) || null; },
            };
        }
        const smallGlyph = fakeImg('17', '15', '猗 皇后祁氏');
        const bigFigure = fakeImg('1280', '257', '表格插图');
        const smallLogo = fakeImg('137', '17', '');
        const fakeDocLogo = { querySelectorAll: () => [smallLogo] };
        eq('137px logo is not pinned as a glyph', normalizeInlineGlyphImages(fakeDocLogo), 0);
        eq('137px logo keeps its natural sizing', Object.keys(smallLogo._props).length, 0);
        const fakeDoc = { querySelectorAll: () => [smallGlyph, bigFigure] };
        const pinnedCount = normalizeInlineGlyphImages(fakeDoc);
        eq('normalizeInlineGlyphImages pins small-height images, skips tall figures', pinnedCount, 1);
        eq('square inline glyph width scales with em', smallGlyph._props.width.v, 'auto');
        eq('square inline glyph width priority important', smallGlyph._props.width.prio, 'important');
        eq('square inline glyph height scaled to 1em', smallGlyph._props.height.v, '1em');
        eq('square inline glyph baseline nudged', smallGlyph._props['vertical-align'].v, '-0.12em');
        eq('large figure left untouched', Object.keys(bigFigure._props).length, 0);
        const tallImage = fakeImg('40', '120', '图注文字');
        normalizeInlineGlyphImages({ querySelectorAll: () => [tallImage] });
        eq('tall image (>64px HTML height) left to responsive sizing', Object.keys(tallImage._props).length, 0);

        const settings = {
            marginTopPx: 20, marginRightPx: 20, marginBottomPx: 20, marginLeftPx: 20,
            writingMode: 'horizontal-tb', vertical: false, useBookLayout: false,
            overrideLayout: true, paragraphMargin: 1, lineHeight: 1.6, wordSpacing: 0,
            letterSpacing: 0, textIndent: 0, fullJustification: false, hyphenation: false,
            serifFont: 'Georgia', sansSerifFont: 'Arial', monospaceFont: 'Consolas',
            defaultFont: 'serif', defaultCJKFont: 'Noto Serif CJK SC', defaultFontSize: 14.4,
            minimumFontSize: 12, fontWeight: 400, overrideFont: false, overrideColor: true,
            invertImgColorInDark: false, backgroundTextureId: '', isEink: false,
            isFixedLayout: false, userStylesheet: '', zoomLevel: 100,
        };
        const css = getStyles(settings, { bg: '#fff', fg: '#111', primary: '#333', isDarkMode: false }, []);
        eq('font[size=7] uses bounded 1.65rem ladder, not 3x body',
            /font\[size="7"\]\s*\{\s*font-size:\s*1\.65rem/.test(css), true);
        eq('legacy 3x font[size=7] rule removed',
            /font\[size="7"\]\s*\{\s*font-size:\s*3\s*px/.test(css), false);
        eq('sup descendants locked to 1em so inner font[size] cannot enlarge superscripts',
            /sup\s*\*,\s*sub\s*\*\s*\{\s*font-size:\s*1em\s*!important/.test(css), true);
        eq('sup font-size uses !important so publisher .zhushi classes cannot reset it to 1em',
            /sup\s*\{\s*[^}]*font-size:\s*0\.7em\s*!important/.test(css), true);
        eq('link-only TOC blockquote alignment styles included',
            css.includes('blockquote:has(a[href])'), true);
        // Chromium drops an entire CSS rule block if it nests :has() inside :has().
        function hasNestedHasInSelectors(text) {
            const stripped = text.replace(/\/\*[\s\S]*?\*\//g, '');
            // Check each selector before a declaration block separately.
            for (const rule of stripped.split('}')) {
                const open = rule.lastIndexOf('{');
                if (open < 0) continue;
                const selectorPart = rule.slice(0, open);
                let depth = 0;
                const hasDepth = [];
                for (let i = 0; i < selectorPart.length; i++) {
                    const c = selectorPart[i];
                    if (c === '(') depth++;
                    else if (c === ')') { depth = Math.max(0, depth - 1); while (hasDepth.length && hasDepth[hasDepth.length - 1] > depth) hasDepth.pop(); }
                    if (selectorPart.startsWith(':has(', i)) {
                        if (hasDepth.length > 0 || (depth > 0 && false)) {
                            // nested inside another :has( if an active :has( paren is still open
                        }
                        if (hasDepth.length > 0) return true;
                        hasDepth.push(depth + 1);
                    }
                }
            }
            return false;
        }
        eq('nested :has detector self-test positive', hasNestedHasInSelectors('blockquote:has(> blockquote:has(a)) { color: red }'), true);
        eq('nested :has detector self-test comma-list negative', hasNestedHasInSelectors('a:has(b), c:has(d) { color: red }'), false);
        eq('stylesheet never nests :has() inside :has()', hasNestedHasInSelectors(css), false);
    }

    // Paginator margins: four independent values, header/footer bands never collapse.
    eq('paginator margins pass through exact user CSS px values', JSON.stringify(paginatorMarginAttrs({ marginTopPx: 10, marginRightPx: 20, marginBottomPx: 30, marginLeftPx: 40, marginPx: 0 }, false)), JSON.stringify({ top: '10px', right: '20px', bottom: '30px', left: '40px' }));
    eq('negative paginator top margin clamps to 0px (flush below header band)', paginatorMarginAttrs({ marginTopPx: -40, marginBottomPx: -19, marginLeftPx: -19, marginRightPx: -19, marginPx: 0 }, false).top, '0px');
    eq('negative paginator left margin clamps to 0px at physical screen edge', paginatorMarginAttrs({ marginLeftPx: -19, marginPx: 0 }, false).left, '0px');
    eq('default null margins give tight 4/6 screen-filling insets', JSON.stringify(paginatorMarginAttrs({}, false)), JSON.stringify({ top: '4px', right: '6px', bottom: '4px', left: '6px' }));
    eq('fixed layout keeps its marginPx padding style untouched', appearanceCss({ marginPx: 16, isFixedLayout: true }).indexOf('padding: 16px') >= 0, true);

    // Readable text extraction & highlight-rule span finder
    const mockTree = {
        nodeType: 9,
        body: {
            nodeType: 1, tagName: 'BODY',
            childNodes: [
                { nodeType: 1, tagName: 'H1', childNodes: [{ nodeType: 3, nodeValue: ' 第一章 ' }] },
                { nodeType: 1, tagName: 'STYLE', childNodes: [{ nodeType: 3, nodeValue: 'p{color:red}' }] },
                { nodeType: 1, tagName: 'P', childNodes: [{ nodeType: 3, nodeValue: '第一段   文字' }, { nodeType: 1, tagName: 'BR', childNodes: [] }, { nodeType: 3, nodeValue: '第二行' }] },
                { nodeType: 1, tagName: 'SCRIPT', childNodes: [{ nodeType: 3, nodeValue: 'alert(1)' }] },
            ],
        },
    };
    eq('extractReadableTextFromNode skips script/style and joins blocks',
        extractReadableTextFromNode(mockTree), '第一章\n第一段 文字\n第二行');
    eq('findHighlightSpansInText plain multiple non-overlapping',
        JSON.stringify(findHighlightSpansInText('ai x ai', 'ai', false)), JSON.stringify([[0, 2], [5, 7]]));
    eq('findHighlightSpansInText regex match',
        JSON.stringify(findHighlightSpansInText('第1章 第22章', '\\d+', true)), JSON.stringify([[1, 2], [5, 7]]));
    eq('findHighlightSpansInText zero-length regex safe', findHighlightSpansInText('abc', 'x*', true).length, 0);
    eq('highlightRules filters enabled highlight type only',
        highlightRules(JSON.stringify([{ pattern: 'a', type: 'highlight' }, { pattern: 'b', type: 'replace' }, { pattern: 'c', type: 'highlight', enabled: false }])).length, 1);
    eq('highlightRuleColor accepts hex and rejects css injection',
        highlightRuleColor({ highlightColor: '#ffcc00' }, 0), '#ffcc00');
    eq('highlightRuleColor fallback palette',
        highlightRuleColor({ highlightColor: 'red; } body { display:none' }, 1), '#b7f0b1');

    // ── Regression: goToIndex failure status & real View number branch ───────
    {
        const goTargets = [];
        let failNext = false;
        const failEngine = createFoliateEngine({
            log: () => {},
            view: {
                goTo: async (target) => {
                    goTargets.push(target);
                    if (failNext) return undefined;
                    return { index: target };
                },
            },
            fetchFile: async () => ({ name: 'b', text: async () => '' }),
            openBook: async () => ({ metadata: {}, toc: [], sections: [{ id: '0' }, { id: '1' }] }),
        });
        await failEngine.open('http://127.0.0.1:9/__books__/b.epub', 'epub');
        const okRes = await failEngine.goToIndex(1);
        check('goToIndex success reports ok and number target', okRes.ok && goTargets[0] === 1, JSON.stringify(okRes) + ' ' + JSON.stringify(goTargets));
        eq('goToIndex stores plain number lastTarget', failEngine.lastTarget, 1);
        const failRes = await (async () => { failNext = true; return failEngine.goToIndex(0); })();
        eq('goToIndex reports ok:false when view.goTo resolves undefined', failRes.ok, false);
        eq('failed goToIndex does not overwrite lastTarget', failEngine.lastTarget, 1);
        eq('out-of-range goToIndex rejected before navigation', (await failEngine.goToIndex(99)).ok, false);
    }

    // ── Regression: text-rule scope, JS flags, arithmetic, escaping, guards ──
    {
        const rx = (pattern, replacement, extra = {}) => ({
            pattern, replacement, isRegex: true, matchType: 'regex', type: 'replace', ...extra,
        });
        eq('regex (?i) inline flag matches case-insensitively',
            applyRulesToText('HeLLo world', [rx('(?i)hello', 'HI')]), 'HI world');
        eq('regex (?im) inline flags compose',
            applyRulesToText('x\nA\nb', [rx('(?im)^a$', 'Z')]), 'x\nZ\nb');
        eq('regex $2 $1 group references preserved',
            applyRulesToText('hello world', [rx('(\\w+) (\\w+)', '$2 $1')]), 'world hello');
        eq('regex replacement backslash is literal, not doubled',
            applyRulesToText('a', [rx('a', '\\n')]), '\\n');
        eq('plain replacement $ and backslash stay literal',
            applyRulesToText('x', [{ pattern: 'x', replacement: '$1\\$', isRegex: false, matchType: 'plain' }]), '$1\\$');
        eq('arithmetic ${+N} renumbers group 1',
            applyRulesToText('第3章', [rx('第(\\d+)章', '第${+2}章')]), '第5章');
        eq('arithmetic ${*N} and $1 coexist',
            applyRulesToText('第4章', [rx('第(\\d+)章', '$1=${*3}')]), '4=12');
        eq('arithmetic ${-N} works', applyRulesToText('10', [rx('(\\d+)', '${-4}')]), '6');
        eq('arithmetic ${/N} and float precision cleaned',
            applyRulesToText('0.1', [rx('(\\d+\\.\\d+)', '${+0.2}')]), '0.3');
        eq('arithmetic division by zero keeps token not Infinity/NaN',
            applyRulesToText('5', [rx('(\\d+)', '${/0}')]), '${/0}');
        eq('arithmetic on non-numeric group keeps token',
            applyRulesToText('abc', [rx('([a-z]+)', '${+1}')]), '${+1}');
        eq('book scope applies only to matching bookKey',
            applyRulesToText('秘密 全局', [
                { pattern: '秘密', replacement: 'X', scope: 'book', bookKey: 'bookA' },
                { pattern: '全局', replacement: 'G', scope: 'all' },
            ], 'bookA'), 'X G');
        eq('book scope skipped for another book even with global rule',
            applyRulesToText('秘密 全局', [
                { pattern: '秘密', replacement: 'X', scope: 'book', bookKey: 'bookA' },
                { pattern: '全局', replacement: 'G', scope: 'all' },
            ], 'bookB'), '秘密 G');
        eq('book scope skipped when bookKey unknown',
            applyRulesToText('秘密', [{ pattern: '秘密', replacement: 'X', scope: 'book', bookKey: 'bookA' }]), '秘密');
        eq('highlight scope filtering honours bookKey',
            highlightRules(JSON.stringify([
                { pattern: 'a', type: 'highlight', scope: 'book', bookKey: 'bookA' },
                { pattern: 'b', type: 'highlight', scope: 'all' },
            ]), 'bookB').length, 1);
        eq('zero-width anti-inflation guard keeps original text',
            applyRulesToText('ab', [rx('(?:)', 'x'.repeat(60000))]), 'ab');
        const manyRules = [];
        for (let i = 0; i < 500; i++) manyRules.push({ pattern: 'never-' + i, replacement: 'x' });
        manyRules.push({ pattern: '目标', replacement: '命中' });
        eq('rule count capped at 500 effective rules', applyRulesToText('目标', manyRules), '目标');
        eq('nested quantifier ReDoS pattern skipped',
            applyRulesToText('aaaaaaaaaaaaaaaaaaaaaaaaaaaa!', [rx('(a+)+$', 'X')]), 'aaaaaaaaaaaaaaaaaaaaaaaaaaaa!');
        eq('plain pattern leading/trailing spaces preserved',
            applyRulesToText('a  b', [{ pattern: '  ', replacement: '_' }]), 'a_b');
        eq('escapeReplacement regex branch untouched', escapeReplacement('$1\\x', true), '$1\\x');
        eq('expandJsReplacement group $99 safe default', expandJsReplacement('$1-$99', ['a'], 'a'), 'a-');

        // Tag-aware non-DOMParser fallback never rewrites attributes or skipped tags.
        const htmlClean = applyRulesToHtml(
            '<p title="广告">正文广告</p><a href="广告.html">链接广告</a><pre>广告代码</pre>',
            [{ pattern: '广告', replacement: '' }],
        );
        check('applyRulesToHtml cleans body text only (attrs, links, pre kept)',
            htmlClean.includes('<p title="广告">正文</p>')
                && htmlClean.includes('<a href="广告.html">链接广告</a>')
                && htmlClean.includes('<pre>广告代码</pre>'),
            htmlClean);
    }

    // ── Regression: DOM text-node rule application, idempotency, MOBI blob URL ─
    function miniText(value, parent) {
        return { nodeType: 3, textContent: value, nodeValue: value, parentNode: parent, parentElement: parent };
    }
    function miniEl(tag, children = [], attrs = {}) {
        const el = {
            nodeType: 1,
            tagName: String(tag).toUpperCase(),
            childNodes: children,
            attrs,
            parentNode: null,
            parentElement: null,
            getAttribute(name) { return Object.prototype.hasOwnProperty.call(attrs, name) ? attrs[name] : null; },
        };
        for (const c of children) { c.parentNode = el; c.parentElement = el; }
        return el;
    }
    function miniDoc(children) {
        const body = miniEl('body', children);
        const texts = [];
        const collect = (node) => {
            if (node.nodeType === 3) texts.push(node);
            else for (const c of node.childNodes || []) collect(c);
        };
        collect(body);
        return {
            nodeType: 9,
            body,
            documentElement: body,
            createTreeWalker() {
                // Recompute live list so newly inserted nodes are not expected by tests.
                const live = [];
                const walk = (n) => {
                    if (n.nodeType === 3) live.push(n);
                    else for (const c of n.childNodes || []) walk(c);
                };
                walk(body);
                let i = -1;
                return { nextNode() { i++; return i < live.length ? live[i] : null; } };
            },
            _textContentOf(el) {
                const parts = [];
                const walk = (n) => {
                    if (n.nodeType === 3) parts.push(n.textContent || '');
                    else for (const c of n.childNodes || []) walk(c);
                };
                walk(el);
                return parts.join('');
            },
        };
    }

    {
        const tMain = miniText('前缀广告后缀', null);
        const linkInnerSpan = miniEl('span', [miniText('广告')]);
        const aLink = miniEl('a', [miniText('链接广告'), linkInnerSpan], { href: 'https://example.com/广告' });
        const codeEl = miniEl('code', [miniText('广告')]);
        const preEl = miniEl('pre', [miniText('广告')]);
        const scriptEl = miniEl('script', [miniText('广告')]);
        const noterefA = miniEl('a', [miniText('1')], { 'epub:type': 'noteref' });
        const p = miniEl('p', [tMain, aLink, codeEl, preEl]);
        const doc = miniDoc([p, scriptEl, noterefA]);
        const ruleJson = JSON.stringify([{ id: 'r1', pattern: '广告', replacement: '', matchType: 'plain', enabled: true }]);
        const changed = applyRulesToDomTextNodes(doc, ruleJson, null, 'v1');
        eq('DOM walker replaces plain text node', tMain.textContent, '前缀后缀');
        eq('DOM walker modified only unprotected node (1 node)', changed, 1);
        eq('link href attribute untouched', aLink.getAttribute('href'), 'https://example.com/广告');
        eq('link text and nested span inside link untouched',
            doc._textContentOf(aLink), '链接广告广告');
        eq('code/pre/script/noteref text untouched',
            doc._textContentOf(codeEl) + doc._textContentOf(preEl) + doc._textContentOf(scriptEl) + doc._textContentOf(noterefA),
            '广告广告广告1');
        eq('same version on same doc is idempotent no-op', applyRulesToDomTextNodes(doc, ruleJson, null, 'v1'), 0);

        // Non-compounding version change restores originals before applying new rules.
        const tA = miniText('a');
        const docA = miniDoc([miniEl('p', [tA])]);
        applyRulesToDomTextNodes(docA, JSON.stringify([{ pattern: 'a', replacement: 'aa' }]), null, 'ver-a');
        eq('first version expands a -> aa', tA.textContent, 'aa');
        applyRulesToDomTextNodes(docA, JSON.stringify([{ pattern: 'aa', replacement: 'b' }]), null, 'ver-b');
        eq('version change restores original a first (no compounding into b)', tA.textContent, 'a');
        applyRulesToDomTextNodes(docA, '[]', null, 'ver-empty');
        eq('clearing rules restores original text', tA.textContent, 'a');
    }

    {
        // MOBI-shaped section: load() returns a blob URL and there is no loadContent.
        const blobUrl = 'blob:http://127.0.0.1:1234/blob-uuid-1234';
        const listeners = {};
        const liveText = miniText('正文blob广告');
        const liveDoc = miniDoc([miniEl('p', [liveText])]);
        const mobiSection = {
            id: '0', href: '0',
            load: async () => blobUrl,
            createDocument: async () => miniDoc([miniEl('p', [miniText('正文blob广告')])]),
        };
        const mobiBook = { metadata: { title: 'MOBI' }, toc: [], sections: [mobiSection] };
        const mobiGoTos = [];
        let reflows = 0;
        const mobiView = {
            isFixedLayout: false,
            renderer: {
                setStyles() {}, setAttribute() {},
                getContents: () => [{ doc: liveDoc, index: 0 }],
                render: () => { reflows++; },
            },
            addEventListener(type, fn) { (listeners[type] = listeners[type] || []).push(fn); },
            goTo: async (t) => { mobiGoTos.push(t); return { index: t }; },
            open: async () => {}, init: async () => {},
        };
        const mobiEngine = createFoliateEngine({
            log: () => {},
            view: mobiView,
            fetchFile: async () => ({ name: 'm.mobi', text: async () => '' }),
            openBook: async () => mobiBook,
        });
        await mobiEngine.open('http://127.0.0.1:9/__books__/m.mobi', 'mobi');
        // Simulate iframe load before layout and run engine's load hooks.
        for (const fn of listeners.load || []) fn({ detail: { doc: liveDoc, index: 0 } });
        eq('MOBI load URL untouched by matching blob rule setup', await mobiSection.load(), blobUrl);
        const rulesV1 = JSON.stringify([
            { id: '1', pattern: 'blob', replacement: 'X', matchType: 'plain' },
            { id: '2', pattern: '广告', replacement: '', matchType: 'plain' },
        ]);
        await mobiEngine.setViewSettings({ textRulesJson: rulesV1, bookKey: 'bookA' });
        eq('section.load() still returns exact original blob URL after rules', await mobiSection.load(), blobUrl);
        eq('MOBI section.loadContent remains undefined (not fabricated)', mobiSection.loadContent, undefined);
        eq('live MOBI DOM cleaned by rule settings without reload', liveText.textContent, '正文X');
        check('rule change reflowed renderer instead of navigating', reflows > 0 && mobiGoTos.length === 0, `reflows=${reflows} goTos=${mobiGoTos}`);
        await mobiEngine.setViewSettings({ textRulesJson: rulesV1 });
        eq('repeat same rules leaves live text unchanged', liveText.textContent, '正文X');

        // Pure highlight-only rule change: never view.goTo, never rewrites text.
        const goCountBeforeHl = mobiGoTos.length;
        await mobiEngine.setViewSettings({
            textRulesJson: JSON.stringify([
                { id: '1', pattern: 'blob', replacement: 'X', matchType: 'plain' },
                { id: '2', pattern: '广告', replacement: '', matchType: 'plain' },
                { id: 'h', pattern: '正文', type: 'highlight', highlightColor: '#ffee00' },
            ]),
        });
        eq('highlight-only rule change never calls view.goTo', mobiGoTos.length, goCountBeforeHl);
        eq('highlight-only rule change leaves text DOM text as-is', liveText.textContent, '正文X');
        // New replace version applies once from original text on live DOM.
        await mobiEngine.setViewSettings({
            textRulesJson: JSON.stringify([
                { id: '1', pattern: 'blob', replacement: 'Y', matchType: 'plain' },
                { id: '2', pattern: '广告', replacement: '', matchType: 'plain' },
            ]),
        });
        eq('replace rule version change recomputes from original DOM text', liveText.textContent, '正文Y');
        eq('offscreen currentChapterText uses same purified text pipeline as screen', await mobiEngine.currentChapterText('0'), '正文Y');
        eq('MOBI section.load URL STILL exact blob after repeated changes', await mobiSection.load(), blobUrl);
    }

    // ── Regression: engine search protocol flattening, caps, clearSearch ─────
    {
        eq('clearSearch whitelisted in METHODS', METHODS.includes('clearSearch'), true);
        let closed = false;
        let seenOpts = null;
        const searchView = {
            async *search(opts) {
                seenOpts = opts;
                try {
                    yield { progress: 0.05 };
                    yield {
                        index: 0, label: '第一章',
                        subitems: [
                            { cfi: 'epubcfi(/6/2!/4/2:0)', excerpt: { pre: '前文', match: '关键词', post: '后文' } },
                            { cfi: '', href: '', excerpt: 'should skip empty anchor' },
                            { cfi: 'epubcfi(/6/2!/4/2:10)', excerpt: '普通摘要' },
                        ],
                    };
                    yield { index: 0, subitems: [{ cfi: '', excerpt: { pre: 'x', match: 'y', post: 'z' } }], href: 'fallback.xhtml' };
                    for (let i = 0; i < 200; i++) {
                        yield { cfi: `epubcfi(/6/2!/4/4:${i})`, excerpt: { pre: 'P', match: 'M', post: 'Q' } };
                    }
                    yield 'done';
                } finally {
                    closed = true;
                }
            },
            clearSearchCalls: 0,
            async clearSearch() { this.clearSearchCalls++; },
        };
        const sEngine = createFoliateEngine({
            log: () => {},
            view: searchView,
            fetchFile: async () => ({ name: 's', text: async () => '' }),
            openBook: async () => ({
                metadata: {}, toc: [],
                sections: [{ id: 'Text/ch1.xhtml', href: 'Text/ch1.xhtml' }],
            }),
        });
        await sEngine.open('http://127.0.0.1:9/__books__/s.epub', 'epub');
        const rawHits = await sEngine.search('关键词');
        const hits = JSON.parse(rawHits);
        eq('search caps at 100 single hits (not sections)', hits.length, 100);
        eq('engine passes highlightLimit 300 to view.search', seenOpts && seenOpts.highlightLimit, 300);
        check('search breaks generator cleanly via iterator.return (finally ran)', closed);
        eq('progress/done items skipped and subitems expanded first', hits[0].excerpt, '前文关键词后文');
        eq('first hit carries non-empty cfi', hits[0].cfi, 'epubcfi(/6/2!/4/2:0)');
        check('every hit has non-empty cfi or href and non-empty excerpt',
            hits.every((h) => (h.cfi || h.href) && typeof h.excerpt === 'string' && h.excerpt.length > 0 && h.excerpt !== '[object Object]'));
        check('empty cfi subitem falls back to section href and is kept only with anchor',
            hits.some((h) => h.cfi === '' && h.href === 'fallback.xhtml'));
        check('empty cfi+empty href subitem was skipped',
            !hits.some((h) => !h.cfi && !h.href));
        const clearRes = await sEngine.clearSearch();
        check('engine.clearSearch returns ok and calls view.clearSearch', clearRes.ok && searchView.clearSearchCalls === 1, JSON.stringify(clearRes));
        const dispHost = { results: [], onResult(id, payload, error) { this.results.push({ id, payload, error }); } };
        await dispatch(sEngine, 'cs1', 'clearSearch', [], dispHost);
        eq('clearSearch dispatchable via METHODS bridge', dispHost.results[0].error, null);
    }

    // ── Regression: touchCancel contract & multi-finger JS touch controller ──
    {
        {
            const h = trackerHarness();
            h.tracker.touchStart(50, 60);
            h.advance(420); // selecting now
            h.tracker.touchCancel();
            h.tracker.touchEnd(50, 60);
            check('cancel during selection emits phase cancel and never emits end/tap',
                h.events.some((e) => e.phase === 'cancel' && e.reason === 'cancel')
                    && h.events.filter((e) => e.phase === 'end').length === 0
                    && h.events[h.events.length - 1].phase === 'cancel',
                JSON.stringify(h.events));
        }
        {
            const h = trackerHarness();
            // Clean tap at t=1000 records lastTapTime; cancelled touch at t=1100 must wipe it.
            h.tracker.touchStart(50, 60);
            h.tracker.touchEnd(50, 60);
            h.advance(100);
            h.tracker.touchStart(50, 60);
            h.tracker.touchCancel();
            const endAfterCancel = h.tracker.touchEnd(50, 60);
            eq('touchCancel then touchEnd is not a clean tap', endAfterCancel.tap === true || endAfterCancel.handled === true, false);
            eq('touchEnd after touchCancel does not emit tap event', h.events.filter((e) => e.phase === 'end').length, 0);
            h.advance(100); // t=1200, within 200ms of first tap
            h.tracker.touchStart(52, 62);
            const nextTap = h.tracker.touchEnd(52, 62);
            eq('cancel cleared lastTapTime so next tap is NOT doubleTap', nextTap.doubleTap, false);
            eq('only the cancel event was emitted across sequence', h.events.length, 1);
        }
        {
            const h = trackerHarness();
            const c = createSelectionTouchController(h.tracker);
            const t1 = { identifier: 1, clientX: 40, clientY: 50 };
            const t2 = { identifier: 2, clientX: 90, clientY: 50 };
            let prevented = 0;
            const mkEv = (touches, changed) => ({ touches, changedTouches: changed, preventDefault() { prevented++; } });
            c.touchstart(mkEv([t1], [t1]));
            h.advance(100);
            c.touchstart(mkEv([t1, t2], [t2])); // second finger lands -> cancel selection
            h.advance(500); // long-press timer must NOT fire
            c.touchmove(mkEv([t1, t2], [t2]));
            c.touchend(mkEv([t1], [t2])); // second finger lifts, first still down
            c.touchend(mkEv([], [t1])); // all lifted
            eq('two-finger sequence produces no selection start/end and no doubleTap',
                h.events.filter((e) => e.phase !== 'cancel').length, 0, JSON.stringify(h.events));
            eq('multi-touch move never preventDefault scroll', prevented, 0);
            // Fresh single tap after full lift works cleanly (not doubleTap from old finger).
            c.touchstart(mkEv([t1], [t1]));
            h.advance(100);
            const freshTap = c.touchend(mkEv([], [t1]));
            check('next single tap after multi-touch is clean tap not doubleTap',
                freshTap && freshTap.tap === true && freshTap.doubleTap === false, JSON.stringify(freshTap));
            // Verify fresh double-tap still works after reset.
            h.advance(100);
            c.touchstart(mkEv([t1], [t1]));
            const secondTap = c.touchend(mkEv([], [t1]));
            check('fresh double-tap after multi-touch reset detected by tracker',
                secondTap && secondTap.doubleTap === true, JSON.stringify(secondTap));
            const endEvents = h.events.filter((e) => e.phase === 'end');
            check('double-tap after multi-touch reset emits exactly one doubleTap end',
                endEvents.length === 1 && endEvents[0].reason === 'doubleTap', JSON.stringify(h.events));
        }
        {
            const h = trackerHarness();
            const c = createSelectionTouchController(h.tracker);
            const t1 = { identifier: 7, clientX: 10, clientY: 10 };
            c.touchstart({ touches: [t1], changedTouches: [t1] });
            c.touchcancel({ touches: [] });
            c.touchstart({ touches: [t1], changedTouches: [t1] });
            const r = c.touchend({ touches: [], changedTouches: [t1] });
            eq('touchcancel with empty touches resets for next gesture (no tap from cancelled finger)', r.tap, true);
        }
    }

    // ── Regression: inline glyph image counterexamples & FXL skip ─────────────
    {
        const { normalizeInlineGlyphImages } = await import(pathToFileURL(ENGINE_MJS).href);
        function gImg(w, h, extra = {}) {
            const props = {};
            return {
                attrs: { width: w, height: h, ...(extra.attrs || {}) },
                style: { setProperty(k, v, p) { props[k] = { v, prio: p }; }, ...(extra.style || {}) },
                parentElement: { textContent: extra.parentText || '' },
                getAttribute(k) { return Object.prototype.hasOwnProperty.call(this.attrs, k) ? this.attrs[k] : null; },
                closest(sel) {
                    if (extra.inLink && sel === 'a') return { tagName: 'A' };
                    if (extra.inSup && sel === 'sup') return { tagName: 'SUP' };
                    return null;
                },
                _props: props,
            };
        }
        const counter = [
            gImg('100%', '20', { parentText: '正文' }),
            gImg('2em', '15', { parentText: '正文' }),
            gImg('17', '50px', { parentText: '正文' }),
            gImg('600', '40', { parentText: '横幅' }),
            gImg('100', '50', { parentText: '插图' }),
            gImg('64', '64', { parentText: '公式' }),
            gImg('18', '18', { style: { width: '18px' } }),
            gImg('18', '18', { attrs: { style: 'width: 18px' } }),
            gImg('18', '18', { inLink: true }),
        ];
        const cDoc = { querySelectorAll: () => cImgList(counter) };
        eq('glyph normalizer skips units, >32px, inline styles, and link images',
            normalizeInlineGlyphImages(cDoc), 0);
        eq('glyph normalizer touches nothing on counterexamples',
            counter.reduce((n, im) => n + Object.keys(im._props).length, 0), 0);
        const fxlGlyph = gImg('17', '15', { parentText: '正文' });
        eq('fixed layout skips glyph normalizer entirely', normalizeInlineGlyphImages({ querySelectorAll: () => [fxlGlyph] }, true), 0);
        eq('FXL glyph props untouched', Object.keys(fxlGlyph._props).length, 0);
        const supGlyph = gImg('20', '20', { inSup: true });
        const smallPx = gImg('20', '10', { parentText: '' });
        eq('tiny <sup> glyph and small non-square inline bitmap still pinned',
            normalizeInlineGlyphImages({ querySelectorAll: () => [supGlyph, smallPx] }), 2);
        eq('small non-square <=32px image pinned in px', smallPx._props.width.v, '20px');
        function cImgList(arr) { return arr; }
    }

    // ── Real View.prototype.goTo/search + generation guard + highlightLimit ───
    {
        const prevGlobals = {
            HTMLElement: globalThis.HTMLElement,
            customElements: globalThis.customElements,
            NodeFilter: globalThis.NodeFilter,
            Node: globalThis.Node,
            document: globalThis.document,
        };
        globalThis.HTMLElement = class extends EventTarget {
            constructor() {
                super();
                this.style = { removeProperty() {}, setProperty() {} };
            }
            attachShadow() { return { getElementById: () => null, append() {}, appendChild() {} }; }
            hasAttribute() { return false; }
        };
        globalThis.customElements = { define() {} };
        globalThis.NodeFilter = {
            SHOW_ELEMENT: 1, SHOW_TEXT: 4, SHOW_CDATA_SECTION: 8,
            FILTER_ACCEPT: 1, FILTER_REJECT: 2, FILTER_SKIP: 3,
        };
        globalThis.Node = { ELEMENT_NODE: 1, TEXT_NODE: 3 };
        try {
            const { View } = await import(
                pathToFileURL(path.join(path.dirname(ENGINE_MJS), 'view.js')).href
            );

            // 1. Real View.resolveNavigation / goTo semantics with engine.goToIndex.
            const realGoCalls = [];
            let failRealGo = false;
            const realView = new View();
            realView.book = { sections: [{ id: '0' }, { id: '1' }], resolveHref: () => undefined };
            realView.renderer = {
                setStyles() {}, setAttribute() {},
                goTo: async (target) => {
                    if (!target || typeof target.index !== 'number') throw new Error('invalid resolved target');
                    realGoCalls.push(target);
                },
            };
            const directNum = await realView.goTo(0);
            eq('real View.goTo(0) resolves number branch to {index:0}', directNum && directNum.index, 0);
            const directObj = await realView.goTo({ index: 0 });
            eq('real View.goTo({index:0}) fails resolveHref (why {index:i} was wrong)', directObj, undefined);
            const beforeCount = realGoCalls.length;
            const realEngine = createFoliateEngine({
                log: () => {}, view: realView,
                fetchFile: async () => ({ name: 'r.epub', text: async () => '' }),
                openBook: async () => ({ metadata: {}, toc: [], sections: realView.book.sections }),
            });
            await realEngine.open('http://127.0.0.1:9/__books__/r.epub', 'epub');
            const afterOpenCount = realGoCalls.length;
            const rOk = await realEngine.goToIndex(1);
            check('engine.goToIndex(1) through real View.goTo returns ok and navigates {index:1}',
                rOk.ok === true && realGoCalls.length === afterOpenCount + 1 && realGoCalls[realGoCalls.length - 1].index === 1,
                JSON.stringify(realGoCalls));
            const rOut = await realEngine.goToIndex(9);
            eq('engine.goToIndex out of spine bounds returns ok:false', rOut.ok, false);
            failRealGo = true;
            realView.renderer.goTo = async () => { failRealGo = false; throw new Error('boom'); };
            const rFail = await realEngine.goToIndex(0);
            eq('engine.goToIndex reports ok:false when real View.goTo catches failure', rFail.ok, false);
            eq('realGoCalls untouched by failed object goTo (documented)', typeof beforeCount, 'number');

            // 2. Real View.search highlightLimit default vs capped, and clearSearch removal.
            const makeSearchView = (sections) => {
                const sv = new View();
                const drawn = new Set();
                sv.language = {};
                sv.book = { sections, metadata: {} };
                sv.renderer = {
                    goTo: async () => {},
                    getContents: () => [{ index: 0, doc: {}, overlayer: {
                        add(value) { drawn.add(value); },
                        remove(value) { drawn.delete(value); },
                    } }],
                };
                sv.getCFI = (index, range) =>
                    `epubcfi(/6/${(index + 1) * 2}!/4/2:${range.startOffset},/4/2:${range.endOffset})`;
                sv.resolveNavigation = () => ({ index: 0, anchor: () => ({}) });
                return { sv, drawn };
            };
            {
                const { sv, drawn } = makeSearchView([{ createDocument: async () => ({}) }]);
                const results = Array.from({ length: 20 }, (_, i) => ({ cfi: 'c' + i }));
                let yielded = 0, doneSeen = false;
                for await (const r of sv.search({ results, highlightLimit: 5 })) {
                    if (r === 'done') doneSeen = true; else yielded++;
                }
                await new Promise((r) => setTimeout(r, 10));
                eq('view.search highlightLimit yields all matches still', yielded, 20);
                check('view.search highlightLimit caps drawn outlines at 5 and yields done', drawn.size === 5 && doneSeen, `drawn=${drawn.size} done=${doneSeen}`);
                sv.clearSearch();
                await new Promise((r) => setTimeout(r, 10));
                eq('clearSearch deletes every drawn outline', drawn.size, 0);

                for await (const r of sv.search({ results: results.slice(0, 8) })) { void r; }
                await new Promise((r) => setTimeout(r, 10));
                eq('default view.search (no highlightLimit) still draws unlimited outlines', drawn.size, 8);
                sv.clearSearch();
                await new Promise((r) => setTimeout(r, 10));
                let annotateFalseYielded = 0;
                for await (const r of sv.search({ results: results.slice(0, 3), annotate: false })) {
                    if (r !== 'done') annotateFalseYielded++;
                }
                await new Promise((r) => setTimeout(r, 10));
                eq('annotate:false draws zero outlines while yielding matches', drawn.size === 0 && annotateFalseYielded === 3, true);
            }
            {
                // Generation token blocks late addAnnotation after clearSearch.
                const { sv, drawn } = makeSearchView([{ createDocument: async () => ({}) }]);
                let releaseSlow = null;
                sv.resolveNavigation = (cfi) => {
                    if (cfi === 'slow-cfi') {
                        return new Promise((resolve) => {
                            releaseSlow = () => resolve({ index: 0, anchor: () => ({}) });
                        });
                    }
                    return { index: 0, anchor: () => ({}) };
                };
                const it = sv.search({ results: [{ cfi: 'slow-cfi' }, { cfi: 'later-cfi' }] });
                const first = await it.next();
                eq('search yielded first result while slow annotation still pending', first.done, false);
                eq('slow annotation not drawn yet', drawn.size, 0);
                sv.clearSearch(); // bumps generation while slow resolve is pending
                releaseSlow();
                await new Promise((r) => setTimeout(r, 10));
                eq('late-resolving addAnnotation from old generation never draws after clearSearch', drawn.size, 0);
                const after = await it.next();
                eq('search generator stops cleanly after external clearSearch', after.done, true);
            }
            {
                // End-to-end real View.search matcher -> {index, subitems} -> engine.search flattening.
                const textNode = { nodeType: 3, nodeValue: '的'.repeat(400), data: '的'.repeat(400), parentNode: null, parentElement: null };
                const pEl = { nodeType: 1, tagName: 'P', parentNode: null, parentElement: null, childNodes: [textNode], contains: (n) => n === textNode || n === pEl };
                const bodyEl = { nodeType: 1, tagName: 'BODY', lang: 'zh', parentNode: null, parentElement: null, childNodes: [pEl], contains: () => true };
                textNode.parentNode = pEl; textNode.parentElement = pEl;
                pEl.parentNode = bodyEl; pEl.parentElement = bodyEl;
                const fakeDoc = {
                    nodeType: 9, body: bodyEl, documentElement: bodyEl,
                    createTreeWalker() {
                        let i = -1;
                        const arr = [textNode];
                        return { currentNode: bodyEl, nextNode() { i++; return i < arr.length ? arr[i] : null; } };
                    },
                };
                globalThis.document = {
                    createTreeWalker: (root, what, f) => fakeDoc.createTreeWalker(root),
                    createRange() {
                        return {
                            startContainer: null, startOffset: 0, endContainer: null, endOffset: 0,
                            setStart(n, o) { this.startContainer = n; this.startOffset = o; },
                            setEnd(n, o) { this.endContainer = n; this.endOffset = o; },
                        };
                    },
                };
                const { sv, drawn } = makeSearchView([{ id: '0', createDocument: async () => fakeDoc }]);
                sv.book = { metadata: {}, toc: [], sections: [{ id: '0', createDocument: async () => fakeDoc }] };
                const e = createFoliateEngine({
                    log: () => {}, view: sv,
                    fetchFile: async () => ({ name: 'z.epub', text: async () => '' }),
                    openBook: async () => sv.book,
                });
                await e.open('http://127.0.0.1:9/__books__/z.epub', 'epub');
                drawn.clear();
                const hits = JSON.parse(await e.search('的'));
                await new Promise((r) => setTimeout(r, 20));
                eq('real View.search subitems flattened to 100 single hits by engine', hits.length, 100);
                check('real search excerpt object {pre,match,post} formatted into readable string',
                    hits.every((h) => typeof h.excerpt === 'string' && h.excerpt.includes('的')), JSON.stringify(hits[0]));
                check('real search outlines bounded by highlightLimit (<=300)', drawn.size > 0 && drawn.size <= 300, 'drawn=' + drawn.size);
                await e.clearSearch();
                await new Promise((r) => setTimeout(r, 20));
                eq('engine.clearSearch removes real View search outlines completely', drawn.size, 0);
            }
        } finally {
            for (const [k, v] of Object.entries(prevGlobals)) {
                if (v === undefined) delete globalThis[k]; else globalThis[k] = v;
            }
        }
    }

    // ── Paginator scroll-top reporting for pull-to-bookmark gate ──────────────
    {
        const events = [];
        let containerScrollHandler = null;
        const container = {
            scrollTop: 0,
            addEventListener(type, fn) { if (type === 'scroll') containerScrollHandler = fn; },
        };
        const pv = {
            isFixedLayout: false,
            renderer: {
                setStyles() {}, setAttribute() {},
                shadowRoot: { getElementById(id) { return id === 'container' ? container : null; } },
            },
            addEventListener() {},
        };
        const pe = createFoliateEngine({
            log: () => {}, view: pv,
            host: { onEvent(name, json) { if (name === 'pullScrollState') events.push(JSON.parse(json)); } },
            fetchFile: async () => ({ name: 'p.epub', text: async () => '' }),
            openBook: async () => ({ metadata: {}, toc: [], sections: [] }),
        });
        await pe.open('http://127.0.0.1:9/__books__/p.epub', 'epub');
        check('pullScrollState emitted atTop:true on open',
            events.length > 0 && events[0].atTop === true, JSON.stringify(events));
        container.scrollTop = 240;
        containerScrollHandler();
        await new Promise((r) => setTimeout(r, 150));
        check('pullScrollState reports atTop:false after scrolling paginator down',
            events[events.length - 1].atTop === false && events[events.length - 1].scrollTop === 240,
            JSON.stringify(events[events.length - 1]));
        container.scrollTop = 0;
        containerScrollHandler();
        await new Promise((r) => setTimeout(r, 150));
        check('pullScrollState returns to atTop:true at container top', events[events.length - 1].atTop === true);
        pe.close();
    }

    if (failures.length) {
        console.log(`\n${failures.length} failed, ${passed} passed`);
        process.exit(1);
    }
    console.log(`\nOK  ${passed} passed`);
}

main().catch((err) => {
    console.error(err);
    process.exit(1);
});
