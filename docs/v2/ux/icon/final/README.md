# Match Analyst: final launcher icon (merge of C and D)

Files: `match_analyst_icon.svg` (1024 grid master, flat colours and linear gradients, no text/fonts/filters) and
`match_analyst_icon_512.png` (512 x 512 render, full-bleed square for store listings). The Android resources are
`app/src/main/res/drawable/ic_launcher_{background,foreground,monochrome}.xml`, referenced by
`mipmap-anydpi-v26/ic_launcher.xml` and `ic_launcher_round.xml`.

## Merge decisions

| Element | Taken from | Change |
| --- | --- | --- |
| "MA" monogram drawn as strokes, probability curve underneath | C | Stroke 42 to 40 px, M and A moved apart (gap 56 px) so the letters do not touch at 48 dp |
| Rounded-square tile behind the mark | C | White tile (96% opaque) became a 10% white tint, so the icon stays dark like D |
| Deep teal gradient `#04252B` to `#0B4F5C` | D | Unchanged |
| Cyan to mint gradient `#22D3EE` to `#A7F3D0` | D | Used on the curve instead of C's amber |
| Pale-yellow dot `#FDE68A` | D | Marks the curve end (the "forecast point") |
| Faint concentric rings (12% white) | D | Background layer only; dropped the progress-ring arc and rising line to keep it simple |

Dropped: C's purple/pink palette and white tile, D's ring arc and trend line.

## Technical notes

- Safe zone: all artwork lies within 294 px of centre on the 1024 grid (about 31 dp of 108), inside the 66 dp
  circle (radius 340 px), so circle, squircle and rounded-square masks show it whole. The rings sit in the background
  layer and may be cropped by the mask, which is intended.
- Monochrome layer: letters, curve and dot in one solid colour, no tile or rings; the system tints it.
- minSdk is 26, so adaptive icons are used everywhere and no legacy PNG mipmaps are needed. The round variant
  reuses the same three layers. `applicationId`, signing and label ("Match Analyst") are unchanged.
- Original artwork only; no club, league or ball marks.
