# network-performance Delta Specification

## ADDED Requirements

### Requirement: URLHandler singleton reset hook for test isolation
`URLHandler` SHALL expose a `@VisibleForTesting static void resetForTesting()` method that nulls the static `OkHttpClient` instance. This method MUST NOT be called in production code.

#### Scenario: URLHandler reset returns fresh client
- **WHEN** `URLHandler.resetForTesting()` is called followed by a request
- **THEN** a new `OkHttpClient` instance is created for subsequent requests
