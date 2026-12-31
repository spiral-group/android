# Corresponding source

The Spiral Android app (`md.spiral.messenger`) is built from the sources
below. Each row names the public repository and, once the release is
tagged, the exact commit.

**Licences.** The app is a fork of Element X Android. Element's code,
including the Element files modified here, is licensed under the GNU Affero
General Public License v3.0 only. Spiral's own code is AGPL-3.0-or-later.
The app as a whole is distributed under AGPL-3.0-only. `NOTICE` says which
code is whose, and which Google libraries in the Google Play build are
neither Element's nor Spiral's. The other components keep their own
licences.

## Release: 1.0.0

Every row is checked against GitHub (`git ls-remote`) on the day the
release is published.

| Component | What it is | Licence | Source | Commit |
|---|---|---|---|---|
| android | the app, a fork of Element X Android at its tag `v26.11.1` (this repository) | AGPL-3.0-only (Element's code), AGPL-3.0-or-later (Spiral's) | `https://github.com/spiral-group/android`, tag `spiral/1.0.0-b4` | the commit that tag names (the store's 1.0.0, build 3; the earlier tags `spiral/1.0.0`, `spiral/1.0.0-b2` and `spiral/1.0.0-b3` were never in production) |
| matrix-rust-sdk | the Matrix client core, a fork of matrix-org/matrix-rust-sdk | Apache-2.0 | `https://github.com/spiral-group/matrix-rust-sdk`, branch `spiral/main` | `1174f206b2b7337ba0aa3fe1f37c6f705b025f8e`, the source of the Android library `26.11.17-spiral.37` |
| matrix-rust-components-kotlin | Kotlin bindings for the above, a fork of matrix-org/matrix-rust-components-kotlin; its release `sdk-26.11.17-spiral.37` carries `sdk-android-26.11.17-spiral.37.aar`, built from the commit above (its `PROVENANCE.json` names it) | Apache-2.0 | `https://github.com/spiral-group/matrix-rust-components-kotlin`, release `sdk-26.11.17-spiral.37` | `2a27b3fae75ad539718a316cfd57440ab140a717` (tag `sdk-26.11.17-spiral.37`); the release was built at its parent `ead0586f6f4fd1eacad602ceceb2c35857754151` (`componentsCommit` in its `PROVENANCE.json`) |
| client-sdk-android | the LiveKit client, a fork of livekit/client-sdk-android at its tag `v2.31.0`; its release `v2.31.0-spiral.7` carries `livekit-android-2.31.0-spiral.7`, built from the commit on the right (its `PROVENANCE.json` names it) | Apache-2.0 | `https://github.com/spiral-group/client-sdk-android`, branch `spiral/2.31.0`, release `v2.31.0-spiral.7` | the release was built at the public commit `6cf866fc3ee164bd11fe10eb139dbf1e980f0287` (tag `v2.31.0-spiral.7`) |
| compound-design-tokens | design tokens, a fork of element-hq/compound-design-tokens; the source of the colours generated into `libraries/compound` (their headers name `11.3.1-spiral.4` and `11.3.1-spiral.4-1-g53bd6e3a37be`, both in `11.3.1-spiral.5`) | AGPL-3.0-only | `https://github.com/spiral-group/compound-design-tokens`, tag `v11.3.1-spiral.5` (published with Spiral for iOS 1.0.4) | `39f2b57cb61950621654d84bc41fda36c674ee6e` |
| spiral-app-shell | the Interactive Posts runtime, Spiral's own; the app serves its `ios/Sources/dist` and `android/assets` to its posts | AGPL-3.0-or-later | `https://github.com/spiral-group/spiral-app-shell`, tag `1.2.0` | `281d30a9e37f0a1abf0a5a41e685ae8c1fc70fcd` |
| synapse | the Matrix homeserver the app talks to; not built into the app | AGPL-3.0-only | `SOURCES.md` of Spiral for iOS, § The server: `https://github.com/spiral-group/ios/blob/spiral/main/SOURCES.md#the-server` | the tag that section names |

The SDK and LiveKit libraries are downloaded from those GitHub releases by
version and checked against the SHA-256 sums in
`gradle/verification-metadata.xml` of the tagged commit. The other
libraries are fetched unchanged from their usual Maven repositories at the
versions `gradle/libs.versions.toml` pins. Settings > About > Open source
licenses in the app lists them with their licences.

## The server

The app talks to Spiral's Matrix homeserver, the same one as Spiral for
iOS. Its source is offered in the iOS app's `SOURCES.md`, § The server
(AGPL-3.0 §13), which stays current for every app build that links to it.

How to build from these: `BUILDING.md`.

To ask for the source of a build you received, write to
support@spiral.md.
