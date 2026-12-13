## MODIFIED Requirements

### Requirement: Copy sessions cannot auto-advance through playback candidates
Before copy content loads, ReaderFragment SHALL invalidate fragment-owned candidate handoff and prefetch state and SHALL clear the playback-service candidate and service-owned prefetch. A copy load SHALL remain gated until the service is bound, the copy row ID is installed as the bound-reader identity, and the service confirms its candidate and prefetch clear. Reopening the same copy SHALL perform the clear as well. A canonical content load SHALL NOT wait for service binding or identity acknowledgement; until the service acknowledges canonical identity zero, that reader SHALL offer no automatic-advance candidate.

Every NextChapterCandidate SHALL carry an immutable replayCopyId: zero identifies a canonical candidate and a positive row ID identifies a replay-copy candidate. An unset service identity is distinct from canonical identity zero, and negative IDs are invalid. A reader-handed candidate SHALL be accepted only when its ID equals both the explicitly installed bound-reader identity and the identity of the playback session currently producing audio. A service-owned prefetch candidate offered after reader unbind SHALL inherit the ID of the candidate that actually started playing and SHALL match the retained bound-reader identity and current playback-session identity. A chapter URL, title, or host SHALL NOT establish copy identity.

When the bound-reader identity changes, the service SHALL clear its accepted candidate, pending position candidate, and service-owned prefetch before adopting the new identity. This SHALL apply symmetrically to canonical-to-copy, copy-to-canonical, and copy-to-copy switches, including when the source and next chapter URLs are equal. A candidate for one identity SHALL NOT be accepted, advanced, or saved under another. Reader unbind or view destruction SHALL release only reader-owned handoff and prefetch work; it SHALL NOT clear the service identities or cancel service-owned prefetch.

After an accepted candidate reports that playback actually started, the service SHALL save a positive replayCopyId only through NovelDatabaseHelper.saveReplayCopyPosition using that row ID, the candidate chapter URL and label, timestamp, and neighbor links. A zero affected-row result SHALL emit a log line and return as a no-op; it SHALL NOT fall back to the canonical save, and copy-row deletion while audio is playing SHALL not crash or save another row. A copy-bound advance SHALL never call ReadingPositionRepository.saveReadingPosition or ReadingPositionSyncClient, access shared position files, update the canonical row or its notes, send a server position update, or trigger cloud/Drive backup. A zero replayCopyId SHALL retain the existing canonical ReadingPositionRepository save behavior unchanged. Preparation, candidate delivery, or a play request alone SHALL NOT save an advanced position.

The existing service-owned prefetch SHALL continue to follow only one direct next link after an accepted auto-advance actually starts playing. It SHALL propagate the playing candidate's replayCopyId to every candidate it creates inside a copy session and SHALL retain the existing cache confirmation, generation, cancellation, and stop-path limits. It SHALL add no server call kind, queue, or setting. This SHALL NOT change the database schema or version, ReadingPositionRepository, reading-position or bootstrap sync, backup/export code, or the paused auto-play seek/skip/timed-sleep behavior; queued prefetch S2 remains out of scope. The copy reader SHALL remain on its loaded chapter when audio advances. The existing notification title lookup remains canonical-only by chapter URL; showing the canonical title for a replay copy is acceptable, with the existing Light Novel Reader fallback.

Manual playback of the loaded chapter SHALL remain available and SHALL use the existing shared cache identity of chapter URL, chapter text, and voice; no replay-specific audio cache key is introduced.

JVM tests SHALL exercise identity acceptance, identity-switch ordering, and save-branch decisions through production seams. The server2 JVM suite does not execute the real playback service, the actual SQLite copy-row save, or screen-off listening; phone checks alone cover those behaviors. The README and handoffs SHALL state this limit and SHALL NOT claim that the server2 suite verified those behaviors.

#### Scenario: Copy starts while a playback candidate exists
- **WHEN** a replay copy is opened while fragment or playback-service candidate state exists
- **THEN** copy content loading waits until that candidate state is invalidated and cleared and the service acknowledges the copy identity
- **AND** a late reader or service-prefetch candidate is rejected unless its replayCopyId matches both the installed copy identity and the current playback-session identity

#### Scenario: Play a chapter manually in a copy session
- **WHEN** the user manually plays the loaded chapter in a replay copy
- **THEN** playback remains available and uses the same URL, text, and voice cache identity as the canonical session
- **AND** after a matching next candidate actually starts playing, the service may auto-advance and saves that advanced position only to the copy row by ID

#### Scenario: A deleted copy row makes an auto-advance save a logged no-op
- **WHEN** a copy-bound candidate starts playing after its replay row has been deleted
- **THEN** saveReplayCopyPosition reports zero affected rows
- **AND** the service logs the no-op, does not call the canonical repository, and does not crash

#### Scenario: Copy playback rejects a canonical candidate for the same chapter URL
- **WHEN** a replay copy is playing and a canonical candidate names the same source chapter URL
- **THEN** the service rejects the candidate because its ID does not match both copy identities
- **AND** it does not advance or save position through that candidate

#### Scenario: Canonical playback rejects a copy candidate for the same chapter URL
- **WHEN** canonical playback is active and a positive-ID copy candidate names the same source chapter URL
- **THEN** the service rejects the candidate because its ID does not match both canonical identities
- **AND** it does not advance or save position through that candidate

#### Scenario: Copy playback rejects another copy candidate for the same chapter URL
- **WHEN** copy A is playing and a candidate carrying copy B's row ID names the same source chapter URL
- **THEN** the service rejects the candidate because its ID does not match both copy A identities
- **AND** it does not advance or save position through that candidate

#### Scenario: Opening another identity does not relabel current audio
- **WHEN** a different reader identity opens while audio is still playing
- **THEN** the service clears the old candidate and prefetch before installing the new bound-reader identity
- **AND** the playing-session identity remains with the audio already playing until a new manual play request or accepted candidate actually starts

#### Scenario: Unbinding preserves the service-owned copy chain
- **WHEN** a reader unbinds after a copy-bound candidate has started and the service owns its next-chapter prefetch
- **THEN** unbinding releases reader-owned work only and retains both service identities and the service-prefetch generation
- **AND** a service-owned candidate with the inherited matching identity remains eligible without a live reader

#### Scenario: Report the phone-only playback verification boundary
- **WHEN** the server2 JVM suite reports replay-copy playback coverage
- **THEN** it reports only the production decisions and JVM seams it exercised
- **AND** it states that the real playback service, actual SQLite copy-row save, and screen-off listening are covered only by phone checks

## REMOVED Requirements

<!-- archive-guard:superseded-sentence-v1 {"requirement":"Copy sessions cannot auto-advance through playback candidates","scenario":null,"sentence":"Before copy content loads, the reader SHALL invalidate fragment-owned candidate handoff and prefetch state and SHALL clear any playback-service next chapter candidate.","replacement":"Before copy content loads, ReaderFragment SHALL invalidate fragment-owned candidate handoff and prefetch state and SHALL clear the playback-service candidate and service-owned prefetch."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Copy sessions cannot auto-advance through playback candidates","scenario":null,"sentence":"If the service is not yet bound, the reader SHALL defer copy loading until binding succeeds and the service candidate has been cleared.","replacement":"A copy load SHALL remain gated until the service is bound, the copy row ID is installed as the bound-reader identity, and the service confirms its candidate and prefetch clear."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Copy sessions cannot auto-advance through playback candidates","scenario":null,"sentence":"During the copy session, the reader SHALL NOT request or deliver a next-chapter candidate, accept a candidate callback, or deliver a pending candidate to the playback service.","replacement":"A reader-handed candidate SHALL be accepted only when its ID equals both the explicitly installed bound-reader identity and the identity of the playback session currently producing audio."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Copy sessions cannot auto-advance through playback candidates","scenario":null,"sentence":"Therefore the service SHALL not accept an auto-advance candidate or write an automatically advanced position for copy playback in this slice.","replacement":"After an accepted candidate reports that playback actually started, the service SHALL save a positive replayCopyId only through NovelDatabaseHelper.saveReplayCopyPosition using that row ID, the candidate chapter URL and label, timestamp, and neighbor links."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Copy sessions cannot auto-advance through playback candidates","scenario":"Copy starts while a playback candidate exists","sentence":"- **THEN** copy content loading waits until that candidate state is invalidated and cleared","replacement":"- **THEN** copy content loading waits until that candidate state is invalidated and cleared and the service acknowledges the copy identity"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Copy sessions cannot auto-advance through playback candidates","scenario":"Copy starts while a playback candidate exists","sentence":"- **AND** a late fragment or service prefetch callback cannot install a candidate for the copy","replacement":"- **AND** a late reader or service-prefetch candidate is rejected unless its replayCopyId matches both the installed copy identity and the current playback-session identity"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Copy sessions cannot auto-advance through playback candidates","scenario":"Play a chapter manually in a copy session","sentence":"- **AND** manual playback does not auto-advance or write a reading position through the playback service","replacement":"- **AND** after a matching next candidate actually starts playing, the service may auto-advance and saves that advanced position only to the copy row by ID"} -->
