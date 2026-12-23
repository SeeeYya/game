"""生成 30 张牌面图集 res/drawable-nodpi/tile_faces.webp。

样式参照线下常见的川渝麻将：绿、红、黑三色，同心圆筒子，竹节条子，行楷万字。
筒、条由本脚本绘制；万、中、发、白与幺鸡取自维基共享资源 Cangjie6 的 MJ 系列
（CC BY-SA 4.0，见 assets/licenses/cangjie6-mahjong.txt），去掉牌身后重新配色排版。
用法：python faces.py <存放 MJw1-.svg 等文件的目录> <输出 webp> [输出 png]，png 供 hero.py 贴图
依赖：numpy pillow scipy resvg-py
"""
import io
import math
import sys
import xml.etree.ElementTree as ET

import numpy as np
import resvg_py
from PIL import Image
from scipy.ndimage import distance_transform_edt

W, H = 300, 405
SCALE = 0.8  # 图集里每张 240×324
COLS = 6
GREEN, RED, INK = "#136f2c", "#bd1a1c", "#25262a"
PALE = {GREEN: "#b9e0b0", RED: "#f6c3ba"}  # 竹节中间的亮线


def svg(body):
    text = f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {W} {H}" width="{W}" height="{H}">{body}</svg>'
    data = resvg_py.svg_to_bytes(svg_string=text, height=H * 2)
    return Image.open(io.BytesIO(bytes(data))).convert("RGBA")


def engrave(image):
    """刻痕质感：笔画边缘压暗，中间稍亮。"""
    a = np.asarray(image).astype(float)
    depth = distance_transform_edt(a[..., 3] > 128)
    a[..., :3] *= (.74 + .34 * np.clip(depth / 9, 0, 1))[..., None]
    return Image.fromarray(a.clip(0, 255).astype("uint8"), "RGBA")


def ring(x, y, r, width, color):
    return f'<circle cx="{x}" cy="{y}" r="{r:.1f}" fill="none" stroke="{color}" stroke-width="{width:.1f}"/>'


def disc(x, y, r, color):
    return f'<circle cx="{x}" cy="{y}" r="{r:.1f}" fill="{color}"/>'


def dot(x, y, r, color):
    return ring(x, y, r * .79, r * .42, color) + ring(x, y, r * .40, r * .13, color) + disc(x, y, r * .21, color)


def big_dot():
    x, y = 150, 202
    petals = "".join(f'<circle cx="{x}" cy="{y - 58}" r="19" fill="#000" transform="rotate({k * 30} {x} {y})"/>' for k in range(12))
    return (f'<mask id="m"><rect width="{W}" height="{H}" fill="#fff"/>{petals}{disc(x, y, 62, "#000")}</mask>'
            + ring(x, y, 117, 12, GREEN) + f'<circle cx="{x}" cy="{y}" r="101" fill="{GREEN}" mask="url(#m)"/>'
            + ring(x, y, 57, 7, GREEN) + ring(x, y, 41, 12, RED) + disc(x, y, 26, RED))


def stick(x, y, h, color, w=44):
    """一根竹子：三处鼓起的竹节，中间一道亮线。"""
    knob = h * .30
    parts = [f'<rect x="{x - w * .36}" y="{y - h / 2 + 4}" width="{w * .72}" height="{h - 8}" rx="{w * .3}" fill="{color}"/>']
    for cy in (y - h / 2 + knob / 2, y, y + h / 2 - knob / 2):
        parts.append(f'<rect x="{x - w / 2}" y="{cy - knob / 2}" width="{w}" height="{knob}" rx="{min(w * .36, knob / 2)}" fill="{color}"/>')
    parts.append(f'<rect x="{x - w * .08}" y="{y - h / 2 + h * .11}" width="{w * .16}" height="{h * .78}" rx="{w * .08}" fill="{PALE[color]}"/>')
    return "".join(parts)


def tong(n):
    g, r, b = GREEN, RED, INK
    if n == 1:
        return big_dot()
    spots = {
        2: [(150, 112, 70, g), (150, 293, 70, b)],
        3: [(80, 88, 56, g), (150, 202, 56, r), (220, 317, 56, b)],
        4: [(82, 104, 56, g), (218, 104, 56, b), (82, 301, 56, b), (218, 301, 56, g)],
        5: [(76, 94, 54, g), (224, 94, 54, b), (150, 202, 54, r), (76, 311, 54, b), (224, 311, 54, g)],
        6: [(102, 73, 47, g), (198, 73, 47, g), (102, 235, 47, r), (198, 235, 47, r), (102, 331, 47, r), (198, 331, 47, r)],
        7: [(66, 64, 43, g), (150, 106, 43, g), (234, 148, 43, g),
            (103, 246, 46, r), (197, 246, 46, r), (103, 340, 46, r), (197, 340, 46, r)],
        8: [(x, y, 45, b) for x in (104, 196) for y in (64, 156, 248, 340)],
        9: [(x, y, 45, c) for y, c in ((80, g), (202, r), (325, b)) for x in (58, 150, 242)],
    }[n]
    return "".join(dot(*s) for s in spots)


def eight():
    """八条：上 W 下 M，竹子首尾相接。"""
    out = []
    for flip in ("", f'transform="matrix(1 0 0 -1 0 {H})"'):
        line = "M56 42 V174 L150 74 L244 174 V42"
        knobs = "".join(f'<rect x="{x - 22}" y="{y - 17}" width="44" height="34" rx="14" fill="{GREEN}" transform="rotate({a} {x} {y})"/>'
                        for x, y, a in ((56, 47, 0), (56, 108, 0), (56, 169, 0), (244, 47, 0), (244, 108, 0), (244, 169, 0),
                                        (103, 124, 43.2), (197, 124, -43.2)))
        out.append(f'<g {flip} fill="none" stroke-linecap="round" stroke-linejoin="round">'
                   f'<path d="{line}" stroke="{GREEN}" stroke-width="31"/>{knobs}'
                   f'<path d="{line}" stroke="{PALE[GREEN]}" stroke-width="7"/></g>')
    return "".join(out)


def tiao(n):
    g, r = GREEN, RED
    rows = (108, 297)
    if n == 2:
        return "".join(stick(150, y, 170, g, 54) for y in rows)
    if n == 3:
        return stick(150, 108, 170, g, 50) + stick(78, 297, 170, g, 50) + stick(222, 297, 170, g, 50)
    if n in (4, 5):
        out = "".join(stick(x, y, 170, g, 50) for x in (72, 228) for y in rows)
        return out + (stick(150, 202, 170, r, 50) if n == 5 else "")
    if n == 6:
        return "".join(stick(x, y, 170, g, 50) for x in (66, 150, 234) for y in rows)
    if n == 7:
        return stick(150, 76, 112, r, 48) + "".join(stick(x, y, 112, g, 48) for x in (66, 150, 234) for y in (208, 330))
    if n == 8:
        return eight()
    return "".join(stick(x, y, 112, c, 48) for x, c in ((66, g), (150, r), (234, g)) for y in (78, 202, 326))


def load(path):
    """渲染素材，只留牌面图案，去掉立体牌身（g4630）。"""
    root = ET.parse(path).getroot()
    for parent in list(root.iter()):
        for child in list(parent):
            if child.get("id") == "g4630":
                parent.remove(child)
    data = resvg_py.svg_to_bytes(svg_string=ET.tostring(root, encoding="unicode"), height=1800)
    return np.asarray(Image.open(io.BytesIO(bytes(data))).convert("RGBA")).astype(float)


def place(layers, box, bold=0.0, stretch=1.0):
    """把同一图案的各色图层一起裁边，放进 box（中心 x、中心 y、宽、高）。

    layers 为 (蒙版, 颜色) 列表，后者盖住前者；bold 为描边加粗；stretch 为允许的横向拉伸倍数。
    """
    whole = np.max([mask for mask, _ in layers], axis=0) > .5
    ys, xs = np.where(whole.any(1))[0], np.where(whole.any(0))[0]
    top, bottom, left, right = ys[0], ys[-1] + 1, xs[0], xs[-1] + 1
    cx, cy, w, h = (v * 2 for v in box)
    ky = min(h / (bottom - top), w / (right - left))
    kx = min(ky * stretch, w / (right - left))
    size = round((right - left) * kx), round((bottom - top) * ky)
    at = round(cx - size[0] / 2), round(cy - size[1] / 2)
    out = Image.new("RGBA", (W * 2, H * 2))
    for mask, color in layers:
        part = Image.fromarray((mask[top:bottom, left:right] * 255).astype("uint8")).resize(size, Image.LANCZOS)
        sheet = Image.new("L", out.size)
        sheet.paste(part, at)
        if bold:
            solid = np.asarray(sheet) > 128
            near = distance_transform_edt(~solid) - distance_transform_edt(solid)
            sheet = Image.fromarray((np.clip(bold + .5 - near, 0, 1) * 255).astype("uint8"))
        out.paste(Image.new("RGBA", out.size, color), mask=sheet)
    return out


def split(rgba):
    """按原图的红、绿、蓝拆成三个蒙版。"""
    top = rgba[..., :3].argmax(-1)
    return [np.where(top == k, rgba[..., 3] / 255, 0) for k in range(3)]


def wan(art):
    red, _, blue = split(art)
    h = np.ptp(np.where((blue > .5).any(1))[0]) / np.ptp(np.where((blue > .5).any(0))[0]) * 214
    face = place([(blue, INK)], (150, 100, 214, min(h, 142)), 2.5, 1.25)
    face.alpha_composite(place([(red, RED)], (150, 282, 232, 200), 1.5, 1.2))
    return face


def bird(art):
    red, green, blue = split(art)
    return place([(np.maximum(green, blue), GREEN), (red, RED)], (150, 202, 278, 370), 3)


def main(source, target, png=None):
    art = {name: load(f"{source}/MJ{name}-.svg") for name in [f"w{n}" for n in range(1, 10)] + ["s1", "d1", "d2", "d3"]}
    faces = [wan(art[f"w{n}"]) for n in range(1, 10)]
    faces += [bird(art["s1"])] + [svg(tiao(n)) for n in range(2, 10)] + [svg(tong(n)) for n in range(1, 10)]
    faces += [place([(art["d1"][..., 3] / 255, RED)], (150, 202, 232, 330), 2),
              place([(art["d2"][..., 3] / 255, GREEN)], (150, 202, 248, 330), 1),
              place([(art["d3"][..., 3] / 255, INK)], (150, 202, 226, 312))]
    w, h = round(W * SCALE), round(H * SCALE)
    atlas = Image.new("RGBA", (COLS * w, (len(faces) + COLS - 1) // COLS * h))
    for i, face in enumerate(faces):
        atlas.paste(engrave(face).resize((w, h), Image.LANCZOS), (i % COLS * w, i // COLS * h))
    atlas.save(target, quality=92, method=6, exact=False)
    if png:
        atlas.save(png)


if __name__ == "__main__":
    main(*sys.argv[1:])
