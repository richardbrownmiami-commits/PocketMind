# Add narrowly scoped keep rules as app features are introduced.

# PdfBox-Android treats JP2Android as an optional decoder. PocketMind does not
# bundle it, so JPX images remain unsupported while normal PDF text extraction
# continues to work. Suppress only the absent optional decoder reference.
-dontwarn com.gemalto.jp2.**
