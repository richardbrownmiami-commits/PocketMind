# Python brain migration progress

Branch: `python-brain` (created from `main`).

## Gate 0 — Chaquopy runtime proof

- [x] Configure Chaquopy 16.0.0, Python 3.11, minSdk 24, and armeabi-v7a only.
- [x] Add an on-device Settings > Python + SQLite self-test for standard-library imports, read-only ATTACH, and PRAGMA query_only.
- [x] Add CPython regression coverage for the same probe.
- [ ] Build and inspect app-debug.apk; verify the Python probe is packaged and no non-ARMv7 ABI is present.
- [ ] Run Settings > Python + SQLite self-test on the Android 11 ARMv7 phone. Do not proceed with the database/brain migration unless sqlite3 ATTACH passes on-device.

## Migration checklist

- [ ] Implement brain_api.py and the Python-only skill package.
- [ ] Move capture.db to Room-owned notifications, sms, calls only; create Python-owned brain.db and versioned migrations.
- [ ] Port the task catalog/checker, schema introspection, parameterized SQL builder, event view, and conversation follow-ups.
- [ ] Implement Python confirmation state machine, reminders, alarms, timers, notes, calculator, feedback, learning, privacy/redaction, and knowledge routing.
- [ ] Replace Kotlin chat routing with the JSON-only Chaquopy UI API; keep Android shell effects behind DeviceGateway.
- [ ] Add the 300+ question bank, independent oracle, hard invariants, schema coverage, import guard, migration tests, and brain-report.md.
- [ ] Add Room export/migration and shell contract tests; verify capture.db schema parity.
- [ ] Add on-device Settings > Self-test using the same bank and isolated fake databases.
- [ ] Re-read every changed file and verify Chaquopy/Kotlin/Room signatures before each push.
- [ ] Build job green; inspect the debug APK and publish the CI artifact.

## CI failure checklist

(One checklist line will be added for each distinct CI failure.)
