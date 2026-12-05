# Mixtape

A music player for Android that plays only from your own
[Music Assistant](https://music-assistant.io) server, the one most people run
next to Home Assistant. No account, no ads, no telemetry, and no
connection to anything but your server.

Mixtape is a fork of [OpenTune](https://github.com/justshivv/Opentune). The
player, lyrics, Replay, themes and the rest of the interface are kept; the
YouTube Music back end, the usage counting and the third-party services were
taken out, and Music Assistant put in their place.

> **Status:** version 1.0. Mixtape runs on **Android** and **Windows**. Most of it has been
> tested against a real Music Assistant server from a computer, but not yet widely
> on real phones and PCs. Expect rough edges and please report them. The TV, web
> and iPhone versions from OpenTune have **not** been ported.

## What you need

- A **Music Assistant 2.10 or newer** server that your phone can reach: at home,
  or over a VPN such as NetBird, Tailscale or WireGuard.
- A **long-lived token** from the Music Assistant web page (create it from your
  user profile there).
- An Android phone or tablet (Android 8.0 or newer), or a Windows 10 or 11 PC.

## Get it

Everything is on the [latest release](https://github.com/TheTractorHacker/Mixtape/releases/latest).

| Where | File |
|---|---|
| **Android** | `Mixtape-<version>-arm64-v8a.apk`. Open it and allow the install. `arm64-v8a` fits nearly every recent phone. Later releases install over earlier ones and keep your data. Obtainium works if you point it at this repository. |
| **Windows 10, 11 (64-bit)** | `Mixtape-<version>-windows-x64.msi` to install, or `…-portable.zip` to unzip and run `Mixtape.exe`. Windows may show a SmartScreen warning because the installer isn't signed: choose More info, then Run anyway. |

The Windows files are added a few minutes after the release appears, when the
build finishes. Checksums are in `SHA256SUMS-windows.txt`.

### Mixtape for Windows

A desktop player with the same idea: connect to your Music Assistant server and
play from it. It has Home, Songs, Liked, Albums, Artists, Playlists and search;
a player bar across the top (shuffle, repeat, seek, volume, queue, song info); a
full-window player with the cover, synced lyrics and a sleep timer; hearts that
sync with Music Assistant; and a Settings page for theme, accent colour, font
and weight. The page takes its colour from the cover that's playing. It plays through the same Sendspin route as the
phone and contacts nothing but your server. The token is stored encrypted with
Windows' own data protection.

It is smaller than the Android app. Not there yet: downloads and offline cache,
Replay and the YouTube Music import, speaker control, media keys and a tray icon.

## Connect

1. Open Mixtape and enter your server's address, for example
   `http://10.0.0.4:8095`, and the token.
2. Without `http://` or `https://` the app assumes **https**. A plain `http://`
   address has to be typed out, so a token is never sent unencrypted by accident.
3. That's it. Your library, playlists, albums and artists appear.

You can change or remove the server under **Settings → Music Assistant**.

## What it does

**Playing**
- Plays your Music Assistant library through the app. Mixtape registers as a
  player on the server (the Sendspin protocol) and Music Assistant streams the
  audio to it. Only your server is contacted.
- Songs are kept on the phone as they play, so restarting or replaying one works
  without the server and offline. **Download** a song, album or playlist to keep
  it for good. Downloads are uncompressed audio, so they take space.
- Android Auto library, media notification, lock-screen and widget controls. Mixtape
  isn't installed from Google Play, so Android Auto only lists it after you turn on
  **Developer settings → Unknown sources** in the Android Auto app (tap its version
  number ten times to reveal Developer settings).
- Equalizer, loudness levelling, a signal-path view that
  shows the real source quality, and the original player layouts.

**Speakers**
- Send what is playing to your other Music Assistant players, a single one or a
  synced group, and control them from the phone: play and pause, skip, seek,
  volume per speaker or for the group.

**Your library**
- Likes are Music Assistant favorites: heart a song on the phone and it is a
  favorite on the server, and the other way round.
- Playlists, albums and artists from Music Assistant, and search across them.
- Lyrics come from Music Assistant, synced when it has them.
- Replay, Wrapped, daily mixes and a recap for each year, from your listening history.
- An optional Subsonic server as a second source.

**Bring your YouTube Music data**
- Sign in to YouTube Music inside Music Assistant (its YouTube Music provider)
  to get your playlists and likes there.
- Import your **listening history** and saved songs from a Google Takeout export
  under **Settings → Music Assistant → Import from YouTube Music**. Plays are
  matched against songs already in your library, and the import shows what it is
  doing and lists any songs it couldn't find. Details below.

**Name that song** (optional)
- Hold the phone up to name a song that's playing. This is the one feature that
  talks to anything other than your server: it sends a short clip to Shazam,
  only after you agree to it and only while it is listening. Leave it off and
  nothing is ever sent.

## Importing from YouTube Music

1. In [Google Takeout](https://takeout.google.com), choose **only** "YouTube and
   YouTube Music". Under its options select **history** and **music library
   songs**. History in either **JSON** or Takeout's default **HTML** format
   works. A small export is much quicker than
   one that includes your videos.
2. Pick the `.zip` in the import dialog. It is read on the phone and nothing is
   uploaded.
3. Choose to add the plays to your history and to heart your saved songs.

The import only matches songs that are already in your Music Assistant library.
Takeout playlist files hold only video ids, so playlists and likes come from the
Music Assistant YouTube Music provider instead. Importing again doesn't duplicate
anything.

## Privacy and the network lock

- No analytics, crash reporting, update checks or other phone-home. The app has
  the internet permission only to reach your server.
- A lock in the HTTP client allows requests to your Music Assistant server (and
  the optional Subsonic server) and nothing else. The exceptions are private
  network addresses, used to send audio to speakers on your home network, and
  Shazam, only when you have turned name-that-song on.
- The token is stored encrypted with the Android Keystore. Tokens are not sent
  across redirects to another host.
- If the app stops, a screen shows the error so you can copy it into a bug report.

## Known gaps

- Not yet verified much on real phones: playback with a screen off, Android Auto,
  downloads at scale, speaker control with real hardware, microphone naming.
- No gapless playback or crossfade between Music Assistant tracks yet (each track
  opens its own stream).
- Much code inherited from OpenTune for YouTube, Spotify and other services is
  still in the source. It cannot be reached from the app, and the network lock
  would block it, but it hasn't all been deleted yet.
- Windows is a first version and has been tested only against a server from a
  Linux machine, not on Windows itself. The iPhone build runs through GitHub
  Actions and hasn't been started. TV and the browser aren't ported.

## Build it yourself

```
./gradlew assembleDebug        # Android: app/build/outputs/apk/debug/
./gradlew testDebugUnitTest    # unit tests
./gradlew :desktop:run         # the desktop app
```

The Windows installer is built by the Windows workflow on GitHub; to build it
yourself on Windows, run `./gradlew :desktop:packageMsi` (needs the WiX Toolset 3).
Without an Android SDK, set `MIXTAPE_DESKTOP_ONLY=1` to build only the desktop app.

You need JDK 17 or newer (a few tests want 21) and an Android SDK with platform 37.
Tests that talk to a real server run only when `MA_LIVE_URL` and `MA_LIVE_TOKEN`
are set, for example against a throwaway Music Assistant in Docker.

The app id is `app.mixtape`; the Kotlin package is still `com.opentune`.

## Contributing

Issues and pull requests are welcome. Please don't add anything that contacts a
service other than the user's own server without opting in, and never commit a
token.

## Credits

Mixtape would not exist without **[OpenTune](https://github.com/justshivv/Opentune)**.
Almost everything you see in the app, from the player and its layouts to lyrics,
Replay, themes, the equalizer and the library screens, was written there. Mixtape
takes that work, removes the YouTube Music back end and the third-party services,
and points it at Music Assistant. Thank you to its author
**[justshivv](https://github.com/justshivv)** and to everyone who contributed to
it: Mahdi Zammouri ([aerluc](https://github.com/aerluc)), JelenXP,
[SamueleFederici02](https://github.com/SamueleFederici02),
[kaulith](https://github.com/kaulith) and uluumbch. This repository keeps
OpenTune's commit history so their authorship stays on record, which is why they
appear in GitHub's contributors list.

Thanks also to the [Music Assistant](https://music-assistant.io) project and its
Sendspin protocol, and to the libraries, fonts and data listed in
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

## License

Mixtape is licensed under the GNU General Public License v3.0, the same as
OpenTune. See [LICENSE](LICENSE) and [NOTICE](NOTICE). Code, libraries, fonts and
data from other projects are listed in
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md), as their licences require.
Mixtape isn't affiliated with or endorsed by OpenTune, Music Assistant, Home
Assistant, YouTube, Google or Shazam.
