# Releasing Siren

Siren **0.1.0** is available on [Maven Central](https://central.sonatype.com/artifact/io.github.debanshu777/siren/0.1.0) with a [GitHub release](https://github.com/Debanshu777/Siren/releases/tag/v0.1.0). It was built from `75602ac` through the [release workflow](https://github.com/Debanshu777/Siren/actions/runs/45062849601). Public delivery and a separate Central-only consumer passed; see [publication evidence](../validation/central-publication-0.1.0.json). Central versions are immutable; do not rerun this upload.

## Desktop runtime

[Desktop runtime 0.1.0](https://github.com/Debanshu777/Siren/releases/tag/runtime-desktop-v0.1.0) was published on 25 December 2026. The [release workflow](https://github.com/Debanshu777/Siren/actions/runs/51770438511) verified all ten public files and loaded both libraries in a Central-only consumer. The [verification record](../validation/desktop-runtime-publication-0.1.0.json) includes SHA-256 hashes and signature results. Reuse this version. Do not upload it again.

The manual **Release Siren** workflow on main accepts `component=desktop`. This selects only `io.github.debanshu777:siren-runtime-desktop` at `sirenRuntimeVersion`, with tag `runtime-desktop-vVERSION` and [separate release notes](runtime-changelog.md). The published SDK 0.1.0 is immutable. Keep its dependency unchanged.

1. Read organization usage in [Usage Center](https://central.sonatype.com/publishing/usage). Check files and releases too. Enter the current month's release size in bytes, rounding up, in `monthlyBytesUsed`. The guard adds signed files and checksum allowances and rejects totals of 80,000,000 bytes or more.
2. Run a nonpublishing preflight with `component=desktop`, `confirmVersion` set to the next unpublished runtime version, the configured key protection and `publishRelease=false`. Review the reports and signed inventory. The [standalone JVM consumer](../validation/desktop-runtime-consumer/README.md) loads native libraries from local staging.
3. Only when authorized, recheck usage and run on the same reviewed main commit with `publishRelease=true`. The workflow rechecks the tag and coordinate, reserves the tag, deploys only desktop, verifies all public files and runs the standalone consumer exclusively against Central before creating a GitHub release. If a step fails after tag reservation, inspect delivery and deployment status before taking any recovery action.

## Signing-only verification

The manual [Check signing secrets](../.github/workflows/signing-check.yml) workflow uses an isolated [Gradle probe](../validation/signing-check/README.md), the saved signing secrets and your full public fingerprint. It verifies a signature against the published public key without publishing Siren. Maven credential presence is checked; authentication is not tested. Select `passphrase` for a protected key or explicitly `unprotected` for a key without one. Unprotected mode ignores `SIGNING_PASSWORD` and supplies an empty password to Gradle. Run this check after adding or rotating signing secrets. A green result does not waive the native redistribution or SDK artifact gates.

## Pre-publication evidence

Before publication, candidate `0.1.0` passed [nonpublishing preflight](https://github.com/Debanshu777/Siren/actions/runs/45059983741) and [Linux/macOS checks](https://github.com/Debanshu777/Siren/actions/runs/45059952805) at `75602ac`. Central authentication and namespace access, native inventory, API/source tests, relocated consumers, sample hosts and candidate signing passed. That earlier run skipped publishing/tag/release steps and confirmed the coordinate and tag were absent at that time. See [CI evidence](../validation/ci-publication-readiness-0.1.0.json). This is readiness for the publication step, not proof of server-side bundle validation or public delivery.

## Release configuration

The library uses Vanniktech Maven Publish and Dokka, following ShaderX's publishing approach. `sirenVersion` in root `gradle.properties` controls every target publication. The group is `io.github.debanshu777`; consumers use the root artifact `siren`, which selects Android, JVM or an iOS target through Gradle metadata.

The SDK publishes source and API documentation archives alongside its artifacts. Signing is mandatory for Central commands; local staging works without signing credentials. Public API baselines live under `siren/api/` for Android, JVM and native targets.

## Local verification

From the repository root:

```bash
./gradlew checkSpeechSetup :siren:checkKotlinAbi :siren:jvmTest :sample:composeApp:jvmTest
./gradlew validatePublishedSirenConsumer
./gradlew verifyNativeRedistribution
```

The consumer task stages publications, copies the fixture, repository and sample models outside the checkout, then tests the actual artifacts. It checks native JVM inference, Android compilation/APK packaging and, on macOS, both dynamic iOS framework links. The fixture contains no SDK project dependency, substitution or native checkout paths.

The redistribution gate checks the exact runtime pins and notice inventory in `scripts/dependencies.json`. Its report is `build/reports/native-redistribution.json`. The current technical inventory passes with 33 pinned texts and four compiler-runtime reviews. Original Windows build logs establish exact release toolsets; original ONNX Linux/Windows libraries byte-match their source-pinned archives. Vendored notice inputs and compiler evidence are hash-checked; see [third-party status](../THIRD_PARTY_NOTICES.md). Updating an overall status flag cannot waive incomplete component or payload reviews. Ordinary local builds remain available.

Use `:siren:updateKotlinAbi` only after reviewing an intentional API change, then commit the reference diff. Do not regenerate baselines automatically to make CI pass.

## GitHub release procedure

For a future explicitly authorized version, update the version and changelog, validate the changes and push them to `main`. The Siren repository uses these Actions secrets with its Central namespace and signing identity:

- `MAVEN_CENTRAL_USERNAME`
- `MAVEN_CENTRAL_PASSWORD`
- `GPG_KEY_CONTENTS`
- `SIGNING_KEY_ID`
- `SIGNING_PASSWORD`

The prepared release workflow uses the same explicit key-protection input as the signing check. `SIGNING_PASSWORD` is required only for protected keys and is ignored in unprotected mode.

Keep values out of source, logs and issue/chat messages. ShaderX's repository secrets cannot be read back and copied through GitHub's API.

### Where the five values come from

GitHub exposes secret names and timestamps, not their saved values. Recover the originals from your own backup or replace them in the Siren repository; existing ShaderX secrets can stay as they are.

| Secret | Source |
| --- | --- |
| `MAVEN_CENTRAL_USERNAME` | Generated token username from [Central Portal user tokens](https://central.sonatype.com/usertoken), not the account login |
| `MAVEN_CENTRAL_PASSWORD` | The matching generated token password; credentials are shown only when created |
| `GPG_KEY_CONTENTS` | ASCII-armored export of the signing **private** key from the original machine/key backup |
| `SIGNING_KEY_ID` | The signing key ID shown by `gpg --list-secret-keys --keyid-format SHORT` |
| `SIGNING_PASSWORD` | The passphrase chosen when protecting that private key |

On the Mac holding that key, copy its export directly to the clipboard rather than printing private material in logs:

```bash
gpg --list-secret-keys --keyid-format SHORT
gpg --armor --export-secret-keys YOUR_KEY_ID | pbcopy
```

Paste the full private-key block only into `GPG_KEY_CONTENTS` in GitHub's secret form. Do not commit it or paste it into chat. An expired/lost Central token needs a replacement; a lost private key or passphrase requires a new signing setup and distribution of its public key. See [Sonatype's token instructions](https://central.sonatype.org/publish/generate-portal-token/), [GPG guidance](https://central.sonatype.org/publish/requirements/gpg/) and [publisher signing configuration](https://vanniktech.github.io/gradle-maven-publish-plugin/central/).

For verification, run **Release Siren** manually from `main` with the new `confirmVersion`, the matching key protection mode and `publishRelease=false` (the default). This runs the gates and signs candidates locally. Only a later explicitly authorized dispatch with `publishRelease=true` uploads to Central and creates a tag/release. Pushes and pull requests run checks; they do not publish.

The workflow defaults to verification-only (`publishRelease=false`). It validates the version, clean checkout, dispatched commit, curated changelog, absent release tag and absent Central coordinate. It checks credentials and native redistribution, tests source/API/sample builds, exercises native models and validates relocated artifact consumers. It signs all five candidate publications locally. Only when `publishRelease=true` does it reserve the tag atomically, publish signed artifacts, verify public delivery and resolve them from a separate Central-only consumer before creating the GitHub release. Central propagation is polled with a bounded timeout. Reports are uploaded even when a step fails.

Both the workflow and direct Central Gradle commands depend on the redistribution gate. There is no release bypass property. Version 0.1.0 passed public delivery and the Central-only consumer before its GitHub release was created. Update installation examples only after those gates succeed for a new version.

## Failed publication or propagation

Inspect the uploaded reports and Central Portal deployment before retrying. A reserved tag or an already published coordinate deliberately stops a fresh release attempt. Central versions are immutable: do not overwrite or relabel published bytes. If upload succeeded but public delivery or release creation failed, verify the existing version and finish that release rather than uploading a replacement. Use a new version when the artifact itself must change.

## Recent Changes

- Verified desktop runtime 0.1.0 delivery, signatures and public JVM resolution.

Published model add-on 0.1.0 through its independent guarded workflow, including public delivery and Central-only plugin-ID consumer validation.

Published 0.1.0 through the guarded manual workflow, then verified public artifact delivery and independent Central-only consumers. The default remains nonpublishing preflight.

Android minimum SDK is 27 throughout the library, samples and isolated consumer. The pinned ONNX Runtime Android build uses `--android_api 27`, corroborated by the bundled ELF Android API notes; declaring 26 would understate that build floor.

Relocated staging consumers resolve build-tool and non-Siren dependencies online by default; an explicit outer `--offline` flag is propagated. Siren coordinates remain exclusively bound to the copied repository, so allowing plugin downloads cannot substitute a public SDK artifact.

## Model add-on release

[Model add-on 0.1.0](https://github.com/Debanshu777/Siren/releases/tag/models-v0.1.0) is published on Maven Central from `7d27aa9` through the [release workflow](https://github.com/Debanshu777/Siren/actions/runs/45073444409). Public files, candidate JAR identity and an independent Central-only consumer passed. [Publication evidence](../validation/models-publication-0.1.0.json). This version is immutable; do not rerun its upload.

The standalone plugin version is `sirenModelsVersion` in `siren-models-gradle-plugin/gradle.properties`. It publishes `io.github.debanshu777:siren-models-gradle-plugin` plus the `io.github.debanshu777.siren.models` Gradle marker to Maven Central; it does not use the Gradle Plugin Portal. Consumers need `mavenCentral()` in `pluginManagement.repositories`.

Run [Release Siren model add-on](../.github/workflows/models-release.yml) from `main` with the exact version and key protection mode. The default `publishRelease=false` runs source, release-guard, staged consumer, native inference, Android/iOS packaging, Xcode hook, opt-out and local signing checks. With explicit publication authorization, `publishRelease=true` reserves `models-vVERSION`, publishes both signed publications, checks all 12 public files and exact candidate JAR bytes, and runs a fresh Central-only consumer by plugin ID before creating a separate GitHub release. The existing core release stays latest.

The pipeline uses the same five secret names as the SDK workflow and scopes values to credential/signing/publication steps. Select `unprotected` only for a key created without a passphrase. Public delivery is polled with a bounded timeout. A reserved tag or completed upload is not proof of consumer availability; if delivery is incomplete, resume verification instead of uploading the immutable version again.
