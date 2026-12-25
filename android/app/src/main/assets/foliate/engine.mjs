// engine.mjs — foliate-js host core for reflowable books.
//
// Kept as a dependency-free ES module so `scripts/test-foliate-host.js` can
// import it in Node with injected fetch/openBook stubs. The WebView bootstrap
// (`index.html`) supplies a real `foliate-view` and a fetch that hits the
// loopback LocalAssetServer.
//
// Contract (mirrored in FoliateHostBridge.kt):
//   open(url, format)     -> { title, sectionCount }
//   toc()                 -> JSON string: [{ label, href, cfi, depth }]
//   goTo(target)          -> { ok: true }
//   next()                -> { ok: true }
//   prev()                -> { ok: true }
//   search(query)         -> JSON string: [{ excerpt, href, cfi }]
//   setAppearance(opts)   -> { ok: true }
//   setViewSettings(opts) -> { ok: true }
//   selectedRange()       -> { cfi, excerpt } | null
//   reAnchorHighlights(items) -> { anchored, reanchored: [{old,cfi}], failed }
//   close()               -> void

import {
    parseRules, applyRulesToHtml, applyRulesToText, applyRulesToDomTextNodes, isRuleSkippedElement,
    findHighlightSpansInText, highlightRules, highlightRuleColor, escapeReplacement, expandJsReplacement, compilePattern,
} from './text-rules.mjs';
import { takeSafe, wordRangeOffsetsAt } from './text-boundaries.mjs';
import { decodeTextBuffer } from './text-decode.mjs';

export function selectionPayload(sel, cfi, point, extra) {
    if (!sel || sel.isCollapsed) {
        const empty = { excerpt: '', cfi: '' };
        if (extra && extra.phase) empty.phase = extra.phase;
        if (extra && extra.reason) empty.reason = extra.reason;
        return empty;
    }
    const excerpt = String(sel).trim();
    if (!excerpt) {
        const empty = { excerpt: '', cfi: '' };
        if (extra && extra.phase) empty.phase = extra.phase;
        if (extra && extra.reason) empty.reason = extra.reason;
        return empty;
    }
    const out = { excerpt, cfi: String(cfi || '') };
    // Optional anchor for the host's selection dropdown: CSS-pixel coordinates
    // in the top WebView viewport (iframe offset + touch point).
    if (point && isFinite(point.px) && isFinite(point.py)) {
        out.px = point.px;
        out.py = point.py;
    }
    if (extra && extra.phase) out.phase = extra.phase;
    if (extra && extra.reason) out.reason = extra.reason;
    return out;
}

export function selectionRangeIsUsable(range) {
    return !!range && !range.collapsed;
}

/**
 * Spine index encoded in an EPUB CFI.
 *
 * The spine itemref step is the step BEFORE the `!` indirection (`/6/<step>!...`),
 * not the first element step inside the content document after `!`.
 * Returns null for anything without an even spine step (garbage / no indir).
 */
export function spineIndexOf(cfi) {
    const s = String(cfi || '');
    const bang = s.indexOf('!');
    if (bang < 0) return null;
    const beforeBang = s.slice(0, bang);
    const m = beforeBang.match(/\/([0-9]+)(?:\[[^\]]*\])?$/);
    if (!m) return null;
    const step = Number(m[1]);
    if (!step || step % 2) return null;
    const index = Math.floor(step / 2) - 1;
    return index >= 0 ? index : null;
}

/** Smallest excerpt we trust as a unique re-anchoring needle. */
export const MIN_REANCHOR_CHARS = 4;
/** Cap the needle: an 80-char prefix is unique enough and bounds regex cost. */
export const MAX_REANCHOR_CHARS = 80;

/**
 * Locates `needle` inside a section document and returns a DOM range for it.
 *
 * Whitespace-flexible on purpose: saved excerpts carry the renderer's soft
 * newlines while the document may break lines anywhere, so the needle's
 * whitespace runs match any whitespace run (`\s+` → `\s+`).
 *
 * Works in Node: uses only TreeWalker/createRange and the literal
 * NodeFilter.SHOW_TEXT (4), no DOM globals.
 */
export function findTextRange(doc, needle) {
    const query = String(needle || '').trim();
    if (query.length < MIN_REANCHOR_CHARS || !doc) return null;
    const root = doc.body || doc.documentElement;
    if (!root || typeof doc.createTreeWalker !== 'function') return null;
    const walker = doc.createTreeWalker(root, 4 /* NodeFilter.SHOW_TEXT */);
    const nodes = [];
    let raw = '';
    for (let n = walker.nextNode(); n; n = walker.nextNode()) {
        nodes.push({ node: n, start: raw.length });
        raw += String(n.data || '');
    }
    if (!raw) return null;
    const pattern = takeSafe(query, MAX_REANCHOR_CHARS)
        .replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
        .replace(/\s+/g, '\\s*');
    const m = new RegExp(pattern).exec(raw);
    if (!m) return null;
    const at = m.index;
    const end = at + m[0].length;
    const locate = (pos) => {
        for (const entry of nodes) {
            const len = String(entry.node.data || '').length;
            if (pos < entry.start + len) return { node: entry.node, offset: pos - entry.start };
        }
        const last = nodes[nodes.length - 1];
        return { node: last.node, offset: String(last.node.data || '').length };
    };
    const from = locate(at);
    const to = locate(end);
    if (!from || !to) return null;
    const range = doc.createRange();
    try {
        range.setStart(from.node, from.offset);
        range.setEnd(to.node, to.offset);
    } catch (e) {
        return null;
    }
    return range;
}

/** Same 1/3 split as ReaderPageGestures.onTap: edges turn pages, center toggles chrome. */
export function chromeTapAction(x, width) {
    if (!(width > 0)) return 'toggle';
    const edge = width / 3;
    if (x < edge) return 'prev';
    if (x > width - edge) return 'next';
    return 'toggle';
}

function rangeAtPoint(doc, x, y) {
    const caret = doc.caretRangeFromPoint
        ? doc.caretRangeFromPoint(x, y)
        : null;
    if (!caret) return null;
    const node = caret.startContainer;
    const el = node && node.nodeType === 1 ? node : node && node.parentElement;
    const block = el && el.closest
        ? el.closest('p, li, h1, h2, h3, h4, h5, h6, div, span, td, blockquote')
        : null;
    if (block) {
        const r = doc.createRange();
        r.selectNodeContents(block);
        const text = String(r).trim();
        if (text && text.length <= 400) return r;
    }
    return caret;
}

// Long-press starts on a WORD, not the whole block. CJK ideographs segment
// one at a time (no spaces to split on), Latin/digit runs select whole words;
// the user then drags the handles to extend the range manually.
export function wordRangeAtPoint(doc, x, y) {
    const caret = doc.caretRangeFromPoint
        ? doc.caretRangeFromPoint(x, y)
        : null;
    if (!caret) return null;
    const node = caret.startContainer;
    if (!node || node.nodeType !== 3) return caret;
    const text = node.textContent || '';
    const range = wordRangeOffsetsAt(text, caret.startOffset);
    if (!range) return caret;
    const r = doc.createRange();
    r.setStart(node, range[0]);
    r.setEnd(node, range[1]);
    return r;
}

function cfiForRange(view, index, range) {
    if (!view || !range) return '';
    try {
        if (typeof view.getCFI === 'function') return String(view.getCFI(index, range) || '');
    } catch (e) { /* ignore */ }
    return (view.lastLocation && view.lastLocation.cfi) || '';
}

function emitSelection(host, payload) {
    if (!host || typeof host.onEvent !== 'function') return;
    try { host.onEvent('selection', JSON.stringify(payload)); } catch (e) { /* ignore */ }
}

export const SELECTION_LONG_PRESS_MS = 420;
export const SELECTION_MOVE_SLOP_PX = 14;
export const DOUBLE_TAP_INTERVAL_MS = 280;
export const DOUBLE_TAP_SLOP_PX = 24;

/**
 * Pure, DOM-free selection gesture state machine.
 *
 * Phases emitted to the host:
 *  - 'start'  (finger down, long-press just selected the word): show highlight
 *              and handles, keep toolbar hidden;
 *  - 'update' (drag extending while finger is still down): update selection,
 *              keep toolbar hidden, and the caller MUST preventDefault touchmove;
 *  - 'end'    (finger lifted after a non-empty selection, or double-tap word):
 *              host now shows the Reeden-style toolbar (or dictionary card when
 *              reason === 'doubleTap').
 *
 * Deliberately NOT driven by DOM `selectionchange`: programmatic range updates
 * during drag would otherwise open a modal menu mid-drag and hand the touch
 * stream to the OS / OEM share-hub ("中转站").
 */
export function createSelectionGestureTracker(deps) {
    const d = deps || {};
    const now = d.now || (() => Date.now());
    const setTimer = d.setTimer || ((fn, ms) => setTimeout(fn, ms));
    const clearTimerFn = d.clearTimer || ((id) => clearTimeout(id));
    const toPoint = d.toPoint || ((x, y) => ({ px: x, py: y }));
    const selectWord = d.selectWord || (() => false);
    const extendTo = d.extendTo || (() => true);
    const emit = d.emit || (() => {});
    const longPressMs = d.longPressMs || SELECTION_LONG_PRESS_MS;
    const movePx = d.movePx || SELECTION_MOVE_SLOP_PX;
    const doubleTapMs = d.doubleTapMs || DOUBLE_TAP_INTERVAL_MS;
    const doubleTapPx = d.doubleTapPx || DOUBLE_TAP_SLOP_PX;

    let timer = null;
    let sx = 0;
    let sy = 0;
    let moved = false;
    let selecting = false;
    let lastValid = false;
    let lastTapTime = 0;
    let lastTapX = 0;
    let lastTapY = 0;
    let gestureId = 0;

    const clearTimer = () => {
        if (timer !== null) {
            clearTimerFn(timer);
            timer = null;
        }
    };

    function touchStart(x, y) {
        clearTimer();
        gestureId++;
        sx = x;
        sy = y;
        moved = false;
        selecting = false;
        lastValid = false;
        const id = gestureId;
        timer = setTimer(() => {
            timer = null;
            if (id !== gestureId || moved) return;
            lastValid = !!selectWord(sx, sy);
            if (lastValid) {
                selecting = true;
                emit('start', toPoint(sx, sy), 'longPress');
            }
        }, longPressMs);
    }

    function touchMove(x, y) {
        const dx = x - sx;
        const dy = y - sy;
        if (selecting) {
            const ok = extendTo(x, y);
            if (ok) lastValid = true;
            emit('update', toPoint(x, y), 'extend');
            return true;
        }
        if (!moved && (dx * dx + dy * dy) > (movePx * movePx)) {
            moved = true;
            clearTimer();
            lastTapTime = 0;
        }
        return false;
    }

    function touchEnd(x, y) {
        clearTimer();
        gestureId++;
        const ex = typeof x === 'number' ? x : sx;
        const ey = typeof y === 'number' ? y : sy;
        if (selecting) {
            selecting = false;
            if (lastValid) emit('end', toPoint(ex, ey), 'longPress');
            lastTapTime = 0;
            return { handled: lastValid, doubleTap: false };
        }
        const dx = ex - sx;
        const dy = ey - sy;
        const cleanTap = !moved && (dx * dx + dy * dy) <= (movePx * movePx);
        if (!cleanTap) {
            lastTapTime = 0;
            return { handled: false, doubleTap: false };
        }
        const t = now();
        if (lastTapTime > 0 && (t - lastTapTime) <= doubleTapMs &&
            Math.abs(ex - lastTapX) <= doubleTapPx && Math.abs(ey - lastTapY) <= doubleTapPx
        ) {
            lastTapTime = 0;
            lastValid = !!selectWord(ex, ey);
            if (lastValid) {
                emit('end', toPoint(ex, ey), 'doubleTap');
                return { handled: true, doubleTap: true };
            }
            return { handled: false, doubleTap: false };
        }
        lastTapTime = t;
        lastTapX = ex;
        lastTapY = ey;
        return { handled: false, doubleTap: false, tap: true };
    }

    function touchCancel() {
        clearTimer();
        gestureId++;
        moved = true;
        selecting = false;
        lastValid = false;
        lastTapTime = 0;
        // Contract: phase === 'cancel' (never 'end'), so hosts never open a
        // selection menu on gesture cancellation.
        emit('cancel', toPoint(sx, sy), 'cancel');
    }

    return {
        touchStart,
        touchMove,
        touchEnd,
        touchCancel,
        isSelecting: () => selecting,
    };
}

/**
 * Multi-touch aware DOM touch handler driving a selection gesture tracker.
 * Pure JS (touch-event objects are plain shapes), so two-finger sequences are
 * unit-testable in Node without a browser.
 *
 * Rules:
 *  - Once a gesture becomes multi-touch, the whole sequence until the last
 *    finger lifts is ignored by the single-finger tracker (no tap / doubleTap /
 *    long-press end on partial finger lift).
 *  - `activeTouchId` pins move/end to the finger that started the gesture.
 *  - `touchcancel` cancels immediately and ignores remaining touches until all up.
 */
export function createSelectionTouchController(tracker) {
    let activeTouchId = null;
    let multiTouchGesture = false;

    const findTouch = (list, id) => {
        if (!list) return null;
        for (let i = 0; i < list.length; i++) {
            const t = list[i];
            if (id == null || t.identifier === id || t.identifier == null) return t;
        }
        return null;
    };

    function touchstart(e) {
        const touches = (e && e.touches) || [];
        if (touches.length > 1) {
            if (!multiTouchGesture) {
                multiTouchGesture = true;
                activeTouchId = null;
                tracker.touchCancel();
            }
            return;
        }
        // A finger is still down from an interrupted multi-touch gesture, or
        // this is a stray single-touch event of that sequence: ignore until up.
        if (multiTouchGesture) return;
        const t = e && e.changedTouches && e.changedTouches[0];
        if (!t) return;
        activeTouchId = t.identifier != null ? t.identifier : null;
        tracker.touchStart(t.clientX, t.clientY);
    }

    function touchmove(e) {
        if (multiTouchGesture) return;
        const t = findTouch(e && e.changedTouches, activeTouchId);
        if (!t) return;
        if (tracker.touchMove(t.clientX, t.clientY) && e && typeof e.preventDefault === 'function') {
            e.preventDefault();
        }
    }

    function touchend(e) {
        const touches = (e && e.touches) || [];
        if (multiTouchGesture) {
            if (touches.length === 0) {
                multiTouchGesture = false;
                activeTouchId = null;
            }
            return;
        }
        if (touches.length > 0) {
            // Another finger is still on screen: abandon rather than end/tap.
            multiTouchGesture = true;
            activeTouchId = null;
            tracker.touchCancel();
            return;
        }
        const t = findTouch(e && e.changedTouches, activeTouchId);
        activeTouchId = null;
        return tracker.touchEnd(t ? t.clientX : undefined, t ? t.clientY : undefined);
    }

    function touchcancel(e) {
        tracker.touchCancel();
        activeTouchId = null;
        // If the platform already delivered the final remaining touches in
        // `e.touches`, the sequence is over immediately; otherwise hold until up.
        multiTouchGesture = ((e && e.touches && e.touches.length) || 0) > 0;
    }

    return { touchstart, touchmove, touchend, touchcancel };
}

/** Merge client rects that belong to the same visual line into one rect. */
export function mergeLineRects(rects) {
    const input = (rects || []).filter((r) => r && (r.width > 0 || r.height > 0 || r.right > r.left));
    const sorted = input.slice().sort((a, b) => (a.top - b.top) || (a.left - b.left));
    const out = [];
    for (const r of sorted) {
        const last = out[out.length - 1];
        if (last) {
            const overlapY = Math.min(last.bottom, r.bottom) - Math.max(last.top, r.top);
            const minH = Math.min(last.bottom - last.top, r.bottom - r.top) || 1;
            if (overlapY >= minH * 0.5) {
                last.left = Math.min(last.left, r.left);
                last.right = Math.max(last.right, r.right);
                last.top = Math.min(last.top, r.top);
                last.bottom = Math.max(last.bottom, r.bottom);
                continue;
            }
        }
        out.push({ left: r.left, top: r.top, right: r.right, bottom: r.bottom });
    }
    return out;
}

function selectionTintCss(color) {
    const c = String(color || 'rgba(62, 124, 89, 0.28)');
    return '::selection { background-color: ' + c + ' !important; color: inherit !important; }' +
        '::-moz-selection { background-color: ' + c + ' !important; color: inherit !important; }';
}

function applySelectionTint(doc, color) {
    if (!doc || typeof doc.createElement !== 'function') return;
    let el = doc.__koodoSelTintStyle;
    if (!el || !el.parentNode) {
        const parent = doc.head || doc.documentElement;
        if (!parent) return;
        el = doc.createElement('style');
        el.setAttribute('data-koodo-selection-tint', '1');
        parent.appendChild(el);
        doc.__koodoSelTintStyle = el;
    }
    el.textContent = selectionTintCss(color);
}

function attachSelectionReporter(view, host, getSelectionTint) {
    if (!view || typeof view.addEventListener !== 'function') return;
    view.addEventListener('load', (ev) => {
        const detail = (ev && ev.detail) || {};
        const doc = detail.doc;
        if (!doc || !doc.addEventListener) return;
        const index = detail.index;
        applySelectionTint(doc, getSelectionTint && getSelectionTint());

        const fr = () => {
            const f = doc.defaultView && doc.defaultView.frameElement &&
                doc.defaultView.frameElement.getBoundingClientRect
                ? doc.defaultView.frameElement.getBoundingClientRect() : null;
            return f || { left: 0, top: 0 };
        };
        const toPoint = (x, y) => {
            const f = fr();
            return { px: x + f.left, py: y + f.top };
        };
        const currentSel = () => (doc.getSelection ? doc.getSelection() : null);

        let anchor = null; // fixed initial word range for the whole long-press drag

        const selectWord = (x, y) => {
            const r = wordRangeAtPoint(doc, x, y);
            if (!selectionRangeIsUsable(r)) return false;
            const sel = currentSel();
            if (!sel) return false;
            sel.removeAllRanges();
            sel.addRange(r);
            anchor = r.cloneRange ? r.cloneRange() : r;
            return !sel.isCollapsed && String(sel).trim().length > 0;
        };

        const extendTo = (x, y) => {
            if (!anchor) return false;
            const caret = doc.caretRangeFromPoint ? doc.caretRangeFromPoint(x, y) : null;
            const sel = currentSel();
            if (!caret || !sel) return true;
            const cmp = anchor.comparePoint(caret.startContainer, caret.startOffset);
            const r = doc.createRange();
            if (cmp < 0) {
                r.setStart(caret.startContainer, caret.startOffset);
                r.setEnd(anchor.endContainer, anchor.endOffset);
            } else if (cmp > 0) {
                r.setStart(anchor.startContainer, anchor.startOffset);
                r.setEnd(caret.startContainer, caret.startOffset);
            } else {
                // Pointer inside the initial word: keep the initial selection.
                return true;
            }
            if (!selectionRangeIsUsable(r)) return false;
            if (!String(r.toString ? r.toString() : '').trim()) return false;
            sel.removeAllRanges();
            sel.addRange(r);
            return true;
        };

        const tracker = createSelectionGestureTracker({
            toPoint,
            selectWord,
            extendTo,
            emit: (phase, point, reason) => {
                const sel = currentSel();
                const range = sel && sel.rangeCount ? sel.getRangeAt(0) : null;
                if (phase !== 'cancel' && !selectionRangeIsUsable(range)) return;
                emitSelection(
                    host,
                    selectionPayload(range ? sel : null, cfiForRange(view, index, range), point, { phase, reason }),
                );
            },
        });

        const touchController = createSelectionTouchController(tracker);

        doc.addEventListener('touchstart', (e) => touchController.touchstart(e), { passive: true });
        doc.addEventListener('touchmove', (e) => touchController.touchmove(e), { passive: false });
        doc.addEventListener('touchend', (e) => touchController.touchend(e), { passive: true });
        doc.addEventListener('touchcancel', (e) => touchController.touchcancel(e), { passive: true });

        doc.addEventListener('contextmenu', (e) => {
            try { e.preventDefault(); e.stopPropagation(); } catch (err) { /* ignore */ }
        }, false);
    });
}

export function encodePayload(result) {
    if (typeof result === 'string') return result;
    if (result === undefined) return 'null';
    return JSON.stringify(result);
}

function cssColor(value, fallback) {
    const s = String(value || '').trim();
    if (/^#([0-9a-f]{3}|[0-9a-f]{6}|[0-9a-f]{8})$/i.test(s)) return s;
    if (/^rgba?\(\s*\d{1,3}\s*,\s*\d{1,3}\s*,\s*\d{1,3}(?:\s*,\s*[0-9.]+)?\s*\)$/i.test(s)) return s;
    return fallback;
}

/**
 * Four independent paginator margin-* values in CSS px (= dp inside WebView).
 *
 * Foliate's paginator puts `#header` and `#footer` inside grid rows whose
 * heights are `var(--_margin-top)` and `var(--_margin-bottom)`. Setting them to
 * 0 collapses the header onto the first body line, so reflowable pages always
 * reserve a 48px header/footer band plus the non-negative user extra margin.
 */
export function paginatorMarginAttrs(appearance, isFixedLayout) {
    const o = appearance || {};
    const toInt = (v, fallback) => {
        const n = Number(v);
        return Number.isFinite(n) ? Math.round(n) : fallback;
    };
    if (isFixedLayout) {
        const m = Math.max(0, toInt(o.marginPx, 0));
        return { top: m + 'px', right: m + 'px', bottom: m + 'px', left: m + 'px' };
    }
    // Exact margins: the Compose reader header/footer live in their own bands
    // OUTSIDE the WebView, so paginator margin-* are pure CSS px offsets from
    // the WebView edges (0 = flush to the screen edge / header band).
    const top = Math.max(0, toInt(o.marginTopPx, 4));
    const right = Math.max(0, toInt(o.marginRightPx, 6));
    const bottom = Math.max(0, toInt(o.marginBottomPx, 4));
    const left = Math.max(0, toInt(o.marginLeftPx, 6));
    return {
        top: top + 'px',
        right: right + 'px',
        bottom: bottom + 'px',
        left: left + 'px',
    };
}

/**
 * Theme CSS injected into each chapter iframe via renderer.setStyles.
 * Book-authored colours on p/div/span otherwise beat html/body rules.
 */
export function appearanceCss(opts) {
    const o = opts || {};
    const bg = cssColor(o.bg, '#ffffff');
    const fg = cssColor(o.fg, '#111111');
    const size = Number(o.fontSize || 18);
    const family = String(o.fontFamily || '').replace(/[;"{}\\]/g, '');
    const lineHeight = Number(o.lineHeight || 1.5);
    const margin = Math.max(0, Number(o.marginPx || 0));
    // A fixed-layout book is a set of images with their own colours. The
    // theme must not tint them, so the scheme is pinned to light and the
    // page keeps the author's own background.
    const isFixedLayout = o.isFixedLayout === true;
    const scheme = isFixedLayout ? 'light' : (o.colorScheme === 'dark' ? 'dark' : 'light');
    let css = 'html { color-scheme: ' + scheme + ' !important;'
        + (isFixedLayout ? '' : ' background: ' + bg + ' !important; background-color: ' + bg + ' !important;')
        + ' }';
    // A fixed-layout book keeps its own page background and its own text
    // colours: the theme is not applied to it at all.
    // Reflowable pages are laid out by paginator's margin-* grid rows (which
    // also host #header and #footer); adding html/body padding here double-pads
    // or collapses the header row. Only fixed-layout images use body padding.
    css += isFixedLayout
        ? ('html, body { background-image: none !important; font-size: ' + size
            + 'px !important; line-height: ' + lineHeight + ' !important; padding: '
            + margin + 'px !important; -webkit-user-select: text; user-select: text; }')
        : ('html, body { background: ' + bg + ' !important; background-color: ' + bg
            + ' !important; background-image: none !important; color: ' + fg
            + ' !important; -webkit-text-fill-color: ' + fg + ' !important; font-size: '
            + size + 'px !important; line-height: ' + lineHeight + ' !important; margin: 0px !important; -webkit-user-select: text; user-select: text; }') + ' body { padding: 0px !important; margin: 0px !important; }';
    if (family) css += ' body { font-family: ' + family + ', serif !important; }';
    if (!isFixedLayout) {
        css += 'body, body *:not(img):not(image):not(svg):not(video):not(canvas):not(source) {'
            + ' color: ' + fg + ' !important; -webkit-text-fill-color: ' + fg
            + ' !important; background-color: transparent !important; }';
    }
    if (!isFixedLayout) {
        // Links must read as links: the generic rule above paints every
        // element with the text colour, so links get their own accent +
        // underline with an equal-or-higher specificity and come later.
        const linkColor = o.colorScheme === 'dark' ? '#8ab4f8' : '#1a73e8';
        css += 'body a, body a:link, body a:visited { color: ' + linkColor
            + ' !important; -webkit-text-fill-color: ' + linkColor
            + ' !important; text-decoration: underline !important; }';
    }
    if (o.invertImages) {
        css += 'img, image, video, canvas, svg { filter: invert(1) hue-rotate(180deg) !important; }';
    }
    return css;
}


/**
 * Extract readable paragraph-joined plain text from a DOM subtree (skips
 * script/style/svg). Pure object walk — unit-testable in Node without DOM.
 */
export function extractReadableTextFromNode(rootNode) {
    const skip = { SCRIPT: true, STYLE: true, NOSCRIPT: true, SVG: true, NAV: true };
    const blocks = { P: 1, DIV: 1, H1: 1, H2: 1, H3: 1, H4: 1, H5: 1, H6: 1, LI: 1, BLOCKQUOTE: 1, SECTION: 1, ARTICLE: 1, TR: 1, BR: 1, HR: 1 };
    const chunks = [];
    function walk(n) {
        if (!n) return;
        if (n.nodeType === 3) { chunks.push(n.nodeValue || ''); return; }
        const tag = String(n.tagName || '').toUpperCase();
        if (skip[tag]) return;
        if (tag === 'BR') { chunks.push('\n'); return; }
        const kids = n.childNodes || [];
        for (let i = 0; i < kids.length; i++) walk(kids[i]);
        if (blocks[tag]) chunks.push('\n');
    }
    const root = rootNode && rootNode.nodeType === 9 ? (rootNode.body || rootNode) : rootNode;
    walk(root);
    return chunks.join('')
        .split('\n')
        .map(s => s.replace(/\s+/g, ' ').trim())
        .filter(Boolean)
        .join('\n');
}

export function flattenToc(items, depth) {
    const out = [];
    const level = depth || 0;
    for (const node of items || []) {
        if (!node) continue;
        const label = String(node.label || node.title || '').trim();
        const href = String(node.href || '');
        const cfi = String(node.cfi || '');
        if (label || href) {
            out.push({ label: label || href, href, cfi, depth: level });
        }
        const kids = node.subitems || node.children || node.items;
        if (kids && kids.length) out.push.apply(out, flattenToc(kids, level + 1));
    }
    return out;
}

const HEADING = /(?:^|\n)([ \t]*(?:第[0-9零〇一二三四五六七八九十百千万两壹贰叁肆伍陆柒捌玖拾佰仟]+[章节回卷部篇]|Chapter\s+\d+)[^\n]*)/gi;

export function splitTxtChapters(text, parserRegex = '') {
    const src = String(text || '').replace(/\r\n/g, '\n');
    const matches = [];
    // D-EDIT-01: custom regex mirrors Kotlin TitleMatcher.detectTitle custom semantics —
    // partial per-line match (containsMatchIn) on non-blank lines, title = trimmed line.
    let custom = null;
    if (typeof parserRegex === 'string' && parserRegex.trim()) {
        let pat = parserRegex;
        let flags = '';
        const mFlags = /^\(\?([ims]+)\)/.exec(pat);
        if (mFlags) { flags = mFlags[1]; pat = pat.slice(mFlags[0].length); }
        try { custom = new RegExp(pat, flags); } catch (e) { custom = null; }
    }
    if (custom) {
        const lines = src.split('\n');
        let offset = 0;
        const MAX_MATCHES = 10000;
        for (const line of lines) {
            if (matches.length >= MAX_MATCHES) break;
            const lineStart = offset;
            offset += line.length + 1;
            const title = line.trim();
            if (!title) continue;
            custom.lastIndex = 0;
            if (custom.test(line)) matches.push({ index: lineStart, title });
        }
    } else {
        HEADING.lastIndex = 0;
        let m;
        while ((m = HEADING.exec(src))) {
            matches.push({ index: m.index + (m[0].startsWith('\n') ? 1 : 0), title: m[1].trim() });
        }
    }
    if (matches.length === 0) {
        const trimmed = src.trim();
        return trimmed ? [{ title: 'Text', body: trimmed }] : [];
    }
    const chapters = [];
    for (let i = 0; i < matches.length; i++) {
        const start = matches[i].index;
        const titleEnd = src.indexOf('\n', start);
        const bodyStart = titleEnd < 0 ? src.length : titleEnd + 1;
        const bodyEnd = i + 1 < matches.length ? matches[i + 1].index : src.length;
        chapters.push({
            title: matches[i].title,
            body: src.slice(bodyStart, bodyEnd).trim(),
        });
    }
    return chapters;
}

function escapeHtml(s) {
    return String(s)
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;');
}

export function mdToHtml(md) {
    const lines = String(md || '').replace(/\r\n/g, '\n').split('\n');
    const out = [];
    let para = [];
    function flush() {
        if (!para.length) return;
        const raw = para.join(' ').trim();
        para = [];
        if (!raw) return;
        const withInline = raw
            .replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>')
            .replace(/\*([^*]+)\*/g, '<em>$1</em>');
        out.push('<p>' + withInline + '</p>');
    }
    for (const line of lines) {
        const heading = /^(#{1,6})\s+(.*)$/.exec(line);
        if (heading) {
            flush();
            const level = heading[1].length;
            out.push('<h' + level + '>' + escapeHtml(heading[2].trim()) + '</h' + level + '>');
            continue;
        }
        if (!line.trim()) {
            flush();
            continue;
        }
        para.push(escapeHtml(line.trim()));
    }
    flush();
    return out.join('\n') || '<p></p>';
}

// Synthetic HTML books (TXT/MD/single-file HTML/DOCX) run on Foliate's renderer
// alongside EPUB sections. In this paginator `section.load()` MUST return a URL
// string (`iframe.src` fallback, `typeof src === 'string'` guard), while
// `section.loadContent()` supplies the HTML source for `iframe.srcdoc` (and for
// chunk splitting of very large sections), and `section.createDocument()` must
// yield a DOM with the exact same structure as the rendered document for CFI,
// search and TOC progress. Returning raw `<h1>…` markup from `load()` used to
// resolve relative to `/foliate/` into a bogus URL that hit the SPA fallback
// (React `index.html`), rendering an empty chapter and `vex is not defined`.
function wrapInnerHtmlDocument(innerHtml) {
    return '<!doctype html><html><head><meta charset="utf-8"></head><body>'
        + innerHtml + '</body></html>';
}

function createSyntheticHtmlSection(id, baseInnerHtml) {
    const baseInner = String(baseInnerHtml || '<p></p>');
    let currentInner = baseInner;
    let objectUrl = null;
    const fullHtml = () => wrapInnerHtmlDocument(currentInner);
    const revokeUrl = () => {
        if (objectUrl) {
            try { URL.revokeObjectURL(objectUrl); } catch (e) { /* ignore */ }
            objectUrl = null;
        }
    };
    const section = {
        id: String(id),
        href: String(id),
        linear: 'yes',
        size: Math.max(1, baseInner.length),
        load: async () => {
            if (!objectUrl && typeof URL !== 'undefined' && typeof URL.createObjectURL === 'function' && typeof Blob !== 'undefined') {
                objectUrl = URL.createObjectURL(new Blob([fullHtml()], { type: 'text/html;charset=utf-8' }));
            }
            return objectUrl || fullHtml();
        },
        loadContent: async () => fullHtml(),
        unload: () => { revokeUrl(); },
        _isSyntheticHtmlSection: true,
        _applyRules: (rules) => {
            currentInner = applyRulesToHtml(baseInner, rules);
            revokeUrl();
        },
        // Engine-managed rules run on the live iframe DOM before first layout so
        // every format shares one path and text is never replaced twice.
        _resetRulesForDom: () => {
            currentInner = baseInner;
            revokeUrl();
        },
    };
    if (typeof DOMParser !== 'undefined') {
        section.createDocument = async () =>
            new DOMParser().parseFromString(fullHtml(), 'text/html');
    }
    return section;
}

function resolveSyntheticHref(sections, href) {
    const raw = String(href == null ? '' : href);
    if (!raw) return null;
    if (/^\d+$/.test(raw)) {
        const n = Number(raw);
        if (n >= 0 && n < sections.length) return { index: n, anchor: () => 0 };
    }
    const [path, hash] = raw.split('#');
    const index = sections.findIndex((s) => s.id === path || s.href === path);
    if (index < 0) return null;
    const anchor = hash
        ? (doc) => (doc && typeof doc.getElementById === 'function' && doc.getElementById(hash))
            || (doc && doc.documentElement)
        : () => 0;
    return { index, anchor };
}

function syntheticTocFragment(doc, id) {
    if (!id || !doc || typeof doc.getElementById !== 'function') return null;
    return doc.getElementById(id);
}

function makeSyntheticBook(sections, toc, title, label) {
    return {
        metadata: { title: title || '' },
        rendition: {},
        toc,
        sections,
        resolveHref: (href) => resolveSyntheticHref(sections, href),
        splitTOCHref: (href) => String(href == null ? '' : href).split('#'),
        getTOCFragment: syntheticTocFragment,
        getCover: async () => null,
        _revokeOwnedUrls: () => { for (const s of sections) s.unload(); },
    };
}

function makeHtmlBook(html, title) {
    const label = title || 'Text';
    const section = createSyntheticHtmlSection('0', String(html || '<p></p>'));
    return makeSyntheticBook([section], [{ label, href: '0' }], title, label);
}

function txtToHtmlBook(text, title, parserRegex = '') {
    const chapters = splitTxtChapters(text, parserRegex);
    if (!chapters.length) {
        return makeHtmlBook('<pre>' + escapeHtml(text) + '</pre>', title);
    }
    const sections = chapters.map((c, i) => {
        const inner = '<h1>' + escapeHtml(c.title) + '</h1><p>'
            + escapeHtml(c.body).replace(/\n+/g, '</p><p>') + '</p>';
        return createSyntheticHtmlSection(String(i), inner);
    });
    const toc = chapters.map((c, i) => ({ label: c.title, href: String(i) }));
    return makeSyntheticBook(sections, toc, title || chapters[0].title, title);
}

function wireSectionRules(section) {
    if (!section) return;
    if (section._isSyntheticHtmlSection && typeof section._resetRulesForDom === 'function') {
        // Keep section source immutable; DOM text-node rules run once on load.
        section._resetRulesForDom();
        return;
    }
    // Never wrap `section.load()` (or rewrite its return value): on MOBI/FB2 it is
    // a `blob:` resource URL, and replacing regex matches inside that string
    // corrupts the URL itself. Rules run on `detail.doc` in the `load` event,
    // which fires before paginator's `beforeRender`/`render` first pagination.
    if (section._originalLoad) {
        section.load = section._originalLoad;
        try { delete section._originalLoad; } catch (e) { section._originalLoad = undefined; }
    }
}

function applyRulesToBook(book) {
    if (!book || !book.sections) return;
    for (const section of book.sections) wireSectionRules(section);
}

function attachCreateDocument(book) {
    if (typeof DOMParser === 'undefined') return book;
    for (const section of book.sections || []) {
        if (typeof section.createDocument === 'function') continue;
        const load = typeof section.loadContent === 'function' ? section.loadContent : section.load;
        if (typeof load !== 'function') continue;
        section.createDocument = async () => {
            const raw = await load.call(section);
            if (typeof raw !== 'string') return raw && raw.nodeType === 9 ? raw : null;
            const looksFullDoc = /^\s*(?:<!doctype\s+html|<html[\s>])/i.test(raw);
            return new DOMParser().parseFromString(looksFullDoc ? raw : wrapInnerHtmlDocument(raw), 'text/html');
        };
    }
    return book;
}

async function readTextFile(file) {
    // Blob.text() is hardwired to UTF-8 and corrupts GB18030/GBK/Big5 TXT into
    // U+FFFD runs. Read bytes and decode with BOM + UTF-8 + GB18030 detection.
    if (file && typeof file.arrayBuffer === 'function') {
        const buf = await file.arrayBuffer();
        return decodeTextBuffer(buf).text;
    }
    return await file.text();
}

async function defaultFetchFile(url) {
    const res = await fetch(url);
    if (!res.ok) throw new Error('fetch failed: ' + res.status);
    const blob = await res.blob();
    const name = String(url).split('?')[0].split('/').pop() || 'book';
    if (typeof File === 'function') return new File([blob], name);
    blob.name = name;
    blob.text = blob.text || (async () => new TextDecoder().decode(await blob.arrayBuffer()));
    return blob;
}

/**
 * @param {object} options
 * @param {function} [options.log]
 * @param {function} [options.fetchFile]  (url, format) -> File-like
 * @param {function} [options.openBook]   (file, format) -> foliate book (tests)
 * @param {object}   [options.view]       foliate-view element
 * @param {object}   [options.host]       optional event sink for relocate
 */
/**
 * Remove the author's own styling from a chapter document.
 *
 * A book whose own CSS is hostile — a fixed 12px size, a black page, a
 * centred column, a `!important` on everything — cannot be made readable by
 * overriding it rule by rule: every reader setting has to win a specificity
 * fight the author rigged. Stripping the author's styles is the only honest
 * answer, and the result is plain text laid out with the reader's typography.
 *
 * What is removed:
 *  - `<style>` elements,
 *  - `<link rel="stylesheet">` elements,
 *  - inline `style` attributes (they are just as author-controlled).
 *
 * What is kept: the document structure (headings, paragraphs, images, links),
 * because the reader's typography needs something to apply to.
 *
 * @param {Document} doc the chapter document.
 */
export function stripAuthorStyles(doc) {
    if (!doc || !doc.querySelectorAll) return;
    for (const el of doc.querySelectorAll('style')) el.remove();
    for (const el of doc.querySelectorAll('link[rel~="stylesheet"], link[rel="stylesheet"]')) {
        el.remove();
    }
    for (const el of doc.querySelectorAll('[style]')) el.removeAttribute('style');
}

/**
 * Pin small explicit-dimension inline glyph images to their HTML width/height.
 *
 * Kindle/MOBI conversions (Epubor etc.) rasterise missing CJK glyphs into
 * 160px-tall bitmaps and place them inline with `<img width="17" height="15">`.
 * In column paginated iframes those presentational width hints intermittently
 * fail to apply before first paint and the image renders at its natural 165x152
 * size — a giant glyph picture breaking the line. Pinning inline `!important`
 * width/height in px before pagination makes every layout and clone honour the
 * author's intended glyph box. Larger figures (tables, illustrations) keep their
 * own responsive sizing and are never touched.
 */
/**
 * Apply highlight rules via CSS Custom Highlight API (Range registry).
 * Wraps NO DOM text nodes — epubcfi text-node indices and offsets stay intact.
 * Returns number of ranges registered (0 when unsupported or no rules).
 */
export function applyRuleHighlights(doc, rulesJson, bookKey) {
    if (!doc || !doc.body || !doc.defaultView) return 0;
    const win = doc.defaultView;
    const cssObj = win.CSS;
    const registry = cssObj && cssObj.highlights;
    // Remove stale style tag & old range registrations from previous runs.
    const oldStyle = doc.getElementById ? doc.getElementById('koodo-rule-hl-style') : null;
    if (oldStyle && oldStyle.parentNode) oldStyle.parentNode.removeChild(oldStyle);
    if (!registry) return 0;
    try {
        for (const key of Array.from(registry.keys())) {
            if (String(key).indexOf('koodo-rule-hl-') === 0) registry.delete(key);
        }
    } catch (e) { /* ignore */ }

    const rules = highlightRules(rulesJson, bookKey);
    if (!rules.length) return 0;

    let totalRanges = 0;
    const cssChunks = [];
    for (let i = 0; i < rules.length; i++) {
        const rule = rules[i];
        const pattern = String(rule.pattern || '');
        const isRegex = rule.matchType === 'regex' || (rule.matchType !== 'plain' && !!rule.isRegex);
        const ranges = [];
        try {
            const walker = doc.createTreeWalker(doc.body, 4);
            let node;
            while ((node = walker.nextNode()) !== null) {
                const parent = node.parentElement
                    || (node.parentNode && node.parentNode.nodeType === 1 ? node.parentNode : null);
                if (isRuleSkippedElement(parent)) continue;
                const text = node.nodeValue || node.textContent || '';
                const spans = findHighlightSpansInText(text, pattern, isRegex);
                for (const [start, end] of spans) {
                    try {
                        const r = doc.createRange();
                        r.setStart(node, start);
                        r.setEnd(node, end);
                        ranges.push(r);
                    } catch (err) { /* skip bad span */ }
                }
            }
        } catch (e) { continue; }
        if (!ranges.length) continue;
        const key = 'koodo-rule-hl-' + i;
        const color = highlightRuleColor(rule, i);
        try {
            const HL = win.Highlight || (typeof Highlight !== 'undefined' ? Highlight : null);
            if (HL) registry.set(key, new HL(...ranges));
            cssChunks.push('::highlight(' + key + ') { background-color: ' + color + '; }');
            totalRanges += ranges.length;
        } catch (e) { /* skip rule on failure */ }
    }

    if (cssChunks.length && doc.head) {
        const style = doc.createElement('style');
        style.id = 'koodo-rule-hl-style';
        style.textContent = cssChunks.join('\n');
        doc.head.appendChild(style);
    }
    return totalRanges;
}

/**
 * Pin tiny unit-less inline glyph bitmaps (width & height <= 32) to their HTML
 * pixel box (or 1em when clearly an inline character glyph). Conservative by
 * design: never runs on fixed-layout pages, never touches `<a>` images, images
 * with inline width/height styles, unit values (`%`, `em`, `px`), or ordinary
 * illustrations/logos larger than 32px.
 */
export function normalizeInlineGlyphImages(doc, isFixedLayout = false) {
    if (isFixedLayout === true) return 0;
    if (!doc || typeof doc.querySelectorAll !== 'function') return 0;
    const images = doc.querySelectorAll('img[width][height]') || [];
    let pinned = 0;
    for (const img of Array.from(images)) {
        if (!img || typeof img.getAttribute !== 'function' || !img.style || typeof img.style.setProperty !== 'function') continue;
        if (img.style.width || img.style.height) continue;
        const styleAttr = img.getAttribute('style');
        if (styleAttr && /(?:^|;)\s*(?:width|height)\s*:/i.test(String(styleAttr))) continue;
        if (typeof img.closest === 'function' && img.closest('a')) continue;
        const wStr = String(img.getAttribute('width') == null ? '' : img.getAttribute('width')).trim();
        const hStr = String(img.getAttribute('height') == null ? '' : img.getAttribute('height')).trim();
        if (!/^\d+(?:\.\d+)?$/.test(wStr) || !/^\d+(?:\.\d+)?$/.test(hStr)) continue;
        const w = Number(wStr);
        const h = Number(hStr);
        if (!Number.isFinite(w) || !Number.isFinite(h) || w <= 0 || h <= 0 || w > 32 || h > 32) continue;
        const inSup = typeof img.closest === 'function' && !!img.closest('sup');
        const parentText = img.parentElement && typeof img.parentElement.textContent === 'string'
            ? img.parentElement.textContent.trim() : '';
        const roughlySquare = Math.abs(w / h - 1) < 0.45;
        if (inSup || (roughlySquare && parentText.length > 0)) {
            // Inline CJK character-substitution bitmap: match surrounding text em-size
            // and sit on the baseline like a real ideograph instead of a tiny dropped stamp.
            img.style.setProperty('width', 'auto', 'important');
            img.style.setProperty('height', '1em', 'important');
            img.style.setProperty('vertical-align', '-0.12em', 'important');
            img.style.setProperty('max-width', 'none', 'important');
        } else {
            img.style.setProperty('width', `${Math.round(w * 100) / 100}px`, 'important');
            img.style.setProperty('height', `${Math.round(h * 100) / 100}px`, 'important');
        }
        pinned++;
    }
    return pinned;
}

function transformRulesSignature(rulesJson, bookKey) {
    const list = parseRules(rulesJson)
        .filter((r) => r && r.enabled !== false && r.type !== 'highlight')
        .filter((r) => r.scope !== 'book' || (bookKey != null && r.bookKey != null && String(r.bookKey) === String(bookKey)))
        .slice(0, 500)
        .map((r) => [
            String(r.pattern == null ? '' : r.pattern),
            String(r.replacement == null ? '' : r.replacement),
            String(r.type || 'replace'),
            r.matchType === 'regex' || (r.matchType !== 'plain' && !!r.isRegex),
        ]);
    return JSON.stringify(list);
}

export function createFoliateEngine(options) {
    const log = (options && options.log) || function () {};
    const fetchFile = (options && options.fetchFile) || defaultFetchFile;
    const openBook = options && options.openBook;
    const view = options && options.view;
    /**
     * Whether the author's CSS is stripped from every chapter.
     *
     * Off by default: most books are better with their own design.
     */
    let disableAuthorCss = false;
    const host = options && options.host;

    let book = null;
    let lastTarget = null;
    let appearance = {
        bg: '#ffffff',
        fg: '#111111',
        fontSize: 18,
        fontFamily: '',
        lineHeight: 1.5,
        marginPx: 0,
        invertImages: false,
        colorScheme: 'light',
    };
    let flow = 'scrolled';
    let maxColumnCount = 1;
    let textRulesJson = '';
    let lastAppliedTextRulesJson;
    let currentBookKey = options && options.bookKey != null ? String(options.bookKey) : null;
    let lastRulesBookKey = currentBookKey;
    let textDomRulesVersion = transformRulesSignature(textRulesJson, currentBookKey);
    let lastRelocateCfi = '';
    let viewHooksBound = false;
    let pullScrollContainer = null;
    let lastPullAtTop = null;
    let lastPullEmitTime = 0;
    let pullScrollThrottleTimer = null;
    let lastRendererCss = '';
    let selectionTint = 'rgba(62, 124, 89, 0.28)';
    let rareFontCss = '';
    let rareFontFamilies = [];
    let lastViewSettingsInput = null;
    let rareReportTimer = null;
    let lastRareReportSignature = '';
    attachSelectionReporter(view, host, () => selectionTint);

    function requireBook() {
        if (!book) throw new Error('document not open');
        return book;
    }

    function reportRareGlyphsInDoc(doc) {
        if (!host || typeof host.onEvent !== 'function') return;
        if (!doc || !doc.body || !doc.body.textContent) return;
        const set = new Set();
        for (const ch of String(doc.body.textContent)) {
            const cp = ch.codePointAt(0);
            if ((cp >= 0x3400 && cp <= 0x9fff) || (cp >= 0xf900 && cp <= 0xfaff)
                || (cp >= 0x20000 && cp <= 0x3347f) || (cp >= 0x2f800 && cp <= 0x2fa1f)) {
                set.add(cp);
                if (set.size >= 6000) break;
            }
        }
        const sorted = Array.from(set).sort((a, b) => a - b);
        const sig = sorted.join(',');
        if (sig === lastRareReportSignature) return;
        lastRareReportSignature = sig;
        if (rareReportTimer) clearTimeout(rareReportTimer);
        rareReportTimer = setTimeout(() => {
            rareReportTimer = null;
            try { host.onEvent('rareGlyphs', JSON.stringify({ codePoints: sorted })); } catch (e) { /* ignore */ }
        }, 350);
    }

    function getPaginatorContainer() {
        const r = view && view.renderer;
        const root = r && r.shadowRoot;
        if (!root || typeof root.getElementById !== 'function') return null;
        return root.getElementById('container');
    }

    function emitPullScrollState(force) {
        if (!host || typeof host.onEvent !== 'function') return;
        const container = getPaginatorContainer();
        if (container && container !== pullScrollContainer
            && typeof container.addEventListener === 'function') {
            pullScrollContainer = container;
            container.addEventListener('scroll', () => emitPullScrollState(false), { passive: true });
        }
        const r = view && view.renderer;
        const scrollTop = container && typeof container.scrollTop === 'number' ? container.scrollTop : 0;
        const atTop = container
            ? scrollTop <= 2
            : (r && typeof r.atStart === 'boolean' ? r.atStart : true);
        const nowMs = Date.now();
        if (!force && atTop === lastPullAtTop && nowMs - lastPullEmitTime < 100) {
            if (!pullScrollThrottleTimer) {
                pullScrollThrottleTimer = setTimeout(() => {
                    pullScrollThrottleTimer = null;
                    emitPullScrollState(true);
                }, 100);
            }
            return;
        }
        lastPullAtTop = atTop;
        lastPullEmitTime = nowMs;
        try { host.onEvent('pullScrollState', JSON.stringify({ atTop, scrollTop })); } catch (e) {}
    }

    function bindViewHooks() {
        if (viewHooksBound || !view || typeof view.addEventListener !== 'function') return;
        viewHooksBound = true;
        // Runs inside paginator `afterLoad` before `beforeRender`/`render`, so
        // DOM text rules are applied before the very first pagination measure.
        view.addEventListener('load', (ev) => {
            const detail = (ev && ev.detail) || {};
            if (!detail.doc) return;
            if (disableAuthorCss) stripAuthorStyles(detail.doc);
            normalizeInlineGlyphImages(detail.doc, view.isFixedLayout === true);
            applyRulesToDomTextNodes(detail.doc, textRulesJson, currentBookKey, textDomRulesVersion);
            applyRuleHighlights(detail.doc, textRulesJson, currentBookKey);
            reportRareGlyphsInDoc(detail.doc);
            if (lastFtApplication && Number(detail.index) === Number(lastFtApplication.spineIndex)) {
                applyFtToDoc(detail.doc, lastFtApplication.pairs, lastFtApplication.mode);
                setTimeout(() => { requestRendererReflow(); }, 60);
            }
            emitPullScrollState(true);
        });
        view.addEventListener('relocate', (ev) => {
            const detail = (ev && ev.detail) || {};
            if (detail.cfi) lastRelocateCfi = String(detail.cfi);
            const payload = {
                cfi: detail.cfi || '',
                fraction: typeof detail.fraction === 'number' ? detail.fraction : 0,
                label: (detail.tocItem && detail.tocItem.label) || '',
                pageLabel: (detail.pageItem && detail.pageItem.label) || '',
                locCurrent: detail.location && typeof detail.location.current === 'number' ? detail.location.current : -1,
                locTotal: detail.location && typeof detail.location.total === 'number' ? detail.location.total : 0,
                secPage: (flow === 'paginated' && view.renderer && typeof view.renderer.page === 'number')
                    ? view.renderer.page + 1 : 0,
                secPages: (flow === 'paginated' && view.renderer && typeof view.renderer.pages === 'number')
                    ? view.renderer.pages : 0,
            };
            try { host && host.onEvent('relocate', JSON.stringify(payload)); } catch (e) {}
            emitPullScrollState(false);
        });
    }

    async function open(url, format, txtChapterRegex) {
        if (!url) throw new Error('open() requires the book URL');
        const fmt = String(format || '').toLowerCase();
        if (book) close();
        lastRelocateCfi = '';
        lastRareReportSignature = '';
        lastPullAtTop = null;
        pullScrollContainer = null;
        bindViewHooks();
        const file = await fetchFile(url, fmt);
        if (fmt === 'txt') {
            const text = await readTextFile(file);
            try {
                book = txtToHtmlBook(text, file.name || 'Text', typeof txtChapterRegex === 'string' ? txtChapterRegex : '');
            } catch (e) {
                log('warn', 'txt convert failed, wrapping as pre: ' + e);
                book = makeHtmlBook('<pre>' + escapeHtml(text) + '</pre>', file.name || 'Text');
            }
            book = attachCreateDocument(book);
            if (view && typeof view.open === 'function') await view.open(book);
        } else if (fmt === 'md') {
            const html = mdToHtml(await readTextFile(file));
            book = attachCreateDocument(makeHtmlBook(html, file.name || 'Markdown'));
            if (view && typeof view.open === 'function') await view.open(book);
        } else if (fmt === 'html' || fmt === 'htm' || fmt === 'xhtml' || fmt === 'xml'
            || fmt === 'mhtml' || fmt === 'mht' || fmt === 'docx') {
            // DOCX is converted to HTML by Kotlin before publish.
            book = attachCreateDocument(makeHtmlBook(await readTextFile(file), file.name || 'HTML'));
            if (view && typeof view.open === 'function') await view.open(book);
        } else if (openBook) {
            book = await openBook(file, fmt);
        } else if (view && typeof view.open === 'function') {
            await view.open(file);
            book = view.book;
        } else {
            throw new Error('no opener for format ' + fmt);
        }
        if (!book) throw new Error('open() produced no book');
        applyRulesToBook(book);
        lastAppliedTextRulesJson = textRulesJson;
        lastRulesBookKey = currentBookKey;
        textDomRulesVersion = transformRulesSignature(textRulesJson, currentBookKey);
        if (view && view.renderer && typeof view.renderer.setStyles === 'function') {
            // `view.isFixedLayout` is known by now: `view.open(book)` ran above.
            // The full stylesheet is rebuilt (not just the appearance CSS) so a
            // fixed-layout book keeps the theme off its pages, whatever order
            // the settings and the book were opened in.
            try {
                const mod = await import('./readest-style.mjs');
                const themeCodeNow = {
                    bg: appearance.bg,
                    fg: appearance.fg,
                    primary: appearance.fg,
                    isDarkMode: !!appearance.isDarkMode,
                };
                const viewSettingsNow = {
                    marginTopPx: appearance.marginPx || 0,
                    marginRightPx: appearance.marginPx || 0,
                    marginBottomPx: appearance.marginPx || 0,
                    marginLeftPx: appearance.marginPx || 0,
                    writingMode: 'auto',
                    vertical: false,
                    useBookLayout: false,
                    overrideLayout: true,
                    paragraphMargin: 1,
                    lineHeight: Number(appearance.lineHeight || 1.5),
                    wordSpacing: 0,
                    letterSpacing: 0,
                    textIndent: 0,
                    fullJustification: false,
                    hyphenation: false,
                    serifFont: 'Georgia',
                    sansSerifFont: 'Arial',
                    monospaceFont: 'Consolas',
                    defaultFont: appearance.defaultFont || 'serif',
                    defaultCJKFont: 'Noto Serif CJK SC',
                    fontFallbackFamilies: Array.from(new Set([].concat(Array.isArray(appearance.fontFallbackFamilies) ? appearance.fontFallbackFamilies : [], rareFontFamilies))),
                    defaultFontSize: Number(appearance.defaultFontSize || 13.6),
                    minimumFontSize: 12,
                    fontWeight: 400,
                    overrideFont: false,
                    overrideColor: appearance.overrideColor !== false,
                    invertImgColorInDark: false,
                    backgroundTextureId: '',
                    isEink: false,
                    isFixedLayout: !!view.isFixedLayout,
                    userStylesheet: rareFontCss || '',
                    zoomLevel: 100,
                    scrolled: flow === 'scrolled',
                    maxColumnCount,
                    gapPercent: 5,
                    showHeader: false,
                    showFooter: false,
                };
                const cssNow = mod.getStyles(viewSettingsNow, themeCodeNow);
                lastRendererCss = cssNow;
                view.renderer.setStyles(cssNow);
            } catch (e) {
                // The module is unavailable: the appearance CSS still honours
                // the fixed-layout flag.
                view.renderer.setStyles(appearanceCss({
                    ...appearance,
                    isFixedLayout: !!view.isFixedLayout,
                }));
            }
        }
        // Load the first page. `View.open()` only mounts the renderer; it does
        // NOT navigate, so without this the book stays on an empty first page
        // until the reader scrolls. `View.init()` is the upstream entry point
        // for exactly this: it resolves a saved location when there is one and
        // otherwise walks to the first section that carries text.
        //
        // The Kotlin side navigates itself when it has a resume CFI (see
        // NativeEpubScreen), so this only covers the "no saved position" case;
        // a later `goTo` overrides it.
        if (view && typeof view.init === 'function') {
            try {
                await view.init({ lastLocation: null, showTextStart: true })
            } catch (e) {
                log('warn', 'initial navigation failed: ' + e)
            }
        }
        emitPullScrollState(true);
        return {
            title: (book.metadata && book.metadata.title) || '',
            sectionCount: (book.sections && book.sections.length) || 0,
        };
    }

    /**
     * The flow the renderer is actually in.
     *
     * The reader's setting reaches the engine as a payload field, and the
     * engine applies it as the renderer's `flow` attribute. This reports what
     * the engine ended up with, which is the only way to tell "the setting did
     * not arrive" from "the setting arrived but was ignored".
     */
    function rendererFlow() {
        if (!view || !view.renderer) return '';
        const flow = view.renderer.getAttribute('flow') || '';
        const scrolled = typeof view.renderer.scrolled === 'boolean'
            ? view.renderer.scrolled
            : false;
        return JSON.stringify({ flow, scrolled, renderer: view.renderer.tagName || '' });
    }

    function toc() {
        const b = requireBook();
        return JSON.stringify(flattenToc(b.toc || []));
    }

    async function goTo(target) {
        requireBook();
        lastTarget = target;
        if (view && typeof view.goTo === 'function') {
            await view.goTo(target);
        }
        return { ok: true };
    }

    // Navigate by spine index. `view.resolveNavigation` handles a NUMBER via
    // `{ index: target }`; passing an object `{ index: i }` falls through to
    // CFI/href resolution and resolves to nothing.
    async function goToIndex(index) {
        requireBook();
        const i = Number(index);
        if (!Number.isInteger(i) || i < 0) return { ok: false };
        const sections = (book && book.sections) || [];
        if (sections.length > 0 && i >= sections.length) return { ok: false };
        if (!view || typeof view.goTo !== 'function') return { ok: false };
        try {
            // View.goTo returns the resolved `{ index, ... }` object on success,
            // and `undefined` when resolution/navigation failed.
            const resolved = await view.goTo(i);
            if (!resolved) return { ok: false };
            lastTarget = i;
            return { ok: true };
        } catch (e) {
            log('warn', 'goToIndex failed: ' + e);
            return { ok: false };
        }
    }

    // Whether the reader shows content. A navigation that resolved to an
    // out-of-range index is swallowed by the paginator, leaving the page
    // empty — this tells the host that the reader is showing nothing.
    function hasContent() {
        if (!view || !view.renderer) return false
        // `primaryIndex` is the spine index of the view the reader is on; it
        // stays -1 until a section has actually been loaded.
        const index = view.renderer.primaryIndex
        if (typeof index === 'number') return index >= 0
        return false
    }

    async function next() {
        if (view && typeof view.next === 'function') await view.next();
        return { ok: true };
    }

    async function prev() {
        if (view && typeof view.prev === 'function') await view.prev();
        return { ok: true };
    }

    function formatSearchExcerpt(excerpt, fallback) {
        let text = '';
        if (typeof excerpt === 'string') {
            text = excerpt;
        } else if (excerpt && typeof excerpt === 'object') {
            if ('pre' in excerpt || 'match' in excerpt || 'post' in excerpt) {
                text = `${excerpt.pre || ''}${excerpt.match || ''}${excerpt.post || ''}`;
            } else if (typeof excerpt.text === 'string') {
                text = excerpt.text;
            } else if (typeof excerpt.excerpt === 'string') {
                text = excerpt.excerpt;
            }
        }
        const clean = String(text || '').replace(/\s+/g, ' ').trim();
        return clean || String(fallback || '');
    }

    function sectionHrefForIndex(b, index) {
        const sections = (b && b.sections) || [];
        const idx = Number(index);
        if (!Number.isInteger(idx) || idx < 0 || idx >= sections.length) return '';
        const s = sections[idx] || {};
        return String(s.href || s.id || '');
    }

    async function search(query) {
        const b = requireBook();
        const needle = String(query == null ? '' : query).trim();
        if (!needle) return '[]';
        if (view && typeof view.search === 'function') {
            const hits = [];
            // Cap drawn outlines inside view.search as well as returned hits:
            // searching a common character like "的" must never paint thousands.
            const iterable = view.search({ query: needle, highlightLimit: 300 });
            const iterator = iterable[Symbol.asyncIterator]();
            const pushHit = (raw, fallbackHref) => {
                if (hits.length >= 100 || !raw || typeof raw !== 'object') return false;
                const cfi = String(raw.cfi || (Array.isArray(raw.cfis) && raw.cfis.length ? raw.cfis[0] : '') || '');
                const href = String(raw.href || fallbackHref || '');
                if (!cfi && !href) return false; // never emit an un-jumpable hit
                hits.push({
                    excerpt: formatSearchExcerpt(raw.excerpt != null ? raw.excerpt : raw.text, href || cfi),
                    href,
                    cfi,
                });
                return hits.length >= 100;
            };
            try {
                while (hits.length < 100) {
                    const step = await iterator.next();
                    if (step.done || step.value === 'done') break;
                    const item = step.value;
                    if (!item || typeof item !== 'object' || item.progress != null) continue;
                    const fallbackHref = item.href || sectionHrefForIndex(b, item.index);
                    if (Array.isArray(item.subitems)) {
                        for (const sub of item.subitems) {
                            if (pushHit(sub, fallbackHref)) break;
                        }
                    } else {
                        pushHit(item, fallbackHref);
                    }
                }
            } catch (e) {
                log('warn', 'view.search failed: ' + e);
            } finally {
                // Explicitly close the async generator so `for await` cleanup in
                // view.search runs and no further highlights are drawn.
                if (typeof iterator.return === 'function') {
                    try { await iterator.return(); } catch (e) { /* ignore */ }
                }
            }
            if (hits.length) return JSON.stringify(hits);
        }
        const hits = [];
        const items = flattenToc(b.toc || []);
        for (const item of items) {
            if (hits.length >= 100) break;
            if (item.label.toLowerCase().indexOf(needle.toLowerCase()) >= 0) {
                hits.push({ excerpt: item.label, href: item.href, cfi: item.cfi });
            }
        }
        return JSON.stringify(hits);
    }

    async function clearSearch() {
        try {
            if (view && typeof view.clearSearch === 'function') await view.clearSearch();
        } catch (e) { /* best-effort */ }
        return { ok: true };
    }

    /**
     * Build the stylesheet for the current settings.
     *
     * The fixed-layout flag is read from the view, so this must be called
     * *after* the book is open — otherwise a comic would be styled as if it
     * were a text book and its pages would be tinted by the theme.
     */
    async function buildStyles(viewSettings, themeCode, userSheet) {
        // The view knows the layout only once the book is open.
        viewSettings.isFixedLayout = !!(view && view.isFixedLayout);
        try {
            const mod = await import('./readest-style.mjs');
            // `getStyles` appends `viewSettings.userStylesheet` as the LAST
            // segment of its own template, so it is not appended again here:
            // doing so duplicated every user rule (and made the second copy
            // win, so the first was dead weight).
            return mod.getStyles(viewSettings, themeCode);
        } catch (e) {
            // The style module is unavailable: the appearance CSS still
            // honours the fixed-layout flag, and the user's sheet has to be
            // appended by hand because `appearanceCss` does not take one.
            let css = appearanceCss({ ...appearance, isFixedLayout: viewSettings.isFixedLayout });
            if (userSheet) css += '\n' + userSheet;
            return css;
        }
    }

    /**
     * Turn the author's CSS off (or on) for every chapter.
     *
     * Chapters already loaded are stripped immediately; the ones loaded later
     * are stripped as they arrive.
     */
    function setDisableAuthorCss(enabled) {
        disableAuthorCss = !!enabled;
        if (!disableAuthorCss || !view || !view.renderer) return;
        const contents = typeof view.renderer.getContents === 'function'
            ? view.renderer.getContents()
            : [];
        for (const item of contents) {
            if (item && item.doc) stripAuthorStyles(item.doc);
        }
    }

    async function setViewSettings(opts) {
        opts = opts || {};
        appearance = Object.assign({}, appearance, opts);
        if (opts.bookKey !== undefined) {
            currentBookKey = opts.bookKey == null ? null : String(opts.bookKey);
        }
        if (opts.__koodoRareFontRefresh !== true) lastViewSettingsInput = Object.assign({}, opts);
        if (typeof opts.selectionColor === 'string' && opts.selectionColor) {
            selectionTint = opts.selectionColor;
            const loaded = view && view.renderer && typeof view.renderer.getContents === 'function'
                ? view.renderer.getContents() : [];
            for (const item of loaded) {
                if (item && item.doc) applySelectionTint(item.doc, selectionTint);
            }
        }
        flow = opts.scrolled === false ? 'paginated' : 'scrolled';
        maxColumnCount = Math.max(1, Number(opts.maxColumnCount || 1));
        if (typeof opts.textRulesJson === 'string' || opts.bookKey !== undefined) {
            const nextJson = typeof opts.textRulesJson === 'string' ? opts.textRulesJson : textRulesJson;
            const nextDomVersion = transformRulesSignature(nextJson, currentBookKey);
            const rulesChanged = nextJson !== lastAppliedTextRulesJson || currentBookKey !== lastRulesBookKey;
            if (rulesChanged) {
                textRulesJson = nextJson;
                textDomRulesVersion = nextDomVersion;
                if (book) applyRulesToBook(book);
                lastAppliedTextRulesJson = textRulesJson;
                lastRulesBookKey = currentBookKey;
                try {
                    const loadedDocs = view && view.renderer && typeof view.renderer.getContents === 'function'
                        ? view.renderer.getContents() : [];
                    const domRulesChanged = loadedDocs.some((item) =>
                        item && item.doc && item.doc.__koodoTextRulesVersion !== textDomRulesVersion);
                    for (const item of loadedDocs) {
                        if (!item || !item.doc) continue;
                        // Recompute from each text node's recorded original text
                        // on the live DOM — never navigate back to a stale target.
                        applyRulesToDomTextNodes(item.doc, textRulesJson, currentBookKey, textDomRulesVersion);
                        applyRuleHighlights(item.doc, textRulesJson, currentBookKey);
                        if (lastFtApplication && Number(item.index) === Number(lastFtApplication.spineIndex)) {
                            applyFtToDoc(item.doc, lastFtApplication.pairs, lastFtApplication.mode);
                        }
                    }
                    if (domRulesChanged) {
                        requestRendererReflow();
                        setTimeout(() => { requestRendererReflow(); }, 60);
                    }
                } catch (e) { /* best-effort */ }
            }
        }
        const userSheet = String((opts && opts.userStylesheet) || '');
        // The author's own styling is stripped when the reader asked for plain
        // text. The chapters already loaded are stripped immediately; the ones
        // loaded later are stripped as they arrive.
        setDisableAuthorCss(!!(opts && opts.disableAuthorCss));
        const maxInlineSizePx = Math.max(
            320,
            Number((opts && opts.maxInlineSizePx) || 720),
        );
        const themeCode = {
            bg: appearance.bg,
            fg: appearance.fg,
            isDarkMode: !!appearance.isDarkMode,
            primary: appearance.fg,
            base100: appearance.bg,
        };
        const viewSettings = {
            // The four margins come from the host. They are **signed**: a
            // negative margin is what makes an edge-to-edge page, so the
            // value is passed as it is — `|| 0` would swallow both a zero
            // and a negative margin.
            marginTopPx: Number.isFinite(opts.marginTopPx) ? opts.marginTopPx : (appearance.marginPx || 0),
            marginRightPx: Number.isFinite(opts.marginRightPx) ? opts.marginRightPx : (appearance.marginPx || 0),
            marginBottomPx: Number.isFinite(opts.marginBottomPx) ? opts.marginBottomPx : (appearance.marginPx || 0),
            marginLeftPx: Number.isFinite(opts.marginLeftPx) ? opts.marginLeftPx : (appearance.marginPx || 0),
            writingMode: 'auto',
            vertical: false,
            useBookLayout: false,
            overrideLayout: true,
            paragraphMargin: 1,
            lineHeight: Number(appearance.lineHeight || 1.5),
            wordSpacing: 0,
            letterSpacing: 0,
            textIndent: 0,
            fullJustification: false,
            hyphenation: false,
            // The column gap and the alignment the reader chose.
            columnGapPx: Number(opts.columnGapPx) || 0,
            textAlign: String(opts.textAlign || 'justify'),
            serifFont: 'Georgia',
            sansSerifFont: 'Arial',
            monospaceFont: 'Consolas',
            defaultFont: appearance.defaultFont || 'serif',
            defaultCJKFont: 'Noto Serif CJK SC',
            fontFallbackFamilies: Array.from(new Set([].concat(Array.isArray(appearance.fontFallbackFamilies) ? appearance.fontFallbackFamilies : [], rareFontFamilies))),
            defaultFontSize: Number(appearance.defaultFontSize || 13.6),
            minimumFontSize: 12,
            fontWeight: 400,
            overrideFont: false,
            overrideColor: appearance.overrideColor !== false,
            invertImgColorInDark: false,
            backgroundTextureId: '',
            isEink: false,
            // A fixed-layout book (a comic, a picture book) keeps its own
            // colours: the theme must not tint its pages.
            isFixedLayout: !!(view && view.isFixedLayout),
            userStylesheet: userSheet + (rareFontCss ? '\n' + rareFontCss + '\n' + buildRareProseCss() : ''),
            zoomLevel: 100,
            scrolled: flow === 'scrolled',
            maxColumnCount,
            gapPercent: 5,
            showHeader: false,
            showFooter: false,
        };
        const css = await buildStyles(viewSettings, themeCode, userSheet);
        lastRendererCss = css;
        if (view && view.renderer) {
            if (typeof view.renderer.setStyles === 'function') view.renderer.setStyles(css);
            if (typeof view.renderer.setAttribute === 'function') {
                view.renderer.setAttribute('flow', flow);
                // Host owns swipe / volume-key turns so foliate does not double-flip.
                view.renderer.setAttribute('no-swipe', '');
                // The paginator's layered turn styles (slide / curl) are driven
                // by `turn-style`. Map the reader's page-turn setting to the
                // styles foliate actually implements; NONE/SCROLL and unknown
                // values fall back to the default push animation. Set/remove
                // rather than leaving a stale style behind when the reader
                // switches modes.
                const turnStyle = String((opts && opts.pageTransition) || '').trim().toLowerCase();
                if (turnStyle === 'sliding' || turnStyle === 'slide' || turnStyle === 'cover') {
                    view.renderer.setAttribute('turn-style', 'slide');
                } else if (turnStyle === 'mimical' || turnStyle === 'flip' || turnStyle === 'curve') {
                    view.renderer.setAttribute('turn-style', 'curl');
                } else if (typeof view.renderer.removeAttribute === 'function') {
                    view.renderer.removeAttribute('turn-style');
                }
                // paginator.js gates every animated turn — including
                // host-initiated view.next()/prev() — behind `animated`.
                // Without it the layered slide/curl (and even the plain
                // cssAnimateScroll push) is skipped and turns snap instantly,
                // so the WebView track could never agree with the native one.
                // `eink` stays absent: the e-ink two-phase path is separate.
                if (turnStyle !== 'none' && turnStyle !== 'scroll') {
                    view.renderer.setAttribute('animated', '');
                } else if (typeof view.renderer.removeAttribute === 'function') {
                    view.renderer.removeAttribute('animated');
                }
                view.renderer.setAttribute('max-column-count', String(maxColumnCount));
                view.renderer.setAttribute('max-inline-size', maxInlineSizePx + 'px');
                view.renderer.setAttribute('gap', '5%');
                // Cell metrics for the paginator's CJK column quantisation:
                // the same 1.25 mobile factor readest-style.mjs applies to
                // defaultFontSize, so a cell is the real body advance; the
                // tracking is signed and may be negative.
                const cellFontSize = Number(appearance.defaultFontSize || 13.6) * 1.25;
                const cellLetterSpacing = Number(appearance.letterSpacingPx || 0);
                view.renderer.setAttribute('cell-font-size', String(cellFontSize));
                view.renderer.setAttribute('cell-letter-spacing', String(cellLetterSpacing));
                // Four independent margins in CSS px (= dp): true distance from
                // the WebView viewport edges in exact-margins mode.
                if (view && view.isFixedLayout) {
                    if (typeof view.renderer.removeAttribute === 'function') view.renderer.removeAttribute('exact-margins');
                } else {
                    view.renderer.setAttribute('exact-margins', '');
                }
                const mAttrs = paginatorMarginAttrs(appearance, !!(view && view.isFixedLayout));
                view.renderer.setAttribute('margin-top', mAttrs.top);
                view.renderer.setAttribute('margin-right', mAttrs.right);
                view.renderer.setAttribute('margin-bottom', mAttrs.bottom);
                view.renderer.setAttribute('margin-left', mAttrs.left);
            }
        }
        return { ok: true };
    }

    // Compose prose font-family rule referencing rare slices between user's concrete font
    // and generic tail. Must carry !important and sit after B5 user-font rules inside
    // userStylesheet (readest-style appends userStylesheet last), else @font-face faces
    // exist in CSSOM but no paragraph's font-family stack references them.
    function buildRareProseCss() {
        if (!rareFontFamilies.length) return '';
        let baseStack = '';
        const loaded = view && view.renderer && typeof view.renderer.getContents === 'function'
            ? view.renderer.getContents() : [];
        for (const item of loaded) {
            const d = item && item.doc;
            if (d && d.body && d.defaultView) {
                const cs = d.defaultView.getComputedStyle(d.body).fontFamily;
                if (cs) { baseStack = String(cs); break; }
            }
        }
        if (!baseStack) baseStack = String(appearance.fontFamily || '');
        const parts = [];
        for (const raw of baseStack.split(',')) {
            const t = raw.trim();
            if (!t) continue;
            const bare = t.replace(/^['"]|['"]$/g, '').toLowerCase();
            if (bare === 'serif' || bare === 'sans-serif' || bare === 'monospace') continue;
            if (bare.indexOf('kfrare_') === 0) continue;
            parts.push(t);
        }
        const sel = 'body,body p,body h1,body h2,body h3,body h4,body h5,body h6,body blockquote,' +
            'body li,body td,body th,body div:not([class*="icon"]):not(.iconfont),' +
            'body span:not([class*="icon"]):not(.iconfont):not([class*="Icon"])';
        const firstPrimary = parts.length ? parts.shift() : null;
        const ordered = [];
        if (firstPrimary) ordered.push(firstPrimary);
        for (const f of rareFontFamilies) ordered.push("'" + String(f).replace(/['"]/g, '') + "'");
        for (const p of parts) ordered.push(p);
        ordered.push('serif');
        return sel + '{font-family:' + ordered.join(', ') + ' !important;}';
    }

    async function applyRareFontCss(css, families) {
        rareFontCss = String(css || '');
        rareFontFamilies = Array.isArray(families) ? families.map(String).filter(Boolean) : [];
        if (view && view.renderer) {
            const r = await setViewSettings(Object.assign({}, lastViewSettingsInput || {}, { __koodoRareFontRefresh: true }));
            try { requestRendererReflow(); } catch (e) { /* ignore */ }
            return r;
        }
        return { ok: true, families: rareFontFamilies.length };
    }

    async function setAppearance(opts) {
        return setViewSettings(Object.assign({}, opts, {
            defaultFontSize: (opts && opts.fontSize ? opts.fontSize : 17) / 1.25,
            scrolled: flow !== 'paginated',
            maxColumnCount,
            overrideColor: true,
            isDarkMode: (opts && opts.colorScheme) === 'dark',
        }));
    }

    function selectedRange() {
        const contents = view && view.renderer && typeof view.renderer.getContents === 'function'
            ? view.renderer.getContents()
            : [];
        for (let i = 0; i < contents.length; i++) {
            const item = contents[i] || {};
            const doc = item.doc;
            const sel = doc && doc.getSelection && doc.getSelection();
            const range = sel && sel.rangeCount ? sel.getRangeAt(0) : null;
            const payload = selectionPayload(sel, cfiForRange(view, item.index, range));
            if (payload.excerpt) return payload;
        }
        return { excerpt: '', cfi: '' };
    }

    function activeSelectionDoc() {
        const contents = view && view.renderer && typeof view.renderer.getContents === 'function'
            ? view.renderer.getContents()
            : [];
        for (let i = 0; i < contents.length; i++) {
            const item = contents[i] || {};
            const doc = item.doc;
            const sel = doc && doc.getSelection && doc.getSelection();
            const range = sel && sel.rangeCount ? sel.getRangeAt(0) : null;
            if (range && !range.collapsed && String(sel).trim()) return { doc, range, sel };
        }
        return null;
    }

    function frameRectOf(doc) {
        const fr = doc.defaultView && doc.defaultView.frameElement &&
            doc.defaultView.frameElement.getBoundingClientRect
            ? doc.defaultView.frameElement.getBoundingClientRect() : null;
        return fr || { left: 0, top: 0, right: 0, bottom: 0 };
    }

    // The selection's start/end as top-level WebView viewport coordinates
    // (same mapping as the selection payload's px/py) — feeds the drag
    // handles the host draws over the page.
    function selectionEdges() {
        const found = activeSelectionDoc();
        if (!found) return null;
        const raw = found.range.getClientRects ? found.range.getClientRects() : [];
        const rects = [];
        for (let i = 0; i < raw.length; i++) {
            if (raw[i] && (raw[i].width > 0 || raw[i].height > 0)) rects.push(raw[i]);
        }
        if (!rects.length) return null;
        const fr = frameRectOf(found.doc);
        const first = rects[0];
        const last = rects[rects.length - 1];
        return {
            sx: first.left + fr.left, sy: first.bottom + fr.top,
            ex: last.right + fr.left, ey: last.bottom + fr.top,
        };
    }

    /**
     * Rich selection geometry for the host's custom Reeden-style handles and
     * anchored toolbar: merged line rects, selection bounds, and handle anchors
     * (start dot above start line; end dot below end line), all in top-level
     * WebView CSS px.
     */
    function selectionGeometry() {
        const found = activeSelectionDoc();
        if (!found) return null;
        const raw = found.range.getClientRects ? found.range.getClientRects() : [];
        const fr = frameRectOf(found.doc);
        const mapped = [];
        for (let i = 0; i < raw.length; i++) {
            const r = raw[i];
            if (r && (r.width > 0 || r.height > 0)) {
                mapped.push({
                    left: r.left + fr.left,
                    top: r.top + fr.top,
                    right: r.right + fr.left,
                    bottom: r.bottom + fr.top,
                });
            }
        }
        const lines = mergeLineRects(mapped);
        if (!lines.length) return null;
        const first = lines[0];
        const last = lines[lines.length - 1];
        let l = Infinity, t = Infinity, rMax = -Infinity, b = -Infinity;
        for (const line of lines) {
            l = Math.min(l, line.left);
            t = Math.min(t, line.top);
            rMax = Math.max(rMax, line.right);
            b = Math.max(b, line.bottom);
        }
        return {
            left: l, top: t, right: rMax, bottom: b,
            startX: first.left, startTop: first.top,
            endX: last.right, endBottom: last.bottom,
            rects: lines,
        };
    }

    // Drag a selection edge to (x, y) in top-level WebView viewport
    // coordinates. Range.setStart/setEnd collapse when the edge reaches or
    // crosses the other end; keep the live selection unchanged in that case.
    // A successful selectionchange re-reports excerpt/cfi to the host.
    function extendSelection(x, y, edge) {
        const found = activeSelectionDoc();
        if (!found) return { ok: false };
        const fr = frameRectOf(found.doc);
        const caret = found.doc.caretRangeFromPoint
            ? found.doc.caretRangeFromPoint(x - fr.left, y - fr.top) : null;
        if (!caret) return { ok: false };
        const r = found.doc.createRange();
        if (edge === 'start') {
            r.setStart(caret.startContainer, caret.startOffset);
            r.setEnd(found.range.endContainer, found.range.endOffset);
        } else {
            r.setStart(found.range.startContainer, found.range.startOffset);
            r.setEnd(caret.startContainer, caret.startOffset);
        }
        if (!selectionRangeIsUsable(r)) return { ok: false, clamped: true };
        found.sel.removeAllRanges();
        found.sel.addRange(r);
        return { ok: true };
    }

    function clearSelection() {
        const found = activeSelectionDoc();
        if (!found) return;
        found.sel.removeAllRanges();
    }

    async function addHighlight(cfi, color) {
        if (!cfi || !view || typeof view.addAnnotation !== 'function') return { ok: false };
        await view.addAnnotation({ value: String(cfi), color: color || '#ffe066' });
        return { ok: true };
    }

    async function removeHighlight(cfi) {
        if (!cfi || !view || typeof view.addAnnotation !== 'function') return { ok: false };
        await view.addAnnotation({ value: String(cfi) }, true);
        return { ok: true };
    }

    /**
     * Anchors every highlight, repairing the ones whose CFI no longer resolves.
     *
     * A CFI dies when the book file is re-imported or replaced: the DOM it
     * pointed at is gone, `view.addAnnotation` rejects, and the old fire-and-
     * forget path silently dropped the highlight forever. Here a dead CFI falls
     * back to locating the saved excerpt inside the *same section* (a move
     * across sections almost always means a different book), and the caller
     * persists the new CFI via `reanchored`.
     *
     * Nothing is ever deleted: unrepairable highlights land in `failed` and
     * stay in the user's notes list.
     */
    async function reAnchorHighlights(items) {
        const report = { anchored: 0, reanchored: [], failed: [] };
        if (!view) return report;
        for (const item of Array.isArray(items) ? items : []) {
            const value = String((item && item.cfi) || '');
            if (!value) continue;
            const color = (item && item.color) || '#ffe066';
            try {
                await view.resolveCFI(value);
                await view.addAnnotation({ value, color });
                report.anchored++;
                continue;
            } catch (e) { /* dead anchor — try the excerpt below */ }
            const remapped = await reAnchorByText(value, item && item.text);
            if (remapped) {
                try {
                    await view.addAnnotation({ value: remapped, color });
                    report.reanchored.push({ old: value, cfi: remapped });
                    continue;
                } catch (e) { /* resolved but refused to draw */ }
            }
            report.failed.push(value);
        }
        return report;
    }

    async function reAnchorByText(oldCfi, text) {
        const query = String(text || '').trim();
        if (query.length < MIN_REANCHOR_CHARS) return null;
        const index = spineIndexOf(oldCfi);
        if (index == null) return null;
        const sections = (book && book.sections) || [];
        const section = sections[index];
        if (!section || typeof section.createDocument !== 'function') return null;
        const doc = await section.createDocument();
        const range = findTextRange(doc, takeSafe(query, MAX_REANCHOR_CHARS));
        if (!range || typeof view.getCFI !== 'function') return null;
        try {
            return String(view.getCFI(index, range) || '') || null;
        } catch (e) {
            return null;
        }
    }


    // ── Reader extras: TTS chapter text, full-book image gallery, highlight rules ──
    const galleryImages = [];

    async function loadSectionDocInternal(section) {
        if (!section) return null;
        if (typeof section.createDocument === 'function') {
            return await section.createDocument();
        }
        if (typeof section.load === 'function') {
            const raw = await section.load();
            if (typeof raw === 'string') {
                if (typeof DOMParser === 'undefined') return null;
                if (/^(?:blob:|https?:|file:)/i.test(raw)) {
                    const res = await fetch(raw);
                    const markup = await res.text();
                    return new DOMParser().parseFromString(markup, 'text/html');
                }
                return new DOMParser().parseFromString(raw, 'text/html');
            }
            if (raw && raw.nodeType === 9) return raw;
        }
        return null;
    }

    function resolveSectionIndexFromCfi(cfi) {
        const sections = (book && book.sections) || [];
        if (typeof cfi === 'number' && Number.isInteger(cfi) && cfi >= 0 && cfi < sections.length) return cfi;
        if (typeof cfi === 'string' && /^\d+$/.test(cfi.trim())) {
            const n = Number(cfi.trim());
            if (n >= 0 && n < sections.length) return n;
        }
        const fromCfi = cfi ? spineIndexOf(String(cfi)) : null;
        if (fromCfi != null && fromCfi >= 0 && fromCfi < sections.length) return fromCfi;
        const primary = view && view.renderer ? Number(view.renderer.primaryIndex) : NaN;
        if (Number.isInteger(primary) && primary >= 0 && primary < sections.length) return primary;
        return 0;
    }

    async function textForSectionIndex(index) {
        const sections = (book && book.sections) || [];
        const section = sections[index];
        if (!section) return '';
        try {
            const doc = await loadSectionDocInternal(section);
            // Run the exact same DOM text-node rules pipeline as the live iframe
            // so TTS and full-text translation source text match what is on screen
            // (callers must NOT purify this text a second time).
            applyRulesToDomTextNodes(doc, textRulesJson, currentBookKey, textDomRulesVersion);
            return extractReadableTextFromNode(doc);
        } catch (e) {
            return '';
        }
    }

    /** Plain text of the chapter containing `cfi` (for TTS on the Foliate track). */
    async function currentChapterText(cfi) {
        requireBook();
        const idx = resolveSectionIndexFromCfi(cfi);
        return await textForSectionIndex(idx);
    }

    /** Plain text + spine index of the next/previous linear section with content. */
    async function adjacentChapterText(cfi, forward) {
        requireBook();
        const sections = (book && book.sections) || [];
        const startIdx = resolveSectionIndexFromCfi(cfi);
        const dir = forward ? 1 : -1;
        for (let j = startIdx + dir; j >= 0 && j < sections.length; j += dir) {
            const s = sections[j];
            if (!s || s.linear === 'no') continue;
            const txt = await textForSectionIndex(j);
            if (txt && txt.trim().length > 0) {
                return { index: j, text: txt, title: sectionTitleFor(j, s) };
            }
        }
        return { index: -1, text: '', title: '' };
    }

    let cachedTotalChars = 0;
    /** Non-whitespace character count across linear sections (for pace & remaining time). */
    async function computeTotalChars() {
        requireBook();
        if (cachedTotalChars > 0) return cachedTotalChars;
        const sections = (book && book.sections) || [];
        let sum = 0;
        for (let i = 0; i < sections.length; i++) {
            const s = sections[i];
            if (!s || s.linear === 'no') continue;
            try {
                const txt = await textForSectionIndex(i);
                sum += String(txt || '').replace(/\s+/g, '').length;
            } catch (e) {
                // Skip unreadable section; keep counting the rest.
            }
            // Yield to the UI loop between sections so page turns never jank.
            await new Promise(r => setTimeout(r, 0));
        }
        cachedTotalChars = sum;
        return sum;
    }

    function sectionTitleFor(sectionIndex, section) {
        try {
            const flat = flattenToc((book && book.toc) || [], 0);
            const sid = String((section && section.id) || '');
            const hit = flat.find(it => it.href && (it.href === sid || it.href.split('#')[0] === sid));
            if (hit && hit.label) return hit.label;
        } catch (e) { /* ignore */ }
        return '';
    }

    /** List illustrations across the whole book (small data: ids + labels + CFI, no bitmaps). */
    async function listBookImages() {
        requireBook();
        galleryImages.length = 0;
        const out = [];
        const sections = (book && book.sections) || [];
        for (let sIdx = 0; sIdx < sections.length; sIdx++) {
            const section = sections[sIdx];
            if (!section || section.linear === 'no') continue;
            let doc = null;
            try { doc = await loadSectionDocInternal(section); } catch (e) { continue; }
            if (!doc || !doc.querySelectorAll) continue;
            const imgs = Array.from(doc.querySelectorAll('img'));
            for (let i = 0; i < imgs.length; i++) {
                const img = imgs[i];
                const rawSrc = String(img.getAttribute('src') || '').trim();
                if (!rawSrc) continue;
                const w = parseInt(img.getAttribute('width') || '0', 10) || 0;
                const h = parseInt(img.getAttribute('height') || '0', 10) || 0;
                if (w > 0 && h > 0 && w <= 24 && h <= 24) continue; // skip tiny inline icons
                let archivePath = rawSrc;
                try {
                    if (typeof section.resolveHref === 'function') archivePath = section.resolveHref(rawSrc);
                } catch (e) { /* keep rawSrc */ }
                let cfi = '';
                try {
                    if (typeof view.getCFI === 'function') {
                        const range = doc.createRange();
                        range.selectNode(img);
                        cfi = String(view.getCFI(sIdx, range) || '');
                    }
                } catch (e) { cfi = ''; }
                const alt = String(img.getAttribute('alt') || '').trim();
                let figCap = '';
                try {
                    const fig = img.closest ? img.closest('figure') : null;
                    const capEl = fig && fig.querySelector ? fig.querySelector('figcaption') : null;
                    if (capEl && capEl.textContent) figCap = capEl.textContent.trim();
                } catch (e) { /* ignore */ }
                const id = out.length;
                galleryImages.push({ id, sectionIndex: sIdx, archivePath, rawSrc, cfi });
                out.push({
                    id,
                    sectionIndex: sIdx,
                    label: (alt || figCap).slice(0, 80),
                    sectionTitle: sectionTitleFor(sIdx, section),
                    width: w,
                    height: h,
                });
            }
        }
        return out;
    }

    /** Render one gallery image to a small JPEG data URL (white background for transparency). */
    async function getImageThumb(id, maxSide) {
        const entry = galleryImages[Number(id)];
        if (!entry || !book || typeof book.loadBlob !== 'function') return '';
        const blob = await book.loadBlob(entry.archivePath);
        if (!blob) return '';
        const bmp = await createImageBitmap(blob);
        try {
            const cap = Math.max(32, Number(maxSide) || 260);
            const longest = Math.max(bmp.width || 1, bmp.height || 1);
            const scale = Math.min(1, cap / longest);
            const tw = Math.max(1, Math.round(bmp.width * scale));
            const th = Math.max(1, Math.round(bmp.height * scale));
            const canvas = document.createElement('canvas');
            canvas.width = tw;
            canvas.height = th;
            const ctx = canvas.getContext('2d');
            ctx.fillStyle = '#ffffff';
            ctx.fillRect(0, 0, tw, th);
            ctx.drawImage(bmp, 0, 0, tw, th);
            return canvas.toDataURL('image/jpeg', 0.82);
        } finally {
            if (bmp && typeof bmp.close === 'function') bmp.close();
        }
    }

    /** Jump straight to the page containing gallery image `id` (via its precomputed CFI). */
    async function goToBookImage(id) {
        const entry = galleryImages[Number(id)];
        if (!entry) return { ok: false };
        if (entry.cfi) {
            try {
                await goTo(entry.cfi);
                return { ok: true };
            } catch (e) { /* fall back to spine index */ }
        }
        return await goToIndex(entry.sectionIndex);
    }


    // ── Full-text translation DOM injection (Reversible, cache-driven) ──
    let lastFtApplication = null;

    function applyFtToDoc(doc, pairs, mode) {
        if (!doc || !doc.body) return 0;
        // Always clean previous artifacts first so updates/removal are idempotent.
        const oldNodes = doc.querySelectorAll('[data-koodo-ft]');
        for (let i = 0; i < oldNodes.length; i++) {
            if (oldNodes[i].parentNode) oldNodes[i].parentNode.removeChild(oldNodes[i]);
        }
        const hidden = doc.querySelectorAll('[data-koodo-ft-hidden]');
        for (let i = 0; i < hidden.length; i++) {
            hidden[i].style.removeProperty('display');
            hidden[i].removeAttribute('data-koodo-ft-hidden');
        }
        if (mode !== 'INLINE' && mode !== 'SPLIT' && mode !== 'REPLACE') return 0;
        const norm = (s) => String(s || '').replace(/\s+/g, '');
        const clean = (pairs || [])
            .map(p => ({ orig: norm(p && p.orig), trans: String((p && p.trans) || '').trim() }))
            .filter(p => p.orig && p.trans);
        if (!clean.length) return 0;

        const els = Array.from(doc.body.querySelectorAll('p'));
        let ci = 0;
        let applied = 0;
        for (const el of els) {
            const nt = norm(el.textContent);
            if (!nt) continue;
            // Look ahead a few segments in case headings/non-p blocks shifted cursor.
            let found = -1;
            const limit = Math.min(clean.length, ci + 10);
            for (let j = ci; j < limit; j++) {
                if (clean[j].orig === nt) { found = j; break; }
            }
            if (found < 0) continue;
            ci = found + 1;
            const pair = clean[found];
            const tp = doc.createElement('p');
            if (el.className) tp.className = el.className;
            tp.setAttribute('data-koodo-ft', '1');
            tp.textContent = pair.trans;
            if (mode === 'SPLIT') {
                tp.style.setProperty('border-left', '2px solid rgba(120,120,120,0.4)', 'important');
                tp.style.setProperty('padding-left', '0.6em', 'important');
                tp.style.setProperty('margin-top', '0.3em', 'important');
            } else if (mode === 'INLINE') {
                tp.style.setProperty('opacity', '0.82', 'important');
                tp.style.setProperty('margin-top', '0.2em', 'important');
            }
            if (el.parentNode) {
                el.parentNode.insertBefore(tp, el.nextSibling);
                applied++;
            }
            if (mode === 'REPLACE') {
                el.style.setProperty('display', 'none', 'important');
                el.setAttribute('data-koodo-ft-hidden', '1');
            }
        }
        return applied;
    }

    function requestRendererReflow() {
        try {
            if (view && view.renderer && typeof view.renderer.render === 'function') {
                view.renderer.render();
            }
        } catch (e) { /* ignore reflow failures */ }
    }

    async function applyChapterTranslations(pairsJson, mode, spineIndex) {
        requireBook();
        let pairs = [];
        try { pairs = JSON.parse(String(pairsJson || '[]')); } catch (e) { pairs = []; }
        const spIdx = Number(spineIndex);
        lastFtApplication = { pairs, mode: String(mode || ''), spineIndex: spIdx };
        const contents = view && view.renderer && typeof view.renderer.getContents === 'function'
            ? view.renderer.getContents() : [];
        let totalApplied = 0;
        for (const item of contents) {
            if (!item || !item.doc) continue;
            const itemIndex = Number(item.index);
            const isTarget = !Number.isFinite(spIdx) || spIdx < 0
                ? true
                : (Number.isFinite(itemIndex) ? itemIndex === spIdx : true);
            if (isTarget) {
                totalApplied += applyFtToDoc(item.doc, lastFtApplication.pairs, lastFtApplication.mode);
            } else {
                applyFtToDoc(item.doc, [], '');
            }
        }
        requestRendererReflow();
        return { ok: true, applied: totalApplied };
    }

    function close() {
        if (view && typeof view.clearSearch === 'function') {
            try { view.clearSearch(); } catch (e) { /* ignore */ }
        }
        if (pullScrollThrottleTimer) {
            clearTimeout(pullScrollThrottleTimer);
            pullScrollThrottleTimer = null;
        }
        if (rareReportTimer) {
            clearTimeout(rareReportTimer);
            rareReportTimer = null;
        }
        if (view && typeof view.close === 'function') {
            try { view.close(); } catch (e) { log('warn', 'view.close: ' + e); }
        }
        if (book && typeof book._revokeOwnedUrls === 'function') {
            try { book._revokeOwnedUrls(); } catch (e) { log('warn', 'revoke book urls: ' + e); }
        }
        book = null;
        lastTarget = null;
        lastRelocateCfi = '';
        cachedTotalChars = 0;
        lastFtApplication = null;
    }

    return {
        open,
        toc,
        goTo,
        goToIndex,
        hasContent,
        next,
        prev,
        search,
        clearSearch,
        setAppearance,
        setViewSettings,
        setDisableAuthorCss,
        rendererFlow,
        selectedRange,
        selectionEdges,
        selectionGeometry,
        extendSelection,
        clearSelection,
        addHighlight,
        removeHighlight,
        reAnchorHighlights,
        currentChapterText,
        adjacentChapterText,
        computeTotalChars,
        listBookImages,
        getImageThumb,
        goToBookImage,
        applyChapterTranslations,
        applyRareFontCss,
        close,
        get isOpen() { return book !== null; },
        get lastTarget() { return lastTarget; },
        get appearance() { return appearance; },
        get flow() { return flow; },
        get maxColumnCount() { return maxColumnCount; },
        get lastRendererCss() { return lastRendererCss; },
        get textRulesJson() { return textRulesJson; },
        get lastRelocateCfi() { return lastRelocateCfi; },
    };
}

export {
    parseRules, applyRulesToHtml, applyRulesToText, applyRulesToDomTextNodes, findHighlightSpansInText,
    highlightRules, highlightRuleColor, escapeReplacement, expandJsReplacement, compilePattern,
} from './text-rules.mjs';
export { makeHtmlBook, txtToHtmlBook, readTextFile };
export { decodeTextBuffer, detectTextCharset } from './text-decode.mjs';

export const METHODS = [
    'open',
    'toc',
    'goTo',
    'goToIndex',
    'hasContent',
    'next',
    'prev',
    'search',
    'clearSearch',
    'setAppearance',
    'setViewSettings',
    'setDisableAuthorCss',
    'rendererFlow',
    'selectedRange',
    'selectionEdges',
    'selectionGeometry',
    'extendSelection',
    'clearSelection',
    'addHighlight',
    'removeHighlight',
    'reAnchorHighlights',
    'currentChapterText',
    'adjacentChapterText',
    'computeTotalChars',
    'listBookImages',
    'getImageThumb',
    'goToBookImage',
    'applyChapterTranslations',
    'applyRareFontCss',
    'close',
];

export async function dispatch(engine, callId, method, args, host) {
    try {
        if (METHODS.indexOf(method) < 0) throw new Error('unknown method: ' + method);
        const result = await engine[method].apply(engine, args || []);
        host.onResult(callId, encodePayload(result), null);
    } catch (err) {
        host.onResult(callId, '', String((err && err.message) || err));
    }
}
