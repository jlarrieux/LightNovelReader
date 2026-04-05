# content-parsing Specification

## Purpose
Defines requirements for web parser content extraction, ensuring graceful handling of malformed HTML, empty elements, and site-specific parsing edge cases across supported novel websites.
## Requirements
### Requirement: WebParser handles empty element list gracefully
`WebParser.handleParsing()` SHALL check if the element list is empty before accessing index 0. If empty, it MUST return a user-facing error message ("Content not found — site layout may have changed") instead of throwing `IndexOutOfBoundsException`.

#### Scenario: Parser finds no matching elements
- **WHEN** `getElementsByClass()` returns an empty list (e.g., site layout changed)
- **THEN** `handleParsing()` returns an error message and does not crash

#### Scenario: Parser finds matching elements
- **WHEN** `getElementsByClass()` returns one or more elements
- **THEN** `handleParsing()` processes the first element normally

### Requirement: Dead code in parsers is removed
Unused methods (`saveAll()`, `getTextFromWeb()`) SHALL be deleted from the codebase.

#### Scenario: Dead code removal
- **WHEN** the codebase is searched for `saveAll()` and `getTextFromWeb()` method definitions
- **THEN** no definitions are found

### Requirement: Hard-coded FreeWebNovel synonyms removed
Hard-coded domain synonym lists for FreeWebNovel SHALL be replaced with the existing configurable synonym mechanism or removed if redundant.

#### Scenario: FreeWebNovel synonym handling
- **WHEN** a FreeWebNovel URL variant is encountered
- **THEN** it is resolved via the configurable synonym system, not hard-coded lists

