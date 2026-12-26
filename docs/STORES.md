# Google Play and App Store

What it takes to put the Android and iPhone/iPad apps in the stores: what is ready in this repository,
the answers to every form in Play Console and App Store Connect, and the steps that can only be done by
hand, in order. The answers are derived from the code as of version 0.1.0; when the app starts to collect
something new, the data safety and App Privacy answers (and `iosApp/iosApp/PrivacyInfo.xcprivacy`)
change with it.

Items marked **Decision** are the publisher's to make; the recommendation is given.

## What is ready

| | Where |
|---|---|
| Release build, Android | `bundle exec fastlane android build`: a signed App Bundle, `composeApp/build/outputs/bundle/release/composeApp-release.aab`, checked against the upload key's certificate (SHA-256 `90:3F:E0:A6:…:EE:69:21`, in `fastlane/Fastfile`). R8 shrinks and obfuscates its code (Play flags a bundle whose code is not obfuscated; the app's rules are `composeApp/proguard-rules.pro`), and the bundle carries R8's mapping, which Play uses to deobfuscate crash reports with nothing else to upload. About 60 MB since R8 (70 MB before, when a phone downloaded 43–45 MB of it, bundletool `get-size total`), far under Play's 200 MB. Version and version code: `appVersion` and `androidVersionCode` in `composeApp/build.gradle.kts` ([A new version](#a-new-version)). |
| Release build, iOS | `bundle exec fastlane ios build`: `build/fastlane/ios/CavChat.ipa`, signed with a profile that has the Increased Memory Limit capability (step A2 below). |
| Signing | Android: the upload keystore stays in BitLake Lab's credentials repo; Gradle reads its path and password from `cavchat.android.keystore` / `cavchat.android.keystorePassword` or `CAVCHAT_ANDROID_KEYSTORE` / `CAVCHAT_ANDROID_UPLOAD_PASSWORD`, which fastlane sets. Without them the release build is unsigned. iOS: the shared stores setup (certificate and profile from App Store Connect). |
| Listing texts | `fastlane/metadata/android/<en-US,es-ES>` (title, short and full description, release notes) and `fastlane/metadata/ios/<en-US,es-ES>` (name, subtitle, promotional text, description, keywords, URLs, release notes; es-ES also fills es-MX), categories and copyright in `fastlane/metadata/ios`. |
| Pictures | `fastlane/store/google-play`: icon (512 px), feature graphic (1024×500, en and es), phone screenshots (en and es). `fastlane/store/app-store/screenshots`: iPhone 6.9" and iPad 13" (en and es). Taken from the real app. |
| Age rating, App Store | `fastlane/app-rating.json` (sent by `ios metadata`): 18+. |
| App Review notes | `fastlane/metadata/ios/review_information/notes.txt` (sent by `ios metadata`, with the review contact from the stores `.env`). |
| Privacy manifest | `iosApp/iosApp/PrivacyInfo.xcprivacy`: no tracking, the data types of the App Privacy answers below, and the reasons for the system APIs the app and its frameworks use. |
| Policy features | In-app account deletion (Settings › Account › Delete account) and web deletion (https://cavchat.bitlakelab.com/delete-account); reporting an AI answer from the answer itself (flag icon › report form with the answer quoted, editable before sending); Sign in with Apple next to Google, with the user's Apple tokens revoked when an Apple account is deleted ([below](#sign-in-with-apple-token-revocation)). |

The lanes (`fastlane/Fastfile`):

```sh
bundle exec fastlane android build      # signed App Bundle
bundle exec fastlane android validate   # dry run: Play checks the bundle and listing in an edit never committed
bundle exec fastlane android internal   # bundle + listing to the internal testing track, as a draft release
bundle exec fastlane android production # bundle + listing to production, fully rolled out (a draft while the
                                        # app is still a draft in Play Console)
bundle exec fastlane android metadata   # the Play listing alone (needs a release in Play first)
bundle exec fastlane ios build          # signed .ipa
bundle exec fastlane ios beta           # ... to TestFlight
bundle exec fastlane ios metadata       # App Store listing, age rating, review notes, price, release as soon as
                                        # approved; no build (countries:true sets the countries, the first time)
bundle exec fastlane ios release        # build to the App Store version (submit:true also sends it to review)
bundle exec fastlane ios submit         # the version being prepared to App Review, with its latest build
```

## Manual steps, in order

### Google Play

1. **Create the app** in Play Console (All apps › Create app) with the answers in [Create app](#create-app).
2. Leave **Play App Signing** on (Google generates and keeps the app signing key; ours is the upload key).
3. `bundle exec fastlane android production`: uploads the bundle and the listing to production. Until the
   first release has gone through Play Console, Play only takes a draft ("Only releases with status draft may
   be created on draft app"), so the lane leaves it as a draft. Done on 2026-12-25: production holds the
   draft release 0.1.0 (version code 1) with its en-US and es-ES notes, and the listing (texts, icon,
   feature graphics, phone screenshots) is in Play.
4. **Register Play's app signing certificate in Firebase.** Google sign-in only works in apps installed
   from Play once the SHA-1 and SHA-256 of Play's app signing key are added to the Android app of
   Firebase project `cavchat-2a2ed` (`com.bitlakelab.cavchat`). They are in Play Console › Test and
   release › App integrity › App signing; they can also be read with the service account
   (`generatedapks.list` gives the SHA-256; `generatedapks.download` gives an APK whose certificate has
   both), and added with the Firebase Management API (`projects.androidApps.sha.create`). The upload key's
   certificate is already registered.
   Done on 2026-12-25 for version code 1. Play signs with a v3.0 signer for every Android version and adds a
   v3.2 hybrid signer for Android 17 (API 37) and later; both classical certificates are in Firebase:
   v3.0 SHA-1 `8e:2c:66:0e:48:64:6c:54:c9:ec:90:ca:d9:a5:2a:d9:ab:95:0c:67`, SHA-256
   `4b:e6:a3:a6:cf:f3:ea:80:c9:01:50:5f:0b:f3:37:a7:9f:0b:c1:75:e0:72:11:ae:8d:28:85:9a:75:a3:ad:ae`;
   v3.2 SHA-1 `da:94:cd:62:c1:ae:b0:9d:3d:ca:2c:25:bc:6c:d3:45:1e:ff:5a:c6`, SHA-256
   `e5:73:50:a1:bd:e1:d8:c9:ec:ce:c5:9e:96:5c:b7:b0:51:95:b7:af:6c:00:4d:c3:26:f8:15:be:b2:40:71:65`
   (the v3.2 post-quantum signer's ML-DSA certificate was not registered). Reading the
   certificates of a Play-signed APK needs apksigner on JDK 24 or later (ML-DSA); keytool cannot read an
   APK without a v1 signature.
5. Fill in **App content** (Policy › App content) with [the answers below](#app-content): privacy policy,
   app access, ads, content rating, target audience, data safety, advertising ID, government, financial,
   health and news declarations.
6. **Store settings** (Grow › Store presence › Store settings): category and contact details,
   [below](#store-settings). `bundle exec fastlane android metadata` resends the listing at any time.
7. **Countries**: decided, every country and region but mainland China. Play's API cannot set them (country
   availability is read-only there), so in Play Console: Test and release › Production › Countries/regions ›
   Add countries/regions › select all › Add › Save. Google Play is not offered in mainland China, so the list
   has no China to leave out. Do the same on any closed or open testing track that is used; internal testing
   has no country list.
8. **First release, in Play Console** (the API cannot do it): Test and release › Production › Releases ›
   0.1.0 › Edit release › Next › Save, then Publishing overview › Send changes for review, rolled out to 100 %.
   Play reviews it and publishes it. Later versions go up with `bundle exec fastlane android production`
   alone. A new personal developer account must first run a closed test with at least 12 testers for 14
   days; an organisation account does not (Bit Lake Lab's Ascua already has a production release).

### App Store

1. **A1. Create the app** in App Store Connect (Apps › + › New App) with the answers in
   [New App](#new-app).
2. **A2. Enable Increased Memory Limit** on the App ID (done on 2026-12-25): developer.apple.com › Certificates, Identifiers &
   Profiles › Identifiers › `com.bitlakelab.cavchat` › Capabilities › Increased Memory Limit › Save. The
   App Store Connect API cannot turn this capability on, and the app's entitlements ask for it (large models
   need the memory), so until then `fastlane ios build` stops at the provisioning profile. After saving,
   run `bundle exec fastlane ios build` again: it makes a new profile with the capability.
3. **A3. Export compliance** ([below](#export-compliance)): decided, standard encryption algorithms and not
   in France; from 0.1.1 it is answered for each build in App Store Connect, since Info.plist does not
   declare it.
4. `bundle exec fastlane ios beta` (or `release`): the build to App Store Connect. Done on 2026-12-25:
   0.1.0 (1), processed; no TestFlight groups were set up.
5. `bundle exec fastlane ios metadata`: texts, screenshots, age rating, review contact and notes, price
   (free), and the release type: released automatically as soon as Apple approves it. Countries are not
   touched unless `countries:true` is given ([Availability](#availability)). Done on 2026-12-25 (en-US,
   es-ES, es-MX), with build 1 selected on version 0.1.0.
6. Fill in **App Privacy** (App › App Privacy) with [the answers below](#app-privacy), and publish them.
7. On the version page: check that the age rating App Store Connect computed reads 18+
   ([Age rating](#age-rating)), and in Pricing and Availability turn off "Make this app available" for Mac
   (Apple silicon) and Apple Vision Pro ([Availability](#availability)) before Apple approves the version,
   since it is released as soon as it is approved.
8. `bundle exec fastlane ios submit`: sends version 0.1.0 with its latest processed build to App Review
   (or Add for Review › Submit in App Store Connect). Apple releases it on approval.

### A new version

1. In `composeApp/build.gradle.kts`, raise `appVersion` (every platform's version; the iOS builds' too) and
   `androidVersionCode` (one more). `MARKETING_VERSION` and `CURRENT_PROJECT_VERSION` in
   `iosApp/Configuration/Config.xcconfig` follow, for Xcode builds; fastlane takes the version from
   `appVersion` and the build number from App Store Connect.
2. Release notes: `fastlane/metadata/android/<en-US,es-ES>/changelogs/<version code>.txt` and
   `fastlane/metadata/ios/<en-US,es-ES>/release_notes.txt`.
3. `bundle exec fastlane android build` and `bundle exec fastlane ios build`, then, with the files they made,
   `bundle exec fastlane android production aab:<.aab>` and `bundle exec fastlane ios release ipa:<.ipa>`
   (it makes the new version in App Store Connect), the build's export compliance answer
   ([Export compliance](#export-compliance)), `bundle exec fastlane ios metadata` and
   `bundle exec fastlane ios submit`.

Not while the previous version waits for App Review: fastlane treats a version that is waiting for review
as the one being prepared and renames it to the new version. Wait until it is approved (or rejected).

### Sign in with Apple token revocation

Apple asks apps that offer Sign in with Apple to revoke the user's Apple tokens when the account is deleted
(App Review Guideline 5.1.1(v)). The builds after 0.1.0 (1) do it (0.1.0 (1) itself, sent to review on
2026-12-25, only deletes the account):

- **iOS**, where Apple accounts are made: Settings › Account › Delete account, for an account linked to
  `apple.com`, says that Apple will ask to confirm. On Delete account the system's Sign in with Apple sheet
  gives a fresh authorization code; the app sends it with the user's Firebase ID token to Firebase's
  `POST https://identitytoolkit.googleapis.com/v2/accounts:revokeToken` (`providerId: apple.com`,
  `tokenType: CODE`, the iOS key and bundle id), which exchanges it with Apple and revokes the tokens; then
  `DELETE /v1/me` deletes the account as before. Revoking needs the user to still exist, so it comes first.
  - Apple not confirming (the sheet closed, no connection, no Apple Account on the device, which shows
    "Sign in to your Apple Account"): nothing is deleted, the dialog says why and offers **Delete without
    Apple**, which deletes the account without revoking and says where to remove CavChat from the Apple
    Account. So a deletion never happens without the user's say, and never stays blocked on Apple.
  - Firebase or Apple refusing the revocation itself (or not answering within 20 s): the account is deleted
    all the same, and the notice tells the user to remove CavChat from their Apple Account (its settings ›
    Sign in with Apple). Only the user can finish that, and holding back the deletion they asked for would
    not revoke anything either. The app logs only the kind of failure (Firebase's reason, such as
    `INVALID_IDP_RESPONSE`, or Apple's error code), never a code or a token.
- **Android and desktop** have no Apple sheet to confirm with (Apple sign-in works only on iOS today): an
  Apple account is deleted as any other, and the dialog and the notice say where to remove CavChat from the
  Apple Account. So does the web's deletion page (https://cavchat.bitlakelab.com/delete-account).
- Accounts without Apple: unchanged.
- App Review notes (`notes.txt`, account deletion line) say so for these builds: send them (`ios metadata`)
  with the first of them, not while 0.1.0 (1) is the version in review.

What it relies on, in Firebase (project `cavchat-2a2ed`, provider `apple.com`): `clientId` and
`appleSignInConfig.bundleIds` set to `com.bitlakelab.cavchat`, and `codeFlowConfig` with team `PG4M46AS57`,
the Sign in with Apple key `A3PFV6N2M4` and its private key (kept in the BitLake Lab `.env` as
`CAVCHAT_APPLE_SIWA_KEY_ID` / `CAVCHAT_APPLE_SIWA_KEY_P8_B64`). If the key is revoked or replaced, update
`codeFlowConfig`; until then deletions still work, without revocation.

Tested: the deletion logic with fakes (`AccountManagerTest`: Apple or not, cancel, no connection, Apple's own
errors and Delete without Apple, refusals, timeouts, offline), the desktop dialog (`AccountUiTest`), and the request against the real project with a
throwaway user that has no Apple link (`AppleRevocationLiveTest`, which expects `INVALID_ACTION`). On
2026-12-25 a throwaway user given a made-up Apple link got `INVALID_IDP_RESPONSE … invalid_grant (The code
has expired or has been revoked)` for a made-up code: Firebase reaches Apple with the key, and only a real
code is missing. Not tested: a real Apple ID end to end on a device; worth one run with a real account
before or after the next release (sign in with Apple on an iPhone, delete the account, then check that CavChat
is gone from the Apple Account's Sign in with Apple list).

## Google Play answers

### Create app

| Field | Answer |
|---|---|
| App name | `CavChat: On-Device AI Chat` (30 characters at most; the listing title, `fastlane/metadata/android/en-US/title.txt`) |
| Default language | English (United States) – en-US |
| App or game | App |
| Free or paid | Free (it cannot become paid later) |
| Declarations | Developer Program Policies: accept. US export laws: accept (the app uses standard encryption, mass market; see [Export compliance](#export-compliance)). |

### App content

**Privacy policy**: https://cavchat.bitlakelab.com/privacy

**App access**: "All or some functionality in my app is restricted"? No: every feature works without an
account. The optional account (Settings › Account) uses Sign in with Google or Apple; a reviewer can use any
Google account, so no credentials are given. If Play asks anyway, the instructions: "No login is needed. The
optional account is created with Sign in with Google from Settings › Account; any Google account works. Models
are downloaded from the model picker at the top of the chat (Qwen3 0.6B is the smallest)."

**Ads**: No, the app has no ads.

**Content rating** (IARC questionnaire). Decided: the adult rating (18+). Category: All Other App Types.
Contact email: contact@bitlakelab.com.

The app's own screens show none of the themes below, but the answers are generated by open-weight models
chosen by the user, on the device, with no server-side filter: at the user's request they can write about
anything the model will. The questionnaire is answered for that generated text, which is what brings the
rating to the adult level truthfully:

| Question | Answer |
|---|---|
| Violence | Yes: realistic violence can be described in generated text, including strong descriptions; no images or animation of it |
| Fear / horror | Yes: frightening or horror themes in generated text |
| Sexuality | Yes: sexual content and nudity can be described in generated text; no images. Not designed or marketed for sexual content |
| Language | Yes: strong language and crude humour in generated text |
| Controlled substances | Yes: references to, and descriptions of, alcohol, tobacco and drug use in generated text |
| Gambling (real or simulated) | No |
| Users interact or exchange content with other users | No (conversations stay on the device; nothing is shared between users) |
| Shares the user's location with other users | No |
| Digital purchases | No |
| Unrestricted internet access (web browser, search engine) | No |
| Generative AI / AI-generated content (when asked) | Yes: unfiltered text from open-weight models the user downloads; every answer can be reported from the answer itself |

If an answer offers a choice between "implied" and "explicit/graphic" text, pick the stronger one for
violence, sexuality, language and substances: the models are not filtered, and the outcome must be the
adult rating (PEGI 18, USK 18, ESRB Mature 17+ or higher). Check the summary IARC shows before saving.

**Target audience and content**: decided, **18 and over only**. "Appeals to children": No. With no age
group under 18, the teen-content questions and the Families policy (under 13) do not apply.

**Data safety** (from the code; the privacy policy says the same):

- Does the app collect or share any of the required user data types? **Yes**.
- Is all user data collected encrypted in transit? **Yes** (HTTPS to Firebase, cavchat-api, Bit Lake Lab Support).
- Account creation: **Yes**, with OAuth ("Sign in with Google", "Sign in with Apple"); no username and password.
- Delete account URL: https://cavchat.bitlakelab.com/delete-account. In-app: Settings › Account › Delete account.
- Can users request that their data be deleted without deleting the account? Not as such: deleting the
  account deletes everything; support reports can be deleted on request (contact@bitlakelab.com). Answer
  "No" to the separate data-deletion question unless the support process is offered for it.

Collected (none is shared: Firebase/Google, MongoDB Atlas, Cloudflare, Vercel and Brevo process it on our
behalf as service providers). None is processed ephemerally. Every item is **optional** (the account and
reports are optional):

| Data type | From | Purposes |
|---|---|---|
| Personal info › Name | account (Google/Apple profile); name typed in a report | Account management, App functionality |
| Personal info › Email address | account; email typed in a report (for the reply) | Account management, App functionality |
| Personal info › User IDs | the account's Firebase user id | Account management, App functionality |
| Personal info › Other info | the profile picture link from Google/Apple | Account management |
| Location › Approximate location | country derived from the IP address of the account's sessions (shown in the device list) | Account management, Fraud prevention/security |
| Photos and videos › Photos | pictures attached to a report | App functionality (support) |
| App activity › Other user-generated content | the text of a report, including an AI answer the user leaves in it | App functionality (support) |
| App info and performance › Diagnostics | details sent with a report: app version, platform, OS version, device model, locale, model and runtime in use, GPU, memory | App functionality (support) |
| Device or other IDs | the installation id (random, per install) registered with the account's sessions, with the device name, model, OS and app version | Account management, Fraud prevention/security |

Not collected, and why:

- Conversations, prompts, attachments, voice messages and answers: processed only on the device.
- CavCode remote sessions: end-to-end encrypted between the user's own devices; the relay cannot read them.
- Dictation without a downloaded speech model goes to the operating system's recognizer (Google on
  Android) at the user's request; the app does not receive the audio.
- Model downloads: the file servers (our catalog on Cloudflare, the Ollama registry, Hugging Face) see the
  IP address of the download, as any download does; nothing is stored about the user.
- Skills that reach the internet (Wikipedia lookup, map): the request goes straight from the device to that
  service when the user runs the skill.
- No analytics, advertising or crash-reporting SDKs.

**Advertising ID**: No (the app does not declare `AD_ID` and has no ad SDK).

**Government apps**: No. **Financial features**: "My app doesn't provide any financial features".
**Health**: "My app does not have any health features". **News app**: No.

**Permissions**: nothing to declare. The app asks for the microphone (voice messages, dictation) at use;
photos come through the system picker (no media permission); `POST_NOTIFICATIONS`, `USE_BIOMETRIC` and
`READ_GSERVICES` come from libraries (Credential Manager, Firebase). No foreground services, no location,
no `QUERY_ALL_PACKAGES`.

**Generative AI policy**: users can report an answer without leaving the app (flag icon on every answer,
which opens the report form with the answer quoted). The listing does not promise unfiltered content.

### Store settings

| Field | Answer |
|---|---|
| App category | Productivity (**Decision**: Tools also fits) |
| Tags | up to five of Play's list that match: e.g. AI assistant, chat, productivity |
| Email | contact@bitlakelab.com |
| Website | https://cavchat.bitlakelab.com |
| Phone | optional, leave empty |
| External marketing | on (default) |

## App Store answers

### New App

| Field | Answer |
|---|---|
| Platforms | iOS |
| Name | `CavChat: On-Device AI Chat` (`fastlane/metadata/ios/en-US/name.txt`; must be unique in the App Store: if taken, `CavChat – Local AI Chat` in every locale) |
| Primary language | English (U.S.) |
| Bundle ID | `com.bitlakelab.cavchat` (already registered, with Sign in with Apple) |
| SKU | `cavchat-ios` (any unique text; never shown) |
| User access | Full access |

### App information

| Field | Answer |
|---|---|
| Subtitle | from `fastlane/metadata/ios/<locale>/subtitle.txt` (sent by `ios metadata`) |
| Category | Primary: Productivity; secondary: Utilities (`primary_category.txt`, `secondary_category.txt`) |
| Content rights | Contains, shows or accesses third-party content: Yes, with the rights (the open-weight models users download come from their publishers under their licences, shown before download); sent by `ios metadata` |
| Copyright | 2026 Bit Lake Lab LLC |
| Support URL | https://cavchat.bitlakelab.com/ (es: /es). The home page has the contact address. **Decision**: a dedicated `/support` page on the website would be better (today `/support` is a 404). |
| Marketing URL | https://cavchat.bitlakelab.com/ |
| Privacy policy URL | https://cavchat.bitlakelab.com/privacy (es: /es/privacy) |

### App Privacy

Tracking: **No** data is used to track users; the privacy manifest declares no tracking domains.

Data linked to the user (none used for tracking, advertising or analytics; collection is optional):

| Apple category › type | What | Purpose |
|---|---|---|
| Contact Info › Name | account profile; name typed in a report | App Functionality |
| Contact Info › Email Address | account; email typed in a report | App Functionality |
| Identifiers › User ID | Firebase user id | App Functionality |
| Identifiers › Device ID | the installation id registered with the account's sessions | App Functionality |
| Location › Coarse Location | country derived from the sessions' IP address | App Functionality |
| User Content › Photos or Videos | pictures attached to a report | App Functionality |
| User Content › Customer Support | report text (including an AI answer the user leaves in it) | App Functionality |
| Diagnostics › Other Diagnostic Data | details sent with a report (app and OS version, device model, model and runtime, GPU, memory) | App Functionality |

Not collected: the same list as Play's data safety above (conversations stay on the device; remote
sessions are end-to-end encrypted; Apple's speech recognition is Apple's service, used only without a
downloaded speech model).

### Age rating

Decided: **18+**. `fastlane/app-rating.json` (sent by `ios metadata`) answers the questionnaire for an
unfiltered local AI chat: the open-weight models can write, when asked, about alcohol, tobacco and drugs,
sexual content, realistic violence, weapons, horror, profanity, mature themes and medical information, so
those are "frequent or intense" (alcohol/drugs, sexual content and realistic violence at that level are
what Apple's table maps to 18+). Graphic sexual content and prolonged graphic violence stay "none" (either
would make the app unrated, which the App Store does not publish). No ads, no messaging between users, no
user-generated content shared with others, no web browser, no gambling, no loot boxes, no parental
controls or age assurance. App Store Connect shows the computed rating: it must read 18+.

### Export compliance

CavChat uses standard encryption beyond the operating system's: besides HTTPS through Apple's networking
and CryptoKit, the direct connections to CavCode (`cavchat-p2p`, linked into the app) use QUIC/TLS
(rustls, ring) and AES-GCM/Ed25519 from Rust crates. In Apple's questionnaire that is "Standard encryption
algorithms instead of, or in addition to, using or accessing the encryption within Apple's operating
system". For the US it is a mass-market item (EAR 740.17(b)(1), 5D992.c), with no documents to upload to
Apple. For France, Apple requires the French encryption declaration (ANSSI) to be uploaded before the app is
offered there.

Decided on 2026-12-25: the answer "standard encryption algorithms", and France left out of the countries
(no ANSSI declaration filed). Build 0.1.0 (1) went to review carrying `ITSAppUsesNonExemptEncryption =
false` (App Store Connect reads it from Info.plist on upload and does not let it be changed afterwards).
From 0.1.1, `iosApp/iosApp/Info.plist` has no `ITSAppUsesNonExemptEncryption`, so the answer is given for
each build:

- A new build waits in App Store Connect with "Missing Compliance" and cannot be submitted (`fastlane ios
  submit` stops with "Export compliance is required to submit") until it is answered: TestFlight › the
  build › Manage › "Standard encryption algorithms instead of, or in addition to, using or accessing the
  encryption within Apple's operating system" › not available on the App Store in France. Apple then asks
  for no documents.
- Through the App Store Connect API the same build attribute is `usesNonExemptEncryption`
  (`PATCH /v1/builds/{id}`), still empty on a build uploaded without the Info.plist key.

Apple creates no encryption declaration, and so no `ITSEncryptionExportComplianceCode`, for this answer: a
declaration exists only when documents are required. Both other routes were refused on 2026-12-25:

- `POST /v1/appEncryptionDeclarations` with `containsProprietaryCryptography: false`,
  `containsThirdPartyCryptography: true` and `availableOnFrenchStore: false`: 409, "Cannot create
  appEncryptionDeclarations unless either containsProprietaryCryptography is True or
  containsThirdPartyCryptography and availableOnFrenchStore are both True".
- A build with `ITSAppUsesNonExemptEncryption = true` and no code: refused on upload with ITMS-90592,
  "Invalid Export Compliance Code. The export compliance key value [] in the app's Info.plist doesn't match
  the key value of the app's export compliance documentation".

So the key stays out of Info.plist: `true` needs a code this answer never gets, and `false` is not the
answer. If France is added one day, the ANSSI declaration is uploaded to App Store Connect as the app's
encryption documentation; once Apple approves it, its code goes in Info.plist as
`ITSEncryptionExportComplianceCode`, next to `ITSAppUsesNonExemptEncryption = true`.

Google Play asks nothing beyond accepting the US export laws declaration.

### App Review

- Contact: from the stores `.env` (`APPLE_REVIEW_*`), sent by `ios metadata`.
- Demo account: none needed (everything works without an account; the notes say so).
- Notes: `fastlane/metadata/ios/review_information/notes.txt` (purpose, how to use it, the account,
  deletion, reporting answers, external services, why the Increased Memory Limit and local network
  settings, regions).

### Availability

- Price: Free (sent by `ios metadata`).
- Countries: decided, every territory but mainland China (CHN), where generative AI services need a
  licence, and new territories as Apple adds them. Set on 2026-12-25 through the App Store Connect API
  (`POST /v2/appAvailabilities`: 174 territories, CHN off, `availableInNewTerritories` on); France (FRA)
  was taken off on 2026-12-25 ([Export compliance](#export-compliance)), which leaves 173. Later changes go
  in Pricing and Availability. For a new app, `bundle exec fastlane ios metadata countries:true` does the
  same (`CAVCHAT_EXCLUDE_TERRITORIES`, default `CHN,FRA`), except that deliver leaves new territories off.
- Mac (Apple silicon) and Apple Vision Pro: turn "available" off. The desktop app is distributed on its own,
  and the iPad build has not been tested on those devices.

## Listings

| | Google Play | App Store |
|---|---|---|
| Title / name | `CavChat: On-Device AI Chat` / `CavChat: chat de IA local` | same |
| Short description / subtitle | ≤ 80 characters, `short_description.txt` | ≤ 30, `subtitle.txt` |
| Description | `full_description.txt` | `description.txt` (the same text for iPhone and iPad) |
| Keywords | (none in Play) | `keywords.txt`, ≤ 100 bytes |
| Release notes | `changelogs/<version code>.txt` | `release_notes.txt` (App Store Connect takes none for a first version: deliver skips it) |
| Icon | `fastlane/store/google-play/icon.png` (512 px, from `composeApp/icons/cavchat-play-store-512.png`) | from the build (`AppIcon`) |
| Feature graphic | `fastlane/store/google-play/feature-graphic-<en,es>.png` | — |
| Screenshots | `fastlane/store/google-play/screenshots/phone/<en,es>` (1080×1920) | `fastlane/store/app-store/screenshots/<iphone-6.9,ipad-13>/<en,es>` |

The texts keep to what the website says: open-weight models on the user's device, private and offline
after the download, free, optional account, no figures that were not measured. The interface is in English
with parts in Spanish; the Spanish listing says so.
