#!/usr/bin/env python3
"""
Headless Blender 4.0+ generator for a 1:1 PBR rigged GLB model of the
CMF by Nothing Buds 2a — Dark Grey (Model B185).  [v2 — Visual QA Refined]

Exact physical dimensions (1 Blender unit = 1 meter):
  - Charging case (closed): 54.7 x 54.7 x 23.0 mm
    - Case_Base height:     13.2 mm
    - Case_Lid height:       9.8 mm
    - Corner radius:        12.2 mm
  - Each earbud:            32.5 x 20.3 x 24.3 mm

Scene nodes & pivots:
  - Case_Base  (origin at base bottom center, z = 0)
  - Case_Lid   (origin on rear hinge axis, y = +26.25mm, z = 13.2mm)
  - Earbud_L   (origin at earbud geometric center)
  - Earbud_R   (origin at earbud geometric center)

Embedded glTF animations (60 fps):
  - OpenAndReveal (90 frames, ~1.5 s)
  - IdleHover     (180 frames, 3.0 s seamless loop)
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

CASE_W = 54.7 * MM
CASE_D = 54.7 * MM
CASE_H = 23.0 * MM
BASE_H = 13.2 * MM
LID_H = CASE_H - BASE_H  # 9.8 mm
CORNER_R = 12.2 * MM

DIAL_CX = -18.2 * MM
DIAL_CY = 18.2 * MM
DIAL_R = 8.9 * MM

HINGE_Y = CASE_D * 0.5 - 1.1 * MM
HINGE_Z = BASE_H


def clear_scene():
    bpy.ops.wm.read_factory_settings(use_empty=True)
    scene = bpy.context.scene
    scene.render.fps = 60
    scene.unit_settings.system = 'METRIC'
    scene.unit_settings.scale_length = 1.0


def set_smooth_with_edgesplit(obj, split_deg=38.0):
    for p in obj.data.polygons:
        p.use_smooth = True
    if split_deg is not None:
        mod = obj.modifiers.new("EdgeSplit", 'EDGE_SPLIT')
        mod.split_angle = math.radians(split_deg)
        mod.use_edge_angle = True
        apply_modifiers(obj)


def apply_modifiers(obj):
    deps = bpy.context.evaluated_depsgraph_get()
    eval_obj = obj.evaluated_get(deps)
    mesh = bpy.data.meshes.new_from_object(eval_obj)
    old = obj.data
    obj.modifiers.clear()
    obj.data = mesh
    if old.users == 0:
        bpy.data.meshes.remove(old)


def bake_world_matrix(obj):
    """Bake object's own location/rotation/scale into its mesh vertices around world origin."""
    bpy.context.view_layer.update()
    mw = obj.matrix_world.copy()
    obj.data.transform(mw)
    obj.matrix_world = Matrix.Identity(4)


def join_objects_baked(objs, name, target_origin=(0.0, 0.0, 0.0)):
    """Bake every part to world coords, join, then cleanly shift vertices relative to target_origin."""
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


def make_rounded_rect_pts(half_w, half_d, radius, segs=12):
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


def make_pill_pts(half_w, half_h, segs=16):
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


def add_uv_decal(name, width, height, tex_path, mat_name, location, rotation=(0, 0, 0), roughness=0.52):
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
    bsdf.inputs["Metallic"].default_value = 0.15
    if hasattr(mat, "blend_method"):
        mat.blend_method = 'BLEND'
    obj.data.materials.append(mat)
    return obj


def bool_diff(target, cutter):
    bpy.context.view_layer.update()
    mod = target.modifiers.new(name="BoolDiff", type='BOOLEAN')
    mod.operation = 'DIFFERENCE'
    mod.solver = 'FAST'
    mod.object = cutter
    apply_modifiers(target)
    bpy.data.objects.remove(cutter, do_unlink=True)


# ---------------------------------------------------------------------------
# True Dark Grey CMF Buds 2a PBR Materials (matched to b185_black_*.png & photos)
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
            # Map grayscale grain (0.56..0.67) cleanly into roughness
            nt.links.new(tn.outputs["Color"], b.inputs["Roughness"])
        else:
            b.inputs["Roughness"].default_value = roughness
        return m

    mats["case_matte"] = make_bsdf("Mat_Case_Matte", (0.026, 0.028, 0.032), metallic=0.06, spec=0.42, use_grain=True)
    mats["stem_matte"] = make_bsdf("Mat_Stem_Matte", (0.036, 0.039, 0.044), metallic=0.14, spec=0.48, use_grain=True)
    mats["deck_satin"] = make_bsdf("Mat_Deck_Satin", (0.024, 0.026, 0.030), metallic=0.08, roughness=0.42, spec=0.45)
    mats["gloss_black"] = make_bsdf("Mat_Gloss_Black", (0.008, 0.009, 0.011), metallic=0.08, roughness=0.11, spec=0.60, coat=0.92, coat_rough=0.05)
    mats["dial_gloss"] = make_bsdf("Mat_Dial_Gloss", (0.022, 0.024, 0.028), metallic=0.35, roughness=0.13, spec=0.65, coat=0.95, coat_rough=0.04)
    mats["silicone"] = make_bsdf("Mat_Silicone_Tip", (0.022, 0.023, 0.026), metallic=0.0, roughness=0.80, spec=0.28)
    mats["gold"] = make_bsdf("Mat_Gold_Pogo", (0.85, 0.66, 0.31), metallic=0.96, roughness=0.20)
    mats["dark_metal"] = make_bsdf("Mat_Dark_Metal", (0.010, 0.010, 0.012), metallic=0.72, roughness=0.34)
    mats["dimple"] = make_bsdf("Mat_Touch_Dimple", (0.020, 0.022, 0.025), metallic=0.22, roughness=0.30, spec=0.52)

    m_led = bpy.data.materials.new("Mat_Status_LED")
    m_led.use_nodes = True
    lb = m_led.node_tree.nodes.get("Principled BSDF")
    lb.inputs["Base Color"].default_value = (0.78, 0.86, 0.82, 1.0)
    lb.inputs["Roughness"].default_value = 0.14
    lb.inputs["Emission Color"].default_value = (0.72, 0.94, 0.84, 1.0)
    lb.inputs["Emission Strength"].default_value = 0.45
    mats["led"] = m_led

    return mats


# ---------------------------------------------------------------------------
# Case_Base
# ---------------------------------------------------------------------------
def build_case_base(mats):
    pts = make_rounded_rect_pts(CASE_W * 0.5, CASE_D * 0.5, CORNER_R, segs=16)
    base = make_extruded_poly("Case_Base_Shell", pts, 0.0, BASE_H, bevel_bottom=3.1 * MM, bevel_top=0.55 * MM, segs_bevel=6, smooth_split=36.0)
    base.data.materials.append(mats["case_matte"])

    # Recessed top interior deck lip (~1.2 mm outer rim wall)
    deck_pts = make_rounded_rect_pts(CASE_W * 0.5 - 1.2 * MM, CASE_D * 0.5 - 1.2 * MM, CORNER_R - 1.15 * MM, segs=14)
    deck_cut = make_extruded_poly("Deck_Cut", deck_pts, BASE_H - 0.35 * MM, BASE_H + 2.0 * MM, smooth_split=None)
    bool_diff(base, deck_cut)

    # Corner recess around dial puck
    bpy.ops.mesh.primitive_cylinder_add(vertices=64, radius=DIAL_R + 0.55 * MM, depth=CASE_H * 1.4,
                                        location=(DIAL_CX, DIAL_CY, BASE_H))
    bool_diff(base, bpy.context.active_object)

    # Diagonal charging wells (smooth glossy bowls + stem trenches)
    def carve_well(head_xy, stem_center_xy, stem_rot_z, head_scale):
        bpy.ops.mesh.primitive_uv_sphere_add(segments=36, ring_count=22, radius=1.0,
                                             location=(head_xy[0], head_xy[1], BASE_H + 0.25 * MM))
        hb = bpy.context.active_object
        hb.scale = head_scale
        hb.rotation_euler = (0, 0, stem_rot_z + math.radians(12))
        bake_world_matrix(hb)
        bool_diff(base, hb)

        p_pts = make_pill_pts(4.1 * MM, 10.6 * MM, segs=14)
        st = make_extruded_poly("WellStem", p_pts, BASE_H - 6.8 * MM, BASE_H + 5.0 * MM, bevel_bottom=1.8 * MM, segs_bevel=4, smooth_split=None)
        st.location = (stem_center_xy[0], stem_center_xy[1], 0.0)
        st.rotation_euler = (0, 0, stem_rot_z)
        bake_world_matrix(st)
        bool_diff(base, st)

    carve_well(
        head_xy=(-14.5 * MM, -10.8 * MM),
        stem_center_xy=(-5.5 * MM, -13.5 * MM),
        stem_rot_z=math.radians(44),
        head_scale=(8.7 * MM, 11.4 * MM, 8.8 * MM),
    )
    carve_well(
        head_xy=(13.2 * MM, 11.2 * MM),
        stem_center_xy=(13.5 * MM, -2.0 * MM),
        stem_rot_z=math.radians(38),
        head_scale=(10.2 * MM, 8.6 * MM, 8.8 * MM),
    )

    # Material index assignment: 0=case_matte, 1=gloss_black (wells), 2=deck_satin (flat deck)
    base.data.materials.append(mats["gloss_black"])
    base.data.materials.append(mats["deck_satin"])
    bm = bmesh.new()
    bm.from_mesh(base.data)
    for f in bm.faces:
        c = f.calc_center_median()
        if c.z > BASE_H - 0.52 * MM and f.normal.z > 0.85 and abs(c.x) < CASE_W * 0.46 and abs(c.y) < CASE_D * 0.46:
            f.material_index = 2
        elif 1.8 * MM < c.z < BASE_H - 0.52 * MM and abs(c.x) < CASE_W * 0.44 and abs(c.y) < CASE_D * 0.44:
            f.material_index = 1
    bm.to_mesh(base.data)
    bm.free()
    set_smooth_with_edgesplit(base, 36.0)

    # USB-C port cavity on right side (+X)
    usbc_pts = make_pill_pts(1.55 * MM, 4.35 * MM, segs=10)
    usbc_cut = make_extruded_poly("USBC_Cut", usbc_pts, -2.5 * MM, 4.5 * MM, smooth_split=None)
    usbc_cut.rotation_euler = (math.pi * 0.5, math.pi * 0.5, 0)
    usbc_cut.location = (CASE_W * 0.5 + 0.6 * MM, 0.0, 7.2 * MM)
    bake_world_matrix(usbc_cut)
    bool_diff(base, usbc_cut)

    parts = [base]

    # USB-C internal tongue
    bpy.ops.mesh.primitive_cube_add(size=1.0, location=(CASE_W * 0.5 - 1.9 * MM, 0.0, 7.2 * MM))
    tongue = bpy.context.active_object
    tongue.scale = (2.2 * MM, 6.2 * MM, 0.8 * MM)
    tongue.data.materials.append(mats["dark_metal"])
    parts.append(tongue)

    # Flush pairing button beside USB-C
    bpy.ops.mesh.primitive_cylinder_add(vertices=28, radius=1.9 * MM, depth=0.35 * MM,
                                        location=(CASE_W * 0.5 - 0.04 * MM, -10.5 * MM, 7.2 * MM),
                                        rotation=(0, math.pi * 0.5, 0))
    pair_btn = bpy.context.active_object
    pair_btn.data.materials.append(mats["deck_satin"])
    set_smooth_with_edgesplit(pair_btn, 36.0)
    parts.append(pair_btn)

    # Corner glossy lanyard dial puck (smooth 64-seg cylinder, flush domed top at CASE_H=23.0mm!)
    bpy.ops.mesh.primitive_cylinder_add(vertices=64, radius=DIAL_R - 0.1 * MM, depth=19.8 * MM,
                                        location=(DIAL_CX, DIAL_CY, 13.0 * MM))
    dial = bpy.context.active_object
    bm = bmesh.new()
    bm.from_mesh(dial.data)
    bmesh.ops.bevel(bm, geom=[e for e in bm.edges if any(v.co.z > 0.004 for v in e.verts)],
                    offset=1.35 * MM, segments=6, affect='EDGES', clamp_overlap=True)
    bm.to_mesh(dial.data)
    bm.free()
    set_smooth_with_edgesplit(dial, 68.0)
    dial.data.materials.append(mats["dial_gloss"])
    parts.append(dial)

    # Subtle lanyard double-hole dark recess on outer left side edge
    for yo in (-1.9 * MM, 1.9 * MM):
        bpy.ops.mesh.primitive_cylinder_add(vertices=20, radius=1.25 * MM, depth=3.0 * MM,
                                            location=(-CASE_W * 0.5 + 1.0 * MM, DIAL_CY + yo, BASE_H - 2.6 * MM),
                                            rotation=(0, math.pi * 0.5, 0))
        hole = bpy.context.active_object
        hole.data.materials.append(mats["dark_metal"])
        parts.append(hole)

    # 4 gold pogo pins inside stem trenches
    for px, py in [(-4.5 * MM, -14.8 * MM), (-2.2 * MM, -16.8 * MM), (14.8 * MM, -3.5 * MM), (16.4 * MM, -5.8 * MM)]:
        bpy.ops.mesh.primitive_cylinder_add(vertices=16, radius=0.65 * MM, depth=1.6 * MM,
                                            location=(px, py, BASE_H - 6.25 * MM))
        pin = bpy.context.active_object
        pin.data.materials.append(mats["gold"])
        set_smooth_with_edgesplit(pin, 42.0)
        parts.append(pin)

    # Front pinhole status LED
    bpy.ops.mesh.primitive_cylinder_add(vertices=20, radius=0.62 * MM, depth=0.35 * MM,
                                        location=(0.0, -CASE_D * 0.5 + 0.05 * MM, 7.6 * MM),
                                        rotation=(math.pi * 0.5, 0, 0))
    led = bpy.context.active_object
    led.data.materials.append(mats["led"])
    parts.append(led)

    # Rear hinge pill bar
    bpy.ops.mesh.primitive_cube_add(size=1.0, location=(-1.5 * MM, CASE_D * 0.5 - 0.55 * MM, BASE_H + 0.02 * MM))
    hinge = bpy.context.active_object
    hinge.scale = (21.5 * MM, 2.1 * MM, 1.4 * MM)
    hinge.data.materials.append(mats["deck_satin"])
    parts.append(hinge)

    # Interior "BUDS 2A" dot-matrix decal — nudged cleanly clear of the dial!
    decal_in = add_uv_decal(
        "Decal_BUDS_2A",
        width=15.0 * MM,
        height=3.8 * MM,
        tex_path=os.path.join(TEX_DIR, "buds_2a_interior.png"),
        mat_name="Mat_Decal_Buds2a",
        location=(-6.6 * MM, 4.4 * MM, BASE_H - 0.28 * MM),
        rotation=(0.0, 0.0, math.radians(-44)),
        roughness=0.52,
    )
    parts.append(decal_in)

    return join_objects_baked(parts, "Case_Base", target_origin=(0.0, 0.0, 0.0))


# ---------------------------------------------------------------------------
# Case_Lid (origin pivoted EXACTLY on rear hinge axis)
# ---------------------------------------------------------------------------
def build_case_lid(mats):
    pts = make_rounded_rect_pts(CASE_W * 0.5, CASE_D * 0.5, CORNER_R, segs=16)
    lid = make_extruded_poly("Case_Lid_Shell", pts, BASE_H, CASE_H, bevel_bottom=0.35 * MM, bevel_top=2.9 * MM, segs_bevel=6, smooth_split=36.0)
    lid.data.materials.append(mats["case_matte"])

    cav_pts = make_rounded_rect_pts(CASE_W * 0.5 - 2.1 * MM, CASE_D * 0.5 - 2.1 * MM, CORNER_R - 1.9 * MM, segs=12)
    cav = make_extruded_poly("Lid_Cav", cav_pts, BASE_H - 1.0 * MM, CASE_H - 2.2 * MM, bevel_top=1.8 * MM, segs_bevel=4, smooth_split=None)
    bool_diff(lid, cav)

    bpy.ops.mesh.primitive_cylinder_add(vertices=64, radius=DIAL_R + 0.45 * MM, depth=LID_H + 6.0 * MM,
                                        location=(DIAL_CX, DIAL_CY, BASE_H + LID_H * 0.5))
    bool_diff(lid, bpy.context.active_object)

    lid.data.materials.append(mats["deck_satin"])
    bm = bmesh.new()
    bm.from_mesh(lid.data)
    for f in bm.faces:
        c = f.calc_center_median()
        if f.normal.z < -0.5 and c.z < CASE_H - 1.4 * MM:
            f.material_index = 1
    bm.to_mesh(lid.data)
    bm.free()
    set_smooth_with_edgesplit(lid, 36.0)

    parts = [lid]

    # Top outer "cmf by NOTHING" dot-matrix decal
    decal_top = add_uv_decal(
        "Decal_CMF_Top",
        width=18.5 * MM,
        height=9.2 * MM,
        tex_path=os.path.join(TEX_DIR, "cmf_lid_logo.png"),
        mat_name="Mat_Decal_CMF",
        location=(12.2 * MM, -12.6 * MM, CASE_H + 0.06 * MM),
        rotation=(0.0, 0.0, 0.0),
        roughness=0.50,
    )
    parts.append(decal_top)

    # Inner lid subtle regulatory print
    decal_reg = add_uv_decal(
        "Decal_Lid_Reg",
        width=28.0 * MM,
        height=14.0 * MM,
        tex_path=os.path.join(TEX_DIR, "lid_regulatory.png"),
        mat_name="Mat_Decal_Reg",
        location=(2.5 * MM, 2.5 * MM, CASE_H - 2.26 * MM),
        rotation=(math.pi, 0.0, 0.0),
        roughness=0.58,
    )
    parts.append(decal_reg)

    return join_objects_baked(parts, "Case_Lid", target_origin=(0.0, HINGE_Y, HINGE_Z))


# ---------------------------------------------------------------------------
# Earbud_L / Earbud_R (32.5 x 20.3 x 24.3 mm exact proportions)
# ---------------------------------------------------------------------------
def build_earbud(side, mats):
    sx = -1.0 if side == 'L' else 1.0
    parts = []

    # 1. Flat pill-shaped matte charcoal outer stem
    stem_pts = make_pill_pts(4.25 * MM, 14.1 * MM, segs=18)
    stem = make_extruded_poly(f"Stem_{side}", stem_pts, -2.5 * MM, 2.5 * MM,
                              bevel_bottom=1.35 * MM, bevel_top=1.05 * MM, segs_bevel=5, smooth_split=40.0)
    stem.rotation_euler = (math.pi * 0.5, 0.0, 0.0)
    stem.location = (0.0, -4.5 * MM, -1.6 * MM)
    bake_world_matrix(stem)
    stem.data.materials.append(mats["stem_matte"])

    # Recessed circular touch dimple near top of stem face (-Y)
    dimple_z = 8.2 * MM
    bpy.ops.mesh.primitive_cylinder_add(vertices=48, radius=2.15 * MM, depth=1.1 * MM,
                                        location=(0.0, -7.1 * MM, dimple_z),
                                        rotation=(math.pi * 0.5, 0.0, 0.0))
    bool_diff(stem, bpy.context.active_object)

    # Bottom subtle mic slits on rounded bottom flanks
    for x_off in (-3.3 * MM, 3.3 * MM):
        bpy.ops.mesh.primitive_cube_add(size=1.0, location=(x_off, -6.1 * MM, -13.1 * MM))
        slit = bpy.context.active_object
        slit.scale = (0.55 * MM, 1.3 * MM, 1.5 * MM)
        bake_world_matrix(slit)
        bool_diff(stem, slit)

    set_smooth_with_edgesplit(stem, 40.0)
    parts.append(stem)

    # Dimple pad backing disc
    bpy.ops.mesh.primitive_cylinder_add(vertices=48, radius=2.08 * MM, depth=0.35 * MM,
                                        location=(0.0, -6.58 * MM, dimple_z),
                                        rotation=(math.pi * 0.5, 0.0, 0.0))
    pad = bpy.context.active_object
    pad.data.materials.append(mats["dimple"])
    set_smooth_with_edgesplit(pad, 42.0)
    parts.append(pad)

    # Signature L vs R difference: Left earbud has ringed circular dimple; Right is smooth!
    if side == 'L':
        bpy.ops.mesh.primitive_torus_add(major_segments=40, minor_segments=14,
                                         major_radius=1.52 * MM, minor_radius=0.32 * MM,
                                         location=(0.0, -6.72 * MM, dimple_z),
                                         rotation=(math.pi * 0.5, 0.0, 0.0))
        l_ring = bpy.context.active_object
        l_ring.data.materials.append(mats["stem_matte"])
        set_smooth_with_edgesplit(l_ring, None)
        parts.append(l_ring)

    # Bottom inner metallic charging contact pads (+Y side of stem bottom)
    for z_c in (-12.5 * MM, -10.5 * MM):
        bpy.ops.mesh.primitive_cylinder_add(vertices=20, radius=0.9 * MM, depth=0.38 * MM,
                                            location=(0.0, -2.05 * MM, z_c),
                                            rotation=(math.pi * 0.5, 0.0, 0.0))
        cp = bpy.context.active_object
        cp.data.materials.append(mats["gold"])
        parts.append(cp)

    # 2. Glossy black ergonomic bulbous acoustic chamber (local transforms baked cleanly!)
    bpy.ops.mesh.primitive_uv_sphere_add(segments=44, ring_count=26, radius=1.0)
    bulb = bpy.context.active_object
    bulb.location = (sx * 2.1 * MM, 0.8 * MM, 8.2 * MM)
    bulb.rotation_euler = (math.radians(-10), math.radians(sx * -18), math.radians(sx * 10))
    bulb.scale = (8.9 * MM, 7.6 * MM, 8.4 * MM)
    bulb.data.materials.append(mats["gloss_black"])
    set_smooth_with_edgesplit(bulb, None)
    parts.append(bulb)

    # Tiny vertical oval acoustic vent next to upper stem on glossy bulb
    bpy.ops.mesh.primitive_cylinder_add(vertices=20, radius=0.55 * MM, depth=1.2 * MM)
    vent = bpy.context.active_object
    vent.location = (sx * -5.4 * MM, -4.6 * MM, 8.4 * MM)
    vent.rotation_euler = (math.pi * 0.5, 0.0, 0.0)
    vent.scale = (0.75, 1.45, 1.0)
    vent.data.materials.append(mats["dark_metal"])
    parts.append(vent)

    # 3. Angled oval acoustic nozzle — properly positioned AT bulb exit (no origin-swing bug!)
    nozzle_dir = Euler((math.radians(14), math.radians(sx * 82), math.radians(sx * 10)))
    bpy.ops.mesh.primitive_cylinder_add(vertices=32, radius=3.5 * MM, depth=5.4 * MM)
    nozzle = bpy.context.active_object
    nozzle.location = (sx * 7.8 * MM, 1.6 * MM, 5.8 * MM)
    nozzle.rotation_euler = nozzle_dir
    nozzle.scale = (1.0, 1.15, 1.0)
    nozzle.data.materials.append(mats["gloss_black"])
    set_smooth_with_edgesplit(nozzle, 45.0)
    parts.append(nozzle)

    # 4. Flanged matte dark grey silicone ear tip (revolved oval umbrella cup)
    bm = bmesh.new()
    prof = [
        (2.9 * MM, 0.0),
        (4.1 * MM, -0.6 * MM),
        (5.5 * MM, 0.4 * MM),
        (6.45 * MM, 2.0 * MM),
        (6.25 * MM, 3.8 * MM),
        (5.2 * MM, 5.5 * MM),
        (3.8 * MM, 6.4 * MM),
        (2.55 * MM, 6.1 * MM),
        (2.45 * MM, 3.4 * MM),
        (2.2 * MM, 1.5 * MM),
    ]
    n_seg = 40
    rings = [[bm.verts.new((r * math.cos(2.0 * math.pi * i / n_seg), r * 1.12 * math.sin(2.0 * math.pi * i / n_seg), lz))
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
    tip.location = (sx * 8.4 * MM, 1.8 * MM, 5.6 * MM)
    tip.rotation_euler = nozzle_dir
    tip.data.materials.append(mats["silicone"])
    set_smooth_with_edgesplit(tip, None)
    parts.append(tip)

    # Dark acoustic mesh recessed bore inside ear tip
    bpy.ops.mesh.primitive_cylinder_add(vertices=24, radius=2.3 * MM, depth=0.6 * MM)
    mesh_cap = bpy.context.active_object
    mesh_cap.location = (sx * 12.1 * MM, 2.7 * MM, 5.0 * MM)
    mesh_cap.rotation_euler = nozzle_dir
    mesh_cap.data.materials.append(mats["dark_metal"])
    parts.append(mesh_cap)

    return join_objects_baked(parts, f"Earbud_{side}", target_origin=(0.0, 0.0, 2.0 * MM))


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
    # Seated poses inside the diagonal charging wells
    l_dock_pos = Vector((-10.8 * MM, -11.4 * MM, 11.4 * MM))
    l_dock_rot = Euler((math.radians(88), 0.0, math.radians(44)), 'XYZ')
    r_dock_pos = Vector((11.6 * MM, 2.4 * MM, 11.4 * MM))
    r_dock_rot = Euler((math.radians(88), 0.0, math.radians(38)), 'XYZ')

    # Hero reveal poses (flanking symmetrically above & slightly forward of open case)
    l_hero_pos = Vector((-18.5 * MM, -4.0 * MM, 44.0 * MM))
    l_hero_rot = Euler((math.radians(-6), math.radians(-5), math.radians(-14)), 'XYZ')
    r_hero_pos = Vector((18.5 * MM, -4.0 * MM, 44.0 * MM))
    r_hero_rot = Euler((math.radians(-6), math.radians(5), math.radians(14)), 'XYZ')

    lid_closed = Euler((0.0, 0.0, 0.0), 'XYZ')
    lid_open = Euler((math.radians(-102.0), 0.0, 0.0), 'XYZ')

    for obj in (case_base, case_lid, bud_l, bud_r):
        obj.animation_data_create()

    def key_obj(obj, frame, loc, rot):
        obj.location = loc
        obj.rotation_euler = rot
        obj.keyframe_insert(data_path="location", frame=frame)
        obj.keyframe_insert(data_path="rotation_euler", frame=frame)

    # 1. OpenAndReveal (1..90 @ 60fps = 1.50 s)
    al, abl, abr = (bpy.data.actions.new(n) for n in ("OpenAndReveal_L", "OpenAndReveal_BL", "OpenAndReveal_BR"))
    case_lid.animation_data.action = al
    bud_l.animation_data.action = abl
    bud_r.animation_data.action = abr

    for f in range(1, 91, 2):
        tl = (f - 10) / 44.0
        lid_e = 0.0 if f < 10 else (ease_out_back(tl, s=1.05) if tl < 1.0 else 1.0)
        key_obj(case_lid, f, (0.0, HINGE_Y, HINGE_Z), lerp_rot(lid_closed, lid_open, lid_e))

        tbl = (f - 26) / 54.0
        el = 0.0 if f < 26 else (ease_out_back(tbl, s=0.95) if tbl < 1.0 else 1.0)
        p_l = l_dock_pos.lerp(l_hero_pos, el)
        if 0.0 < tbl < 1.0:
            p_l.z += math.sin(tbl * math.pi) * 6.0 * MM
            p_l.y -= math.sin(tbl * math.pi) * 4.0 * MM
        key_obj(bud_l, f, p_l, lerp_rot(l_dock_rot, l_hero_rot, ease_out_cubic(tbl)))

        tbr = (f - 31) / 54.0
        er = 0.0 if f < 31 else (ease_out_back(tbr, s=0.95) if tbr < 1.0 else 1.0)
        p_r = r_dock_pos.lerp(r_hero_pos, er)
        if 0.0 < tbr < 1.0:
            p_r.z += math.sin(tbr * math.pi) * 6.0 * MM
            p_r.y -= math.sin(tbr * math.pi) * 4.0 * MM
        key_obj(bud_r, f, p_r, lerp_rot(r_dock_rot, r_hero_rot, ease_out_cubic(tbr)))

    key_obj(case_lid, 90, (0.0, HINGE_Y, HINGE_Z), lid_open)
    key_obj(bud_l, 90, l_hero_pos, l_hero_rot)
    key_obj(bud_r, 90, r_hero_pos, r_hero_rot)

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
        key_obj(case_lid, f, (0.0, HINGE_Y, HINGE_Z), Euler((math.radians(-102.0 + 0.7 * math.sin(ph)), 0.0, 0.0), 'XYZ'))
        key_obj(bud_l, f, l_hero_pos + Vector((0.0, 0.0, 1.3 * MM * math.sin(ph))),
                Euler((l_hero_rot.x + math.radians(1.5 * math.cos(ph)), l_hero_rot.y + math.radians(2.1 * math.sin(ph)), l_hero_rot.z + math.radians(1.2 * math.sin(ph))), 'XYZ'))
        key_obj(bud_r, f, r_hero_pos + Vector((0.0, 0.0, 1.3 * MM * math.sin(ph + 0.8))),
                Euler((r_hero_rot.x + math.radians(1.5 * math.cos(ph + 0.8)), r_hero_rot.y - math.radians(2.1 * math.sin(ph + 0.8)), r_hero_rot.z - math.radians(1.2 * math.sin(ph + 0.8))), 'XYZ'))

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
        "l_dock": (l_dock_pos, l_dock_rot),
        "r_dock": (r_dock_pos, r_dock_rot),
        "l_hero": (l_hero_pos, l_hero_rot),
        "r_hero": (r_hero_pos, r_hero_rot),
        "lid_closed": lid_closed,
        "lid_open": lid_open,
    }


def setup_studio_render():
    scene = bpy.context.scene
    scene.render.engine = 'CYCLES'
    scene.cycles.device = 'CPU'
    scene.cycles.samples = 36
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
    bg.inputs["Color"].default_value = (0.036, 0.038, 0.044, 1.0)
    bg.inputs["Strength"].default_value = 0.70

    def add_area(name, loc, target, energy, size, color=(1, 1, 1)):
        ld = bpy.data.lights.new(name, type='AREA')
        ld.energy = energy
        ld.size = size
        ld.color = color
        lo = bpy.data.objects.new(name, ld)
        lo.location = Vector(loc)
        lo.rotation_euler = (Vector(target) - Vector(loc)).to_track_quat('-Z', 'Y').to_euler()
        scene.collection.objects.link(lo)

    # Calibrated physical wattages for 18–22 cm studio distance (true matte Dark Grey!)
    add_area("KeyLight", (0.14, -0.17, 0.19), (0, 0, 0.025), 0.48, 0.20, (1.0, 0.99, 0.97))
    add_area("FillLight", (-0.18, -0.14, 0.12), (0, 0, 0.025), 0.28, 0.26, (0.88, 0.93, 1.0))
    add_area("RimLight", (0.0, 0.18, 0.18), (0, 0, 0.025), 0.42, 0.24, (0.96, 0.98, 1.0))
    add_area("SideLight", (0.20, -0.02, 0.04), (0, 0, 0.015), 0.30, 0.20, (0.94, 0.96, 1.0))
    add_area("BounceLight", (0.0, -0.20, 0.07), (0, 0, 0.06), 0.26, 0.24, (0.95, 0.96, 0.99))

    cam_d = bpy.data.cameras.new("QACam")
    cam_d.lens = 50.0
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

    def set_pose(lid_r, bl_pr, br_pr):
        case_lid.location = (0.0, HINGE_Y, HINGE_Z)
        case_lid.rotation_euler = lid_r
        bud_l.location, bud_l.rotation_euler = bl_pr
        bud_r.location, bud_r.rotation_euler = br_pr
        bpy.context.view_layer.update()

    views = [
        ("qa_closed_34.png", poses["lid_closed"], poses["l_dock"], poses["r_dock"],
         (0.056, -0.092, 0.086), (0.0, 0.0, 0.011)),
        ("qa_open_hero.png", poses["lid_open"], poses["l_hero"], poses["r_hero"],
         (0.022, -0.148, 0.068), (0.0, 0.0, 0.029)),
        ("qa_top_interior.png", poses["lid_open"],
         (Vector((0.0, 0.0, 0.5)), Euler()), (Vector((0.0, 0.0, 0.5)), Euler()),
         (0.0, -0.030, 0.142), (0.0, 0.008, 0.013)),
        ("qa_side_hinge.png", poses["lid_closed"], poses["l_dock"], poses["r_dock"],
         (0.118, -0.016, 0.024), (0.0, 0.0, 0.0115)),
        ("qa_earbud_closeup.png", poses["lid_open"],
         (Vector((-14.5 * MM, 0.0, 0.025)), Euler((0, 0, 0))),
         (Vector((14.5 * MM, 0.0, 0.025)), Euler((0, 0, 0))),
         (0.0, -0.095, 0.032), (0.0, 0.0, 0.025)),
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

    # Sanity-check exact closed dimensions before animating/exporting!
    for obj in (case_base, case_lid, bud_l, bud_r):
        mn, mx = world_bbox(obj)
        sz = (mx - mn) * 1000.0
        print(f"BBOX {obj.name}: min={tuple(round(v*1000,1) for v in mn)} max={tuple(round(v*1000,1) for v in mx)} size={tuple(round(v,1) for v in sz)}mm")

    # Verify Case_Lid closes flush onto Case_Base (z=13.2..23.0 mm)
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
