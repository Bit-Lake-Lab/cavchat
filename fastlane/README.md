fastlane documentation
----

# Installation

Make sure you have the latest version of the Xcode command line tools installed:

```sh
xcode-select --install
```

For _fastlane_ installation instructions, see [Installing _fastlane_](https://docs.fastlane.tools/#installing-fastlane)

# Available Actions

## iOS

### ios setup

```sh
[bundle exec] fastlane ios setup
```

Registers the App ID and fetches the signing certificate and profile (every build does it too)

### ios build

```sh
[bundle exec] fastlane ios build
```

Signed App Store build: build/fastlane/ios/CavChat.ipa

### ios beta

```sh
[bundle exec] fastlane ios beta
```

Builds and uploads to TestFlight

### ios release

```sh
[bundle exec] fastlane ios release
```

Builds and uploads to the App Store for a version (submit:true also sends it to review)

----

This README.md is auto-generated and will be re-generated every time [_fastlane_](https://fastlane.tools) is run.

More information about _fastlane_ can be found on [fastlane.tools](https://fastlane.tools).

The documentation of _fastlane_ can be found on [docs.fastlane.tools](https://docs.fastlane.tools).
