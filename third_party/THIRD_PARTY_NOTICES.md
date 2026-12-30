# Third-party notices

## Gander format-routing adaptation

PocketMind's initial document-format routing in
`app/src/main/java/com/pocketmind/documents/DocumentKind.kt` is adapted from
Gander's `FileKind.kt`.

- Project: https://github.com/mokshablr/gander
- Source file: https://github.com/mokshablr/gander/blob/main/app/src/main/java/com/arjun/gander/FileKind.kt
- Upstream commit inspected: `f795c0117c14ac63db6d92f4d6a4933ea2daada4`
- Copyright: Copyright (c) 2026 Arjun Maniyani
- Licence: MIT; full notice is in `third_party/licenses/GANDER-MIT.txt`

The document reader in this first PocketMind stage is implemented with Android's
platform `PdfRenderer` and Storage Access Framework. Gander's bundled WebView
renderers and their separate third-party licences have **not** been copied into
PocketMind in this stage.


## RTF reader

PocketMind includes a small in-house bounded RTF text extractor in `RtfDocumentReader.kt`. It has no third-party runtime dependency and normalizes formatting to text; embedded images and exact page layout are not rendered.
