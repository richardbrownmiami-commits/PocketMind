# Testing

CI builds debug and minified release APKs, runs JVM tests for calculator precedence/error handling, explicit local date/time parsing, and sensitive-token redaction, then inspects the APK archive and fails if any native `lib/` directory is present.

Provider networking and public-web search/fetch are covered with MockWebServer tests. Room, notification/SMS/call permissions, and emulator permission flows are not yet covered. Web search requires a Brave or Tavily API key saved in Settings; keys are encrypted with Android Keystore. Fetch accepts public HTTPS HTML/plain-text pages only, rejects private/local hosts and redirects, and caps responses at 256 KB with extracted text capped at 10,000 characters. CI cannot prove OEM battery-kill behavior, actual ARMv7 performance, or real provider rate limits.

## Android 11 device checklist
1. Install the debug APK on an API 30 ARMv7 device.
2. Launch, rotate, background, and foreground the app.
3. Verify no sensitive permissions are requested before the corresponding feature exists.
4. Inspect memory and battery behavior on a 2–3 GB device.
