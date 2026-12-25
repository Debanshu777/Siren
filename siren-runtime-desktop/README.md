# Siren desktop runtime

`io.github.debanshu777:siren-runtime-desktop:0.1.0` packages the Java wrapper and 12 native libraries for Linux, macOS and Windows on arm64 and x64. It contains no model weights. Existing apps using SDK 0.1.0 should keep their current dependency. Adding the runtime manually would duplicate classes.

The [release process](../docs/releasing.md#desktop-runtime) verifies the package and loads it from a [standalone consumer](../validation/desktop-runtime-consumer/README.md). Packaging checks cover six targets. Execution is checked on the release runner's platform.

## Recent Changes

- [Desktop runtime 0.1.0](https://github.com/Debanshu777/Siren/releases/tag/runtime-desktop-v0.1.0) is available on [Maven Central](https://central.sonatype.com/artifact/io.github.debanshu777/siren-runtime-desktop/0.1.0). The [release evidence](../validation/desktop-runtime-publication-0.1.0.json) covers all five signed files.

- Added a separate desktop release with its own version, tag and monthly size check.
