# Kitchen Chaos — Stage 1 Art Direction & Visual Style Guide

## 1. Visual Identity & Core Pillars
- **Genre & Mood:** Stylized, colorful, tactile 3D cooperative cooking party game. Playful, high-energy, warm, and crisp at speed.
- **Silhouette First:** Every chef, hat, appliance, and ingredient must be recognizable within 0.25 seconds from an **elevated 42–48 degree isometric camera**.
- **Color Harmony:**
  - **Primary Accents:** Flame Terracotta `#D94E28`, Saffron Gold `#E69F25`, Basil Green `#28965A`, Harbour Teal `#2EC4B6`.
  - **Warm Neutrals (Structures & Fabrics):** Warm Cream `#FFF6E8`, Card Biscuit `#F6E2C8`, Espresso Ink `#2B1810`, Slate Cast-Iron `#2A2E35`.
  - **Rule:** Floors stay 15–25% lower in saturation/contrast than interactive counters, cookware, and food items so ingredients never camouflage against tiles.
- **Material & Shading Targets (Stylized PBR):**
  - Enamel / Ceramic Plates: `Roughness 0.22–0.32`, `Metallic 0.0`
  - Matte Apron / Chef Cotton / Dough: `Roughness 0.72–0.88`, `Metallic 0.0`
  - Beechwood / Oak Butcher-Block: `Roughness 0.55–0.68`, soft grain variation
  - Copper Pots / Brass Dials: `Roughness 0.25–0.38`, `Metallic 0.85–0.92`
  - Cast-Iron Grates & Pans: `Roughness 0.52–0.65`, `Metallic 0.70`
- **Bevel & Edge Rule:** Avoid razor-sharp 90-degree edges. Chamfer/bevel hero counter lips (`radius ~0.03–0.05m`) so studio rim highlights catch contours clearly.

---

## 2. World Scale, Pivots & Export Rules
- **Coordinate System:** GLB / glTF 2.0 (`Y-up`, `+Z` forward, right-handed).
- **Origin & Seating:** Object pivot centered at `(0, 0, 0)` on the floor plane, resting flush at `Y = 0` (bottom bounding box min-Y = `0.0`).
- **Modular Station Grid Unit:**
  - Footprint: `1.0m x 1.0m` (`X in [-0.49, +0.49]`, `Z in [-0.49, +0.49]` leaving micro bevel breathing room).
  - Standard Counter Top Height: **`0.85m`** (props/cookware sit cleanly at `Y = 0.85m`).
- **Texture Budgets:**
  - Chefs & Hero Environments: `1024 x 1024` (albedo + roughness/normal optional) or packed color-palette atlas.
  - Stations & Appliances: `512 x 512` (or shared `1024 x 1024` kitchen trim atlas).
  - Small Ingredients & Utensils: `512 x 512` max (or shared palette atlas).

---

## 3. Base Chef Specification (`assets_pipeline/references/chef_reference_sheet.jpg`)
- **Total Height (without hat):** `~1.05m` (`~1.30m` with classic toque).
- **Proportions:** Chunky toy-like 3.2-head stylized ratio:
  - Large expressive head (`0.42m` tall) with clear brow ridge, dark glossy eyes, rosy cheeks, clean neck collar.
  - Rounded torso with cream double-breasted chef coat, rolled sleeves, terracotta/customizable apron (`tunicR/G/B` tintable or UV-swappable), and rear bow tie.
  - Distinct stubby arms ending in 4-finger rounded mitten/hand shapes + dark leather kitchen boots with clear left/right stride separation.
- **Modular Socket Architecture:**
  - `head_hat_socket` placed at scalp crown `(0, 0.98, 0.0)` oriented `+Z` forward with `0.02m` collar overlap so all **10 modular hats** (Classic Toque, Tall Toque, Beanie, Pirate, Cowboy, Crown, Mushroom, Animal, Winter, Futuristic Helmet) attach with zero forehead/hair clipping.
  - `hand_carry_r` / `hand_carry_l` sockets for holding pots, pans, plates, ingredients, cleavers, and extinguishers.

---

## 4. Sample Kitchen Station (`assets_pipeline/references/station_sample_stove.jpg`)
- **Reference:** Modular `1.0m x 1.0m x 0.85m` Gas Stove & Oven Base.
- **Readability Features:**
  - Warm cream beveled cabinet body (visually lighter than dark cast-iron top grate).
  - Beechwood butcher-block counter collar framing the cooktop.
  - 4 oversized chunky brass front knobs tilted slightly upward (`15°`) for isometric readability.
  - Glowing orange burner core underneath a 4-prong cast-iron grate holding a polished copper pot.

---

## 5. Sample Environment (`assets_pipeline/references/environment_sample_bistro.jpg`)
- **Reference:** *Sunset Bistro* coastal terrace kitchen.
- **Spatial Clarity Rules:**
  - Alternating matte cream & warm terracotta floor tiles clearly separate walkable paths from solid counters.
  - Environmental storytelling stays **outside or above** the play plane: stone archways, awning over the Serving Window, hanging copper pans, warm lanterns, potted olive/basil trees, sunset horizon.

---

## 6. Stage 1–7 Free Production Workflow
1. **Generate Reference Sheets (Done for Stage 1; repeat per hero prop/dish):**
   - Generate centered, uncropped, neutral-background three-quarter renders (or 4-view turnarounds for chefs) using `generate_image` (or free image generators). Zero text, labels, or ground planes.
2. **Convert Reference Images to Base 3D Meshes (Free Tiers / Tools):**
   - **AI Image-to-3D:** Upload single-object reference PNG/JPGs into **Tripo3D (`tripo3d.ai`)**, **Meshy (`meshy.ai`)**, or **Tencent Hunyuan3D / Rodin free trials** and export `.glb` or `.obj`.
   - **Manual Clean Low-Poly (Recommended for Modular Stations & Hat Packs):** **Blockbench** (free, open-source) or **Blender** using the turnaround sheet as background reference planes (`Shift+A -> Image -> Reference`).
3. **Batch Clean & Validate in Blender (Automated):**
   - Place raw exported `.glb`/`.obj`/`.fbx` files into `assets_pipeline/raw/<category>/`.
   - Run the included automation script:
     ```bash
     blender --background --python assets_pipeline/blender_batch_pipeline.py -- \
       --catalog assets_pipeline/asset_catalog.json \
       --input assets_pipeline/raw \
       --output assets_pipeline/models \
       --previews assets_pipeline/previews
     ```
   - The script automatically centers pivots to `(0, 0, 0)`, places `min_Z = 0` (which exports as `Y = 0` in GLB Y-up), validates UV maps/materials/poly budgets, decimates oversized AI meshes cleanly, renders isometric preview thumbnails, and outputs normalized `.glb` assets.
4. **Integrate into Android:**
   - Copy validated `.glb` (or `.obj` + `.png`) files into `app/src/main/assets/models/` once a runtime `.obj` or Google Filament `.glb` loader is enabled in `Kitchen3DRenderer`.
