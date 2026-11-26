---
name: Nexa Sentient
colors:
  surface: '#11131a'
  surface-dim: '#11131a'
  surface-bright: '#373941'
  surface-container-lowest: '#0c0e15'
  surface-container-low: '#191b23'
  surface-container: '#1d1f27'
  surface-container-high: '#282a31'
  surface-container-highest: '#33343c'
  on-surface: '#e2e2ec'
  on-surface-variant: '#c9c4d3'
  inverse-surface: '#e2e2ec'
  inverse-on-surface: '#2e3038'
  outline: '#938f9c'
  outline-variant: '#484551'
  surface-tint: '#cabeff'
  primary: '#cabeff'
  on-primary: '#312075'
  primary-container: '#a99af5'
  on-primary-container: '#3d2d81'
  inverse-primary: '#6052a7'
  secondary: '#90d1df'
  on-secondary: '#00363e'
  secondary-container: '#005662'
  on-secondary-container: '#88c9d7'
  tertiary: '#c4c0ff'
  on-tertiary: '#2000a4'
  tertiary-container: '#9f9bff'
  on-tertiary-container: '#2906c1'
  error: '#ffb4ab'
  on-error: '#690005'
  error-container: '#93000a'
  on-error-container: '#ffdad6'
  primary-fixed: '#e6deff'
  primary-fixed-dim: '#cabeff'
  on-primary-fixed: '#1c0161'
  on-primary-fixed-variant: '#48398d'
  secondary-fixed: '#abedfb'
  secondary-fixed-dim: '#90d1df'
  on-secondary-fixed: '#001f25'
  on-secondary-fixed-variant: '#004e5a'
  tertiary-fixed: '#e3dfff'
  tertiary-fixed-dim: '#c4c0ff'
  on-tertiary-fixed: '#100069'
  on-tertiary-fixed-variant: '#3622ca'
  background: '#11131a'
  on-background: '#e2e2ec'
  surface-variant: '#33343c'
typography:
  display-lg:
    fontFamily: Geist
    fontSize: 48px
    fontWeight: '300'
    lineHeight: 56px
    letterSpacing: -0.03em
  display-lg-mobile:
    fontFamily: Geist
    fontSize: 32px
    fontWeight: '300'
    lineHeight: 40px
    letterSpacing: -0.02em
  headline-lg:
    fontFamily: Geist
    fontSize: 28px
    fontWeight: '400'
    lineHeight: 36px
    letterSpacing: -0.02em
  headline-md:
    fontFamily: Geist
    fontSize: 22px
    fontWeight: '400'
    lineHeight: 30px
    letterSpacing: -0.015em
  title-md:
    fontFamily: Inter
    fontSize: 16px
    fontWeight: '500'
    lineHeight: 24px
    letterSpacing: -0.01em
  body-lg:
    fontFamily: Inter
    fontSize: 15px
    fontWeight: '400'
    lineHeight: 26px
    letterSpacing: 0em
  body-md:
    fontFamily: Inter
    fontSize: 13px
    fontWeight: '400'
    lineHeight: 22px
    letterSpacing: 0em
  label-md:
    fontFamily: Geist
    fontSize: 11px
    fontWeight: '500'
    lineHeight: 16px
    letterSpacing: 0.06em
  label-sm:
    fontFamily: Geist
    fontSize: 10px
    fontWeight: '600'
    lineHeight: 14px
    letterSpacing: 0.08em
rounded:
  sm: 0.25rem
  DEFAULT: 0.5rem
  md: 0.75rem
  lg: 1rem
  xl: 1.5rem
  full: 9999px
spacing:
  gutter: 1rem
  gutter-compact: 0.5rem
  margin: 1.5rem
  margin-window: 1rem
  space-xs: 0.25rem
  space-sm: 0.5rem
  space-md: 0.75rem
  space-lg: 1.25rem
  space-xl: 2rem
---

## Brand & Style

This design system embodies a cinematic, quiet-luxury desktop AI environment engineered for high-focus human-machine symbiosis. Rooted in deep obsidian spatial layers and ethereal bioluminescent illumination, the aesthetic strips away traditional desktop clutter to treat the interface as an ambient presence rather than a software panel.

### Design Movement: Atmospheric Obsidian & Minimal Glass
- **Tone:** Sentient, transcendent, meditative, precise.
- **Principles:**
  - *Subtractive Clarity:* Elements only manifest when contextual relevance demands them.
  - *Luminous Containment:* Illumination acts as data signaling, not decoration.
  - *Calibrated Restraint:* Surfaces breathe with deep void ratios, balancing structural stability with ethereal fluid AI feedback.
- **Locale Integration:** Typography metrics, vertical rhythmic padding, and baseline clearances are tuned specifically for Vietnamese diacritics and tones (e.g., dấu hỏi, ngã, nặng) to prevent text clipping and preserve typographic elegance.

## Colors

The palette revolves around deep optical voids and low-frequency spectral accents.

### Palette Architecture
- **Obsidian Voids:**
  - Base Floor / Window Canvas: `#090A0E`
  - Elevated Glass Plates: `#12141B` (paired with 40%–60% opacity fills)
  - Surface Accent / Interactive Wells: `#1B1E27`
- **Luminescent Accents:**
  - **Ethereal Lavender (`#A99AF5`):** Primary intelligence signal; denotes cognition, user inputs, and primary action affordance.
  - **Atmospheric Cyan (`#8ACBD9`):** Secondary voice telemetry, live audio frequency graphs, and ambient confirmation states.
  - **Electric Indigo (`#6C63FF`):** Deep focus state, subtle glowing edge transitions, and cognitive load highlights.
- **Subtle White Boundary:**
  - Border Sheen: `rgba(255, 255, 255, 0.07)`
  - Active Sheen: `rgba(255, 255, 255, 0.16)`
- **Functional Contrast Rules:**
  - Never use pure white (`#FFFFFF`) for large text blocks; use 88% alpha (`rgba(245, 245, 248, 0.88)`) to preserve dark-adaptation comfort during cinematic night workflows.

## Typography

The pairing of **Geist** for mathematical clarity and headings with **Inter** for sustained legibility crafts a precise desktop software aesthetic.

### Typographic Governance
- **Vietnamese Accent Tolerances:** Line heights are maintained at a minimum of `1.5x` for body sizes to provide adequate space for stacked diacritical marks (e.g., "Sẵn sàng", "Tôi có thể giúp gì cho bạn?") without clipping or requiring optical baseline shifts.
- **Letter Spacing:** Headlines employ slight negative tracking (`-0.015em` to `-0.03em`) for a condensed, editorial posture, while micro-labels and system tags utilize positive uppercase tracking (`0.06em` to `0.08em`) to mirror technical telemetry displays.

## Layout & Spacing

The layout is architected around an anchored modular desktop chassis: a floating conversational HUD, collapsible context rails, and a central ambient visualization void.

### Spatial Structure
- **Windows Integration Model:** Adheres to Windows 11 desktop canvas conventions with a fixed 32px non-intrusive drag region at the top, soft 16px desktop edge docking padding, and customizable window boundaries.
- **Grid Architecture:** 12-column adaptive sub-grid within active content frames; columns yield to asymmetric flex compositions when conversational responses dynamically expand.
- **Spacing Scale Discipline:** Spacing units strictly govern whitespace, component boundaries, and spatial breathing room:
  - `space-xs` (4px): Micro icon-to-label separation and status indicator margins.
  - `space-sm` (8px): Internal tag padding, segmented control gaps.
  - `space-md` (12px): Standard form element vertical gutters, chat bubble stacking.
  - `space-lg` (20px): Structural card internal padding, entity visualizer offset.
  - `space-xl` (32px): Primary section division and modal content breathing zone.

## Elevation & Depth

Visual hierarchy does not rely on opaque drop shadows. Depth is achieved via **luminous layering**, **acrylic backdrop diffusion**, and **fine spectral borders**.

### Spatial Levels
1. **Desktop Void (Floor - 0dp):** Solid `#090A0E` canvas absorbing system surroundings.
2. **Backdrop Plate (Sub-surface - 1dp):** `#12141B` with `backdrop-filter: blur(28px) saturate(140%)`, wrapped in a crisp `1px solid rgba(255, 255, 255, 0.05)`.
3. **Elevated Dynamic Modules (Interactive Panels - 2dp):** Background `#1B1E27` at 70% opacity, bordered by `1px solid rgba(255, 255, 255, 0.08)`. Subtle upward ambient glow: `0 12px 32px -4px rgba(0, 0, 0, 0.6)`.
4. **Active Sentient Orb / Visualizer Focus (Floating Core - 3dp):** Ambient volumetric halo: `0 0 60px 12px rgba(169, 154, 245, 0.12), 0 0 100px 30px rgba(138, 203, 217, 0.06)`.
5. **Command Line / Floating Input Bar (Zenith - 4dp):** Deep shadow matrix: `0 16px 40px rgba(0, 0, 0, 0.8)`, accompanied by an ethereal gradient stroke: `linear-gradient(135deg, rgba(169, 154, 245, 0.4), rgba(255, 255, 255, 0.05), rgba(138, 203, 217, 0.2))`.

## Shapes

The interface balances the crisp precision of high-end desktop hardware with soft organic curves reserved for human conversational elements.

### Curvature Matrix
- **System Windows & Frame Enclosures:** Rounded at `1rem` (16px) to match native Windows 11 desktop corners while preventing clipping of deep frosted backdrops.
- **Interactive Buttons & Glass Pills:** Rounded at `0.5rem` (8px), communicating structural confidence without appearing toy-like or aggressive.
- **Continuous Prompt Inputs & Status Pills:** Fully rounded / pill shapes (`9999px`) to emphasize fluidity, speech flow, and organic voice capture modes.
- **Orb Silhouette:** Unconstrained procedural circular curvature, driven by real-time audio wave morphing.

## Components

### 1. Interactive Command Input (The Focus Hearth)
- **Structure:** Floating pill dock centered at the canvas base.
- **Surface:** `rgba(18, 20, 27, 0.75)` with `backdrop-filter: blur(20px)` and a subtle `1px solid rgba(255, 255, 255, 0.07)` edge.
- **State Feedback:**
  - *Resting:* Placeholder `"Tôi có thể giúp gì cho bạn?"` in muted `rgba(245, 245, 248, 0.38)`.
  - *Active / Listening:* Border transitions via smooth 300ms easing into an animated gradient sheen (`#A99AF5` to `#8ACBD9`). Left acoustic waveform displays cyan pulsing telemetry.

### 2. Action Buttons & Minimal Prompts
- **Primary:** Background `linear-gradient(135deg, #A99AF5, #6C63FF)`, foreground `#090A0E` (ink-grade obsidian text for high contrast on glowing surfaces), corner radius `8px`.
- **Ghost Glass (Default Secondary):** Transparent surface with `1px solid rgba(255, 255, 255, 0.08)`, text in `#F5F5F8`. Hover invokes `background: rgba(255, 255, 255, 0.04)` and border illumination.

### 3. Chips & Telemetry Tags
- Compact height (24px), font `label-sm` uppercase.
- Built for status badges such as `"SẴN SÀNG"` (Ready) or `"ĐANG NGHE..."` (Listening):
  - *Sẵn sàng:* Tiny 6px static dot `#8ACBD9`, background `rgba(138, 203, 217, 0.08)`, border `rgba(138, 203, 217, 0.2)`.
  - *Đang nghe...:* Radial breathing dot `#A99AF5`, background `rgba(169, 154, 245, 0.1)`, border `rgba(169, 154, 245, 0.3)`.

### 4. Cards & Information Shards
- Surfaces apply a two-tier gradient: subtle radial illumination from the top-center edge fading into deep matte `#12141B`.
- Content padding is strictly locked to `space-lg` (20px).
- Internal dividers leverage a gradient mask: `linear-gradient(90deg, transparent, rgba(255,255,255,0.06), transparent)`.

### 5. Input Fields & Parameter Sliders
- Background: `#090A0E` inner sunken well, `1px solid rgba(255, 255, 255, 0.04)`.
- Focus outlines use no harsh browser rings; instead, they generate a 1px inner glow using `#A99AF5` combined with an outer box-glow of `0 0 16px rgba(169, 154, 245, 0.25)`.

### 6. Sentient Orb (Entity Visualization)
- A non-traditional component positioned at the focal center.
- Rendered with multi-layered SVG/WebGL blurred meshes cycling between `#A99AF5`, `#8ACBD9`, and deep indigo.
- Responds to sound frequencies with fluid organic displacement, expressing synthetic respiration when idle and subtle vibrational harmonics during inference.