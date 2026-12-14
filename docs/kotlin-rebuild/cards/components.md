# Work package `components`: Shared components: glyphs, pills, pictures, seek bar, drawer

Kind: foundation.
Working copy: `/home/user/kt-work/f-ui` (branch `kt/f-ui`).

Built before you and present in the working copy: contracts.

## Files you own

Paths under `app/src/main/kotlin/`. You may add more files inside directories that are wholly yours (a screen package owns its `ui/<dir>/`, `state/<dir>/`, `data/<dir>/`).

- `org/sonora/personal/ui/components/Glyph.kt`
- `org/sonora/personal/ui/components/Buttons.kt`
- `org/sonora/personal/ui/components/Artwork.kt`
- `org/sonora/personal/ui/components/SeekBar.kt`
- `org/sonora/personal/ui/components/SlideDrawer.kt`

## Covers

- architecture.md §5.12 Glyph.kt, Buttons.kt, Artwork.kt, SlideDrawer.kt, SeekBar.kt; §6.4
- main-1 §1.3 seekBar; index: seeking, seekBar
- main-2 §1.3 (placeholders); index: placeholder, tinted, artwork(Track)
- main-4 §1.16.1 SlideDrawer; index: SlideDrawer and all its members (panel, width, side, gone, slop, downX, downY, startShift, dragging, closing, velocity, constructors, shift, settle, open, close, onInterceptTouchEvent, onTouchEvent, performClick)
- main-5 §1.13, glyphResource table, Glyph.onDraw; index: rule, pill, button, icon, glyphResource, Glyph and its members

## Brief

Build the composables of architecture §5.12 that live in Glyph.kt, Buttons.kt, Artwork.kt, SeekBar.kt and SlideDrawer.kt with exactly those signatures and the looks of the spec sections named beside them. Glyph: sizes, strong / weak colour rule, filled circle, active dot, repeat_one, content description, Button role; it reads SonoraTheme.palette, so it needs no night flag; glyphResource as the table of main-5 §1.13; AvatarGlyph; TintedIcon. Pill, PillButton, Rule. TrackArtwork / UrlArtwork: AndroidView(ImageView) over ArtworkLoader with onReset, ArtPlaceholder beneath (§6.4). SlideDrawer: scrim, slide in, drag and fling to close, tap outside, same thresholds as the old class. SeekBar: shows the finger while dragged, seeks on release, otherwise follows PlaybackProgress.now() in its own loop. Uses only contracts; no ViewModel of its own. (The first design had all ten component files in this package; Dialogs / Menus / SettingRows and Cards / Page are now components-dialogs and components-pages.)
