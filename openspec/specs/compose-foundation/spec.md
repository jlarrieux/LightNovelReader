# compose-foundation Specification

## Purpose
The Compose build configuration, interop strategy (ComposeView-in-Fragment wrappers for the slice-by-slice migration), and the About smoke screen that validates the foundation end-to-end on a real device.

## Requirements

### Requirement: Kotlin and Compose toolchain configured

The project-root `build.gradle` SHALL declare `id 'org.jetbrains.kotlin.android' version '2.0.21' apply false` and `id 'org.jetbrains.kotlin.plugin.compose' version '2.0.21' apply false` alongside the existing `com.android.application` plugin declaration. This root declaration is required by AGP 9.1.0 — declaring the Kotlin plugin versions only in `app/build.gradle` fails with "plugin already on the classpath with an unknown version" because AGP 9+ embeds a Kotlin runtime on the plugin classpath at an unknown version and Gradle rejects the late version pin. The root-level `apply false` + versioned declaration is the idiomatic AGP 8+/9+ pattern.

The app module `app/build.gradle` SHALL apply both Kotlin plugins by id only (no version): `id 'org.jetbrains.kotlin.android'` and `id 'org.jetbrains.kotlin.plugin.compose'`. `buildFeatures { compose true }` SHALL be set. A `composeOptions { kotlinCompilerExtensionVersion = ... }` block SHALL NOT be present (Kotlin 2.0+ resolves the compiler via the plugin).

`buildFeatures { buildConfig true }` SHALL also be enabled so that `BuildConfig.VERSION_NAME` and `BuildConfig.BUILD_TYPE` are generated for consumption by Kotlin (AboutScreen). AGP 9+ no longer enables this flag by default.

Compose dependencies SHALL be pinned via `implementation platform("androidx.compose:compose-bom:2025.02.00")` with the individual artifacts (`ui`, `ui-graphics`, `ui-tooling-preview`, `foundation`, `material3`, `material-icons-extended`) declared without versions so the BOM resolves them. `activity-compose:1.9.3` and `core-splashscreen:1.0.1` SHALL be pinned directly. `ui-tooling` SHALL be added under `debugImplementation` only. For instrumented-test support: `androidx.compose.ui:ui-test-junit4:1.8.3` and `androidx.compose.ui:ui-test-manifest:1.8.3` SHALL be pinned directly (not via BOM) to ensure Compose UI test library ≥ 1.8 is present. `androidx.test:core:1.6.1`, `androidx.test:runner:1.6.2`, `androidx.test:rules:1.6.1`, `androidx.test.ext:junit:1.2.1`, `androidx.test.espresso:espresso-core:3.6.1` SHALL replace their pre-1.6/3.6 equivalents on the `androidTestImplementation` classpath so the test runtime is compatible with API 36 (Android 16, where `InputManager.getInstance` was removed).

`compileSdk` SHALL be bumped from 34 to 36. `compileOptions.sourceCompatibility` and `targetCompatibility` SHALL be bumped from `VERSION_1_9` to `VERSION_17` (the AGP 9+ default and the JVM target Kotlin 2.0+ expects). `kotlinOptions.jvmTarget` SHALL be `"17"`. `minSdk` (24) and `targetSdk` (34) are unchanged.

#### Scenario: Gradle sync succeeds with Kotlin 2.0.21 + Compose BOM

- **WHEN** `./gradlew :app:assembleDebug` runs after the toolchain changes
- **THEN** the build succeeds, the Compose compiler runs on all `.kt` files under the app module, and no `kotlinCompilerExtensionVersion` warning is emitted

#### Scenario: Compose BOM resolves Material 3 and runtime at compatible versions

- **WHEN** the dependency tree is inspected via `./gradlew :app:dependencies`
- **THEN** `androidx.compose.material3:material3` and `androidx.compose.ui:ui` appear with versions resolved from the `compose-bom:2025.02.00` platform entry, not from explicit version pins

### Requirement: ComposeView-in-Fragment interop pattern

Any Kotlin `Fragment` that hosts a Compose root SHALL:
1. Return a `androidx.compose.ui.platform.ComposeView(requireContext())` from `onCreateView(...)`.
2. Call `composeView.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)` before `setContent`.
3. Populate `setContent { ... }` inside `onViewCreated(...)`, AFTER any non-Compose state initialization (e.g., SharedPreferences reads, argument parsing) has completed.
4. Wrap its root composable in `LightNovelReaderTheme(themeMode = <validated mode>) { ... }` (see `ui-theme` spec).

This pattern SHALL be the only sanctioned way to host Compose inside a Fragment during the slice-by-slice migration. Slices 2–4 inherit it.

#### Scenario: Host fragment uses DisposeOnViewTreeLifecycleDestroyed strategy

- **WHEN** a Kotlin Fragment hosts Compose via `ComposeView`
- **THEN** `setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)` is called before `setContent`, so the composition is disposed when the Fragment's view-tree lifecycle is destroyed (including fragment-backstack pop)

#### Scenario: Host fragment wraps root in LightNovelReaderTheme

- **WHEN** a Kotlin Fragment's `ComposeView.setContent { ... }` lambda executes
- **THEN** the outermost composable is `LightNovelReaderTheme(themeMode = validatedMode) { ... }` with the validated mode per the ui-theme persistence contract

### Requirement: AboutFragment + AboutScreen smoke surface

A new Kotlin class `com.jeannius.lightnovelreader.fragments.AboutFragment` SHALL extend `androidx.fragment.app.Fragment` and host a single `ComposeView` rendering a new composable `com.jeannius.lightnovelreader.fragments.AboutScreen` (or under a Kotlin `screens` / `about` subpackage — free choice). Together they validate the Compose foundation end-to-end.

`AboutScreen` SHALL be defined as `@Composable fun AboutScreen(themeMode: String, onThemeModeChange: (String) -> Unit)` and SHALL render (in vertical order):
1. The full brand logo from `R.drawable.brand_logo` at a natural aspect ratio, horizontally centered, with reasonable padding.
2. The app name (static string "Light Novel Reader" OR `R.string.app_name` — implementation choice).
3. Version text built from `BuildConfig.VERSION_NAME` and `BuildConfig.BUILD_TYPE` (e.g. "1.0 (debug)").
4. A section heading "Appearance" rendered with Material 3 typography.
5. A Material 3 `SegmentedButton` row with exactly three segments labelled "System", "Light", "Dark" (in that visual order). The selected segment SHALL be the one whose value matches `themeMode`. Tapping a segment SHALL invoke `onThemeModeChange` with the corresponding `"system"` / `"light"` / `"dark"` string.

`AboutScreen` SHALL NOT read `SharedPreferences`, SHALL NOT launch coroutines, SHALL NOT hold a reference to a `Fragment` / `Activity` / `ViewModel`. All state comes via parameters and flows out via `onThemeModeChange`.

#### Scenario: AboutScreen renders the full brand logo JPEG

- **WHEN** `AboutScreen(themeMode = "system", onThemeModeChange = {})` composes
- **THEN** an `Image` node whose painter is `painterResource(R.drawable.brand_logo)` is present in the composition tree

#### Scenario: Segmented selector reflects themeMode parameter

- **WHEN** `AboutScreen(themeMode = "light", ...)` composes
- **THEN** the SegmentedButton row shows the `"Light"` segment as selected, `"System"` and `"Dark"` as unselected

#### Scenario: Segment tap invokes onThemeModeChange with the matching value

- **WHEN** the `"Dark"` segment is tapped in a test
- **THEN** `onThemeModeChange("dark")` is invoked exactly once

#### Scenario: AboutScreen has no side effects

- **WHEN** `AboutScreen(...)` is composed
- **THEN** no SharedPreferences access occurs, no coroutine is launched, no Fragment/Activity reference is held

### Requirement: Exposure via a single Settings entry point

The existing `SettingsFragment` SHALL be the only in-app entry point to AboutFragment. The exposure is added via:
1. Exactly one new `<TextView>` element appended to the bottom of the innermost `LinearLayout` inside the top-level `ScrollView` of `app/src/main/res/layout/fragment_settings.xml`, with `android:id="@+id/about_entry"`, `android:text="About"`, `android:clickable="true"`, `android:focusable="true"`, `android:background="?attr/selectableItemBackground"`, and `android:textAppearance="?attr/textAppearanceSubtitle1"`. Padding matches neighboring section rows (or falls back to 16dp horizontal / 12dp vertical).
2. Exactly one new click handler in `SettingsFragment.java`'s `onViewCreated`: `view.findViewById(R.id.about_entry).setOnClickListener(v -> getParentFragmentManager().beginTransaction().replace(R.id.fragment_container, new AboutFragment()).addToBackStack(null).commit());`.

No other entry points (bottom nav tab, overflow menu, deep link, launcher shortcut, activity) SHALL be added in this slice.

#### Scenario: About row is present and clickable

- **WHEN** `SettingsFragment` is inflated and attached
- **THEN** the view hierarchy contains a `TextView` with id `R.id.about_entry`, text "About", and a non-null `OnClickListener`

#### Scenario: Tapping About opens AboutFragment

- **WHEN** the About TextView's click listener fires
- **THEN** `FragmentManager.beginTransaction().replace(R.id.fragment_container, new AboutFragment()).addToBackStack(null).commit()` is invoked

#### Scenario: No alternate entry points added this slice

- **WHEN** the app is built and inspected
- **THEN** `MainActivityWithBottomNav` has no About menu item, no navigation-graph destination for AboutFragment; the manifest has no activity named `AboutActivity`; there is no launcher shortcut or deep-link intent-filter targeting AboutFragment

### Requirement: Brand launcher icon and splash wired to new assets

The app's launcher icon SHALL use PNG bitmaps derived directly from the Arcane Arsenal artwork (source picture sha256 800f691078b9fb496c5755865b86e89695800bf4046c6d34ba354195711c1870, kept outside the repository) at each standard density bucket (`mipmap-mdpi/ic_launcher.png` at 48×48 px, `-hdpi` 72×72, `-xhdpi` 96×96, `-xxhdpi` 144×144, `-xxxhdpi` 192×192) and a circular-masked version of the same artwork saved as `ic_launcher_round.png` in each density. The `ic_launcher.png` files SHALL be square crops of the central icon artwork and the `ic_launcher_round.png` files circular-masked versions of them, each rescaled to the target density. The launcher SHALL also provide adaptive icon XML resources at `mipmap-anydpi-v26/ic_launcher.xml` and `ic_launcher_round.xml`, each using the solid `@color/brand_arcane_purple` background and `@drawable/ic_launcher_foreground` foreground. The foreground artwork SHALL fit within the central 66×66 dp safe area of the 108×108 dp adaptive icon viewport so that the sword, staff and book are not cut off by a round mask.

`res/drawable-nodpi/ic_launcher_foreground.png` SHALL contain the artwork on its own dark-purple square, colour-matched to `@color/brand_arcane_purple`, with a feathered edge that fades to transparent, the opaque part inside the central 66×66 dp safe area. It is referenced by both adaptive launcher icons and `windowSplashScreenAnimatedIcon`.

Splash SHALL use `androidx.core:core-splashscreen:1.0.1`. A new style `Theme.App.Starting` SHALL be defined in `app/src/main/res/values/themes.xml` (and `values-v31/themes.xml` if that file exists) with parent `Theme.SplashScreen`, `windowSplashScreenBackground = @color/brand_arcane_purple`, `windowSplashScreenAnimatedIcon = @drawable/ic_launcher_foreground`, and `postSplashScreenTheme = @style/Theme.LightNovelReader.NoActionBar` (the existing MainActivity theme value, so the splash-to-main handoff preserves the pre-slice no-action-bar chrome that the activity relies on).

The splash theme SHALL be applied ONLY to the launcher activity by CHANGING the existing `android:theme` attribute on `<activity android:name=".MainActivityWithBottomNav">` from `@style/Theme.LightNovelReader.NoActionBar` to `@style/Theme.App.Starting`. The `<application>` element's existing `android:theme="@style/Theme.LightNovelReader"` SHALL remain unchanged. No other activities exist today; any future activity added to the manifest inherits the `<application>` theme and NOT the splash theme. The activity's prior NoActionBar behavior is preserved via `postSplashScreenTheme`.

`MainActivityWithBottomNav.java`'s `onCreate(Bundle?)` SHALL call `androidx.core.splashscreen.SplashScreen.installSplashScreen(this)` as its FIRST statement, BEFORE `super.onCreate(savedInstanceState)`. No other changes to that method.

#### Scenario: Launcher icon uses density-bucket PNGs derived from the Arcane Arsenal art

- **WHEN** the Android launcher renders the app icon at any density
- **THEN** the rendered pixels are sourced from `res/mipmap-{mdpi..xxxhdpi}/ic_launcher.png` / `ic_launcher_round.png`, each derived from the Arcane Arsenal artwork (source picture sha256 800f691078b9fb496c5755865b86e89695800bf4046c6d34ba354195711c1870, kept outside the repository) and rescaled to the matching density (48/72/96/144/192 px)

#### Scenario: Adaptive icons use the safe foreground art and solid brand background

- **WHEN** `res/mipmap-anydpi-v26/` is inspected
- **THEN** `ic_launcher.xml` and `ic_launcher_round.xml` exist as adaptive icons using `@color/brand_arcane_purple` and `@drawable/ic_launcher_foreground`, with the foreground artwork inside the central 66×66 dp safe area

#### Scenario: Splash theme is activity-scoped, not application-scoped

- **WHEN** `AndroidManifest.xml` is parsed
- **THEN** `<activity android:name=".MainActivityWithBottomNav">` has `android:theme="@style/Theme.App.Starting"` AND `<application>` does NOT have `android:theme="@style/Theme.App.Starting"` (it keeps `@style/Theme.LightNovelReader`)

#### Scenario: postSplashScreenTheme preserves the launcher activity's pre-slice chrome

- **WHEN** `res/values/themes.xml` is parsed
- **THEN** `Theme.App.Starting`'s `postSplashScreenTheme` attribute resolves to `@style/Theme.LightNovelReader.NoActionBar` (NOT the plain `@style/Theme.LightNovelReader`), so that the splash-to-main handoff does not introduce an action bar that the activity's current UI does not have

#### Scenario: installSplashScreen is the first statement in onCreate

- **WHEN** `MainActivityWithBottomNav.onCreate(Bundle)` is inspected
- **THEN** the first executable statement of the method body is `SplashScreen.installSplashScreen(this)`, appearing before `super.onCreate(savedInstanceState)`

### Requirement: V2 preview identity for side-by-side install

This slice ships as a "V2 preview" that installs alongside the production-stable `com.jeannius.lightnovelreader` package rather than replacing it — the Compose migration is early and Jean wants to keep the stable app available on his device while validating the new chassis. The preview SHALL use the distinct package ID, version name, and launcher label specified below.

The app module SHALL set:
- `applicationId = "com.jeannius.lightnovelreader.v2"` in `app/build.gradle` (namespace `com.jeannius.lightnovelreader` is unchanged so existing Java imports don't need rewriting).
- `versionName = "2.0-preview"` in `app/build.gradle`.
- `<string name="app_name">LightNovelReader V2</string>` in `res/values/strings.xml`.

These three values together ensure: (a) the APK installs as a distinct package on the device so it does NOT overwrite the stable `com.jeannius.lightnovelreader` install; (b) the launcher label is visually distinguishable from the stable app's "LightNovelReader"; (c) the version string makes the preview state unambiguous from inside the app's About screen or via `adb shell dumpsys package`.

A future follow-on change (not this slice) MAY re-unify the `applicationId` back to `com.jeannius.lightnovelreader` once the Compose migration across all four screens (slices 2–4) is complete and Jean chooses to promote V2 as the production build.

#### Scenario: V2 installs as a distinct package

- **WHEN** the APK built from this slice is installed on a device that already has `com.jeannius.lightnovelreader` installed
- **THEN** both packages coexist (`adb shell pm list packages | grep jeannius` shows both entries) and neither install overwrites the other

#### Scenario: V2 shows the "LightNovelReader V2" label in the launcher

- **WHEN** the device's launcher surfaces installed apps
- **THEN** the V2 entry's label is exactly `LightNovelReader V2` (from `R.string.app_name`), not `LightNovelReader`

### Requirement: API-36 instrumented-test deferral for Compose UI tests

The instrumented tests `LightNovelReaderThemeInstrumentedTest` and `AboutScreenInstrumentedTest` SHALL be written, SHALL compile, and SHALL be deployable to the device via `./gradlew :app:connectedDebugAndroidTest`. However, on Android API 36 (Android 16) these tests currently fail with `java.lang.NoSuchMethodException: android.hardware.input.InputManager.getInstance []` because API 36 removed the static `InputManager.getInstance` method that `androidx.test.espresso.Espresso.onIdle` (transitively pulled in by Compose UI test infrastructure) invokes. This is NOT an app bug — it is an upstream incompatibility in the `androidx.test.espresso:espresso-core` + `androidx.compose.ui:ui-test-junit4` chain that is tracked upstream but not yet fixed in any stable release compatible with API 36.

The `BrandCyanResourceTest` instrumented test SHALL pass on API 36 (it does not go through the Espresso idle-sync path).

This requirement is satisfied when: (a) the three test classes exist, (b) they compile, (c) `BrandCyanResourceTest` passes on the target device, (d) the failure mode for the other two is the exact upstream exception above — NOT an application-level crash or regression. When the upstream libraries ship a fix, this requirement MAY be tightened in a follow-on slice to also require `LightNovelReaderThemeInstrumentedTest` and `AboutScreenInstrumentedTest` to pass.

#### Scenario: BrandCyanResourceTest passes on API 36

- **WHEN** `./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.jeannius.lightnovelreader.theme.BrandCyanResourceTest` runs on an API-36 device
- **THEN** the test report shows 1 test passed, 0 failures

#### Scenario: Other Compose instrumented tests fail with the exact upstream exception

- **WHEN** `./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.jeannius.lightnovelreader.theme.LightNovelReaderThemeInstrumentedTest,com.jeannius.lightnovelreader.fragments.AboutScreenInstrumentedTest` runs on an API-36 device
- **THEN** every failure message in the generated test XML contains the substring `NoSuchMethodException: android.hardware.input.InputManager.getInstance` — confirming the failure is the known upstream incompatibility and not an application regression

### Requirement: Minimal-touch policy for pre-existing code

This slice SHALL NOT edit:
- `LibraryFragment.java`, `NovelListFragment.java`, `ParsersFragment.java`, `ReaderFragment.java`, `SpeedPickerDialogFragment.java`.
- Any file under `com.jeannius.lightnovelreader.tts`, `.sync`, `.database`, `.model`, `.adapter`, `.Interface`, `.DialogFragment`, `.utils`, `.web_parsers`, or the root `TtsPlaybackService.java` / `TtsJobClient.java` / `AudioCacheManager.java` / `TtsOfflineQueue.java` / `URLHandler.java` / `JeanniusLogger.java` / `SaverLoaderUtils.java`.
- Any XML layout OTHER than `fragment_settings.xml`.
- Any string / color / dimen resource OTHER than (a) the existing `brand_cyan` and new `brand_arcane_purple` colors, and (b) the `app_name` string modified to `LightNovelReader V2` per the V2-preview-identity requirement.

Permitted edits in this slice are exactly:
- Project-root `build.gradle` (Kotlin plugin `apply false` + version declarations — required by AGP 9+; see "Kotlin and Compose toolchain configured" requirement).
- `app/build.gradle` (Kotlin + Compose plugins + dependencies + buildFeatures including `buildConfig true`; `compileSdk` bump 34→36; `compileOptions` bump VERSION_1_9→VERSION_17; `applicationId` change to `.v2`; `versionName` change to `2.0-preview`; bumped `androidx.test.*` and `androidx.test.espresso:*` pins; pinned `androidx.compose.ui:ui-test-junit4:1.8.3` and `ui-test-manifest:1.8.3`).
- `app/src/main/res/values/strings.xml` (`app_name` changed to `LightNovelReader V2`).
- New Kotlin sources under a `theme/` package and the AboutFragment + AboutScreen sources.
- `SettingsFragment.java` (click handler wiring for the new About entry).
- `MainActivityWithBottomNav.java` (single new line + import for `installSplashScreen`).
- `fragment_settings.xml` (one appended TextView).
- `AndroidManifest.xml` (one new `android:theme` attribute on the launcher activity).
- `res/values/themes.xml` and `res/values-v31/themes.xml` if present (edit existing `Theme.App.Starting` splash background to `@color/brand_arcane_purple`; retain its parent and `postSplashScreenTheme`).
- `res/values/colors.xml` (keep `brand_cyan` and add `brand_arcane_purple` with value `#270330`).
- `res/drawable-nodpi/brand_logo.webp` (lossy WebP, 1024x1024, derived from the Arcane Arsenal artwork, source picture sha256 800f691078b9fb496c5755865b86e89695800bf4046c6d34ba354195711c1870, kept outside the repository; replaces the prior `brand_logo.jpg`).
- `res/drawable-nodpi/ic_launcher_foreground.png` (artwork on its own dark-purple square, colour-matched to `@color/brand_arcane_purple`, with a feathered edge that fades to transparent, the opaque part inside the central 66×66 dp safe area; adaptive and splash artwork, replacing the same-named vector XML resources under `drawable/` and `drawable-v24/`).
- `res/mipmap-anydpi-v26/ic_launcher.xml`, `ic_launcher_round.xml` (adaptive icons using the purple background and PNG foreground).
- `res/mipmap-{mdpi..xxxhdpi}/ic_launcher.png`, `ic_launcher_round.png` (generated raster fallbacks).

#### Scenario: Pre-existing business-logic files are untouched

- **WHEN** the slice's diff is inspected
- **THEN** no file under `com.jeannius.lightnovelreader.tts`, `.sync`, `.database`, `.model`, `.adapter`, `.web_parsers`, `.utils`, nor any Fragment other than `SettingsFragment.java`, is modified

#### Scenario: Only fragment_settings.xml is edited among layouts

- **WHEN** the slice's diff is inspected
- **THEN** the only modified file under `app/src/main/res/layout/` is `fragment_settings.xml`
