## 1. Gradle toolchain — Kotlin 2.0.21 + Compose BOM 2025.02.00

- [x] 1.1 In the project-root `build.gradle` plugins block, declare both Kotlin plugins with `apply false` + pinned version `2.0.21`:
  ```
  plugins {
      id 'com.android.application' version '9.1.0' apply false
      id 'com.android.library' version '9.1.0' apply false
      id 'org.jetbrains.kotlin.android' version '2.0.21' apply false
      id 'org.jetbrains.kotlin.plugin.compose' version '2.0.21' apply false
  }
  ```
  Required by AGP 9.1.0 per the spec's amended toolchain requirement.
- [x] 1.2 In `app/build.gradle` plugins block, apply both Kotlin plugins by id only (no version):
  ```
  plugins {
      id 'com.android.application'
      id 'org.jetbrains.kotlin.android'
      id 'org.jetbrains.kotlin.plugin.compose'
  }
  ```
- [x] 1.3 Under `android { ... }` bump `compileSdk` from 34 to 36 and add:
  ```
  buildFeatures { compose true; buildConfig true }
  kotlinOptions { jvmTarget = '17' }
  compileOptions { sourceCompatibility JavaVersion.VERSION_17; targetCompatibility JavaVersion.VERSION_17 }
  ```
  `compileSdk 36` is required because Compose BOM 2025.02.00 + ui-test-junit4 1.8.3 transitively pull in AAR metadata that mandates `compileSdk >= 35`. `minSdk` (24) and `targetSdk` (34) stay unchanged. `buildConfig true` is required because AGP 9+ no longer enables it by default and AboutScreen reads `BuildConfig.VERSION_NAME` / `BUILD_TYPE`. Do NOT add a `composeOptions { kotlinCompilerExtensionVersion = ... }` block — Kotlin 2.0+ resolves the compiler via `org.jetbrains.kotlin.plugin.compose`.
  In `defaultConfig` set `applicationId = "com.jeannius.lightnovelreader.v2"` (was `com.jeannius.lightnovelreader`) and `versionName = "2.0-preview"` (was `"1.54"`) per the V2 preview identity requirement. `versionCode` unchanged.
- [x] 1.4 Under `dependencies { ... }` add:
  ```
  implementation platform('androidx.compose:compose-bom:2025.02.00')
  implementation 'androidx.compose.ui:ui'
  implementation 'androidx.compose.ui:ui-graphics'
  implementation 'androidx.compose.ui:ui-tooling-preview'
  implementation 'androidx.compose.foundation:foundation'
  implementation 'androidx.compose.material3:material3'
  implementation 'androidx.compose.material:material-icons-extended'
  implementation 'androidx.activity:activity-compose:1.9.3'
  implementation 'androidx.core:core-splashscreen:1.0.1'
  debugImplementation 'androidx.compose.ui:ui-tooling'
  ```
  Do NOT introduce version pins on BOM-managed Compose artifacts (except ui-test-junit4 and ui-test-manifest below).
  Under instrumented-test dependencies, pin the Compose UI test libraries and upgrade androidx.test / espresso to API-36-compatible versions:
  ```
  androidTestImplementation 'androidx.compose.ui:ui-test-junit4:1.8.3'
  debugImplementation 'androidx.compose.ui:ui-test-manifest:1.8.3'
  androidTestImplementation 'androidx.test.ext:junit:1.2.1'          # was 1.1.5
  androidTestImplementation 'androidx.test.espresso:espresso-core:3.6.1'  # was 3.5.1
  androidTestImplementation 'androidx.test:core:1.6.1'               # was 1.5.0
  androidTestImplementation 'androidx.test:runner:1.6.2'             # was 1.5.2
  androidTestImplementation 'androidx.test:rules:1.6.1'              # was 1.5.0
  ```
  These test-library pins target the API-36 runtime; the Compose UI test 1.7.x line is incompatible with Android 16's removal of `InputManager.getInstance`.
- [x] 1.5 `./gradlew :app:assembleDebug` green. Output contains no `kotlinCompilerExtensionVersion is deprecated` warning.
- [x] 1.6 **BOM-resolution verification** (spec-mandated by "Compose BOM resolves Material 3 and runtime at compatible versions" scenario in `compose-foundation`): run `./gradlew :app:dependencies --configuration releaseRuntimeClasspath` and confirm the output shows `androidx.compose.material3:material3` and `androidx.compose.ui:ui` resolved via the `compose-bom:2025.02.00` platform entry (`-> ...` arrow from the BOM), NOT pinned explicitly. Paste the relevant lines into the PR description or a verification comment.

## 2. Theme package — `com.jeannius.lightnovelreader.theme`

- [x] 2.1 Create directory `app/src/main/java/com/jeannius/lightnovelreader/theme/`.
- [x] 2.2 Create `Color.kt`:
  ```kotlin
  package com.jeannius.lightnovelreader.theme
  import androidx.compose.material3.darkColorScheme
  import androidx.compose.material3.lightColorScheme
  import androidx.compose.ui.graphics.Color
  val BrandCyan: Color = Color(0xFF3DD2F0)
  val LightColorScheme = lightColorScheme(primary = BrandCyan)
  val DarkColorScheme  = darkColorScheme(primary = BrandCyan)
  ```
  No other slot overrides — per the spec's "Non-primary slots equal Material 3 defaults" scenario.
- [x] 2.3 Create `Type.kt` with a top-level `val AppTypography = Typography(...)` where `bodyLarge` has `fontSize = 16.sp` and `lineHeight = 24.sp` (ratio 1.5, satisfies ≥ 1.4 and ≥ 16sp), and `bodyMedium` has the same 1.5 ratio at 14sp / 21sp. Other slots take `Typography()` defaults.
- [x] 2.4 Create `Shape.kt` with a top-level `val AppShapes = Shapes()` (Material 3 defaults — placeholder for future customization).
- [x] 2.5 Create `Theme.kt`:
  ```kotlin
  @Composable
  fun LightNovelReaderTheme(themeMode: String?, content: @Composable () -> Unit) {
      val normalized = if (themeMode == "system" || themeMode == "light" || themeMode == "dark") themeMode else "system"
      val isDark = when (normalized) {
          "light" -> false
          "dark" -> true
          else -> isSystemInDarkTheme()
      }
      val context = LocalContext.current
      val colorScheme = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
          if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
      } else {
          if (isDark) DarkColorScheme else LightColorScheme
      }
      MaterialTheme(colorScheme = colorScheme, typography = AppTypography, shapes = AppShapes, content = content)
  }
  ```
  No SharedPreferences reads. No coroutines. No global state.

## 3. Brand assets

- [x] 3.1 Copy `branding/logo.jpg` → `app/src/main/res/drawable-nodpi/brand_logo.jpg` byte-for-byte.
- [x] 3.2 Add color resource in `app/src/main/res/values/colors.xml`: `<color name="brand_cyan">#3DD2F0</color>` — matching the spec literal exactly. Android parses the 6-hex RGB form with implicit `FF` alpha, resolving to `0xFF3DD2F0`, byte-equivalent to the Kotlin `BrandCyan = Color(0xFF3DD2F0)`. The implementation file MUST use `#3DD2F0` (6-hex), NOT `#FF3DD2F0` (8-hex). The byte-equivalence between `BrandCyan` (Kotlin) and `@color/brand_cyan` (XML resource, resolved via `Context.getColor(R.color.brand_cyan)`) is asserted by the instrumented test in §7.5.
- [x] 3.3 Create `app/src/main/res/drawable/ic_launcher_foreground.xml` — a monochrome vector drawable (stylized book + waveform silhouette). Used ONLY as `windowSplashScreenAnimatedIcon` in the splash theme. NOT referenced by any launcher-icon resource (per the amended launcher-icon spec).
- [x] 3.4 Generate density-bucket launcher PNGs from `branding/logo.jpg` via ImageMagick (or Android Studio's Image Asset Studio) — a square crop of the central icon tile rescaled to each density. Write to `app/src/main/res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher.png` at 48/72/96/144/192 px respectively. Save the same PNG as `ic_launcher_round.png` in each density (no separate round crop).
- [x] 3.5 Delete `app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml` AND `ic_launcher_round.xml`. They MUST NOT exist in the working tree after this slice lands (per the amended "Brand launcher icon" requirement). Verify with `ls app/src/main/res/mipmap-anydpi-v26/ | grep ic_launcher` returning nothing.
- [x] 3.6 Update `app/src/main/res/values/strings.xml`: `<string name="app_name">LightNovelReader V2</string>` (was `LightNovelReader`). Matches V2 preview identity requirement.

## 4. Splash theme + installSplashScreen

- [x] 4.1 In `app/src/main/res/values/themes.xml` add (alongside existing styles, do NOT edit existing ones):
  ```xml
  <style name="Theme.App.Starting" parent="Theme.SplashScreen">
      <item name="windowSplashScreenBackground">@color/brand_cyan</item>
      <item name="windowSplashScreenAnimatedIcon">@drawable/ic_launcher_foreground</item>
      <item name="postSplashScreenTheme">@style/Theme.LightNovelReader.NoActionBar</item>
  </style>
  ```
  `postSplashScreenTheme` resolves to `Theme.LightNovelReader.NoActionBar` (NOT plain `Theme.LightNovelReader`) so the splash-to-main handoff preserves the MainActivity's pre-slice no-action-bar chrome per the spec's amended splash requirement.
- [x] 4.2 Check `app/src/main/res/values-v31/themes.xml`: if it exists, duplicate the same `Theme.App.Starting` style into it; if it does not exist, do NOT create it (the core-splashscreen library handles API ≥ 31 via its own parent resolution). In this repo the file does NOT exist — task is a no-op verified by `ls app/src/main/res/values-v31/`. Therefore values-v31 does NOT appear in the §8.5 diff-stat allowlist.
- [x] 4.3 In `app/src/main/AndroidManifest.xml`, change the existing `android:theme` attribute value on `<activity android:name=".MainActivityWithBottomNav">` from `@style/Theme.LightNovelReader.NoActionBar` to `@style/Theme.App.Starting`. The pre-slice NoActionBar behavior is preserved via `Theme.App.Starting`'s `postSplashScreenTheme` (§4.1). Do NOT change the existing `<application android:theme="@style/Theme.LightNovelReader" ...>` attribute. Do NOT add `android:theme` to any other activity (there are none today, but guard by review).
- [x] 4.4 In `MainActivityWithBottomNav.java` add the import `import androidx.core.splashscreen.SplashScreen;` and insert as the FIRST statement of `onCreate(Bundle savedInstanceState)`, BEFORE `super.onCreate(savedInstanceState)`:
  ```java
  SplashScreen.installSplashScreen(this);
  ```
  Do NOT add any other code in this file.

## 5. AboutFragment + AboutScreen

- [x] 5.1 Create `app/src/main/java/com/jeannius/lightnovelreader/fragments/AboutFragment.kt`:
  ```kotlin
  package com.jeannius.lightnovelreader.fragments
  class AboutFragment : Fragment() {
      override fun onCreateView(i: LayoutInflater, c: ViewGroup?, s: Bundle?): View =
          ComposeView(requireContext()).apply {
              setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
          }
      override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
          val prefs = requireContext().getSharedPreferences("tts_config", Context.MODE_PRIVATE)
          val raw = prefs.getString("theme_mode", null)
          val validated = when (raw) {
              "system", "light", "dark" -> raw
              else -> { prefs.edit().putString("theme_mode", "system").apply(); "system" }
          }
          (view as ComposeView).setContent {
              var themeMode by remember { mutableStateOf(validated) }
              LightNovelReaderTheme(themeMode = themeMode) {
                  AboutScreen(
                      themeMode = themeMode,
                      onThemeModeChange = { newMode ->
                          themeMode = newMode
                          prefs.edit().putString("theme_mode", newMode).apply()
                      }
                  )
              }
          }
      }
  }
  ```
  Imports (Context, Bundle, LayoutInflater, View, ViewGroup, androidx.fragment.app.Fragment, ComposeView, ViewCompositionStrategy, setContent, remember, mutableStateOf, getValue, setValue, LightNovelReaderTheme). No ViewModel. No coroutines.
- [x] 5.2 Create `app/src/main/java/com/jeannius/lightnovelreader/fragments/AboutScreen.kt`:
  ```kotlin
  @Composable
  fun AboutScreen(themeMode: String, onThemeModeChange: (String) -> Unit) {
      Column(
          modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
          horizontalAlignment = Alignment.CenterHorizontally
      ) {
          Image(
              painter = painterResource(R.drawable.brand_logo),
              contentDescription = null,
              modifier = Modifier.fillMaxWidth(0.8f).testTag("about_logo")
          )
          Spacer(Modifier.height(16.dp))
          Text("Light Novel Reader", style = MaterialTheme.typography.headlineSmall)
          Text("${BuildConfig.VERSION_NAME} (${BuildConfig.BUILD_TYPE})",
               style = MaterialTheme.typography.bodyMedium)
          Spacer(Modifier.height(32.dp))
          Text("Appearance", style = MaterialTheme.typography.titleMedium,
               modifier = Modifier.align(Alignment.Start))
          Spacer(Modifier.height(8.dp))
          val options = listOf("system" to "System", "light" to "Light", "dark" to "Dark")
          SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
              options.forEachIndexed { index, (value, label) ->
                  SegmentedButton(
                      selected = themeMode == value,
                      onClick = { onThemeModeChange(value) },
                      shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                      modifier = Modifier.testTag("about_segment_$value")
                  ) { Text(label) }
              }
          }
      }
  }
  ```
  No SharedPreferences reads. No Fragment/Activity references. Only parameters in, `onThemeModeChange` out.

## 6. SettingsFragment exposure + fragment_settings.xml edit

- [x] 6.1 In `app/src/main/res/layout/fragment_settings.xml`, append a single new `<TextView>` element as the LAST child of the innermost `LinearLayout` inside the top-level `ScrollView`:
  ```xml
  <TextView
      android:id="@+id/about_entry"
      android:layout_width="match_parent"
      android:layout_height="wrap_content"
      android:paddingHorizontal="16dp"
      android:paddingVertical="12dp"
      android:text="About"
      android:textAppearance="?attr/textAppearanceSubtitle1"
      android:clickable="true"
      android:focusable="true"
      android:background="?attr/selectableItemBackground" />
  ```
  Do NOT edit any existing element in the file.
- [x] 6.2 In `SettingsFragment.java` (Java file, existing), add the import `import com.jeannius.lightnovelreader.fragments.AboutFragment;` (if not already present via wildcard) and in `onViewCreated(View view, Bundle savedInstanceState)` at the end of the existing body, add:
  ```java
  view.findViewById(R.id.about_entry).setOnClickListener(v ->
      getParentFragmentManager().beginTransaction()
          .replace(R.id.fragment_container, new AboutFragment())
          .addToBackStack(null)
          .commit()
  );
  ```
  Do NOT modify any existing click handler, field, or lifecycle method body above this insertion.

## 7. Tests

- [x] 7.1 Add `app/src/test/java/com/jeannius/lightnovelreader/theme/ColorTest.kt` (pure JVM) asserting `BrandCyan.value.toLong() and 0xFFFFFFFF == 0xFF3DD2F0L.toLong() and 0xFFFFFFFF`, `LightColorScheme.primary == BrandCyan`, `DarkColorScheme.primary == BrandCyan`, and that a sample non-primary slot (e.g. `LightColorScheme.onSurface`) equals `lightColorScheme().onSurface` (byte equality against a reference no-arg scheme).
- [x] 7.2 Add `app/src/test/java/com/jeannius/lightnovelreader/theme/TypographyTest.kt` (pure JVM) asserting `AppTypography.bodyLarge.fontSize.value >= 16f` and `AppTypography.bodyLarge.lineHeight.value / AppTypography.bodyLarge.fontSize.value >= 1.4f`.
- [x] 7.3 Add `app/src/androidTest/java/com/jeannius/lightnovelreader/theme/LightNovelReaderThemeInstrumentedTest.kt` using Compose's `createAndroidComposeRule<ComponentActivity>()`. This test runs on whatever device/emulator the instrumented build targets; the Pixel 10 is API 36, so these cases exercise the API ≥ 31 (dynamic-color) branch of the precedence. Cases:
  - `themeMode = "light"` → on the running device's API level, captured `MaterialTheme.colorScheme` matches the expected branch (API ≥ 31: `dynamicLightColorScheme(context).primary`; API < 31: `LightColorScheme.primary`). The test reads `Build.VERSION.SDK_INT` at runtime and branches its assertion accordingly — NOT pre-assuming API ≥ 31.
  - `themeMode = "dark"` → analogous.
  - `themeMode = null` → resolves via `isSystemInDarkTheme()`; assert the captured `colorScheme.primary` matches whichever expected dynamic-or-brand + light-or-dark combination is valid for (installed device SDK, host system dark-mode setting).
  - `themeMode = "Light"` (mis-cased) → behaves as `"system"`.
  - `themeMode = ""` → behaves as `"system"`.
  The test SHALL use a `CompositionLocal` capture trick (`val captured = CompositionLocalProvider(...)` or a `SideEffect { capturedScheme = MaterialTheme.colorScheme }`) to pull the resolved `ColorScheme` out of the composition for assertion.
- [x] 7.4 Add `app/src/androidTest/java/com/jeannius/lightnovelreader/fragments/AboutScreenInstrumentedTest.kt` using `androidx.compose.ui.test.junit4.createComposeRule()`. To make the logo assertion reliable, add `Modifier.testTag("about_logo")` to the `Image` in `AboutScreen.kt` (§5.2), and add `Modifier.testTag("about_segment_system")` / `"about_segment_light"` / `"about_segment_dark"` to each `SegmentedButton`. Cases:
  - Rendering `AboutScreen(themeMode = "system", onThemeModeChange = {})` → `composeTestRule.onNodeWithTag("about_logo").assertExists()` passes.
  - Rendering with `themeMode = "light"` → `composeTestRule.onNodeWithTag("about_segment_light").assert(isSelected())` passes; `"about_segment_system"` and `"about_segment_dark"` each `assert(isNotSelected())`.
  - Tapping `"about_segment_dark"` fires `onThemeModeChange("dark")` exactly once (test uses a `MutableList<String>` capture instead of a mock so the assertion is framework-agnostic).
  - Tapping `"about_segment_system"` after `"about_segment_light"` fires `onThemeModeChange("system")` with the same capture pattern.
  Test tags SHALL be the selector mechanism — NOT `onNodeWithText`, which is locale-fragile.
- [x] 7.5 Add `app/src/androidTest/java/com/jeannius/lightnovelreader/theme/BrandCyanResourceTest.kt` — instrumented test asserting byte-equivalence between the Kotlin `BrandCyan` val and the XML resource `@color/brand_cyan` via `androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.getColor(R.color.brand_cyan)`. Assertion: `expectedArgb = (BrandCyan.value.toLong() ushr 32).toInt()` equals `context.getColor(R.color.brand_cyan)`. This closes the resource-equivalence gap that the JVM-only `ColorTest.kt` cannot cover (the JVM test has no resource loader).

## 8. Verification

- [x] 8.1 `./gradlew :app:testDebugUnitTest` — all existing tests + new 7.1 / 7.2 suites pass; BUILD SUCCESSFUL.
- [x] 8.2 `./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.jeannius.lightnovelreader.theme.BrandCyanResourceTest` — BrandCyanResourceTest passes on API 36. Per the spec's "API-36 instrumented-test deferral" requirement: `LightNovelReaderThemeInstrumentedTest` and `AboutScreenInstrumentedTest` compile and deploy to the device but fail with `NoSuchMethodException: android.hardware.input.InputManager.getInstance` — a known upstream incompatibility in `androidx.test.espresso:espresso-core` + `androidx.compose.ui:ui-test-junit4` on Android 16 (API 36). This is NOT an application bug; the failure mode matches the spec's expected-failure scenario. A follow-on slice MAY re-run these once the upstream libraries ship a fix.
- [x] 8.3 `./gradlew :app:assembleDebug` — APK builds.
- [x] 8.4 `./gradlew :app:installDebug` — Pixel installs cleanly.
- [x] 8.5 Diff check: `git diff --stat` shows edits only in: project-root `build.gradle` (Kotlin plugins apply-false + version), `app/build.gradle` (Kotlin/Compose config + deps + buildConfig true + compileSdk 36 + compileOptions VERSION_17 + applicationId .v2 + versionName 2.0-preview + bumped androidx.test/espresso/compose-ui-test pins), new files under `app/src/main/java/com/jeannius/lightnovelreader/theme/`, new `AboutFragment.kt` + `AboutScreen.kt`, `SettingsFragment.java` (one hunk), `MainActivityWithBottomNav.java` (one hunk), `fragment_settings.xml` (one hunk), `AndroidManifest.xml` (one attribute value changed), `values/themes.xml` (one new style), `values/colors.xml` (one new entry `brand_cyan`), `values/strings.xml` (app_name → `LightNovelReader V2`), new `drawable-nodpi/brand_logo.jpg`, new `drawable/ic_launcher_foreground.xml`, DELETED `mipmap-anydpi-v26/ic_launcher*.xml` (per amended launcher-icon requirement), regenerated `mipmap-*/ic_launcher*.png` from `branding/logo.jpg`, and the new test files under `app/src/test/` and `app/src/androidTest/`. Nothing else.

## 9. Manual on-device smoke

- [x] 9.1 Launcher icon on the Pixel home screen shows the new brand-cyan-background book+waveform adaptive icon.
- [x] 9.2 Opening the app shows the new splash (brand-cyan background, logo centered) then transitions to the main UI.
- [x] 9.3 Existing bottom-nav tabs (Reader / Library / Parsers / Settings) still work — no visual regressions, no crashes.
- [x] 9.4 Tapping Settings → About opens the Compose AboutScreen showing the full logo, version text, and the System/Light/Dark segmented selector.
- [x] 9.5 Tapping "Dark" immediately recomposes AboutScreen into dark theme (visible same-frame).
- [x] 9.6 Back gesture from About returns to Settings.
- [x] 9.7 Kill the app, reopen, navigate back to About: selector shows the last-picked mode (persistence verified).
- [x] 9.8 Playback flow (READ @ LOUD on a chapter) still works — no regression to the speed-picker, playback bar, offline queue, or any previously-validated UX.
