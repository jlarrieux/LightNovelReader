# google-auth-safety Specification

## Purpose
Defines requirements for Google Sign-In and Drive API safety, ensuring null-checked client usage, graceful auth failure handling, and safe credential lifecycle management.
## Requirements
### Requirement: Sign-in client null-checked before use
All call sites of `CloudBackupManager.getSignInClient()` SHALL check for null return before invoking methods on the client. If null, the app MUST show a Toast "Google Play Services not available" and skip the sign-in/sign-out action.

#### Scenario: Sign-in attempted on device with Play Services
- **WHEN** the user taps Sign In and `getSignInClient()` returns a non-null client
- **THEN** the sign-in intent is launched normally

#### Scenario: Sign-in attempted on device without Play Services
- **WHEN** the user taps Sign In and `getSignInClient()` returns null
- **THEN** a Toast "Google Play Services not available" is shown and no crash occurs

#### Scenario: Sign-out attempted on device without Play Services
- **WHEN** the user taps Sign Out and `getSignInClient()` returns null
- **THEN** a Toast "Google Play Services not available" is shown and no crash occurs

### Requirement: Testability seam for GoogleSignInClient
`CloudBackupManager` SHALL expose a `@VisibleForTesting void setGoogleSignInClientForTesting(GoogleSignInClient client)` method that allows tests to override the `googleSignInClient` field. This enables deterministic testing of the null-client path on devices with Play Services present.

#### Scenario: Force null client for testing
- **WHEN** `setGoogleSignInClientForTesting(null)` is called on a CloudBackupManager instance
- **THEN** `getSignInClient()` returns null regardless of Play Services availability

#### Scenario: Force non-null client for testing
- **WHEN** `setGoogleSignInClientForTesting(mockClient)` is called on a CloudBackupManager instance
- **THEN** `getSignInClient()` returns the provided mock client

