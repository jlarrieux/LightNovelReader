# tts-job-client Specification (Delta)

## Purpose
Extends the tts-job-client spec with offline queue integration: connectivity-aware submit routing, queue lifecycle management, and the getOfflineQueue() access path.

## Requirements

### Requirement: Connectivity-aware submit routing
submitAndPoll() SHALL check TtsOfflineQueue.getConnectivityState() before submitting. If state is not CONNECTED, the entry SHALL be enqueued to the offline queue instead of POSTing. If state IS CONNECTED and the POST fails with a **connection-level error** (IOException from OkHttp: connection refused, timeout, DNS failure — NOT HTTP error responses like 4xx/5xx), the entry SHALL be enqueued BEFORE calling notifySubmitFailed(). HTTP error responses (4xx, 5xx) are server-acknowledged failures — the entry is NOT enqueued, and the future completes exceptionally with the server error (existing error handling path). The enqueue result SHALL determine the CompletableFuture outcome: SUCCESS → TtsOfflineEnqueuedException, QUEUE_FULL → TtsQueueFullException, IO_ERROR → IOException.

#### Scenario: Submit while offline — enqueue succeeds
- **WHEN** getConnectivityState() returns DISCONNECTED, PROBING, or BACKING_OFF, and enqueue returns SUCCESS
- **THEN** system returns a failed future with TtsOfflineEnqueuedException

#### Scenario: Submit while offline — queue full
- **WHEN** getConnectivityState() returns DISCONNECTED, PROBING, or BACKING_OFF, and enqueue returns QUEUE_FULL
- **THEN** system returns a failed future with TtsQueueFullException

#### Scenario: Submit while offline — I/O error
- **WHEN** getConnectivityState() returns DISCONNECTED, PROBING, or BACKING_OFF, and enqueue returns IO_ERROR
- **THEN** system returns a failed future with IOException

#### Scenario: Submit succeeds online
- **WHEN** getConnectivityState() returns CONNECTED and POST succeeds
- **THEN** system proceeds with existing online path (poll until terminal, download audio)

#### Scenario: Submit fails while CONNECTED — enqueue succeeds
- **WHEN** getConnectivityState() returns CONNECTED but POST throws connection-level IOException (not HTTP error response), and enqueue returns SUCCESS
- **THEN** system calls notifySubmitFailed() and returns a failed future with TtsOfflineEnqueuedException

#### Scenario: Submit fails while CONNECTED — queue full
- **WHEN** getConnectivityState() returns CONNECTED but POST throws connection-level IOException (not HTTP error response), and enqueue returns QUEUE_FULL
- **THEN** system calls notifySubmitFailed() and returns a failed future with TtsQueueFullException

#### Scenario: Submit fails while CONNECTED — I/O error
- **WHEN** getConnectivityState() returns CONNECTED but POST throws connection-level IOException (not HTTP error response), and enqueue returns IO_ERROR
- **THEN** system calls notifySubmitFailed() and returns a failed future with IOException

#### Scenario: Submit fails while CONNECTED — HTTP error (not enqueued)
- **WHEN** getConnectivityState() returns CONNECTED and POST returns HTTP 4xx or 5xx
- **THEN** system does NOT enqueue (server acknowledged the request); future completes exceptionally with server error; existing suggestFallback() handler applies

### Requirement: Queue lifecycle delegation
TtsJobClient SHALL expose startOfflineQueue(Context) and shutdownOfflineQueue() which delegate to TtsOfflineQueue.start() and shutdown(). cancelAll() SHALL NOT call shutdown — it only cancels active futures.

#### Scenario: cancelAll does not shutdown queue
- **WHEN** user navigates to next chapter and cancelAll() is called
- **THEN** active futures are cancelled but the offline queue continues monitoring connectivity

### Requirement: Queue instance access
TtsJobClient SHALL expose getOfflineQueue() returning the TtsOfflineQueue instance (created eagerly in constructor, never null). This is the access path for ReaderFragment to call addStateListener(), removeStateListener(), getState(), getQueuedCount().

#### Scenario: Fragment accesses queue UI APIs
- **WHEN** ReaderFragment needs to register a state listener
- **THEN** it calls TtsJobClient.getInstance(context).getOfflineQueue().addStateListener(listener)
