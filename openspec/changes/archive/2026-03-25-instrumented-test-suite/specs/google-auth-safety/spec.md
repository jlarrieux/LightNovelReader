# google-auth-safety Delta Specification

## ADDED Requirements

### Requirement: Testability seam for GoogleSignInClient
`CloudBackupManager` SHALL expose a `@VisibleForTesting void setGoogleSignInClientForTesting(GoogleSignInClient client)` method that allows tests to override the `googleSignInClient` field. This enables deterministic testing of the null-client path on devices with Play Services present.

#### Scenario: Force null client for testing
- **WHEN** `setGoogleSignInClientForTesting(null)` is called on a CloudBackupManager instance
- **THEN** `getSignInClient()` returns null regardless of Play Services availability

#### Scenario: Force non-null client for testing
- **WHEN** `setGoogleSignInClientForTesting(mockClient)` is called on a CloudBackupManager instance
- **THEN** `getSignInClient()` returns the provided mock client
