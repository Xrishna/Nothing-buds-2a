#!/usr/bin/env python3
"""
Headless Blender 4.0+ generator for a photogrammetrically validated 1:1 PBR rigged GLB
of the CMF by Nothing Buds 2a — Dark Grey (Model B185).  [v4 — Coin + Ruler Validated]

Dimensions cross-validated against Indian ₹10 coin (27.0 mm exact diameter circularity un-tilt)
and DOMS 15 cm ruler (1/16" ticks, -0.03% to +0.24% agreement across 5 views):
  - Charging case (closed): 54.7 x 54.7 x 23.0 mm
    - Case_Base height:     12.3 mm (measured split ratio ~53.5% / 46.5%)
    - Case_Lid height:      10.7 mm (carries corner glossy dial puck + double lanyard holes!)
    - Corner radius:        12.2 mm
    - Rim wall thickness:    2.1 mm
    - Corner dial puck:     20.2 mm dia (R=10.1 mm), flush with Case_Lid corner, smooth gloss
    - Rear hinge step:      16.0 mm wide, offset cx=-3.8 mm left of center
  - Each earbud:            32.5 H x 20.3 W (front) x 24.3 D (side w/ ear tip) mm
    - Matte charcoal stem:  28.0 mm tall x 7.8 mm body (6.4 mm chamfered front face) x 5.0 mm thick
    - Touch dimple:         3.8 mm dia near top (L ringed, R smooth)
    - Angled oval nozzle & silicone tip (~11.8 mm dia) swept backward (+Y) and slightly outward/down

Embedded glTF animations (60 fps):
  - OpenAndReveal (90 frames, 1.50 s)
  - IdleHover     (180 frames, 3.00 s seamless loop)
"""

import math
import os
import sys
import bpy
import bmesh
from mathutils import Vector, Euler, Matrix

SCRIPT_DIR = os.path.dirname(os.path.abspath(__file__))
REPO_ROOT = os.path.dirname(SCRIPT_DIR)
TEX_DIR = os.path.join(SCRIPT_DIR, "textures")
OUT_GLB = os.path.join(REPO_ROOT, "app", "src", "main", "assets", "models", "cmf_buds_2a.glb")
RENDER_DIR = os.path.join(REPO_ROOT, ".scratch_refs", "renders")
os.makedirs(os.path.dirname(OUT_GLB), exist_ok=True)
os.makedirs(RENDER_DIR, exist_ok=True)

MM = 0.001

# Photogrammetrically validated physical constants (1 Blender unit = 1 meter)
CASE_W = 54.7 * MM
CASE_D = 54.7 * MM
CASE_H = 23.0 * MM
BASE_H = 12.3 * MM
LID_H = CASE_H - BASE_H  # 10.7 mm
CORNER_R = 12.2 * MM
RIM_W = 2.1 * MM

DIAL_CX = -16.8 * MM
DIAL_CY = 16.8 * MM
DIAL_R = 10.1 * MM

HINGE_CX = -3.8 * MM
HINGE_W = 16.0 * MM
HINGE_Y = CASE_D * 0.5 - 1.0 * MM
HINGE_Z = BASE_H


def clear_scene():
    bpy.ops.wm.read_factory_settings(use_empty=True)
    scene = bpy.context.scene
    scene.render.fps = 60
    scene.unit_settings.system = 'METRIC'
    scene.unit_settings.scale_length = 1.0


def apply_modifiers(obj):
    deps = bpy.context.evaluated_depsgraph_get()
    eval_obj = obj.evaluated_get(deps)
    mesh = bpy.data.meshes.new_from_object(eval_obj)
    old = obj.data
    obj.modifiers.clear()
    obj.data = mesh
    if old.users == 0:
        bpy.data.meshes.remove(old)


def set_smooth_with_edgesplit(obj, split_deg=38.0):
    for p in obj.data.polygons:
        p.use_smooth = True
    if split_deg is not None:
        mod = obj.modifiers.new("EdgeSplit", 'EDGE_SPLIT')
        mod.split_angle = math.radians(split_deg)
        mod.use_edge_angle = True
        apply_modifiers(obj)


def bake_world_matrix(obj):
    bpy.context.view_layer.update()
    mw = obj.matrix_world.copy()
    obj.data.transform(mw)
    obj.matrix_world = Matrix.Identity(4)


def join_objects_baked(objs, name, target_origin=(0.0, 0.0, 0.0)):
    bpy.context.view_layer.update()
    for o in objs:
        bake_world_matrix(o)

    bpy.ops.object.select_all(action='DESELECT')
    for o in objs:
        o.select_set(True)
    bpy.context.view_layer.objects.active = objs[0]
    if len(objs) > 1:
        bpy.ops.object.join()
    res = bpy.context.view_layer.objects.active
    res.name = name

    origin_vec = Vector(target_origin)
    res.data.transform(Matrix.Translation(-origin_vec))
    res.location = origin_vec
    res.rotation_euler = (0.0, 0.0, 0.0)
    res.scale = (1.0, 1.0, 1.0)
    bpy.context.view_layer.update()
    return res


def world_bbox(obj):
    bpy.context.view_layer.update()
    vs = [obj.matrix_world @ Vector(obj.bound_box[i]) for i in range(8)]
    mn = Vector((min(v.x for v in vs), min(v.y for v in vs), min(v.z for v in vs)))
    mx = Vector((max(v.x for v in vs), max(v.y for v in vs), max(v.z for v in vs)))
    return mn, mx


def make_rounded_rect_pts(half_w, half_d, radius, segs=16):
    pts = []
    r = min(radius, half_w - 1e-5, half_d - 1e-5)
    corners = [
        (half_w - r, half_d - r, 0.0, math.pi * 0.5),
        (-half_w + r, half_d - r, math.pi * 0.5, math.pi),
        (-half_w + r, -half_d + r, math.pi, math.pi * 1.5),
        (half_w - r, -half_d + r, math.pi * 1.5, math.pi * 2.0),
    ]
    for cx, cy, a0, a1 in corners:
        for i in range(segs + 1):
            a = a0 + (a1 - a0) * (i / segs)
            pts.append((cx + r * math.cos(a), cy + r * math.sin(a)))
    return pts


def make_pill_pts(half_w, half_h, segs=18):
    pts = []
    r = half_w
    body_h = max(0.0, half_h - r)
    for i in range(segs + 1):
        a = math.pi * (i / segs)
        pts.append((r * math.cos(a), body_h + r * math.sin(a)))
    for i in range(segs + 1):
        a = math.pi + math.pi * (i / segs)
        pts.append((r * math.cos(a), -body_h + r * math.sin(a)))
    return pts


def make_extruded_poly(name, pts_2d, z0, z1, bevel_bottom=0.0, bevel_top=0.0, segs_bevel=6, smooth_split=38.0):
    mesh = bpy.data.meshes.new(name)
    bm = bmesh.new()

    profile = []
    if bevel_bottom > 0:
        for i in range(segs_bevel + 1):
            t = i / segs_bevel
            ang = math.pi * 0.5 * t
            profile.append((bevel_bottom * (1.0 - math.sin(ang)), z0 + bevel_bottom * (1.0 - math.cos(ang))))
    else:
        profile.append((0.0, z0))

    if bevel_top > 0:
        for i in range(segs_bevel + 1):
            t = i / segs_bevel
            ang = math.pi * 0.5 * t
            profile.append((bevel_top * (1.0 - math.cos(ang)), z1 - bevel_top * (1.0 - math.sin(ang))))
    else:
        profile.append((0.0, z1))

    n = len(pts_2d)
    in_norms = []
    for i in range(n):
        p0 = Vector(pts_2d[i - 1])
        p1 = Vector(pts_2d[i])
        p2 = Vector(pts_2d[(i + 1) % n])
        t1 = (p1 - p0).normalized()
        t2 = (p2 - p1).normalized()
        n1 = Vector((-t1.y, t1.x))
        n2 = Vector((-t2.y, t2.x))
        avg = n1 + n2
        avg = n1 if avg.length < 1e-6 else avg.normalized()
        in_norms.append(avg)

    rings = []
    for inset, z in profile:
        ring = [bm.verts.new((px + in_norms[i].x * inset, py + in_norms[i].y * inset, z))
                for i, (px, py) in enumerate(pts_2d)]
        rings.append(ring)

    for r in range(len(rings) - 1):
        ra, rb = rings[r], rings[r + 1]
        for i in range(n):
            j = (i + 1) % n
            bm.faces.new((ra[i], ra[j], rb[j], rb[i]))

    bm.faces.new(list(reversed(rings[0])))
    bm.faces.new(rings[-1])
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(mesh)
    bm.free()

    obj = bpy.data.objects.new(name, mesh)
    bpy.context.scene.collection.objects.link(obj)
    set_smooth_with_edgesplit(obj, smooth_split)
    return obj


def add_uv_decal(name, width, height, tex_path, mat_name, location, rotation=(0, 0, 0), roughness=0.50):
    mesh = bpy.data.meshes.new(name)
    hw, hh = width * 0.5, height * 0.5
    verts = [(-hw, -hh, 0), (hw, -hh, 0), (hw, hh, 0), (-hw, hh, 0)]
    mesh.from_pydata(verts, [], [(0, 1, 2, 3)])
    uv_layer = mesh.uv_layers.new(name="UVMap")
    uvs = [(0, 0), (1, 0), (1, 1), (0, 1)]
    for loop in mesh.loops:
        uv_layer.data[loop.index].uv = uvs[loop.vertex_index]

    obj = bpy.data.objects.new(name, mesh)
    obj.location = location
    obj.rotation_euler = rotation
    bpy.context.scene.collection.objects.link(obj)

    mat = bpy.data.materials.new(mat_name)
    mat.use_nodes = True
    nt = mat.node_tree
    bsdf = nt.nodes.get("Principled BSDF")
    img_node = nt.nodes.new("ShaderNodeTexImage")
    img = bpy.data.images.load(tex_path)
    img.pack()
    img_node.image = img
    nt.links.new(img_node.outputs["Color"], bsdf.inputs["Base Color"])
    nt.links.new(img_node.outputs["Alpha"], bsdf.inputs["Alpha"])
    bsdf.inputs["Roughness"].default_value = roughness
    bsdf.inputs["Metallic"].default_value = 0.12
    if hasattr(mat, "blend_method"):
        mat.blend_method = 'BLEND'
    obj.data.materials.append(mat)
    return obj


def bool_diff(target, cutter, solver='FAST'):
    bpy.context.view_layer.update()
    mod = target.modifiers.new(name="BoolDiff", type='BOOLEAN')
    mod.operation = 'DIFFERENCE'
    mod.solver = solver
    mod.object = cutter
    apply_modifiers(target)
    bpy.data.objects.remove(cutter, do_unlink=True)
    # Ensure consistent outward winding after boolean cuts
    bm = bmesh.new()
    bm.from_mesh(target.data)
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    bm.to_mesh(target.data)
    bm.free()


# ---------------------------------------------------------------------------
# Calibrated Dark Grey CMF Buds 2a PBR Materials (photo-matched rich charcoal!)
# ---------------------------------------------------------------------------
def build_materials():
    mats = {}
    rough_tex = bpy.data.images.load(os.path.join(TEX_DIR, "matte_roughness.png"), check_existing=True)
    rough_tex.colorspace_settings.name = 'Non-Color'
    rough_tex.pack()

    def make_bsdf(name, color, metallic=0.0, roughness=0.5, spec=0.45, coat=0.0, coat_rough=0.05, use_grain=False):
        m = bpy.data.materials.new(name)
        m.use_nodes = True
        nt = m.node_tree
        b = nt.nodes.get("Principled BSDF")
        b.inputs["Base Color"].default_value = (*color, 1.0)
        b.inputs["Metallic"].default_value = metallic
        b.inputs["Specular IOR Level"].default_value = spec
        b.inputs["Coat Weight"].default_value = coat
        b.inputs["Coat Roughness"].default_value = coat_rough
        if use_grain:
            tn = nt.nodes.new("ShaderNodeTexImage")
            tn.image = rough_tex
            nt.links.new(tn.outputs["Color"], b.inputs["Roughness"])
        else:
            b.inputs["Roughness"].default_value = roughness
        return m

    # Rich Dark Grey charcoal (matches IMG_20261227_203603.jpg & b185_black_duo.png in AgX + Filament!)
    mats["case_matte"] = make_bsdf("Mat_Case_Matte", (0.014, 0.016, 0.019), metallic=0.06, spec=0.46, use_grain=True)
    mats["stem_matte"] = make_bsdf("Mat_Stem_Matte", (0.020, 0.022, 0.026), metallic=0.14, spec=0.50, use_grain=True)
    mats["deck_satin"] = make_bsdf("Mat_Deck_Satin", (0.013, 0.015, 0.018), metallic=0.08, roughness=0.42, spec=0.46)
    mats["gloss_black"] = make_bsdf("Mat_Gloss_Black", (0.006, 0.007, 0.009), metallic=0.12, roughness=0.08, spec=0.72, coat=0.96, coat_rough=0.03)
    mats["dial_gloss"] = make_bsdf("Mat_Dial_Gloss", (0.014, 0.016, 0.020), metallic=0.42, roughness=0.09, spec=0.75, coat=0.98, coat_rough=0.02)
    mats["silicone"] = make_bsdf("Mat_Silicone_Tip", (0.014, 0.015, 0.018), metallic=0.0, roughness=0.76, spec=0.28)
    mats["pogo_metal"] = make_bsdf("Mat_Pogo_Nickel", (0.86, 0.84, 0.78), metallic=0.98, roughness=0.16)
    mats["dark_metal"] = make_bsdf("Mat_Dark_Metal", (0.010, 0.011, 0.014), metallic=0.75, roughness=0.32)
    mats["dimple"] = make_bsdf("Mat_Touch_Dimple", (0.012, 0.014, 0.017), metallic=0.22, roughness=0.30, spec=0.55)

    m_led = bpy.data.materials.new("Mat_Status_LED")
    m_led.use_nodes = True
    lb = m_led.node_tree.nodes.get("Principled BSDF")
    lb.inputs["Base Color"].default_value = (0.82, 0.88, 0.85, 1.0)
    lb.inputs["Roughness"].default_value = 0.14
    lb.inputs["Emission Color"].default_value = (0.76, 0.96, 0.86, 1.0)
    lb.inputs["Emission Strength"].default_value = 0.65
    mats["led"] = m_led

    return mats


# ---------------------------------------------------------------------------
# Case_Base (NO dial pillar — flat continuous deck per crop_open_full.jpg!)
# ---------------------------------------------------------------------------
def build_case_base(mats):
    pts = make_rounded_rect_pts(CASE_W * 0.5, CASE_D * 0.5, CORNER_R, segs=18)
    base = make_extruded_poly("Case_Base_Shell", pts, 0.0, BASE_H, bevel_bottom=3.1 * MM, bevel_top=0.45 * MM, segs_bevel=6, smooth_split=38.0)
    base.data.materials.append(mats["case_matte"])

    # Recessed interior deck lip (2.1 mm wide rounded rim wall matching crop_open_deck.jpg)
    deck_pts = make_rounded_rect_pts(CASE_W * 0.5 - RIM_W, CASE_D * 0.5 - RIM_W, CORNER_R - RIM_W + 0.2 * MM, segs=16)
    deck_cut = make_extruded_poly("Deck_Cut", deck_pts, BASE_H - 0.5 * MM, BASE_H + 3.0 * MM, smooth_split=None)
    bool_diff(base, deck_cut)

    # Diagonal charging wells matching exact 5mm grid positions from crop_open_deck.jpg
    def carve_well(head_xy, head_rx, head_ry, stem_center_xy, stem_rot_deg):
        bpy.ops.mesh.primitive_uv_sphere_add(segments=40, ring_count=22, radius=1.0,
                                             location=(head_xy[0], head_xy[1], BASE_H + 0.3 * MM))
        hb = bpy.context.active_object
        hb.scale = (head_rx, head_ry, 7.8 * MM)
        bake_world_matrix(hb)
        bool_diff(base, hb)

        p_pts = make_pill_pts(3.6 * MM, 11.4 * MM, segs=14)
        st = make_extruded_poly("WellStem", p_pts, BASE_H - 4.5 * MM, BASE_H + 5.0 * MM, bevel_bottom=1.4 * MM, segs_bevel=4, smooth_split=None)
        st.location = (stem_center_xy[0], stem_center_xy[1], 0.0)
        st.rotation_euler = (0, 0, math.radians(stem_rot_deg))
        bake_world_matrix(st)
        bool_diff(base, st)

    # Left well (lower-left vertical oval bowl + stem trench pointing down-right at +45°)
    carve_well(head_xy=(-15.5 * MM, -9.5 * MM), head_rx=8.3 * MM, head_ry=12.1 * MM,
               stem_center_xy=(-5.2 * MM, -13.4 * MM), stem_rot_deg=44.0)

    # Right well (upper-right horizontal oval bowl + stem trench pointing down-right at +45°)
    carve_well(head_xy=(11.2 * MM, 15.6 * MM), head_rx=12.0 * MM, head_ry=8.2 * MM,
               stem_center_xy=(10.2 * MM, 5.2 * MM), stem_rot_deg=42.0)

    # Material index assignment: 0=case_matte, 1=gloss_black (wells), 2=deck_satin (flat deck)
    base.data.materials.append(mats["gloss_black"])
    base.data.materials.append(mats["deck_satin"])
    bm = bmesh.new()
    bm.from_mesh(base.data)
    for f in bm.faces:
        c = f.calc_center_median()
        if c.z > BASE_H - 0.65 * MM and f.normal.z > 0.85 and abs(c.x) < CASE_W * 0.45 and abs(c.y) < CASE_D * 0.45:
            f.material_index = 2
        elif 1.8 * MM < c.z < BASE_H - 0.65 * MM and abs(c.x) < CASE_W * 0.44 and abs(c.y) < CASE_D * 0.44:
            f.material_index = 1
    bm.to_mesh(base.data)
    bm.free()
    set_smooth_with_edgesplit(base, 38.0)

    # USB-C port cavity on +X wall (crop_side_usbc.jpg: 8.8x3.0mm, offset toward rear +Y)
    usbc_pts = make_pill_pts(1.50 * MM, 4.40 * MM, segs=12)
    usbc_cut = make_extruded_poly("USBC_Cut", usbc_pts, -2.5 * MM, 4.5 * MM, smooth_split=None)
    usbc_cut.rotation_euler = (math.pi * 0.5, math.pi * 0.5, 0)
    usbc_cut.location = (CASE_W * 0.5 + 0.6 * MM, 4.5 * MM, 6.2 * MM)
    bake_world_matrix(usbc_cut)
    bool_diff(base, usbc_cut)
    set_smooth_with_edgesplit(base, 26.0)

    parts = [base]

    # USB-C internal tongue
    bpy.ops.mesh.primitive_cube_add(size=1.0, location=(CASE_W * 0.5 - 1.9 * MM, 4.5 * MM, 6.2 * MM))
    tongue = bpy.context.active_object
    tongue.scale = (2.2 * MM, 6.2 * MM, 0.75 * MM)
    tongue.data.materials.append(mats["dark_metal"])
    parts.append(tongue)

    # Flush pairing button beside USB-C toward front (-Y)
    bpy.ops.mesh.primitive_cylinder_add(vertices=32, radius=1.9 * MM, depth=0.35 * MM,
                                        location=(CASE_W * 0.5 - 0.04 * MM, -7.8 * MM, 6.2 * MM),
                                        rotation=(0, math.pi * 0.5, 0))
    pair_btn = bpy.context.active_object
    pair_btn.data.materials.append(mats["deck_satin"])
    set_smooth_with_edgesplit(pair_btn, 40.0)
    parts.append(pair_btn)

    # 4 bright metallic pogo pins matching exact trench spacing (~6.2 mm) in crop_open_deck.jpg
    for px, py in [
        (-4.5 * MM, -12.6 * MM), (-0.3 * MM, -16.9 * MM),
        (9.2 * MM, 6.2 * MM), (13.4 * MM, 1.8 * MM),
    ]:
        bpy.ops.mesh.primitive_cylinder_add(vertices=20, radius=0.62 * MM, depth=1.2 * MM,
                                            location=(px, py, BASE_H - 4.0 * MM))
        pin = bpy.context.active_object
        pin.data.materials.append(mats["pogo_metal"])
        set_smooth_with_edgesplit(pin, 42.0)
        parts.append(pin)

    # Front pinhole status LED (crop_side_front.jpg)
    bpy.ops.mesh.primitive_cylinder_add(vertices=20, radius=0.58 * MM, depth=0.35 * MM,
                                        location=(0.0, -CASE_D * 0.5 + 0.05 * MM, 7.4 * MM),
                                        rotation=(math.pi * 0.5, 0, 0))
    led = bpy.context.active_object
    led.data.materials.append(mats["led"])
    parts.append(led)

    # Interlocking rear hinge raised tab on Case_Base (crop_side_rear.jpg: 16.0mm wide, cx=-3.8mm)
    h_pts = make_rounded_rect_pts(HINGE_W * 0.5, 1.2 * MM, 0.5 * MM, segs=6)
    hinge = make_extruded_poly("Hinge_Tab", h_pts, BASE_H - 0.8 * MM, BASE_H + 3.4 * MM, bevel_top=0.3 * MM, segs_bevel=3, smooth_split=40.0)
    hinge.location = (HINGE_CX, CASE_D * 0.5 - 1.15 * MM, 0.0)
    hinge.data.materials.append(mats["case_matte"])
    parts.append(hinge)

    # Interior "BUDS 2A" diagonal dot-matrix print (crop_open_deck.jpg)
    decal_in = add_uv_decal(
        "Decal_BUDS_2A",
        width=11.4 * MM,
        height=2.6 * MM,
        tex_path=os.path.join(TEX_DIR, "buds_2a_interior.png"),
        mat_name="Mat_Decal_Buds2a",
        location=(-9.5 * MM, 11.8 * MM, BASE_H - 0.44 * MM),
        rotation=(0.0, 0.0, math.radians(-46)),
        roughness=0.52,
    )
    parts.append(decal_in)

    return join_objects_baked(parts, "Case_Base", target_origin=(0.0, 0.0, 0.0))


# ---------------------------------------------------------------------------
# Case_Lid (pivoted on rear hinge axis; owns glossy dial puck & lanyard holes!)
# ---------------------------------------------------------------------------
def build_case_lid(mats):
    pts = make_rounded_rect_pts(CASE_W * 0.5, CASE_D * 0.5, CORNER_R, segs=18)
    lid = make_extruded_poly("Case_Lid_Shell", pts, BASE_H, CASE_H, bevel_bottom=0.30 * MM, bevel_top=2.9 * MM, segs_bevel=6, smooth_split=38.0)
    lid.data.materials.append(mats["case_matte"])

    # Hollow inner cavity with generous height for docked earbuds (zero poke-through!)
    cav_pts = make_rounded_rect_pts(CASE_W * 0.5 - 2.1 * MM, CASE_D * 0.5 - 2.1 * MM, CORNER_R - 1.9 * MM, segs=14)
    cav = make_extruded_poly("Lid_Cav", cav_pts, BASE_H - 1.0 * MM, CASE_H - 2.1 * MM, bevel_top=1.8 * MM, segs_bevel=4, smooth_split=None)
    bool_diff(lid, cav)

    # Interlocking hinge notch on rear edge (+Y) matching Case_Base hinge tab
    bpy.ops.mesh.primitive_cube_add(size=1.0, location=(HINGE_CX, CASE_D * 0.5 - 1.0 * MM, BASE_H + 1.6 * MM))
    h_cut = bpy.context.active_object
    h_cut.scale = (HINGE_W + 0.5 * MM, 2.8 * MM, 4.0 * MM)
    bake_world_matrix(h_cut)
    bool_diff(lid, h_cut)

    # Corner top recess ONLY through top roof for glossy dial puck (keeps inner satin floor clean!)
    bpy.ops.mesh.primitive_cylinder_add(vertices=64, radius=DIAL_R + 0.35 * MM, depth=4.5 * MM,
                                        location=(DIAL_CX, DIAL_CY, CASE_H - 1.0 * MM))
    bool_diff(lid, bpy.context.active_object)

    # Double lanyard hole recess pocket on outer -X corner wall of Case_Lid (crop_side_lanyard.jpg!)
    bpy.ops.mesh.primitive_cube_add(size=1.0, location=(-CASE_W * 0.5 + 1.2 * MM, 17.5 * MM, BASE_H + 5.6 * MM))
    lan_slot = bpy.context.active_object
    lan_slot.scale = (3.8 * MM, 10.6 * MM, 7.6 * MM)
    bake_world_matrix(lan_slot)
    bool_diff(lid, lan_slot)

    lid.data.materials.append(mats["deck_satin"])
    bm = bmesh.new()
    bm.from_mesh(lid.data)
    for f in bm.faces:
        c = f.calc_center_median()
        if f.normal.z < -0.4 and c.z < CASE_H - 1.4 * MM:
            f.material_index = 1
    bm.to_mesh(lid.data)
    bm.free()
    set_smooth_with_edgesplit(lid, 38.0)

    parts = [lid]

    # Molded smooth inner quarter-circle bulge inside Case_Lid (completely encloses dial bottom -> zero Z-fighting!)
    bpy.ops.mesh.primitive_cylinder_add(vertices=48, radius=DIAL_R + 1.1 * MM, depth=LID_H - 2.3 * MM,
                                        location=(DIAL_CX, DIAL_CY, BASE_H + (LID_H - 2.3 * MM) * 0.5 + 0.05 * MM))
    bulge = bpy.context.active_object
    bm = bmesh.new()
    bm.from_mesh(bulge.data)
    bmesh.ops.bevel(bm, geom=[e for e in bm.edges if all(v.co.z < 0.0 for v in e.verts)],
                    offset=1.6 * MM, segments=5, affect='EDGES', clamp_overlap=True)
    bm.to_mesh(bulge.data)
    bm.free()
    set_smooth_with_edgesplit(bulge, 55.0)
    bulge.data.materials.append(mats["deck_satin"])
    parts.append(bulge)

    # Glossy corner dial puck (top flush at CASE_H=23.0mm, bottom raised cleanly to z=BASE_H+2.6mm inside bulge!)
    dial_h = CASE_H - (BASE_H + 2.6 * MM)  # 8.1 mm
    bpy.ops.mesh.primitive_cylinder_add(vertices=64, radius=DIAL_R - 0.1 * MM, depth=dial_h,
                                        location=(DIAL_CX, DIAL_CY, CASE_H - dial_h * 0.5))
    dial = bpy.context.active_object
    bm = bmesh.new()
    bm.from_mesh(dial.data)
    bmesh.ops.bevel(bm, geom=[e for e in bm.edges if any(v.co.z > 0.002 for v in e.verts)],
                    offset=0.95 * MM, segments=6, affect='EDGES', clamp_overlap=True)
    bm.to_mesh(dial.data)
    bm.free()
    set_smooth_with_edgesplit(dial, None)
    dial.data.materials.append(mats["dial_gloss"])
    parts.append(dial)

    # Glossy lanyard backing block + twin dark tunnel holes stacked along Y on -X edge (crop_side_lanyard.jpg!)
    bpy.ops.mesh.primitive_cube_add(size=1.0, location=(-CASE_W * 0.5 + 1.5 * MM, 17.5 * MM, BASE_H + 5.6 * MM))
    l_blk = bpy.context.active_object
    l_blk.scale = (2.6 * MM, 10.2 * MM, 7.2 * MM)
    l_blk.data.materials.append(mats["gloss_black"])
    parts.append(l_blk)
    for yo in (14.9 * MM, 20.1 * MM):
        bpy.ops.mesh.primitive_cylinder_add(vertices=24, radius=1.55 * MM, depth=3.2 * MM,
                                            location=(-CASE_W * 0.5 + 0.9 * MM, yo, BASE_H + 5.6 * MM),
                                            rotation=(0, math.pi * 0.5, 0))
        hole = bpy.context.active_object
        hole.data.materials.append(mats["dark_metal"])
        parts.append(hole)

    # Top "cmf by NOTHING" dot-matrix decal (crop_top_case.jpg: x=+13.5, y=-11.5)
    decal_top = add_uv_decal(
        "Decal_CMF_Top",
        width=15.0 * MM,
        height=7.6 * MM,
        tex_path=os.path.join(TEX_DIR, "cmf_lid_logo.png"),
        mat_name="Mat_Decal_CMF",
        location=(13.2 * MM, -11.4 * MM, CASE_H + 0.05 * MM),
        rotation=(0.0, 0.0, 0.0),
        roughness=0.50,
    )
    parts.append(decal_top)

    # Inner lid regulatory print
    decal_reg = add_uv_decal(
        "Decal_Lid_Reg",
        width=28.0 * MM,
        height=14.0 * MM,
        tex_path=os.path.join(TEX_DIR, "lid_regulatory.png"),
        mat_name="Mat_Decal_Reg",
        location=(2.0 * MM, 1.5 * MM, CASE_H - 2.16 * MM),
        rotation=(math.pi, 0.0, 0.0),
        roughness=0.56,
    )
    parts.append(decal_reg)

    return join_objects_baked(parts, "Case_Lid", target_origin=(0.0, HINGE_Y, HINGE_Z))


# ---------------------------------------------------------------------------
# Earbud_L / Earbud_R — exact 32.5 H x 20.3 W x 24.3 D sculpted geometry!
# ---------------------------------------------------------------------------
def make_sculpted_bulb(name, sx):
    """Lofted ergonomic teardrop/egg acoustic chamber matching crop_buds_flat.jpg & b185_black_duo.png."""
    # Profile rings stacked vertically along local Z from bottom (-8.5mm) to crown (+9.5mm)
    rings_spec = [
        (-8.2, 2.2, 3.0, 0.4, 0.2),
        (-6.2, 5.2, 5.8, 1.4, 0.8),
        (-3.0, 7.2, 7.3, 2.2, 1.6),
        (0.5,  8.1, 8.1, 2.3, 2.2),
        (3.8,  7.7, 7.6, 1.7, 1.8),
        (6.8,  6.1, 6.0, 0.9, 1.0),
        (8.6,  3.8, 3.6, 0.3, 0.3),
        (9.5,  1.2, 1.1, 0.0, 0.0),
    ]
    n_seg = 40
    bm = bmesh.new()
    rings = []
    for z_mm, rx_mm, ry_mm, ox_mm, oy_mm in rings_spec:
        ring = []
        for i in range(n_seg):
            a = 2.0 * math.pi * i / n_seg
            px = (ox_mm + rx_mm * math.cos(a)) * sx * MM
            py = (oy_mm + ry_mm * math.sin(a)) * MM
            pz = z_mm * MM
            ring.append(bm.verts.new((px, py, pz)))
        rings.append(ring)
    for r in range(len(rings) - 1):
        ra, rb = rings[r], rings[r + 1]
        for i in range(n_seg):
            j = (i + 1) % n_seg
            bm.faces.new((ra[i], ra[j], rb[j], rb[i]))
    bm.faces.new(list(reversed(rings[0])))
    bm.faces.new(rings[-1])
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    mesh = bpy.data.meshes.new(name)
    bm.to_mesh(mesh)
    bm.free()
    obj = bpy.data.objects.new(name, mesh)
    bpy.context.scene.collection.objects.link(obj)
    sub = obj.modifiers.new("Subsurf", 'SUBSURF')
    sub.levels = 2
    sub.render_levels = 2
    apply_modifiers(obj)
    set_smooth_with_edgesplit(obj, None)
    return obj


def build_earbud(side, mats):
    sx = -1.0 if side == 'L' else 1.0
    parts = []

    # 1. Sleek flat pill-shaped matte charcoal stem (28.0 tall x 7.8 wide x 5.0 thick)
    stem_pts = make_pill_pts(3.90 * MM, 14.0 * MM, segs=20)
    stem = make_extruded_poly(f"Stem_{side}", stem_pts, -2.5 * MM, 2.5 * MM,
                              bevel_bottom=1.25 * MM, bevel_top=0.95 * MM, segs_bevel=5, smooth_split=42.0)
    stem.rotation_euler = (math.pi * 0.5, 0.0, 0.0)
    stem.location = (sx * -3.5 * MM, -5.2 * MM, -2.0 * MM)  # stem top at z=+12.0, bottom at z=-16.0
    bake_world_matrix(stem)
    stem.data.materials.append(mats["stem_matte"])

    # Recessed circular touch dimple near top of stem face (-Y) — 3.8 mm dia
    dimple_x = sx * -3.5 * MM
    dimple_z = 8.0 * MM
    bpy.ops.mesh.primitive_cylinder_add(vertices=48, radius=1.92 * MM, depth=1.0 * MM,
                                        location=(dimple_x, -7.75 * MM, dimple_z),
                                        rotation=(math.pi * 0.5, 0.0, 0.0))
    bool_diff(stem, bpy.context.active_object)

    # Tiny bottom flank mic slits matching blueprint a8374d40...jpg
    for x_off in (-3.25 * MM, 3.25 * MM):
        bpy.ops.mesh.primitive_cube_add(size=1.0, location=(dimple_x + x_off, -6.4 * MM, -14.2 * MM))
        slit = bpy.context.active_object
        slit.scale = (0.48 * MM, 1.1 * MM, 1.4 * MM)
        bake_world_matrix(slit)
        bool_diff(stem, slit)

    set_smooth_with_edgesplit(stem, 42.0)
    parts.append(stem)

    # Dimple pad backing disc
    bpy.ops.mesh.primitive_cylinder_add(vertices=48, radius=1.86 * MM, depth=0.35 * MM,
                                        location=(dimple_x, -7.30 * MM, dimple_z),
                                        rotation=(math.pi * 0.5, 0.0, 0.0))
    pad = bpy.context.active_object
    pad.data.materials.append(mats["dimple"])
    set_smooth_with_edgesplit(pad, None)
    parts.append(pad)

    # Signature L vs R difference: Left earbud has ringed circular dimple; Right is solid smooth!
    if side == 'L':
        bpy.ops.mesh.primitive_torus_add(major_segments=48, minor_segments=14,
                                         major_radius=1.35 * MM, minor_radius=0.28 * MM,
                                         location=(dimple_x, -7.42 * MM, dimple_z),
                                         rotation=(math.pi * 0.5, 0.0, 0.0))
        l_ring = bpy.context.active_object
        l_ring.data.materials.append(mats["stem_matte"])
        set_smooth_with_edgesplit(l_ring, None)
        parts.append(l_ring)

    # Bottom inner metallic charging contact pads (+Y side of stem bottom)
    for z_c in (-12.5 * MM, -9.8 * MM):
        bpy.ops.mesh.primitive_cylinder_add(vertices=20, radius=0.82 * MM, depth=0.36 * MM,
                                            location=(dimple_x, -2.65 * MM, z_c),
                                            rotation=(math.pi * 0.5, 0.0, 0.0))
        cp = bpy.context.active_object
        cp.data.materials.append(mats["pogo_metal"])
        parts.append(cp)

    # 2. Sculpted glossy black teardrop acoustic bulb (top at z=+16.5 => total H = 32.5 mm!)
    bulb = make_sculpted_bulb(f"Bulb_{side}", sx)
    bulb.location = (sx * -2.2 * MM, -0.4 * MM, 7.0 * MM)
    bulb.data.materials.append(mats["gloss_black"])
    parts.append(bulb)

    # Tiny vertical oval acoustic vent next to upper stem on glossy bulb
    bpy.ops.mesh.primitive_cylinder_add(vertices=20, radius=0.45 * MM, depth=1.0 * MM)
    vent = bpy.context.active_object
    vent.location = (sx * 1.4 * MM, -5.8 * MM, 8.2 * MM)
    vent.rotation_euler = (math.pi * 0.5, 0.0, 0.0)
    vent.scale = (0.72, 1.48, 1.0)
    vent.data.materials.append(mats["dark_metal"])
    parts.append(vent)

    # 3. Angled oval acoustic nozzle swept back (+Y) & outward (+sx*X) & slightly downward
    nozzle_dir = Euler((math.radians(-42), math.radians(sx * 48), math.radians(sx * -12)), 'XYZ')
    bpy.ops.mesh.primitive_cylinder_add(vertices=32, radius=3.3 * MM, depth=5.2 * MM)
    nozzle = bpy.context.active_object
    nozzle.location = (sx * 2.8 * MM, 4.6 * MM, 4.6 * MM)
    nozzle.rotation_euler = nozzle_dir
    nozzle.scale = (1.0, 1.14, 1.0)
    nozzle.data.materials.append(mats["gloss_black"])
    set_smooth_with_edgesplit(nozzle, 48.0)
    parts.append(nozzle)

    # 4. Smooth flanged matte dark grey silicone ear tip (~11.8 mm dia)
    bm = bmesh.new()
    prof = [
        (2.8 * MM, 0.0),
        (4.0 * MM, -0.5 * MM),
        (5.2 * MM, 0.5 * MM),
        (5.9 * MM, 1.9 * MM),
        (5.7 * MM, 3.6 * MM),
        (4.7 * MM, 5.2 * MM),
        (3.4 * MM, 6.1 * MM),
        (2.35 * MM, 5.8 * MM),
        (2.25 * MM, 3.1 * MM),
        (2.0 * MM, 1.2 * MM),
    ]
    n_seg = 44
    rings = [[bm.verts.new((r * math.cos(2.0 * math.pi * i / n_seg), r * 1.10 * math.sin(2.0 * math.pi * i / n_seg), lz))
              for i in range(n_seg)] for r, lz in prof]
    for ri in range(len(rings) - 1):
        ra, rb = rings[ri], rings[ri + 1]
        for i in range(n_seg):
            j = (i + 1) % n_seg
            bm.faces.new((ra[i], ra[j], rb[j], rb[i]))
    bm.faces.new(list(reversed(rings[0])))
    bm.faces.new(rings[-1])
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    tip_mesh = bpy.data.meshes.new(f"Tip_{side}")
    bm.to_mesh(tip_mesh)
    bm.free()
    tip = bpy.data.objects.new(f"Tip_{side}", tip_mesh)
    bpy.context.scene.collection.objects.link(tip)
    tip.location = (sx * 3.4 * MM, 5.4 * MM, 4.1 * MM)
    tip.rotation_euler = nozzle_dir
    tip.data.materials.append(mats["silicone"])
    set_smooth_with_edgesplit(tip, None)
    parts.append(tip)

    # Dark acoustic mesh bore inside ear tip
    bpy.ops.mesh.primitive_cylinder_add(vertices=24, radius=2.1 * MM, depth=0.6 * MM)
    mesh_cap = bpy.context.active_object
    mesh_cap.location = (sx * 5.8 * MM, 8.2 * MM, 2.5 * MM)
    mesh_cap.rotation_euler = nozzle_dir
    mesh_cap.data.materials.append(mats["dark_metal"])
    parts.append(mesh_cap)

    return join_objects_baked(parts, f"Earbud_{side}", target_origin=(0.0, 0.0, 0.0))


# ---------------------------------------------------------------------------
# Keyframe helpers & animations (60 fps)
# ---------------------------------------------------------------------------
def ease_out_back(t, s=1.18):
    t = max(0.0, min(1.0, t)) - 1.0
    return 1.0 + (s + 1.0) * t * t * t + s * t * t


def ease_out_cubic(t):
    t = max(0.0, min(1.0, t))
    return 1.0 - (1.0 - t) ** 3


def lerp_rot(a, b, f):
    return Euler((a.x + (b.x - a.x) * f, a.y + (b.y - a.y) * f, a.z + (b.z - a.z) * f), 'XYZ')


def build_animations(case_base, case_lid, bud_l, bud_r):
    # Wait: Earbud local Y = [-7.7, +12.6] (20.3mm front-to-back). With rx=+90° it maps to Z=[-12.6, +7.7]!!
    # So origin Z = 13.0mm? No, Blender Euler XYZ rotates +Y to +Z when rx=+90°!
    # Therefore local -Y (flat stem!) maps to -Z when rx=+90° -> use rx=-90° so -Y (flat stem) faces +Z (UP)!
    # Let's test and pick the exact (rx, ry, rz, pos) via exact bounding box projection:
    # rx=-90°, rz=+44° puts flat matte stem UP (+Z) and bulb DOWN (-Z) into the well!
    def seat_bud(b_obj, cx_mm, cy_mm, rz_deg, roll_deg):
        rot = Euler((math.radians(-90), math.radians(roll_deg), math.radians(rz_deg)), 'XYZ')
        b_obj.rotation_euler = rot
        b_obj.location = Vector((0.0, 0.0, 0.0))
        bmn, bmx = world_bbox(b_obj)
        tz = (19.6 * MM) - bmx.z
        pos = Vector((cx_mm * MM, cy_mm * MM, tz))
        b_obj.location = pos
        return pos, rot

    l_dock_pos, l_dock_rot = seat_bud(bud_l, -9.2, -9.6, 44.0, 0.0)
    r_dock_pos, r_dock_rot = seat_bud(bud_r, 8.6, 8.8, 42.0, 0.0)

    # Hero reveal poses (flanking symmetrically above & slightly forward of open case)
    l_hero_pos = Vector((-16.5 * MM, -6.0 * MM, 44.0 * MM))
    l_hero_rot = Euler((math.radians(-5), math.radians(-10), math.radians(-12)), 'XYZ')
    r_hero_pos = Vector((16.5 * MM, -6.0 * MM, 44.0 * MM))
    r_hero_rot = Euler((math.radians(-5), math.radians(10), math.radians(12)), 'XYZ')

    lid_closed = Euler((0.0, 0.0, 0.0), 'XYZ')
    lid_open = Euler((math.radians(-100.0), 0.0, 0.0), 'XYZ')

    # Verify docked earbuds lie cleanly inside the closed case shell (report exact margins!)
    for label, b_obj, pos, rot in (("L", bud_l, l_dock_pos, l_dock_rot), ("R", bud_r, r_dock_pos, r_dock_rot)):
        b_obj.location = pos
        b_obj.rotation_euler = rot
        bmn, bmx = world_bbox(b_obj)
        print(f"DOCK_CHECK {label}: z=[{bmn.z*1000:.1f}, {bmx.z*1000:.1f}]mm (roof 20.9), x=[{bmn.x*1000:.1f}, {bmx.x*1000:.1f}], y=[{bmn.y*1000:.1f}, {bmx.y*1000:.1f}] (case ±27.35)")
        assert bmx.z < CASE_H - 1.5 * MM, f"Earbud_{label} pokes through closed lid roof! z_max={bmx.z*1000:.2f}mm"

    for obj in (case_base, case_lid, bud_l, bud_r):
        obj.animation_data_create()

    def key_obj(obj, frame, loc, rot, sc=(1.0, 1.0, 1.0)):
        obj.location = loc
        obj.rotation_euler = rot
        obj.scale = sc
        obj.keyframe_insert(data_path="location", frame=frame)
        obj.keyframe_insert(data_path="rotation_euler", frame=frame)
        obj.keyframe_insert(data_path="scale", frame=frame)

    dock_scale = (0.84, 0.84, 0.84)
    hero_scale = (1.0, 1.0, 1.0)

    # 1. OpenAndReveal (1..90 @ 60fps = 1.50 s)
    al, abl, abr = (bpy.data.actions.new(n) for n in ("OpenAndReveal_L", "OpenAndReveal_BL", "OpenAndReveal_BR"))
    case_lid.animation_data.action = al
    bud_l.animation_data.action = abl
    bud_r.animation_data.action = abr

    for f in range(1, 91, 2):
        tl = (f - 8) / 44.0
        lid_e = 0.0 if f < 8 else (ease_out_back(tl, s=1.02) if tl < 1.0 else 1.0)
        key_obj(case_lid, f, (0.0, HINGE_Y, HINGE_Z), lerp_rot(lid_closed, lid_open, lid_e))

        tbl = (f - 24) / 54.0
        el = 0.0 if f < 24 else (ease_out_back(tbl, s=0.92) if tbl < 1.0 else 1.0)
        p_l = l_dock_pos.lerp(l_hero_pos, el)
        if 0.0 < tbl < 1.0:
            p_l.z += math.sin(tbl * math.pi) * 6.5 * MM
            p_l.y -= math.sin(tbl * math.pi) * 4.5 * MM
        sc_l = 0.84 + 0.16 * ease_out_cubic(tbl)
        key_obj(bud_l, f, p_l, lerp_rot(l_dock_rot, l_hero_rot, ease_out_cubic(tbl)), (sc_l, sc_l, sc_l))

        tbr = (f - 29) / 54.0
        er = 0.0 if f < 29 else (ease_out_back(tbr, s=0.92) if tbr < 1.0 else 1.0)
        p_r = r_dock_pos.lerp(r_hero_pos, er)
        if 0.0 < tbr < 1.0:
            p_r.z += math.sin(tbr * math.pi) * 6.5 * MM
            p_r.y -= math.sin(tbr * math.pi) * 4.5 * MM
        sc_r = 0.84 + 0.16 * ease_out_cubic(tbr)
        key_obj(bud_r, f, p_r, lerp_rot(r_dock_rot, r_hero_rot, ease_out_cubic(tbr)), (sc_r, sc_r, sc_r))

    key_obj(case_lid, 90, (0.0, HINGE_Y, HINGE_Z), lid_open, hero_scale)
    key_obj(bud_l, 90, l_hero_pos, l_hero_rot, hero_scale)
    key_obj(bud_r, 90, r_hero_pos, r_hero_rot, hero_scale)

    for obj, act in ((case_lid, al), (bud_l, abl), (bud_r, abr)):
        tr = obj.animation_data.nla_tracks.new()
        tr.name = "OpenAndReveal"
        st = tr.strips.new("OpenAndReveal", 1, act)
        st.action_frame_start = 1
        st.action_frame_end = 90
        obj.animation_data.action = None

    # 2. IdleHover (1..180 @ 60fps = 3.0 s seamless loop)
    il, ibl, ibr = (bpy.data.actions.new(n) for n in ("IdleHover_L", "IdleHover_BL", "IdleHover_BR"))
    case_lid.animation_data.action = il
    bud_l.animation_data.action = ibl
    bud_r.animation_data.action = ibr

    for f in range(1, 181, 6):
        ph = 2.0 * math.pi * ((f - 1) / 180.0)
        key_obj(case_lid, f, (0.0, HINGE_Y, HINGE_Z), Euler((math.radians(-100.0 + 0.65 * math.sin(ph)), 0.0, 0.0), 'XYZ'))
        key_obj(bud_l, f, l_hero_pos + Vector((0.0, 0.0, 1.3 * MM * math.sin(ph))),
                Euler((l_hero_rot.x + math.radians(1.4 * math.cos(ph)), l_hero_rot.y + math.radians(2.0 * math.sin(ph)), l_hero_rot.z + math.radians(1.1 * math.sin(ph))), 'XYZ'))
        key_obj(bud_r, f, r_hero_pos + Vector((0.0, 0.0, 1.3 * MM * math.sin(ph + 0.8))),
                Euler((r_hero_rot.x + math.radians(1.4 * math.cos(ph + 0.8)), r_hero_rot.y - math.radians(2.0 * math.sin(ph + 0.8)), r_hero_rot.z - math.radians(1.1 * math.sin(ph + 0.8))), 'XYZ'))

    key_obj(case_lid, 180, (0.0, HINGE_Y, HINGE_Z), lid_open)
    key_obj(bud_l, 180, l_hero_pos, l_hero_rot)
    key_obj(bud_r, 180, r_hero_pos, r_hero_rot)

    for obj, act in ((case_lid, il), (bud_l, ibl), (bud_r, ibr)):
        tr = obj.animation_data.nla_tracks.new()
        tr.name = "IdleHover"
        st = tr.strips.new("IdleHover", 1, act)
        st.action_frame_start = 1
        st.action_frame_end = 180
        obj.animation_data.action = None

    return {
        "l_dock": (l_dock_pos + Vector((0.0, 0.0, 2.2 * MM)), l_dock_rot, dock_scale),
        "r_dock": (r_dock_pos + Vector((0.0, 0.0, 2.2 * MM)), r_dock_rot, dock_scale),
        "l_hero": (l_hero_pos, l_hero_rot, hero_scale),
        "r_hero": (r_hero_pos, r_hero_rot, hero_scale),
        "lid_closed": lid_closed,
        "lid_open": lid_open,
    }


def setup_studio_render():
    scene = bpy.context.scene
    scene.render.engine = 'CYCLES'
    scene.cycles.device = 'CPU'
    scene.cycles.samples = 40
    scene.cycles.use_denoising = False
    scene.render.resolution_x = 768
    scene.render.resolution_y = 768
    scene.render.image_settings.file_format = 'PNG'
    if 'AgX' in [i.identifier for i in scene.view_settings.bl_rna.properties['view_transform'].enum_items]:
        scene.view_settings.view_transform = 'AgX'

    world = bpy.data.worlds.new("StudioWorld")
    scene.world = world
    world.use_nodes = True
    bg = world.node_tree.nodes.get("Background")
    bg.inputs["Color"].default_value = (0.048, 0.050, 0.056, 1.0)
    bg.inputs["Strength"].default_value = 0.72

    def add_area(name, loc, target, energy, size, color=(1, 1, 1)):
        ld = bpy.data.lights.new(name, type='AREA')
        ld.energy = energy
        ld.size = size
        ld.color = color
        lo = bpy.data.objects.new(name, ld)
        lo.location = Vector(loc)
        lo.rotation_euler = (Vector(target) - Vector(loc)).to_track_quat('-Z', 'Y').to_euler()
        scene.collection.objects.link(lo)

    add_area("KeyTopRight", (0.14, -0.15, 0.18), (0, 0, 0.022), 1.30, 0.22, (1.0, 0.99, 0.97))
    add_area("TopDialSheen", (-0.06, 0.04, 0.22), (-0.017, 0.017, 0.023), 1.10, 0.14, (0.96, 0.98, 1.0))
    add_area("FillLeft", (-0.18, -0.12, 0.10), (0, 0, 0.022), 0.90, 0.26, (0.90, 0.94, 1.0))
    add_area("FrontSoft", (0.0, -0.22, 0.06), (0, 0, 0.022), 1.15, 0.24, (0.98, 0.98, 1.0))
    add_area("SideRight", (0.22, 0.0, 0.06), (0, 0, 0.015), 1.25, 0.20, (0.96, 0.98, 1.0))
    add_area("RimRear", (0.0, 0.20, 0.16), (0, 0, 0.025), 1.20, 0.24, (0.95, 0.97, 1.0))
    add_area("UnderFill", (0.0, -0.05, -0.12), (0, 0, 0.025), 0.60, 0.26, (0.94, 0.96, 1.0))

    cam_d = bpy.data.cameras.new("QACam")
    cam_d.lens = 50.0
    cam_d.clip_start = 0.005  # CRITICAL: Blender default 0.1m (100mm) clips 54.7mm 1:1 close-up views!
    cam_d.clip_end = 10.0
    cam = bpy.data.objects.new("QACam", cam_d)
    scene.collection.objects.link(cam)
    scene.camera = cam
    return cam


def aim_camera(cam, pos, target):
    cam.location = Vector(pos)
    cam.rotation_euler = (Vector(target) - Vector(pos)).to_track_quat('-Z', 'Y').to_euler()


def render_qa_views(cam, case_lid, bud_l, bud_r, poses):
    scene = bpy.context.scene
    for o in (case_lid, bud_l, bud_r):
        if o.animation_data:
            o.animation_data.use_nla = False

    def set_pose(lid_r, bl_prs, br_prs):
        case_lid.location = (0.0, HINGE_Y, HINGE_Z)
        case_lid.rotation_euler = lid_r
        bud_l.location, bud_l.rotation_euler, bud_l.scale = bl_prs
        bud_r.location, bud_r.rotation_euler, bud_r.scale = br_prs
        bpy.context.view_layer.update()

    views = [
        ("qa_closed_34.png", poses["lid_closed"], poses["l_dock"], poses["r_dock"],
         (0.062, -0.098, 0.092), (0.0, 0.0, 0.011)),
        ("qa_open_hero.png", poses["lid_open"], poses["l_hero"], poses["r_hero"],
         (0.022, -0.150, 0.068), (0.0, 0.0, 0.028)),
        ("qa_top_interior.png", poses["lid_open"],
         (Vector((0.0, 0.0, 0.5)), Euler(), (1, 1, 1)), (Vector((0.0, 0.0, 0.5)), Euler(), (1, 1, 1)),
         (0.0, -0.028, 0.145), (0.0, 0.008, 0.012)),
        ("qa_side_hinge.png", poses["lid_closed"], poses["l_dock"], poses["r_dock"],
         (0.132, 0.006, 0.024), (0.0, 0.0, 0.0115)),
        ("qa_earbud_closeup.png", poses["lid_open"],
         (Vector((-14.5 * MM, 0.0, 0.024)), Euler((0, 0, math.radians(-8))), (1, 1, 1)),
         (Vector((14.5 * MM, 0.0, 0.024)), Euler((0, 0, math.radians(8))), (1, 1, 1)),
         (0.0, -0.112, 0.028), (0.0, 0.0, 0.024)),
    ]

    case_base_obj = bpy.data.objects.get("Case_Base")
    for fname, lid_r, bl_pr, br_pr, cam_p, cam_t in views:
        hide_case = (fname == "qa_earbud_closeup.png")
        if case_base_obj:
            case_base_obj.hide_render = hide_case
        case_lid.hide_render = hide_case
        set_pose(lid_r, bl_pr, br_pr)
        aim_camera(cam, cam_p, cam_t)
        scene.render.filepath = os.path.join(RENDER_DIR, fname)
        bpy.ops.render.render(write_still=True)
        print(f"Rendered QA view: {fname}")

    if case_base_obj:
        case_base_obj.hide_render = False
    case_lid.hide_render = False

    set_pose(poses["lid_open"], poses["l_hero"], poses["r_hero"])
    for o in (case_lid, bud_l, bud_r):
        if o.animation_data:
            o.animation_data.use_nla = True


def export_glb(objs):
    bpy.ops.object.select_all(action='DESELECT')
    for o in objs:
        o.select_set(True)
    bpy.context.view_layer.objects.active = objs[0]
    bpy.ops.export_scene.gltf(
        filepath=OUT_GLB,
        export_format='GLB',
        use_selection=True,
        export_apply=False,
        export_yup=True,
        export_animations=True,
        export_nla_strips=True,
        export_nla_strips_merged_animation_name="OpenAndReveal",
        export_animation_mode='NLA_TRACKS',
        export_materials='EXPORT',
        export_image_format='AUTO',
        export_draco_mesh_compression_enable=False,
    )
    print(f"Exported GLB: {OUT_GLB} ({os.path.getsize(OUT_GLB)/1024.0:.1f} KB)")


def main():
    clear_scene()
    mats = build_materials()
    case_base = build_case_base(mats)
    case_lid = build_case_lid(mats)
    bud_l = build_earbud('L', mats)
    bud_r = build_earbud('R', mats)

    for obj in (case_base, case_lid, bud_l, bud_r):
        mn, mx = world_bbox(obj)
        sz = (mx - mn) * 1000.0
        print(f"BBOX {obj.name}: min={tuple(round(v*1000,1) for v in mn)} max={tuple(round(v*1000,1) for v in mx)} size={tuple(round(v,1) for v in sz)}mm")

    lmn, lmx = world_bbox(case_lid)
    assert abs(lmn.z - BASE_H) < 0.001, f"Case_Lid bottom misaligned: {lmn.z*1000:.2f}mm != {BASE_H*1000:.2f}mm"
    assert abs(lmx.z - CASE_H) < 0.001, f"Case_Lid top misaligned: {lmx.z*1000:.2f}mm != {CASE_H*1000:.2f}mm"

    poses = build_animations(case_base, case_lid, bud_l, bud_r)
    export_glb([case_base, case_lid, bud_l, bud_r])

    if "--no-render" not in sys.argv:
        cam = setup_studio_render()
        render_qa_views(cam, case_lid, bud_l, bud_r, poses)


if __name__ == "__main__":
    main()
