# ui-theme Specification

## Purpose
Material 3 color / typography / shape tokens and the `LightNovelReaderTheme` composable that every Compose surface in the app consumes. Includes the system/light/dark mode resolution contract, dynamic-color policy, and the brand-seed fallback.

## Requirements

### Requirement: LightNovelReaderTheme composable is the single theme entry point

The app SHALL expose a single `@Composable fun LightNovelReaderTheme(themeMode: String?, content: @Composable () -> Unit)` function (package `com.jeannius.lightnovelreader.theme`, file `Theme.kt`) that every current and future Compose surface in the app wraps its root composable in. The function SHALL accept `themeMode` as a caller-provided nullable String parameter (NOT read internally from SharedPreferences) so callers retain control of source-of-truth. The parameter type is explicitly `String?` so `null` is a valid call-site value that the function handles without throwing.

Accepted non-null `themeMode` values are exactly `"system"`, `"light"`, `"dark"` (case-sensitive). Any other value — `null`, empty string, mis-cased (`"System"`, `"LIGHT"`), or any unrecognized string — SHALL be treated by `LightNovelReaderTheme` as `"system"` without throwing.

The function body SHALL invoke `androidx.compose.material3.MaterialTheme` with: the `ColorScheme` resolved per the "Theme color-scheme selection precedence" requirement below, the `AppTypography` instance from `Type.kt`, and the `AppShapes` instance from `Shape.kt`. It SHALL NOT read any mutable global state, SHALL NOT start coroutines, SHALL NOT access the filesystem or network.

#### Scenario: Valid themeMode renders MaterialTheme

- **WHEN** `LightNovelReaderTheme(themeMode = "light")` is composed with a trailing `content` lambda
- **THEN** the content is rendered under `MaterialTheme` with the light `ColorScheme`, `AppTypography`, and `AppShapes`

#### Scenario: Invalid themeMode falls back to system

- **WHEN** `LightNovelReaderTheme(themeMode = "Light")` (mis-cased) or `""` or any unrecognized string is composed
- **THEN** the function resolves the light/dark decision via `isSystemInDarkTheme()` as if `themeMode == "system"` was passed — it does NOT throw, does NOT log an error, does NOT write to SharedPreferences

#### Scenario: Null themeMode falls back to system

- **WHEN** `LightNovelReaderTheme(themeMode = null)` is composed
- **THEN** the function resolves the light/dark decision via `isSystemInDarkTheme()` as if `themeMode == "system"` was passed — it does NOT throw

#### Scenario: No side effects from invocation

- **WHEN** `LightNovelReaderTheme(...)` is composed
- **THEN** no I/O is performed, no coroutine is launched, no SharedPreferences access occurs, and no mutable global state is read or written

### Requirement: Theme color-scheme selection precedence

`LightNovelReaderTheme` SHALL select its active `ColorScheme` via the following precedence, evaluated top-to-bottom, first match wins:

1. **Light/dark decision.** Given `themeMode: String?` after invalid-value normalization (null → `"system"`, unrecognized → `"system"`, mis-cased → `"system"`, per the "LightNovelReaderTheme composable" requirement):
   - `"light"` → `isDark = false`
   - `"dark"` → `isDark = true`
   - `"system"` → `isDark = androidx.compose.foundation.isSystemInDarkTheme()`
2. **Color-scheme source.** Given `isDark` from step 1:
   - If `android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S` (API 31+): use `dynamicDarkColorScheme(context)` when `isDark`, else `dynamicLightColorScheme(context)`. The `context` is obtained via `LocalContext.current` inside the composable.
   - Else (API 24–30): use the `DarkColorScheme` when `isDark`, else the `LightColorScheme`. Both are top-level `ColorScheme` `val`s in `Color.kt` built via Material 3 `darkColorScheme(...)` / `lightColorScheme(...)` seeded from the brand `Color(0xFF3DD2F0)` cyan.

This precedence is exhaustive across `(themeMode, Build.VERSION.SDK_INT, isSystemInDarkTheme)`. The OS version SHALL be the sole determinant of dynamic-vs-brand in this slice — there is no user-facing dynamic-vs-brand toggle.

#### Scenario: API 31+ with themeMode light uses dynamic light

- **WHEN** `Build.VERSION.SDK_INT == 34` and `LightNovelReaderTheme("light") { ... }` composes
- **THEN** the active `ColorScheme` is `dynamicLightColorScheme(context)`

#### Scenario: API 30 with themeMode dark uses brand dark

- **WHEN** `Build.VERSION.SDK_INT == 30` and `LightNovelReaderTheme("dark") { ... }` composes
- **THEN** the active `ColorScheme` is the `DarkColorScheme` seeded from `Color(0xFF3DD2F0)`, NOT `dynamicDarkColorScheme` (which is not available on API < 31)

#### Scenario: API 34 with themeMode system on a device in dark mode uses dynamic dark

- **WHEN** `Build.VERSION.SDK_INT == 34`, `isSystemInDarkTheme()` returns `true`, and `LightNovelReaderTheme("system") { ... }` composes
- **THEN** the active `ColorScheme` is `dynamicDarkColorScheme(context)`

#### Scenario: API 24 with themeMode system on a device in light mode uses brand light

- **WHEN** `Build.VERSION.SDK_INT == 24`, `isSystemInDarkTheme()` returns `false`, and `LightNovelReaderTheme("system") { ... }` composes
- **THEN** the active `ColorScheme` is the brand `LightColorScheme`

### Requirement: Brand color palette seeded from logo cyan

`Color.kt` SHALL define a top-level `val BrandCyan: Color = Color(0xFF3DD2F0)` and SHALL build both `LightColorScheme` and `DarkColorScheme` via Material 3 `lightColorScheme(primary = BrandCyan)` / `darkColorScheme(primary = BrandCyan)` — passing ONLY the `primary` slot and letting every other slot (`onPrimary`, `primaryContainer`, `onPrimaryContainer`, `secondary`, `tertiary`, `background`, `surface`, `onSurface`, `error`, …) default to the Material 3 library's built-in values. No custom per-slot overrides SHALL be introduced in this slice.

Rationale: Material 3's default `lightColorScheme()` / `darkColorScheme()` factories return palettes engineered by the Material team to meet WCAG contrast ratios against the default primary; swapping only the primary produces a visually-brand-aligned palette that trivially inherits the default contrast guarantees. Custom per-slot tuning is deferred to a later slice (if needed) when real screens reveal concrete contrast gaps. This slice's contrast claim is therefore narrow and testable: "primary matches BrandCyan; every other slot equals its Material 3 default."

The same `#3DD2F0` hex SHALL also be exposed as a platform color resource at `res/values/colors.xml` → `<color name="brand_cyan">#3DD2F0</color>` so XML-layer consumers (adaptive launcher icon background, splash background) reference the identical value.

#### Scenario: BrandCyan matches the color resource

- **WHEN** code reads `com.jeannius.lightnovelreader.theme.BrandCyan.value.toULong()` and compares against the ARGB packing of `@color/brand_cyan`
- **THEN** both encode the same `#FF3DD2F0` ARGB value

#### Scenario: Light and Dark schemes are real Material 3 schemes

- **WHEN** `LightColorScheme.primary` and `DarkColorScheme.primary` are read
- **THEN** both equal `BrandCyan`

#### Scenario: Non-primary slots equal Material 3 defaults

- **WHEN** any non-primary slot on `LightColorScheme` / `DarkColorScheme` is read (e.g. `onPrimary`, `background`, `surface`, `error`)
- **THEN** its value equals the corresponding slot on a reference `lightColorScheme()` / `darkColorScheme()` constructed with no arguments — no custom override is introduced in this slice

### Requirement: AppTypography tuned for long-form reading

`Type.kt` SHALL define a top-level `val AppTypography: Typography` instance where the `bodyLarge` and `bodyMedium` `TextStyle`s have `lineHeight` at least `1.4×` their `fontSize` (Material 3's default is ~1.2×) so chapter prose renders with generous line height suitable for long-form reading. `fontSize` for `bodyLarge` SHALL be ≥ 16 sp.

Other slots (`displayLarge` ... `labelSmall`) MAY use Material 3 defaults.

#### Scenario: bodyLarge has generous line height

- **WHEN** `AppTypography.bodyLarge` is read
- **THEN** `lineHeight.value / fontSize.value >= 1.4f` and `fontSize.value >= 16f`

### Requirement: Theme-mode persistence and propagation contract

When a Compose surface hosted inside a Fragment wants to expose a user-controlled theme-mode selector (as AboutScreen does in this slice), the fragment SHALL follow this contract:

1. **Read + validate on view creation.** In `onViewCreated` (BEFORE the composition starts), read `SharedPreferences("tts_config", Context.MODE_PRIVATE).getString("theme_mode", null)`. If the value is not in `{"system","light","dark"}`, write `"system"` back to prefs via `edit().putString("theme_mode", "system").apply()` (self-heal) and use `"system"` as the validated value.
2. **Seed Compose state.** Pass the validated value as the initial value of a `remember { mutableStateOf(validatedMode) }` inside the composition. This `State<String>` is the source of truth for the current visual frame.
3. **On user selection change.** The selector's `onThemeModeChange` callback SHALL: (a) update the in-memory `State` first (drives immediate recomposition), (b) persist to SharedPreferences via `edit().putString("theme_mode", newMode).apply()` (async — the visual frame does NOT wait for the disk write).
4. **Across process death.** On next cold launch, the same read+validate step in (1) re-seeds the state from the persisted value.

No `CompositionLocal<ThemeMode>` and no `ViewModel` SHALL be introduced in this slice. Slices 2–4 MAY introduce a shared `CompositionLocal` once 3+ screens need live theme-mode state.

#### Scenario: Invalid persisted theme_mode is self-healed on read

- **WHEN** `SharedPreferences("tts_config").getString("theme_mode", null)` returns `"System"` (mis-cased) and the fragment enters `onViewCreated`
- **THEN** the fragment writes `"system"` back to the same prefs key via `apply()` and uses `"system"` as the initial `mutableStateOf` value

#### Scenario: User selection propagates within a frame and persists async

- **WHEN** the user taps `"dark"` in the AboutScreen selector while the in-memory state is `"light"`
- **THEN** the `State<String>` is updated to `"dark"` synchronously (triggering immediate recomposition with the dark scheme) AND `SharedPreferences.edit().putString("theme_mode", "dark").apply()` is called; the UI does not block on the `apply()` completing

#### Scenario: Persisted value survives process death

- **WHEN** the user picks `"dark"`, `apply()` flushes, the process is killed, and the app is cold-launched back into AboutScreen
- **THEN** `onViewCreated`'s read returns `"dark"`, validation passes, the state is seeded to `"dark"`, and AboutScreen opens in dark theme
