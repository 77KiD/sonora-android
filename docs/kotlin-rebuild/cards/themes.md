# Work package `themes`: Themes: strip, miniatures, variants, community browser, install dialog

Kind: screen package.
Working copy: `/home/user/kt-work/s-b` (branch `kt/s-b`).

Built before you and present in the working copy: the whole foundation (contracts, data layer, shared components, shell). Other screen packages may or may not be there; you never refer to their code (rule R9).

## Files you own

Paths under `app/src/main/kotlin/`. The directories these files are in (`ui/<dir>/`, `state/<dir>/`, `data/<dir>/`) are wholly yours: you may add more files inside them. The files listed must exist.

- `org/sonora/personal/ui/themes/ThemesFeature.kt`
- `org/sonora/personal/ui/themes/ThemeStrip.kt`
- `org/sonora/personal/ui/themes/ThemeMini.kt`
- `org/sonora/personal/ui/themes/ThemeBrowser.kt`
- `org/sonora/personal/ui/themes/ThemeOfferDialog.kt`
- `org/sonora/personal/state/themes/ThemesViewModel.kt`
- `org/sonora/personal/data/themes/ThemesRepository.kt`

## Covers

- main-4 §1.9.3, §1.9.4, §1.9.5, §1.9.6, §1.10, §1.11
- main-4 index: chooseTheme, preferred, themeStrip, themeCard, chooseVariant, deleteTheme, ThemeMini and its members, themeBrowser, exploreThemes, route, offerTheme

## Brief

`@Keep object ThemesFeature` offers Slot.ThemeStrip and Overlay.ThemeOffer(link). ThemeStrip: horizontal strip of theme cards (system, families bundled and installed, the '+' card), each a ThemeMini miniature drawn on a Canvas from raw palettes exactly as ThemeMini.mock / bar did (sliced when a family has several variants, border when selected), name under it; tap applies preferred(family) through ThemeRepository.choose, tapping the name opens chooseVariant (PopupList), long press on an installed family = deleteTheme confirmation; '+' opens the community browser: a full-screen dialog with a WebView (AndroidView) on the themes site whose navigation is decided by route(uri): install dialog for a theme link, stay in the WebView, or external browser. ThemeOffer(link): reads the link, shows the install-and-apply dialog, installs (Themes.install), then ThemeRepository.refresh() and choose(). ThemesRepository (own data file) maps Themes.Family / Variant / Offer to immutable models and wraps all / palette / readLink / install / remove. A theme change needs no rebuild; an open full screen player stays open (the old chooseTheme closed it first: open question).
