# Work package `components-dialogs`: Shared components: dialogs, menus, setting rows

Kind: foundation.
Working copy: `/home/user/kt-work/f-ui` (branch `kt/f-ui`).

Built before you and present in the working copy: contracts, components.

## Files you own

Paths under `app/src/main/kotlin/`. You may add more files inside directories that are wholly yours (a screen package owns its `ui/<dir>/`, `state/<dir>/`, `data/<dir>/`).

- `org/sonora/personal/ui/components/Dialogs.kt`
- `org/sonora/personal/ui/components/Menus.kt`
- `org/sonora/personal/ui/components/SettingRows.kt`

## Covers

- architecture.md §5.12 Dialogs.kt, Menus.kt, SettingRows.kt
- main-2 §1.8 askName, §1.21 menu mechanics; index: dropMenu, placeMenu, menuWindow, askName
- main-3 §1.1 rows, §1.6; index: menuRow, menuRule, choose
- main-4 §1.1.1, §1.1.2, §1.1.4, §1.7.2; index: field, dialog, evenButtons, valueIcon, valueLink, settingSection, settingGroup, settingRow, valueText, valueChevron, toggleSwitch, segmented, stepper

## Brief

Dialogs.kt, Menus.kt and SettingRows.kt of architecture §5.12, exact signatures. AppDialog: themed surface (main-4 §1.1.1), one row of equal-width buttons in the order negative, neutral, positive (evenButtons), `closes = false` keeps it open; ChoiceDialog (choose, main-3 §1.6), SingleChoiceDialog, MultiChoiceDialog, ConfirmDialog, NameDialog (askName: the trimmed text, only when it is not empty), FormField (field). Menus: Anchor / rememberAnchor / Modifier.anchor; DropMenu, the rounded scrollable card placed below its anchor or above when there is no room, inside the visible frame (placeMenu, menuWindow); MenuRow and MenuRule (main-3 §1.1); PopupList in place of the platform PopupMenu. Setting rows per main-4 §1.7.2: SettingSection, SettingGroup, SettingRow, ValueText / ValueChevron / ValueIcon / ValueLink, ToggleSwitch, Segmented, Stepper. Uses contracts and components (Pill, TintedIcon); no ViewModel.
