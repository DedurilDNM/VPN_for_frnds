"""Шкаф VOOZDUH в комнате: модель, материалы, свет, рендер кадров.
blender -b --python scene.py -- OUT_DIR SCALE SAMPLES shot [shot...]
shots: base | open:<deg>[:lamp] | gears:<i> | dead:<deg> | anchors
"""
import bpy, bmesh, math, sys, os, json
from mathutils import Vector
from bpy_extras.object_utils import world_to_camera_view

argv = sys.argv[sys.argv.index("--") + 1:]
OUT, SCALE, SAMPLES, SHOTS = argv[0], float(argv[1]), int(argv[2]), argv[3:]
HERE = os.path.dirname(os.path.abspath(__file__)); TEX = HERE + "/tex"; FONT = HERE + "/../../android/app/src/main/res/font/montserrat_blackitalic.ttf"
os.makedirs(OUT, exist_ok=True)

W, D, HS, R = 0.70, 0.52, 0.86, 0.26
PL, DT = 0.07, 0.035
BACK = D - 0.05
WALL_Y = D + 0.10
RESX, RESY = 810, 1755

bpy.ops.wm.read_factory_settings(use_empty=True)
sc = bpy.context.scene

# ======================= геометрия =======================
def arch_pts(w, hs, r, z0=0.0, n=40, half=0, e=0.72):
    """Силуэт: прямые стенки + скруглённый купол (суперэллипс — «холодильник» 50-х)."""
    a0, a1 = (math.pi, 0.0) if half == 0 else ((math.pi, math.pi / 2) if half < 0 else (math.pi / 2, 0.0))
    pts = []
    for i in range(n + 1):
        a = a0 + (a1 - a0) * i / n; c, s = math.cos(a), math.sin(a)
        pts.append((math.copysign(abs(c) ** e, c) * w / 2, z0 + hs + (abs(s) ** e) * r))
    if half == 0: return [(-w / 2, z0)] + pts + [(w / 2, z0)]
    if half < 0: return [(-w / 2, z0)] + pts + [(0.0, z0)]
    return [(0.0, z0)] + pts + [(w / 2, z0)]

def rrect_pts(w, h, r, cx=0.0, cz=0.0, n=8):
    pts = []
    for (sx, sz, a0) in [(1, 1, 0), (-1, 1, 90), (-1, -1, 180), (1, -1, 270)]:
        ccx, ccz = cx + sx * (w / 2 - r), cz + sz * (h / 2 - r)
        for i in range(n + 1):
            a = math.radians(a0 + 90 * i / n); pts.append((ccx + math.cos(a) * r, ccz + math.sin(a) * r))
    return pts

def circle_pts(r, cx=0.0, cz=0.0, n=40):
    return [(cx + math.cos(2 * math.pi * i / n) * r, cz + math.sin(2 * math.pi * i / n) * r) for i in range(n)]

def link(ob): sc.collection.objects.link(ob); return ob

def prism(name, pts, y0, y1, mat=None, bevel=0.0, seg=3):
    me = bpy.data.meshes.new(name); bm = bmesh.new()
    f = [bm.verts.new((x, y0, z)) for x, z in pts]; b = [bm.verts.new((x, y1, z)) for x, z in pts]
    bm.faces.new(f[::-1]); bm.faces.new(b); n = len(pts)
    for i in range(n):
        j = (i + 1) % n; bm.faces.new((f[i], f[j], b[j], b[i]))
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces); bm.to_mesh(me); bm.free()
    ob = link(bpy.data.objects.new(name, me))
    if mat: ob.data.materials.append(mat)
    if bevel:
        m = ob.modifiers.new("bevel", "BEVEL"); m.width = bevel; m.segments = seg; m.limit_method = "ANGLE"
        m.angle_limit = math.radians(35); m.harden_normals = True
    for p in ob.data.polygons: p.use_smooth = True
    return ob

def cut(target, pts, y0, y1, inner_mat=None):
    """Вырез в объекте; стенки выреза получают материал inner_mat."""
    c = prism(target.name + "_cut", pts, y0, y1, inner_mat)
    m = target.modifiers.new("cut", "BOOLEAN"); m.object = c; m.operation = "DIFFERENCE"; m.solver = "EXACT"
    if inner_mat:
        m.material_mode = "TRANSFER"
        if inner_mat.name not in [s.name for s in target.data.materials if s]: target.data.materials.append(inner_mat)
    target.modifiers.move(len(target.modifiers) - 1, 0); c.hide_render = True; c.hide_viewport = True
    return c

def ring_frame(name, outer, inner, y0, y1, mat, bevel=0.003):
    o = prism(name, outer, y0, y1, mat, bevel); cut(o, inner, y0 - 0.02, y1 + 0.02); return o

def cyl(name, r, depth, loc, axis="Z", mat=None, verts=40, bevel=None):
    rot = {"Z": (0, 0, 0), "Y": (math.pi / 2, 0, 0), "X": (0, math.pi / 2, 0)}[axis]
    bpy.ops.mesh.primitive_cylinder_add(radius=r, depth=depth, location=loc, rotation=rot, vertices=verts)
    ob = bpy.context.object; ob.name = name
    if mat: ob.data.materials.append(mat)
    bpy.ops.object.shade_smooth()
    m = ob.modifiers.new("bevel", "BEVEL"); m.width = bevel if bevel is not None else min(r, depth) * 0.12; m.segments = 2
    m.limit_method = "ANGLE"; m.harden_normals = True
    return ob

def sphere(name, r, loc, mat, scale=(1, 1, 1)):
    bpy.ops.mesh.primitive_uv_sphere_add(radius=r, location=loc, segments=40, ring_count=20)
    ob = bpy.context.object; ob.name = name; ob.scale = scale; ob.data.materials.append(mat); bpy.ops.object.shade_smooth(); return ob

def box(name, size, loc, mat, bevel=0.004, rot=(0, 0, 0)):
    bpy.ops.mesh.primitive_cube_add(size=1, location=loc, rotation=rot)
    ob = bpy.context.object; ob.name = name; ob.scale = size; bpy.ops.object.transform_apply(scale=True)
    ob.data.materials.append(mat)
    if bevel:
        m = ob.modifiers.new("bevel", "BEVEL"); m.width = bevel; m.segments = 3; m.harden_normals = True
    bpy.ops.object.shade_smooth(); return ob

def bolt(loc, mat, r=0.009, axis="Y"):
    return cyl("bolt", r, 0.007, loc, axis, mat, verts=6, bevel=0.001)

def pipe(name, pts, r, mat, cyclic=False, res=4):
    cu = bpy.data.curves.new(name, "CURVE"); cu.dimensions = "3D"; cu.bevel_depth = r; cu.bevel_resolution = res
    sp = cu.splines.new("BEZIER"); sp.bezier_points.add(len(pts) - 1)
    for bp, p in zip(sp.bezier_points, pts):
        bp.co = p; bp.handle_left_type = bp.handle_right_type = "AUTO"
    sp.use_cyclic_u = cyclic
    ob = link(bpy.data.objects.new(name, cu)); ob.data.materials.append(mat); return ob

def decal(name, image, width, loc, mat_kw=None, face=-1, rot_deg=0.0, height=None):
    """Плоская наклейка в плоскости XZ. face=-1 — смотрит на камеру (−Y), face=1 — назад (+Y)."""
    img = bpy.data.images.load(f"{TEX}/{image}")
    h = height or width * img.size[1] / img.size[0]
    me = bpy.data.meshes.new(name); bm = bmesh.new()
    vs = [bm.verts.new(p) for p in [(-width / 2, 0, -h / 2), (width / 2, 0, -h / 2), (width / 2, 0, h / 2), (-width / 2, 0, h / 2)]]
    f = bm.faces.new(vs if face < 0 else vs[::-1]); uv = bm.loops.layers.uv.new()
    uvmap = {0: (0, 0), 1: (1, 0), 2: (1, 1), 3: (0, 1)}
    for l in f.loops:
        i = vs.index(l.vert); u, v = uvmap[i]; l[uv].uv = (u if face < 0 else 1 - u, v)
    bm.to_mesh(me); bm.free()
    ob = link(bpy.data.objects.new(name, me)); ob.location = loc; ob.rotation_euler = (0, math.radians(rot_deg), 0)
    m = bpy.data.materials.new(name); m.use_nodes = True; nt = m.node_tree; p = nt.nodes["Principled BSDF"]
    t = nt.nodes.new("ShaderNodeTexImage"); t.image = img; t.extension = "CLIP"
    nt.links.new(t.outputs["Color"], p.inputs["Base Color"]); nt.links.new(t.outputs["Alpha"], p.inputs["Alpha"])
    kw = {"Roughness": 0.6}; kw.update(mat_kw or {})
    for k, v in kw.items(): p.inputs[k].default_value = v
    ob.data.materials.append(m); ob.visible_shadow = False
    return ob

def gear(name, r, teeth, thick, loc, mat, hub_mat):
    pts = []
    for i in range(teeth * 4):
        a = 2 * math.pi * i / (teeth * 4); rr = r if (i % 4) in (1, 2) else r * 0.84
        pts.append((math.cos(a) * rr, math.sin(a) * rr))
    ob = prism(name, pts, 0, thick, mat, bevel=0.002, seg=2)
    for k in range(5):
        a = 2 * math.pi * k / 5 + 0.3
        cut(ob, circle_pts(r * 0.17, math.cos(a) * r * 0.5, math.sin(a) * r * 0.5, 20), -0.01, thick + 0.01)
    rim = ring_frame(name + "_rim", circle_pts(r * 0.8), circle_pts(r * 0.72), -0.004, 0.0, mat, bevel=0.001); rim.parent = ob
    hub = cyl(name + "_hub", r * 0.2, thick + 0.016, (0, thick / 2 - 0.004, 0), "Y", hub_mat); hub.parent = ob
    nut = cyl(name + "_nut", r * 0.1, 0.012, (0, -0.016, 0), "Y", mat, verts=6, bevel=0.001); nut.parent = ob
    ob.location = loc; return ob

# ======================= материалы =======================
def principled(name, color, rough=0.5, metal=0.0, coat=0.0):
    m = bpy.data.materials.new(name); m.use_nodes = True; p = m.node_tree.nodes["Principled BSDF"]
    p.inputs["Base Color"].default_value = (*color, 1); p.inputs["Roughness"].default_value = rough
    p.inputs["Metallic"].default_value = metal; p.inputs["Coat Weight"].default_value = coat
    return m

class NT:
    """Короткая запись узлов шейдера."""
    def __init__(self, name):
        self.m = bpy.data.materials.new(name); self.m.use_nodes = True
        self.N = self.m.node_tree.nodes; self.L = self.m.node_tree.links; self.N.clear()
        self.out = self.N.new("ShaderNodeOutputMaterial")
    def node(self, t, **kw):
        n = self.N.new(t)
        for k, v in kw.items(): n.inputs[k].default_value = v
        return n
    def math(self, op, a, b=None):
        n = self.N.new("ShaderNodeMath"); n.operation = op
        for i, v in enumerate((a, b)):
            if v is None: continue
            if isinstance(v, (int, float)): n.inputs[i].default_value = v
            else: self.L.new(v, n.inputs[i])
        return n.outputs[0]
    def ramp(self, inp, p0, p1, c0=(0, 0, 0, 1), c1=(1, 1, 1, 1)):
        r = self.N.new("ShaderNodeValToRGB"); e = r.color_ramp.elements
        e[0].position, e[1].position, e[0].color, e[1].color = p0, p1, c0, c1
        self.L.new(inp, r.inputs[0]); return r.outputs[0]
    def mix(self, fac, a, b, mode="MIX"):
        n = self.N.new("ShaderNodeMix"); n.data_type = "RGBA"; n.blend_type = mode
        for sock, v in ((n.inputs[0], fac), (n.inputs[6], a), (n.inputs[7], b)):
            if isinstance(v, (int, float, tuple)): sock.default_value = v
            else: self.L.new(v, sock)
        return n.outputs[2]
    def noise(self, vec, scale, detail=6.0, rough=0.6, mapping=None):
        if mapping:
            mp = self.N.new("ShaderNodeMapping"); mp.inputs["Scale"].default_value = mapping; self.L.new(vec, mp.inputs["Vector"]); vec = mp.outputs[0]
        n = self.node("ShaderNodeTexNoise", Scale=scale, Detail=detail, Roughness=rough); self.L.new(vec, n.inputs["Vector"]); return n
    def bsdf(self, **kw):
        n = self.N.new("ShaderNodeBsdfPrincipled")
        for k, v in kw.items():
            if isinstance(v, (int, float, tuple)): n.inputs[k].default_value = v
            else: self.L.new(v, n.inputs[k])
        return n
    def mix_shader(self, fac, a, b):
        n = self.N.new("ShaderNodeMixShader"); self.L.new(fac, n.inputs[0]); self.L.new(a, n.inputs[1]); self.L.new(b, n.inputs[2]); return n.outputs[0]

def worn_paint(name, color, coat=0.6, wear=1.0, dirt=1.0):
    """Эмаль: оттенок пятнами, грязь книзу и в стыках, потёки, сколы до грунта и металла по рёбрам и пятнами, царапины."""
    t = NT(name); L = t.L
    tc = t.N.new("ShaderNodeTexCoord"); obj = tc.outputs["Object"]
    geo = t.N.new("ShaderNodeNewGeometry")
    sep = t.N.new("ShaderNodeSeparateXYZ"); L.new(geo.outputs["Position"], sep.inputs[0])
    big = t.noise(obj, 2.5, 6.0, 0.55); fine = t.noise(obj, 40.0, 10.0, 0.7)
    c0 = tuple(x * 0.72 for x in color) + (1,); c1 = tuple(min(1, x * 1.22) for x in color) + (1,)
    col = t.ramp(big.outputs["Fac"], 0.35, 0.7, c0, c1)
    ao = t.N.new("ShaderNodeAmbientOcclusion"); ao.inputs["Distance"].default_value = 0.07; ao.samples = 6
    col = t.mix(0.9 * dirt, col, t.ramp(ao.outputs["AO"], 0.25, 0.95, (0.16, 0.12, 0.09, 1), (1, 1, 1, 1)), "MULTIPLY")
    col = t.mix(0.75 * dirt, col, t.ramp(sep.outputs["Z"], 0.04, 0.45, (0.4, 0.31, 0.25, 1), (1, 1, 1, 1)), "MULTIPLY")
    streak = t.noise(obj, 3.0, 4.0, mapping=(34, 34, 1.4))
    col = t.mix(0.6 * dirt, col, t.ramp(streak.outputs["Fac"], 0.48, 0.78, (1, 1, 1, 1), (0.55, 0.44, 0.36, 1)), "MULTIPLY")
    # сколы
    bev = t.N.new("ShaderNodeBevel"); bev.inputs["Radius"].default_value = 0.022; bev.samples = 6
    dp = t.N.new("ShaderNodeVectorMath"); dp.operation = "DOT_PRODUCT"; L.new(bev.outputs[0], dp.inputs[0]); L.new(geo.outputs["Normal"], dp.inputs[1])
    edge = t.math("MULTIPLY", t.math("MULTIPLY", t.math("SUBTRACT", 1.0, dp.outputs["Value"]), 26.0 * wear), fine.outputs["Fac"])
    dist = t.N.new("ShaderNodeVectorMath"); dist.operation = "ADD"; L.new(obj, dist.inputs[0])
    sc_ = t.N.new("ShaderNodeVectorMath"); sc_.operation = "SCALE"; sc_.inputs["Scale"].default_value = 0.08
    L.new(fine.outputs["Color"], sc_.inputs[0]); L.new(sc_.outputs[0], dist.inputs[1])
    vor = t.node("ShaderNodeTexVoronoi", Scale=11.0); L.new(dist.outputs[0], vor.inputs["Vector"])
    spots = t.math("MULTIPLY", t.math("LESS_THAN", vor.outputs["Distance"], 0.09 * wear), t.math("GREATER_THAN", big.outputs["Fac"], 0.47))
    mask = t.math("MAXIMUM", edge, spots)
    chipP = t.ramp(mask, 0.5, 0.55); chipM = t.ramp(mask, 0.8, 0.85)
    scr = t.noise(obj, 4.0, 2.0, mapping=(90, 4, 8))
    col = t.mix(t.ramp(scr.outputs["Fac"], 0.75, 0.77), col, (0.2, 0.13, 0.1, 1))
    rough = t.N.new("ShaderNodeMapRange"); L.new(fine.outputs["Fac"], rough.inputs[0])
    for i, v in ((1, 0.3), (2, 0.7), (3, 0.26), (4, 0.5)): rough.inputs[i].default_value = v
    bump = t.N.new("ShaderNodeBump"); bump.inputs["Strength"].default_value = 0.3; bump.inputs["Distance"].default_value = 0.002; L.new(chipP, bump.inputs["Height"])
    bump2 = t.N.new("ShaderNodeBump"); bump2.inputs["Strength"].default_value = 0.04; L.new(big.outputs["Fac"], bump2.inputs["Height"]); L.new(bump2.outputs[0], bump.inputs["Normal"])
    paint = t.bsdf(**{"Base Color": col, "Roughness": rough.outputs[0], "Coat Weight": coat, "Coat Roughness": 0.15, "Normal": bump.outputs[0]})
    primer = t.bsdf(**{"Base Color": (0.085, 0.055, 0.04, 1), "Roughness": 0.85, "Normal": bump.outputs[0]})
    metal = t.bsdf(**{"Base Color": t.ramp(fine.outputs["Fac"], 0.4, 0.7, (0.5, 0.5, 0.5, 1), (0.26, 0.13, 0.055, 1)), "Metallic": 1.0, "Roughness": 0.45})
    s = t.mix_shader(chipM, t.mix_shader(chipP, paint.outputs[0], primer.outputs[0]), metal.outputs[0])
    L.new(s, t.out.inputs["Surface"]); return t.m

def worn_metal(name, color, rough=0.3, grime=0.6):
    """Металл с разводами и грязью в углублениях."""
    t = NT(name); tc = t.N.new("ShaderNodeTexCoord"); obj = tc.outputs["Object"]
    n = t.noise(obj, 30.0, 8.0, 0.7); big = t.noise(obj, 4.0, 4.0)
    ao = t.N.new("ShaderNodeAmbientOcclusion"); ao.inputs["Distance"].default_value = 0.03; ao.samples = 4
    col = t.mix(grime, (*color, 1), t.ramp(ao.outputs["AO"], 0.3, 0.95, (0.12, 0.09, 0.07, 1), (1, 1, 1, 1)), "MULTIPLY")
    col = t.mix(t.ramp(big.outputs["Fac"], 0.55, 0.8), col, t.mix(0.5, col, (0.2, 0.12, 0.06, 1)))
    r = t.N.new("ShaderNodeMapRange"); t.L.new(n.outputs["Fac"], r.inputs[0]); r.inputs[3].default_value = rough * 0.6; r.inputs[4].default_value = min(1, rough * 1.9)
    b = t.bsdf(**{"Base Color": col, "Metallic": 1.0, "Roughness": r.outputs[0]})
    t.L.new(b.outputs[0], t.out.inputs["Surface"]); return t.m

def thin_glass(name, tint=(0.92, 0.97, 0.95), rough=0.02):
    """Дешёвое по шуму стекло: прозрачность + блик по Френелю."""
    t = NT(name)
    tr = t.N.new("ShaderNodeBsdfTransparent"); tr.inputs["Color"].default_value = (*tint, 1)
    gl = t.N.new("ShaderNodeBsdfGlossy"); gl.inputs["Roughness"].default_value = rough
    fr = t.node("ShaderNodeFresnel", IOR=1.5)
    f = t.math("ADD", t.math("MULTIPLY", fr.outputs[0], 1.6), 0.03)
    t.L.new(t.mix_shader(f, tr.outputs[0], gl.outputs[0]), t.out.inputs["Surface"]); return t.m

def emissive(name, color, strength):
    m = principled(name, color); p = m.node_tree.nodes["Principled BSDF"]
    p.inputs["Emission Color"].default_value = (*color, 1); p.inputs["Emission Strength"].default_value = strength; return m

def copper_coil(name):
    t = NT(name); tc = t.N.new("ShaderNodeTexCoord")
    w = t.node("ShaderNodeTexWave", Scale=160.0, Distortion=0.0); w.bands_direction = "X"; t.L.new(tc.outputs["Object"], w.inputs["Vector"])
    bump = t.N.new("ShaderNodeBump"); bump.inputs["Strength"].default_value = 0.6; bump.inputs["Distance"].default_value = 0.002; t.L.new(w.outputs["Fac"], bump.inputs["Height"])
    b = t.bsdf(**{"Base Color": t.ramp(w.outputs["Fac"], 0.2, 0.9, (0.25, 0.09, 0.03, 1), (0.75, 0.33, 0.13, 1)), "Metallic": 1.0, "Roughness": 0.35, "Normal": bump.outputs[0]})
    t.L.new(b.outputs[0], t.out.inputs["Surface"]); return t.m

ENAMEL = worn_paint("enamel", (0.30, 0.012, 0.008), coat=0.7)
CREAM = worn_paint("cream", (0.56, 0.50, 0.38), coat=0.15, wear=0.75, dirt=1.2)
CHROME = worn_metal("chrome", (0.86, 0.86, 0.88), rough=0.08, grime=0.75)
STEEL = worn_metal("steel", (0.36, 0.35, 0.33), rough=0.4)
BRASS = worn_metal("brass", (0.72, 0.5, 0.2), rough=0.28)
COPPER = copper_coil("copper")
RUBBER = principled("rubber", (0.025, 0.025, 0.025), rough=0.75)
BAKELITE = principled("bakelite", (0.05, 0.025, 0.018), rough=0.3, coat=0.5)
RED_BTN = principled("redbtn", (0.55, 0.015, 0.01), rough=0.14, coat=1.0)
GLASS = thin_glass("glass")
BADGE = principled("badge", (0.85, 0.8, 0.66), rough=0.32, metal=1.0)
SCREEN = principled("screen", (0.004, 0.018, 0.011), rough=0.05, coat=1.0)
RECESS = principled("recess", (0.018, 0.016, 0.014), rough=0.65)
FILAMENT = emissive("filament", (1.0, 0.42, 0.1), 0.0)
NIXIE_IN = principled("nixie_in", (0.03, 0.02, 0.016), rough=0.5, metal=0.6)
CABLES = [principled(f"cable{i}", c, rough=0.5) for i, c in enumerate([(0.38, 0.025, 0.018), (0.04, 0.1, 0.32), (0.5, 0.33, 0.05), (0.025, 0.025, 0.025), (0.5, 0.48, 0.42)])]

# ======================= корпус =======================
body = prism("body", arch_pts(W, HS, R, PL), 0.0, D, ENAMEL, bevel=0.03, seg=5)
cut(body, arch_pts(W - 0.07, HS - 0.02, R - 0.035, PL + 0.04), -0.05, BACK, CREAM)
plinth = box("plinth", (W + 0.03, D + 0.01, PL * 0.75), (0, D / 2, PL * 0.375), STEEL, bevel=0.008)
box("toekick", (W - 0.06, 0.02, PL * 0.6), (0, -0.004, PL * 0.4), RUBBER, bevel=0.002)
sphere("knob", 0.034, (W / 2 + 0.036, 0.12, PL + HS - 0.02), CHROME)
cyl("knob_stem", 0.011, 0.05, (W / 2 + 0.01, 0.12, PL + HS - 0.02), "X", CHROME)
cyl("knob_base", 0.022, 0.008, (W / 2 + 0.003, 0.12, PL + HS - 0.02), "X", CHROME)
# кабель питания в розетку
pipe("power", [(W / 2 - 0.02, D - 0.06, 0.16), (W / 2 + 0.12, D - 0.02, 0.05), (W / 2 + 0.35, WALL_Y - 0.05, 0.03), (W / 2 + 0.5, WALL_Y - 0.03, 0.2), (W / 2 + 0.5, WALL_Y - 0.02, 0.36)], 0.009, RUBBER)

# ======================= внутренности =======================
YG = BACK - 0.075   # плоскость шестерён
prism("bracket", rrect_pts(0.46, 0.30, 0.04, -0.03, 0.865), BACK - 0.022, BACK + 0.002, CREAM, bevel=0.006)
for x, z in ((-0.235, 0.74), (0.175, 0.74), (-0.235, 0.99), (0.175, 0.99)): bolt((x, BACK - 0.026, z), STEEL)
g1 = gear("gear1", 0.115, 14, 0.024, (-0.16, YG, 0.90), STEEL, BRASS)
g2 = gear("gear2", 0.072, 9, 0.024, (0.0, YG, 0.80), BRASS, STEEL)
g3 = gear("gear3", 0.055, 7, 0.024, (0.105, YG, 0.865), STEEL, BRASS)
for g in (g1, g2, g3):   # оси
    cyl(g.name + "_axle", 0.016, 0.06, (g.location.x, BACK - 0.045, g.location.z), "Y", STEEL)
GEARS = [(g1, 14, 1), (g2, 9, -1), (g3, 7, 1)]
# литой кожух мотора
mx, mz = 0.205, 1.0
cyl("motor", 0.078, 0.13, (mx, BACK - 0.065, mz), "Y", CREAM, bevel=0.012)
cyl("motor_flange", 0.088, 0.02, (mx, BACK - 0.11, mz), "Y", CREAM, bevel=0.004)
cyl("motor_cap", 0.04, 0.03, (mx, BACK - 0.135, mz), "Y", CREAM, bevel=0.008)
cyl("motor_shaft", 0.012, 0.03, (mx, BACK - 0.155, mz), "Y", CHROME)
for k in range(6):
    a = math.pi / 3 * k + 0.2; bolt((mx + math.cos(a) * 0.066, BACK - 0.122, mz + math.sin(a) * 0.066), STEEL, r=0.007)
# лампа
tx, tz = 0.245, 0.80
cyl("tube_base", 0.03, 0.035, (tx, YG, tz - 0.092), "Z", BAKELITE)
cyl("tube_collar", 0.032, 0.008, (tx, YG, tz - 0.074), "Z", BRASS)
cyl("tube_glass", 0.026, 0.15, (tx, YG, tz), "Z", GLASS, bevel=0.012)
cyl("tube_plate", 0.012, 0.085, (tx, YG, tz - 0.005), "Z", NIXIE_IN, verts=12)
cyl("filament", 0.004, 0.1, (tx, YG - 0.013, tz - 0.005), "Z", FILAMENT, verts=10)
lamp_light = bpy.data.lights.new("lamp_glow", "POINT"); lamp_light.color = (1.0, 0.5, 0.2); lamp_light.energy = 0.0; lamp_light.shadow_soft_size = 0.03
ll = link(bpy.data.objects.new("lamp_glow", lamp_light)); ll.location = (tx - 0.01, YG - 0.05, tz)
# перегородки-уголки
for z in (0.675, 0.425):
    box("rail", (W - 0.08, 0.10, 0.012), (0, BACK - 0.05, z), STEEL, bevel=0.002)
    box("rail_lip", (W - 0.08, 0.012, 0.03), (0, BACK - 0.098, z - 0.009), STEEL, bevel=0.002)
    for x in (-0.27, -0.09, 0.09, 0.27): bolt((x, BACK - 0.106, z - 0.009), STEEL, r=0.006)
# короб с газоразрядными лампами (цифры рисует приложение)
nx, nz = -0.15, 0.555
box("nixie_box", (0.24, 0.09, 0.15), (nx, BACK - 0.05, nz), BAKELITE, bevel=0.01)
ring_frame("nixie_bezel", rrect_pts(0.21, 0.125, 0.02, nx, nz), rrect_pts(0.18, 0.095, 0.012, nx, nz), BACK - 0.103, BACK - 0.094, BRASS)
prism("nixie_back", rrect_pts(0.18, 0.095, 0.012, nx, nz), BACK - 0.097, BACK - 0.095, RECESS)
NIX = []
for k in range(2):
    c = (nx - 0.042 + k * 0.084, BACK - 0.115, nz)
    cyl(f"nixie{k}", 0.03, 0.085, c, "Z", GLASS, bevel=0.014)
    cyl(f"nixie_mesh{k}", 0.021, 0.06, (c[0], c[1] + 0.008, c[2]), "Z", NIXIE_IN, verts=14)
    NIX.append(Vector((c[0], c[1] - 0.012, c[2])))
# щиток с тумблерами
box("panel", (0.075, 0.03, 0.17), (0.035, BACK - 0.015, 0.555), CREAM, bevel=0.006)
for k in range(3):
    z = 0.505 + k * 0.05
    cyl(f"sw_nut{k}", 0.011, 0.006, (0.035, BACK - 0.033, z), "Y", CHROME, verts=6, bevel=0.001)
    cyl(f"sw{k}", 0.0055, 0.04, (0.035, BACK - 0.05, z + (0.008 if k != 1 else -0.008)), "Y", CHROME, verts=12).rotation_euler.x += (0.45 if k != 1 else -0.45)
# кнопка ОТКЛ на плите
ox, oz = 0.185, 0.575
prism("off_plate", rrect_pts(0.17, 0.19, 0.02, ox, 0.555), BACK - 0.02, BACK + 0.002, CREAM, bevel=0.006)
cyl("off_ring", 0.047, 0.03, (ox, BACK - 0.035, oz), "Y", STEEL, bevel=0.006)
cyl("off_collar", 0.039, 0.012, (ox, BACK - 0.052, oz), "Y", RUBBER)
sphere("off_btn", 0.034, (ox, BACK - 0.062, oz), RED_BTN, (1, 0.5, 1))
OFF_POS = Vector((ox, BACK - 0.08, oz))
decal("otkl", "otkl.png", 0.085, (ox, BACK - 0.0225, 0.487))
for x, z in ((ox - 0.07, 0.635), (ox + 0.07, 0.635), (ox - 0.07, 0.475), (ox + 0.07, 0.475)): bolt((x, BACK - 0.024, z), STEEL, r=0.006)
# трансформатор
cx_, cz_ = -0.15, 0.27
cyl("coil", 0.07, 0.17, (cx_, BACK - 0.11, cz_), "X", COPPER, bevel=0.01)
for s in (-1, 1): cyl("coil_cap", 0.082, 0.022, (cx_ + s * 0.095, BACK - 0.11, cz_), "X", CREAM, bevel=0.005)
box("coil_core", (0.25, 0.05, 0.05), (cx_, BACK - 0.11, cz_), STEEL, bevel=0.004)
box("coil_foot", (0.26, 0.16, 0.02), (cx_, BACK - 0.1, cz_ - 0.09), CREAM, bevel=0.004)
for s in (-1, 1): cyl("coil_term", 0.008, 0.03, (cx_ + s * 0.05, BACK - 0.11, cz_ + 0.078), "Z", BRASS, verts=10)
# насос
px_, pz_ = 0.165, 0.255
box("pump", (0.21, 0.15, 0.2), (px_, BACK - 0.075, pz_), CREAM, bevel=0.03)
cyl("pump_cover", 0.07, 0.03, (px_, BACK - 0.16, pz_), "Y", CREAM, bevel=0.008)
cyl("pump_hub", 0.026, 0.02, (px_, BACK - 0.18, pz_), "Y", STEEL)
for k in range(5):
    a = 2 * math.pi / 5 * k + 0.5; bolt((px_ + math.cos(a) * 0.055, BACK - 0.177, pz_ + math.sin(a) * 0.055), STEEL, r=0.006)
# трубы
pipe("pipe1", [(px_ + 0.07, BACK - 0.08, pz_ + 0.1), (0.292, BACK - 0.06, 0.40), (0.292, BACK - 0.06, 0.62), (0.292, BACK - 0.06, 0.93), (0.262, BACK - 0.06, 1.0)], 0.012, STEEL)
pipe("pipe2", [(px_ - 0.06, BACK - 0.08, pz_ + 0.1), (0.1, BACK - 0.03, 0.40), (0.1, BACK - 0.03, 0.47)], 0.009, BRASS)
for z in (0.5, 0.72): cyl("pipe_clamp", 0.017, 0.014, (0.292, BACK - 0.06, z), "Z", STEEL, verts=16)
# жгут проводов: от короба через хомуты к насосу
for i in range(5):
    dz = i * 0.021; dy = (i % 2) * 0.012
    pipe(f"cable{i}", [(-0.305, BACK - 0.04 - dy, 0.405 - dz * 0.2), (-0.2, BACK - 0.17 - dy, 0.40 - dz * 0.55), (-0.02, BACK - 0.2 - dy, 0.385 - dz * 0.7),
                       (0.12, BACK - 0.19 - dy, 0.40 - dz * 0.55), (0.26, BACK - 0.17 - dy, 0.405 - dz * 0.4), (0.305, BACK - 0.05 - dy, 0.41 - dz * 0.2)], 0.0085, CABLES[i])
for x, z in ((-0.2, 0.375), (0.12, 0.375)):
    box("harness_clip", (0.014, 0.05, 0.085), (x, BACK - 0.175, z), STEEL, bevel=0.003)
# провода от короба вверх к мотору
for i in range(3):
    pipe(f"wire_up{i}", [(nx + 0.09 + i * 0.01, BACK - 0.02, 0.63), (-0.02 + i * 0.012, BACK - 0.015, 0.70), (-0.3 + i * 0.012, BACK - 0.015, 0.72 + i * 0.01), (-0.3 + i * 0.012, BACK - 0.02, 1.0)], 0.005, CABLES[(i * 2) % 5])
decal("marker20", "marker20.png", 0.11, (-0.03, BACK - 0.001, 1.085))
decal("marker_off", "marker_off.png", 0.2, (-0.14, BACK - 0.001, 0.165))

# ======================= двери =======================
ANCH = {}
def door(side):
    pts = arch_pts(W, HS, R, PL, half=side); gap = 0.0015
    pts = [(x - gap if side < 0 and x > -0.001 else (x + gap if side > 0 and x < 0.001 else x), z) for x, z in pts]
    d = prism(f"door{side}", pts, -DT, 0.0, ENAMEL, bevel=0.012, seg=4)
    parts = [d]; fy = -DT
    def hole(shape): cut(d, shape, fy - 0.02, fy + 0.022, RECESS)
    if side < 0:
        cx, cz = -0.19, PL + HS + 0.0
        hole(rrect_pts(0.152, 0.107, 0.03, cx, cz))
        parts.append(ring_frame("screen_bezel", rrect_pts(0.192, 0.147, 0.045, cx, cz), rrect_pts(0.15, 0.105, 0.03, cx, cz), fy - 0.014, fy + 0.001, CHROME, bevel=0.005))
        parts.append(prism("screen", rrect_pts(0.152, 0.107, 0.03, cx, cz), fy + 0.008, fy + 0.02, SCREEN))
        ANCH["screen"] = (Vector((cx, fy + 0.008, cz)), 0.152, 0.107)
        badge = bpy.data.curves.new("badge", "FONT"); badge.body = "ВОЗДУХ"; badge.font = bpy.data.fonts.load(FONT)
        badge.size = 0.062; badge.extrude = 0.004; badge.bevel_depth = 0.0012; badge.align_x = "CENTER"
        bo = link(bpy.data.objects.new("badge", badge)); bo.rotation_euler = (math.pi / 2, 0, 0); bo.location = (-0.18, fy - 0.001, PL + 0.40)
        bo.data.materials.append(BADGE); parts.append(bo)
        parts.append(decal("svoi", "svoi.png", 0.2, (-0.185, fy - 0.0006, PL + 0.275), rot_deg=5))
    else:
        cx, cz = 0.18, PL + HS + 0.0
        hole(rrect_pts(0.144, 0.104, 0.03, cx, cz))
        parts.append(ring_frame("gauge_bezel", rrect_pts(0.184, 0.144, 0.045, cx, cz), rrect_pts(0.142, 0.102, 0.03, cx, cz), fy - 0.014, fy + 0.001, CHROME, bevel=0.005))
        parts.append(prism("dial_back", rrect_pts(0.144, 0.104, 0.03, cx, cz), fy + 0.014, fy + 0.02, RECESS))
        parts.append(decal("dial", "dial.png", 0.144, (cx, fy + 0.0135, cz), height=0.104))
        parts.append(prism("gauge_glass", rrect_pts(0.144, 0.104, 0.03, cx, cz), fy - 0.004, fy - 0.002, GLASS))
        dj = json.load(open(TEX + "/dial.json"))
        ANCH["needle"] = (Vector((cx, fy + 0.01, cz - 0.052 + 0.104 * dj["pivot_v"])), 0.104 * dj["len_v"] * 0.95)
        parts.append(cyl("pusk_ring", 0.043, 0.022, (0.13, fy - 0.004, PL + 0.36), "Y", CHROME, bevel=0.005))
        parts.append(cyl("pusk_collar", 0.034, 0.01, (0.13, fy - 0.016, PL + 0.36), "Y", RUBBER))
        parts.append(sphere("pusk", 0.03, (0.13, fy - 0.022, PL + 0.36), RED_BTN, (1, 0.55, 1)))
        ANCH["pusk"] = (Vector((0.13, fy - 0.03, PL + 0.36)), 0.043)
        parts.append(decal("pusk_lbl", "pusk.png", 0.085, (0.13, fy - 0.0006, PL + 0.292)))
        parts.append(decal("vz01", "vz01.png", 0.1, (0.24, fy - 0.0006, PL + 0.235)))
    # хромовая полоса
    x0, x1 = (-W / 2 + 0.035, -0.006) if side < 0 else (0.006, W / 2 - 0.035)
    parts.append(cyl("trim", 0.009, x1 - x0, ((x0 + x1) / 2, fy - 0.003, PL + HS - 0.17), "X", CHROME, bevel=0.004))
    # половина арки — окно выдачи
    az, ar = PL + 0.52, 0.15
    def half_arch(r):
        p = [(0.0, az)]
        for i in range(25):
            a = math.pi / 2 + (math.pi / 2) * i / 24 if side < 0 else math.pi / 2 - (math.pi / 2) * i / 24
            p.append((math.cos(a) * r, az + math.sin(a) * r * 1.05))
        return p
    inner_p = half_arch(ar - 0.022)
    hole(inner_p)
    parts.append(ring_frame("arch_bezel", half_arch(ar), inner_p, fy - 0.012, fy + 0.001, CHROME, bevel=0.004))
    parts.append(prism("arch_floor", inner_p, fy + 0.017, fy + 0.021, RECESS))
    parts.append(prism("arch_glass", inner_p, fy - 0.004, fy - 0.002, GLASS))
    # жалюзи внизу
    lx = -0.18 if side < 0 else 0.18
    for k in range(4): hole(rrect_pts(0.22, 0.014, 0.006, lx, PL + 0.075 + k * 0.03))
    # петли
    hx = -W / 2 - 0.006 if side < 0 else W / 2 + 0.006
    for z in (PL + 0.14, PL + HS - 0.06):
        parts.append(cyl("hinge", 0.012, 0.09, (hx, -DT / 2, z), "Z", CHROME))
        parts.append(box("hinge_leaf", (0.03, 0.006, 0.07), (hx - math.copysign(0.02, hx), -DT - 0.002, z), CHROME, bevel=0.002))
    # изнанка двери: кремовая панель с рёбрами
    ip = arch_pts(W - 0.11, HS - 0.045, R - 0.055, PL + 0.055, half=side)
    ip = [(x + (-0.022 if side < 0 else 0.022) if abs(x) < 0.001 else x, z) for x, z in ip]
    parts.append(prism("door_inner", ip, 0.0, 0.007, CREAM, bevel=0.004))
    ix = -0.185 if side < 0 else 0.185
    for z in (PL + 0.22, PL + 0.62): parts.append(box("door_rib", (0.25, 0.016, 0.03), (ix, 0.014, z), CREAM, bevel=0.006))
    if side < 0: parts.append(decal("sticker", "sticker.png", 0.15, (ix, 0.0078, PL + 0.43), face=1, rot_deg=5, mat_kw={"Roughness": 0.7}))
    else: parts.append(decal("door_plate", "door_plate.png", 0.16, (ix, 0.0078, PL + 0.42), face=1, rot_deg=-3))
    piv = link(bpy.data.objects.new(f"pivot{side}", None))
    piv.location = (-W / 2 if side < 0 else W / 2, -DT / 2, 0)
    bpy.context.view_layer.update()
    for p in parts:
        p.parent = piv; p.matrix_parent_inverse = piv.matrix_world.inverted()
    return piv

doorL = door(-1); doorR = door(1)

# ======================= комната =======================
def wall_material():
    t = NT("wall"); L = t.L
    geo = t.N.new("ShaderNodeNewGeometry"); pos = geo.outputs["Position"]
    sep = t.N.new("ShaderNodeSeparateXYZ"); L.new(pos, sep.inputs[0])
    big = t.noise(pos, 1.6, 5.0); fine = t.noise(pos, 28.0, 8.0, 0.7); mid = t.noise(pos, 7.0, 6.0)
    line = t.math("ADD", sep.outputs["Z"], t.math("MULTIPLY", fine.outputs["Fac"], 0.006))
    is_paint = t.math("LESS_THAN", line, 1.56)
    is_stripe = t.math("MULTIPLY", t.math("GREATER_THAN", line, 1.56), t.math("LESS_THAN", line, 1.585))
    paint = t.ramp(big.outputs["Fac"], 0.3, 0.75, (0.03, 0.085, 0.075, 1), (0.055, 0.125, 0.105, 1))
    white = t.ramp(mid.outputs["Fac"], 0.3, 0.8, (0.42, 0.40, 0.35, 1), (0.6, 0.58, 0.52, 1))
    col = t.mix(is_paint, white, paint); col = t.mix(is_stripe, col, (0.13, 0.03, 0.02, 1))
    # облупившаяся краска → штукатурка
    vor = t.node("ShaderNodeTexVoronoi", Scale=5.0); d = t.N.new("ShaderNodeVectorMath"); d.operation = "ADD"; L.new(pos, d.inputs[0])
    s = t.N.new("ShaderNodeVectorMath"); s.operation = "SCALE"; s.inputs["Scale"].default_value = 0.12; L.new(fine.outputs["Color"], s.inputs[0]); L.new(s.outputs[0], d.inputs[1]); L.new(d.outputs[0], vor.inputs["Vector"])
    chip = t.math("MULTIPLY", t.math("MULTIPLY", t.math("LESS_THAN", vor.outputs["Distance"], 0.13), t.math("GREATER_THAN", big.outputs["Fac"], 0.52)), is_paint)
    col = t.mix(chip, col, (0.36, 0.33, 0.28, 1))
    # грязь у пола и потёки
    col = t.mix(0.85, col, t.ramp(sep.outputs["Z"], 0.0, 0.5, (0.35, 0.3, 0.25, 1), (1, 1, 1, 1)), "MULTIPLY")
    streak = t.noise(pos, 2.0, 3.0, mapping=(9, 9, 0.5))
    col = t.mix(0.5, col, t.ramp(streak.outputs["Fac"], 0.5, 0.8, (1, 1, 1, 1), (0.6, 0.55, 0.5, 1)), "MULTIPLY")
    rough = t.mix(t.math("MULTIPLY", is_paint, t.math("SUBTRACT", 1.0, chip)), (0.9, 0.9, 0.9, 1), (0.38, 0.38, 0.38, 1))
    bump = t.N.new("ShaderNodeBump"); bump.inputs["Strength"].default_value = 0.35; bump.inputs["Distance"].default_value = 0.004
    h = t.math("SUBTRACT", t.math("ADD", t.math("MULTIPLY", mid.outputs["Fac"], 0.5), t.math("MULTIPLY", fine.outputs["Fac"], 0.3)), t.math("MULTIPLY", chip, 0.4))
    L.new(h, bump.inputs["Height"])
    b = t.bsdf(**{"Base Color": col, "Roughness": rough, "Normal": bump.outputs[0]})
    L.new(b.outputs[0], t.out.inputs["Surface"]); return t.m

def floor_material():
    t = NT("floor"); L = t.L
    geo = t.N.new("ShaderNodeNewGeometry"); pos = geo.outputs["Position"]
    mp = t.N.new("ShaderNodeMapping"); mp.inputs["Rotation"].default_value = (0, 0, math.radians(45)); L.new(pos, mp.inputs["Vector"])
    ch = t.node("ShaderNodeTexChecker", Scale=5.2); ch.inputs["Color1"].default_value = (0.26, 0.2, 0.13, 1); ch.inputs["Color2"].default_value = (0.035, 0.03, 0.027, 1)
    L.new(mp.outputs[0], ch.inputs["Vector"])
    br = t.node("ShaderNodeTexBrick", Scale=5.2); br.offset = 0.0; br.inputs["Mortar Size"].default_value = 0.012; br.inputs["Brick Width"].default_value = 1.0; br.inputs["Row Height"].default_value = 1.0
    L.new(mp.outputs[0], br.inputs["Vector"])
    big = t.noise(pos, 1.3, 5.0); fine = t.noise(pos, 35.0, 8.0, 0.7)
    col = t.mix(br.outputs["Fac"], ch.outputs["Color"], (0.05, 0.045, 0.04, 1))
    col = t.mix(0.7, col, t.ramp(big.outputs["Fac"], 0.3, 0.75, (0.5, 0.45, 0.4, 1), (1, 1, 1, 1)), "MULTIPLY")
    r = t.N.new("ShaderNodeMapRange"); L.new(t.math("ADD", t.math("MULTIPLY", big.outputs["Fac"], 0.7), t.math("MULTIPLY", fine.outputs["Fac"], 0.3)), r.inputs[0])
    r.inputs[1].default_value = 0.3; r.inputs[2].default_value = 0.75; r.inputs[3].default_value = 0.16; r.inputs[4].default_value = 0.6
    bump = t.N.new("ShaderNodeBump"); bump.inputs["Strength"].default_value = 0.5; bump.inputs["Distance"].default_value = 0.002
    L.new(t.math("SUBTRACT", t.math("MULTIPLY", fine.outputs["Fac"], 0.15), br.outputs["Fac"]), bump.inputs["Height"])
    b = t.bsdf(**{"Base Color": col, "Roughness": r.outputs[0], "Normal": bump.outputs[0]})
    L.new(b.outputs[0], t.out.inputs["Surface"]); return t.m

bpy.ops.mesh.primitive_plane_add(size=1, location=(0, WALL_Y, 2.0), rotation=(math.pi / 2, 0, 0)); wall = bpy.context.object; wall.scale = (9, 4, 1); wall.data.materials.append(wall_material())
bpy.ops.mesh.primitive_plane_add(size=1, location=(0, WALL_Y - 4.5, 0)); floor = bpy.context.object; floor.scale = (9, 9, 1); floor.data.materials.append(floor_material())
WOOD = worn_paint("baseboard", (0.07, 0.035, 0.02), coat=0.3, wear=0.9)
box("baseboard", (9, 0.022, 0.11), (0, WALL_Y - 0.011, 0.055), WOOD, bevel=0.006)
# розетка и труба проводки
box("socket", (0.085, 0.03, 0.085), (W / 2 + 0.5, WALL_Y - 0.015, 0.42), BAKELITE, bevel=0.012)
pipe("conduit", [(W / 2 + 0.5, WALL_Y - 0.014, 0.46), (W / 2 + 0.5, WALL_Y - 0.014, 1.6), (W / 2 + 0.5, WALL_Y - 0.014, 3.2)], 0.011, STEEL)
for z in (0.8, 1.45, 2.1): box("conduit_clip", (0.045, 0.012, 0.018), (W / 2 + 0.5, WALL_Y - 0.01, z), STEEL, bevel=0.002)
# плакат на скотче
poster = decal("poster", "poster.png", 0.5, (0.36, WALL_Y - 0.004, 1.82), rot_deg=-3, mat_kw={"Roughness": 0.75}); poster.visible_shadow = True
TAPE = principled("tape", (0.75, 0.7, 0.5), rough=0.35)
for sx, sz, a in ((-0.235, 0.325, 35), (0.245, 0.32, -32)):
    b_ = box("tape", (0.11, 0.001, 0.035), (0.36 + sx, WALL_Y - 0.006, 1.82 + sz), TAPE, bevel=0, rot=(0, math.radians(a), 0))

# ======================= свет =======================
world = bpy.data.worlds.new("world"); sc.world = world; world.use_nodes = True
bg = world.node_tree.nodes["Background"]; bg.inputs["Color"].default_value = (0.55, 0.68, 1.0, 1); bg.inputs["Strength"].default_value = 0.07
TARGET = Vector((0.05, 0.0, 0.72))
sun_dir = Vector((0.52, 0.72, -0.46)).normalized()          # куда летит свет: из окна слева-спереди-сверху
sun = bpy.data.lights.new("sun", "SUN"); sun.energy = 5.5; sun.color = (1.0, 0.86, 0.68); sun.angle = math.radians(3.0)
so = link(bpy.data.objects.new("sun", sun)); so.rotation_euler = sun_dir.to_track_quat("-Z", "Y").to_euler()
# окно: щит с проёмом на пути света — на стене и шкафу лежит пятно света с тенью переплёта
wc = TARGET - sun_dir * 3.2
q = sun_dir.to_track_quat("-Z", "Y")
BLOCK = principled("blocker", (0, 0, 0), rough=1.0)
def blocker(lx, ly, sx, sy):
    o = box("blocker", (sx, sy, 0.02), (0, 0, 0), BLOCK, bevel=0); o.rotation_euler = q.to_euler(); o.location = wc + q @ Vector((lx, ly, 0)); o.visible_camera = False; o.visible_glossy = False; o.visible_diffuse = False
HW, HH = 0.95, 1.2
blocker(-(HW + 3), 0, 6, 12); blocker(HW + 3, 0, 6, 12); blocker(0, HH + 3, 12, 6); blocker(0, -(HH + 3), 12, 6)
blocker(-0.02, 0, 0.045, HH * 2); blocker(0, 0.62, HW * 2, 0.04)     # переплёт
def area(name, loc, size, energy, color=(1, 1, 1), look=None):
    l = bpy.data.lights.new(name, "AREA"); l.size = size; l.energy = energy; l.color = color
    o = link(bpy.data.objects.new(name, l)); o.location = loc
    o.rotation_euler = ((look or Vector((0, D / 2, 0.7))) - Vector(loc)).to_track_quat("-Z", "Y").to_euler(); return o
area("fill", (2.6, -3.0, 1.4), 3.0, 55, (0.75, 0.85, 1.0))
area("room", (-0.5, -2.5, 3.2), 3.5, 48, (1.0, 0.94, 0.86))

# ======================= камера и рендер =======================
cam_d = bpy.data.cameras.new("cam"); cam = link(bpy.data.objects.new("cam", cam_d)); sc.camera = cam
cam_d.lens = 45; cam_d.sensor_fit = "VERTICAL"; cam_d.sensor_height = 24
cam.location = (0, -5.5, 1.12)
cam.rotation_euler = (Vector((0, 0.2, 0.93)) - cam.location).to_track_quat("-Z", "Y").to_euler()

sc.render.engine = "CYCLES"; sc.cycles.device = "CPU"; sc.cycles.samples = SAMPLES
sc.cycles.use_adaptive_sampling = True; sc.cycles.adaptive_threshold = 0.01; sc.cycles.use_denoising = False
sc.cycles.max_bounces = 6; sc.cycles.diffuse_bounces = 3; sc.cycles.glossy_bounces = 4; sc.cycles.transparent_max_bounces = 8
sc.cycles.caustics_reflective = False; sc.cycles.caustics_refractive = False
sc.cycles.sample_clamp_direct = 8.0; sc.cycles.sample_clamp_indirect = 1.2; sc.cycles.blur_glossy = 1.0
sc.render.resolution_x, sc.render.resolution_y = RESX, RESY; sc.render.resolution_percentage = int(SCALE * 100)
sc.render.image_settings.file_format = "PNG"; sc.render.image_settings.color_mode = "RGB"; sc.render.image_settings.color_depth = "16"
sc.view_settings.view_transform = "Filmic"; sc.view_settings.look = "Medium High Contrast"; sc.view_settings.exposure = 0.0
# направляющие для шумоподавления (альбедо и нормали) — отдельными файлами
vl = sc.view_layers[0]; vl.cycles.denoising_store_passes = True
sc.use_nodes = True; ct = sc.node_tree; ct.nodes.clear()
rl = ct.nodes.new("CompositorNodeRLayers"); comp = ct.nodes.new("CompositorNodeComposite"); ct.links.new(rl.outputs["Image"], comp.inputs["Image"])
fo = ct.nodes.new("CompositorNodeOutputFile"); fo.base_path = OUT; fo.format.file_format = "PNG"; fo.format.color_mode = "RGB"; fo.format.color_depth = "8"
fo.file_slots.clear()
def guide_slot(name, sock):
    fo.file_slots.new(name); fo.file_slots[name].save_as_render = False; ct.links.new(sock, fo.inputs[name])
nm = ct.nodes.new("CompositorNodeMixRGB"); nm.blend_type = "MULTIPLY"; nm.inputs[2].default_value = (0.5, 0.5, 0.5, 1); ct.links.new(rl.outputs["Denoising Normal"], nm.inputs[1])
na = ct.nodes.new("CompositorNodeMixRGB"); na.blend_type = "ADD"; na.inputs[2].default_value = (0.5, 0.5, 0.5, 1); ct.links.new(nm.outputs[0], na.inputs[1])
guide_slot("alb", rl.outputs["Denoising Albedo"]); guide_slot("nrm", na.outputs[0])

for o in bpy.data.objects:
    if o.type == "MESH": o.data.use_auto_smooth = True; o.data.auto_smooth_angle = math.radians(40)

def px(v):
    c = world_to_camera_view(sc, cam, v); return [round(c.x * RESX, 1), round((1 - c.y) * RESY, 1)]

def set_state(deg=0.0, lamp=False, gear_step=0, sag=0.0, right=None):
    doorL.rotation_euler = (0, math.radians(sag), math.radians(-deg))
    doorR.rotation_euler = (0, 0, math.radians(deg if right is None else right))
    FILAMENT.node_tree.nodes["Principled BSDF"].inputs["Emission Strength"].default_value = 30.0 if lamp else 0.0
    lamp_light.energy = 5.0 if lamp else 0.0
    for g, teeth, sgn in GEARS: g.rotation_euler = (0, sgn * 2 * math.pi / teeth * gear_step / 8, 0)

CROPS = {  # доли кадра: x0, x1, y0(снизу), y1
    "open": (0.03, 0.99, 0.10, 0.66),
    "gears": (0.27, 0.66, 0.42, 0.55),
    "dead": (0.03, 0.99, 0.10, 0.66),
}
def render(name, crop=None):
    sc.render.use_border = bool(crop); sc.render.use_crop_to_border = bool(crop)
    if crop: sc.render.border_min_x, sc.render.border_max_x, sc.render.border_min_y, sc.render.border_max_y = crop
    sc.render.filepath = os.path.join(OUT, name + ".png")
    for s in fo.file_slots: s.path = s.path.split("_")[0] + "_" + name + "_"
    bpy.ops.render.render(write_still=True); print("RENDERED", name, flush=True)

for shot in SHOTS:
    a = shot.split(":")
    if a[0] == "base": set_state(0); render("base")
    elif a[0] == "open":
        deg = float(a[1]); lamp = len(a) > 2; set_state(deg, lamp=lamp); render(f"open_{int(deg):03d}" + ("_lamp" if lamp else ""), CROPS["open"])
    elif a[0] == "gears":
        i = int(a[1]); set_state(112, lamp=True, gear_step=i); render(f"gears_{i}", CROPS["gears"])
    elif a[0] == "dead":
        deg = float(a[1]); set_state(deg, sag=2.2, right=0); render(f"dead_{int(deg):03d}", CROPS["dead"])
    elif a[0] == "anchors":
        set_state(0); bpy.context.view_layer.update()
        s, sw, sh = ANCH["screen"]; n, nl = ANCH["needle"]; p, pr = ANCH["pusk"]
        info = {"size": [RESX, RESY], "crops": {k: [round(v[0] * RESX), round((1 - v[3]) * RESY), round(v[1] * RESX), round((1 - v[2]) * RESY)] for k, v in CROPS.items()},
                "screen": {"c": px(s), "tl": px(s + Vector((-sw / 2, 0, sh / 2))), "br": px(s + Vector((sw / 2, 0, -sh / 2)))},
                "needle": {"pivot": px(n), "tip": px(n + Vector((0, 0, nl)))},
                "pusk": {"c": px(p), "edge": px(p + Vector((pr, 0, 0)))},
                "nixie": [px(v) for v in NIX], "nixie_h": abs(px(NIX[0] + Vector((0, 0, 0.03)))[1] - px(NIX[0] - Vector((0, 0, 0.03)))[1]),
                "off": {"c": px(OFF_POS), "edge": px(OFF_POS + Vector((0.047, 0, 0)))},
                "lamp": px(Vector((tx, YG, tz))), "floor_y": px(Vector((0, 0, 0)))[1], "cab_top": px(Vector((0, 0, PL + HS + R)))[1]}
        json.dump(info, open(os.path.join(OUT, "anchors.json"), "w"), indent=1); print("ANCHORS", info, flush=True)
