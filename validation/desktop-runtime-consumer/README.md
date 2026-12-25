# Desktop runtime consumer

Run this separate project with JDK 21. It calls native version methods using the published wrapper, with no SDK, models or checkout-native paths. For staging, run these commands from the repository root.

```sh
./gradlew verifyDesktopRuntimeStaging
./gradlew -p validation/desktop-runtime-consumer run -PruntimeVersion=0.1.0 -PruntimeRepository="$PWD/build/staging-repository"
```

After delivery, omit the local repository and use `-PcentralOnly=true --refresh-dependencies`. Public verification rejects local overrides and offline mode.

## Recent Changes

- Added an isolated check of both native libraries before and after desktop publication.
