# Building Spiral for Android from source

Spiral is a fork of [Element X Android](https://github.com/element-hq/element-x-android).
The app is built from this repository and one other of Spiral's, the
Interactive Posts runtime, checked out beside it. Clone both at the tags
`SOURCES.md` names for the release you are building:

```sh
git clone https://github.com/spiral-group/android
git clone https://github.com/spiral-group/spiral-app-shell
git -C android checkout <the android tag in SOURCES.md>
git -C spiral-app-shell checkout <the spiral-app-shell tag in SOURCES.md>
```

The app reads `../spiral-app-shell/ios/Sources/dist` and
`../spiral-app-shell/android/assets`, both committed there, so the runtime
needs no Node.js to build. To keep it elsewhere, pass
`-Pspiral.shellRoot=<directory>`.

Spiral's other components are downloaded by Gradle: the Matrix SDK
(`org.matrix.rustcomponents:sdk-android`) from the releases of
`https://github.com/spiral-group/matrix-rust-components-kotlin`, the
LiveKit client (`io.livekit:livekit-android`) from the releases of
`https://github.com/spiral-group/client-sdk-android`, each at the exact
version `gradle/libs.versions.toml` pins and checked against the SHA-256
in `gradle/verification-metadata.xml`. Every other library comes from
Google's Maven repository, Maven Central and the repositories
`settings.gradle.kts` lists.

You do not need:

- **The `enterprise` submodule.** It is Element's, private, and stays as
  upstream has it; `gradle.properties` sets `element.enterprise=false`, so
  the build is the open one. Clone without `--recursive`.
- **Git LFS**, to build. LFS holds upstream's screenshots, documentation
  images and the media files of the `libraries/mediaupload/impl` tests;
  the build reads none of them. To run those tests, run `git lfs install`
  before cloning, or `git lfs pull` after (§ Tests). The tests' reference
  images are not part of the published source, Element's included; the
  test code that uses them stays.
- **Node.js or the design sources.** The generated colours, icons and
  strings are committed (`NOTICE`, § Generated files).

## Requirements

- JDK 21 (`JAVA_HOME`, or on the `PATH`). Gradle itself comes from the
  wrapper (`gradle/wrapper`, Gradle 9.9.4).
- The Android SDK, its location in `ANDROID_HOME` or as `sdk.dir` in
  `local.properties`, with:
  - the platform `android-37.1` and the build tools `37.0.0`;
  - the NDK `29.0.14206865` and CMake `4.1.2`, for the one native file of
    the posts host (`features/spiralpost/host/src/main/cpp`) and to strip
    the native libraries of a release build.

  For example: `sdkmanager "platforms;android-37.1" "build-tools;37.0.0"
  "ndk;29.0.14206865" "cmake;4.1.2"`.
- Git: a release build writes the commit it was built from into the app
  (`git rev-parse`), so build in a clone, not in an unpacked archive.

## Build

```sh
cd android
./gradlew :app:assembleGplayRelease
```

This is the release build the Google Play variant is made from, signed with
the public debug key in `app/signature` and set to talk to Spiral's local
development server (`localhost`). The APKs, one per ABI and a universal
one, are in `app/build/outputs/apk/gplay/release/`.

The build that talks to Spiral's real server needs a signing key, because
the build refuses to sign it with the public debug key. Make one of your
own and pass it through the environment:

```sh
keytool -genkeypair -keystore my-upload.jks -alias upload -keyalg RSA -keysize 4096 -validity 10000
SPIRAL_ANDROID_UPLOAD_STOREFILE=$PWD/my-upload.jks \
SPIRAL_ANDROID_UPLOAD_STOREPASSWORD=<store password> \
SPIRAL_ANDROID_UPLOAD_KEYID=upload \
SPIRAL_ANDROID_UPLOAD_KEYPASSWORD=<key password> \
./gradlew :app:assembleGplayRelease -Dspiral.server=prod
```

`-Dspiral.server=staging` builds for Spiral's staging server the same way.
Google Play gets the same build as an app bundle,
`./gradlew :app:bundleGplayRelease -Dspiral.server=prod`, in
`app/build/outputs/bundle/gplayRelease/`. Your build differs from the
store's only in its signature: the store's is signed with Spiral's upload
key, which is not published.

## The two flavours

- **gplay**, the one on Google Play: push notifications arrive through
  Firebase Cloud Messaging, and it contains libraries of Google's that are
  not open source: Google Play services, Firebase's `firebase-iid-interop`,
  the Play Install Referrer and Play Age Signals (`NOTICE` lists them; the
  rest of Firebase Cloud Messaging is Apache-2.0).
- **fdroid**: the same app without Firebase, Google Play services, the
  Install Referrer, Age Signals or any other closed library of Google's (Google's open
  ones, such as AndroidX, stay in both). Push
  notifications arrive only through a UnifiedPush distributor the person
  installs; an invitation link opened before the app was installed is not
  carried across the install (the Install Referrer); the map's "my
  location" uses Android's own location service instead of Google Play
  services'; nobody is asked to share their age, since there is no store to
  ask. Build it with `./gradlew :app:assembleFdroidRelease`, with the
  same `-Dspiral.server` and signing as above.

## Building the components from source too

- **The Matrix SDK.** Clone `matrix-rust-sdk` at the commit the
  `PROVENANCE.json` of the `matrix-rust-components-kotlin` release names,
  on a branch (`git switch -c build <commit>`: the build script refuses a
  detached checkout), and `matrix-rust-components-kotlin` at that release's
  tag. With the Rust toolchain, Android NDK and `cargo-ndk` versions that `PROVENANCE.json`
  records:

  ```sh
  cd matrix-rust-components-kotlin
  RUSTUP_TOOLCHAIN=<rustc version> ANDROID_NDK_HOME=<NDK directory> \
    Tools/Release/build-release.sh <version> <the matrix-rust-sdk checkout>
  ```

  It builds the library into `build/dist/sdk-<version>`. Then build the
  app with `-Pspiral.sdkRepository=<that build/dist>
  -Pspiral.livekitRepository=github`.
- **LiveKit.** Clone `client-sdk-android` on its branch, whose head is
  the release's tag (the build script refuses a detached checkout), and
  fetch its `protocol` submodule from LiveKit: `.gitmodules` names it
  relative to the repository, which from Spiral's fork points to a
  repository that doesn't exist.

  ```sh
  git clone --branch spiral/2.32.0 https://github.com/spiral-group/client-sdk-android
  cd client-sdk-android
  git config submodule.protocol.url https://github.com/livekit/protocol.git
  git submodule update --init
  Tools/Release/build-dist.sh
  ```

  It builds the library into `build/dist/v<version>`. Pass `build/dist`
  as `-Pspiral.livekitRepository=<directory>`.

A library you build yourself has a different SHA-256 from the published
one unless the build reproduces it byte for byte, so Gradle's dependency
verification refuses it until you write its sum into
`gradle/verification-metadata.xml`.

## Tests

```sh
./gradlew test
```

The screenshot tests compare each screen with a recorded image. Those
images are not part of the published source, so in this tree such a test
has nothing to compare against and fails until you record the images
(`./gradlew recordPaparazziDebug`).

The tests of `libraries/mediaupload/impl`
(`AndroidMediaPreProcessorTest`) read media files kept in Git LFS
(`libraries/mediaupload/impl/src/test/assets`); without `git lfs pull`
they fail. No other test needs LFS.

The tests of `tests/spiral-ui` ask git which files differ from Element's
tag this tree is on (`UPSTREAM` in `A11yRules.kt`), so they need a clone
that has that tag: a full `git clone` does, a shallow clone or a
downloaded archive doesn't.
