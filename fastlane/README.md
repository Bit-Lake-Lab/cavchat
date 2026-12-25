fastlane documentation
----

# Installation

Make sure you have the latest version of the Xcode command line tools installed:

```sh
xcode-select --install
```

For _fastlane_ installation instructions, see [Installing _fastlane_](https://docs.fastlane.tools/#installing-fastlane)

# Available Actions

## Android

### android build

```sh
[bundle exec] fastlane android build
```

Signed App Bundle for Google Play, checked against the upload key

### android validate

```sh
[bundle exec] fastlane android validate
```

Dry run: Play checks the bundle and the listing in an edit that is never committed

### android internal

```sh
[bundle exec] fastlane android internal
```

The App Bundle and the listing to the internal testing track, as a draft release (rolled out in Play Console)

### android production

```sh
[bundle exec] fastlane android production
```

The App Bundle and the listing to production, fully rolled out; a draft while the app is still one in Play Console

### android metadata

```sh
[bundle exec] fastlane android metadata
```

The Play listing (texts and pictures); needs a release in Play first

----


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

### ios metadata

```sh
[bundle exec] fastlane ios metadata
```

Sends the App Store listing (texts, age rating, screenshots, price; countries:true adds the countries); no build, no review

### ios submit

```sh
[bundle exec] fastlane ios submit
```

Sends the version being prepared to App Review with its latest processed build; nothing is built

----

This README.md is auto-generated and will be re-generated every time [_fastlane_](https://fastlane.tools) is run.

More information about _fastlane_ can be found on [fastlane.tools](https://fastlane.tools).

The documentation of _fastlane_ can be found on [docs.fastlane.tools](https://docs.fastlane.tools).
