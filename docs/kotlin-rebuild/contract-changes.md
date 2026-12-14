# The contract files against architecture section 5

The contract files compile exactly as section 5.1-5.11 declares them: no public name, parameter, type or default
was changed. What a builder should know beyond the text:

1. `firstArtist(text)` and `albumKey(...)` follow the old Java, not the wording of the specs: they trim as Java's
   `String.trim()` does (characters up to U+0020 only) and `firstArtist` cuts at the first `", "` only when it is
   not at the very start. Whoever groups by album or first artist calls these two functions and never writes its
   own `.trim()` or split, so that keys stored by the old build still match.
2. `traditionalLyrics(...)` takes a locale whose default is `Locale.getDefault()`. The old code read the locale
   of the ACTIVITY's configuration, which below Android 13 is the language chosen in the app. A caller that has
   a window passes its configuration's first locale (`LocalConfiguration.current.locales[0]`).
3. `UiText.resolve` with no arguments calls `getString(id)` without a format pass; with arguments
   `getString(id, args)`.
4. `Destination.of(id)` knows every page that needs no argument plus the aliases `explore` and `subscriptions`;
   `detail`, `genre` and unknown names give null.
5. `SonoraTypography` has only two weights (Inter Regular and SemiBold). Use `AppType.text(size, semibold)` for
   every text whose size the spec gives; do not rely on a Material style's weight.
6. In Kotlin, `"x".trim()` is not Java's `trim()`. Where the old Java trimmed a text that is stored, compared or
   sent (a name typed by the user, an address, a code), write `trim { it <= ' ' }`.
