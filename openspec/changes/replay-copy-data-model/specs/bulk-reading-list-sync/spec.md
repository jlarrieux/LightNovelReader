## ADDED Requirements

### Requirement: Replay-copy rows are excluded before bootstrap key derivation
`ReadingListBootstrapSync` SHALL exclude replay-copy rows before resolving a
chapter URL, deriving a server novel key, coalescing rows, checking the seeded
set, or dispatching a request. This rule SHALL apply even when a replay copy
has a valid chapter URL, because that URL derives the same server key as its
canonical novel. A replay-copy row SHALL neither create nor satisfy a seeded
entry. The canonical row remains eligible under the existing bootstrap rules.

#### Scenario: Only a replay copy is pending
- **WHEN** the reading-list bootstrap finds a replay-copy row with an otherwise valid chapter URL
- **THEN** it skips the row before URL resolution and server-key derivation
- **AND** it makes no sync request and adds no seeded-set entry for the copy

#### Scenario: Canonical and replay rows share a server key
- **WHEN** a canonical reading row and its replay copy have chapter URLs that derive the same server key
- **THEN** the replay row is excluded before grouping or seeded-set checks
- **AND** only the canonical row can contribute a bootstrap request or seeded-set entry
