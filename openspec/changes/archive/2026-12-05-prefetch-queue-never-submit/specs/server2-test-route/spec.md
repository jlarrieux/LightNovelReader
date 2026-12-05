## MODIFIED Requirements

### Requirement: Test execution is non-empty and result-backed
The entry script SHALL fail if Gradle results are absent or malformed, if no executed tests are reported, or if the count of non-skipped test cases is below the committed minimum floor. The committed floor SHALL equal the declared app unit-test annotation count. Adding tests SHALL raise the floor in the same change, and a lower floor MAY be used only in a change that retires behavior and lists every removed test with its replacement or retired behavior; it SHALL NOT be lowered to obtain a passing run. A deterministic negative control SHALL prove that missing results and skipped-only results fail the gate. The root `server2-test-exclusions.json` SHALL be present with an empty `exclusions` list for this acceptance; any exclusion causes acceptance to fail.

#### Scenario: Results are missing or below the floor
- **WHEN** Gradle exits successfully but result files are missing, malformed, or show fewer than the committed minimum floor non-skipped test cases
- **THEN** the entry script returns failure and the runner cannot report a passing acceptance

#### Scenario: Negative control exercises the result gate
- **WHEN** the result checker receives no result files or only skipped cases
- **THEN** it rejects both inputs; a valid executed test fixture at its declared floor passes

## REMOVED Requirements

<!-- archive-guard:superseded-sentence-v1 {"requirement":"Test execution is non-empty and result-backed","scenario":null,"sentence":"The initial floor SHALL be 235 executed cases, matching the reviewed source inventory.","replacement":"The committed floor SHALL equal the declared app unit-test annotation count."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Test execution is non-empty and result-backed","scenario":null,"sentence":"Adding tests SHALL raise the floor in the same change; a lower floor SHALL NOT be used to obtain a passing run.","replacement":"Adding tests SHALL raise the floor in the same change, and a lower floor MAY be used only in a change that retires behavior and lists every removed test with its replacement or retired behavior; it SHALL NOT be lowered to obtain a passing run."} -->
<!-- archive-guard:superseded-sentence-v1 {"requirement":"Test execution is non-empty and result-backed","scenario":"Results are missing or below the floor","sentence":"- **WHEN** Gradle exits successfully but result files are missing, malformed, or show fewer than 235 non-skipped test cases","replacement":"- **WHEN** Gradle exits successfully but result files are missing, malformed, or show fewer than the committed minimum floor non-skipped test cases"} -->
