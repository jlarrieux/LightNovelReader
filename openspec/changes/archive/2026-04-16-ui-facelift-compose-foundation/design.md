## Context

The LightNovelReader Android codebase is 100% Java with 12 XML layouts. Five bottom-nav fragments (Library, NovelList, Parsers, Reader, Settings) drive the UX, bound together by `MainActivityWithBottomNav`. There is no Kotlin, no Compose, no Material 3, no theming beyond the default AppCompat styles. The app targets API 24–34.

This slice introduces the full Kotlin + Compose + Material 3 toolchain and the `LightNovelReaderTheme` + a PNG-based brand launcher icon + splash — but deliberately does NOT migrate any existing screen. The only user-visible surfaces added are (a) the new launcher icon, (b) a new splash, and (c) an About screen reachable via one new row in Settings. Post-rollback: the launcher icon is density-bucket PNGs derived from `branding/logo.jpg`, NOT a Material 3 adaptive icon (see Decision 5).

Scope is deliberately tight so the chassis can be validated in isolation before slices 2–4 start ripping XML out of real screens.

## Goals / Non-Goals

**Goals:**
- Add Kotlin + Compose + Material 3 to the build without breaking any existing Java code.
- Establish `LightNovelReaderTheme` as the single entry point every future Compose screen will use.
- Ship the new brand identity (logo, launcher icon, splash, brand cyan).
- Prove Compose-in-Fragment interop on the Pixel via the About smoke screen.
- Expose a light/dark/system theme-mode selector that Compose surfaces obey.

**Non-Goals:**
- Migrating Library / Reader / Parsers / Settings / NowPlaying to Compose (those are slices 2–4).
- Changing any spec's observable behavior (playback, TTS, cache, offline queue, sync, reader-ux, etc.).
- Adding new user-facing features beyond the About screen + theme-mode toggle.
- Rewriting the bottom nav (no new tab, no reorder).
- Introducing a DI framework (Hilt / Koin). Foundation stays constructor-wiring and `Context`-based, matching the existing Java style.
- Adding a design-system library beyond Material 3. No custom component library in this slice.
- Migrating resources to Compose (existing XML layouts keep referencing `@drawable`, `@string`, `@color`, etc. — no res-reshuffle).

## Decisions

### Decision 1 — Adopt Kotlin 2.0.21 with the `org.jetbrains.kotlin.plugin.compose` plugin

AGP 9.1.0 + Gradle 9.3.1 (the versions already in this repo) pair with Kotlin 2.0+. Kotlin 2.0 moved the Compose Compiler from a separate Kotlin-version-pinned extension to a first-class compiler plugin applied via `org.jetbrains.kotlin.plugin.compose`. The legacy `composeOptions { kotlinCompilerExtensionVersion = "..." }` block is no longer needed and actively fights against 2.0+.

Alternative considered: Kotlin 1.9.x + kotlinCompilerExtensionVersion. Rejected because it would pin Compose to whatever version of the extension matches 1.9.x, locking us out of Compose BOM 2025.02.00 (which expects Kotlin 2.0+).

### Decision 2 — Compose BOM 2025.02.00, pinned

BOM pinning (vs. version catalog entries for each Compose artifact) is the Android-recommended pattern and makes future upgrades one-line. 2025.02.00 is the newest stable at spec time, includes Material 3 1.3.x, and is compatible with Kotlin 2.0.21.

Alternative: 2024.06.00 (older, more conservative). Rejected because the 4-month newer line carries typography and dynamic-color improvements that matter for a reader app.

### Decision 3 — Theme source-of-truth is a hoisted `mutableStateOf<String>` in `AboutFragment`; `SharedPreferences` is a persistence sink

The proposal locked the contract: visual recomposition is driven by `State`, disk write is async via `apply()`. This decision commits to the architectural shape:

**Initialization sequence** (runs exactly once per AboutFragment view creation, inside `onViewCreated` BEFORE the `ComposeView.setContent` block executes):

```kotlin
// 1. Read persisted value (or default if absent).
val prefs = requireContext().getSharedPreferences("tts_config", Context.MODE_PRIVATE)
val rawMode: String? = prefs.getString("theme_mode", null)

// 2. Validate + self-heal per the proposal's invalid-value contract.
val validatedMode: String = when (rawMode) {
    "system", "light", "dark" -> rawMode
    else -> {
        prefs.edit().putString("theme_mode", "system").apply()  // self-heal
        "system"
    }
}

// 3. Seed the hoisted state with the validated value.
composeView.setContent {
    var themeMode by remember { mutableStateOf(validatedMode) }
    LightNovelReaderTheme(themeMode = themeMode) {
        AboutScreen(
            themeMode = themeMode,
            onThemeModeChange = { newMode ->
                themeMode = newMode                                              // in-memory, drives immediate recompose
                prefs.edit().putString("theme_mode", newMode).apply()            // persist async
            }
        )
    }
}
```

The `remember { mutableStateOf(validatedMode) }` captures the validated value into Compose's snapshot system on first composition. Subsequent onThemeModeChange invocations update the same `State`, triggering exactly one recomposition of `LightNovelReaderTheme` and its child tree. Validation runs BEFORE the first composition (not inside it), so no race between the self-heal write and the first visual frame.
- `LightNovelReaderTheme(themeMode: String?, content: @Composable () -> Unit)` takes the mode as a parameter (NOT as an internal prefs read), so the caller controls the source. This makes the theme testable under Compose previews and keeps the mutable state owned by one component.
- Every future screen (slices 2–4) will wrap its Compose content in `LightNovelReaderTheme(themeMode = <read-from-prefs-on-entry>) { ... }`. We are NOT providing a global CompositionLocal for theme mode in this slice — that's a refactor worth doing later when 3+ screens need to share live theme-mode state. One slice, one read is fine for now.

Alternative considered: global `CompositionLocal<ThemeMode>` + `ViewModel` that exposes a `StateFlow<String>`. Rejected for this slice because (a) only one Compose screen exists, (b) introducing a VM + CompositionLocal here would over-build for a single consumer, (c) slices 2–4 can introduce the global when needed.

### Decision 4 — `LightNovelReaderTheme` color source = OS version only (no user override)

Proposal locks this too. Restating the runtime precedence for Color scheme selection:

```
fun LightNovelReaderTheme(themeMode: String?, content: @Composable () -> Unit) {
    val dark = when (themeMode) {
        "light" -> false
        "dark"  -> true
        else    -> isSystemInDarkTheme()  // "system" or self-healed default
    }
    val context = LocalContext.current
    val colorScheme = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        if (dark) DarkColorScheme else LightColorScheme  // seeded #3DD2F0
    }
    MaterialTheme(colorScheme = colorScheme, typography = AppTypography, shapes = AppShapes, content = content)
}
```

Alternative considered: let the user pick "always brand / always dynamic / follow OS." Rejected — adds UI surface and a second preference to maintain; OS-version-only is sufficient and matches what most Material 3 apps do. Can be added in a later slice if desired.

### Decision 5 — Asset split: JPEG brand logo everywhere visible, vector silhouette for splash only, density-bucket PNGs for launcher

**REVISED (post-implementation rollback).** The original draft proposed a Material 3 adaptive launcher icon with a hand-crafted vector silhouette. Device validation showed the silhouette lost too much brand recognition and the JPEG is not transparency-friendly enough for the adaptive foreground layer. The amended spec commits to a simpler PNG-only launcher path that preserves the actual brand art.

Four distinct assets:

- **`res/drawable-nodpi/brand_logo.jpg`**: unmodified copy of `branding/logo.jpg`. Referenced from code only by `AboutScreen` via `R.drawable.brand_logo`. `drawable-nodpi/` tells Android not to scale based on density.
- **`res/mipmap-{mdpi..xxxhdpi}/ic_launcher.png` and `ic_launcher_round.png`**: square crops of the central icon tile from `branding/logo.jpg`, rescaled to 48/72/96/144/192 px per density bucket. The actual logo art (phoenix + dragon + book + waveform + circuits) renders at each density. No adaptive-icon XML is used — `mipmap-anydpi-v26/ic_launcher.xml` and `ic_launcher_round.xml` are deleted if present. This is a deliberate trade-off: the launcher icon is not "adaptive" (no dynamic fore/background compositing on API 26+ launchers), but it preserves brand fidelity and avoids the low-res silhouette degradation.
- **`res/drawable/ic_launcher_foreground.xml`**: a vector drawable, monochrome book+waveform silhouette. Used ONLY as `windowSplashScreenAnimatedIcon` (the SplashScreen API requires a vector or AnimatedVectorDrawable and won't accept a JPEG). NOT referenced by any launcher-icon resource.
- **`res/values/colors.xml` → `<color name="brand_cyan">#3DD2F0</color>`**: color resource used as (a) `windowSplashScreenBackground`, and (b) the Color.kt Kotlin file's brand-scheme seed. No longer used as an adaptive-icon background (the adaptive XML is gone).

Alternatives considered:
- **Keep adaptive icon with hand-crafted vector silhouette (original design)**: rejected post-device-validation because the stylized book glyph didn't look like the brand.
- **Adaptive icon with bitmap foreground from the JPEG**: rejected because JPEG lacks transparency, so the "foreground" layer would carry the JPEG's white card frame as opaque pixels, defeating the purpose.
- **Hand-craft a new vector from the JPEG's full art**: out of scope for this slice; noted as a future-slice follow-on if Jean wants a proper adaptive icon later.

### Decision 6 — `fragment_settings.xml` edit: append-only, structural-minimum

`SettingsFragment` already renders a ScrollView with a stack of sections. The base app theme is `Theme.MaterialComponents.DayNight.DarkActionBar` (verified by reading `app/src/main/res/values/themes.xml`) — this is the classic MaterialComponents library, NOT Material 3. The About row MUST use attributes/styles that exist in MaterialComponents, not Material 3 (`textAppearanceTitleMedium`, `colorOnSurface`, etc. are Material-3-specific and would fail to resolve in the existing AppCompat theme).

Pinned choices:
- Text appearance: `?attr/textAppearanceSubtitle1` (MaterialComponents — known-present on `Theme.MaterialComponents.*`).
- Touch feedback: `?attr/selectableItemBackground` (AppCompat — present everywhere).
- Padding: match the layout's existing section rows; fall back to `16dp` horizontal + `12dp` vertical if no neighbor style is obvious.
- Layout container: the existing top-level ScrollView in `fragment_settings.xml`; new `<TextView>` is appended as the last child of the innermost LinearLayout.

Adding the About row at the bottom as a single `TextView` keeps the diff trivial and avoids the existing visual hierarchy. Styling matches a "navigation to another screen" row rather than "setting I toggle."

Alternative considered: replace the existing layout with a RecyclerView-driven settings adapter. Rejected — out of scope, touches existing rows, high regression risk for this slice.

### Decision 7 — About screen composable: self-contained, no VM, reads + writes prefs directly

`AboutScreen` is a single-file, single-function composable in `AboutScreen.kt`. Parameters: `themeMode: String` (non-null at this call site — AboutFragment always passes a validated String; `LightNovelReaderTheme` accepts `String?` for call-site flexibility but AboutScreen's selector only emits valid strings), `onThemeModeChange: (String) -> Unit`. It renders:

- Top section: brand logo image (`painterResource(R.drawable.brand_logo)`), app name, version (`BuildConfig.VERSION_NAME`), build type (`BuildConfig.BUILD_TYPE`).
- Middle section: "Appearance" heading + Material 3 `SegmentedButton` row with three options (System, Light, Dark). Selected state driven by `themeMode` param; click fires `onThemeModeChange`.
- No toolbar — AboutFragment's host provides the toolbar via the existing activity chrome.

Alternative considered: inject a `ThemeModeViewModel` + `StateFlow`. Rejected for Decision 3's reasons — over-building for a single consumer.

### Decision 8 — Compose-in-Fragment interop pattern = `ComposeView` with `setViewCompositionStrategy(DisposeOnViewTreeLifecycleDestroyed)`

The Android-recommended pattern for hosting Compose inside a Fragment. `AboutFragment.onCreateView` returns a `ComposeView(requireContext())` whose `setContent { }` is populated in `onViewCreated`. The lifecycle strategy ensures the composition is torn down on view destruction — critical for fragment-backstack navigation not leaking state.

### Decision 9 — Splash install contract is explicit and sequenced

The back-ported SplashScreen API has strict ordering requirements. This decision commits to the exact sequence:

**In `MainActivityWithBottomNav.onCreate(Bundle?)`:**

```java
@Override
protected void onCreate(Bundle savedInstanceState) {
    // 1. MUST be called BEFORE super.onCreate(...). The library installs a
    //    window attribute that tells the framework to show the splash theme
    //    until the first frame of the post-splash theme is drawn.
    androidx.core.splashscreen.SplashScreen.installSplashScreen(this);

    // 2. super.onCreate runs with the splash theme still active.
    super.onCreate(savedInstanceState);

    // 3. setContentView / bottom-nav wiring (unchanged from current code) runs.
    //    The framework automatically transitions from the splash theme to
    //    postSplashScreenTheme (= AppTheme) once the activity's first frame
    //    is ready. No explicit "dismiss splash" call is needed.
}
```

**In `app/src/main/res/values/themes.xml`:**

```xml
<style name="Theme.App.Starting" parent="Theme.SplashScreen">
    <item name="windowSplashScreenBackground">@color/brand_cyan</item>
    <item name="windowSplashScreenAnimatedIcon">@drawable/ic_launcher_foreground</item>
    <item name="postSplashScreenTheme">@style/Theme.LightNovelReader.NoActionBar</item>
</style>
```

(If `values-v31/themes.xml` also exists, the same style is duplicated there. The `Theme.SplashScreen` parent is provided by `androidx.core:core-splashscreen` and auto-resolves to the compat impl on API <31, the OS impl on API ≥31.)

**In `AndroidManifest.xml`:** the splash theme is applied ONLY to the launcher activity, not to `<application>`. The manifest has exactly one `<activity>` declaration today (`.MainActivityWithBottomNav`, verified by grep), so this decision is both minimal and future-proof: new activities added later will NOT inherit the splash theme by default.

```xml
<!-- <application> keeps its current android:theme="@style/Theme.LightNovelReader"
     (the existing app theme — unchanged). -->
<application
    android:theme="@style/Theme.LightNovelReader"
    ... >
    <activity
        android:name=".MainActivityWithBottomNav"
        android:theme="@style/Theme.App.Starting"           <!-- NEW: splash theme, scoped to this activity only -->
        ... >
        <intent-filter>
            <action android:name="android.intent.action.MAIN" />
            <category android:name="android.intent.category.LAUNCHER" />
        </intent-filter>
    </activity>
    <!-- Future activities: inherit <application>'s Theme.LightNovelReader — NOT the splash theme.
         If a future activity wants splash semantics, it sets android:theme on itself explicitly. -->
</application>
```

This architectural choice supersedes the earlier "set theme on `<application>`" framing — the activity-scoped form is strictly safer and has zero downside given the current one-activity manifest. The splash transition still works identically: the framework shows `Theme.App.Starting` until the activity's first frame, then `postSplashScreenTheme` (= `Theme.LightNovelReader.NoActionBar`) takes over. Every non-launcher code path (services, content providers, broadcast receivers, any future activity) is insulated from splash styling at the manifest layer, not by convention.

**Dependency** pinned in `app/build.gradle`: `implementation "androidx.core:core-splashscreen:1.0.1"`.

Alternative considered: skip the back-port and only use the native SplashScreen API on API ≥31, letting API 24–30 use a plain `<activity android:theme="">` splash. Rejected because it would require two separate implementations and inconsistent visuals across device versions.

## Risks / Trade-offs

- **[Risk]** Kotlin 2.0.21 + Compose BOM 2025.02.00 requires AGP 8.5+ — we're on AGP 9.1.0 so fine, but any future AGP downgrade would break this. → Mitigation: document the AGP floor in a comment next to the Kotlin plugin in `app/build.gradle`.
- **[Resolved]** The earlier risk of splash theme leaking to non-launcher activities is now eliminated architecturally (Decision 9): the splash theme is applied to `<activity android:name=".MainActivityWithBottomNav">` only, `<application>` keeps its existing `Theme.LightNovelReader`. Future activities inherit the app theme, not the splash theme. No audit needed.
- **[Risk]** APK size bump from Compose runtime (~2–3 MB compressed). → Mitigation: R8 will strip unused Material 3 components; acceptable cost for modern Android apps.
- **[Superseded]** Adaptive launcher icon silhouette risk resolved by the Decision-5 revision: this slice ships the actual brand JPEG as density-bucket PNGs, no adaptive icon XML. A future slice may revisit if Material 3 adaptive-icon behavior becomes valuable.
- **[Risk]** ComposeView + Fragment can leak if `setViewCompositionStrategy` is omitted. → Mitigation: pattern is documented explicitly in Decision 8; code review verifies.
- **[Trade-off]** No ViewModel layer for AboutScreen means the theme-mode selection doesn't survive process death (the hoisted state is transient). Acceptable because (a) it persists to prefs via `apply()`, (b) next launch reads the persisted value. The only visible effect is: kill app mid-AboutScreen while in "Light" selection → prefs already have "light" → reopen shows Light. No regression.
- **[Trade-off]** No shared CompositionLocal for theme mode this slice. Slices 2–4 will redefine the pattern as they land. Net cost: a small refactor later. Net benefit: doesn't over-build now.

## Migration Plan

- **Pre-merge**: `./gradlew :app:testDebugUnitTest` green, `./gradlew :app:assembleDebug` green, `./gradlew :app:installDebug` onto Pixel 10 succeeds, manual smoke: home screen shows new icon, app launches with new splash, Settings has an About row, tapping it opens the Compose About screen, toggling theme-mode recomposes About immediately, back gesture returns to Settings, killing + relaunching shows persisted theme-mode honored.
- **Post-merge**: no backend changes, no sync migrations, no data-format changes. Just install the new APK on the Pixel.
- **Rollback**: revert the single merge commit; the pre-Compose state is preserved in git history; no SharedPreferences key introduced by this slice is read by any existing Java code (theme_mode is new, unused outside Compose), so a revert leaves prefs in a benign leftover state.

## Open Questions

- None. The proposal locked the ambiguous contracts (About exposure path, theme precedence + invalid-value self-heal, asset split, Java touch boundaries, theme-mode propagation semantics). Design commits to the architectural shape that realizes them. Proceeding to specs + tasks.
