// text-rules.mjs — desktop-compatible text replacement (mirrors TextRuleEngine.kt).

/**
 * @typedef {{ id?: string, pattern?: string, replacement?: string, enabled?: boolean,
 *             isRegex?: boolean, matchType?: string, type?: string, scope?: string, bookKey?: string }} TextRuleWire
 */

export const MAX_TEXT_RULES = 500;
export const MAX_RULE_PATTERN_LENGTH = 2000;
const MAX_RULE_ITERATIONS = 1000;

/**
 * @param {string} json
 * @returns {TextRuleWire[]}
 */
export function parseRules(json) {
    const raw = String(json || '').trim();
    if (!raw) return [];
    try {
        const root = JSON.parse(raw);
        if (Array.isArray(root)) return root;
        if (root && Array.isArray(root.textRuleList) && root.textRules) {
            return root.textRuleList
                .map((id) => root.textRules[id])
                .filter(Boolean);
        }
    } catch (e) {
        return [];
    }
    return [];
}

function isRegexRule(rule) {
    if (rule.matchType === 'regex') return true;
    if (rule.matchType === 'plain') return false;
    return !!rule.isRegex;
}

function ruleType(rule) {
    return String(rule.type || 'replace');
}

/**
 * Per-book rules never leak into another book. When the caller does not know
 * which book is open (`bookKey == null`), book-scoped rules are skipped rather
 * than applied globally; global (`scope !== 'book'`) rules always apply.
 */
export function ruleScopeMatches(rule, bookKey) {
    if (!rule || rule.scope !== 'book') return true;
    return bookKey != null && rule.bookKey != null && String(rule.bookKey) === String(bookKey);
}

function effectiveRules(rules, bookKey) {
    const list = Array.isArray(rules) ? rules : parseRules(rules);
    return list.filter((r) => r && r.enabled !== false && ruleScopeMatches(r, bookKey));
}

/**
 * Apply enabled replace/delete rules to plain text, in order.
 * Book-scoped rules only run when `bookKey` matches `rule.bookKey`.
 */
export function applyRulesToText(text, rules, bookKey) {
    if (text == null || text === '' || !rules) return text;
    const list = effectiveRules(rules, bookKey);
    if (!list.length) return text;
    let current = String(text);
    let applied = 0;
    const limit = Math.min(list.length, MAX_RULE_ITERATIONS);
    for (let i = 0; i < limit && applied < MAX_TEXT_RULES; i++) {
        const rule = list[i];
        const type = ruleType(rule);
        if (type === 'highlight') continue;
        // Do NOT trim: leading/trailing spaces can be intentional in plain rules.
        const pattern = String(rule.pattern == null ? '' : rule.pattern);
        if (!pattern) continue;
        const isRegex = isRegexRule(rule);
        const regex = compilePattern(pattern, isRegex);
        applied++;
        if (!regex) continue;
        const replacement = type === 'delete' ? '' : String(rule.replacement == null ? '' : rule.replacement);
        const beforeLen = current.length;
        try {
            let next;
            if (isRegex && replacement.indexOf('${') >= 0) {
                // Function replacement: return value is literal in JS (no `$` re-interpretation),
                // so group references and arithmetic tokens are expanded explicitly here.
                next = current.replace(regex, (match, ...args) => {
                    const named = args.length > 0 && args[args.length - 1] !== null
                        && typeof args[args.length - 1] === 'object';
                    const tail = named ? 3 : 2; // offset + string (+ named groups object)
                    const groups = args.slice(0, Math.max(0, args.length - tail));
                    return expandJsReplacement(replacement, groups, match);
                });
            } else {
                next = current.replace(regex, escapeReplacement(replacement, isRegex));
            }
            // Anti-inflation guard: block zero-width / expansion explosions while
            // allowing legitimate whole-chapter growth up to 4x (and >= 50k chars).
            const maxLen = Math.max(50000, beforeLen * 4);
            if (next.length > maxLen) continue;
            current = next;
        } catch (e) {
            // skip invalid rule / replacement
        }
    }
    return current;
}

const SKIP_RULE_TAGS = new Set([
    'SCRIPT', 'STYLE', 'NOSCRIPT', 'PRE', 'CODE', 'KBD', 'SAMP', 'TEXTAREA', 'A',
]);

/** True for elements (or ancestors) whose text rules must never rewrite. */
export function isRuleSkippedElement(el) {
    let cur = el;
    let depth = 0;
    while (cur && cur.nodeType === 1 && depth++ < 200) {
        const tag = String(cur.tagName || cur.nodeName || '').toUpperCase();
        if (SKIP_RULE_TAGS.has(tag)) return true;
        if (cur.getAttribute) {
            if (cur.getAttribute('data-koodo-ft') != null) return true;
            const epubType = String(cur.getAttribute('epub:type') || cur.getAttribute('type') || '').toLowerCase();
            if (epubType.indexOf('noteref') >= 0 || epubType.indexOf('footnote') >= 0) return true;
        }
        cur = cur.parentElement || (cur.parentNode && cur.parentNode.nodeType === 1 ? cur.parentNode : null);
    }
    return false;
}

function readTextNode(node) {
    return typeof node.textContent === 'string' ? node.textContent : String(node.nodeValue || '');
}

function writeTextNode(node, value) {
    try { node.textContent = value; } catch (e) { /* ignore */ }
    try {
        if (node.nodeValue !== value) node.nodeValue = value;
    } catch (e) { /* ignore */ }
}

/**
 * Apply non-highlight replace/delete rules directly to a live document's text
 * nodes, never touching element structure, attributes, href/src URLs, links,
 * code/pre blocks or noteref links.
 *
 * Idempotent per `rulesVersion` on the same document, and non-compounding when
 * the version changes: previously rewritten text nodes are restored from their
 * recorded original text before the new rule set runs. Highlights use CSS Custom
 * Highlights separately and never reach this function.
 *
 * @returns {number} number of text nodes changed in this pass
 */
export function applyRulesToDomTextNodes(doc, rulesOrJson, bookKey, rulesVersion) {
    if (!doc || typeof doc.createTreeWalker !== 'function') return 0;
    const version = rulesVersion != null
        ? String(rulesVersion)
        : (typeof rulesOrJson === 'string' ? rulesOrJson : JSON.stringify(rulesOrJson || []));
    if (doc.__koodoTextRulesApplied === true && doc.__koodoTextRulesVersion === version) return 0;

    // Restore original source text from a previous version on this live DOM.
    const prev = Array.isArray(doc.__koodoTextRuleOriginals) ? doc.__koodoTextRuleOriginals : [];
    for (const entry of prev) {
        const node = entry && entry.node;
        if (!node) continue;
        if (node.parentNode === null) continue; // detached node, DOM moved on
        if (entry.original != null && readTextNode(node) !== entry.original) {
            writeTextNode(node, entry.original);
        }
    }
    doc.__koodoTextRuleOriginals = [];
    doc.__koodoTextRulesVersion = version;
    doc.__koodoTextRulesApplied = true;

    const rules = effectiveRules(rulesOrJson, bookKey)
        .filter((r) => ruleType(r) !== 'highlight')
        .slice(0, MAX_TEXT_RULES);
    if (!rules.length) return 0;

    const root = doc.body || doc.documentElement;
    if (!root) return 0;
    const walker = doc.createTreeWalker(root, 4 /* NodeFilter.SHOW_TEXT */);
    const nodes = [];
    let n;
    while ((n = walker.nextNode()) !== null) nodes.push(n);

    const originals = [];
    let changed = 0;
    for (const node of nodes) {
        const parent = node.parentElement
            || (node.parentNode && node.parentNode.nodeType === 1 ? node.parentNode : null);
        if (isRuleSkippedElement(parent)) continue;
        const original = readTextNode(node);
        if (!original) continue;
        originals.push({ node, original });
        const next = applyRulesToText(original, rules, bookKey);
        if (next !== original) {
            writeTextNode(node, next);
            changed++;
        }
    }
    doc.__koodoTextRuleOriginals = originals;
    return changed;
}

const HTML_TOKEN_RE = /<!--[\s\S]*?-->|<![^>]*>|<[^>]+>/g;
const VOID_TAGS = new Set([
    'AREA', 'BASE', 'BR', 'COL', 'EMBED', 'HR', 'IMG', 'INPUT', 'LINK', 'META', 'PARAM', 'SOURCE', 'TRACK', 'WBR',
]);
const HTML_SKIP_TAGS = new Set([
    'SCRIPT', 'STYLE', 'NOSCRIPT', 'PRE', 'CODE', 'KBD', 'SAMP', 'TEXTAREA', 'A',
]);

/**
 * DOMParser-free HTML fallback that ONLY touches text outside `<...>` tags
 * (attributes, tag names and URLs are never passed through applyRulesToText).
 */
export function applyRulesToHtml(html, rules, bookKey) {
    if (!html || !rules) return html;
    if (typeof DOMParser !== 'undefined') {
        try {
            const doc = new DOMParser().parseFromString(
                '<!doctype html><html><head></head><body>' + html + '</body></html>',
                'text/html',
            );
            applyRulesToDomTextNodes(doc, rules, bookKey);
            return doc.body.innerHTML;
        } catch (e) {
            // fall through to tag-aware scanner
        }
    }
    const input = String(html);
    let out = '';
    let last = 0;
    let m;
    const blockedStack = [];
    const processText = (s) => (s && blockedStack.length === 0 ? applyRulesToText(s, rules, bookKey) : s);
    HTML_TOKEN_RE.lastIndex = 0;
    while ((m = HTML_TOKEN_RE.exec(input)) !== null) {
        out += processText(input.slice(last, m.index));
        const token = m[0];
        out += token;
        last = m.index + token.length;
        const tm = /^<\s*(\/?)\s*([a-zA-Z][a-zA-Z0-9:-]*)/.exec(token);
        if (tm && token.indexOf('<!--') !== 0) {
            const closing = tm[1] === '/';
            const tag = tm[2].toUpperCase();
            if (closing) {
                const at = blockedStack.lastIndexOf(tag);
                if (at >= 0) blockedStack.length = at;
            } else if (!VOID_TAGS.has(tag) && !/\/>$/.test(token)) {
                if (HTML_SKIP_TAGS.has(tag)) blockedStack.push(tag);
            }
        }
    }
    out += processText(input.slice(last));
    return out;
}

export function compilePattern(pattern, isRegex) {
    const pat = String(pattern == null ? '' : pattern);
    if (!pat || pat.length > MAX_RULE_PATTERN_LENGTH) return null;
    try {
        if (isRegex) {
            // Reject nested quantifiers such as `(a+)+` that cause catastrophic backtracking.
            if (/\((?:[^()\\]|\\.)*[+*](?:[^()\\]|\\.)*\)\s*(?:[+*]|\{[^}]*\})/.test(pat)) return null;
            let body = pat;
            const flagSet = new Set(['g']);
            const inline = /^\(\?([ims]+)\)/.exec(pat);
            if (inline) {
                for (const ch of inline[1]) flagSet.add(ch);
                body = pat.slice(inline[0].length);
            }
            if (!body) return null;
            const flags = ['g', 'i', 'm', 's'].filter((f) => flagSet.has(f)).join('');
            return new RegExp(body, flags);
        }
        return new RegExp(pat.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'), 'g');
    } catch (e) {
        return null;
    }
}

/**
 * Replacement escaping for native JS `String.prototype.replace`:
 *  - regex rules keep `$1` / `$&` / `$$` group patterns and leave `\` literal;
 *  - plain rules escape `$` as `$$` so `$` is inserted literally and keep `\` literal.
 */
export function escapeReplacement(replacement, isRegex) {
    if (!replacement) return '';
    if (isRegex) return String(replacement);
    return String(replacement).replace(/\$/g, () => '$$');
}

const ARITHMETIC_TOKEN = /\$\{([+\-*/])\s*(-?\d+(?:\.\d+)?)\s*\}/g;

/**
 * Expand `${+N}`/`${-N}`/`${*N}`/`${/N}` arithmetic (base = capture group 1) and
 * `$1`..`$99` group references for JS function replacements. Non-numeric bases,
 * non-finite results and division by zero keep the original token untouched.
 */
export function expandJsReplacement(template, groups, matchStr) {
    const g = Array.isArray(groups) ? groups : [];
    const withArithmetic = String(template == null ? '' : template).replace(
        ARITHMETIC_TOKEN,
        (token, op, numStr) => {
            const rawBase = g[0];
            if (rawBase == null || String(rawBase).trim() === '') return token;
            const base = Number(rawBase);
            const n = Number(numStr);
            if (!Number.isFinite(base) || !Number.isFinite(n)) return token;
            if (op === '/' && n === 0) return token;
            let value;
            if (op === '+') value = base + n;
            else if (op === '-') value = base - n;
            else if (op === '*') value = base * n;
            else value = base / n;
            if (!Number.isFinite(value)) return token;
            return String(Number(value.toFixed(10)));
        },
    );
    return withArithmetic.replace(/\$(\$|\d{1,2})/g, (m, key) => {
        if (key === '$') return '$';
        const idx = Number(key);
        if (idx === 0) return String(matchStr == null ? '' : matchStr);
        return g[idx - 1] == null ? '' : String(g[idx - 1]);
    });
}

/**
 * Pure index-span finder for highlight rules (never touches DOM / CFI offsets).
 */
export function findHighlightSpansInText(text, pattern, isRegex) {
    const src = String(text || '');
    const pat = String(pattern || '');
    if (!src || !pat) return [];
    const regex = compilePattern(pat, isRegex);
    if (!regex) return [];
    regex.lastIndex = 0;
    const spans = [];
    let m;
    let guard = 0;
    while ((m = regex.exec(src)) !== null && guard < 10000) {
        guard++;
        const start = m.index;
        const end = start + m[0].length;
        if (end > start) spans.push([start, end]);
        if (m[0].length === 0) regex.lastIndex++;
    }
    return spans;
}

/** Extract enabled highlight rules from wire JSON (supports desktop envelopes and book scope). */
export function highlightRules(json, bookKey) {
    return parseRules(json)
        .slice(0, MAX_RULE_ITERATIONS)
        .filter((r) => r && ruleType(r) === 'highlight' && r.enabled !== false
            && ruleScopeMatches(r, bookKey) && String(r.pattern || '').length > 0)
        .slice(0, MAX_TEXT_RULES);
}

const DEFAULT_HL_COLORS = ['#ffe58f', '#b7f0b1', '#ffc7d9', '#bde0fe', '#e3d3ff'];

/** Sanitize a highlight colour string so it can never inject CSS. */
export function highlightRuleColor(rule, index) {
    const raw = String((rule && rule.highlightColor) || '').trim();
    if (/^#[0-9a-fA-F]{3}([0-9a-fA-F]{3})?$/.test(raw)) return raw;
    if (/^rgba?\([0-9.,\s%]+\)$/.test(raw)) return raw;
    return DEFAULT_HL_COLORS[Math.abs(Number(index) || 0) % DEFAULT_HL_COLORS.length];
}
