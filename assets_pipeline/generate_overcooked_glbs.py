#!/usr/bin/env python3
"""
Kitchen Chaos — High-Fidelity Stylized 3D Asset Generator.
Generates actual, compliant, textured glTF 2.0 binary (.glb) models inspired by
the chunky, warm-shaded aesthetic of Overcooked 2.
"""

from __future__ import annotations

import json
import math
import shutil
from pathlib import Path

from glb_builder import (
    MaterialSpec,
    MeshPart,
    add_lathe,
    add_rounded_box,
    add_sculpted_sphere,
    add_tube,
    export_glb,
    make_stylized_texture,
)


def build_chef_playable(out_path: Path) -> dict[str, object]:
    mats = [
        MaterialSpec("ChefCoat", (0.98, 0.96, 0.92, 1.0), 0.0, 0.78, texture_png=make_stylized_texture(256, (248, 243, 232), "fabric")),
        MaterialSpec("TerracottaApron", (0.88, 0.31, 0.17, 1.0), 0.0, 0.80, texture_png=make_stylized_texture(256, (226, 80, 44), "fabric")),
        MaterialSpec("WarmSkin", (0.97, 0.77, 0.62, 1.0), 0.0, 0.56, texture_png=make_stylized_texture(256, (248, 198, 160), "organic_food", (236, 146, 122))),
        MaterialSpec("EspressoHairBoot", (0.20, 0.12, 0.09, 1.0), 0.05, 0.52),
        MaterialSpec("EyeGloss", (0.08, 0.06, 0.07, 1.0), 0.0, 0.14),
        MaterialSpec("EyeCatchlight", (1.0, 1.0, 1.0, 1.0), 0.0, 0.10, emissive=(0.6, 0.6, 0.6)),
        MaterialSpec("BrassTrim", (0.92, 0.68, 0.20, 1.0), 0.82, 0.30, texture_png=make_stylized_texture(128, (238, 180, 56), "brushed_metal")),
        MaterialSpec("ToqueWhite", (0.99, 0.99, 1.0, 1.0), 0.0, 0.74, texture_png=make_stylized_texture(256, (250, 250, 254), "fabric")),
    ]

    # Torso + Double-Breasted Jacket + Apron + Buttons
    torso = MeshPart("ChefTorso", 0)
    add_sculpted_sphere(torso, 0.0, 0.43, 0.0, 0.25, 0.24, 0.22, rings=16, sectors=24,
                        deform=lambda x, y, z, u, v: (x * (1.0 + 0.12 * v), y, z * (1.0 + 0.08 * v)))
    add_rounded_box(torso, 0.0, 0.24, 0.0, 0.40, 0.12, 0.35, bevel=0.05, subdiv=2)
    torso.recompute_smooth_normals()

    apron = MeshPart("ChefApronScarf", 1)
    # Waist apron bib + wrap skirt
    add_rounded_box(apron, 0.0, 0.33, 0.12, 0.31, 0.27, 0.20, bevel=0.04, subdiv=2)
    # Neck scarf collar ring + tied bow knot in front
    scarf_pts = [(math.cos(a) * 0.165, 0.60 + 0.012 * math.sin(a * 2.0), math.sin(a) * 0.155)
                 for a in [i * 2.0 * math.pi / 20.0 for i in range(21)]]
    add_tube(apron, scarf_pts, lambda t: 0.042, sides=10, cap_ends=False)
    add_sculpted_sphere(apron, 0.0, 0.59, 0.175, 0.045, 0.036, 0.036, rings=10, sectors=14)
    add_rounded_box(apron, -0.045, 0.54, 0.19, 0.045, 0.085, 0.025, bevel=0.01, subdiv=2, rot_y=0.25)
    add_rounded_box(apron, 0.045, 0.54, 0.19, 0.045, 0.085, 0.025, bevel=0.01, subdiv=2, rot_y=-0.25)
    apron.recompute_smooth_normals()

    buttons = MeshPart("ChefButtons", 3)
    for row_y in (0.49, 0.41, 0.33):
        add_sculpted_sphere(buttons, -0.06, row_y, 0.215, 0.018, 0.018, 0.012, rings=8, sectors=10)
        add_sculpted_sphere(buttons, 0.06, row_y, 0.215, 0.018, 0.018, 0.012, rings=8, sectors=10)
    buttons.recompute_smooth_normals()

    head = MeshPart("ChefHead", 2)
    add_sculpted_sphere(head, 0.0, 0.80, 0.0, 0.25, 0.23, 0.24, rings=20, sectors=28,
                        deform=lambda x, y, z, u, v: (x * (1.0 + 0.07 * max(0.0, math.sin(v * math.pi))), y, z))
    # Big friendly button nose & round ears
    add_sculpted_sphere(head, 0.0, 0.78, 0.245, 0.052, 0.042, 0.048, rings=12, sectors=16)
    add_sculpted_sphere(head, -0.24, 0.79, -0.01, 0.050, 0.056, 0.035, rings=10, sectors=14)
    add_sculpted_sphere(head, 0.24, 0.79, -0.01, 0.050, 0.056, 0.035, rings=10, sectors=14)
    head.recompute_smooth_normals()

    eyes = MeshPart("ChefEyes", 4)
    add_sculpted_sphere(eyes, -0.095, 0.83, 0.212, 0.030, 0.036, 0.024, rings=10, sectors=12)
    add_sculpted_sphere(eyes, 0.095, 0.83, 0.212, 0.030, 0.036, 0.024, rings=10, sectors=12)
    eyes.recompute_smooth_normals()

    glint = MeshPart("ChefEyeGlint", 5)
    add_sculpted_sphere(glint, -0.086, 0.844, 0.232, 0.010, 0.010, 0.008, rings=6, sectors=8)
    add_sculpted_sphere(glint, 0.104, 0.844, 0.232, 0.010, 0.010, 0.008, rings=6, sectors=8)
    glint.recompute_smooth_normals()

    # Hair tuft + Mustache/Brows + Boots
    hair_boots = MeshPart("ChefHairAndBoots", 3)
    add_sculpted_sphere(hair_boots, 0.0, 0.88, -0.14, 0.19, 0.11, 0.14, rings=12, sectors=18)
    add_rounded_box(hair_boots, -0.11, 0.07, 0.03, 0.14, 0.13, 0.19, bevel=0.05, subdiv=2)
    add_rounded_box(hair_boots, 0.11, 0.07, 0.03, 0.14, 0.13, 0.19, bevel=0.05, subdiv=2)
    hair_boots.recompute_smooth_normals()

    # Arms + Rounded Mitten Hands
    arms = MeshPart("ChefArms", 0)
    add_tube(arms, [(-0.22, 0.50, 0.0), (-0.31, 0.41, 0.05), (-0.33, 0.31, 0.10)],
             lambda t: 0.075 * (1.0 - 0.12 * t), sides=14)
    add_tube(arms, [(0.22, 0.50, 0.0), (0.31, 0.41, 0.05), (0.33, 0.31, 0.10)],
             lambda t: 0.075 * (1.0 - 0.12 * t), sides=14)
    arms.recompute_smooth_normals()

    hands = MeshPart("ChefHands", 2)
    add_sculpted_sphere(hands, -0.34, 0.29, 0.11, 0.068, 0.062, 0.068, rings=12, sectors=16)
    add_sculpted_sphere(hands, 0.34, 0.29, 0.11, 0.068, 0.062, 0.068, rings=12, sectors=16)
    hands.recompute_smooth_normals()

    # Puffy 6-Lobed Stylized Chef Toque
    toque = MeshPart("ChefToque", 7)
    toque_prof = [
        (0.20, 0.96),
        (0.215, 0.99),
        (0.215, 1.07),
        (0.26, 1.13),
        (0.30, 1.22),
        (0.27, 1.31),
        (0.16, 1.37),
        (0.0, 1.385),
    ]
    add_lathe(toque, 0.0, 0.0, 0.0, toque_prof, sectors=32,
              radial_mod=lambda th, v: 1.0 + (0.09 * math.cos(th * 6.0) if v > 0.35 else 0.0))
    toque.recompute_smooth_normals()

    return export_glb(out_path, [torso, apron, buttons, head, eyes, glint, hair_boots, arms, hands, toque], mats)


def build_hat_standalone(out_path: Path, style: str) -> dict[str, object]:
    mats = [
        MaterialSpec("HatPrimary", (0.99, 0.99, 1.0, 1.0), 0.0, 0.72, texture_png=make_stylized_texture(256, (248, 248, 252), "fabric")),
        MaterialSpec("HatAccent", (0.94, 0.68, 0.18, 1.0), 0.65, 0.32, texture_png=make_stylized_texture(128, (240, 178, 48), "brushed_metal")),
        MaterialSpec("HatRuby", (0.86, 0.20, 0.18, 1.0), 0.0, 0.28),
    ]
    part = MeshPart(f"Hat_{style}", 0)
    accent = MeshPart(f"HatAccent_{style}", 1)
    if style == "crown":
        prof = [(0.19, 0.0), (0.20, 0.06), (0.23, 0.16), (0.19, 0.16), (0.17, 0.04)]
        add_lathe(accent, 0.0, 0.0, 0.0, prof, sectors=24,
                  radial_mod=lambda th, v: 1.0 + (0.16 * abs(math.sin(th * 3.0)) if v > 0.4 else 0.0))
        add_sculpted_sphere(part, 0.0, 0.08, 0.0, 0.16, 0.10, 0.16, rings=12, sectors=18)
        jewel = MeshPart("CrownJewels", 2)
        for i in range(6):
            a = i * math.pi / 3.0
            add_sculpted_sphere(jewel, math.cos(a) * 0.21, 0.09, math.sin(a) * 0.21, 0.025, 0.025, 0.025, rings=8, sectors=10)
        part.recompute_smooth_normals()
        accent.recompute_smooth_normals()
        jewel.recompute_smooth_normals()
        return export_glb(out_path, [part, accent, jewel], mats)
    else:
        prof = [(0.20, 0.0), (0.21, 0.10), (0.29, 0.22), (0.28, 0.33), (0.16, 0.40), (0.0, 0.41)]
        add_lathe(part, 0.0, 0.0, 0.0, prof, sectors=32,
                  radial_mod=lambda th, v: 1.0 + (0.085 * math.cos(th * 6.0) if v > 0.3 else 0.0))
        add_lathe(accent, 0.0, 0.0, 0.0, [(0.212, 0.01), (0.214, 0.045), (0.205, 0.045)], sectors=24)
        part.recompute_smooth_normals()
        accent.recompute_smooth_normals()
        return export_glb(out_path, [part, accent], mats)


def build_station_counter(out_path: Path) -> dict[str, object]:
    """Chunky stylized Overcooked cupboard counter with recessed carcase, double shaker doors,
    toe-kick plinth, snug brass pulls, and warm butcher-block top."""
    mats = [
        MaterialSpec("ButcherWood", (0.86, 0.64, 0.38, 1.0), 0.0, 0.56, texture_png=make_stylized_texture(256, (220, 164, 98), "wood", (175, 118, 62))),
        MaterialSpec("CabinetOakFrame", (0.92, 0.85, 0.74, 1.0), 0.0, 0.46, texture_png=make_stylized_texture(128, (234, 216, 188), "cabinet_door")),
        MaterialSpec("CupboardDoorPainted", (0.82, 0.34, 0.22, 1.0), 0.0, 0.42, texture_png=make_stylized_texture(256, (210, 88, 58), "cabinet_door")),
        MaterialSpec("BrassHandle", (0.94, 0.74, 0.26, 1.0), 0.86, 0.28, texture_png=make_stylized_texture(128, (242, 190, 68), "brushed_metal")),
        MaterialSpec("DarkBaseFoot", (0.24, 0.15, 0.12, 1.0), 0.05, 0.65),
    ]
    # 1. Warm rounded butcher-block countertop with overhang
    top = MeshPart("CounterTop", 0)
    add_rounded_box(top, 0.0, 0.79, 0.0, 0.96, 0.12, 0.96, bevel=0.042, subdiv=2)
    top.recompute_smooth_normals()

    # 2. Recessed cabinet carcase + top front fascia rail + back panel
    body = MeshPart("CabinetBody", 1)
    add_rounded_box(body, 0.0, 0.41, -0.02, 0.88, 0.64, 0.84, bevel=0.036, subdiv=2)
    # Continuous upper rail & subtle outer pilasters framing the doors cleanly
    add_rounded_box(body, 0.0, 0.67, 0.40, 0.84, 0.09, 0.055, bevel=0.018, subdiv=2)
    add_rounded_box(body, -0.405, 0.38, 0.40, 0.065, 0.56, 0.055, bevel=0.016, subdiv=2)
    add_rounded_box(body, 0.405, 0.38, 0.40, 0.065, 0.56, 0.055, bevel=0.016, subdiv=2)
    body.recompute_smooth_normals()

    # 3. Symmetrical double shaker cupboard doors (left & right with realistic center gap & recessed panels)
    doors = MeshPart("CabinetDrawerFront", 2)
    for door_x in (-0.185, 0.185):
        # Door outer frame slab flush with front carcase
        add_rounded_box(doors, door_x, 0.375, 0.415, 0.355, 0.50, 0.052, bevel=0.020, subdiv=2)
        # Raised inner stile accent molding
        add_rounded_box(doors, door_x, 0.375, 0.436, 0.255, 0.39, 0.026, bevel=0.012, subdiv=2)
    doors.recompute_smooth_normals()

    # 4. Snug vertical brass pulls anchored cleanly into door stiles (never floating)
    handle = MeshPart("BrassPulls", 3)
    for px in (-0.062, 0.062):
        # Flush backplate studs seated directly in front face (z = 0.442..0.466)
        add_rounded_box(handle, px, 0.46, 0.444, 0.036, 0.145, 0.022, bevel=0.008, subdiv=1)
        add_tube(handle, [(px, 0.51, 0.442), (px, 0.51, 0.466), (px, 0.41, 0.466), (px, 0.41, 0.442)], lambda t: 0.013, sides=8)
    handle.recompute_smooth_normals()

    # 5. Recessed toe-kick plinth & chunky corner feet
    feet = MeshPart("CornerFeet", 4)
    add_rounded_box(feet, 0.0, 0.065, -0.015, 0.78, 0.095, 0.76, bevel=0.022, subdiv=1)
    for sx in (-0.35, 0.35):
        for sz in (-0.35, 0.34):
            add_rounded_box(feet, sx, 0.045, sz, 0.125, 0.09, 0.125, bevel=0.025, subdiv=1)
    feet.recompute_smooth_normals()

    return export_glb(out_path, [top, body, doors, handle, feet], mats)


def build_station_stove(out_path: Path) -> dict[str, object]:
    mats = [
        MaterialSpec("StoveEnamel", (0.86, 0.30, 0.18, 1.0), 0.10, 0.38, texture_png=make_stylized_texture(128, (222, 78, 46), "tile")),
        MaterialSpec("SteelCooktop", (0.76, 0.79, 0.84, 1.0), 0.75, 0.32, texture_png=make_stylized_texture(128, (196, 204, 216), "brushed_metal")),
        MaterialSpec("CastIron", (0.18, 0.19, 0.22, 1.0), 0.65, 0.56),
        MaterialSpec("GlowEmber", (1.0, 0.48, 0.12, 1.0), 0.0, 0.30, emissive=(0.95, 0.38, 0.06)),
        MaterialSpec("BrassDial", (0.94, 0.72, 0.22, 1.0), 0.85, 0.28),
        MaterialSpec("CopperPot", (0.88, 0.46, 0.24, 1.0), 0.85, 0.26, texture_png=make_stylized_texture(128, (226, 120, 62), "brushed_metal")),
    ]

    cabinet = MeshPart("StoveCabinet", 0)
    add_rounded_box(cabinet, 0.0, 0.38, 0.0, 0.90, 0.72, 0.90, bevel=0.045, subdiv=2)
    cabinet.recompute_smooth_normals()

    cooktop = MeshPart("StoveCooktop", 1)
    add_rounded_box(cooktop, 0.0, 0.79, 0.0, 0.96, 0.12, 0.96, bevel=0.042, subdiv=2)
    # Oven door handle bar
    add_tube(cooktop, [(-0.28, 0.50, 0.45), (-0.28, 0.50, 0.49), (0.28, 0.50, 0.49), (0.28, 0.50, 0.45)], lambda t: 0.020, sides=8)
    cooktop.recompute_smooth_normals()

    iron = MeshPart("CastIronGrate", 2)
    # Recessed oven bezel + 4-prong burner grates
    add_rounded_box(iron, 0.0, 0.34, 0.44, 0.66, 0.36, 0.055, bevel=0.022, subdiv=2)
    add_rounded_box(iron, 0.0, 0.865, 0.0, 0.64, 0.045, 0.10, bevel=0.015, subdiv=1)
    add_rounded_box(iron, 0.0, 0.865, 0.0, 0.10, 0.045, 0.64, bevel=0.015, subdiv=1)
    iron.recompute_smooth_normals()

    glow = MeshPart("BurnerAndOvenGlow", 3)
    add_rounded_box(glow, 0.0, 0.34, 0.458, 0.50, 0.22, 0.036, bevel=0.014, subdiv=1)
    ring_pts = [(math.cos(a) * 0.21, 0.858, math.sin(a) * 0.21) for a in [i * 2.0 * math.pi / 18.0 for i in range(19)]]
    add_tube(glow, ring_pts, lambda t: 0.024, sides=8, cap_ends=False)
    glow.recompute_smooth_normals()

    dials = MeshPart("ControlDials", 4)
    for kx in (-0.30, -0.10, 0.10, 0.30):
        add_sculpted_sphere(dials, kx, 0.77, 0.48, 0.040, 0.040, 0.032, rings=8, sectors=10)
    dials.recompute_smooth_normals()

    # Hero Copper Stockpot sitting flush on the grate
    pot = MeshPart("CopperPotOnStove", 5)
    pot_prof = [(0.0, 0.89), (0.21, 0.89), (0.24, 0.94), (0.25, 1.15), (0.27, 1.18), (0.22, 1.18), (0.21, 0.94), (0.0, 0.94)]
    add_lathe(pot, 0.0, 0.0, 0.0, pot_prof, sectors=22)
    add_tube(pot, [(-0.24, 1.07, -0.05), (-0.33, 1.10, 0.0), (-0.24, 1.07, 0.05)], lambda t: 0.022, sides=8)
    add_tube(pot, [(0.24, 1.07, -0.05), (0.33, 1.10, 0.0), (0.24, 1.07, 0.05)], lambda t: 0.022, sides=8)
    pot.recompute_smooth_normals()

    return export_glb(out_path, [cabinet, cooktop, iron, glow, dials, pot], mats)


def build_station_serving(out_path: Path) -> dict[str, object]:
    mats = [
        MaterialSpec("ServingBase", (0.24, 0.26, 0.32, 1.0), 0.2, 0.55),
        MaterialSpec("ChevronDeck", (0.94, 0.92, 0.86, 1.0), 0.0, 0.45, texture_png=make_stylized_texture(128, (238, 232, 218), "tile")),
        MaterialSpec("AwningRed", (0.86, 0.24, 0.18, 1.0), 0.0, 0.65, texture_png=make_stylized_texture(128, (222, 62, 46), "fabric")),
        MaterialSpec("BrassBell", (0.96, 0.76, 0.24, 1.0), 0.88, 0.24),
    ]
    base = MeshPart("ServingBase", 0)
    add_rounded_box(base, 0.0, 0.39, 0.0, 0.92, 0.74, 0.92, bevel=0.042, subdiv=2)
    base.recompute_smooth_normals()

    deck = MeshPart("ServingMat", 1)
    add_rounded_box(deck, 0.0, 0.80, 0.0, 0.96, 0.11, 0.96, bevel=0.038, subdiv=2)
    deck.recompute_smooth_normals()

    awning = MeshPart("ServingAwning", 2)
    add_rounded_box(awning, -0.42, 1.18, -0.38, 0.07, 0.72, 0.07, bevel=0.018, subdiv=1)
    add_rounded_box(awning, 0.42, 1.18, -0.38, 0.07, 0.72, 0.07, bevel=0.018, subdiv=1)
    add_rounded_box(awning, 0.0, 1.54, -0.10, 0.98, 0.14, 0.72, bevel=0.042, subdiv=2)
    awning.recompute_smooth_normals()

    bell = MeshPart("ServiceBell", 3)
    add_sculpted_sphere(bell, 0.32, 0.88, 0.28, 0.075, 0.065, 0.075, rings=8, sectors=12)
    bell.recompute_smooth_normals()
    return export_glb(out_path, [base, deck, awning, bell], mats)


def build_ingredients_and_utensils(models_root: Path) -> list[dict[str, object]]:
    results = []

    # 1. Tomato Whole (6-lobed glossy red + green stem crown)
    def save_tomato_whole() -> dict[str, object]:
        mats = [
            MaterialSpec("TomatoSkin", (0.94, 0.20, 0.16, 1.0), 0.0, 0.34, texture_png=make_stylized_texture(128, (238, 52, 40), "organic_food", (180, 28, 22))),
            MaterialSpec("LeafStem", (0.20, 0.72, 0.28, 1.0), 0.0, 0.54, texture_png=make_stylized_texture(64, (54, 186, 72), "organic_food")),
        ]
        body = MeshPart("TomatoBody", 0)
        add_sculpted_sphere(body, 0.0, 0.16, 0.0, 0.20, 0.16, 0.20, rings=14, sectors=20,
                            deform=lambda x, y, z, u, v: (
                                x * (1.0 + 0.07 * math.cos(u * 2.0 * math.pi * 5.0) * math.sin(v * math.pi)),
                                y * (0.92 if v < 0.25 else 1.0),
                                z * (1.0 + 0.07 * math.cos(u * 2.0 * math.pi * 5.0) * math.sin(v * math.pi)),
                            ))
        body.recompute_smooth_normals()
        stem = MeshPart("TomatoCalyx", 1)
        add_tube(stem, [(0.0, 0.30, 0.0), (0.015, 0.38, 0.01)], lambda t: 0.022 * (1.0 - 0.35 * t), sides=6)
        for i in range(5):
            ang = i * 2.0 * math.pi / 5.0
            add_rounded_box(stem, math.cos(ang) * 0.06, 0.31, math.sin(ang) * 0.06, 0.10, 0.02, 0.04, bevel=0.008, subdiv=1, rot_y=-ang)
        stem.recompute_smooth_normals()
        return export_glb(models_root / "ingredients" / "ing_tomato_whole.glb", [body, stem], mats)

    # 2. Tomato Sliced (3 staggered beveled rounds showing seed pockets)
    def save_tomato_sliced() -> dict[str, object]:
        mats = [MaterialSpec("TomatoSlice", (0.96, 0.25, 0.20, 1.0), 0.0, 0.36,
                             texture_png=make_stylized_texture(128, (236, 62, 48), "tomato_slice", (185, 34, 24)))]
        part = MeshPart("TomatoSlices", 0)
        for idx, (ox, oy, oz) in enumerate([(-0.04, 0.03, -0.02), (0.05, 0.08, 0.03), (-0.01, 0.13, 0.01)]):
            prof = [(0.0, oy), (0.16, oy), (0.175, oy + 0.02), (0.16, oy + 0.04), (0.0, oy + 0.04)]
            add_lathe(part, ox, 0.0, oz, prof, sectors=18)
        part.recompute_smooth_normals()
        return export_glb(models_root / "ingredients" / "ing_tomato_sliced.glb", [part], mats)

    # 3. Tomato Chopped (chunky diced tomato wedges)
    def save_tomato_chopped() -> dict[str, object]:
        mats = [MaterialSpec("TomatoChunk", (0.94, 0.22, 0.18, 1.0), 0.0, 0.38,
                             texture_png=make_stylized_texture(128, (240, 56, 44), "tomato_slice", (190, 32, 24)))]
        part = MeshPart("TomatoDiced", 0)
        for ox, oy, oz, r in [(-0.08, 0.05, -0.04, 0.2), (0.08, 0.05, -0.03, 0.9), (-0.03, 0.05, 0.09, 1.6), (0.02, 0.12, 0.01, 0.5)]:
            add_rounded_box(part, ox, oy, oz, 0.12, 0.09, 0.11, bevel=0.028, subdiv=1, rot_y=r)
        part.recompute_smooth_normals()
        return export_glb(models_root / "ingredients" / "ing_tomato_chopped.glb", [part], mats)

    # 4. Lettuce Whole
    def save_lettuce() -> dict[str, object]:
        mats = [MaterialSpec("LettuceLeaf", (0.28, 0.80, 0.32, 1.0), 0.0, 0.52,
                             texture_png=make_stylized_texture(128, (72, 206, 82), "organic_food", (40, 140, 52)))]
        part = MeshPart("LettuceHead", 0)
        add_sculpted_sphere(part, 0.0, 0.17, 0.0, 0.21, 0.17, 0.21, rings=14, sectors=20,
                            deform=lambda x, y, z, u, v: (
                                x * (1.0 + 0.11 * math.sin(u * 2.0 * math.pi * 6.0) * math.sin(v * math.pi * 2.0)),
                                y * (1.0 + 0.06 * math.cos(u * 2.0 * math.pi * 5.0)),
                                z * (1.0 + 0.11 * math.sin(u * 2.0 * math.pi * 6.0) * math.sin(v * math.pi * 2.0)),
                            ))
        part.recompute_smooth_normals()
        return export_glb(models_root / "ingredients" / "ing_lettuce_whole.glb", [part], mats)

    # 5. Onion Whole
    def save_onion() -> dict[str, object]:
        mats = [
            MaterialSpec("OnionGold", (0.88, 0.64, 0.26, 1.0), 0.0, 0.44, texture_png=make_stylized_texture(128, (224, 162, 66), "organic_food", (164, 102, 34))),
            MaterialSpec("OnionSprout", (0.34, 0.78, 0.32, 1.0), 0.0, 0.55),
        ]
        bulb = MeshPart("OnionBulb", 0)
        prof = [(0.0, 0.0), (0.14, 0.03), (0.20, 0.13), (0.17, 0.24), (0.06, 0.32), (0.025, 0.37), (0.0, 0.38)]
        add_lathe(bulb, 0.0, 0.0, 0.0, prof, sectors=20, radial_mod=lambda th, v: 1.0 + 0.03 * math.cos(th * 8.0))
        bulb.recompute_smooth_normals()
        sprout = MeshPart("OnionSproutTip", 1)
        add_tube(sprout, [(0.0, 0.35, 0.0), (0.02, 0.44, 0.02)], lambda t: 0.020 * (1.0 - 0.5 * t), sides=6)
        sprout.recompute_smooth_normals()
        return export_glb(models_root / "ingredients" / "ing_onion_whole.glb", [bulb, sprout], mats)

    # 6. Mushroom Whole
    def save_mushroom() -> dict[str, object]:
        mats = [
            MaterialSpec("MushroomCap", (0.64, 0.44, 0.30, 1.0), 0.0, 0.52, texture_png=make_stylized_texture(128, (166, 114, 78), "organic_food", (118, 76, 52))),
            MaterialSpec("MushroomStem", (0.94, 0.89, 0.78, 1.0), 0.0, 0.64),
        ]
        cap = MeshPart("MushroomCap", 0)
        add_sculpted_sphere(cap, 0.0, 0.24, 0.0, 0.21, 0.13, 0.21, rings=12, sectors=18,
                            deform=lambda x, y, z, u, v: (x, y if y > -0.02 else -0.02, z))
        cap.recompute_smooth_normals()
        stem = MeshPart("MushroomStem", 1)
        add_lathe(stem, 0.0, 0.0, 0.0, [(0.0, 0.0), (0.095, 0.02), (0.08, 0.14), (0.07, 0.24), (0.0, 0.24)], sectors=16)
        stem.recompute_smooth_normals()
        return export_glb(models_root / "ingredients" / "ing_mushroom_whole.glb", [cap, stem], mats)

    # 7. Carrot Whole
    def save_carrot() -> dict[str, object]:
        mats = [
            MaterialSpec("CarrotOrange", (0.96, 0.46, 0.12, 1.0), 0.0, 0.48, texture_png=make_stylized_texture(128, (244, 118, 30), "organic_food")),
            MaterialSpec("CarrotLeaves", (0.22, 0.76, 0.30, 1.0), 0.0, 0.56),
        ]
        body = MeshPart("CarrotBody", 0)
        add_tube(body, [(0.0, 0.04, -0.22), (0.0, 0.07, 0.0), (0.0, 0.09, 0.20)], lambda t: 0.022 + 0.068 * t, sides=12)
        body.recompute_smooth_normals()
        leaf = MeshPart("CarrotTop", 1)
        for ox, ang in [(-0.03, -0.25), (0.0, 0.0), (0.03, 0.25)]:
            add_tube(leaf, [(0.0, 0.09, 0.20), (ox, 0.13, 0.32)], lambda t: 0.018 * (1.0 - 0.3 * t), sides=6)
        leaf.recompute_smooth_normals()
        return export_glb(models_root / "ingredients" / "ing_carrot_whole.glb", [body, leaf], mats)

    # 8. Cheese Wedge
    def save_cheese() -> dict[str, object]:
        mats = [MaterialSpec("CheddarSwiss", (0.98, 0.78, 0.16, 1.0), 0.0, 0.44,
                             texture_png=make_stylized_texture(128, (250, 198, 42), "organic_food", (218, 154, 18)))]
        part = MeshPart("CheeseWedge", 0)
        add_rounded_box(part, 0.0, 0.09, 0.0, 0.30, 0.16, 0.24, bevel=0.035, subdiv=2)
        part.recompute_smooth_normals()
        return export_glb(models_root / "ingredients" / "ing_cheese_wedge.glb", [part], mats)

    # 9. Salmon Fish Fillet
    def save_fish() -> dict[str, object]:
        mats = [
            MaterialSpec("SalmonMeat", (0.96, 0.46, 0.36, 1.0), 0.0, 0.38, texture_png=make_stylized_texture(128, (246, 118, 92), "grill_meat", (255, 206, 192))),
            MaterialSpec("FishSkin", (0.36, 0.44, 0.52, 1.0), 0.15, 0.34),
        ]
        meat = MeshPart("SalmonBody", 0)
        add_rounded_box(meat, 0.0, 0.075, 0.0, 0.34, 0.11, 0.20, bevel=0.042, subdiv=2, rot_y=0.15)
        meat.recompute_smooth_normals()
        skin = MeshPart("SalmonSkin", 1)
        add_rounded_box(skin, 0.0, 0.025, 0.0, 0.33, 0.03, 0.19, bevel=0.012, subdiv=1, rot_y=0.15)
        skin.recompute_smooth_normals()
        return export_glb(models_root / "ingredients" / "ing_fish_fillet.glb", [meat, skin], mats)

    # 10. Shrimp Cooked (C-curl)
    def save_shrimp() -> dict[str, object]:
        mats = [MaterialSpec("ShrimpCooked", (0.98, 0.52, 0.40, 1.0), 0.0, 0.36,
                             texture_png=make_stylized_texture(128, (250, 134, 102), "organic_food", (255, 214, 196)))]
        part = MeshPart("ShrimpBody", 0)
        pts = [(math.cos(a) * 0.11, 0.06, math.sin(a) * 0.11) for a in [(-0.2 + i * 3.8 / 10.0) for i in range(11)]]
        add_tube(part, pts, lambda t: 0.055 * (1.0 - 0.55 * t) * (1.0 + 0.14 * math.sin(t * 25.0)), sides=10)
        part.recompute_smooth_normals()
        return export_glb(models_root / "ingredients" / "ing_shrimp_cooked.glb", [part], mats)

    # 11. Beef Patty Cooked
    def save_patty() -> dict[str, object]:
        mats = [MaterialSpec("PattySeared", (0.44, 0.21, 0.15, 1.0), 0.0, 0.54,
                             texture_png=make_stylized_texture(128, (116, 54, 38), "grill_meat", (46, 20, 16)))]
        part = MeshPart("BeefPatty", 0)
        prof = [(0.0, 0.0), (0.18, 0.01), (0.20, 0.045), (0.18, 0.085), (0.0, 0.09)]
        add_lathe(part, 0.0, 0.0, 0.0, prof, sectors=18, radial_mod=lambda th, v: 1.0 + 0.03 * math.sin(th * 7.0))
        part.recompute_smooth_normals()
        return export_glb(models_root / "ingredients" / "ing_patty_cooked.glb", [part], mats)

    # 12. Bell Pepper Whole
    def save_pepper() -> dict[str, object]:
        mats = [
            MaterialSpec("PepperRed", (0.94, 0.22, 0.16, 1.0), 0.0, 0.30, texture_png=make_stylized_texture(128, (240, 56, 40), "organic_food")),
            MaterialSpec("PepperStem", (0.20, 0.70, 0.28, 1.0), 0.0, 0.55),
        ]
        body = MeshPart("PepperBody", 0)
        add_sculpted_sphere(body, 0.0, 0.17, 0.0, 0.17, 0.17, 0.17, rings=12, sectors=18,
                            deform=lambda x, y, z, u, v: (
                                x * (1.0 + 0.13 * math.cos(u * 2.0 * math.pi * 4.0) * math.sin(v * math.pi)),
                                y,
                                z * (1.0 + 0.13 * math.cos(u * 2.0 * math.pi * 4.0) * math.sin(v * math.pi)),
                            ))
        body.recompute_smooth_normals()
        stem = MeshPart("PepperStem", 1)
        add_tube(stem, [(0.0, 0.31, 0.0), (0.02, 0.39, 0.02)], lambda t: 0.024 * (1.0 - 0.3 * t), sides=6)
        stem.recompute_smooth_normals()
        return export_glb(models_root / "ingredients" / "ing_pepper_whole.glb", [body, stem], mats)

    # 13. Fried Egg
    def save_egg() -> dict[str, object]:
        mats = [
            MaterialSpec("EggWhite", (0.99, 0.98, 0.95, 1.0), 0.0, 0.36),
            MaterialSpec("EggYolk", (0.98, 0.72, 0.12, 1.0), 0.0, 0.28),
        ]
        white = MeshPart("EggWhite", 0)
        add_sculpted_sphere(white, 0.0, 0.025, 0.0, 0.22, 0.025, 0.19, rings=10, sectors=18,
                            deform=lambda x, y, z, u, v: (x * (1.0 + 0.12 * math.sin(u * 18.8)), y, z * (1.0 + 0.12 * math.cos(u * 12.5))))
        white.recompute_smooth_normals()
        yolk = MeshPart("EggYolk", 1)
        add_sculpted_sphere(yolk, 0.02, 0.055, -0.01, 0.085, 0.050, 0.085, rings=10, sectors=14)
        yolk.recompute_smooth_normals()
        return export_glb(models_root / "ingredients" / "ing_egg_fried.glb", [white, yolk], mats)

    # 14. Utensils (Clean Plate, Pot, Pan) - mobile-tuned rings/sectors & 128px textures
    def save_plate() -> dict[str, object]:
        mats = [MaterialSpec("CeramicWhite", (0.98, 0.97, 0.95, 1.0), 0.0, 0.22,
                             texture_png=make_stylized_texture(128, (250, 248, 244), "tile"))]
        part = MeshPart("CeramicPlate", 0)
        prof = [(0.0, 0.0), (0.16, 0.0), (0.28, 0.045), (0.295, 0.068), (0.275, 0.072), (0.16, 0.025), (0.0, 0.025)]
        add_lathe(part, 0.0, 0.0, 0.0, prof, sectors=22)
        part.recompute_smooth_normals()
        return export_glb(models_root / "utensils" / "utensil_plate_clean.glb", [part], mats)

    def save_pot() -> dict[str, object]:
        mats = [MaterialSpec("SteelPot", (0.80, 0.83, 0.87, 1.0), 0.85, 0.26,
                             texture_png=make_stylized_texture(128, (206, 212, 222), "brushed_metal"))]
        part = MeshPart("CookingPot", 0)
        prof = [(0.0, 0.0), (0.21, 0.0), (0.23, 0.04), (0.24, 0.26), (0.26, 0.29), (0.21, 0.29), (0.20, 0.04), (0.0, 0.04)]
        add_lathe(part, 0.0, 0.0, 0.0, prof, sectors=20)
        add_tube(part, [(-0.23, 0.20, -0.05), (-0.32, 0.22, 0.0), (-0.23, 0.20, 0.05)], lambda t: 0.020, sides=8)
        add_tube(part, [(0.23, 0.20, -0.05), (0.32, 0.22, 0.0), (0.23, 0.20, 0.05)], lambda t: 0.020, sides=8)
        part.recompute_smooth_normals()
        return export_glb(models_root / "utensils" / "utensil_cooking_pot.glb", [part], mats)

    def save_pan() -> dict[str, object]:
        mats = [
            MaterialSpec("CastIronPan", (0.20, 0.21, 0.25, 1.0), 0.72, 0.42),
            MaterialSpec("PanWoodGrip", (0.62, 0.36, 0.18, 1.0), 0.0, 0.56),
        ]
        pan = MeshPart("FryPan", 0)
        prof = [(0.0, 0.0), (0.20, 0.0), (0.24, 0.06), (0.25, 0.085), (0.23, 0.085), (0.19, 0.022), (0.0, 0.022)]
        add_lathe(pan, 0.0, 0.0, 0.0, prof, sectors=20)
        pan.recompute_smooth_normals()
        grip = MeshPart("FryPanHandle", 1)
        add_tube(grip, [(0.0, 0.07, 0.23), (0.0, 0.10, 0.48)], lambda t: 0.026, sides=8)
        grip.recompute_smooth_normals()
        return export_glb(models_root / "utensils" / "utensil_frying_pan.glb", [pan, grip], mats)

    # 15. Layered Deluxe Burger Dish
    def save_burger_dish() -> dict[str, object]:
        mats = [
            MaterialSpec("Plate", (0.98, 0.97, 0.95, 1.0), 0.0, 0.22),
            MaterialSpec("BunGold", (0.90, 0.64, 0.30, 1.0), 0.0, 0.60, texture_png=make_stylized_texture(256, (232, 166, 78), "organic_food")),
            MaterialSpec("Patty", (0.44, 0.21, 0.15, 1.0), 0.0, 0.52, texture_png=make_stylized_texture(256, (116, 54, 38), "grill_meat", (44, 18, 14))),
            MaterialSpec("Cheese", (0.98, 0.78, 0.14, 1.0), 0.0, 0.38),
            MaterialSpec("Lettuce", (0.28, 0.80, 0.30, 1.0), 0.0, 0.50),
            MaterialSpec("Tomato", (0.94, 0.22, 0.16, 1.0), 0.0, 0.34),
        ]
        plate = MeshPart("Plate", 0)
        add_lathe(plate, 0.0, 0.0, 0.0, [(0.0, 0.0), (0.16, 0.0), (0.28, 0.045), (0.295, 0.065), (0.16, 0.024), (0.0, 0.024)], sectors=28)
        plate.recompute_smooth_normals()

        bun = MeshPart("Buns", 1)
        add_rounded_box(bun, 0.0, 0.055, 0.0, 0.28, 0.06, 0.28, bevel=0.028, subdiv=3)
        add_sculpted_sphere(bun, 0.0, 0.22, 0.0, 0.165, 0.095, 0.165, rings=14, sectors=24,
                            deform=lambda x, y, z, u, v: (x, y if y > 0.0 else 0.0, z))
        bun.recompute_smooth_normals()

        patty = MeshPart("Patty", 2)
        add_lathe(patty, 0.0, 0.085, 0.0, [(0.0, 0.0), (0.16, 0.0), (0.17, 0.03), (0.16, 0.058), (0.0, 0.058)], sectors=24)
        patty.recompute_smooth_normals()

        cheese = MeshPart("CheeseSlice", 3)
        add_rounded_box(cheese, 0.0, 0.15, 0.0, 0.30, 0.022, 0.30, bevel=0.008, subdiv=2, rot_y=0.78)
        cheese.recompute_smooth_normals()

        lettuce = MeshPart("LettuceLeaf", 4)
        add_sculpted_sphere(lettuce, 0.0, 0.175, 0.0, 0.18, 0.024, 0.18, rings=10, sectors=20,
                            deform=lambda x, y, z, u, v: (x * (1.0 + 0.12 * math.sin(u * 31.4)), y, z * (1.0 + 0.12 * math.sin(u * 31.4))))
        lettuce.recompute_smooth_normals()

        tom = MeshPart("TomatoSlice", 5)
        add_lathe(tom, 0.0, 0.195, 0.0, [(0.0, 0.0), (0.14, 0.0), (0.145, 0.025), (0.0, 0.025)], sectors=20)
        tom.recompute_smooth_normals()

        return export_glb(models_root / "dishes" / "dish_burger_deluxe.glb", [plate, bun, patty, cheese, lettuce, tom], mats)

    for fn in (
        save_tomato_whole, save_tomato_sliced, save_tomato_chopped, save_lettuce,
        save_onion, save_mushroom, save_carrot, save_cheese, save_fish,
        save_shrimp, save_patty, save_pepper, save_egg,
        save_plate, save_pot, save_pan, save_burger_dish
    ):
        results.append(fn())
    return results


def build_restaurant_kitchen_environment(out_path: Path) -> dict[str, object]:
    """Complete playable multi-layer Overcooked-style restaurant kitchen diorama GLB."""
    mats = [
        MaterialSpec("StoneFloorWarm", (0.86, 0.72, 0.56, 1.0), 0.0, 0.72, texture_png=make_stylized_texture(256, (218, 184, 142), "tile")),
        MaterialSpec("StoneFloorTerracotta", (0.76, 0.48, 0.36, 1.0), 0.0, 0.72, texture_png=make_stylized_texture(256, (194, 124, 94), "tile")),
        MaterialSpec("PlasterWall", (0.95, 0.89, 0.78, 1.0), 0.0, 0.80, texture_png=make_stylized_texture(256, (242, 226, 198), "fabric")),
        MaterialSpec("TimberBeamWood", (0.52, 0.32, 0.18, 1.0), 0.0, 0.62, texture_png=make_stylized_texture(256, (134, 82, 46), "wood", (96, 56, 32))),
        MaterialSpec("CounterCream", (0.92, 0.86, 0.76, 1.0), 0.0, 0.45),
        MaterialSpec("ButcherTop", (0.85, 0.62, 0.36, 1.0), 0.0, 0.56, texture_png=make_stylized_texture(256, (218, 158, 92), "wood")),
        MaterialSpec("StoveRed", (0.86, 0.28, 0.18, 1.0), 0.1, 0.40),
        MaterialSpec("WarmLampGlow", (1.0, 0.86, 0.48, 1.0), 0.0, 0.25, emissive=(1.0, 0.76, 0.32)),
        MaterialSpec("PlantGreen", (0.24, 0.74, 0.32, 1.0), 0.0, 0.58),
    ]

    floor_a = MeshPart("FloorTilesWarm", 0)
    floor_b = MeshPart("FloorTilesTerracotta", 1)
    for gz in range(-3, 4):
        for gx in range(-4, 5):
            target = floor_a if (gx + gz) % 2 == 0 else floor_b
            add_rounded_box(target, gx * 1.0, -0.06, gz * 1.0, 0.95, 0.12, 0.95, bevel=0.032, subdiv=2)

    walls = MeshPart("PerimeterWalls", 2)
    add_rounded_box(walls, 0.0, 1.4, -3.75, 9.6, 2.8, 0.45, bevel=0.06, subdiv=2)  # Back wall
    add_rounded_box(walls, -4.75, 1.1, 0.0, 0.45, 2.2, 7.6, bevel=0.06, subdiv=2)  # Left wall
    add_rounded_box(walls, 4.75, 1.1, 0.0, 0.45, 2.2, 7.6, bevel=0.06, subdiv=2)   # Right wall

    wood = MeshPart("TimberBeamsAndShelves", 3)
    for bx in (-4.4, -1.5, 1.5, 4.4):
        add_rounded_box(wood, bx, 1.45, -3.50, 0.24, 2.9, 0.24, bevel=0.03, subdiv=2)
    add_rounded_box(wood, 0.0, 2.72, -3.48, 9.4, 0.26, 0.28, bevel=0.03, subdiv=2)
    # Wall shelves
    add_rounded_box(wood, -2.6, 1.85, -3.40, 1.6, 0.09, 0.36, bevel=0.02, subdiv=2)
    add_rounded_box(wood, 2.6, 1.85, -3.40, 1.6, 0.09, 0.36, bevel=0.02, subdiv=2)
    # Side dining table
    add_rounded_box(wood, 3.8, 0.72, -1.6, 0.90, 0.09, 1.30, bevel=0.03, subdiv=2)
    add_rounded_box(wood, 3.8, 0.36, -1.6, 0.16, 0.72, 0.16, bevel=0.02, subdiv=2)

    counters = MeshPart("KitchenCountersBase", 4)
    tops = MeshPart("KitchenCounterTops", 5)
    doors = MeshPart("KitchenCupboardDoors", 6)
    for cx, cz in [(-3, -2), (-2, -2), (2, -2), (3, -2), (-3, 0), (-3, 1), (-3, 2), (0, 2), (1, 2)]:
        add_rounded_box(counters, cx * 1.0, 0.39, cz * 1.0 - 0.02, 0.88, 0.66, 0.84, bevel=0.036, subdiv=2)
        add_rounded_box(doors, cx * 1.0 - 0.185, 0.37, cz * 1.0 + 0.415, 0.35, 0.50, 0.05, bevel=0.018, subdiv=1)
        add_rounded_box(doors, cx * 1.0 + 0.185, 0.37, cz * 1.0 + 0.415, 0.35, 0.50, 0.05, bevel=0.018, subdiv=1)
        add_rounded_box(tops, cx * 1.0, 0.785, cz * 1.0, 0.96, 0.12, 0.96, bevel=0.04, subdiv=2)

    stoves = MeshPart("KitchenStoves", 6)
    for sx, sz in [(-1, -2), (0, -2), (1, -2)]:
        add_rounded_box(stoves, sx * 1.0, 0.42, sz * 1.0, 0.92, 0.84, 0.92, bevel=0.045, subdiv=2)

    lamps = MeshPart("WarmWindowsAndLamps", 7)
    add_rounded_box(lamps, -2.6, 1.35, -3.53, 1.1, 0.90, 0.12, bevel=0.04, subdiv=2)
    add_rounded_box(lamps, 2.6, 1.35, -3.53, 1.1, 0.90, 0.12, bevel=0.04, subdiv=2)
    for lx in (-2.0, 0.0, 2.0):
        add_sculpted_sphere(lamps, lx, 2.45, -1.5, 0.18, 0.14, 0.18, rings=10, sectors=14)

    plants = MeshPart("PottedHerbs", 8)
    for px, pz in [(-4.1, -2.9), (4.1, -2.9), (-4.1, 2.6)]:
        add_rounded_box(wood, px, 0.22, pz, 0.42, 0.44, 0.42, bevel=0.04, subdiv=2)
        add_sculpted_sphere(plants, px, 0.60, pz, 0.28, 0.26, 0.28, rings=12, sectors=16)

    for p in (floor_a, floor_b, walls, wood, counters, doors, tops, stoves, lamps, plants):
        p.recompute_smooth_normals()

    return export_glb(out_path, [floor_a, floor_b, walls, wood, counters, doors, tops, stoves, lamps, plants], mats, center_and_ground=False)


def main() -> None:
    models_root = Path("assets_pipeline/models")
    android_models = Path("app/src/main/assets/models")
    android_models.mkdir(parents=True, exist_ok=True)

    summary = []
    summary.append(build_chef_playable(models_root / "characters" / "chef_playable.glb"))
    summary.append(build_hat_standalone(models_root / "hats" / "hat_01_classic_toque.glb", "toque"))
    summary.append(build_hat_standalone(models_root / "hats" / "hat_06_crown.glb", "crown"))
    summary.append(build_station_counter(models_root / "stations" / "station_counter.glb"))
    summary.append(build_station_stove(models_root / "stations" / "station_stove.glb"))
    summary.append(build_station_serving(models_root / "stations" / "station_serving_counter.glb"))
    summary.append(build_restaurant_kitchen_environment(models_root / "environments" / "env_restaurant_kitchen.glb"))
    summary.extend(build_ingredients_and_utensils(models_root))

    # Copy core runtime GLBs directly into Android assets/models/ for live in-game rendering
    runtime_files = [
        models_root / "characters" / "chef_playable.glb",
        models_root / "stations" / "station_counter.glb",
        models_root / "stations" / "station_stove.glb",
        models_root / "stations" / "station_serving_counter.glb",
        models_root / "utensils" / "utensil_plate_clean.glb",
        models_root / "utensils" / "utensil_cooking_pot.glb",
        models_root / "utensils" / "utensil_frying_pan.glb",
        models_root / "ingredients" / "ing_tomato_whole.glb",
        models_root / "ingredients" / "ing_tomato_sliced.glb",
        models_root / "ingredients" / "ing_lettuce_whole.glb",
        models_root / "ingredients" / "ing_onion_whole.glb",
        models_root / "ingredients" / "ing_mushroom_whole.glb",
        models_root / "ingredients" / "ing_cheese_wedge.glb",
        models_root / "ingredients" / "ing_fish_fillet.glb",
        models_root / "ingredients" / "ing_shrimp_cooked.glb",
        models_root / "ingredients" / "ing_patty_cooked.glb",
    ]
    for src in runtime_files:
        shutil.copy2(src, android_models / src.name)

    report_path = models_root / "manifest_generated.json"
    report_path.write_text(json.dumps(summary, indent=2), encoding="utf-8")
    total_kb = sum(item["bytes"] for item in summary) / 1024.0
    android_kb = sum(p.stat().st_size for p in android_models.glob("*.glb")) / 1024.0
    print(f"Generated {len(summary)} GLB models ({total_kb:.1f} KB total); Android runtime bundle: {android_kb:.1f} KB across {len(runtime_files)} files.")


if __name__ == "__main__":
    main()
