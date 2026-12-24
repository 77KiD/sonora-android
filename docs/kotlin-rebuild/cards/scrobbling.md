# Work package `scrobbling`: Scrobbling page and link dialog

Kind: screen package.
Working copy: `/home/user/kt-work/s-b` (branch `kt/s-b`).

Built before you and present in the working copy: the whole foundation (contracts, data layer, shared components, shell). Other screen packages may or may not be there; you never refer to their code (rule R9).

## Files you own

Paths under `app/src/main/kotlin/`. The directories these files are in (`ui/<dir>/`, `state/<dir>/`, `data/<dir>/`) are wholly yours: you may add more files inside them. The files listed must exist.

- `org/sonora/personal/ui/scrobbling/ScrobblingFeature.kt`
- `org/sonora/personal/ui/scrobbling/ScrobblingPage.kt`
- `org/sonora/personal/ui/scrobbling/ScrobbleConnectDialog.kt`
- `org/sonora/personal/state/scrobbling/ScrobblingViewModel.kt`
- `org/sonora/personal/data/scrobbling/ScrobblingRepository.kt`

## Covers

- main-3 §1.4, §1.5
- main-5 §4.6 row 994
- main-3 index: scrobbleDetail, scrobblingPage, scrobbleTyped, scrobbleFor, scrobbleConnect, scrobbleApproved (SCROBBLE_NAMES and scrobbleName come from contracts)

## Brief

`@Keep object ScrobblingFeature` offers Destination.Scrobbling (PageScaffold(refresh = false)). Page: the five service rows in the order of SCROBBLE_SERVICES, each named with scrobbleName(service) from contracts (never translated), with its detail, linked state and the switch on_<service>, and the per-source switches, built with SettingRow / ToggleSwitch. The link dialog of a service (fields by service, the button that links directly or opens ScrobbleLoginActivity through PlatformBridge.forResult and then trades the token as scrobbleApproved did; what was typed stays in the ViewModel while the approval page is open); failure toasts as in the spec. ScrobblingRepository (own data file) wraps Scrobbler and its prefs file.
