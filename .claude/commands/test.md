Run the test suite for this project. There is no local Maven: use `scripts/mvn.sh` (local JDK 21, or the `eclipse-temurin:21-jdk` container).

- Default (fast, no coverage gate): `scripts/mvn.sh -B -ntp -q -Dcheckstyle.skip -Dspotbugs.skip -Djacoco.skip=true test`. It runs unit, integration, contract, fuzz, data-handling and architecture tests; the e2e tests are excluded.
- Full gate: `scripts/mvn.sh -B -ntp clean verify` (tests, the JaCoCo gate of 90 % on `extend`, `dss`, `pki` and `api`, Checkstyle, SpotBugs, SBOM). Use `clean` after a dependency change.
- If the user specifies a layer:
  - architecture → `-Dtest=ArchitectureTest`
  - contract → `-Dtest='FrozenEvidenceTest,EuDssValidatorInteropTest'`
  - fuzz → `-Dtest=ShapeAndSelfCheckFuzzTest`
  - data handling → `-Dtest='NoTempFilesTest,NoDumpsTest,NoContentLoggingTest'` (`NoTempFilesTest` skips off Linux)
  - e2e → build the image first (`docker build -t platform-pades-augmenter:dev .`), then run `-Pe2e test` through the Docker socket (see `.claude/CLAUDE.md`)
- If the user specifies a class or method: `scripts/mvn.sh -B -ntp -Dtest=<Class>#<method> -Djacoco.skip=true test`.
- After running, report: tests run and failed (the build prints `Tests run:`), any failure with the relevant output, and whether the coverage check passed (`All coverage checks have been met`). Grep the log for `ERROR|FAIL|violation|BUILD`.
- If tests fail, identify the root cause before suggesting fixes. A `FrozenEvidenceTest` failure is a contract change until proven otherwise: **do not refresh or edit `src/test/resources/testdata` to make it pass**; tell the user, and see `/dependency-bump` for an EU DSS change.
