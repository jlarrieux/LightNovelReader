# network-performance Specification

## Purpose
Defines requirements for network client performance and resource management, including OkHttpClient singleton usage, connection pooling, and timeout configuration.
## Requirements
### Requirement: OkHttpClient is a singleton
`URLHandler` SHALL use a single static `OkHttpClient` instance for all HTTP requests. The client MUST NOT be recreated per request.

#### Scenario: Multiple URL fetches reuse the same client
- **WHEN** `URLHandler.handleURL()` is called 10 times
- **THEN** all 10 calls use the same `OkHttpClient` instance

### Requirement: URLHandler singleton reset hook for test isolation
`URLHandler` SHALL expose a `@VisibleForTesting static void resetForTesting()` method that nulls the static `OkHttpClient` instance. This method MUST NOT be called in production code.

#### Scenario: URLHandler reset returns fresh client
- **WHEN** `URLHandler.resetForTesting()` is called followed by a request
- **THEN** a new `OkHttpClient` instance is created for subsequent requests

### Requirement: Debug HTML logging removed
The `System.out.println(doc)` call that logs the full parsed HTML document to stdout SHALL be deleted.

#### Scenario: Page loaded without stdout logging
- **WHEN** a novel page is fetched and parsed
- **THEN** the full HTML document is not printed to stdout/logcat

### Requirement: Unreferenced vector drawables removed
XML drawable files `a4.xml` and `_8abe6d3a57f4bf7ac7e7df0363b6b6b.xml` SHALL be deleted if confirmed unreferenced by layout files, code, or other resources.

#### Scenario: Unreferenced drawables removed
- **WHEN** the drawable resources are searched for references to `a4` and `_8abe6d3a57f4bf7ac7e7df0363b6b6b`
- **THEN** no references exist and the files have been deleted

