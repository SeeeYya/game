"""用 Blender 渲染登录页与大厅的主视觉：灯笼光斑前的立牌。

用法：blender -b -P hero.py -- <素材目录> <牌面图集 png> <输出 png> [采样数] [宽度像素]
"""
import math
import random
import sys

import bpy
from mathutils import Vector

ASSETS, ATLAS, TARGET, *rest = sys.argv[sys.argv.index("--") + 1:]
SAMPLES = int(rest[0]) if rest else 256
WIDTH = int(rest[1]) if len(rest) > 1 else 2400
TW, TH, TD, SPLIT = 1.0, 1.35, .62, .24
COLS, ROWS = 6, 5
random.seed(8)

bpy.ops.wm.read_factory_settings(use_empty=True)
scene = bpy.context.scene


def principled(name, **inputs):
    m = bpy.data.materials.new(name)
    m.use_nodes = True
    b = m.node_tree.nodes["Principled BSDF"]
    for key, value in inputs.items():
        b.inputs[key.replace("_", " ")].default_value = value
    return m


ivory = principled("ivory", Base_Color=(.88, .84, .73, 1), Roughness=.2, Coat_Weight=.6, Coat_Roughness=.06,
                   Subsurface_Weight=.15, Subsurface_Scale=.08)
bamboo = principled("bamboo", Base_Color=(.008, .20, .085, 1), Roughness=.2, Coat_Weight=.7, Coat_Roughness=.06)
gold = principled("gold", Base_Color=(.95, .58, .19, 1), Metallic=1.0, Roughness=.22)

paint = principled("paint", Roughness=.3, Coat_Weight=.4)
tree = paint.node_tree
atlas = tree.nodes.new("ShaderNodeTexImage")
atlas.image = bpy.data.images.load(ATLAS)
tree.links.new(atlas.outputs["Color"], tree.nodes["Principled BSDF"].inputs["Base Color"])
tree.links.new(atlas.outputs["Alpha"], tree.nodes["Principled BSDF"].inputs["Alpha"])


def slab(z0, z1, material, corner=.10, bevel=.045):
    curve = bpy.data.curves.new("slab", "CURVE")
    curve.dimensions, curve.fill_mode = "2D", "BOTH"
    pts = []
    for cx, cy, start in ((1, 1, 0), (-1, 1, 90), (-1, -1, 180), (1, -1, 270)):
        for k in range(9):
            a = math.radians(start + k * 11.25)
            pts.append((cx * (TW / 2 - corner) + corner * math.cos(a), cy * (TH / 2 - corner) + corner * math.sin(a)))
    spline = curve.splines.new("POLY")
    spline.points.add(len(pts) - 1)
    for p, (x, y) in zip(spline.points, pts):
        p.co = (x, y, 0, 1)
    spline.use_cyclic_u = True
    curve.extrude, curve.bevel_depth, curve.bevel_resolution, curve.offset = (z1 - z0) / 2 - bevel, bevel, 5, -bevel
    curve.materials.append(material)
    return curve, (z0 + z1) / 2


front, front_z = slab(SPLIT, TD, ivory)
rear, rear_z = slab(0, SPLIT + .03, bamboo)


def tile(face, at, yaw=0.0, lying=False, tip=0.0):
    """立牌底边落在 at，牌面朝 -Y。lying 为平放，牌面朝上。"""
    root = bpy.data.objects.new("tile", None)
    scene.collection.objects.link(root)
    for data, z in ((front, front_z), (rear, rear_z)):
        ob = bpy.data.objects.new("part", data)
        ob.location, ob.parent = (0, 0, z), root
        scene.collection.objects.link(ob)
    if face is not None:
        w, h = TW * .94, TH * .94
        data = bpy.data.meshes.new("face")
        data.from_pydata([(-w / 2, -h / 2, 0), (w / 2, -h / 2, 0), (w / 2, h / 2, 0), (-w / 2, h / 2, 0)], [], [(0, 1, 2, 3)])
        uv = data.uv_layers.new()
        c, r = face % COLS, face // COLS
        for loop, (u, v) in zip(uv.data, ((0, 0), (1, 0), (1, 1), (0, 1))):
            loop.uv = ((c + u) / COLS, 1 - (r + 1 - v) / ROWS)
        data.materials.append(paint)
        ob = bpy.data.objects.new("face", data)
        ob.location, ob.parent = (0, 0, TD + .002), root
        scene.collection.objects.link(ob)
    if lying:
        root.rotation_euler = (0, 0, yaw)
        root.location = at
    else:
        root.rotation_euler = (math.pi / 2 - tip, 0, yaw)
        root.location = (at[0], at[1] + TD / 2, at[2] + TH / 2)


# 主角：發 中 白，中间一张靠前。
tile(28, (-1.22, .30, 0), .20)
tile(27, (0, -.12, 0), .0)
tile(29, (1.22, .30, 0), -.20)
# 前景散牌
tile(9, (-2.75, -.75, 0), .55, True)
tile(18, (2.55, -.95, 0), -.42, True)
tile(0, (3.75, -.35, 0), .28, True)
tile(26, (-3.95, .05, 0), -.35, True)
# 后排牌墙，左右延伸进虚化里。
for i in range(-13, 22):
    if abs(i - .5) < 1:
        continue
    for level in range(2):
        tile(None, (i * 1.03, 3.9 + .25 * math.sin(i * .5), level * TD), 0, True)

table = principled("lacquer", Base_Color=(.0022, .020, .016, 1), Roughness=.16, Coat_Weight=1.0, Coat_Roughness=.03)
bpy.ops.mesh.primitive_plane_add(size=80, location=(0, 0, 0))
bpy.context.object.data.materials.append(table)


def glow(color, strength):
    m = bpy.data.materials.new("glow")
    m.use_nodes = True
    n = m.node_tree.nodes
    n.clear()
    e, o = n.new("ShaderNodeEmission"), n.new("ShaderNodeOutputMaterial")
    e.inputs["Color"].default_value, e.inputs["Strength"].default_value = (*color, 1), strength
    m.node_tree.links.new(e.outputs[0], o.inputs[0])
    return m


red, amber, jade = glow((1, .035, .008), 1.15), glow((1, .36, .06), 2.6), glow((.03, .5, .28), .9)
# 灯笼与远处灯火
for x, y, z, r in ((-7.6, 15, 2.5, .85), (-3.1, 19, 3.1, .95), (2.0, 23, 2.7, .95), (6.6, 16, 2.9, .85), (12.2, 20, 2.4, 1.0), (17.5, 22, 3.2, 1.0), (-12.5, 22, 3.0, 1.0)):
    bpy.ops.mesh.primitive_uv_sphere_add(radius=r, location=(x, y, z), segments=32, ring_count=20)
    ob = bpy.context.object
    ob.scale = (1, 1, .82)
    ob.data.materials.append(red)
    bpy.ops.mesh.primitive_cylinder_add(radius=r * .42, depth=r * .25, location=(x, y, z - r * .86))
    bpy.context.object.data.materials.append(amber)
for _ in range(120):
    x, y, z = random.uniform(-26, 26), random.uniform(18, 34), random.uniform(-.5, 3.9)
    bpy.ops.mesh.primitive_ico_sphere_add(radius=random.uniform(.05, .13), location=(x, y, z), subdivisions=2)
    bpy.context.object.data.materials.append(random.choice((amber, amber, amber, red, jade)))


def area(at, target, size, power, color):
    light = bpy.data.lights.new("light", "AREA")
    light.shape, light.size, light.energy, light.color = "DISK", size, power, color
    ob = bpy.data.objects.new("light", light)
    ob.location = at
    ob.rotation_euler = (Vector(target) - Vector(at)).to_track_quat("-Z", "Y").to_euler()
    scene.collection.objects.link(ob)


area((-3.5, -5.5, 6.5), (0, 0, .7), 3.0, 520, (1, .93, .82))
area((6.5, 1.5, 4.5), (0, 0, .6), 2.0, 420, (1, .55, .22))
area((-7, 3.5, 3.5), (0, 0, .6), 2.0, 260, (.25, 1, .70))

world = bpy.data.worlds.new("world")
scene.world = world
world.use_nodes = True
world.node_tree.nodes["Background"].inputs["Color"].default_value = (.0035, .018, .016, 1)
world.node_tree.nodes["Background"].inputs["Strength"].default_value = 1

camera = bpy.data.cameras.new("camera")
camera.lens = 50
camera.shift_x = .205  # 主角落在画面左侧三分之一处，右侧留给表单
eye = bpy.data.objects.new("camera", camera)
eye.location = (0, -11.2, 2.55)
eye.rotation_euler = (Vector((0, 0, 1.15)) - eye.location).to_track_quat("-Z", "Y").to_euler()
camera.dof.use_dof, camera.dof.focus_distance, camera.dof.aperture_fstop = True, 10.9, .55
camera.dof.aperture_blades = 0
scene.collection.objects.link(eye)
scene.camera = eye

scene.render.engine = "CYCLES"
scene.cycles.device, scene.cycles.samples, scene.cycles.use_denoising = "CPU", SAMPLES, True
scene.render.resolution_x, scene.render.resolution_y = WIDTH, round(WIDTH * .5)
scene.view_settings.view_transform = "AgX"
scene.view_settings.look = "AgX - Medium High Contrast"
scene.render.image_settings.file_format = "PNG"
scene.render.filepath = TARGET
bpy.ops.render.render(write_still=True)
