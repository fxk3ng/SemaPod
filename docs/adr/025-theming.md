# ADR-025: Theming: own tonal palettes, complete looks (S5-32)

- Status: accepted
- Date: 2026-12-12

## Context
Felix (2026-12-12): the design looks a bit boring; let the user pick single colours, curated palettes "based on highest standards of UI design guidelines", and whole themes that change the overall appearance, not only the colours. Until now: Material You, light/dark, pure black.

## Options for the colours
1. **Fixed hex values for every role of every palette.** 13 palettes × light/dark × contrast × 45 roles to maintain, and nothing for a colour the user picks.
2. **A library** (Google's material-color-utilities, Apache-2.0, or a Kotlin port). Does it, but it is one more dependency for about 100 lines, and its "tonal spot" scheme flattens every colour to the same chroma.
3. **Own tonal palettes.** One function: a hue and chroma at an exact tone (CIE L*).

## Decision
**Option 3**, with Material 3's own tone for every role.
- `Hue` holds hue and chroma in Oklab (even hue steps, no blue turning purple as in CIELAB). `tone(t)` solves for the luminance of L* = t exactly and lowers the chroma where sRGB ends.
- WCAG contrast depends on luminance alone. So the role's tones decide the contrast, whatever the hue: 4.5:1 for text (WCAG 2.2 AA), 3:1 for the outlines of controls. "High contrast" uses wider tones: 7:1 for text (AAA).
- `PalettesTest` checks this from the finished 8-bit colours: 13 palettes and 4 awkward ones (pure yellow, near white, black, neon) × 3 kinds of surface × light, dark and pure black × both contrasts.
- A palette is four colours: main, second, accent, background. The user changes any of them by hue, strength or hex code. Lightness is not offered; the app sets it per role, or text would become unreadable.
- Material You stays the default. With other surfaces or high contrast, its colours come from the system's accents through the same path.

**A look** (`Look`) is palette + corners + typeface + surfaces + size + contrast. A theme (`AppTheme`) is a named look; changing any part afterwards is allowed and simply no longer counts as that theme. Light/dark and pure black stay separate, because they follow the time of day, not taste.
- Corners: a factor on Material's shape scale; covers, cards, chips, dialogs, sheets. Buttons stay pills (Material 3 doesn't take them from the theme).
- Typeface: the families every Android phone has (sans, condensed, serif, monospace). No font files: no licences, no APK size.
- Size: scales dp and sp together (0.92 / 1 / 1.1) on top of the phone's font size. At 0.92 a 48 dp target is 44 dp, above WCAG 2.5.8's 24 px. Dialogs keep the phone's size.

## Consequences
- No new dependency. New icon: `palette` (Material Design icons, Apache-2.0).
- The looks are settings in the `appearance` preferences, so the backup has them; a value from a newer version falls back to the default.
- Colours in code must come from `MaterialTheme.colorScheme` and corners from `MaterialTheme.shapes`, or themes miss them.
- The home screen widget keeps the system's colours.
