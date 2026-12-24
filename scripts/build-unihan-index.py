#!/usr/bin/env python3
"""build-unihan-index.py — build compact offline Unihan pinyin/strokes/radical binary index.

Reads Unicode Unihan text exports (`Unihan_Readings.txt`, `Unihan_IRGSources.txt`)
and writes the `KUH1` binary format consumed by `:engine:font` `UnihanIndexCodec`:

  Header (16 bytes, big-endian):
    0..3   b'KUH1'
    4..7   version = 1 (uint32)
    8..11  record count N (uint32)
    12..15 poolOffset = 16 + 12*N (uint32)
  Records (N x 12 bytes, sorted by code point ascending):
    +0  codePoint uint32
    +4  pinyin NUL-terminated UTF-8 string offset relative to pool start (uint32; 0 = empty string)
    +8  totalStrokes uint8 (0 unknown, capped at 254)
    +9  Kangxi radical number 1..214 uint8 (0 unknown)
    +10 residualStrokes uint8
    +11 flags uint8 (bit 0 = has explicit kMandarin)
  Pool: deduplicated NUL-terminated UTF-8 strings, first entry is b'\\x00' (empty string).

Readings priority: kMandarin first, then kHanyuPinlu (frequency annotations stripped,
top readings kept up to 3), then kHanyuPinyin after `loc:...` colon list (up to 3).
For characters without any reading in Unihan (many compatibility ideographs), NFC
fold via unicodedata.normalize('NFC', ch) is used to inherit pinyin from the unified
code point when available (flag bit 0 stays 0 so the UI can show NFC provenance).

Usage:
  python -I scripts/build-unihan-index.py \
      --unihan-dir <dir-with-Unihan-txt> \
      --out android/app/src/main/assets/font/unihan_kuh1.bin
"""
import argparse
import os
import re
import struct
import sys
import unicodedata


def parse_kv_lines(path):
    for raw in open(path, encoding='utf-8'):
        if not raw.startswith('U+'):
            continue
        parts = raw.rstrip('\n').split('\t')
        if len(parts) < 3:
            continue
        cp = int(parts[0][2:], 16)
        yield cp, parts[1], parts[2]


def clean_pinlu(value):
    out = []
    for tok in value.split():
        tok = re.sub(r'\(\d+\)$', '', tok).strip()
        if tok and tok not in out:
            out.append(tok)
    return out[:3]


def parse_pinyin_field(value):
    # kHanyuPinyin format: "10028.100:zhōng,zhòng" or comma list without colon
    seg = value.split(':', 1)[1] if ':' in value else value
    out = []
    for tok in seg.split(','):
        tok = tok.strip()
        if tok and tok not in out:
            out.append(tok)
    return out[:3]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--unihan-dir', required=True)
    ap.add_argument('--out', required=True)
    args = ap.parse_args()

    data = {}
    unicode_version = 'unknown'
    header = open(os.path.join(args.unihan_dir, 'Unihan_IRGSources.txt'), encoding='utf-8').read(2048)
    m = re.search(r'Unicode Version\s+([0-9.]+)', header)
    if m:
        unicode_version = m.group(1)

    for cp, field, val in parse_kv_lines(os.path.join(args.unihan_dir, 'Unihan_IRGSources.txt')):
        rec = data.setdefault(cp, {'pinyin': '', 'strokes': 0, 'radical': 0, 'residual': 0, 'mandarin': False, 'rs_seen': False, 'pinlu': None, 'hp': None, 'mand': None})
        if field == 'kTotalStrokes':
            v = val.strip().split()[0]
            if v.isdigit():
                rec['strokes'] = min(254, int(v))
        elif field == 'kRSUnicode' and not rec['rs_seen']:
            rec['rs_seen'] = True
            first = val.strip().split()[0]
            rs = first.split('.')
            rnum = rs[0].replace("'", '').replace('"', '')
            if rnum.isdigit() and 1 <= int(rnum) <= 214:
                rec['radical'] = int(rnum)
                if len(rs) > 1 and rs[1].isdigit():
                    rec['residual'] = min(255, int(rs[1]))

    for cp, field, val in parse_kv_lines(os.path.join(args.unihan_dir, 'Unihan_Readings.txt')):
        rec = data.setdefault(cp, {'pinyin': '', 'strokes': 0, 'radical': 0, 'residual': 0, 'mandarin': False, 'rs_seen': False, 'pinlu': None, 'hp': None, 'mand': None})
        if field == 'kMandarin':
            v = val.strip()
            if v:
                rec['mand'] = v
        elif field == 'kHanyuPinlu':
            lst = clean_pinlu(val)
            if lst:
                rec['pinlu'] = lst
        elif field == 'kHanyuPinyin':
            lst = parse_pinyin_field(val)
            if lst:
                rec['hp'] = lst

    for cp, rec in data.items():
        if rec['mand']:
            rec['pinyin'] = rec['mand']
            rec['mandarin'] = True
        elif rec['pinlu']:
            rec['pinyin'] = ' '.join(rec['pinlu'])
            rec['mandarin'] = False
        elif rec['hp']:
            rec['pinyin'] = ' '.join(rec['hp'])
            rec['mandarin'] = False

    # Second pass: NFC fallback pinyin for characters without own reading (e.g. compatibility ideographs).
    inherited = 0
    for cp, rec in sorted(data.items()):
        if not rec['pinyin']:
            folded = unicodedata.normalize('NFC', chr(cp))
            if len(folded) == 1 and ord(folded) != cp:
                target = data.get(ord(folded))
                if target and target['pinyin']:
                    rec['pinyin'] = target['pinyin']
                    rec['mandarin'] = False
                    inherited += 1

    # Third pass: semantic variant reading fallback (kSemanticVariant first U+XXXX token).
    variants_path = os.path.join(args.unihan_dir, 'Unihan_Variants.txt')
    variant_links = {}
    if os.path.isfile(variants_path):
        for raw in open(variants_path, encoding='utf-8'):
            if not raw.startswith('U+') or '\tkSemanticVariant\t' not in raw:
                continue
            cp_str, _, val = raw.rstrip('\n').split('\t', 2)
            cp0 = int(cp_str[2:], 16)
            m2 = re.search(r'U\+([0-9A-Fa-f]{4,6})', val)
            if m2:
                variant_links[cp0] = int(m2.group(1), 16)
    variant_inherited = 0
    for cp, rec in sorted(data.items()):
        if not rec['pinyin']:
            target_cp = variant_links.get(cp)
            target = data.get(target_cp) if target_cp else None
            if target and target['pinyin']:
                rec['pinyin'] = target['pinyin']
                rec['mandarin'] = False
                variant_inherited += 1

    entries = [(cp, rec) for cp, rec in sorted(data.items())]

    pool = bytearray(b'\x00')
    pool_offsets = {'': 0}
    records_bin = bytearray()
    for cp, rec in entries:
        pinyin = rec['pinyin']
        if pinyin not in pool_offsets:
            pool_offsets[pinyin] = len(pool)
            pool.extend(pinyin.encode('utf-8'))
            pool.append(0)
        flags = 1 if rec['mandarin'] else 0
        records_bin.extend(struct.pack(
            '>IIBBBB',
            cp,
            pool_offsets[pinyin],
            min(254, max(0, int(rec['strokes']))),
            min(214, max(0, int(rec['radical']))),
            min(255, max(0, int(rec['residual']))),
            flags,
        ))

    n = len(entries)
    pool_offset = 16 + n * 12
    header = struct.pack('>4sIII', b'KUH1', 1, n, pool_offset)
    out_bytes = header + bytes(records_bin) + bytes(pool)

    os.makedirs(os.path.dirname(os.path.abspath(args.out)), exist_ok=True)
    with open(args.out, 'wb') as f:
        f.write(out_bytes)

    print(f'Unihan Unicode {unicode_version}: records={n}, raw_bytes={len(out_bytes)}, pool_bytes={len(pool)}, NFC-inherited pinyin={inherited}, variant-inherited={variant_inherited}')
    with_pinyin = sum(1 for _, r in entries if r['pinyin'])
    with_radical = sum(1 for _, r in entries if r['radical'])
    print(f'entries with pinyin={with_pinyin}, with radical={with_radical}')


if __name__ == '__main__':
    main()
