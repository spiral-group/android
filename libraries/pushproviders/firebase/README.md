# Firebase

## Configuration

In order to make only this module know about Firebase, the plugin `com.google.gms.google-services` has been disabled from the `app` module.

Spiral (2026-12-01): there are no `firebase.xml` files and no `google-services.json`; the tree check of Spiral's private repository refuses a `firebase.xml`. Spiral's Firebase values (project `spiral-md`) are in `plugins/src/main/kotlin/config/SpiralServer.kt`: `SpiralFirebase` for the project, and each server's `firebaseAppId`, none for the dev stack. This module's `build.gradle.kts` writes them as `resValue`, under the names `FirebaseOptions` reads.
