## Corrections to approved artifacts

- Sealed artifact: Spec/specs/reading-position-sync/spec.md
  Incorrect statement: Bootstrap passes the selected trimmed string to NovelUrlExtractor.extractNovelBaseUrl() when deriving novel_url.
  Corrected statement: When deriving novel_url, bootstrap uses NovelUrlExtractor.extractRecognizedRoyalRoadNovelUrl() for URLs recognized as Royal Road and NovelUrlExtractor.extractNovelBaseUrl() for every other URL; current_chapter_url is the selected trimmed string. The change's spec delta carries this text since commit e8ca0bf.
