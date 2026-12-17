# -*- coding: utf-8 -*-
"""固定 6 本验收测试书（Reeden 对齐验收基线，t-mxc1jgsk）。

规格（xlsx「测试基线」r3）：标准EPUB / 含图EPUB / FXL漫画画册 /
GBK-TXT / UTF8-TXT / PDF。资产从仓库既有小体积 fixture 派生，保证
两边（Reeden 与 Koodo Reader）跑的是同一份字节。

不修改任何源码；只在 docs/test-books/ 生成固定资产 + manifest.json。
"""
import hashlib
import json
import os
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, ".tools", "testbooks")
OUT = os.path.join(ROOT, "docs", "test-books")
os.makedirs(OUT, exist_ok=True)


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def copy(src, name):
    dst = os.path.join(OUT, name)
    with open(src, "rb") as fi, open(dst, "wb") as fo:
        fo.write(fi.read())
    return dst


def make_gbk_txt():
    """UTF8 样本转 GBK（无 BOM），用于编码探测用例 D-IMP-02。"""
    src = os.path.join(SRC, "sample.txt")
    text = open(src, "rb").read().decode("utf-8-sig")
    # 去掉 BOM 后的正文，补一段纯中文确保 GBK 特征明确
    text = "GBK 编码测试样本。\n" + text.replace("\ufeff", "")
    dst = os.path.join(OUT, "04-gbk.txt")
    with open(dst, "wb") as f:
        f.write(text.encode("gbk"))
    return dst


def make_fxl_epub():
    """用漫画册的 4 张 PNG 构造 pre-paginated（FXL）EPUB。"""
    cbz = os.path.join(SRC, "KoodoTestComic.cbz")
    with zipfile.ZipFile(cbz) as z:
        images = {
            n: z.read(n)
            for n in z.namelist()
            if n.lower().endswith((".png", ".jpg", ".jpeg"))
        }

    mimetype = "application/epub+zip"
    container = (
        '<?xml version="1.0"?>'
        '<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">'
        '<rootfiles><rootfile full-path="OEBPS/content.opf" '
        'media-type="application/oebps-package+xml"/></rootfiles></container>'
    )
    spine = "".join(
        f'<itemref idref="p{i+1}"/>' for i in range(len(images))
    )
    manifest_items = "".join(
        f'<item id="p{i+1}" href="{name}" media-type="image/png"/>'
        for i, name in enumerate(sorted(images))
    )
    opf = (
        '<?xml version="1.0" encoding="utf-8"?>'
        '<package xmlns="http://www.idpf.org/2007/opf" version="3.0" '
        'unique-identifier="uid">'
        '<metadata xmlns:dc="http://purl.org/dc/elements/1.1/">'
        '<dc:identifier id="uid">fxl-baseline-001</dc:identifier>'
        '<dc:title>FXL 漫画画册基线</dc:title><dc:language>zh</dc:language>'
        '<meta property="rendition:layout">pre-paginated</meta>'
        '<meta property="rendition:orientation">portrait</meta>'
        '</metadata>'
        f'<manifest>{manifest_items}'
        '<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" '
        'properties="nav"/></manifest>'
        f'<spine page-progression-direction="ltr">{spine}</spine>'
        '</package>'
    )
    nav = (
        '<?xml version="1.0" encoding="utf-8"?>'
        '<html xmlns="http://www.w3.org/1999/xhtml"><head><title>目录</title></head>'
        '<body><nav epub:type="toc"><ol>'
        + "".join(
            f'<li><a href="{name}">第{i+1}页</a></li>'
            for i, name in enumerate(sorted(images))
        )
        + "</ol></nav></body></html>"
    )

    dst = os.path.join(OUT, "03-fxl-comic.epub")
    with zipfile.ZipFile(dst, "w") as z:
        z.writestr("mimetype", mimetype, compress_type=zipfile.ZIP_STORED)
        z.writestr("META-INF/container.xml", container)
        z.writestr("OEBPS/content.opf", opf)
        z.writestr("OEBPS/nav.xhtml", nav)
        for name, data in images.items():
            z.writestr("OEBPS/" + name, data)
    return dst


def main():
    manifest = {
        "purpose": "Reeden 对齐验收固定测试书集（t-mxc1jgsk）",
        "note": "两边必须用同一份字节；SHA256 见各条目。资产来自仓库既有 fixture，未引入外部文件。",
        "books": [],
    }

    # 1 标准 EPUB / 2 含图 EPUB：复用两个既有小样本
    epub_src = os.path.join(SRC, "KoodoTestBook.epub")
    for idx, name, desc in [
        ("01", "standard.epub", "标准 EPUB（单章文本 + 封面）"),
        ("02", "illustrated.epub", "含图 EPUB（正文含插图）"),
    ]:
        p = copy(epub_src, f"{idx}-{name}")
        manifest["books"].append({
            "id": idx,
            "role": desc,
            "file": os.path.basename(p),
            "sha256": sha256(p),
            "source": ".tools/testbooks/KoodoTestBook.epub",
        })

    # 3 FXL 漫画画册
    p = make_fxl_epub()
    manifest["books"].append({
        "id": "03",
        "role": "FXL 漫画画册（pre-paginated，4 页 PNG）",
        "file": os.path.basename(p),
        "sha256": sha256(p),
        "source": "由 .tools/testbooks/KoodoTestComic.cbz 的 4 张图构造",
    })

    # 4 GBK TXT
    p = make_gbk_txt()
    manifest["books"].append({
        "id": "04",
        "role": "GBK-TXT（无 BOM，中文 + 中英混排）",
        "file": os.path.basename(p),
        "sha256": sha256(p),
        "encoding": "GBK",
        "source": "由 .tools/testbooks/sample.txt 转码",
    })

    # 5 UTF8 TXT
    p = copy(os.path.join(SRC, "sample.txt"), "05-utf8.txt")
    manifest["books"].append({
        "id": "05",
        "role": "UTF8-TXT（带 BOM，中文 + 中英混排）",
        "file": os.path.basename(p),
        "sha256": sha256(p),
        "encoding": "UTF-8 with BOM",
        "source": ".tools/testbooks/sample.txt",
    })

    # 6 PDF
    p = copy(os.path.join(SRC, "sample.pdf"), "06-sample.pdf")
    manifest["books"].append({
        "id": "06",
        "role": "PDF（最小样本）",
        "file": os.path.basename(p),
        "sha256": sha256(p),
        "source": ".tools/testbooks/sample.pdf",
    })

    with open(os.path.join(OUT, "manifest.json"), "w", encoding="utf-8") as f:
        json.dump(manifest, f, ensure_ascii=False, indent=2)
        f.write("\n")

    print("固定测试书集已生成：")
    for b in manifest["books"]:
        print(f"  {b['id']} {b['file']}: {b['sha256'][:16]}…  {b['role']}")


if __name__ == "__main__":
    main()
