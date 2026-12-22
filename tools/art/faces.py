"""生成 30 张牌面图集 res/drawable-nodpi/tile_faces.webp。

筒、条、白板由本脚本绘制；万、中、发的字形取自 lietxia/mahjong_graphic，
幺鸡取自 FluffyStuff/riichi-mahjong-tiles（CC0），均重新配色。
用法：python faces.py <lietxia 目录> <fluffy 目录> <输出 webp>
依赖：numpy pillow scipy resvg-py
"""
import io
import math
import sys

import numpy as np
import resvg_py
from PIL import Image
from scipy.ndimage import grey_dilation

W, H = 300, 405
SCALE = 0.8  # 图集里每张 240×324
COLS = 6
GREEN, RED, BLUE, INK = "#0b8a43", "#d3211f", "#16468f", "#16181d"


def svg(body):
    text = f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {W} {H}" width="{W}" height="{H}">{body}</svg>'
    data = resvg_py.svg_to_bytes(svg_string=text, height=H * 2)
    return Image.open(io.BytesIO(bytes(data))).convert("RGBA")


def dot(x, y, r, color):
    petals = "".join(
        f'<circle cx="{x + math.cos(a) * r * .60:.1f}" cy="{y + math.sin(a) * r * .60:.1f}" r="{r * .085:.1f}" fill="#fff"/>'
        for a in (k * math.pi / 4 + math.pi / 8 for k in range(8)))
    return (f'<circle cx="{x}" cy="{y}" r="{r}" fill="{color}"/>'
            f'<circle cx="{x}" cy="{y}" r="{r * .81}" fill="none" stroke="#fff" stroke-width="{r * .085}"/>'
            f'{petals}<circle cx="{x}" cy="{y}" r="{r * .42}" fill="#fff"/>'
            f'<circle cx="{x}" cy="{y}" r="{r * .27}" fill="{color}"/>')


def big_dot():
    x, y = 150, 202
    out = [f'<circle cx="{x}" cy="{y}" r="122" fill="{GREEN}"/>',
           f'<circle cx="{x}" cy="{y}" r="107" fill="none" stroke="#fff" stroke-width="6"/>']
    for k in range(16):
        out.append(f'<ellipse cx="{x}" cy="{y - 83}" rx="9.5" ry="15" fill="#fff" transform="rotate({k * 22.5} {x} {y})"/>')
    out += [f'<circle cx="{x}" cy="{y}" r="60" fill="#fff"/>', f'<circle cx="{x}" cy="{y}" r="51" fill="{RED}"/>']
    for k in range(6):
        out.append(f'<ellipse cx="{x}" cy="{y - 27}" rx="9" ry="14" fill="#fff" transform="rotate({k * 60} {x} {y})"/>')
    out.append(f'<circle cx="{x}" cy="{y}" r="8" fill="#fff"/>')
    return "".join(out)


def stick(x, y, h, color, w=38, turn=0.0):
    """一节竹子：两段竹身，三处竹节，各带一道高光。"""
    w *= 1.2
    seg = h / 2
    parts = []
    for top in (y - seg, y):
        a, b, m = top + 3, top + seg - 3, w * .34
        parts.append(f'<path d="M{x - w / 2} {a + 5} Q{x - w / 2} {a} {x - w / 2 + 6} {a} H{x + w / 2 - 6} '
                     f'Q{x + w / 2} {a} {x + w / 2} {a + 5} Q{x + m} {a + 14} {x + m} {(a + b) / 2} '
                     f'Q{x + m} {b - 14} {x + w / 2} {b - 5} Q{x + w / 2} {b} {x + w / 2 - 6} {b} H{x - w / 2 + 6} '
                     f'Q{x - w / 2} {b} {x - w / 2} {b - 5} Q{x - m} {b - 14} {x - m} {(a + b) / 2} '
                     f'Q{x - m} {a + 14} {x - w / 2} {a + 5} Z" fill="{color}"/>')
        parts.append(f'<rect x="{x - w * .065}" y="{a + 11}" width="{w * .13}" height="{b - a - 22}" rx="{w * .075}" fill="#fff"/>')
    parts.append(f'<rect x="{x - w * .3}" y="{y - 4}" width="{w * .6}" height="8" fill="{color}"/>')
    return f'<g transform="rotate({turn} {x} {y})">{"".join(parts)}</g>'


def tong(n):
    g, r, b = GREEN, RED, BLUE
    if n == 1:
        return big_dot()
    spots = {
        2: [(150, 116, 66, g), (150, 289, 66, b)],
        3: [(82, 84, 53, g), (150, 202, 53, r), (218, 321, 53, b)],
        4: [(84, 108, 56, g), (216, 108, 56, b), (84, 297, 56, b), (216, 297, 56, g)],
        5: [(78, 86, 50, g), (222, 86, 50, b), (150, 202, 50, r), (78, 319, 50, b), (222, 319, 50, g)],
        6: [(94, 78, 48, g), (206, 78, 48, g), (94, 217, 48, r), (206, 217, 48, r), (94, 324, 48, r), (206, 324, 48, r)],
        7: [(66, 64, 38, g), (150, 101, 38, g), (234, 138, 38, g),
            (99, 233, 45, r), (201, 233, 45, r), (99, 332, 45, r), (201, 332, 45, r)],
        8: [(x, y, 43, b) for x in (98, 202) for y in (66, 157, 248, 339)],
        9: [(x, y, 42, c) for y, c in ((78, g), (202, r), (327, b)) for x in (58, 150, 242)],
    }[n]
    return "".join(dot(*s) for s in spots)


def tiao(n):
    g, r = GREEN, RED
    if n == 2:
        return stick(150, 110, 156, g, 46) + stick(150, 295, 156, g, 46)
    if n == 3:
        return stick(150, 110, 156, g, 44) + stick(86, 295, 156, g, 44) + stick(214, 295, 156, g, 44)
    if n in (4, 5):
        xs = (86, 214) if n == 4 else (62, 238)
        out = "".join(stick(x, y, 156, g, 44) for x in xs for y in (110, 295))
        return out + (stick(150, 202, 156, r, 44) if n == 5 else "")
    if n == 6:
        return "".join(stick(x, y, 156, g, 42) for x in (62, 150, 238) for y in (110, 295))
    if n == 7:
        return stick(150, 76, 108, r, 42) + "".join(stick(x, y, 108, g, 42) for x in (62, 150, 238) for y in (205, 331))
    if n == 8:
        out = "".join(stick(x, y, 150, g, 38) for x in (48, 252) for y in (112, 293))
        for x, turn in ((113, 38), (187, -38)):
            out += stick(x, 112, 118, g, 36, turn) + stick(x, 293, 118, g, 36, -turn)
        return out
    return "".join(stick(x, y, 108, c, 42) for x, c in ((62, g), (150, r), (238, g)) for y in (76, 202, 328))


def bai():
    return (f'<rect x="42" y="52" width="216" height="301" rx="16" fill="none" stroke="{BLUE}" stroke-width="20"/>'
            f'<rect x="72" y="82" width="156" height="241" rx="5" fill="none" stroke="{BLUE}" stroke-width="6"/>'
            + "".join(f'<circle cx="{x}" cy="{y}" r="9" fill="{BLUE}"/>' for x in (92, 208) for y in (102, 303)))


def load(path, height):
    data = resvg_py.svg_to_bytes(svg_path=path, height=height)
    return np.asarray(Image.open(io.BytesIO(bytes(data))).convert("RGBA")).astype(float)


def rgb(code):
    return np.array([int(code[i:i + 2], 16) for i in (1, 3, 5)], float)


def place(rgba, box, bold=0):
    """裁掉留白，按 box（宽、高）放到牌面中央。"""
    image = Image.fromarray(rgba.clip(0, 255).astype("uint8"), "RGBA")
    if bold:
        a = np.asarray(image).copy()
        grown = grey_dilation(a[..., 3], size=(bold, bold))
        solid = a[..., 3] > 40
        # 加粗部分沿用最近的墨色，万字的上黑下红各自扩张。
        from scipy.ndimage import distance_transform_edt
        _, (iy, ix) = distance_transform_edt(~solid, return_indices=True)
        a[..., :3] = a[iy, ix, :3]
        a[..., 3] = grown
        image = Image.fromarray(a, "RGBA")
    image = image.crop(image.getchannel("A").getbbox())
    k = min(box[0] * 2 / image.width, box[1] * 2 / image.height)
    image = image.resize((round(image.width * k), round(image.height * k)), Image.LANCZOS)
    out = Image.new("RGBA", (W * 2, H * 2))
    out.alpha_composite(image, ((W * 2 - image.width) // 2, (H * 2 - image.height) // 2))
    return out


def tint(rgba, light, dark):
    """红色部分染成 light，其余染成 dark。"""
    red = rgba[..., 0] > rgba[..., 1] + 60
    out = rgba.copy()
    out[..., :3] = np.where(red[..., None], rgb(light), rgb(dark))
    return out


def peacock(path):
    a = load(path, 1500)
    r, g, b = a[..., 0], a[..., 1], a[..., 2]
    out = a.copy()
    white = np.minimum(np.minimum(r, g), b) > 128
    red = (r > g + 50) & ~white
    green = (g > r + 25) & (g > b + 25) & ~white
    out[..., :3] = np.where(red[..., None], rgb(RED), np.where(green[..., None], rgb(GREEN), np.where(white[..., None], 255, rgb(BLUE))))
    return place(out, (232, 338))


def main(lietxia, fluffy, target):
    faces = [place(tint(load(f"{lietxia}/{n}m.svg", 1500), RED, INK), (236, 340), 11) for n in range(1, 10)]
    faces += [peacock(f"{fluffy}/Sou1.svg")] + [svg(tiao(n)) for n in range(2, 10)]
    faces += [svg(tong(n)) for n in range(1, 10)]
    faces += [place(tint(load(f"{lietxia}/7z.svg", 1500), RED, RED), (214, 322), 11),
              place(tint(load(f"{lietxia}/6z.svg", 1500), GREEN, GREEN), (232, 320), 9), svg(bai())]
    w, h = round(W * SCALE), round(H * SCALE)
    atlas = Image.new("RGBA", (COLS * w, (len(faces) + COLS - 1) // COLS * h))
    for i, face in enumerate(faces):
        atlas.paste(face.resize((w, h), Image.LANCZOS), (i % COLS * w, i // COLS * h))
    atlas.save(target, quality=92, method=6, exact=False)
    return atlas


if __name__ == "__main__":
    main(*sys.argv[1:])
