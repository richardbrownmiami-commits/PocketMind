# Testing

CI builds debug and minified release APKs, runs JVM unit tests, and inspects the debug APK archive to fail if any native `lib/` directory is present.

This milestone does not yet test provider networking, ingestion, or emulator permission flows. CI cannot prove OEM battery-kill behavior, actual ARMv7 performance, or real provider rate limits. On-device checklist: install, launch, rotate, background/foreground, and inspect memory and battery behavior.
