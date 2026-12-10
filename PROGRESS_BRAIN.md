# Python brain migration progress

Branch: `python-brain`, based directly on `main` commit `1318263ce41652c680839a2e31f32404398376c9`.

## Foundation
- [x] Chaquopy 16.0.0 + Python 3.11; AGP 8.7.3 is within the documented 16.0.0 AGP 7.0–8.8 range; minSdk 24; armeabi-v7a only.
- [x] Isolated Python standard-library and SQLite ATTACH self-test.
- [x] Live Doctor baseline: URI-mode read-only Room attachment, schema/table checks, row counts, and a temporary unified events view; incomplete checks remain explicitly NOT_CHECKED.
- [x] No-key chat fallback: local chat and local tools do not require a hosted AI provider; provider keys are optional enhancements.
- [ ] Run the Doctor regression suite under CPython 3.11 and validate the updated Doctor on the physical phone.
- [x] CI reduced to one build-only debug APK workflow with stable personal debug signing and run-number versionCode.
- [ ] Build and upload app-debug.apk; CI is not phone verification.
- [ ] Run Settings > Doctor and Settings > Self-test on the Android 11 ARMv7 phone.

## Remaining migration
- [ ] Implement brain_api.py, Python skills, the 32-task catalog, schema_roles.json, SQL builder, and all UI API methods.
- [ ] Split capture.db (Room: notifications/SMS/calls only) from Python-owned brain.db; export/import legacy Room data with Python migrations.
- [ ] Replace Kotlin routing and SQL with the JSON-only Python API and narrow DeviceGateway.
- [ ] Implement confirmation, feedback, learning, privacy/redaction, reminders, alarms, timers, notes, calculator, and web knowledge in Python.
- [ ] Add the independent question bank/oracle, dry-run self-test fixtures, import guard, crash diagnostics, full Doctor checks, and report export.
- [ ] Re-read changed files and run sandbox Python checks before each change set.

## CI failure checklist
- No CI failures recorded for the build-only workflow yet.
