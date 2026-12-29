# Spiral's look and words on Element's app

Everything here is generated from Spiral's other repos, checked out beside this one, and committed. `--check` writes
nothing and exits 1 when a file's content is behind its source. Each header names the source's commit, as `git describe`
gives it, when the content last changed; uncommitted changes in a source are refused. `icon-rasters.json` has the hashes
that let `--check` cover the images without rsvg-convert and cwebp.

| Tool | Source | Writes |
|---|---|---|
| `gen-spiral-android.mjs` | `compound-design-tokens` (our fork), `agent-brand-assets/tokens` | `libraries/compound/.../tokens/spiral/generated` |
| `gen-spiral-icon.mjs` (`--raster` for images) | `agent-brand-assets/ios`, `agent-x-ios`'s asset catalog | `appicon/spiral`, `ic_notification`, `spiral_logo`, `ic_spiral_*`, `spiral_spark*` |
| `strings/ios_to_android.py` | `agent-x-ios` strings | `libraries/spiral-strings`, `app/src/main/res/values*/spiral_overrides.xml` |
| `icons-map.json` | `SpiralSymbols.swift` on iOS | nothing: the proposal for Material Symbols (AD3) |

Tests: `python3 tools/spiral/strings/test_ios_to_android.py`.

## Colours

Element's generated tokens (`tokens/generated`) stay as upstream has them, so an upstream token import can't conflict.
The theme reads Spiral's instead: the files that name `compoundColorsLight/Dark` or `Light/DarkColorTokens` import
Spiral's under those names (`grep -rn "AGENT-PLATFORM: Spiral's palette"`). `SemanticColorsLightDark.default`, what
`EnterpriseService.semanticColorsFlow` returns, is Spiral's too. After an upstream sync `KonsistSpiralPaletteTest` fails
on a new use of Element's palette, which needs the same import.

Nothing selects the high-contrast tokens, upstream's or ours, so they aren't generated. If that comes, the hook is
`semanticColorsFlow` of the identity module's `EnterpriseService`: a second pair beside `SemanticColorsLightDark.default`.

Spiral's own roles: `ElementTheme.spiralColors`, `SpiralRadius`, `SpiralAvatarSize`.

### Contrast

Floors: text 4.5:1, an icon's and a control's edge 3:1. Measured on the generated values.

Decided (2026-11-25), on Android only, the brand and iOS unchanged: `ANDROID` in `gen-spiral-android.mjs`, which
refuses a value that reads under its floor on a ground it is drawn on.

| Token | Fork | Android | Reads |
|---|---|---|---|
| `borderInteractivePrimary` light | `#C7C7CC` 1.68 | `#8E8E93` | 3.26 on white (canvas, sheets, dialogs, `bgSubtlePrimary`). On `#F2F2F7` it would read 2.92: nothing draws it there in light |
| `borderInteractivePrimary` dark | `#545456` 2.78 | `#757577` | 4.57 on black, 3.70 on `#1C1C1E`, 3.03 on `#2C2C2E` |
| `iconTertiary` light | `#98989F` 2.87 | `#8B8B90` | 3.39 on white, 3.04 on `#F2F2F7` (the search field). Dark keeps `#8E8E93`: 6.44, 5.22, 4.27 |

Decided (2026-11-29, every platform): the brand and the fork moved two colours, and
Android reads them through the generator, not through `ANDROID`. Light green 900 (`textSuccessPrimary`,
`textActionSuccess`, `iconSuccessPrimary`, `bgSuccessRest`, `borderSuccessPrimary`, Spiral's `successFill`) `#2D8659` →
`#2A7D53`: 4.53 on `#F2F2F7`, 5.05 on white. Dark red 1100 (`textCriticalPrimary`, `iconCriticalPrimary`) `#E06060` →
`#E57B7B`: 4.54 on the incoming bubble `#323234`, 4.94 on `#2C2C2E`; dark red 1000 (`bgCriticalHovered`,
`borderCriticalHovered`) `#D95353` → `#DB6060`. Source: `compound-design-tokens`
from `v11.3.1-spiral.5` on.

Open. The values are iOS's too; the right column is what Android could use, and nothing of it is applied. «Bubbles» are
Element's own grey ones; they go with the chat screens (own: white on `ownBubble` 4.81:1).

| Token | Today | Reads | Could be, on Android |
|---|---|---|---|
| `borderInteractiveSecondary` | light `#CACACE`, dark `#48484A` | the search field's edge, on its own fill: 1.46 on `#F2F2F7`, 1.53 on `#2C2C2E` (1.63, 2.30 on the canvas) | nothing while the fill and the icon show the field; else `#8B8B90`, `#757577` |
| `textWarningPrimary` light | `#2E6BE6` | 4.81 on the canvas, 4.31 on `#F2F2F7` | `#2A61CF` 5.07 on `#F2F2F7`, 4.81 on the own bubble |
| `textActionAccent`, `textWarningPrimary` dark | `#0A84FF` | 5.76 on black, 3.82 on `#2C2C2E`, 3.21 on the own bubble | `#4DA2FF` 5.26 on `#2C2C2E` (own bubble 4.42), `#6CB2FF` 5.26 on the own bubble |
| `textCriticalPrimary` dark | `#E57B7B` (2026-11-29) | passes on the screens and the incoming bubble; under 4.5 on the own bubble | `#FFAEA4` (Red1200), if text in red ever sits on the own bubble |
| `borderCriticalPrimary` dark | `#D14545` | passes on the screens, 2.83 and 2.59 on the bubbles | nothing, if bubbles take Spiral's fills |
| `textSuccessPrimary`, `textActionSuccess` light | `#2A7D53` (2026-11-29) | passes on the screens and the incoming bubble; under 4.5 on the own bubble | `#287950` 4.53 on the own bubble, if green text ever sits there |
| `textSecondary` light | `#6C6C70` | 4.44 on the own bubble; passes elsewhere | nothing, if bubbles take Spiral's fills |

Every other text, icon, badge and avatar pair measured passes. Filled blue and red under white read 4.81 and 4.52.

## Strings

iOS's `Untranslated.strings` and `.stringsdict` are the source of every Spiral string; never edit the generated files.
The keys are iOS's: `SpiralStrings.screen_home_tab_agents` is `L10n.screenHomeTabAgents`. A module that shows one depends on
`projects.libraries.spiralStrings`. A plural with two variables becomes two plurals and a joining string
(`screen_feed_shared_partly`, `_sent`, `_failed`).

`$android` in `strings/overrides.json`: Spiral's strings that only fit an iPhone, or are untrue on Android, in Android's
words; a language without them falls back to English until it is translated, or keeps iOS's words with `"$others": "ios"`.
`$android_only`: the texts of what iOS has no place for, the notification channels' names included: no module keeps a
hand-written string file of its own. Every language has both lists' words since 2026-12-16 (the Feed's «… ago» are English on
purpose: the other languages take the system's). A new text may start in English and Ukrainian; the script then prints
«not in every language yet» with its name, and it is translated before a release.

`$copies`: Element's strings that Spiral shows from a module that doesn't have them, copied as
`spiral_<name>`, with iOS's words in a language whose table has the key. `$copies_from`: the release to copy one from that upstream has since deleted.

`$lost_since`: an older upstream release; a translation it had and upstream lost, its English unchanged, is put back into the
overrides, except where a rule of ours rewrites the string. A new loss needs a later release here, once the old ones are back.

The rest replaces Element's strings that name Element, through resources of the app module. Beside them go iOS's own words
for upstream's keys (ru, uk), which apply wherever Android uses the key. Reviewed on v26.12.3 (the one new string that names Element, `screen_labs_enable_native_calls`, belongs to the Labs flag Spiral removed); after an upstream sync, look again for `Element` in `src/main/res/values/*.xml`. Not replaced, as no Spiral
screen shows them while Element Pro's check and Element Classic's import stay out:

- `screen_change_server_error_element_pro_required_message`, `_title`
- `screen_missing_key_backup_open_element_classic`, `screen_missing_key_backup_step_1`
- `screen_server_confirmation_message_login_element_dot_io` (shown for element.io only)
- `screen_advanced_settings_element_call_base_url`, `_description` (developer options)

