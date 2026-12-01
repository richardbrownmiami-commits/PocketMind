# CI and manual testing

CI checks compile/build, unit tests, and verifies that the APK has no `lib/` entries. API 30 emulator coverage is staged for subsequent milestones.

CI cannot prove OEM battery-kill behavior, real ARMv7 performance, or real provider rate limits. On-device manual checks: install APK, launch, navigate/rotate, check memory usage and background survival.
