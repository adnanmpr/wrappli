# Developing Wrappli

How Wrappli is put together, where to find things in the code, and how to build and change it. For
what the app does, see the [README](../README.md); for releases, [RELEASING.md](RELEASING.md); before
a pull request, [CONTRIBUTING.md](../CONTRIBUTING.md).

Most source files open with a comment that explains what the file does and why it is done that way.
This document is the map; those comments have the details.

- [The idea](#the-idea)
- [Build and try it](#build-and-try-it)
- [Modules](#modules)
- [How an app is made](#how-an-app-is-made)
- [How Wrappli and its apps talk](#how-wrappli-and-its-apps-talk)
- [Settings and updates](#settings-and-updates)
- [What is kept, and the signing key](#what-is-kept-and-the-signing-key)
- [Inside an app](#inside-an-app)
- [Where to find things](#where-to-find-things)
- [How to add…](#how-to-add)
- [Tests](#tests)
- [Conventions](#conventions)

## The idea

Every website becomes its own APK with its own package name, and so its own Linux user ID. Android
therefore keeps each site's cookies and data apart, and firewalls and VPNs can treat each one
separately.

Nothing is compiled on the phone. A small prebuilt app, the **template**, is copied, patched, signed
and installed by Wrappli, called the **manager** in the code. The template's code is in `shell/`, so
the code also calls the finished apps **shells**.

## Build and try it

Builds run in a container (`docker/builder.Containerfile`: a JDK and the Android command-line
tools), so only [podman](https://podman.io/) is needed. Gradle caches and the debug keystore live in
the `wrapp-gradle` volume, so the debug signature stays the same between builds.

```
# the image, once (or after changing the Containerfile)
podman build -t localhost/wrapp-builder - < docker/builder.Containerfile

scripts/gradle assembleDebug     # manager/build/outputs/apk/debug/manager-debug.apk
scripts/gradle test              # all unit tests
```

A debug build cannot be installed over a released Wrappli, because the signature differs. **Don't
uninstall the released one to make room**: its signing key goes with it, and the apps it made can
never be updated again. To have both, build the `smoke` variant, a release build with a package name
of its own:

```
scripts/gradle :manager:assembleSmoke     # manager/build/outputs/apk/smoke/manager-smoke.apk
```

To look at a change in the template without going through Wrappli, `DemoApk` (in the `apkengine`
tests) writes a single app, `net.wzmn.wrappli.demo`:

```
podman run --rm -v "$PWD:/app:Z" -v wrapp-gradle:/gradle -w /app \
  -e WRAPPLI_DEMO_OUT=/app/demo.apk \
  -e 'WRAPPLI_DEMO_CONFIG={"name":"Demo","startUrl":"https://example.org/","menuStyle":"header"}' \
  localhost/wrapp-builder ./gradlew --console=plain :apkengine:test --tests '*DemoApk*' --rerun
```

It is signed with a new key each time, so uninstall the previous one first. The other options are
listed at the top of `DemoApk.kt`.

Versions are pinned in `gradle/libs.versions.toml`; the Gradle wrapper is checked by checksum.

## Modules

| Module | What it is |
|---|---|
| `manager/` | Wrappli itself (Jetpack Compose). Creates, edits and updates the apps, and carries the built template inside it. |
| `shell/` | The template: a full-screen WebView and everything around it. Android views, no Compose, and very few libraries, because every app carries a copy. |
| `apkengine/` | Pure JVM library, no Android dependencies: patches the template, aligns the zip and signs it; package names; the backup file. |
| `webmanifest/` | Pure JVM library, used by both `manager` and `shell`: reads a site's HTML and Web App Manifest, and holds other logic that needs no Android (ad rules, user scripts, push encryption, passkeys). |

The two JVM libraries hold the logic that most needs tests, so it is tested quickly and without an
emulator.

The manager's build depends on `:shell:assembleRelease`: the template's unsigned release APK is
copied into the manager's generated assets as `template.apk`. Nothing generated is committed.

## How an app is made

1. **Read the site** (`SiteFetcher`, `webmanifest`): the page and its Web App Manifest give the name,
   colors, icons, start address, scope, shortcuts, share target and link handlers; the page's own
   title, icons and theme color fill in what is missing. A site that refuses a plain request is read
   with a hidden WebView (`WebPageReader`). A site the manager cannot reach at all (behind a VPN or a
   sign-in) is read later by the app itself, which reports to the manager (`MetadataReporter`).
2. **Make the icon** (`IconRules`, `Icons`): the best of the site's pictures, laid out as an Android
   adaptive icon.
3. **Patch the template** (`ApkEngine`, with [ARSCLib](https://github.com/REAndroid/ARSCLib)):
   package name, label, version, link hosts and link schemes in the binary manifest. Every attribute
   that starts with the template's package name is renamed, so two apps never conflict. The icon
   files are replaced, and the app's settings go into `assets/wrapp.json`.
4. **Align and sign**: `resources.arsc` stored and 4-byte aligned, then signed v2 + v3 with
   [apksig](https://android.googlesource.com/platform/tools/apksig).
5. **Install** (`Installer`) with `PackageInstaller`. An update has the same key and a higher version
   code, so the app keeps its data. On Android 12 and later, Wrappli can update the apps it installed
   without asking each time.

**Package names** (`PackageNames`) are the site's host reversed plus a short hash
(`com.example.www.h…`, under Wrappli's own prefix), with `.c2`, `.c3`… for copies.

**An app from an HTML file** (`LocalFiles`, `LocalFile`) carries the file inside it and shows it at an
address that exists only in that app, under `.file.wrappli.invalid`.

## How Wrappli and its apps talk

The manager and the apps are signed with different keys, so Android's `signature` permissions cannot
protect the channel between them. Both sides check certificates in code instead.

- **App → manager:** `ShellLinkProvider`, a `ContentProvider` that answers `call()`. It accepts only
  an app that is in its list and signed with this phone's signing key. The app, in turn
  (`ManagerLink`), checks that the provider belongs to the manager whose certificate hash is in its
  `wrapp.json`. The `when` in `ShellLinkProvider.call` lists everything an app can ask for; the most
  used is `status`, asked each time the app comes to the front. Large files (ad lists, extensions,
  user scripts) are handed over as read-only file descriptors.
- **Manager → app:** `SiteDataProvider` in the app, which answers only the manager, for what the app
  keeps itself (site permissions, trusted certificates, text size). Besides that there are explicit
  broadcasts (`ReadSiteReceiver`) such as "read your site again" or "your settings changed". Anyone
  could send those, so an app never takes settings or orders to delete from them: it asks the manager
  through the checked channel.
- **Finding the apps:** through an intent filter with an action of Wrappli's own, without
  `QUERY_ALL_PACKAGES`.

## Settings and updates

Each app has a record in the manager (`AppRecord` in `AppStore`, a JSON file per app). Its settings
reach the app in two ways:

- **Built in:** `AppFactory` writes them into the APK as `assets/wrapp.json`. The name, the icon and the
  links the app opens can change only this way, by building and installing the app again.
- **Live:** settings listed in `SettingVersions.LIVE_KEYS` are also sent through the provider and take
  effect without installing anything. In the app, `ShellConfig` puts them over the built-in ones.

The template changes with Wrappli, but an app keeps the template it was built with until it is
updated. Two things follow from that:

- `TemplateNotes` is a numbered list of the changes a user would notice. Each record remembers the
  last note its app was built with (`notesSeen`); an update shows the notes after it.
- `SettingVersions.SINCE` says from which note on the apps know each setting. An older app shows the
  setting as "needs an update".

An update always builds the app from the current template, never step by step, so an app may skip any
number of versions. New settings therefore need a default for records that lack them, and new
code in the template must still understand what older versions kept on the phone.

## What is kept, and the signing key

- **The signing key** (`KeyRepository`): one EC P-256 key, made on the phone, signs all of its apps. It
  must be exportable for backups, so it cannot live in Android Keystore itself: it is kept as a PKCS#12
  encrypted with AES-256-GCM under a Keystore key (StrongBox when available). If it is lost, the
  apps can never be updated.
- **Backups** (`Backups`, `BackupFile`): one file with the key, the records, the icons and Wrappli's
  settings, encrypted under the user's password (AES-256-GCM, PBKDF2-HMAC-SHA256). Sign-ins and
  cookies are not in it, because the manager cannot reach them. Android's own backup gets the key only
  when that backup is end-to-end encrypted (`ManagerBackupAgent`).
- **Each app** keeps its own cookies, site data, permissions, passwords and passkeys in its private
  storage.

## Inside an app

`MainActivity` holds the page. A site opened over it (`PopupHost`) shares its features through
`PageClients.kt`: something added there works in both.

WebView lacks much of what a browser has, and the apps fill many of the gaps. The usual method is a
script that runs before the page's own (a document-start script) and talks to the app through a
message channel. `addJavascriptInterface` is never used.

### Push notifications

WebView has neither the Notification API nor Web Push.

- **The page** gets `Notification`, `PushManager` and `registration.pushManager` from a script
  (`WebPush`), limited to the app's own origins. Subscribing asks the user, per site
  (`SitePermissions`).
- **The address** comes from a UnifiedPush distributor. The manager is one, for its own apps only:
  `MozillaPush` keeps one WebSocket to Mozilla's push server, in a foreground service that runs only
  after the user turned it on and while some app is registered. Unlike other distributors it passes
  on the `Encryption` / `Crypto-Key` headers, so the older `aesgcm` format can be read as well as
  `aes128gcm` (`WebPushCrypto`).
- **A message** arrives as a broadcast (`PushReceiver`), is decrypted, and is posted by a hidden
  WebView to the site's own service worker, which decides what to show. The app fetches the service
  worker's script itself and puts a part of its own in front, which turns `showNotification`,
  `notificationclick` and the like into requests to `/__wrappli__/…` that the app answers.
- **With the battery saver on**, Android gives an app in the background no network. The manager binds
  to the app while it handles a message (`PushHold`), which gives it the network back.

### Ad blocking

Off until the user turns it on in the manager (`AdBlock`). The lists come from the public catalog
RethinkDNS uses, plus EasyList's page rules, and are downloaded only when the user turns blocking on,
opens the choice of lists or taps "Update now".

The manager turns them into two files that every app maps into memory, so all the apps share one
copy: the blocked domains (`DomainSet`, sorted 64-bit hashes) and the page rules with an index
(`AdRulesFile`; the rules themselves are read by `AdFilters`, the part of the Adblock Plus syntax a
WebView can use). The rules are also kept as text, for apps made before the indexed file. In the app,
`AdBlocker` refuses matching requests and hides ad boxes with a style sheet. The app's own site is never
blocked by a domain list.

### Chrome extensions

Added once in the manager (`ExtensionStore`) from Chrome's or Firefox's store or a file, and turned
on per app. They need WebView 146 or later.

In the app (`Extensions`), each extension has an address that exists only there. Content scripts run
in a JavaScript world apart from the page's. The background part is a real service worker (Manifest
V3) or a hidden page (Manifest V2). `assets/ext/api.js` provides the `chrome.*` functions; what needs
the app ends in `Extension.call`. An extension can keep its data in each app, or share it between all of
them through the manager (`ExtensionData`).

Not supported, among others: `permissions.request` (always refused), `cookies`, `notifications`, and
declarative network rules (kept but not applied).

### User scripts

Greasemonkey-style scripts, a list per app, kept in the manager. The app's settings carry only the
list's hash; when it changes, the app fetches the list again (`UserScriptRunner`). `UserScripts` in
`webmanifest` reads the script headers and matches addresses.

### Passwords and passkeys

Kept by each app itself (`Secrets`), never by the manager. Each one is encrypted with a key that is
itself locked by a Keystore key, which works once per fingerprint, face or screen lock. `Passwords`
offers to save and fill, only on the exact same origin; `Passkeys` answers `navigator.credentials`
(`WebAuthn` holds the format). The origin always comes from the WebView, never from the page.

### Links

- A link to the app's own site stays in the app; the site's other addresses are recognized only when
  the site itself declares them (`AppHosts`, `LinkDomains`) or the user adds them.
- A new window to another site opens over the page (`PopupHost`); one to the app's own site opens as
  another screen (`WindowActivity`).
- A link that another app on the phone opens can go there (`OtherApps`), by a choice kept in the
  manager for all the apps (`OtherAppLinks`).
- "Sign in with…" can go through the Wrappli app of the other site, where the user is already signed
  in (`SignInActivity`).

### Downloads

The app downloads files itself, not through Android's DownloadManager, which would use neither the
app's VPN route nor its sign-ins (`Downloads`). `blob:` files are read by the page and passed over in
pieces (`DownloadHooks`). A file that answers a POST form is refused on purpose: getting it would mean
sending the form a second time.

### Sharing an app as a link

`ShareLink` writes an app's name, address and settings after the `#` of a link to
https://wrappli.wzmn.net/app/, a part browsers do not send to the server. Android opens such links in
Wrappli without asking, because the site's `.well-known/assetlinks.json` names the release certificate.
Without Wrappli, the page leads to installing it.

Links come from strangers. `ShareLink.read` takes only known settings, checks their values, and never
takes the app lock, link schemes or addresses of other sites. User scripts are sent only when the
sender ticks it, as addresses, and are added only when the receiver ticks it too.

## Where to find things

In the template (`shell/src/main/java/…/shell/`):

| For | Look in |
|---|---|
| Settings as the app reads them | `ShellConfig` |
| Header bar, page menu, floating menu button | `HeaderBar`, `PageMenu`, `PageMenuPopup`, `MenuTab`, `TwoFingerTap` |
| Long press on a link or a picture | `LongPressMenu` |
| Full screen, camera cut-out, screen orientation | `Fullscreen`, `CameraStrip`, `ScreenTurn` |
| Video, floating window, "now playing" card | `MediaWatch`, `MediaService`, `FloatingVideo`, `VideoPosters` |
| Light and dark, playing in the background | `Appearance` |
| Text size, zoom, reader view, find in page | `TextAndZoom`, `Reader`, `FindInPage` |
| What sites see of the app (user agent, display mode) | `Identity`, `DisplayMode` |
| Camera, microphone, location, DRM | `SitePermissions` |
| Certificates, plain http, error pages | `ConnectionProblems`, `LocalNetwork`, `ErrorScreen` |
| App lock, incognito | `AppLock`, `Incognito` |
| Offline use, auto refresh, pull to refresh | `Offline`, `AutoRefresh`, `PullToRefresh` |
| Updates offered inside the app | `AppUpdates`, `AfterUpdate` |
| Files opened with the app, sharing to it, shortcuts | `FileLaunch`, `SiteActions` |
| Android TV: remote control | `TvRemote`, `assets/tv-links.js` |
| Android 9 | `Android9` |

In the manager (`manager/src/main/java/…/manager/`):

| For | Look in |
|---|---|
| Home screen, new-app form and an app's settings screens | `MainActivity`, `AddApp`, `AppSettingsActivity` |
| What those screens do: creating, saving, "Update all" | `ManagerController`, `UpdateService` |
| Records of the apps | `AppStore`, `AppDefaults` |
| Finding a site by its name | `SiteSearch` (Wikidata) |
| Icons: from the site, search, one-color | `IconRules`, `Icons`, `IconSearch`, `ThemedIcon` |
| Wrappli's own settings and its new versions | `WrappliSettingsScreen`, `SelfUpdate` |
| Notifications screen and the push connection | `NotificationsScreen`, `MozillaPush`, `PushListenerService` |
| Home screen widget and shortcuts | `AppsWidget`, `HomeScreen` |

## How to add…

**A text.** In English in `res/values/`, and translated in each `res/values-*/` language folder of the
same module.

**A change to the template that users will notice.** Add a note at the end of `TemplateNotes`, with
the next number. Notes are never renumbered or removed.

**A setting for the apps.**

1. `AppStore`: the field in `AppRecord` with a default, and writing and reading it as JSON.
2. `ShellConfig`: the field, its parsing (unknown values become the default) and, if it is live, its
   place in the list of live keys. Then the code that uses it.
3. `AppFactory`: the value in the app's config.
4. `SettingVersions`: `LIVE_KEYS` and `SINCE`, with the number of a new note in `TemplateNotes`.
5. `ManagerController` (the form's state, for a new app and for an existing one), and in
   `MainActivity` the row itself, its place in `FINDABLE` (search in the settings), and its name and
   value for the default settings.
6. `AppDefaults` and, if it may travel in a link from a stranger, `ShareLink`.

`AppRecordJsonTest`, `AppDefaultsTest`, `SettingVersionsTest` and `ShareLinkTest` cover the records, the
defaults, the note numbers and the links; add the setting to `AppRecordJsonTest`.

## Tests

- `webmanifest`: HTML and manifest fixtures, ad rules, link rules, user script headers, passkey and push
  formats (with the example from RFC 8291).
- `apkengine`: run against the real built template: package and label changed, no template package
  name left, icons and settings replaced, alignment, `ApkVerifier` v2 + v3, the same input giving the
  same bytes, and `aapt2 dump badging` when the SDK is present. Also the backup file.
- `manager`: records as JSON, default settings, setting versions, share links, version numbers, icons.
- On a phone: by hand. There are no emulator or UI tests. The release build is shrunk by R8, so
  check a change there too (the `smoke` variant).

## Conventions

- **Network:** Wrappli connects only for something the user asked for, and for the daily look for a new version (`SelfUpdate`: can be turned off, off at first when installed by an app store), and the apps only
  for their sites and for features the user turned on. No Google Play Services, no analytics.
- **Generic rules, not lists of sites:** fixes work from what a page or a manifest says, not from its
  address.
- **Size:** every app carries the template, so think twice before adding a library to it.
- **Names in the template's manifest:** class names are fully qualified, never relative, because the
  package attribute is rewritten for every app. Anything that contains the package name must start
  with it, so that the engine renames it.
- **Android versions:** Android 9 (API 28) and later. Guard newer calls with a version check, and run
  `scripts/gradle :shell:lintDebug :manager:lintDebug --continue`: no new `NewApi` findings.
- **Reproducible builds:** the same source must give the same APK (see [RELEASING.md](RELEASING.md)).
