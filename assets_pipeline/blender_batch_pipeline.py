#!/usr/bin/env python3
"""
Kitchen Chaos — Automated Blender 3D Asset Validation, Optimization & GLB Export Pipeline.

Usage:
    blender --background --python assets_pipeline/blender_batch_pipeline.py -- \
        --catalog assets_pipeline/asset_catalog.json \
        --input assets_pipeline/raw \
        --output assets_pipeline/models \
        --previews assets_pipeline/previews
"""

from __future__ import annotations

import argparse
import json
import math
import os
import sys
from pathlib import Path
from typing import Any

try:
    import bpy  # type: ignore
    from mathutils import Vector  # type: ignore
except ImportError as exc:
    raise SystemExit(
        "This script must be executed inside Blender (e.g. `blender --background --python blender_batch_pipeline.py -- ...`)."
    ) from exc


SUPPORTED_EXTS = {".glb", ".gltf", ".obj", ".fbx"}


def parse_args() -> argparse.Namespace:
    argv = sys.argv
    if "--" in argv:
        argv = argv[argv.index("--") + 1 :]
    else:
        argv = []
    parser = argparse.ArgumentParser(description="Kitchen Chaos Blender batch asset processor")
    parser.add_argument("--catalog", default="assets_pipeline/asset_catalog.json")
    parser.add_argument("--input", default="assets_pipeline/raw")
    parser.add_argument("--output", default="assets_pipeline/models")
    parser.add_argument("--previews", default="assets_pipeline/previews")
    parser.add_argument("--skip-previews", action="store_true")
    return parser.parse_args(argv)


def clear_scene() -> None:
    bpy.ops.wm.read_factory_settings(use_empty=True)


def import_model(filepath: Path) -> None:
    ext = filepath.suffix.lower()
    if ext in {".glb", ".gltf"}:
        bpy.ops.import_scene.gltf(filepath=str(filepath))
    elif ext == ".obj":
        if hasattr(bpy.ops.wm, "obj_import"):
            bpy.ops.wm.obj_import(filepath=str(filepath))
        else:
            bpy.ops.import_scene.obj(filepath=str(filepath))
    elif ext == ".fbx":
        bpy.ops.import_scene.fbx(filepath=str(filepath))
    else:
        raise ValueError(f"Unsupported extension: {ext}")


def mesh_objects() -> list[Any]:
    return [obj for obj in bpy.context.scene.objects if obj.type == "MESH"]


def count_triangles(objs: list[Any]) -> int:
    depsgraph = bpy.context.evaluated_depsgraph_get()
    total = 0
    for obj in objs:
        eval_obj = obj.evaluated_get(depsgraph)
        mesh = eval_obj.to_mesh()
        mesh.calc_loop_triangles()
        total += len(mesh.loop_triangles)
        eval_obj.to_mesh_clear()
    return total


def normalize_transform(objs: list[Any], target_height_m: float | None = None) -> dict[str, Any]:
    """Places combined mesh group centered on XY=(0,0) and resting flush at Z=0 (Y=0 in GLB)."""
    if not objs:
        raise RuntimeError("No mesh geometry found in imported scene.")

    bpy.ops.object.select_all(action="DESELECT")
    for obj in objs:
        obj.select_set(True)
    bpy.context.view_layer.objects.active = objs[0]
    bpy.ops.object.transform_apply(location=False, rotation=True, scale=True)

    world_pts: list[Vector] = []
    for obj in objs:
        for corner in obj.bound_box:
            world_pts.append(obj.matrix_world @ Vector(corner))

    min_x = min(p.x for p in world_pts)
    max_x = max(p.x for p in world_pts)
    min_y = min(p.y for p in world_pts)
    max_y = max(p.y for p in world_pts)
    min_z = min(p.z for p in world_pts)
    max_z = max(p.z for p in world_pts)

    height = max(max_z - min_z, 1e-4)
    scale_factor = (target_height_m / height) if target_height_m else 1.0

    center_x = (min_x + max_x) * 0.5
    center_y = (min_y + max_y) * 0.5

    for obj in objs:
        obj.location.x -= center_x
        obj.location.y -= center_y
        obj.location.z -= min_z
        if target_height_m:
            obj.scale = obj.scale * scale_factor

    bpy.ops.object.transform_apply(location=True, rotation=False, scale=True)

    return {
        "width_m": round((max_x - min_x) * scale_factor, 4),
        "depth_m": round((max_y - min_y) * scale_factor, 4),
        "height_m": round(height * scale_factor, 4),
    }


def validate_and_optimize(objs: list[Any], max_tris: int | None) -> list[str]:
    warnings: list[str] = []
    for obj in objs:
        if not obj.data.uv_layers:
            warnings.append(f"{obj.name}: missing UV map")
        if not obj.data.materials:
            warnings.append(f"{obj.name}: missing material assignment")

        bpy.context.view_layer.objects.active = obj
        bpy.ops.object.mode_set(mode="EDIT")
        bpy.ops.mesh.select_all(action="SELECT")
        bpy.ops.mesh.normals_make_consistent(inside=False)
        bpy.ops.object.mode_set(mode="OBJECT")

    tris = count_triangles(objs)
    if max_tris and tris > max_tris:
        ratio = max(max_tris / float(tris), 0.1)
        for obj in objs:
            mod = obj.modifiers.new(name="BatchDecimate", type="DECIMATE")
            mod.ratio = ratio
            bpy.context.view_layer.objects.active = obj
            bpy.ops.object.modifier_apply(modifier=mod.name)
        new_tris = count_triangles(objs)
        warnings.append(f"Decimated triangles from {tris} -> {new_tris} (budget {max_tris})")
    return warnings


def render_preview(out_png: Path, objs: list[Any]) -> None:
    world_pts = [obj.matrix_world @ Vector(c) for obj in objs for c in obj.bound_box]
    min_z = min(p.z for p in world_pts)
    max_z = max(p.z for p in world_pts)
    span = max(
        max(p.x for p in world_pts) - min(p.x for p in world_pts),
        max(p.y for p in world_pts) - min(p.y for p in world_pts),
        max_z - min_z,
        0.5,
    )
    mid_z = (min_z + max_z) * 0.5

    cam_data = bpy.data.cameras.new("PreviewCam")
    cam_obj = bpy.data.objects.new("PreviewCam", cam_data)
    bpy.context.scene.collection.objects.link(cam_obj)
    cam_obj.location = Vector((span * 1.65, -span * 1.65, mid_z + span * 1.15))
    direction = Vector((0.0, 0.0, mid_z)) - cam_obj.location
    cam_obj.rotation_euler = direction.to_track_quat("-Z", "Y").to_euler()
    bpy.context.scene.camera = cam_obj

    light_data = bpy.data.lights.new("KeyLight", type="SUN")
    light_data.energy = 3.2
    light_obj = bpy.data.objects.new("KeyLight", light_data)
    light_obj.rotation_euler = (math.radians(48), math.radians(18), math.radians(-35))
    bpy.context.scene.collection.objects.link(light_obj)

    scene = bpy.context.scene
    scene.render.engine = "BLENDER_EEVEE_NEXT" if "BLENDER_EEVEE_NEXT" in bpy.types.RenderSettings.bl_rna.properties["engine"].enum_items else "BLENDER_EEVEE"
    scene.render.resolution_x = 512
    scene.render.resolution_y = 512
    scene.render.film_transparent = True
    scene.render.filepath = str(out_png)
    out_png.parent.mkdir(parents=True, exist_ok=True)
    bpy.ops.render.render(write_still=True)


def main() -> int:
    args = parse_args()
    catalog_path = Path(args.catalog)
    input_dir = Path(args.input)
    output_dir = Path(args.output)
    preview_dir = Path(args.previews)

    catalog_lookup: dict[str, dict[str, Any]] = {}
    if catalog_path.exists():
        data = json.loads(catalog_path.read_text(encoding="utf-8"))
        for entry in data.get("assets", []):
            catalog_lookup[entry["id"]] = entry

    if not input_dir.exists():
        print(f"[INFO] Input directory does not exist yet: {input_dir}")
        return 0

    files = sorted(p for p in input_dir.rglob("*") if p.suffix.lower() in SUPPORTED_EXTS)
    report: list[dict[str, Any]] = []

    for src in files:
        asset_id = src.stem
        spec = catalog_lookup.get(asset_id, {})
        category = spec.get("category", src.parent.name if src.parent != input_dir else "misc")
        max_tris = spec.get("max_tris")
        target_h = spec.get("target_height_m")

        try:
            clear_scene()
            import_model(src)
            objs = mesh_objects()
            dims = normalize_transform(objs, target_height_m=target_h)
            warnings = validate_and_optimize(objs, max_tris=max_tris)

            dest_glb = output_dir / category / f"{asset_id}.glb"
            dest_glb.parent.mkdir(parents=True, exist_ok=True)
            bpy.ops.export_scene.gltf(
                filepath=str(dest_glb),
                export_format="GLB",
                export_yup=True,
                export_apply=True,
                use_selection=False,
            )

            if not args.skip_previews:
                render_preview(preview_dir / category / f"{asset_id}.png", objs)

            report.append({
                "asset_id": asset_id,
                "source": str(src),
                "output": str(dest_glb),
                "triangles": count_triangles(objs),
                "dimensions": dims,
                "warnings": warnings,
                "status": "ok",
            })
        except Exception as exc:
            report.append({
                "asset_id": asset_id,
                "source": str(src),
                "status": "error",
                "error": str(exc),
            })

    output_dir.mkdir(parents=True, exist_ok=True)
    report_path = output_dir / "validation_report.json"
    report_path.write_text(json.dumps(report, indent=2), encoding="utf-8")
    print(f"[DONE] Processed {len(files)} assets -> {report_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
