// text-rules.mjs — desktop-compatible text replacement (mirrors TextRuleEngine.kt).

/**
 * @typedef {{ id?: string, pattern?: string, replacement?: string, enabled?: boolean,
 *             isRegex?: boolean, matchType?: string, type?: string }} TextRuleWire
 */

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
 * @param {string} text
 * @param {TextRuleWire[]} rules
 * @returns {string}
 */
export function applyRulesToText(text, rules) {
    if (!text || !rules || !rules.length) return text;
    let current = text;
    for (const rule of rules) {
        if (rule.enabled === false) continue;
        const type = ruleType(rule);
        if (type === 'highlight') continue;
        const pattern = String(rule.pattern || '');
        if (!pattern) continue;
        const regex = compilePattern(pattern, isRegexRule(rule));
        if (!regex) continue;
        const replacement = type === 'delete' ? '' : String(rule.replacement || '');
        try {
            current = current.replace(regex, escapeReplacement(replacement, isRegexRule(rule)));
        } catch (e) {
            // skip invalid replacement
        }
    }
    return current;
}

/**
 * Strip script/style then apply rules to text nodes in a simple HTML string.
 * @param {string} html
 * @param {TextRuleWire[]} rules
 * @returns {string}
 */
export function applyRulesToHtml(html, rules) {
    if (!html || !rules || !rules.length) return html;
    if (typeof DOMParser !== 'undefined') {
        try {
            const doc = new DOMParser().parseFromString(
                '<!doctype html><html><head></head><body>' + html + '</body></html>',
                'text/html',
            );
            const walk = (node) => {
                if (!node) return;
                if (node.nodeType === 3) {
                    node.textContent = applyRulesToText(node.textContent || '', rules);
                    return;
                }
                if (node.nodeType !== 1) return;
                const tag = node.tagName && node.tagName.toLowerCase();
                if (tag === 'script' || tag === 'style') return;
                for (let i = 0; i < node.childNodes.length; i++) walk(node.childNodes[i]);
            };
            walk(doc.body);
            return doc.body.innerHTML;
        } catch (e) {
            // fall through
        }
    }
    return applyRulesToText(html, rules);
}

function compilePattern(pattern, isRegex) {
    try {
        if (isRegex) return new RegExp(pattern, 'g');
        return new RegExp(pattern.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'), 'g');
    } catch (e) {
        return null;
    }
}

function escapeReplacement(replacement, isRegex) {
    if (!replacement) return '';
    if (isRegex) return replacement.replace(/\\/g, '\\\\');
    return replacement.replace(/\\/g, '\\\\').replace(/\$/g, '$$');
}

/**
 * Pure index-span finder for highlight rules (never touches DOM / CFI offsets).
 * @param {string} text
 * @param {string} pattern
 * @param {boolean} isRegex
 * @returns {Array<[number, number]>}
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

/** Extract enabled highlight rules from wire JSON (supports desktop envelopes). */
export function highlightRules(json) {
    return parseRules(json).filter((r) => r && ruleType(r) === 'highlight' && r.enabled !== false && String(r.pattern || ''));
}

const DEFAULT_HL_COLORS = ['#ffe58f', '#b7f0b1', '#ffc7d9', '#bde0fe', '#e3d3ff'];

/** Sanitize a highlight colour string so it can never inject CSS. */
export function highlightRuleColor(rule, index) {
    const raw = String((rule && rule.highlightColor) || '').trim();
    if (/^#[0-9a-fA-F]{3}([0-9a-fA-F]{3})?$/.test(raw)) return raw;
    if (/^rgba?\([0-9.,\s%]+\)$/.test(raw)) return raw;
    return DEFAULT_HL_COLORS[Math.abs(Number(index) || 0) % DEFAULT_HL_COLORS.length];
}
