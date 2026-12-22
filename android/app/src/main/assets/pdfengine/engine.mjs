// engine.mjs — pdf.js engine core for the native PDF reader (P3).
//
// Why this file exists separately from index.html: the engine is the part of
// the P3 bridge that has *logic* (URL plumbing, text search, outline
// flattening, payload encoding) and therefore the part that can be wrong in
// ways a compiler cannot see. Keeping it as a dependency-free ES module lets
// `scripts/test-pdfengine.js` import it in Node with a stubbed pdfjs document
// and pin that logic without an emulator.
//
// Contract (mirrored in android/engine/pdf/.../PdfHostBridge.kt):
//   open(url, password)      -> { fingerprint, pageCount, pdfVersion,
//                                 pageWidthPt, pageHeightPt }
//   renderPage(n, widthPx, cropPx?) -> base64 PNG (no data-URL prefix)
//   reflowHtml(n, widthPx, fontScale?) -> HTML document string
//   search(query)            -> JSON string: [{ pageNumber, hits: [{ rects,
//                                 text }] }]  (shape consumed by
//                                 engine:pdf PdfSearchEngine.parseHits)
//   pageText(pageNumber)     -> plain text of one page (search/copy support)
//   thumbnail(pageNumber, widthPx?) -> base64 PNG at a small width
//   outline()                -> JSON string: [{ title, pageNumber, children }]
//                                 (shape consumed by OutlineResolver.resolve)
//   selectedRect()           -> null (see "Not supported" below)
//   paintHighlights(items)   -> false (see "Not supported" below)
//   close()                  -> void
//
// Not supported in the headless (raster) design — these are honest boundaries,
// not missing wiring:
//   * `selectedRect()` reads `window.getSelection()` from a text layer. This
//     engine never builds one: pages are rasterised to a detached canvas and
//     drawn by Compose, so there is no selectable DOM. It returns null and
//     logs. PDF annotation capture needs a different host design (P6).
//   * `paintHighlights()` paints divs into `.page-text-layer` elements, which
//     the same design never creates. It returns false and logs.

/** Payload encoding for the Kotlin bridge (see `PdfJsHostBridge.runJs`).
 *
 * The Kotlin side consumes the raw string for string results (base64 PNG,
 * outline/search JSON) and parses an object for `open`. `JSON.stringify` on a
 * string would wrap it in quotes and break both decode paths, so strings are
 * passed through verbatim. This is pinned by scripts/test-pdfengine.js.
 */
export function encodePayload(result) {
    if (typeof result === 'string') return result;
    if (result === undefined) return 'null';
    return JSON.stringify(result);
}

/** Default canvas factory: a detached DOM canvas (browser/WebView only). */
function domCanvas(width, height) {
    const canvas = document.createElement('canvas');
    canvas.width = width;
    canvas.height = height;
    return canvas;
}

/**
 * Build the engine.
 *
 * @param {object} options
 * @param {object} options.pdfjsLib  the imported pdf.mjs namespace
 * @param {function} [options.log]   (level, message) sink; defaults to no-op
 * @param {function} [options.createCanvas] (width, height) -> canvas-like,
 *   default `document.createElement('canvas')`; injectable for Node tests
 */
export function createPdfEngine(options) {
    const pdfjsLib = options.pdfjsLib;
    const log = options.log || function () {};
    const createCanvas = options.createCanvas || domCanvas;

    if (!pdfjsLib || typeof pdfjsLib.getDocument !== 'function') {
        throw new Error('pdfjsLib.getDocument is required');
    }

    let doc = null;
    let docUrl = '';
    let fingerprint = '';

    function requireDoc() {
        if (!doc) throw new Error('document not open');
        return doc;
    }

    /**
     * Open `url` — the **full** loopback URL the host exposed the file at
     * (e.g. `http://127.0.0.1:41234/__books__/x.pdf`).
     *
     * The previous implementation rebuilt the URL from the file name against a
     * hardcoded `http://127.0.0.1/` (port 80) and ignored the ephemeral port
     * the host had actually bound, so every open fetched a dead origin. The
     * host owns the URL; this function uses it verbatim.
     */
    async function open(url, password) {
        if (!url) throw new Error('open() requires the book URL');
        if (doc) close();
        docUrl = url;
        const task = pdfjsLib.getDocument({
            url,
            password: password || '',
            // Cmaps ship next to the worker; the worker URL is set by the
            // bootstrap (index.html) because it depends on the import base.
            cMapUrl: options.cMapUrl,
            cMapPacked: true,
            // Never auto-fetch pdfjs.history.json: it does not exist in an APK.
            disableAutoFetch: true,
        });
        doc = await task.promise;
        fingerprint = (doc.fingerprints && doc.fingerprints[0]) || '';
        // pdf.js does not expose page-0 metrics cheaply; the first page is the
        // best available answer and the Compose side re-reads per page.
        let widthPt = 612, heightPt = 792;
        try {
            const first = await doc.getPage(1);
            const vp = first.getViewport({ scale: 1 });
            widthPt = Math.round(vp.width);
            heightPt = Math.round(vp.height);
        } catch (e) {
            log('warn', 'page-1 viewport unavailable, using Letter: ' + e);
        }
        return {
            fingerprint,
            pageCount: doc.numPages,
            pdfVersion: '1.7',
            pageWidthPt: widthPt,
            pageHeightPt: heightPt,
        };
    }

    function pngBase64FromCanvas(canvas) {
        const dataUrl = canvas.toDataURL('image/png');
        return dataUrl.slice(dataUrl.indexOf(',') + 1);
    }

    /** Rasterise page `pageNumber` (1-based) at `targetWidthPx` → base64 PNG. */
    async function renderPage(pageNumber, targetWidthPx, cropMarginPx) {
        const d = requireDoc();
        const n = Number(pageNumber);
        if (!(n >= 1 && n <= d.numPages)) {
            throw new Error('page out of range: ' + pageNumber);
        }
        const wanted = Math.max(1, Number(targetWidthPx) || 1024);
        const page = await d.getPage(n);
        const base = page.getViewport({ scale: 1 });
        const scale = Math.max(0.01, wanted / Math.max(base.width, 1));
        const viewport = page.getViewport({ scale });
        const canvas = createCanvas(Math.floor(viewport.width), Math.floor(viewport.height));
        const ctx = canvas.getContext('2d');
        await page.render({ canvasContext: ctx, viewport }).promise;
        const crop = Math.max(0, Math.floor(Number(cropMarginPx) || 0));
        if (crop > 0 && canvas.width > crop * 2 && canvas.height > crop * 2) {
            const w = canvas.width - crop * 2;
            const h = canvas.height - crop * 2;
            const trimmed = createCanvas(w, h);
            const tctx = trimmed.getContext('2d');
            if (tctx && typeof tctx.drawImage === 'function') {
                tctx.drawImage(canvas, crop, crop, w, h, 0, 0, w, h);
            }
            return pngBase64FromCanvas(trimmed);
        }
        return pngBase64FromCanvas(canvas);
    }

    function escapeHtml(text) {
        return String(text)
            .replace(/&/g, '&amp;')
            .replace(/</g, '&lt;')
            .replace(/>/g, '&gt;')
            .replace(/"/g, '&quot;');
    }

    /**
     * Build a simple reflow document from pdf.js text items (one page).
     * Grouping is by approximate baseline Y; cross-item matches are not merged.
     */
    async function reflowHtml(pageNumber, targetWidthPx, fontScale) {
        const d = requireDoc();
        const n = Number(pageNumber);
        if (!(n >= 1 && n <= d.numPages)) {
            throw new Error('page out of range: ' + pageNumber);
        }
        const width = Math.max(240, Number(targetWidthPx) || 720);
        const scale = Math.max(0.7, Math.min(2.5, Number(fontScale) || 1));
        const fontPx = Math.max(12, Math.min(32, (width / 64) * scale));
        const page = await d.getPage(n);
        const content = await page.getTextContent();
        const items = (content && content.items) || [];
        // Lines: bucket items by approximate baseline Y. A paragraph break is
        // a line whose leading exceeds ~1.6x the running line height (the
        // Readest-style heuristic): those start a NEW <p> instead of joining.
        const lines = [];
        let currentY = null;
        let currentLeading = 0;
        let bucket = [];
        const sorted = items.slice().sort((a, b) => {
            const ya = (a.transform && a.transform[5]) || 0;
            const yb = (b.transform && b.transform[5]) || 0;
            if (yb !== ya) return yb - ya;
            const xa = (a.transform && a.transform[4]) || 0;
            const xb = (b.transform && b.transform[4]) || 0;
            return xa - xb;
        });
        const flush = () => {
            if (bucket.length) lines.push(bucket.join(' '));
            bucket = [];
        };
        for (const item of sorted) {
            const str = (item.str || '').trim();
            if (!str) continue;
            const y = (item.transform && item.transform[5]) || 0;
            if (currentY === null) {
                bucket = [str];
                currentY = y;
                continue;
            }
            const gap = Math.abs(y - currentY);
            if (gap <= 4) {
                bucket.push(str);
                // Track the dominant leading from consecutive line buckets.
                if (bucket.length === 1 && gap > currentLeading * 0.5) {
                    currentLeading = currentLeading ? (currentLeading + gap) / 2 : gap;
                }
            } else if (currentLeading > 0 && gap > currentLeading * 1.6) {
                // Paragraph break: noticeably larger gap than the body leading.
                flush();
                bucket = [str];
                currentY = y;
            } else {
                flush();
                bucket = [str];
                currentLeading = currentLeading || gap;
                currentY = y;
            }
        }
        flush();
        if (!lines.length) {
            // Scanned page (image-only): an explicit marker the host can
            // detect instead of guessing from a generic failure.
            return (
                '<!DOCTYPE html><html data-reflow-empty="1"><head><meta charset="utf-8">' +
                '<style>body{font-family:Georgia,serif;margin:16px;color:#222;background:#fafafa}' +
                '</style></head><body><p><em>(no extractable text on this page)</em></p>' +
                '</body></html>'
            );
        }
        const body = lines.map((line) => '<p>' + escapeHtml(line) + '</p>').join('\n');
        return (
            '<!DOCTYPE html><html><head><meta charset="utf-8">' +
            '<meta name="viewport" content="width=device-width,initial-scale=1">' +
            '<style>body{font-family:Georgia,serif;font-size:' + fontPx +
            'px;line-height:1.55;margin:16px;color:#222;background:#fafafa}' +
            'p{margin:0.65em 0}</style></head><body>' + body + '</body></html>'
        );
    }

    /**
     * Full-document text search.
     *
     * Walks `getTextContent()` per page — **not** a DOM text layer, which this
     * design never builds (the previous implementation scanned
     * `.page-text-layer` elements that did not exist, so it could only ever
     * return zero hits).
     *
     * Rectangles come from each matching item's text matrix (`transform`), so
     * they are in PDF user space (points, origin bottom-left) as
     * `PdfSearchEngine` documents. Matches split across two text items are not
     * joined (documented limitation).
     */
    async function search(query) {
        const d = requireDoc();
        const needle = String(query == null ? '' : query).trim().toLowerCase();
        if (!needle) return '[]';
        const pages = [];
        for (let p = 1; p <= d.numPages; p++) {
            const page = await d.getPage(p);
            const content = await page.getTextContent();
            const items = (content && content.items) || [];
            const pageText = items.map((i) => i.str || '').join(' ').trim();
            if (!pageText) continue;
            const hits = [];
            for (const item of items) {
                const text = item.str || '';
                if (!text) continue;
                if (text.toLowerCase().indexOf(needle) < 0) continue;
                const t = item.transform || [1, 0, 0, 1, 0, 0];
                const width = Math.abs((item.width || 0) * (t[0] || 1)) || 1;
                const height = Math.abs((item.height || 0) * (t[3] || 1)) || 1;
                hits.push({
                    rects: [{ x: t[4] || 0, y: t[5] || 0, width, height }],
                    text: pageText,
                });
            }
            if (hits.length > 0) pages.push({ pageNumber: p, hits });
        }
        return JSON.stringify(pages);
    }

    /**
     * Extract the plain text of one page (1-based) for copying and
     * search-result snippets. Lines are grouped by approximate baseline (same
     * heuristic as reflowHtml, without the HTML wrapper); an image-only
     * (scanned) page yields an empty string rather than throwing.
     */
    async function pageText(pageNumber) {
        const d = requireDoc();
        const n = Number(pageNumber);
        if (!(n >= 1 && n <= d.numPages)) {
            throw new Error('page out of range: ' + pageNumber);
        }
        const page = await d.getPage(n);
        const content = await page.getTextContent();
        const items = (content && content.items) || [];
        const sorted = items
            .filter((item) => item && String(item.str || '').trim())
            .slice()
            .sort((a, b) => {
                const ya = (a.transform && a.transform[5]) || 0;
                const yb = (b.transform && b.transform[5]) || 0;
                if (yb !== ya) return yb - ya;
                const xa = (a.transform && a.transform[4]) || 0;
                const xb = (b.transform && b.transform[4]) || 0;
                return xa - xb;
            });
        const lines = [];
        let currentY = null;
        let bucket = [];
        const flush = () => {
            if (bucket.length) lines.push(bucket.join(' '));
            bucket = [];
        };
        for (const item of sorted) {
            const str = String(item.str || '').trim();
            const y = (item.transform && item.transform[5]) || 0;
            if (currentY === null) {
                currentY = y;
                bucket = [str];
            } else if (Math.abs(y - currentY) <= 2.5) {
                bucket.push(str);
            } else {
                flush();
                currentY = y;
                bucket = [str];
            }
        }
        flush();
        return lines.join('\n');
    }

    /**
     * Low-resolution page preview for the thumbnail strip. Delegates to the
     * same raster path as renderPage (so crop/scale behaviour matches), with
     * the width clamped to a thumbnail-friendly range.
     */
    async function thumbnail(pageNumber, widthPx) {
        const wanted = Math.max(40, Math.min(320, Number(widthPx) || 120));
        return renderPage(pageNumber, wanted, 0);
    }

    /**
     * Resolve the outline tree to `{title, pageNumber, children}` with
     * **1-based** page numbers, resolving pdf.js's `dest` (a name or a raw
     * `[pageRef, ...]` array) through the document proxy — the Kotlin
     * `OutlineResolver` deliberately does not do this and expects it done here.
     * Entries whose destination cannot be resolved keep `pageNumber: 0`, which
     * the Kotlin side renders as "unresolved" rather than dropping.
     */
    async function outline() {
        const d = requireDoc();
        let raw = null;
        try {
            raw = await d.getOutline();
        } catch (e) {
            log('warn', 'getOutline failed: ' + e);
            return '[]';
        }
        return JSON.stringify(await flatten(raw, d));
    }

    async function flatten(items, d) {
        if (!items || !items.length) return [];
        const out = [];
        for (const item of items) {
            let pageNumber = 0;
            try {
                if (item.dest) {
                    const dest = typeof item.dest === 'string'
                        ? await d.getDestination(item.dest)
                        : item.dest;
                    if (dest && dest[0]) pageNumber = (await d.getPageIndex(dest[0])) + 1;
                }
            } catch (e) {
                pageNumber = 0; // unresolved: kept, rendered disabled by the host
            }
            out.push({
                title: item.title || '(untitled)',
                pageNumber,
                children: await flatten(item.items, d),
            });
        }
        return out;
    }

    /** Not supported: the host rasterises pages, so there is no DOM selection. */
    function selectedRect() {
        log('warn', 'selectedRect: unsupported in the raster host (no text layer)');
        return null;
    }

    /** Not supported: there is no `.page-text-layer` to paint into. */
    function paintHighlights() {
        log('warn', 'paintHighlights: unsupported in the raster host (no text layer)');
        return false;
    }

    function close() {
        if (doc) {
            try {
                doc.destroy();
            } catch (e) {
                log('warn', 'destroy failed: ' + e);
            }
            doc = null;
        }
        docUrl = '';
    }

    return {
        open,
        renderPage,
        reflowHtml,
        pageText,
        thumbnail,
        search,
        outline,
        selectedRect,
        paintHighlights,
        close,
        get isOpen() { return doc !== null; },
        get url() { return docUrl; },
        get pageCount() { return doc ? doc.numPages : 0; },
    };
}

/** Method table used by the `window.__koodoPdf.call` shim in index.html. */
export const METHODS = [
    'open',
    'renderPage',
    'reflowHtml',
    'pageText',
    'thumbnail',
    'search',
    'outline',
    'selectedRect',
    'paintHighlights',
    'close',
];

/**
 * Dispatch one bridge call and report the result through `host`.
 *
 * The call is answered exactly once: a success payload, or `(payload='')` plus
 * the error message, which `PdfJsHostBridge.runJs` turns into a thrown
 * `RuntimeException("PDF engine: …")`.
 */
export async function dispatch(engine, callId, method, args, host) {
    try {
        if (METHODS.indexOf(method) < 0) throw new Error('unknown method: ' + method);
        const result = await engine[method].apply(engine, args || []);
        host.onResult(callId, encodePayload(result), null);
    } catch (err) {
        const message = String((err && err.message) || err);
        // The Kotlin side discards nothing anymore, but a log line here makes
        // the failure visible in logcat AND the in-app log screen without
        // waiting for a chromium console hook.
        try { host.onLog('error', method + ' failed: ' + message); } catch (e) {}
        host.onResult(callId, '', message);
    }
}
