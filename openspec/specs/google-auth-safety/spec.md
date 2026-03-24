# google-auth-safety Specification

## Purpose
TBD - created by archiving change comprehensive-bug-fix-and-cleanup. Update Purpose after archive.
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

