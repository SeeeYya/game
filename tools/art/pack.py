"""把渲染结果转成 webp 放进 res/drawable-nodpi，并按界面用字裁剪毛笔字体。

用法：python pack.py <渲染目录> <MaShanZheng.ttf> <android/src/main/res>
"""
import sys
from pathlib import Path

from fontTools import subset
from PIL import Image

work, font, res = Path(sys.argv[1]), sys.argv[2], Path(sys.argv[3])
out = res / "drawable-nodpi"
out.mkdir(exist_ok=True)

# 毛笔字体只含下列用字，界面新增毛笔字时在这里补上再运行一次。
BRUSH = ("+-0123456789一七万三上中九二五八六十发响四多定局庄底开抢捞摸明暗杠条流海炮番白碰第筒缺胡自花补过"
         "西南雀圣血战到房间大厅等待始总排名我的绩详情本场结算玩家登录设置网络诊断起投票创建加入桌准备下叫查东北")

for name, width, quality in (("table", 2688, 84), ("hero", 2000, 80)):
    image = Image.open(work / f"{name}.png").convert("RGB")
    image = image.resize((width, round(width * image.height / image.width)), Image.LANCZOS)
    image.save(out / f"{name}.webp", quality=quality, method=6)
for path in sorted((work / "props").glob("*.png")):
    image = Image.open(path)
    if path.stem == "tile_front":
        # 牌身渲染偏灰，提亮到与桌面上的牌同一档白度。
        *rgb, alpha = image.convert("RGBA").split()
        target = (250, 246, 236)
        middle = [c.getpixel((image.width // 2, image.height // 2)) for c in rgb]
        rgb = [c.point([min(255, round(v * t / m)) for v in range(256)]) for c, t, m in zip(rgb, target, middle)]
        image = Image.merge("RGBA", (*rgb, alpha))
    image.save(out / f"{path.stem}.webp", quality=90, method=6)
(out / "tile_faces.webp").write_bytes((work / "tile_faces.webp").read_bytes())

options = subset.Options()
options.layout_features = []
face = subset.load_font(font, options)
cutter = subset.Subsetter(options)
cutter.populate(text=BRUSH)
cutter.subset(face)
subset.save_font(face, str(res / "font/brush.ttf"), options)
missing = set(BRUSH) - {chr(c) for c in face.getBestCmap()}
print("字体缺字：", "".join(sorted(missing)) or "无")
print("合计", sum(f.stat().st_size for f in out.iterdir()) // 1024, "KB")
