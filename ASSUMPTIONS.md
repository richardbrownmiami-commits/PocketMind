# Assumptions for approval

These are implementation choices not explicitly fixed by the request. Review and amend as needed.

1. Keep the existing application ID, versionCode/versionName, compileSdk 35, targetSdk 30, Compose UI, and existing Android permissions unless the migration requires a change.
2. Set minSdk to 24 because Chaquopy 16.0.0 requires API 24; the target phone remains Android 11/API 30.
3. Pin the Chaquopy Gradle plugin to 16.0.0, Python to 3.11, and ABI filters to armeabi-v7a only. Keep the existing AGP 8.7.3 and Gradle 8.10.2 because the Chaquopy 16.0.0 compatibility table includes AGP 8.7.
4. Use the system Python 3.11 supplied by actions/setup-python as Chaquopy buildPython; do not install pip packages.
5. Use app-private cache files only for the initial disposable SQLite compatibility probe. Production storage paths will be the two app-private database paths passed to Python by the shell.
6. Treat the SQLite probe as a hard migration gate: no brain.db migration or deletion of the existing Kotlin database/router until the real ARMv7 device self-test proves sqlite3 ATTACH and read-only behavior.
7. The user requested debug APK only; CI will stop assembling release APKs and will not run emulator, screenshot, store, or publication-signing jobs for this branch.
8. Preserve other branches and use their catalog/question-pipeline files only as read-only references; do not merge or update those branches.

9. Keep compileSdk 35, targetSdk 30, Java/Kotlin 17, and the existing application ID; minSdk is 24 for Chaquopy.
10. Use a personal debug-only JKS with fixed local-development passwords and commit its base64 encoding so CI APKs update the same installation. This key is not for publication or release signing.
11. Set versionCode from GITHUB_RUN_NUMBER in CI and use 2 for local builds.
12. The live Doctor opens the existing Room database read-only from Python as a temporary migration bridge. Dedicated capture.db separation and brain.db ownership remain pending.
13. Until DeviceGateway, permissions/importers, skills/catalog, and sample questions are connected, Doctor reports those checks as NOT_CHECKED and overall INCOMPLETE, never PASS.
