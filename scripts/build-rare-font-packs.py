#!/usr/bin/env python3
"""build-rare-font-packs.py — build pre-subset rare-CJK differential font slices + manifest.

Personal self-use pack builder. Each slice comes from ONE source font (never merges
different fonts into one font file), subsets to ~256 disjoint code points without
hinting and with OpenType layout closure disabled (so glyph count stays ~256 and
each slice is a tiny standalone TTF ~40–80 KB). After saving, re-opens the subset
with fontTools and computes `ranges`, CSS `unicode-range` and sha256 from the
REAL subset cmap (never from the request list).

Sources (defaults on Windows, overridable with CLI flags; ranges are disjoint so
slice code-point intervals never overlap across the pack):
  - simsun      (`simsun.ttc` face 0):  Ext A `0x3400..0x4DBF` + Compat `0xF900..0xFAFF`
  - simsun-extb (`simsunb.ttf`):        Ext B–F `0x20000..0x2EBEF`
  - simsun-extg (`SimsunExtG.ttf`):     Ext I/G/H `0x2EBF0..0x3347F`

Output directory layout (suitable for any static HTTP server):
  manifest.json
  slices/s0000.ttf ...

Usage:
  python -I scripts/build-rare-font-packs.py \
      --out android/build/rare-font-packs --slice-size 256
"""
import argparse
import hashlib
import io
import json
import os
import sys
import time

from fontTools import subset
from fontTools.ttLib import TTFont


def ranges_of_sorted_cps(cps):
    if not cps:
        return []
    out = []
    s = cps[0]
    prev = cps[0]
    for c in cps[1:]:
        if c == prev + 1:
            prev = c
        else:
            out.append((s, prev))
            s = c
            prev = c
    out.append((s, prev))
    return out


def css_unicode_range(intervals):
    parts = []
    for s, e in intervals:
        if s == e:
            parts.append('U+%X' % s)
        else:
            parts.append('U+%X-%X' % (s, e))
    return ', '.join(parts)


def subset_uvs_count(font):
    try:
        cmap_table = font['cmap']
    except Exception:
        return 0
    for st in cmap_table.tables:
        if st.format == 14:
            uvs = getattr(st, 'uvsDict', {}) or {}
            total = 0
            for vs, entries in uvs.items():
                for base, gname in entries:
                    total += 1
            return total
    return 0


def build_source_slices(src_cfg, src_bytes, out_dir, start_ordinal, slice_size, pack_id, stats):
    font_number = src_cfg['ttc_index']
    probe = TTFont(io.BytesIO(src_bytes), fontNumber=font_number, lazy=True)
    cmap = probe.getBestCmap() or {}
    lo1, hi1 = src_cfg['ranges'][0]
    target = sorted(
        cp for cp in cmap.keys()
        if any(lo <= cp <= hi for lo, hi in src_cfg['ranges'])
        and cmap.get(cp) != '.notdef'
        and 0 <= cp <= 0x10FFFF
        and cp != 0xFFFF
    )
    probe.close()

    slices = []
    t0 = time.time()
    for offset in range(0, len(target), slice_size):
        chunk = target[offset:offset + slice_size]
        ordinal = start_ordinal + len(slices)
        sid = 's%04d' % ordinal

        font = TTFont(
            io.BytesIO(src_bytes),
            fontNumber=font_number,
            lazy=True,
            recalcTimestamp=False,
        )
        opts = subset.Options()
        opts.hinting = False
        opts.layout_features = []      # avoid GSUB closure dragging unrelated glyphs in
        opts.name_IDs = [0, 1, 2, 3, 4, 5, 6]
        opts.name_languages = [0x409]
        opts.notdef_glyph = True
        opts.notdef_outline = True
        opts.recommended_glyphs = False

        sub = subset.Subsetter(opts)
        sub.populate(unicodes=chunk)
        sub.subset(font)

        # Rename internal family/full/ps names uniquely per slice (avoids font-cache collisions).
        fam = 'KFRare-%s-%s' % (pack_id[:16], sid)
        ps = ('KFRare%s%s' % (pack_id[:10], sid)).replace('-', '').replace('_', '')[:60]
        name_tbl = font['name']
        for nid in (1, 4, 16):
            name_tbl.setName(fam, nid, 3, 1, 0x409)
        name_tbl.setName(ps, 6, 3, 1, 0x409)
        name_tbl.setName(fam, 1, 1, 0, 0)
        name_tbl.setName(ps, 6, 1, 0, 0)

        buf = io.BytesIO()
        font.save(buf)
        data = buf.getvalue()
        font.close()

        # Re-open saved subset and verify real cmap / numGlyphs before recording manifest.
        chk = TTFont(io.BytesIO(data), lazy=True)
        rcmap = chk.getBestCmap() or {}
        actual_cps = sorted(
            cp for cp, g in rcmap.items()
            if g and g != '.notdef' and cp != 0xFFFF and 0 <= cp <= 0x10FFFF
        )
        num_glyphs = chk['maxp'].numGlyphs
        uvs_count = subset_uvs_count(chk)
        chk.close()

        missing_requested = set(chunk) - set(actual_cps)
        if missing_requested:
            raise RuntimeError('slice %s missing requested code points after subset: %s' % (
                sid, [hex(x) for x in sorted(missing_requested)[:10]]))
        if num_glyphs > 65535:
            raise RuntimeError('slice %s exceeds 65535 glyph limit: %d' % (sid, num_glyphs))

        intervals = ranges_of_sorted_cps(actual_cps)
        rel_path = 'slices/%s.ttf' % sid
        abs_path = os.path.join(out_dir, 'slices', '%s.ttf' % sid)
        os.makedirs(os.path.dirname(abs_path), exist_ok=True)
        with open(abs_path, 'wb') as f:
            f.write(data)

        slices.append({
            'id': sid,
            'path': rel_path,
            'bytes': len(data),
            'sha256': hashlib.sha256(data).hexdigest(),
            'format': 'ttf',
            'sourceFontId': src_cfg['id'],
            'unicodeRange': css_unicode_range(intervals),
            'ranges': [[a, b] for (a, b) in intervals],
            'uvsCount': uvs_count,
        })

    stats.append({
        'id': src_cfg['id'],
        'family': src_cfg['family'],
        'targetCodePoints': len(target),
        'sliceCount': len(slices),
        'elapsedSec': round(time.time() - t0, 2),
    })
    print('source %-12s target=%6d slices=%4d took=%.1fs' % (
        src_cfg['id'], len(target), len(slices), time.time() - t0), flush=True)
    return slices


def verify_pack(out_dir):
    mpath = os.path.join(out_dir, 'manifest.json')
    with open(mpath, encoding='utf-8') as f:
        manifest = json.load(f)
    assert manifest['schemaVersion'] == 1
    all_intervals = []
    total_bytes = 0
    covered_cps = set()
    for s in manifest['slices']:
        p = os.path.join(out_dir, s['path'])
        assert os.path.isfile(p), 'missing slice file %s' % p
        data = open(p, 'rb').read()
        assert len(data) == s['bytes'], 'size mismatch %s' % s['id']
        assert hashlib.sha256(data).hexdigest() == s['sha256'], 'sha256 mismatch %s' % s['id']
        f = TTFont(io.BytesIO(data), lazy=True)
        rcmap = f.getBestCmap() or {}
        real_cps = set(cp for cp, g in rcmap.items() if g and g != '.notdef' and cp != 0xFFFF)
        assert f['maxp'].numGlyphs <= 65535
        f.close()
        manifest_cps = set()
        for a, b in s['ranges']:
            all_intervals.append((a, b, s['id']))
            for cp in range(a, b + 1):
                manifest_cps.add(cp)
        assert manifest_cps == real_cps, 'ranges != real cmap for %s' % s['id']
        covered_cps |= real_cps
        total_bytes += len(data)
    all_intervals.sort(key=lambda x: x[0])
    for i in range(1, len(all_intervals)):
        assert all_intervals[i - 1][1] < all_intervals[i][0], 'overlap between %s and %s' % (
            all_intervals[i - 1][2], all_intervals[i][2])
    print('VERIFY OK: %d slices, %d unique code points, %.2f MB total, 0 overlaps' % (
        len(manifest['slices']), len(covered_cps), total_bytes / (1024.0 * 1024.0)))
    return True


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--out', required=True)
    ap.add_argument('--slice-size', type=int, default=256)
    ap.add_argument('--pack-id', default='simsun-han-v1')
    ap.add_argument('--simsun', default=r'C:\Windows\Fonts\simsun.ttc')
    ap.add_argument('--simsunb', default=r'C:\Windows\Fonts\simsunb.ttf')
    ap.add_argument('--simsung', default=r'C:\Windows\Fonts\SimsunExtG.ttf')
    ap.add_argument('--verify-only', action='store_true')
    args = ap.parse_args()

    out_dir = os.path.abspath(args.out)
    os.makedirs(os.path.join(out_dir, 'slices'), exist_ok=True)
    if args.verify_only:
        verify_pack(out_dir)
        return

    sources = [
        {
            'id': 'simsun',
            'family': 'SimSun',
            'path': args.simsun,
            'ttc_index': 0,
            'ranges': [(0x3400, 0x4DBF), (0xF900, 0xFAFF)],
        },
        {
            'id': 'simsun-extb',
            'family': 'SimSun-ExtB',
            'path': args.simsunb,
            'ttc_index': 0,
            'ranges': [(0x20000, 0x2EBEF)],
        },
        {
            'id': 'simsun-extg',
            'family': 'SimSun-ExtG',
            'path': args.simsung,
            'ttc_index': 0,
            'ranges': [(0x2EBF0, 0x3347F)],
        },
    ]

    all_slices = []
    stats = []
    for src in sources:
        raw = open(src['path'], 'rb').read()
        src_slices = build_source_slices(
            src, raw, out_dir, len(all_slices), args.slice_size, args.pack_id, stats,
        )
        all_slices.extend(src_slices)

    # Per-source target ranges are disjoint except SimSun Compat F900..FAFF vs others'
    # supplementary ranges (also disjoint); verify below rejects any accidental overlap.

    unicode_version = '18.0'
    manifest = {
        'schemaVersion': 1,
        'packId': args.pack_id,
        'packVersion': time.strftime('%Y%m%d'),
        'unicodeBase': unicode_version,
        'styleRole': 'serif',
        'sourceName': 'SimSun / SimSun-ExtB / SimSun-ExtG pre-subset slices (personal self-use only, do not redistribute)',
        'licenseId': 'SelfUse-Personal-Only',
        'usageNotice': 'Personal self-use build on local machine; do not publish or redistribute font files.',
        'sliceCount': len(all_slices),
        'sliceSizeTarget': args.slice_size,
        'sources': stats,
        'slices': all_slices,
    }
    with open(os.path.join(out_dir, 'manifest.json'), 'w', encoding='utf-8', newline='\n') as f:
        json.dump(manifest, f, ensure_ascii=False, indent=2)

    verify_pack(out_dir)


if __name__ == '__main__':
    main()
