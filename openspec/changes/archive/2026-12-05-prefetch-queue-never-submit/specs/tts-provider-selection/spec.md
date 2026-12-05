## MODIFIED Requirements

### Requirement: Automatic fallback to Voice Aloud Reader
The system SHALL automatically suggest Voice Aloud Reader for S1-mini availability failures and terminal failures from remaining client operations when the failure is eligible for the existing provider-fallback flow. The current app creates no TTS jobs, so submission, polling, and download failures SHALL NOT be current-app fallback conditions. Errors from pre-upgrade in-flight job reconciliation remain queue states and do not trigger this fallback prompt. A TtsNotReadyException from the pre-render-only Play path is not a fallback condition: offline state, any pre-rendered miss reason, or a lookup connectivity failure SHALL show "not ready yet" without a provider prompt. The fallback suggestion SHALL be presented as a toast/dialog asking the user if they want to use Voice Aloud Reader instead.

#### Scenario: Play is not ready because audio is unavailable
- **WHEN** Play has no cached audio and the client reports offline, any pre-rendered miss reason, or a lookup connectivity failure
- **THEN** the UI shows "not ready yet" and does not suggest Voice Aloud Reader

#### Scenario: No fallback prompt for legacy in-flight job errors
- **WHEN** reconciliation reports a pre-upgrade job as failed, canceled, or unknown
- **THEN** the queue reports its `ERROR` state without suggesting Voice Aloud Reader

#### Scenario: Fallback not suggested on transient errors
- **WHEN** a remaining client operation encounters a transient error that it will retry
- **THEN** the system does NOT suggest Voice Aloud Reader while that retry remains active

## REMOVED Requirements

<!-- archive-guard:removed-scenario-v1 {"requirement":"Automatic fallback to Voice Aloud Reader","scenario":"Job fails terminally"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Automatic fallback to Voice Aloud Reader","scenario":null,"sentence":"The system SHALL automatically suggest Voice Aloud Reader for S1-mini availability failures and terminal client or job failures when the failure is eligible for the existing provider-fallback flow.","replacement":"The system SHALL automatically suggest Voice Aloud Reader for S1-mini availability failures and terminal failures from remaining client operations when the failure is eligible for the existing provider-fallback flow."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Automatic fallback to Voice Aloud Reader","scenario":"Fallback not suggested on transient errors","sentence":"- **WHEN** polling encounters transient 5xx errors that are being retried","replacement":"- **WHEN** a remaining client operation encounters a transient error that it will retry"} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Automatic fallback to Voice Aloud Reader","scenario":"Fallback not suggested on transient errors","sentence":"- **THEN** system does NOT suggest Voice Aloud Reader — polling continues with backoff","replacement":"- **THEN** the system does NOT suggest Voice Aloud Reader while that retry remains active"} -->
