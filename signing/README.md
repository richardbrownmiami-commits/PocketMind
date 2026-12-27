# PocketMind development signing key

This password-protected JKS is for private development/testing builds only.
It is intentionally not a production credential. The repository workflow
contains the matching test password so CI can sign repeatable APK builds.

Alias: pocketmind-test
Store password: PMTest-Only-2026!Rotate-Before-Production
Key password: PMTest-Only-2026!Rotate-Before-Production

Do not publish APKs signed with this key as production releases. Generate a
new private keystore and move its credentials into protected GitHub Actions
secrets before any public distribution. Changing signing certificates later
requires uninstalling the test-signed app before installing the production one.
