# PocketMind

Android 11/API 30, pure Kotlin foundation targeting ARMv7-class devices without ABI filters or native libraries.

## CI build
GitHub Actions builds and tests debug APKs. Download the APK from workflow artifacts.

## Phone installation
1. Download `app-debug.apk` from Actions artifacts.
2. Transfer to your Android 11 phone.
3. Allow installation from your file manager and install.

Step 1 is the app skeleton. Provider integration, tools, ingestion and safety layers follow in staged commits.
