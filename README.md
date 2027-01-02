<img src="docs/images/cover.webp" width="100%" alt="Wrappli: any website as its own Android app">

# Wrappli

Turn websites into standalone Android apps, each one a real, separate app.

Share a link to Wrappli (or type an address), check the name, icon and color it read from the
site, and tap **Create app**. Wrappli builds the app right on your phone and installs it. No
computer, no server, no account.

## Screenshots

<p><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1_home.png" width="140" alt="Your apps"> <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2_new_app.png" width="140" alt="New app"> <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3_app_menu.png" width="140" alt="An app and its menu"> <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4_edit.png" width="140" alt="The settings of an app"> <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5_icon_color.png" width="140" alt="Choosing the icon"></p>

## Why separate apps

To Android, every app Wrappli creates is a different app. That is what makes it more than a
home-screen shortcut:

- **Its own network route.** Firewalls and VPN apps that work per app (RethinkDNS, for example)
  can send each site through a different connection, such as work sites through the work VPN.
- **Its own storage.** Sign-ins and site data of one app are invisible to the others and to your
  browser. Your browser can stay in incognito while these apps stay signed in.
- **Copies.** A second app for the same site, for a second account.

## Features

**Making apps**

- **Quick setup**: share a link, or type an address or a site's name, and the name, icon and colors are filled in
- **HTML files**: make an app from an HTML file on your phone
- **Multiple accounts**: each app has its own sign-ins and storage, and you can make copies of an app
- **Icon editor**: one of the site's icons, one you search for by name, or your own picture, with background, size, shape, color and style
- **Default settings**: what new apps start with, also for the apps you already have
- **Sharing**: send an app with its settings as a link
- **Updates**: update all your apps at once and stay signed in
- **Backup**: save your apps and their settings in a password-protected file
- **Home screen widget**: your apps, the most used first

**Reading and browsing**

- **Layout**: a header bar, a floating menu button or no menu at all, with or without the system bars, in the screen orientation you choose
- **Dark mode**: for each app, also on sites that don't have one
- **Reader view**: only the article's text and pictures
- **Zoom and text size**: pinch to zoom works on every site
- **Find in page**: search for words on the page you're reading
- **Print**: print a page or save it as a PDF
- **Downloads and uploads**: save files, pictures and videos, with a question first and a progress bar, and send files to sites
- **Desktop site**: see the version made for computers
- **Auto refresh**: reloads the page at the interval you set
- **Offline use (experimental)**: pages you visited can open without a connection

**Ad blocking and add-ons**

- **Ad blocking**: blocks ads, trackers and "get our app" banners, with the filter lists you choose
- **User scripts**: add them from Greasy Fork, a link or a file
- **Extensions (experimental)**: Chrome and Firefox extensions, such as uBlock Origin, added once and turned on in the apps you choose

**Video, sound and notifications**

- **Push notifications**: from sites that offer them, also while the app is closed
- **Background playback**: sound keeps playing with the screen off, with lock screen controls
- **Picture-in-picture**: a video you're watching continues in a small floating window
- **Full-screen video**: turns with the video's shape, or as you hold the phone

**Links and files**

- **Link handling**: links to a site open in its app, and links to other sites can open in their own apps or in the browser, with exceptions you set
- **File handling**: apps of sites that open files, such as Photopea, can appear in Android's "Open with"

**Privacy and security**

- **VPN friendly**: VPN and firewall apps that work per app, such as RethinkDNS, can treat each site separately
- **Passwords and passkeys**: each app can save and fill its own, encrypted on your phone (off until you turn it on)
- **App lock**: opens with your fingerprint, face or screen lock
- **Incognito**: an app can forget everything each time it closes
- **Site permissions**: allow the camera, microphone and location for each site
- **Secure connections**: unencrypted pages are blocked, with exceptions for devices at home

**Devices and languages**

- **Android TV (beta)**: use Wrappli and its apps with the remote, jumping between links or moving a pointer
- **Languages**: 21, and each app can have its own

## What these apps are not

They are WebView apps, not full Progressive Web Apps:

- **Notifications only from sites that send them.** A site must offer push notifications itself
  (Telegram Web does, for example). Some sites offer them only in a desktop browser, and Gmail's
  mobile site has none. Background sync, badging and similar PWA APIs are not available.
- **Notifications go through Mozilla's push server**, the one Firefox uses. Wrappli keeps one connection
  to it for all your apps, only if you allow a site to notify you. Each message is encrypted for the
  app on your phone.
- Shared files are not passed to sites yet, only text and links.
- Sites that ask for a password in a browser dialog (HTTP authentication) work only when the user name and password are in the app's address.
- The floating video window does not work well with every site.

## Extensions

- **Chrome's and Firefox's both work.** They are built almost the same way: scripts and pages that use a
  shared set of functions. Android's WebView can't run extensions, so Wrappli runs their scripts and
  provides those functions. Nothing from Firefox's engine is in the apps: they run only on WebView,
  which is Chromium.
- **Experimental.** Not every function is covered, so some extensions won't work. They need Android
  System WebView 146 or later, which Android 9 doesn't get.
- **Off until you turn them on**, in each app you choose. Before adding an extension Wrappli shows what it
  asks for, and an update that asks for more needs your approval first.
- **Add only extensions you trust.** As in a browser, an extension can read and change the pages it runs
  on. It can't reach the pages or sign-ins of your other apps, and its own settings and data are separate
  in each app unless you choose to share them.

## The signing key: back it up

All your apps are signed on the phone with one key that Wrappli creates. Android only accepts an
update signed with the same key. **If the key is lost (Wrappli uninstalled, phone reset without a
backup), your apps can never be updated again**: only removed and created anew, losing their
data. So make a backup: Wrappli's **Settings** (the gear) → **Backup…** saves the key and the settings of all your
apps in one password-protected file; **Restore…** on a new phone brings them back and installs the
apps again. Android's own backup works too, when it is end-to-end encrypted (Seedvault). Sign-ins, saved
passwords and passkeys, and site data stay inside each app and are not in the backup, and neither are
extensions.

## Install

<a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/arikw/wrappli"><img src="https://raw.githubusercontent.com/ImranR98/Obtainium/main/assets/graphics/badge_obtainium.png" alt="Get it on Obtainium" height="54" align="middle"></a>
<a href="https://rookieenough.github.io/Orion-Data/redirect.html?id=wrappli"><img src="https://raw.githubusercontent.com/RookieEnough/Orion-Store/refs/heads/main/assets/orion-badge.png" alt="Get it on Orion Store" height="38" align="middle"></a>

- **Obtainium**: tap the button on your phone, or add `https://github.com/arikw/wrappli` in
  Obtainium; it installs and updates Wrappli from the releases here.
- **Orion Store**: if you have this open-source app store on your phone, the button opens Wrappli in it.
- **APK**: download [`wrappli.apk`](https://github.com/arikw/wrappli/releases/latest/download/wrappli.apk) from the latest release.
- **F-Droid**: planned.

Android 9 or later (9 on trial), on phones, tablets and Android TV. No Google Play Services, no analytics, no telemetry: Wrappli only connects to
the sites you ask it to read, to what you turn on yourself (filter lists, extensions, notifications), to
Wikidata when you look for a site by its name, to public icon collections (through jsDelivr) when you search them for an icon, and once a day to GitHub to see if there is a new Wrappli version (it
sends nothing about you or your apps; turn it on or off under **Check for updates** in Wrappli's settings). Installed with
Obtainium or an app store, this check starts off; if you installed from F-Droid, Wrappli asks once whether you want it.

### The APK is built from this code

For every release, GitHub builds Wrappli from the release's source code on its own servers and
checks that the APK in the release is exactly that build, apart from its signature (the result is
on the **Verify release** run in the Actions tab). GitHub then signs a statement that this APK
was built from that commit. To check an APK you downloaded, with the
[GitHub CLI](https://cli.github.com/):

```
gh attestation verify wrappli.apk --repo arikw/wrappli
```

## For developers

- [`docs/DEVELOPMENT.md`](docs/DEVELOPMENT.md): how Wrappli works inside, where to find things in the code, and how to build and change it
- [`CONTRIBUTING.md`](CONTRIBUTING.md): before a pull request
- [`docs/RELEASING.md`](docs/RELEASING.md): how a release is made

## License

Copyright (C) 2026 Arik W. (https://wzmn.net)

Free software under the **GNU General Public License v3.0 or later** ([`LICENSE`](LICENSE)). A
commercial license is available on request: [open an issue](https://github.com/arikw/wrappli/issues).
Details: [`LICENSING.md`](LICENSING.md).
