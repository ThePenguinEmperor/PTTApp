# PTTApp

Push to talk for Android, like an old walkie-talkie, with no server and no account.

Phones on the same WiFi hear each other at once. Everyone can talk and listen at the same time.
Away from WiFi, phones talk directly to each other over mobile data, peer to peer.

## Features

- **Talk from anywhere:** tap volume down, then hold volume up. You transmit while volume up is held, and the button shows TALKING.
- **Full duplex:** talk and listen at the same time, with echo cancelling.
- **Serverless:** UDP broadcast on the local network. Nothing leaves your WiFi.
- **Channels 1 to 9** on WiFi; only phones on the same channel hear each other.
- **Internet channel:** type the same channel name on every phone. Voice goes directly phone to phone.
- **Low data:** voice is sent only while talking (8 kHz, about 70 kbit/s). When quiet, a tiny keepalive every 25 s.
- **Runs in the background** as a foreground service with a notification.
- **Minimal screen:** channel picker, push to talk button, and members sorted by last talker.
  A green dot shows who is talking now. Tap a member to mute or unmute them on your phone.
- **Updates over the air:** on launch the app checks the latest GitHub release and offers to install it.
- **No memory:** no accounts, no history, no saved users. A member exists only while online.

## Setup

1. Install the app and open it once.
2. Allow the microphone (and notifications on Android 13 and later).
3. Tap **Enable volume keys** and turn on **PTT volume keys** in Accessibility settings.
4. Pick a channel. Phones on the same WiFi and channel now see each other.

On Xiaomi (MIUI), also allow **Autostart** and set battery saver to **No restrictions** for PTT,
so the system does not stop it in the background.

## Using it

| Action | How |
|---|---|
| Talk from the app | Hold **PUSH TO TALK** |
| Talk from any app | Tap volume down, then within 0.8 s press and hold volume up |
| Mute a member | Tap them in the list (red dot); tap again to unmute. Forgotten on channel change or restart |
| Lower the volume | Press volume down as usual; it applies after 0.8 s |
| Raise the volume | Press volume up as usual |
| Internet channel | Pick **Internet channel**, type a channel name, press Go. Use the same name on every phone |

## Limits

- Volume keys work only with the screen on. Android does not pass them to apps while the screen is off.
- Internet channels need UDP hole punching to succeed. It works on most networks and on IPv6.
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
| Address exchange for internet channels | `Rendezvous.kt` |
| Microphone, playback and voice codec | `Voice.kt`, `Ulaw.kt` |
| Live member list | `Members.kt` |
| Volume key gesture | `VolumeGesture.kt`, `KeyService.kt` |
| Over the air updates | `Updater.kt`, `tools/release.sh` |

On WiFi, each phone broadcasts a HELLO with its name every second on UDP port 40000,
AUDIO frames of 40 ms while talking, and BYE when it leaves. A member drops out after 6 s of silence.

On an internet channel, each phone learns its public address from a STUN server, then posts a short
encrypted announcement (id, addresses, name) to the free ntfy.sh service. Phones then send UDP straight to each
other, which opens both NATs (hole punching). Audio never passes through any server.
A HELLO every 25 s keeps the path open; a member drops out after 60 s of silence.

## Privacy

- No accounts, no analytics, nothing stored on the phone.
- WiFi channels never leave the local network.
- Internet channels contact `stun.l.google.com` (to learn the public address) and `ntfy.sh`
  (to exchange addresses). Announcements are encrypted (AES-GCM) with a key made from the channel name,
  so ntfy.sh sees only the phone's IP address, a hashed topic and unreadable text. Caching is off.
- On launch the app asks `api.github.com` for the latest release, and downloads the APK only when newer. Anyone who knows the channel name can join it, so pick an unusual name.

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
