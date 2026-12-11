# PTTApp

Push to talk for Android, like an old walkie-talkie, with no server and no account.

Phones on the same WiFi hear each other at once. Everyone can talk and listen at the same time.
Private channels also work over mobile data, directly phone to phone.

## Features

- **Talk from anywhere:** double tap either volume key and keep the second press down. A short beep marks start and end, and the volume returns to what it was.
- **Full duplex:** talk and listen at the same time, with echo cancelling.
- **Serverless:** UDP broadcast on the local network. Nothing leaves your WiFi.
- **Open WiFi channels 1 to 9:** anyone on the same WiFi and channel hears each other.
- **Private channels:** create one with a name, then invite people who are on the same WiFi as you.
  Once invited, a channel stays on the phone: join or leave it anytime, on WiFi or mobile data.
  Voice goes directly phone to phone. Rename a channel locally to avoid confusion.
- **Home screen widget (2x1):** shows the current channel; tap TALK to start, tap STOP to end.
- **Lock screen button (optional):** a Talk action in the notification, switched on in the app.
- **Low data:** voice is sent only while talking (8 kHz, about 70 kbit/s). When quiet, a tiny keepalive every 25 s.
- **Runs in the background** as a foreground service with a notification.
- **Minimal screen:** channel picker, push to talk button, and members sorted by last talker.
  A green dot shows who is talking now. Tap a member to mute or unmute them on your phone.
- **Updates over the air:** on launch the app checks the latest GitHub release and offers to install it.
- **No memory of people:** no accounts, no history, no saved users. A member exists only while online.
  Only your private channels (name and key) are saved.

## Setup

1. Install the app and open it once.
2. Allow the microphone (and notifications on Android 13 and later).
3. Open **Settings** in the app, then **Open accessibility settings**. On Xiaomi: **More downloaded services**,
   **PTT volume keys**, **On**. (Do not use it as the "Volume key shortcut"; that is a different feature.)
4. Pick a channel. Phones on the same WiFi and channel now see each other.

On Xiaomi (MIUI), also allow **Autostart** and set battery saver to **No restrictions** for PTT,
so the system does not stop it in the background.

## Using it

| Action | How |
|---|---|
| Talk from the app | Hold **PUSH TO TALK** |
| Talk from any app | Double tap a volume key within 0.5 s and hold the second press |
| Mute a member | Tap them in the list (red dot); tap again to unmute. Forgotten on channel change or restart |
| Change the volume | Press the volume keys as usual |
| Hear yourself | **Settings**, **Hear myself while talking** (use headphones) |
| Create a private channel | Pick **+ New channel**, type a name, press Create |
| Add people | In the channel, press **Invite nearby**. Phones on the same WiFi get a Join prompt for 60 s |
| Rename or leave | **Rename** (this phone only) or **Leave** (needs a new invite to come back) |
| Widget | Long-press the home screen, Widgets, PTT. Tap TALK to talk, STOP to end |
| Disconnect | **Disconnect** at the top of the app, or in the notification. Stays off until you press **Connect** |
| Lock screen | **Settings**, tick **Talk button on lock screen**; the notification then shows a Talk action. On Xiaomi also allow lock screen notifications for PTT |
| Your name | **Settings**, **Your name**. Blank uses the phone's name |

## Limits

- Volume keys work only with the screen on. Android does not pass them to apps while the screen is off.
- Widgets cannot sense a held finger, so the widget and lock screen button toggle talking.
- Private channels over mobile data need UDP hole punching to succeed. It works on most networks and on IPv6.
  Some carriers use strict (symmetric) NAT; two such phones cannot reach each other, and there is no relay.
- Audio is 8 kHz mu-law, walkie-talkie quality. One minute of talking uses about 0.5 MB.
- Keeping the WiFi and CPU awake for listening uses more battery than a normal app.

## How it works

| Part | File |
|---|---|
| Screen | `app/src/main/java/com/penguin/ptt/MainActivity.kt` |
| Background service, hello timer, routing | `PttService.kt` |
| UDP link: LAN broadcast and direct peer to peer | `Link.kt` |
| Wire format | `Packet.kt` |
| Public address discovery | `Stun.kt` |
| Address exchange for private channels | `Rendezvous.kt` |
| Saved channel and its key | `Channel.kt` |
| Home screen widget and lock screen toggle | `PttWidget.kt` |
| Microphone, playback and voice codec | `Voice.kt`, `Ulaw.kt` |
| Live member list | `Members.kt` |
| Volume key gesture | `VolumeGesture.kt`, `KeyService.kt` |
| Over the air updates | `Updater.kt`, `tools/release.sh` |

On WiFi, each phone broadcasts a HELLO with its name every second on UDP port 40000,
AUDIO frames of 40 ms while talking, and BYE when it leaves. A member drops out after 6 s of silence.

An invite is an INVITE packet broadcast on the local network with the channel key, for 60 s.
Only phones on the same network receive it, so you can add only people near you.

On a private channel, each phone learns its public address from a STUN server, then posts a short
encrypted announcement (id, addresses, name) to the free ntfy.sh service. Phones then send UDP straight to each
other, which opens both NATs (hole punching). Audio never passes through any server.
A HELLO every 25 s keeps the path open; a member drops out after 60 s of silence.

## Privacy

- No accounts, no analytics, nothing stored on the phone.
- WiFi channels never leave the local network.
- Private channels contact `stun.l.google.com` (to learn the public address) and `ntfy.sh`
  (to exchange addresses). Announcements are encrypted (AES-GCM) with the channel's random key,
  so ntfy.sh sees only the phone's IP address, a hashed topic and unreadable text. Caching is off.
- On launch the app asks `api.github.com` for the latest release, and downloads the APK only when newer. Only phones that received an invite hold the key.

## Building

Needs JDK 17 and the Android SDK (platform 35).

```sh
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Unit tests: `./gradlew testDebugUnitTest`.

To release an update: bump `versionCode` and `versionName` in `app/build.gradle.kts`, then run
`sh tools/release.sh`. It builds the APK and creates GitHub release `v<versionName>`.
Phones see it on their next launch. Android asks once to allow installs from PTT, then to confirm each update.
Every release must be signed with the same key as the installed app.

Requires Android 8.0 (API 26) or later.

## License

Proprietary. Copyright (c) 2026 Yuri (ThePenguinEmperor). All rights reserved.
No use, copying or redistribution without written permission. See [LICENSE](LICENSE).
