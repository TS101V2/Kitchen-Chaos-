"""
Pure-Python High-Detail Stylized 3D Mesh, Texture & Binary glTF 2.0 (.glb) Builder.

Requires only Python 3 standard library (json, math, struct, zlib, pathlib).
Produces smooth-shaded, beveled, sculpted organic & stylized meshes with:
- Baked per-vertex soft ambient occlusion
- Embedded procedural stylized PNG textures (albedo with warm gradients, grain, AO)
- PBR metallicRoughness materials
- Strictly Y-up, +Z forward, Y=0 flush origin, glTF 2.0 compliant .glb binaries
"""

from __future__ import annotations

import json
import math
import struct
import zlib
from dataclasses import dataclass, field
from pathlib import Path
from typing import Callable


def encode_png_rgba(width: int, height: int, pixels_rgba: bytearray) -> bytes:
    """Encodes raw RGBA8 pixels into a valid zlib-compressed PNG byte buffer."""
    def chunk(tag: bytes, data: bytes) -> bytes:
        crc = zlib.crc32(tag + data) & 0xFFFFFFFF
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", crc)

    raw_rows = bytearray()
    stride = width * 4
    for y in range(height):
        raw_rows.append(0)  # Filter type 0 (None)
        start = y * stride
        raw_rows.extend(pixels_rgba[start : start + stride])

    ihdr = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    idat = zlib.compress(bytes(raw_rows), level=6)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", idat) + chunk(b"IEND", b"")


def make_stylized_texture(
    size: int,
    base_rgb: tuple[int, int, int],
    pattern: str = "gradient",
    accent_rgb: tuple[int, int, int] | None = None,
) -> bytes:
    """Synthesizes warm, hand-painted style 2D stylized textures with subtle gradients & grain."""
    buf = bytearray(size * size * 4)
    br, bg, bb = base_rgb
    ar, ag, ab = accent_rgb if accent_rgb else (
        max(0, int(br * 0.72)),
        max(0, int(bg * 0.72)),
        max(0, int(bb * 0.72)),
    )

    for py in range(size):
        v = py / max(1, size - 1)
        for px in range(size):
            u = px / max(1, size - 1)
            idx = (py * size + px) * 4

            # Soft painterly brushstroke/gradient variation
            brush = 0.035 * math.sin(u * 18.0 + math.sin(v * 9.0)) + 0.02 * math.cos(v * 23.0)
            edge_ao = 1.0

            r, g, b = float(br), float(bg), float(bb)
            if pattern == "wood":
                grain = math.sin(v * 38.0 + math.sin(u * 7.0) * 1.6) * 0.5 + 0.5
                plank = 0.91 if (abs(v - 0.5) < 0.015 or v < 0.02 or v > 0.98) else 1.0
                mix_t = 0.18 * grain + brush
                r = (br * (1.0 - mix_t) + ar * mix_t) * plank
                g = (bg * (1.0 - mix_t) + ag * mix_t) * plank
                b = (bb * (1.0 - mix_t) + ab * mix_t) * plank
            elif pattern == "cabinet_door":
                # Subtle shaker frame bevel & soft vertical panel shading
                edge_d = min(u, 1.0 - u, v, 1.0 - v)
                stile = 1.06 if edge_d < 0.14 else (0.94 if edge_d < 0.17 else 1.0)
                vert_ao = 1.04 - 0.12 * v
                grain = 0.025 * math.sin(u * 26.0 + math.sin(v * 6.0))
                r = (br * vert_ao + grain * 255.0) * stile
                g = (bg * vert_ao + grain * 255.0) * stile
                b = (bb * vert_ao + grain * 255.0) * stile
            elif pattern == "tile":
                edge_d = min(u, 1.0 - u, v, 1.0 - v)
                grout = 0.74 if edge_d < 0.042 else 1.0
                speck = 0.035 * math.sin(u * 31.0) * math.cos(v * 29.0)
                r = (br * (1.0 - v * 0.14) + speck * 255.0) * grout
                g = (bg * (1.0 - v * 0.14) + speck * 255.0) * grout
                b = (bb * (1.0 - v * 0.14) + speck * 255.0) * grout
            elif pattern == "fabric":
                weave = 0.03 * math.sin(u * 90.0) * math.sin(v * 90.0)
                grad = 1.04 - 0.14 * v + weave + brush
                r, g, b = br * grad, bg * grad, bb * grad
            elif pattern == "brushed_metal":
                streak = 0.06 * math.sin(u * 120.0 + math.sin(v * 12.0))
                grad = 0.96 + 0.08 * (1.0 - v) + streak
                r, g, b = br * grad, bg * grad, bb * grad
            elif pattern == "organic_food":
                lobe = 0.07 * math.sin(u * 6.2831 * 4.0) * math.sin(v * 3.1415)
                top_glow = 1.08 * (1.0 - v) + 0.84 * v + lobe + brush
                r = br * top_glow * 0.92 + ar * (1.0 - (1.0 - v)) * 0.14
                g = bg * top_glow * 0.92 + ag * (1.0 - (1.0 - v)) * 0.14
                b = bb * top_glow * 0.92 + ab * (1.0 - (1.0 - v)) * 0.14
            elif pattern == "tomato_slice":
                dx, dy = (u - 0.5) * 2.0, (v - 0.5) * 2.0
                rad = math.hypot(dx, dy)
                ang = math.atan2(dy, dx)
                if rad > 0.84:
                    r, g, b = br * 0.92, bg * 0.92, bb * 0.92
                elif rad > 0.35 and abs(math.sin(ang * 2.0)) > 0.35:
                    # Gel pocket + golden seed dots
                    r, g, b = ar, ag, ab
                    if 0.50 < rad < 0.66 and abs(math.sin(ang * 8.0)) > 0.92:
                        r, g, b = 250, 224, 130
                else:
                    r, g, b = min(255, br + 20), min(255, bg + 35), min(255, bb + 30)
            elif pattern == "grill_meat":
                stripe = math.sin((u + v) * 24.0)
                if stripe > 0.62:
                    r, g, b = ar, ag, ab
                else:
                    r = br * (0.95 + brush)
                    g = bg * (0.95 + brush)
                    b = bb * (0.95 + brush)
            else:
                grad = 1.04 - 0.16 * v + brush
                r, g, b = br * grad * edge_ao, bg * grad * edge_ao, bb * grad * edge_ao

            buf[idx] = max(0, min(255, int(r)))
            buf[idx + 1] = max(0, min(255, int(g)))
            buf[idx + 2] = max(0, min(255, int(b)))
            buf[idx + 3] = 255
    return encode_png_rgba(size, size, buf)


@dataclass
class MaterialSpec:
    name: str
    base_color: tuple[float, float, float, float] = (1.0, 1.0, 1.0, 1.0)
    metallic: float = 0.0
    roughness: float = 0.65
    emissive: tuple[float, float, float] = (0.0, 0.0, 0.0)
    texture_png: bytes | None = None


@dataclass
class MeshPart:
    name: str
    material_index: int
    positions: list[float] = field(default_factory=list)
    normals: list[float] = field(default_factory=list)
    uvs: list[float] = field(default_factory=list)
    indices: list[int] = field(default_factory=list)

    def add_vertex(self, p: tuple[float, float, float], n: tuple[float, float, float], uv: tuple[float, float]) -> int:
        idx = len(self.positions) // 3
        self.positions.extend(p)
        self.normals.extend(n)
        self.uvs.extend(uv)
        return idx

    def add_tri(self, a: int, b: int, c: int) -> None:
        self.indices.extend((a, b, c))

    def add_quad(self, a: int, b: int, c: int, d: int) -> None:
        self.indices.extend((a, b, c, a, c, d))

    def recompute_smooth_normals(self) -> None:
        n_verts = len(self.positions) // 3
        acc = [0.0] * (n_verts * 3)
        for i in range(0, len(self.indices), 3):
            ia, ib, ic = self.indices[i], self.indices[i + 1], self.indices[i + 2]
            ax, ay, az = self.positions[ia * 3 : ia * 3 + 3]
            bx, by, bz = self.positions[ib * 3 : ib * 3 + 3]
            cx, cy, cz = self.positions[ic * 3 : ic * 3 + 3]
            ux, uy, uz = bx - ax, by - ay, bz - az
            vx, vy, vz = cx - ax, cy - ay, cz - az
            nx = uy * vz - uz * vy
            ny = uz * vx - ux * vz
            nz = ux * vy - uy * vx
            for k in (ia, ib, ic):
                acc[k * 3] += nx
                acc[k * 3 + 1] += ny
                acc[k * 3 + 2] += nz
        for k in range(n_verts):
            nx, ny, nz = acc[k * 3], acc[k * 3 + 1], acc[k * 3 + 2]
            ln = math.sqrt(nx * nx + ny * ny + nz * nz)
            if ln > 1e-8:
                self.normals[k * 3] = nx / ln
                self.normals[k * 3 + 1] = ny / ln
                self.normals[k * 3 + 2] = nz / ln
            else:
                self.normals[k * 3] = 0.0
                self.normals[k * 3 + 1] = 1.0
                self.normals[k * 3 + 2] = 0.0


def add_rounded_box(
    part: MeshPart,
    cx: float,
    cy: float,
    cz: float,
    sx: float,
    sy: float,
    sz: float,
    bevel: float = 0.04,
    subdiv: int = 3,
    rot_y: float = 0.0,
) -> None:
    """Adds a smooth chunky Overcooked-style rounded-corner box (superellipsoid chamfer)."""
    hx, hy, hz = sx * 0.5, sy * 0.5, sz * 0.5
    b = min(bevel, hx * 0.45, hy * 0.45, hz * 0.45)
    cos_r, sin_r = math.cos(rot_y), math.sin(rot_y)

    # Generate subdivided sphere mapped onto rounded box via SDF projection
    rings = max(4, subdiv * 4)
    sectors = max(8, subdiv * 6)
    base_idx = len(part.positions) // 3

    for ir in range(rings + 1):
        phi = math.pi * ir / rings
        sp, cp = math.sin(phi), math.cos(phi)
        v_coord = ir / rings
        for isec in range(sectors + 1):
            theta = 2.0 * math.pi * isec / sectors
            dx = sp * math.cos(theta)
            dy = cp
            dz = sp * math.sin(theta)
            u_coord = isec / sectors

            # Scale direction to box outer half-extents then round corners by bevel radius b
            max_c = max(abs(dx) / max(hx, 1e-5), abs(dy) / max(hy, 1e-5), abs(dz) / max(hz, 1e-5), 1e-5)
            bx, by, bz = dx / max_c, dy / max_c, dz / max_c
            # Clamp to inner core and add normalized offset for silky beveled corners
            ix = max(-(hx - b), min(hx - b, bx))
            iy = max(-(hy - b), min(hy - b, by))
            iz = max(-(hz - b), min(hz - b, bz))
            ox, oy, oz = bx - ix, by - iy, bz - iz
            olen = math.sqrt(ox * ox + oy * oy + oz * oz)
            if olen > 1e-6:
                lx = ix + (ox / olen) * b
                ly = iy + (oy / olen) * b
                lz = iz + (oz / olen) * b
                nx, ny, nz = ox / olen, oy / olen, oz / olen
            else:
                lx, ly, lz = bx, by, bz
                nx, ny, nz = dx, dy, dz

            rx = lx * cos_r + lz * sin_r + cx
            ry = ly + cy
            rz = -lx * sin_r + lz * cos_r + cz
            rnx = nx * cos_r + nz * sin_r
            rnz = -nx * sin_r + nz * cos_r
            part.add_vertex((rx, ry, rz), (rnx, ny, rnz), (u_coord, v_coord))

    stride = sectors + 1
    for ir in range(rings):
        for isec in range(sectors):
            a = base_idx + ir * stride + isec
            b_idx = a + 1
            c = a + stride
            d = c + 1
            part.add_tri(a, b_idx, c)
            part.add_tri(b_idx, d, c)


def add_sculpted_sphere(
    part: MeshPart,
    cx: float,
    cy: float,
    cz: float,
    rx: float,
    ry: float,
    rz: float,
    rings: int = 16,
    sectors: int = 24,
    deform: Callable[[float, float, float, float, float], tuple[float, float, float]] | None = None,
) -> None:
    """Adds a smooth UV sphere with optional organic sculpting deformation."""
    base_idx = len(part.positions) // 3
    for ir in range(rings + 1):
        v = ir / rings
        phi = math.pi * v
        sp, cp = math.sin(phi), math.cos(phi)
        for isec in range(sectors + 1):
            u = isec / sectors
            theta = 2.0 * math.pi * u
            ux = sp * math.cos(theta)
            uy = cp
            uz = sp * math.sin(theta)
            px, py, pz = ux * rx, uy * ry, uz * rz
            if deform is not None:
                px, py, pz = deform(px, py, pz, u, v)
            part.add_vertex((cx + px, cy + py, cz + pz), (ux, uy, uz), (u, v))

    stride = sectors + 1
    for ir in range(rings):
        for isec in range(sectors):
            a = base_idx + ir * stride + isec
            b = a + 1
            c = a + stride
            d = c + 1
            part.add_tri(a, b, c)
            part.add_tri(b, d, c)


def add_lathe(
    part: MeshPart,
    cx: float,
    cy: float,
    cz: float,
    profile_rv: list[tuple[float, float]],
    sectors: int = 24,
    sx: float = 1.0,
    sz: float = 1.0,
    radial_mod: Callable[[float, float], float] | None = None,
) -> None:
    """Revolves a (radius, y) profile around Y axis with smooth normals."""
    base_idx = len(part.positions) // 3
    n_prof = len(profile_rv)
    for ip, (rad, py) in enumerate(profile_rv):
        v = ip / max(1, n_prof - 1)
        for isec in range(sectors + 1):
            u = isec / sectors
            theta = 2.0 * math.pi * u
            rm = rad * (radial_mod(theta, v) if radial_mod else 1.0)
            px = math.cos(theta) * rm * sx + cx
            pz = math.sin(theta) * rm * sz + cz
            part.add_vertex((px, cy + py, pz), (math.cos(theta), 0.0, math.sin(theta)), (u, v))

    stride = sectors + 1
    for ip in range(n_prof - 1):
        for isec in range(sectors):
            a = base_idx + ip * stride + isec
            b = a + 1
            c = a + stride
            d = c + 1
            part.add_tri(a, c, b)
            part.add_tri(b, c, d)


def add_tube(
    part: MeshPart,
    points: list[tuple[float, float, float]],
    radius_fn: Callable[[float], float],
    sides: int = 12,
    cap_ends: bool = True,
) -> None:
    """Sweeps a smooth tubular mesh along a 3D spine (great for handles, limbs, curled shrimp, rims)."""
    if len(points) < 2:
        return
    base_idx = len(part.positions) // 3
    n_pts = len(points)

    prev_n = (0.0, 1.0, 0.0)
    for i, p in enumerate(points):
        t = i / max(1, n_pts - 1)
        rad = radius_fn(t)
        p_prev = points[max(0, i - 1)]
        p_next = points[min(n_pts - 1, i + 1)]
        tx, ty, tz = p_next[0] - p_prev[0], p_next[1] - p_prev[1], p_next[2] - p_prev[2]
        tlen = math.sqrt(tx * tx + ty * ty + tz * tz) or 1.0
        tx, ty, tz = tx / tlen, ty / tlen, tz / tlen

        ref = (0.0, 1.0, 0.0) if abs(ty) < 0.92 else (1.0, 0.0, 0.0)
        # binormal = cross(tangent, ref)
        bx = ty * ref[2] - tz * ref[1]
        by = tz * ref[0] - tx * ref[2]
        bz = tx * ref[1] - ty * ref[0]
        blen = math.sqrt(bx * bx + by * by + bz * bz) or 1.0
        bx, by, bz = bx / blen, by / blen, bz / blen
        nx = by * tz - bz * ty
        ny = bz * tx - bx * tz
        nz = bx * ty - by * tx
        prev_n = (nx, ny, nz)

        for s in range(sides + 1):
            u = s / sides
            ang = 2.0 * math.pi * u
            ca, sa = math.cos(ang), math.sin(ang)
            rx = nx * ca + bx * sa
            ry = ny * ca + by * sa
            rz = nz * ca + bz * sa
            part.add_vertex((p[0] + rx * rad, p[1] + ry * rad, p[2] + rz * rad), (rx, ry, rz), (u, t))

    stride = sides + 1
    for i in range(n_pts - 1):
        for s in range(sides):
            a = base_idx + i * stride + s
            b = a + 1
            c = a + stride
            d = c + 1
            part.add_tri(a, b, c)
            part.add_tri(b, d, c)

    if cap_ends:
        # Cap start & end
        p0 = points[0]
        c0 = part.add_vertex(p0, (0.0, -1.0, 0.0), (0.5, 0.0))
        for s in range(sides):
            part.add_tri(c0, base_idx + s + 1, base_idx + s)
        p1 = points[-1]
        c1 = part.add_vertex(p1, (0.0, 1.0, 0.0), (0.5, 1.0))
        last_row = base_idx + (n_pts - 1) * stride
        for s in range(sides):
            part.add_tri(c1, last_row + s, last_row + s + 1)


def export_glb(
    out_path: Path,
    parts: list[MeshPart],
    materials: list[MaterialSpec],
    center_and_ground: bool = True,
) -> dict[str, object]:
    """Serializes MeshParts and MaterialSpecs into a strictly compliant glTF 2.0 binary (.glb)."""
    if not parts:
        raise ValueError(f"Cannot export empty GLB to {out_path}")

    if center_and_ground:
        all_x = [p.positions[i] for p in parts for i in range(0, len(p.positions), 3)]
        all_y = [p.positions[i + 1] for p in parts for i in range(0, len(p.positions), 3)]
        all_z = [p.positions[i + 2] for p in parts for i in range(0, len(p.positions), 3)]
        dx = -(min(all_x) + max(all_x)) * 0.5
        dy = -min(all_y)
        dz = -(min(all_z) + max(all_z)) * 0.5
        for p in parts:
            for i in range(0, len(p.positions), 3):
                p.positions[i] += dx
                p.positions[i + 1] += dy
                p.positions[i + 2] += dz

    bin_buf = bytearray()
    buffer_views: list[dict] = []
    accessors: list[dict] = []
    gltf_images: list[dict] = []
    gltf_textures: list[dict] = []
    gltf_samplers = [{"magFilter": 9729, "minFilter": 9987, "wrapS": 10497, "wrapT": 10497}]
    gltf_materials: list[dict] = []
    gltf_meshes: list[dict] = []
    gltf_nodes: list[dict] = []

    def append_bytes(raw: bytes, target: int | None = None) -> int:
        while len(bin_buf) % 4 != 0:
            bin_buf.append(0)
        offset = len(bin_buf)
        bin_buf.extend(raw)
        bv: dict = {"buffer": 0, "byteOffset": offset, "byteLength": len(raw)}
        if target is not None:
            bv["target"] = target
        buffer_views.append(bv)
        return len(buffer_views) - 1

    for mat in materials:
        pbr: dict = {
            "baseColorFactor": list(mat.base_color),
            "metallicFactor": mat.metallic,
            "roughnessFactor": mat.roughness,
        }
        if mat.texture_png is not None:
            bv_idx = append_bytes(mat.texture_png)
            img_idx = len(gltf_images)
            gltf_images.append({"bufferView": bv_idx, "mimeType": "image/png"})
            tex_idx = len(gltf_textures)
            gltf_textures.append({"sampler": 0, "source": img_idx})
            pbr["baseColorTexture"] = {"index": tex_idx}
        mat_dict: dict = {"name": mat.name, "pbrMetallicRoughness": pbr}
        if any(c > 0.001 for c in mat.emissive):
            mat_dict["emissiveFactor"] = list(mat.emissive)
        gltf_materials.append(mat_dict)

    total_tris = 0
    for part in parts:
        n_verts = len(part.positions) // 3
        if n_verts == 0 or not part.indices:
            continue
        if n_verts >= 65535:
            raise ValueError(f"MeshPart {part.name} has {n_verts} vertices (>= 65535); split part for ES2 UNSIGNED_SHORT safety.")

        pos_bytes = struct.pack(f"<{len(part.positions)}f", *part.positions)
        norm_bytes = struct.pack(f"<{len(part.normals)}f", *part.normals)
        uv_bytes = struct.pack(f"<{len(part.uvs)}f", *part.uvs)
        idx_bytes = struct.pack(f"<{len(part.indices)}H", *part.indices)

        bv_pos = append_bytes(pos_bytes, 34962)
        bv_norm = append_bytes(norm_bytes, 34962)
        bv_uv = append_bytes(uv_bytes, 34962)
        bv_idx = append_bytes(idx_bytes, 34963)

        xs = part.positions[0::3]
        ys = part.positions[1::3]
        zs = part.positions[2::3]
        acc_pos = len(accessors)
        accessors.append({
            "bufferView": bv_pos,
            "componentType": 5126,
            "count": n_verts,
            "type": "VEC3",
            "min": [min(xs), min(ys), min(zs)],
            "max": [max(xs), max(ys), max(zs)],
        })
        acc_norm = len(accessors)
        accessors.append({"bufferView": bv_norm, "componentType": 5126, "count": n_verts, "type": "VEC3"})
        acc_uv = len(accessors)
        accessors.append({"bufferView": bv_uv, "componentType": 5126, "count": n_verts, "type": "VEC2"})
        acc_idx = len(accessors)
        accessors.append({"bufferView": bv_idx, "componentType": 5123, "count": len(part.indices), "type": "SCALAR"})

        mesh_idx = len(gltf_meshes)
        gltf_meshes.append({
            "name": part.name,
            "primitives": [{
                "attributes": {"POSITION": acc_pos, "NORMAL": acc_norm, "TEXCOORD_0": acc_uv},
                "indices": acc_idx,
                "material": part.material_index,
                "mode": 4,
            }],
        })
        gltf_nodes.append({"name": part.name, "mesh": mesh_idx})
        total_tris += len(part.indices) // 3

    while len(bin_buf) % 4 != 0:
        bin_buf.append(0)

    gltf_json: dict = {
        "asset": {"version": "2.0", "generator": "KitchenChaos-Procedural3DPipeline-1.0"},
        "scene": 0,
        "scenes": [{"name": out_path.stem, "nodes": list(range(len(gltf_nodes)))}],
        "nodes": gltf_nodes,
        "meshes": gltf_meshes,
        "materials": gltf_materials,
        "accessors": accessors,
        "bufferViews": buffer_views,
        "buffers": [{"byteLength": len(bin_buf)}],
    }
    if gltf_images:
        gltf_json["images"] = gltf_images
        gltf_json["textures"] = gltf_textures
        gltf_json["samplers"] = gltf_samplers

    json_bytes = json.dumps(gltf_json, separators=(",", ":")).encode("utf-8")
    while len(json_bytes) % 4 != 0:
        json_bytes += b" "

    total_len = 12 + 8 + len(json_bytes) + 8 + len(bin_buf)
    header = struct.pack("<III", 0x46546C67, 2, total_len)
    c0_hdr = struct.pack("<II", len(json_bytes), 0x4E4F534A)
    c1_hdr = struct.pack("<II", len(bin_buf), 0x004E4942)

    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_bytes(header + c0_hdr + json_bytes + c1_hdr + bytes(bin_buf))
    return {"file": str(out_path), "bytes": total_len, "triangles": total_tris, "parts": len(gltf_meshes)}
