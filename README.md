# Chronicle.Service.Scrobbler.Netflix

[![Latest Release](https://img.shields.io/github/v/release/thegoddamnbeckster/Chronicle.Service.Scrobbler.Netflix?label=Chronicle.Service.Scrobbler.Netflix&color=b20710)](https://github.com/thegoddamnbeckster/Chronicle.Service.Scrobbler.Netflix/releases/latest)

Netflix playback scrobbler for [Chronicle](https://github.com/thegoddamnbeckster/Chronicle).

Sends what Netflix is playing (movies and TV episodes: title, progress, completion) to your Chronicle server, whichever Netflix profile is watching. After setup it shows nothing unless you open it.

**App ID:** `com.chronicle.netflix.tv` (Android TV)
**Version:** 0.2.1
**Platform:** Android TV (tried on an NVIDIA SHIELD only). The Windows extension and the phone app are not built.
**Auth:** QR code device authentication (no password typed into the TV), or your Chronicle password once, never saved
**Status:** The Android TV app builds, its tests pass, and it has reported playback from one SHIELD. Releases are on the GitHub releases page.

---

## Table of Contents

- [Overview](#overview)
- [Requirements](#requirements)
- [Setup](#setup)
- [Settings](#settings)
- [When Netflix cannot be identified](#when-netflix-cannot-be-identified)
- [After updating the app](#after-updating-the-app)
- [Known limits](#known-limits)
- [Permissions and access](#permissions-and-access)
- [Repository Structure](#repository-structure)
- [Building](#building)
- [License](#license)

---

## Overview

Netflix offers no way to ask what is playing. The app gets it from the speech Netflix produces for its voice guidance: it becomes the TV's speech engine, picks the title, episode, time remaining and playback state out of what Netflix says, and answers Netflix with silence. Playback position comes from the media session, which needs notification access. Chronicle receives a report every 30 seconds while playing, one when you pause, and one when playback ends or you back out.

Android setup needs no browser and no computer. A browser is only an option for downloading the install file.

---

## When Netflix cannot be identified

If Netflix has played for 5 minutes and the app still has nothing it can report, it tells your Chronicle server, which puts up a notification there naming the TV. Nothing is shown or said on the TV. It tells once, and not again until something has been identified (or the app has restarted). Chronicle has to be new enough to accept it.

---

## Requirements

- An Android TV with Netflix, and Netflix's voice guidance set to **English**: the app understands only English announcements. Anything it does not recognise is not reported.
- A running Chronicle server the TV can reach. Chronicle has to be new enough to accept the per-TV watched setting (see [Settings](#settings)).
- A phone to scan the sign-in code (or type your Chronicle user name and password on the TV instead).

---

## Setup

1. Install the APK on the TV and open the app.
2. Read why it needs Network debugging and select **Continue**.
3. Turn on **Network debugging** in Developer options (a button opens it), come back and select **Set up**.
4. Select **Continue**, then allow debugging when the TV asks. Leave **Always allow** unticked.
5. The TV looks for Chronicle and shows a QR code. Scan it with your phone, sign in to Chronicle if asked, and approve the TV. The history goes to the user who approves it. A countdown shows how long the code lasts, and the TV says **Connected to Chronicle!** when it is done.
6. Turn Network debugging off again if you do not use it for anything else.

If Chronicle is not found, enter its address, the same one you would open in a browser. If you would rather not use a phone, select **Type password instead** and enter your Chronicle user name and password. All typing uses a keyboard the app draws on the TV and the remote works, whatever keyboard the TV is set to use.

---

## Settings

### When something counts as watched

This is set on each TV. Open Chronicle Netflix and select **Watched at 90%**, then **Lower** or **Higher** (steps of 5, from 50 to 100). The default is 90. The value goes with every report, and Chronicle marks the movie or episode watched when playback reaches it. Other scrobblers keep their own settings.

Chronicle has to be new enough to accept it. An older Chronicle ignores it and uses its server-wide **Counts as watched at** value.

### Switching off

Open the app after setup and it offers **Switch off**, which needs no permission or debugging. The app turns off its own screen reader and disables its own speech engine and notification parts. The TV's settings still name the app as speech engine and still list its notification access, but the disabled parts cannot be used, and speech falls back to another engine. Running setup again turns the parts back on.

Uninstalling the app is also expected to remove it. That has not been tested.

---

## After updating the app

**Restart Netflix after installing a new version.** Open Chronicle Netflix, select **Restart Netflix**, then select **Force stop** on the settings page that opens. Restarting the TV also works.

Netflix connects to the speech engine when it starts and does not connect again after that engine is replaced. Until it is restarted, nothing is reported, and speech from Netflix, including what a screen reader would read, is silent. The same applies if Android restarts the app on its own. The app cannot close Netflix itself: the permission for closing background apps was tried, and the test TV refused it.

---

## Known limits

- English announcements only.
- A viewing is reported only once Netflix has said both the title and the time remaining.
- Netflix does not always say the title. Such a viewing is not reported.
- After Netflix is stopped or left, the old title is used again only if Netflix says it again, or says a time remaining that fits where that viewing was stopped. A time remaining that puts the length more than two minutes out also drops the title. Nothing is recorded rather than a guess.
- After the app is updated, Netflix has to be restarted. See [After updating the app](#after-updating-the-app).
- Not yet tried with the official app: the report sent on pause, the Watched at screen, a TV episode, password sign-in, a restart, next-episode autoplay, ads, and any TV other than an NVIDIA SHIELD.

---

## Permissions and access

This describes `com.chronicle.netflix.tv`. The aim is the least access that still works. The method was tried on one TV with the self-setup test app: Netflix spoke to it, the position could be read while the notification part was disconnected, and the settings survived an app update and a restart. Removal by uninstalling has not been tested.

### Manifest permissions

| Permission | Why |
|---|---|
| `android.permission.INTERNET` | Find and reach your Chronicle server (see [What is sent](#what-is-sent-and-where)), and during setup the TV's own debugging port. The app contacts nothing else. |
| `android.permission.REQUEST_DELETE_PACKAGES` | After **Cancel** during first setup, ask the TV to remove this app. The TV shows its own confirmation, and nothing is removed unless you accept it. The app only ever asks about itself. |

No other permissions are requested. In particular, it does **not** request `WRITE_SECURE_SETTINGS` or `READ_TV_LISTINGS`.

The manifest also declares which other apps it may see: Netflix, installed speech engines, the Developer options screen, and the settings page for an app (opened for Netflix). This is not a permission and grants no access to their data.

### One-time debugging connection

This is the most powerful thing setup does. While connected, the app could run commands with the same rights as a computer attached with `adb`.

1. The app explains why it needs Network debugging and what it will do, with **Continue** and **Cancel**. On first setup, Cancel sets up and changes nothing, then the TV asks whether to remove the app. A later Cancel during first setup does the same, switching off anything a failed run had turned on. When setting up again, Cancel only goes back.
2. After **Continue**, it shows how to turn on **Network debugging**, with a button that opens Developer options.
3. You turn it on, return, and select **Set up**.
4. The app explains the question the TV is about to ask: its wording mentions a computer, but it is the app asking. This screen also has **Continue** and **Cancel**.
5. After **Continue**, the app connects to `localhost:5555` on the TV itself. The TV asks whether to allow debugging. Allow it and leave **Always allow** unticked.
6. The app runs the commands below, then disconnects.

The app creates a new key for each run and keeps it only in memory. It is never written to storage. With **Always allow** unticked, the TV does not remember it, so the app cannot reconnect without a new prompt.

Turn Network debugging off afterwards if you do not use it for anything else. The screen shown when setup finishes has an **Open Developer options** button for this.

### Every command setup runs

`<app>` is `com.chronicle.netflix.tv`. The commands are all in `android/tv/src/com/chronicle/netflix/tv/Setup.java`.

| Command | Purpose |
|---|---|
| `settings get secure tts_default_synth` | Read the current speech engine |
| `settings get secure enabled_accessibility_services` | Read the accessibility services already on |
| `cmd notification allow_listener <app>/<app>.PlaybackListener` | Grant notification access |
| `settings put secure tts_default_synth <app>` | Make the app the speech engine |
| `settings put secure enabled_accessibility_services '<existing>:<app>/<app>.ScreenReader'` | Turn on the app's screen reader, keeping the others |
| `settings get secure accessibility_enabled` | Check whether accessibility is on |
| `settings put secure accessibility_enabled 1` | Only if it was off |
| `pidof com.netflix.ninja \|\| true` | Check whether Netflix is running |
| `am force-stop com.netflix.ninja` | Only if it was running, so it reads the new settings |
| `settings get secure tts_default_synth` | Confirm the change |
| `settings get secure enabled_accessibility_services` | Confirm the change |
| `settings get secure enabled_notification_listeners` | Confirm the change |

If a value read back in the first two commands contains unexpected characters, setup stops before changing anything.

### Access granted, and what it is used for

Android describes each of these in broad terms. The limits below are what this app's own code and declarations do.

**Speech engine.** Netflix speaks titles and controls through it.

- Android sends it the text of everything spoken by any app that uses the default engine.
- The app picks the title, episode, time remaining and playback state out of Netflix's text. The text itself is never logged. Only what is reported (below) is kept. Profile names are ignored.
- Netflix's text is answered with silence, unless a real screen reader is on, in which case it is passed on and spoken normally.
- All other text is passed unchanged to the speech engine used before.
- Audio for passed-on text goes through a temporary file in the app's cache, deleted straight after playing.

**Silent screen reader (accessibility service).** Netflix only speaks when a screen reader is on.

- Limited to Netflix. It declares no ability to read screen content, perform gestures, or watch the remote.
- It receives Netflix's window change notices and ignores them.
- It never speaks.
- Because Android keeps it running, it also keeps the app checking Netflix's playback state and position every one to three seconds.

**Notification access.** Android only lets an app read another app's playback position if it has this access.

- The access itself would allow reading every notification.
- The app has no code that reads, stores or sends notifications.
- It asks Android to disconnect it as soon as it is connected. Anything Android hands it in that brief moment is ignored.
- It lists media sessions and ignores every one that is not Netflix's.

### What is sent, and where

Your sign-in, key and reports go only to your Chronicle address.

- **Finding Chronicle:** when you have not entered an address, the app asks a few names a home network commonly gives Chronicle (the list is at the top of `android/core/src/com/chronicle/netflix/core/Finder.java`) whether Chronicle is there, on the usual web port, ports 8888 and 7979, and HTTPS. When you enter an address without a port, it tries the same ports there. These requests carry no key, password or other information. The first address that answers as Chronicle is used and shown on the TV.
- **Sign-in by QR code:** the TV's name. Chronicle draws the code, you approve it on your phone, and the app collects a device key. The app never sees your password.
- **Sign-in by password:** your user name and password, once. The app signs in, approves its own device code, signs out, and keeps a device key. The password is not saved.
- **Reports:** title, movie or episode, season, episode number and episode title or the year, progress, this TV's "watched at" setting, the TV's name followed by "· Netflix" (so Chronicle's Now playing card and history show the source), and for a report sent late, the time it happened. Reports go every 30 seconds while playing, once where you pause, and once when playback ends or you back out.
- **When nothing can be identified:** the TV's name, how long Netflix has been playing, and which kinds of announcement were heard and how long ago (for example "loading", "playing", "other"). None of the words.

Plain `http://` is allowed, because many home servers use it. Over plain HTTP, your password, key and reports cross your network unencrypted. Redirects are not followed.

### What is kept on the TV

- The Chronicle address, and the device key encrypted with a key held in the Android keystore.
- The name of the previous speech engine.
- The "watched at" setting.
- Reports not yet delivered (at most 500), including titles. Signing in again keeps them, and they go to whichever Chronicle you signed in to.
- A small rolling log: setup, sign-in, what kind of report was sent and how far through, which kinds of announcement were heard when something could not be identified, and errors. No titles, spoken text, password or key. Setup errors include the system's own error message.

None of this is included in Android backups.

---

## Repository Structure

```
Chronicle.Service.Scrobbler.Netflix/
├── VERSION                   # the one version number
├── android/
│   ├── core/                 # code shared by the Android apps, and its tests
│   ├── tv/                   # Android TV app
│   ├── phone/                # Android phone app (not built)
│   ├── build.py              # tests and builds the Android apps
│   └── release.py            # signed release build
├── windows-extension/        # browser extension for Windows (not built)
├── docs/                     # design notes
├── feasibility/
│   ├── harness/              # throwaway test tools
│   ├── selfsetup/            # throwaway test app that proved TV self-setup
│   ├── results/              # summarised test results
│   └── raw/                  # raw device captures and build output, never committed
└── signing/                  # release signing key, ignored by Git
```

---

## Building

Needs Python 3 and a JDK; building the APK also needs the Android SDK (platform 34, build-tools 34.0.0). No Gradle.

```powershell
python android/build.py test --jdk <jdk folder>
python android/build.py tv --jdk <jdk folder> --sdk <sdk folder> --keystore <file>
```

The keystore password is read from `CHRONICLE_KEYSTORE_PASSWORD`. `--out` sets the output folder, which must be outside the repository. `--publish` copies the APK to a folder, and refuses a debug-signed one.

To make a release, run the line below. The first run creates the signing key and asks you to choose its password. Back up the key and keep it out of Git (the `signing/` folder is ignored).

```powershell
python android/release.py --jdk <jdk folder> --sdk <sdk folder> --keystore signing/release.keystore --publish <folder>
```

---

## License

MIT
