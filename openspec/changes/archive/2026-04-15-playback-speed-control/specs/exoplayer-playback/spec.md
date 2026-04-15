## ADDED Requirements

### Requirement: Playback speed clamp range and step
`TtsPlaybackService` SHALL expose:
- `public static final float MIN_SPEED = 0.5f`
- `public static final float MAX_SPEED = 3.0f`
- `public static final float DEFAULT_SPEED = 1.0f`
- `public static final float SPEED_STEP = 0.05f`

Any call to `setSpeed(float speed)` SHALL clamp its argument into `[MIN_SPEED, MAX_SPEED]` via `Math.max(MIN_SPEED, Math.min(MAX_SPEED, speed))` before applying it to ExoPlayer. The clamp SHALL also run inside `loadSpeed()` against the persisted value for defense in depth. `SPEED_STEP` is NOT enforced by the service — any float within the clamp range is a valid speed at the ExoPlayer layer; the step constant exists for UI-layer consumers (see `playback-ui`).

#### Scenario: setSpeed above the ceiling is clamped
- **WHEN** a caller invokes `service.setSpeed(3.5f)`
- **THEN** the internal `speed` field becomes `3.0f` and ExoPlayer is updated with `new PlaybackParameters(3.0f)`

#### Scenario: setSpeed below the floor is clamped
- **WHEN** a caller invokes `service.setSpeed(0.1f)`
- **THEN** the internal `speed` field becomes `0.5f` and ExoPlayer is updated with `new PlaybackParameters(0.5f)`

#### Scenario: setSpeed inside the range with an off-grid float
- **WHEN** a caller invokes `service.setSpeed(1.123f)` (not a multiple of `SPEED_STEP`)
- **THEN** the internal `speed` field becomes `1.123f` (not rounded), ExoPlayer is updated with `new PlaybackParameters(1.123f)`, and `service.getSpeed()` returns `1.123f`

#### Scenario: Persisted value above the legacy ceiling survives restart
- **WHEN** `setSpeed(2.75f)` is called and the process later restarts
- **THEN** `loadSpeed()` reads `2.75f` from `SharedPreferences("tts_config")["tts_playback_speed"]`, clamps it into `[0.5, 3.0]` (no change), and the service applies `2.75f` to ExoPlayer on the first playback start

### Requirement: Non-finite speed values default to DEFAULT_SPEED
`TtsPlaybackService.setSpeed(float)` SHALL check `Float.isNaN(speed) || Float.isInfinite(speed)` at entry; if either is true, it SHALL substitute `DEFAULT_SPEED` before applying the clamp. `loadSpeed()` SHALL perform the same check against the persisted value so a corrupted prefs entry cannot escape.

#### Scenario: NaN input defaults to 1.0x
- **WHEN** `service.setSpeed(Float.NaN)` is called
- **THEN** the internal `speed` field becomes `1.0f`, `new PlaybackParameters(1.0f)` is applied, and the persisted prefs entry is updated to `1.0f`

#### Scenario: Positive infinity input defaults to 1.0x
- **WHEN** `service.setSpeed(Float.POSITIVE_INFINITY)` is called
- **THEN** the internal `speed` field becomes `1.0f` (DEFAULT_SPEED, not MAX_SPEED — the substitution happens before the clamp)

#### Scenario: Corrupted persisted value defaults to 1.0x
- **WHEN** `SharedPreferences("tts_config")["tts_playback_speed"]` contains `Float.NaN` at `loadSpeed()` time
- **THEN** the service starts with speed `1.0f` and overwrites the prefs entry to `1.0f`

### Requirement: Canonical speed label formatter
`TtsPlaybackService` SHALL expose `public static String formatSpeed(float speed)` that produces a single-source-of-truth speed label. Any UI layer displaying the speed SHALL use this method.

Contract:
- If `Math.round(speed * 100f) % 10 == 0`, return `String.format(Locale.US, "%.1fx", speed)`.
- Otherwise, return `String.format(Locale.US, "%.2fx", speed)`.

Locale is always `Locale.US` so the decimal separator is `.` regardless of device locale, and the rendered width is stable across users.

#### Scenario: On-grid values render with one decimal
- **WHEN** `formatSpeed(0.5f)` / `formatSpeed(1.0f)` / `formatSpeed(2.7f)` / `formatSpeed(3.0f)` is called
- **THEN** the returned strings are exactly `"0.5x"` / `"1.0x"` / `"2.7x"` / `"3.0x"` respectively

#### Scenario: Off-grid values render with two decimals
- **WHEN** `formatSpeed(1.35f)` / `formatSpeed(2.75f)` is called
- **THEN** the returned strings are exactly `"1.35x"` / `"2.75x"` respectively

#### Scenario: Float drift in the third decimal snaps to the nearest branch
- **WHEN** `formatSpeed(1.0000001f)` is called (FP drift from an on-grid value)
- **THEN** `Math.round(100.00001f) == 100`, `100 % 10 == 0`, and the returned string is `"1.0x"` — the rule is tolerant of sub-cent FP error

#### Scenario: Decimal separator is always `.`
- **WHEN** `formatSpeed(1.5f)` is called on a device with a locale that uses `,` as decimal separator (e.g. `Locale.FRANCE`)
- **THEN** the returned string is still `"1.5x"` (Locale.US is hard-coded in the formatter)

## MODIFIED Requirements

### Requirement: Playback speed persistence
Speed SHALL be saved to `SharedPreferences("tts_config", "tts_playback_speed")` on every `setSpeed()` call. On service creation, speed is restored from SharedPreferences via `loadSpeed()`, which clamps into `[MIN_SPEED, MAX_SPEED]` and substitutes `DEFAULT_SPEED` for any non-finite value. Speed persists across chapter transitions within a session and across sessions. The persisted float is a raw speed value (not a step index) and MAY be any value in the clamp range — values stored by prior app versions that used a narrower ceiling (e.g. `2.0f`) remain valid and load unchanged; values stored by this or later versions MAY exceed the prior ceiling up to `3.0f`.

#### Scenario: Speed persists across app restart
- **WHEN** user sets speed to 1.5x, kills app, reopens, starts playback
- **THEN** playback starts at 1.5x

#### Scenario: Speed above legacy ceiling persists across app restart
- **WHEN** user sets speed to 2.75x via the picker, kills app, reopens, starts playback
- **THEN** playback starts at 2.75x (the widened `MAX_SPEED = 3.0f` accommodates the value)

#### Scenario: Legacy persisted value is unchanged by the ceiling widening
- **WHEN** a prefs file written by a prior app version contains `tts_playback_speed = 1.75f`
- **THEN** the current service loads `1.75f` unchanged and applies it to ExoPlayer
