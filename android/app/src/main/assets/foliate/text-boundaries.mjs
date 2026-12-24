// text-boundaries.mjs — UTF-16 safe code-point / grapheme-cluster helpers for
// rare CJK ideographs (Ext B–J) and variation-selector sequences.
//
// Zero DOM dependencies so Node unit tests can import it directly.
// Offsets are UTF-16 code-unit offsets (matching JS String.length and DOM Range).

const IDEOGRAPH_RE = /\p{Ideographic}/u;
const COMBINING_RE = /\p{M}/u;
const GENERIC_FAMILIES = new Set(['serif', 'sans-serif', 'monospace', 'cursive', 'fantasy', 'system-ui']);

export function isVariationSelectorCodePoint(cp) {
    return (cp >= 0xFE00 && cp <= 0xFE0F) || (cp >= 0xE0100 && cp <= 0xE01EF);
}

export function isCombiningCodePoint(cp) {
    return cp > 0 && cp <= 0x10FFFF && !(cp >= 0xD800 && cp <= 0xDFFF) && COMBINING_RE.test(String.fromCodePoint(cp));
}

export function isIdeographicCodePoint(cp) {
    return cp > 0 && cp <= 0x10FFFF && !(cp >= 0xD800 && cp <= 0xDFFF) && IDEOGRAPH_RE.test(String.fromCodePoint(cp));
}

export function isPuaCodePoint(cp) {
    return (cp >= 0xE000 && cp <= 0xF8FF) || (cp >= 0xF0000 && cp <= 0xFFFFD) || (cp >= 0x100000 && cp <= 0x10FFFD);
}

// Returns [codePoint, utf16Length] at index i (assumes 0 <= i < text.length).
function cpInfoAt(text, i) {
    const c = text.charCodeAt(i);
    if (c >= 0xD800 && c <= 0xDBFF && i + 1 < text.length) {
        const c2 = text.charCodeAt(i + 1);
        if (c2 >= 0xDC00 && c2 <= 0xDFFF) {
            return [(c - 0xD800) * 0x400 + (c2 - 0xDC00) + 0x10000, 2];
        }
    }
    return [c, 1];
}

function charStartBefore(text, index) {
    let i = index - 1;
    if (i > 0) {
        const c = text.charCodeAt(i);
        const p = text.charCodeAt(i - 1);
        if (c >= 0xDC00 && c <= 0xDFFF && p >= 0xD800 && p <= 0xDBFF) i--;
    }
    return Math.max(0, i);
}

export function nextClusterEnd(text, start) {
    const len = text.length;
    if (start >= len) return len;
    let i = Math.max(0, start);
    i += cpInfoAt(text, i)[1];
    while (i < len) {
        const [cp, n] = cpInfoAt(text, i);
        if (isVariationSelectorCodePoint(cp) || isCombiningCodePoint(cp)) {
            i += n;
        } else if (cp === 0x200D) {
            i += n;
            if (i < len) i += cpInfoAt(text, i)[1];
        } else {
            return i;
        }
    }
    return len;
}

export function snapToClusterStart(text, index) {
    const len = text.length;
    let i = Math.max(0, Math.min(index, len));
    if (i <= 0 || i >= len) return i;
    const curCode = text.charCodeAt(i);
    const prevCode = text.charCodeAt(i - 1);
    if (curCode >= 0xDC00 && curCode <= 0xDFFF && prevCode >= 0xD800 && prevCode <= 0xDBFF) i--;
    while (i > 0) {
        const [cpAt] = cpInfoAt(text, i);
        const prevPos = charStartBefore(text, i);
        const [cpBefore] = cpInfoAt(text, prevPos);
        if (isVariationSelectorCodePoint(cpAt) || isCombiningCodePoint(cpAt) || cpAt === 0x200D || cpBefore === 0x200D) {
            i = prevPos;
        } else {
            break;
        }
    }
    return i;
}

export function prevClusterStart(text, end) {
    if (end <= 0 || text.length === 0) return 0;
    const e = Math.min(end, text.length);
    return snapToClusterStart(text, charStartBefore(text, e));
}

export function takeSafe(text, maxCodeUnits) {
    if (maxCodeUnits <= 0 || !text || text.length === 0) return '';
    if (text.length <= maxCodeUnits) return text;
    return text.slice(0, snapToClusterStart(text, maxCodeUnits));
}

export function takeLastSafe(text, maxCodeUnits) {
    if (maxCodeUnits <= 0 || !text || text.length === 0) return '';
    if (text.length <= maxCodeUnits) return text;
    const target = text.length - maxCodeUnits;
    // Snap start UP to the first cluster boundary >= target so length stays within budget.
    let start = snapToClusterStart(text, target);
    if (start < target) start = nextClusterEnd(text, start);
    if (start >= text.length) return '';
    return text.slice(start);
}

export function sliceSafe(text, start, end) {
    const len = text.length;
    const a = snapToClusterStart(text, Math.max(0, Math.min(start, len)));
    let b = snapToClusterStart(text, Math.max(0, Math.min(end, len)));
    if (b < a) b = a;
    return text.slice(a, b);
}

/** Strictly next code-point boundary after [index] (for zero-width regex lastIndex). */
export function nextCodePointOffset(text, index) {
    if (index < 0) return 0;
    if (index >= text.length) return text.length + 1;
    return index + cpInfoAt(text, index)[1];
}

/** For CFI / pagination range endpoints: only guard against splitting a surrogate pair. */
export function snapUtf16OffsetForCfi(text, offset) {
    const len = text ? text.length : 0;
    const o = Math.max(0, Math.min(offset, len));
    if (o > 0 && o < len) {
        const prev = text.charCodeAt(o - 1);
        const cur = text.charCodeAt(o);
        if (prev >= 0xD800 && prev <= 0xDBFF && cur >= 0xDC00 && cur <= 0xDFFF) return o + 1;
    }
    return o;
}

/**
 * Pure logic for long-press word selection: CJK ideographs (incl. Ext B+) select
 * one whole cluster (with VS); Latin/digit runs expand by clusters; touching
 * right after a run selects that preceding run. Returns [startUtf16, endUtf16]
 * or null to fall back to caret.
 */
export function wordRangeOffsetsAt(text, rawPos) {
    if (!text || text.length === 0) return null;
    const pos = Math.max(0, Math.min(rawPos, text.length));
    const isCjkAt = (cs) => {
        const [cp] = cpInfoAt(text, cs);
        return isIdeographicCodePoint(cp) || (cp >= 0x3040 && cp <= 0x30FF) || (cp >= 0xAC00 && cp <= 0xD7A3);
    };
    const isWordCp = (cp) => /[\p{L}\p{N}_]/u.test(String.fromCodePoint(cp));

    const snapped = snapToClusterStart(text, pos);
    let a = snapped;
    let b = snapped;

    if (pos < text.length && isCjkAt(snapped)) {
        return [snapped, nextClusterEnd(text, snapped)];
    }
    const prevStart = prevClusterStart(text, snapped);
    if (pos > 0 && prevStart < snapped && isCjkAt(prevStart)) {
        return [prevStart, snapped];
    }

    while (a > 0) {
        const ps = prevClusterStart(text, a);
        const [cp] = cpInfoAt(text, ps);
        if (isWordCp(cp)) a = ps;
        else break;
    }
    while (b < text.length) {
        const [cp] = cpInfoAt(text, b);
        if (isWordCp(cp)) b = nextClusterEnd(text, b);
        else break;
    }
    if (a === b) return null;
    return [a, b];
}

function quoteFamily(name) {
    const s = String(name == null ? '' : name).trim();
    if (!s) return s;
    if (GENERIC_FAMILIES.has(s.toLowerCase())) return s.toLowerCase();
    if ((s.startsWith('"') && s.endsWith('"')) || (s.startsWith("'") && s.endsWith("'"))) return s;
    return `"${s.replace(/"/g, '\\"')}"`;
}

/**
 * Append rare-fallback font families to an existing CSS `font-family` list,
 * placing them BEFORE any trailing generic keyword and deduplicating. Skips
 * icon-font stacks so icon glyphs are not replaced.
 */
export function appendFallbackFamilies(fontFamilyValue, fallbackFamilies = [], genericTail = 'serif') {
    const raw = String(fontFamilyValue == null ? '' : fontFamilyValue);
    if (!Array.isArray(fallbackFamilies) || fallbackFamilies.length === 0) return raw;

    const items = [];
    let cur = '';
    let q = null;
    let esc = false;
    for (let i = 0; i < raw.length; i++) {
        const ch = raw[i];
        if (esc) { cur += ch; esc = false; continue; }
        if (ch === '\\') { cur += ch; esc = true; continue; }
        if (q) { cur += ch; if (ch === q) q = null; continue; }
        if (ch === '"' || ch === "'") { q = ch; cur += ch; continue; }
        if (ch === ',') { items.push(cur.trim()); cur = ''; continue; }
        cur += ch;
    }
    if (cur.trim()) items.push(cur.trim());
    if (items.length === 0) return [...fallbackFamilies.map(quoteFamily), genericTail].join(', ');

    const norm = (s) => s.replace(/^['"]|['"]$/g, '').trim().toLowerCase();
    if (items.some((f) => /icon|fontawesome|material icons|material symbols/i.test(norm(f)))) return raw;

    const result = [];
    const genericsInList = [];
    for (const item of items) {
        if (GENERIC_FAMILIES.has(norm(item))) genericsInList.push(norm(item));
        else result.push(item);
    }
    const existing = new Set(result.map(norm));
    const fb = [];
    for (const f of fallbackFamilies) {
        const qf = quoteFamily(f);
        if (!existing.has(norm(qf)) && !fb.some((x) => norm(x) === norm(qf))) fb.push(qf);
    }
    const tails = genericsInList.length ? genericsInList : [genericTail];
    return [...result, ...fb, ...tails].join(', ');
}
