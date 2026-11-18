# Match Analyst: app icon concepts (design only)

18 Nov 2026 · Mobile agent. Nothing in the app uses these yet; the launcher icon is unchanged until the owner picks one.

Files: `icon_a.svg` to `icon_d.svg` (1024 x 1024, flat colour and linear gradients only, no text, no filters, no fonts) and
`ICON_SHEET.html` (self-contained: all four on light and dark, at 48, 72, 108 and 192 px, and under a circle, a squircle
and a rounded-square mask).

All shapes are original. No club badge, league logo, trademarked ball pattern or existing brand mark is used. The "MA" in C is
drawn as strokes, not typed, so it needs no font.

| Concept | Idea | Strengths | Watch out for |
| --- | --- | --- | --- |
| **A. Pitch arc and rising bars** | Half of a pitch centre circle with three rising bars and a dotted trend line | Reads as "football + numbers" at once; green fits the Pitch theme | Busiest at 48 px; the three bars blur into one block |
| **B. Honeycomb and check** | Seven hexagons (an abstract panel pattern, not a ball) with a check in the middle | Calm, very clear at small sizes, distinctive silhouette | Check mark says "verified" more than "football" |
| **C. MA monogram and curve** | White rounded square holding "MA" with an amber probability curve under it | Strongest brand recall; matches the new name | Most generic style; letters get thin below 48 px |
| **D. Forecast ring** | A progress ring (a probability) with a rising line inside | Modern, fits "forecast"; works as a notification glyph | Least football-specific; needs the ring gap to stay open at small sizes |

Safe zone: Android crops an adaptive icon to a circle of about 66 % of the canvas (72 dp of 108 dp). Every concept keeps its
artwork inside a circle of radius 340 px around the centre (checked by construction: the farthest point of any shape is
under 330 px from the centre), so circle, squircle and rounded-square masks all show it whole.

## Adaptive-icon plan (after the owner chooses)

1. **Background layer** (`ic_launcher_background`): the full-bleed square with its gradient, as a vector drawable
   (`<vector>` with a `<path>` filled by an `<aapt:attr>` linear gradient) or two flat colours if a gradient is not wanted.
2. **Foreground layer** (`ic_launcher_foreground`): the shapes only, on a transparent 108 x 108 dp viewport, scaled from the
   1024 grid (divide coordinates by 9.48), all inside the 66 dp safe circle.
3. **Monochrome layer** (`ic_launcher_monochrome`, Android 13+ themed icons): the foreground as one solid colour with no
   gradients and no transparency tricks: A = arc plus bars, B = hexagon outlines plus check, C = the letters plus the curve, D = ring
   plus line. The system tints it with the wallpaper colour.
4. `mipmap-anydpi-v26/ic_launcher.xml` and `ic_launcher_round.xml` reference the three layers. Keep `minSdk` as it is; add
   PNG fallbacks only if the minimum SDK is below 26.
5. Keep `applicationId`, signing and the deep-link scheme unchanged. Only the launcher resources and `android:label`
   (already "Match Analyst") change, so the new icon installs over the old app with the owner's data intact.
6. A 512 x 512 PNG export is only needed for a store listing; not needed for sideloading.
