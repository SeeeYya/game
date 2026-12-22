"""用 Blender 渲染牌桌底图 table.webp（中央方位盘的盘体一并烘焙）。

用法：blender -b -P table.py -- <素材目录> <输出 png> [采样数] [宽度像素]
相机与客户端 ui/table/Camera.kt 使用同一组参数，改动时必须同步：
桌面单位与 390 高的设计画面在原点处 1:1，俯角 PITCH，视距 DISTANCE，
底图画幅 FRAME_W×FRAME_H，原点位于画幅的 (FRAME_W/2, ORIGIN_Y)。
"""
import math
import sys

import bpy
import numpy as np

ASSETS, TARGET, *rest = sys.argv[sys.argv.index("--") + 1:]
SAMPLES = int(rest[0]) if rest else 192
WIDTH = int(rest[1]) if len(rest) > 1 else 2688

PITCH, DISTANCE = math.radians(58), 900.0
FRAME_W, FRAME_H, ORIGIN_Y = 1120, 630, 290
U = .01  # 一个桌面单位对应的 Blender 长度

HALF_X, FAR_Y, NEAR_Y = 352, 268, -420

bpy.ops.wm.read_factory_settings(use_empty=True)
scene = bpy.context.scene


def principled(name, **inputs):
    m = bpy.data.materials.new(name)
    m.use_nodes = True
    b = m.node_tree.nodes["Principled BSDF"]
    for key, value in inputs.items():
        b.inputs[key.replace("_", " ")].default_value = value
    return m, m.node_tree, b


def texture(tree, name, scale, color=False, rotation=0.0):
    nodes, links = tree.nodes, tree.links
    coord = nodes.new("ShaderNodeTexCoord")
    mapping = nodes.new("ShaderNodeMapping")
    mapping.inputs["Scale"].default_value = (scale, scale, scale)
    mapping.inputs["Rotation"].default_value = (0, 0, rotation)
    image = nodes.new("ShaderNodeTexImage")
    image.image = bpy.data.images.load(f"{ASSETS}/textures/{name}")
    image.image.colorspace_settings.name = "sRGB" if color else "Non-Color"
    image.projection = "BOX"
    image.projection_blend = .2
    links.new(coord.outputs["Object"], mapping.inputs["Vector"])
    links.new(mapping.outputs["Vector"], image.inputs["Vector"])
    return image


def mesh(name, verts, faces, material, bevel=0.0, segments=4):
    data = bpy.data.meshes.new(name)
    data.from_pydata([tuple(c * U for c in v) for v in verts], [], faces)
    data.update()
    ob = bpy.data.objects.new(name, data)
    scene.collection.objects.link(ob)
    ob.data.materials.append(material)
    if bevel:
        mod = ob.modifiers.new("bevel", "BEVEL")
        mod.width, mod.segments, mod.limit_method = bevel * U, segments, "ANGLE"
        for p in data.polygons:
            p.use_smooth = True
        ob.modifiers.new("normal", "WEIGHTED_NORMAL").keep_sharp = True
    return ob


def box(name, x0, x1, y0, y1, z0, z1, material, bevel=0.0):
    v = [(x, y, z) for z in (z0, z1) for x, y in ((x0, y0), (x1, y0), (x1, y1), (x0, y1))]
    f = [(3, 2, 1, 0), (4, 5, 6, 7), (0, 1, 5, 4), (1, 2, 6, 5), (2, 3, 7, 6), (3, 0, 4, 7)]
    return mesh(name, v, f, material, bevel)


def octagon(name, half, cut, z0, z1, material, bevel=0.0, inner=None):
    def ring(h, c, z):
        return [(-h + c, -h, z), (h - c, -h, z), (h, -h + c, z), (h, h - c, z),
                (h - c, h, z), (-h + c, h, z), (-h, h - c, z), (-h, -h + c, z)]
    n = 8
    if inner is None:
        v = ring(half, cut, z0) + ring(half, cut, z1)
        f = [tuple(range(n))[::-1], tuple(range(n, 2 * n))] + [(i, (i + 1) % n, n + (i + 1) % n, n + i) for i in range(n)]
    else:
        ci = cut * inner / half
        v = ring(half, cut, z0) + ring(half, cut, z1) + ring(inner, ci, z1) + ring(inner, ci, z0)
        f = [(k * n + i, k * n + (i + 1) % n, (k + 1) % 4 * n + (i + 1) % n, (k + 1) % 4 * n + i) for k in range(4) for i in range(n)]
    return mesh(name, v, f, material, bevel)


# ---- 桌布印花：回纹圆环、团花与边线，画成蒙版再混进绒布颜色与凹凸 ----
def ornament(size=4096):
    span = 2 * HALF_X
    axis = (np.arange(size) + .5) / size * span - HALF_X
    x, y = np.meshgrid(axis, axis)
    r, a = np.hypot(x, y), np.arctan2(y, x)
    out = np.zeros((size, size), np.float32)

    def line(d, w):
        return np.clip((w - np.abs(d)) / .5 + .5, 0, 1)

    for radius, w in ((118, .9), (122, .4), (150, .4), (154, .9)):
        out = np.maximum(out, line(r - radius, w))
    # 回纹：把圆环展开成格子，每格一个方折纹。
    cells, band = 40, (125, 147)
    u = (a / (2 * np.pi) * cells) % 1 * 8
    v = (r - band[0]) / (band[1] - band[0]) * 7
    key = ["11111111", "10000000", "10111110", "10100010", "10101110", "10100000", "11111111"]
    grid = np.array([[int(c) for c in row] for row in key], np.float32)
    inside = (v >= 0) & (v < 7)
    out = np.maximum(out, np.where(inside, grid[np.clip(v, 0, 6).astype(int), np.clip(u, 0, 7).astype(int)], 0) * .8)
    # 团花：八瓣如意，层层嵌套。
    for k, (base, amp) in enumerate(((84, 16), (72, 14), (60, 12))):
        petal = base + amp * np.abs(np.cos(4 * a + (k % 2) * np.pi / 2)) ** .55
        out = np.maximum(out, line(r - petal, .8 if k == 0 else .5) * (r > 40))
    # 内外两道方框，圆角。
    def frame(hx, y0, y1, corner, w):
        cy, hy = (y0 + y1) / 2, (y1 - y0) / 2
        qx, qy = np.abs(x) - hx + corner, np.abs(y - cy) - hy + corner
        d = np.hypot(np.maximum(qx, 0), np.maximum(qy, 0)) + np.minimum(np.maximum(qx, qy), 0) - corner
        return line(d, w)
    out = np.maximum(out, frame(318, -330, 238, 14, .9))
    out = np.maximum(out, frame(312, -330, 232, 10, .35))
    image = bpy.data.images.new("ornament", size, size, float_buffer=True)
    image.colorspace_settings.name = "Non-Color"
    rgba = np.ones((size, size, 4), np.float32)
    rgba[..., :3] = out[..., None]
    image.pixels.foreach_set(rgba.ravel())
    image.pack()
    return image


felt, tree, bsdf = principled("felt", Roughness=.93, Sheen_Weight=.12, Sheen_Roughness=.4, Specular_IOR_Level=.12)
bsdf.inputs["Sheen Tint"].default_value = (.35, .9, .65, 1)
nodes, links = tree.nodes, tree.links
fibre = texture(tree, "velour_velvet_disp_2k.jpg", 2.6)
weave = texture(tree, "poly_wool_herringbone_disp_2k.jpg", 1.5)
ramp = nodes.new("ShaderNodeValToRGB")
ramp.color_ramp.elements[0].color = (.0016, .064, .043, 1)
ramp.color_ramp.elements[1].color = (.0034, .104, .071, 1)
ramp.color_ramp.elements[0].position, ramp.color_ramp.elements[1].position = .25, .75
links.new(fibre.outputs["Color"], ramp.inputs["Fac"])
coord = nodes.new("ShaderNodeTexCoord")
remap = nodes.new("ShaderNodeMapping")
remap.inputs["Scale"].default_value = (1 / (2 * HALF_X * U),) * 3
remap.inputs["Location"].default_value = (.5, .5, 0)
print_ = nodes.new("ShaderNodeTexImage")
print_.image, print_.extension = ornament(), "CLIP"
links.new(coord.outputs["Object"], remap.inputs["Vector"])
links.new(remap.outputs["Vector"], print_.inputs["Vector"])
mix = nodes.new("ShaderNodeMix")
mix.data_type = "RGBA"
mix.inputs["B"].default_value = (.018, .235, .155, 1)
fade = nodes.new("ShaderNodeMath")
fade.operation, fade.inputs[1].default_value = "MULTIPLY", .42
links.new(print_.outputs["Color"], fade.inputs[0])
links.new(fade.outputs[0], mix.inputs["Factor"])
links.new(ramp.outputs["Color"], mix.inputs["A"])
links.new(mix.outputs["Result"], bsdf.inputs["Base Color"])
bump = nodes.new("ShaderNodeBump")
bump.inputs["Strength"].default_value, bump.inputs["Distance"].default_value = .22, .012
links.new(weave.outputs["Color"], bump.inputs["Height"])
emboss = nodes.new("ShaderNodeBump")
emboss.inputs["Strength"].default_value, emboss.inputs["Distance"].default_value = .5, .012
links.new(print_.outputs["Color"], emboss.inputs["Height"])
links.new(bump.outputs["Normal"], emboss.inputs["Normal"])
links.new(emboss.outputs["Normal"], bsdf.inputs["Normal"])
mesh("felt", [(-HALF_X, NEAR_Y, 0), (HALF_X, NEAR_Y, 0), (HALF_X, FAR_Y, 0), (-HALF_X, FAR_Y, 0)], [(0, 1, 2, 3)], felt)

# ---- 边框：内圈金线，外圈胡桃木 ----
gold, _, _ = principled("gold", Base_Color=(.86, .52, .17, 1), Metallic=1.0, Roughness=.24)
wood, tree, bsdf = principled("wood", Roughness=.3, Coat_Weight=.6, Coat_Roughness=.12)
grain = texture(tree, "rosewood_veneer1_diff_2k.jpg", .28, True, math.pi / 2)
hsv = tree.nodes.new("ShaderNodeHueSaturation")
hsv.inputs["Value"].default_value, hsv.inputs["Saturation"].default_value = .17, 1.0
tree.links.new(grain.outputs["Color"], hsv.inputs["Color"])
tree.links.new(hsv.outputs["Color"], bsdf.inputs["Base Color"])
leather, tree, bsdf = principled("leather", Base_Color=(.012, .022, .020, 1), Roughness=.5)
hide = texture(tree, "brown_leather_nor_gl_2k.jpg", .5)
normal = tree.nodes.new("ShaderNodeNormalMap")
normal.inputs["Strength"].default_value = .7
tree.links.new(hide.outputs["Color"], normal.inputs["Color"])
tree.links.new(normal.outputs["Normal"], bsdf.inputs["Normal"])


def border(name, inner, outer, z0, z1, material, bevel):
    x0, x1 = HALF_X + inner, HALF_X + outer
    box(name + "-l", -x1, -x0, NEAR_Y, FAR_Y + outer, z0, z1, material, bevel)
    box(name + "-r", x0, x1, NEAR_Y, FAR_Y + outer, z0, z1, material, bevel)
    box(name + "-t", -x0, x0, FAR_Y + inner, FAR_Y + outer, z0, z1, material, bevel)


border("cushion", 0, 9, -4, 9, leather, 4)
border("inlay", 9, 12, -4, 11.5, gold, 1.0)
border("rail", 12, 46, -20, 17, wood, 6)
border("trim", 46, 49, -20, 12, gold, 1.0)

floor, tree, bsdf = principled("floor", Roughness=.55)
planks = texture(tree, "black_walnut_veneer_02_diff_2k.jpg", .12, True)
dim = tree.nodes.new("ShaderNodeHueSaturation")
dim.inputs["Value"].default_value = .07
tree.links.new(planks.outputs["Color"], dim.inputs["Color"])
tree.links.new(dim.outputs["Color"], bsdf.inputs["Base Color"])
mesh("floor", [(-3000, -3000, -260), (3000, -3000, -260), (3000, 3000, -260), (-3000, 3000, -260)], [(0, 1, 2, 3)], floor)

# ---- 中央方位盘的盘体，四个扇区与数字由客户端按同一投影绘制 ----
shell, _, _ = principled("shell", Base_Color=(.012, .016, .018, 1), Roughness=.38, Coat_Weight=.35)
well, _, _ = principled("well", Base_Color=(.004, .006, .007, 1), Roughness=.8, Specular_IOR_Level=.0)
octagon("base", 42, 12, 0, 9, shell, 1.6)
octagon("ring", 40.6, 11.5, 9, 10.8, gold, .5, inner=39)
octagon("plate", 39, 11, 8, 9.8, well)

# ---- 灯光与环境 ----
world = bpy.data.worlds.new("world")
scene.world = world
world.use_nodes = True
env = world.node_tree.nodes.new("ShaderNodeTexEnvironment")
env.image = bpy.data.images.load(f"{ASSETS}/textures/anniversary_lounge_2k.hdr")
world.node_tree.links.new(env.outputs["Color"], world.node_tree.nodes["Background"].inputs["Color"])
world.node_tree.nodes["Background"].inputs["Strength"].default_value = .16


def area(name, at, size, power, color, target=(0, 0, 0)):
    light = bpy.data.lights.new(name, "AREA")
    light.shape, light.size, light.energy, light.color = "DISK", size * U, power, color
    ob = bpy.data.objects.new(name, light)
    ob.location = [c * U for c in at]
    scene.collection.objects.link(ob)
    aim = bpy.data.objects.new(name + "-aim", None)
    aim.location = [c * U for c in target]
    scene.collection.objects.link(aim)
    track = ob.constraints.new("TRACK_TO")
    track.target, track.track_axis, track.up_axis = aim, "TRACK_NEGATIVE_Z", "UP_Y"
    light.spread = math.radians(110)


# 主光悬在桌心偏远处，绒面中央亮、四角暗；两盏暖灯勾出木边。
area("key", (-60, 170, 560), 220, 470, (1, .95, .86), (0, -20, 0))
area("warm-l", (-780, 260, 360), 160, 210, (1, .62, .30), (-HALF_X, 0, 0))
area("warm-r", (780, 260, 360), 160, 210, (1, .62, .30), (HALF_X, 0, 0))

# 桌布上的暗纹题字，压在牌的下面。
face = bpy.data.fonts.load(f"{ASSETS}/fonts/MaShanZheng.ttf")
print_ink, _, _ = principled("ink", Base_Color=(.0012, .034, .024, 1), Roughness=.95, Specular_IOR_Level=.05)
for words, x in (("西南雀圣", -222), ("血战到底", 222)):
    curve = bpy.data.curves.new(words, "FONT")
    curve.body, curve.font, curve.size = words, face, 40 * U
    curve.align_x, curve.align_y = "CENTER", "CENTER"
    text = bpy.data.objects.new(words, curve)
    text.location = (x * U, -150 * U, .1 * U)
    text.data.materials.append(print_ink)
    scene.collection.objects.link(text)

camera = bpy.data.cameras.new("camera")
camera.sensor_fit, camera.angle = "HORIZONTAL", 2 * math.atan(FRAME_W / 2 / DISTANCE)
camera.shift_y = -(FRAME_H / 2 - ORIGIN_Y) / FRAME_W
eye = bpy.data.objects.new("camera", camera)
eye.location = (0, -DISTANCE * math.cos(PITCH) * U, DISTANCE * math.sin(PITCH) * U)
eye.rotation_euler = (math.pi / 2 - PITCH, 0, 0)
scene.collection.objects.link(eye)
scene.camera = eye

scene.render.engine = "CYCLES"
scene.cycles.device = "CPU"
scene.cycles.samples = SAMPLES
scene.cycles.use_denoising = True
scene.render.resolution_x, scene.render.resolution_y = WIDTH, round(WIDTH * FRAME_H / FRAME_W)
scene.view_settings.view_transform = "AgX"
scene.view_settings.look = "AgX - Medium High Contrast"
scene.render.filepath = TARGET
scene.render.image_settings.file_format = "PNG"
bpy.ops.render.render(write_still=True)
