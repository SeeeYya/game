"""用 Blender 渲染界面小件：立牌牌身、珐琅按钮、头像徽章。背景透明。

用法：blender -b -P props.py -- <素材目录> <输出目录> [采样数]
"""
import math
import sys

import bpy

ASSETS, TARGET, *rest = sys.argv[sys.argv.index("--") + 1:]
SAMPLES = int(rest[0]) if rest else 128

bpy.ops.wm.read_factory_settings(use_empty=True)
scene = bpy.context.scene
font = bpy.data.fonts.load(f"{ASSETS}/fonts/MaShanZheng.ttf")


def principled(name, **inputs):
    m = bpy.data.materials.new(name)
    m.use_nodes = True
    b = m.node_tree.nodes["Principled BSDF"]
    for key, value in inputs.items():
        b.inputs[key.replace("_", " ")].default_value = value
    return m


def add(data, name, material, at=(0, 0, 0)):
    ob = bpy.data.objects.new(name, data)
    ob.location = at
    ob.data.materials.append(material)
    scene.collection.objects.link(ob)
    return ob


def slab(name, w, h, z0, z1, material, corner, bevel):
    """圆角长方体，正面朝 +Z。"""
    curve = bpy.data.curves.new(name, "CURVE")
    curve.dimensions, curve.fill_mode = "2D", "BOTH"
    pts = []
    for cx, cy, start in ((w / 2 - corner, h / 2 - corner, 0), (-w / 2 + corner, h / 2 - corner, 90),
                          (-w / 2 + corner, -h / 2 + corner, 180), (w / 2 - corner, -h / 2 + corner, 270)):
        for k in range(13):
            a = math.radians(start + k * 7.5)
            pts.append((cx + corner * math.cos(a), cy + corner * math.sin(a)))
    spline = curve.splines.new("POLY")
    spline.points.add(len(pts) - 1)
    for p, (x, y) in zip(spline.points, pts):
        p.co = (x, y, 0, 1)
    spline.use_cyclic_u = True
    curve.extrude = (z1 - z0) / 2 - bevel
    curve.bevel_depth, curve.bevel_resolution, curve.offset = bevel, 6, -bevel
    return add(curve, name, material, (0, 0, (z0 + z1) / 2))


def lathe(name, profile, material, steps=128):
    """绕 Z 轴旋转一条 (半径, 高度) 折线。"""
    verts, faces = [], []
    n = len(profile)
    for i in range(steps):
        a = 2 * math.pi * i / steps
        verts += [(r * math.cos(a), r * math.sin(a), z) for r, z in profile]
        for k in range(n - 1):
            j = (i + 1) % steps
            faces.append((i * n + k, j * n + k, j * n + k + 1, i * n + k + 1))
    data = bpy.data.meshes.new(name)
    data.from_pydata(verts, [], faces)
    for p in data.polygons:
        p.use_smooth = True
    data.update()
    return add(data, name, material)


def glyph(char, size, z, material, extrude=.035, bevel=.022, offset=.0):
    curve = bpy.data.curves.new("glyph", "FONT")
    curve.body, curve.font, curve.size = char, font, size
    curve.extrude, curve.bevel_depth, curve.bevel_resolution, curve.offset = extrude, bevel, 4, offset
    ob = add(curve, "glyph", material)
    bpy.context.view_layer.update()
    xs, ys = [c[0] for c in ob.bound_box], [c[1] for c in ob.bound_box]
    ob.location = (-(min(xs) + max(xs)) / 2, -(min(ys) + max(ys)) / 2, z)
    return ob


def area(at, size, power, color=(1, 1, 1)):
    light = bpy.data.lights.new("light", "AREA")
    light.shape, light.size, light.energy, light.color = "DISK", size, power, color
    ob = bpy.data.objects.new("light", light)
    ob.location = at
    ob.rotation_euler = (-1 * __import__("mathutils").Vector(at)).to_track_quat("-Z", "Y").to_euler()
    scene.collection.objects.link(ob)


world = bpy.data.worlds.new("world")
scene.world = world
world.use_nodes = True
env = world.node_tree.nodes.new("ShaderNodeTexEnvironment")
env.image = bpy.data.images.load(f"{ASSETS}/textures/anniversary_lounge_2k.hdr")
world.node_tree.links.new(env.outputs["Color"], world.node_tree.nodes["Background"].inputs["Color"])
world.node_tree.nodes["Background"].inputs["Strength"].default_value = .7
area((-2.2, 3.4, 4.5), 2.4, 230, (1, .97, .92))
area((3.5, -2.5, 3.5), 2.0, 45, (.75, .9, 1))

camera = bpy.data.cameras.new("camera")
camera.type = "ORTHO"
eye = bpy.data.objects.new("camera", camera)
scene.collection.objects.link(eye)
scene.camera = eye
scene.render.engine = "CYCLES"
scene.cycles.device, scene.cycles.samples, scene.cycles.use_denoising = "CPU", SAMPLES, True
scene.render.film_transparent = True
scene.view_settings.view_transform = "Standard"
scene.render.image_settings.file_format, scene.render.image_settings.color_mode = "PNG", "RGBA"


def shoot(name, width, height, span, tilt=0.0, center=(0, 0, 0)):
    """tilt 为镜头抬起的角度（度），越大越能看到顶面。span 为画面高度对应的长度。"""
    a = math.radians(tilt)
    eye.location = (center[0], center[1] + 10 * math.sin(a), center[2] + 10 * math.cos(a))
    eye.rotation_euler = (-a, 0, 0)
    camera.ortho_scale = span * max(1, width / height)
    camera.sensor_fit = "AUTO"
    scene.render.resolution_x, scene.render.resolution_y = width, height
    scene.render.filepath = f"{TARGET}/{name}.png"
    bpy.ops.render.render(write_still=True)


def clear(keep):
    for ob in list(scene.collection.objects):
        if ob.name not in keep:
            bpy.data.objects.remove(ob)


rig = {ob.name for ob in scene.collection.objects}

background = world.node_tree.nodes["Background"].inputs["Strength"]
background.default_value = .12
# ---- 立牌：宽 1、高 1.35、厚 .62，前为象牙白、后为竹青 ----
ivory = principled("ivory", Base_Color=(.86, .85, .80, 1), Roughness=.22, Coat_Weight=.5, Coat_Roughness=.08,
                   Subsurface_Weight=.12, Subsurface_Scale=.08)
bamboo = principled("bamboo", Base_Color=(.008, .22, .095, 1), Roughness=.24, Coat_Weight=.6, Coat_Roughness=.08)
TW, TH, TD, SPLIT = 1.0, 1.35, .62, .26
slab("front", TW, TH, SPLIT, TD, ivory, .10, .045)
slab("rear", TW, TH, 0, SPLIT + .03, bamboo, .10, .045)
shoot("tile_front", 256, 384, 1.53, 16, (0, .0, .31))
clear(rig)
slab("front", TW, TH, SPLIT, TD, bamboo, .10, .045)
slab("rear", TW, TH, 0, SPLIT + .03, ivory, .10, .045)
shoot("tile_back", 256, 384, 1.53, 16, (0, .0, .31))
clear(rig)

background.default_value = .7
# ---- 珐琅圆章：金圈、彩底、凸起的毛笔字 ----
gold = principled("gold", Base_Color=(.95, .60, .20, 1), Metallic=1.0, Roughness=.2)
pearl = principled("pearl", Base_Color=(1.0, .93, .74, 1), Metallic=.25, Roughness=.22, Coat_Weight=.6,
                   Emission_Color=(1, .9, .66, 1), Emission_Strength=.18)

cream = principled("cream", Base_Color=(1.0, .80, .42, 1), Metallic=.55, Roughness=.28, Emission_Color=(1, .72, .3, 1),
                   Emission_Strength=.22)


def medal(name, char, color, size=1.5, pixels=288, letter=pearl):
    enamel = principled("enamel", Base_Color=(*color, 1), Roughness=.2, Coat_Weight=1.0, Coat_Roughness=.1)
    lathe("rim", [(.80, .10), (.82, .20), (.86, .245), (.91, .245), (.96, .20), (.985, .08), (.985, -.06), (.93, -.12)], gold)
    lathe("dome", [(0, .19), (.25, .185), (.5, .165), (.7, .135), (.83, .10)], enamel)
    lathe("bead", [(.725, .125), (.74, .152), (.755, .125)], gold)
    glyph(char, size, .185, letter)
    shoot(name, pixels, pixels, 2.02)
    clear(rig)


JADE, AZURE, RUBY, SLATE = (.010, .30, .125), (.012, .115, .46), (.60, .018, .012), (.075, .115, .115)
AMBER = (.62, .23, .012)
for name, char, color in (("btn_peng", "碰", JADE), ("btn_gang", "杠", AZURE), ("btn_hu", "胡", RUBY), ("btn_pass", "过", SLATE),
                          ("btn_wan", "万", RUBY), ("btn_tiao", "条", JADE), ("btn_tong", "筒", AZURE)):
    medal(name, char, color)
AVATARS = ((.52, .035, .02), (.012, .22, .11), (.02, .11, .36), (.55, .22, .015),
           (.20, .06, .33), (.01, .22, .25), (.42, .04, .13), (.12, .16, .03))
for i, (char, color) in enumerate(zip("福禄寿喜梅兰竹菊", AVATARS)):
    medal(f"avatar_{i}", char, color, 1.42, 224, cream)
