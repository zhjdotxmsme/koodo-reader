// text-decode.mjs — byte-accurate TXT/MD/HTML text decoding for the WebView host.
//
// `Blob.text()` (what the browser Fetch API returns) ALWAYS decodes as UTF-8, so
// a GB18030 / GBK TXT turned every multi-byte Chinese and four-byte rare-Han
// sequence into U+FFFD before Foliate ever saw it. This pure ES module decodes
// from raw bytes instead:
//   1. BOM (UTF-8 / UTF-16LE / UTF-16BE / UTF-32LE / UTF-32BE);
//   2. Strict UTF-8 validation over the ENTIRE buffer (never a fixed byte probe
//      that can slice a four-byte UTF-8 rare character in half);
//   3. Structural GB18030 four-byte detection (mirrors Kotlin CharsetDetector:
//      `81..FE 30..39 81..FE 30..39` never occurs in legal GBK/Big5/SJIS/EUC-KR);
//   4. Legacy CJK candidates (gb18030 two-byte GBK subset, big5, shift_jis,
//      euc-kr) scored by byte-pair legality, unmappable replacements and
//      script/usage signals (Han vs kana vs Hangul, plus a small simplified /
//      traditional marker tally to break GBK/Big5 ties).
//
// Keep free of DOM APIs so `scripts/test-foliate-txt-encoding.js` runs in Node.

const PROBE_LIMIT = 65536;

const isGbkTrail = (b) => (b >= 0x40 && b <= 0x7e) || (b >= 0x80 && b <= 0xfe);
const isBig5Trail = (b) => (b >= 0x40 && b <= 0x7e) || (b >= 0xa1 && b <= 0xfe);
const isSjisLead = (b) => (b >= 0x81 && b <= 0x9f) || (b >= 0xe0 && b <= 0xfc);
const isSjisTrail = (b) => (b >= 0x40 && b <= 0x7e) || (b >= 0x80 && b <= 0xfc);
const isEucKrTrail = (b) =>
    (b >= 0x41 && b <= 0x5a) || (b >= 0x61 && b <= 0x7a) || (b >= 0x81 && b <= 0xfe);

function toUint8(input) {
    if (input instanceof Uint8Array) return input;
    if (input instanceof ArrayBuffer) return new Uint8Array(input);
    if (ArrayBuffer.isView(input)) {
        return new Uint8Array(input.buffer, input.byteOffset, input.byteLength);
    }
    return new Uint8Array(input || 0);
}

/**
 * Scans with GB18030's state machine (ASCII, 2-byte GBK, 4-byte GB18030).
 * A trailing partial sequence cut by the probe window is reported via
 * `completeByteLength` rather than counted as corruption (same rule as Kotlin).
 */
export function analyzeGb18030Bytes(input, maxBytes = PROBE_LIMIT) {
    const all = toUint8(input);
    const n = Math.min(all.length, maxBytes);
    let i = 0;
    let fourByteCount = 0;
    let twoByteCount = 0;
    let invalidCount = 0;
    while (i < n) {
        const b0 = all[i];
        if (b0 < 0x80) {
            i++;
            continue;
        }
        if (b0 >= 0x81 && b0 <= 0xfe) {
            if (i + 1 >= n) break; // truncated lead at window end
            const b1 = all[i + 1];
            if (b1 >= 0x30 && b1 <= 0x39) {
                if (i + 3 >= n) {
                    if (i + 2 >= n || (all[i + 2] >= 0x81 && all[i + 2] <= 0xfe)) {
                        return { fourByteCount, twoByteCount, invalidCount, completeByteLength: i };
                    }
                }
                if (i + 3 < n) {
                    const b2 = all[i + 2];
                    const b3 = all[i + 3];
                    if (b2 >= 0x81 && b2 <= 0xfe && b3 >= 0x30 && b3 <= 0x39) {
                        fourByteCount++;
                        i += 4;
                        continue;
                    }
                }
                invalidCount++;
                i += 2;
                continue;
            }
            if (isGbkTrail(b1)) {
                twoByteCount++;
                i += 2;
                continue;
            }
            invalidCount++;
            i++;
        } else {
            invalidCount++;
            i++;
        }
    }
    return {
        fourByteCount,
        twoByteCount,
        invalidCount,
        completeByteLength: Math.min(i, n),
    };
}

// High-frequency simplified-only vs traditional-only characters (common prose
// markers; breaks ties when Big5 and GBK accept the same byte pairs). These are
// plain Unicode literals, no external table needed.
const SIMP_MARKERS = new Set(Array.from('的一是不了在人有我他这个们中来上大为和国地到以说时要就出会可也你对生学经同现机分动面起'));
const TRAD_MARKERS = new Set(Array.from('國學體見長發說話時會這們來愛車馬門問間開關龍鳳點線廣風雲電話語詞讀圖館歷經論測試繼續閱讀麗鳥兒樹聲'));

// Top ~650 common Chinese characters (standard literacy vocabulary in both
// simplified and traditional orthographies, written out directly). Genuine
// Chinese prose draws heavily from this set; bytes of Japanese SJIS or Korean
// EUC-KR misdecoded as GBK produce strings of rare, non-prose Han characters
// (`戞堦復擔杮岅偺…`, `茄俺父栏…`) that miss this set almost entirely.
const COMMON_HAN = new Set(Array.from(
    '的一是不了人我在有他這個們中來上大為和國地到以說時要就出會可也你對生能而子那得於著下自之年過發後作里用道行所然家種事成方多經么去法學如都同現當沒動面起看定天分還進好小部其些主樣理心她本前開但因只從想實日軍者意無力它與長把機十民第公此已工使情明性知全三又關點正業外將兩高間由問很最重並物手戰向頭文體政美相見被利什二等產或新己制身果加西斯月話合回特代內信表化老給世位次度門任常先海通教兒原東聲提立及比員解水名真論處走義各入幾口認條平系氣題活爾更別打女變四神總何電數安少報才結反受目太量再感建務做接必場件計管期市直德資命山金指克許統區保至隊形社便空決治展馬科司五基眼書非則聽白卻界達光放強即像難且權思王象完設式色路記南品住告類求據程北邊死張該交規萬取拉格望覺術領共確傳師觀清今切院讓識候帶導爭運笑飛風步改收根幹造言聯持組每濟車親極林服快辦議往元英士證近失轉夫令準布始怎呢存未遠叫臺單影具羅字愛擊流備兵連調深商算質團集百需價花黨華城石級整府離況亞請技際約示復病息究線似官火斷精滿支視消越器容照須九增研寫稱企八功嗎包片史委乎查輕易早曾除農找裝廣顯吧阿李標談吃圖念六引歷首醫局突專費號盡另周較注語僅考落青隨選列武紅響雖推勢參希古眾構房半節土投某案黑維革劃敵陳律足態護七興派孩驗責營星夠章音跟志底站嚴巴例防族供效續施留講型料終答緊黃絕奇察母京段依批群項故按河米圍江織害鬥雙境客紀采舉殺攻父蘇密低朝友訴止細願千值仍男錢破網熱助倒育屬坐帝限船臉職速刻樂否剛威毛率牛綠討印貝朱付陣女士薄福其餘券誰根菜借景風雲電話語詞讀圖館歷經論測試繼續閱讀麗鳥兒樹聲書學習國體見長發說話時會這們來愛車馬門問間開關龍點線廣風雲電話語詞讀圖館歷經論測試繼續閱讀麗鳥兒樹聲學國漢語詞彙測試標題章節內容說明文件格式編碼字元顯示閱讀器'
));

function isHanCodePoint(cp) {
    return (cp >= 0x4e00 && cp <= 0x9fff)
        || (cp >= 0x3400 && cp <= 0x4dbf)
        || (cp >= 0x20000 && cp <= 0x323af)
        || (cp >= 0xf900 && cp <= 0xfaff);
}

const LEGACY_LAYOUTS = [
    {
        label: 'gb18030',
        charset: 'gb18030',
        isLead: (b) => b >= 0x81 && b <= 0xfe,
        isTrail: isGbkTrail,
        halfwidth: false,
    },
    {
        label: 'big5',
        charset: 'big5',
        isLead: (b) => b >= 0x81 && b <= 0xfe,
        isTrail: isBig5Trail,
        halfwidth: false,
    },
    {
        label: 'shift_jis',
        charset: 'shift_jis',
        isLead: isSjisLead,
        isTrail: isSjisTrail,
        halfwidth: true,
    },
    {
        label: 'euc-kr',
        charset: 'euc-kr',
        isLead: (b) => b >= 0x81 && b <= 0xfe,
        isTrail: isEucKrTrail,
        halfwidth: false,
    },
];

function scoreLegacy(layout, sample) {
    const n = sample.length;
    let i = 0;
    let pairs = 0;
    let legalBytes = 0;
    let violations = 0;
    let informativeBytes = 0;
    while (i < n) {
        const b = sample[i];
        if (b < 0x80) {
            if (b !== 0 && b !== 0x0a && b !== 0x0d && b !== 0x20 && b !== 0x09) informativeBytes++;
            legalBytes++;
            i++;
            continue;
        }
        informativeBytes++;
        if (layout.halfwidth && b >= 0xa1 && b <= 0xdf) {
            legalBytes++;
            i++;
            continue;
        }
        if (!layout.isLead(b) || i + 1 >= n) {
            violations++;
            i++;
            continue;
        }
        const b1 = sample[i + 1];
        if (b1 >= 0x80 && b1 !== 0x0a && b1 !== 0x0d) informativeBytes++;
        if (layout.isTrail(b1)) {
            pairs++;
            legalBytes += 2;
            i += 2;
        } else {
            violations++;
            i++;
        }
    }

    // `i` may have overshot n by 1 on a trailing odd byte; keep complete prefix.
    const completeEnd = Math.min(i, n);
    let decoded = '';
    try {
        decoded = new TextDecoder(layout.label, { fatal: false }).decode(sample.subarray(0, completeEnd));
    } catch (e) {
        return { charset: layout.charset, confidence: 0, pairs: 0 };
    }

    let totalCp = 0;
    let replacements = 0;
    let nonAscii = 0;
    let han = 0;
    let kana = 0;
    let hangul = 0;
    let common = 0;
    let simp = 0;
    let trad = 0;
    for (const ch of decoded) {
        totalCp++;
        const cp = ch.codePointAt(0);
        if (ch === '\uFFFD') {
            replacements++;
            continue;
        }
        if (cp > 0x7f) nonAscii++;
        if (isHanCodePoint(cp)) {
            han++;
            if (COMMON_HAN.has(ch)) common++;
            if (SIMP_MARKERS.has(ch)) simp++;
            if (TRAD_MARKERS.has(ch)) trad++;
        } else if (cp >= 0x3040 && cp <= 0x30ff) {
            kana++;
        } else if (cp >= 0xac00 && cp <= 0xd7a3) {
            hangul++;
        }
    }

    const total = Math.max(1, n);
    const structure = legalBytes / total;
    const mappedRatio = Math.max(0, Math.min(1, 1 - replacements / Math.max(1, totalCp)));
    const pairDensity = Math.min(1, (pairs * 2) / total);
    const nonAsciiChars = Math.max(1, nonAscii);
    const hanRatio = han / nonAsciiChars;
    const kanaRatio = kana / nonAsciiChars;
    const hangulRatio = hangul / nonAsciiChars;
    const commonRatio = common / Math.max(1, han);
    const commonScore = Math.min(1, commonRatio * 1.7);

    let lang;
    if (layout.charset === 'gb18030') {
        const simpSignal = Math.max(-0.10, Math.min(0.10, (simp - trad) / Math.max(8, han)));
        lang = (0.35 * hanRatio + 0.65 * commonScore)
            * (1 - Math.min(1, kanaRatio * 10)) * (1 - Math.min(1, hangulRatio * 10)) + simpSignal;
    } else if (layout.charset === 'big5') {
        const tradSignal = Math.max(-0.10, Math.min(0.10, (trad - simp) / Math.max(8, han)));
        lang = (0.35 * hanRatio + 0.65 * commonScore)
            * (1 - Math.min(1, kanaRatio * 10)) * (1 - Math.min(1, hangulRatio * 10)) + tradSignal;
    } else if (layout.charset === 'shift_jis') {
        lang = Math.min(1, kanaRatio * 2.2) * 0.85 + Math.min(1, hanRatio + kanaRatio) * 0.15;
    } else {
        lang = Math.min(1, hangulRatio * 1.6);
    }
    lang = Math.max(0, Math.min(1, lang));

    let confidence = 0.25 * structure + 0.30 * mappedRatio + 0.35 * lang + 0.10 * pairDensity;
    if (pairs === 0) confidence = Math.min(confidence, 0.30);
    if (informativeBytes > 0 && violations > informativeBytes / 10) confidence *= 0.55;

    return {
        charset: layout.charset,
        confidence: Math.max(0, Math.min(0.99, confidence)),
        pairs,
    };
}

/**
 * Detect the encoding of raw bytes. Returned `charset` is a WHATWG TextDecoder
 * label (or `'utf-32le'` / `'utf-32be'`, decoded manually in [decodeTextBuffer]),
 * and `bomBytes` is the byte-order-mark length to strip.
 */
export function detectTextCharset(input, maxProbeBytes = PROBE_LIMIT) {
    const bytes = toUint8(input);
    const n = bytes.length;
    if (n === 0) return { charset: 'utf-8', bomBytes: 0 };

    if (n >= 4 && bytes[0] === 0xff && bytes[1] === 0xfe && bytes[2] === 0 && bytes[3] === 0) {
        return { charset: 'utf-32le', bomBytes: 4 };
    }
    if (n >= 4 && bytes[0] === 0 && bytes[1] === 0 && bytes[2] === 0xfe && bytes[3] === 0xff) {
        return { charset: 'utf-32be', bomBytes: 4 };
    }
    if (n >= 3 && bytes[0] === 0xef && bytes[1] === 0xbb && bytes[2] === 0xbf) {
        return { charset: 'utf-8', bomBytes: 3 };
    }
    if (n >= 2 && bytes[0] === 0xff && bytes[1] === 0xfe) {
        return { charset: 'utf-16le', bomBytes: 2 };
    }
    if (n >= 2 && bytes[0] === 0xfe && bytes[1] === 0xff) {
        return { charset: 'utf-16be', bomBytes: 2 };
    }

    // Whole-buffer strict UTF-8: never misclassifies a UTF-8 rare-character book
    // just because byte 4096 (or 65536) landed inside a surrogate-pair sequence.
    try {
        new TextDecoder('utf-8', { fatal: true }).decode(bytes);
        return { charset: 'utf-8', bomBytes: 0 };
    } catch (e) {
        // fall through to legacy detection
    }

    const probe = bytes.subarray(0, Math.min(n, Math.max(256, maxProbeBytes)));
    const gb = analyzeGb18030Bytes(probe, probe.length);
    if (gb.fourByteCount >= 1 && gb.invalidCount === 0 && gb.completeByteLength >= 4) {
        return { charset: 'gb18030', bomBytes: 0 };
    }

    const scored = LEGACY_LAYOUTS.map((layout) => scoreLegacy(layout, probe))
        .sort((a, b) => b.confidence - a.confidence);
    const best = scored[0];
    if (best && best.confidence >= 0.5 && best.pairs >= 2) {
        return { charset: best.charset, bomBytes: 0 };
    }
    return { charset: 'utf-8', bomBytes: 0 };
}

function decodeUtf32(bytes, littleEndian) {
    const parts = [];
    let chunk = [];
    const len = bytes.length - (bytes.length % 4);
    for (let i = 0; i < len; i += 4) {
        const cp = littleEndian
            ? (bytes[i] | (bytes[i + 1] << 8) | (bytes[i + 2] << 16) | (bytes[i + 3] << 24)) >>> 0
            : ((bytes[i] << 24) | (bytes[i + 1] << 16) | (bytes[i + 2] << 8) | bytes[i + 3]) >>> 0;
        const safe = cp > 0x10ffff || (cp >= 0xd800 && cp <= 0xdfff) ? 0xfffd : cp;
        chunk.push(safe);
        if (chunk.length >= 4096) {
            parts.push(String.fromCodePoint.apply(null, chunk));
            chunk = [];
        }
    }
    if (chunk.length) parts.push(String.fromCodePoint.apply(null, chunk));
    return parts.join('');
}

/** Decode raw bytes to a JavaScript string. Never throws on malformed input. */
export function decodeTextBuffer(input) {
    const bytes = toUint8(input);
    const { charset, bomBytes } = detectTextCharset(bytes);
    const body = bomBytes > 0 ? bytes.subarray(bomBytes) : bytes;
    if (charset === 'utf-32le') return { text: decodeUtf32(body, true), charset };
    if (charset === 'utf-32be') return { text: decodeUtf32(body, false), charset };
    try {
        return { text: new TextDecoder(charset, { fatal: false }).decode(body), charset };
    } catch (e) {
        return { text: new TextDecoder('utf-8', { fatal: false }).decode(body), charset: 'utf-8' };
    }
}
