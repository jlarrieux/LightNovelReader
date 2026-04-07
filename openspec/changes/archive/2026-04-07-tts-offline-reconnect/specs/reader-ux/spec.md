# reader-ux Specification (Delta)

## Purpose
Extends the reader-ux spec with offline TTS queue integration: removing the checkHealth() gate, handling offline-specific exceptions, and driving TTS status display from the queue state machine.

## Requirements

### Requirement: Speak flow bypasses checkHealth
onS1MiniSelected() SHALL call submitAndPoll() directly without calling checkHealth() first. The connectivity decision is owned by submitAndPoll() via getConnectivityState() (a volatile read, not a network call). checkHealth() remains available for other callers but is no longer in the speak flow path.

#### Scenario: Speak while server is unreachable
- **WHEN** user taps Speak and server is unreachable
- **THEN** submitAndPoll() enqueues offline and the .exceptionally() handler shows "Queued for when online" (not suggestFallback)

#### Scenario: Speak while server is available
- **WHEN** user taps Speak and server is reachable
- **THEN** submitAndPoll() POSTs directly to server without any pre-flight health check

### Requirement: Exception-type-specific error handling
The .exceptionally() handler in the speak flow SHALL check exception type: TtsOfflineEnqueuedException → show "Queued for when online", TtsQueueFullException → show "Too many chapters queued — connect to drain", other exceptions → show suggestFallback() as before.

#### Scenario: Offline enqueue shows queue message
- **WHEN** submitAndPoll() throws TtsOfflineEnqueuedException
- **THEN** UI shows "Queued for when online" instead of the fallback dialog

#### Scenario: Queue full shows capacity message
- **WHEN** submitAndPoll() throws TtsQueueFullException
- **THEN** UI shows "Too many chapters queued — connect to drain"

### Requirement: TTS status driven by StateListener
ReaderFragment SHALL register a TtsOfflineQueue.StateListener via client.getOfflineQueue().addStateListener() and also call getState(currentChapterUrl) for the active chapter. The listener receives (chapterUrl, TtsUiState) pairs and updates the UI. Listener SHALL be removed in onDestroyView() before shutdownOfflineQueue().

#### Scenario: Queued chapter shows status
- **WHEN** a chapter is in the offline queue
- **THEN** UI displays QUEUED state for that chapter

#### Scenario: Listener removed before shutdown
- **WHEN** onDestroyView() is called
- **THEN** removeStateListener() is called first, then shutdownOfflineQueue(), preventing callbacks during teardown

### Requirement: Offline queue lifecycle in fragment
onViewCreated() SHALL call startOfflineQueue(context). onDestroyView() SHALL call removeStateListener(), then shutdownOfflineQueue() alongside cancelAll().

#### Scenario: Queue starts with fragment
- **WHEN** ReaderFragment view is created
- **THEN** startOfflineQueue(context) is called to begin connectivity monitoring and crash recovery
