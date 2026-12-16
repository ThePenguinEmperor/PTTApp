# PTTApp

Push to talk for Android, like an old walkie-talkie, with no server and no account.

Phones on the same WiFi hear each other at once. Everyone can talk and listen at the same time.
Private channels also work over mobile data, directly phone to phone.

## Features

- **Talk from anywhere:** double tap either volume key and keep the second press down. A short beep marks start and end, and the volume returns to what it was.
- **Full duplex:** talk and listen at the same time, with echo cancelling.
- **Serverless:** UDP on the local network. Nothing leaves your WiFi.
- **WiFi or the PC, whichever works:** when the phone has no WiFi, or another app's VPN blocks it, the open channel
  goes through the [PC app](pc/README.md) instead, over the VPN's proxy, Tailscale or USB. Never both at once.
- **One open WiFi channel:** everyone on the same WiFi hears each other, no setup.
- **Private channels:** create one with a name, then invite people who are on the same WiFi as you.
  Once invited, a channel stays on the phone: join or leave it anytime, on WiFi or mobile data.
  Voice goes directly phone to phone. Rename a channel locally to avoid confusion.
- **Home screen widget (2x1):** shows the current channel; tap TALK to start, tap STOP to end.
- **Lock screen button (optional):** a Talk action in the notification, switched on in the app.
- **Low data:** voice is sent only while talking (16 kHz, about 140 kbit/s). Nothing is sent when quiet.
- **Runs in the background** as a foreground service with a notification, and comes back after a restart or an update.
- **Low battery:** while nobody talks it runs no timer and keeps nothing awake; an incoming voice wakes the phone.
- **Headsets and calls:** uses a connected headset, lowers other sound while someone talks, and stays quiet in phone calls.
- **Clear voice:** noise suppression and automatic gain. Playback waits 1 second, so that lost pieces can be sent again,
  and up to 3 seconds on a poor network. **Fast voice** in Settings skips the wait.
- **Talk limit:** stops after 2 minutes, with a warning 10 s before. Switch it off in Settings.
- **Call everyone:** rings all phones and PCs on the channel.
- **Live microphone ring:** the talk button shows how loud you are and how long you have talked.
- **Silent mode:** nothing plays; you still see who talks, and calls only vibrate.
- **Your way to listen:** louder voices, the earpiece instead of the speaker, or a vibration when someone starts talking.
- **Microphone test:** hear yourself as others do.
- **Quick settings tile:** turns PTT on or off.
- **Minimal screen:** channel picker, push to talk button, and members sorted by last talker.
  A green dot shows who is talking now. Tap a member to mute or unmute them on your phone.
- **Updates over the air:** the PC app offers the newest build over WiFi, Tailscale or USB. The phone checks when opened and every 6 hours.
  Whoever knows of a newer build tells the whole channel. Everyone gets **Install** or **Remind me later** (3 hours, or the next time the app opens).
- **Setup page:** opens with the app while something is missing, says why it matters and opens the right settings screen.
- **No memory of people:** no accounts, no history, no saved users. A member exists only while online.
  Only your private channels (name and key), the last channel and your settings are saved.

## Setup

1. Install the app and open it once.
2. Go through the setup page: microphone, notifications, background, updates.
3. Pick a channel. Volume keys work right away; no Accessibility setup. Android 12 needs one more switch, see Limits. Phones on the same WiFi and channel now see each other.

On Xiaomi (MIUI), the setup page also asks for **Autostart** and battery saver **No restrictions**,
so the system does not stop PTT in the background.

## Using it

| Action | How |
|---|---|
| Talk from the app | Hold **PUSH TO TALK** |
| Talk from any app | Double tap a volume key within 0.5 s and hold the second press |
| Tap instead of holding | **Settings**, **Tap to talk** (the round button only) |
| Call everyone | Press **Call everyone**. Others hear a ring and see your name |
| Silence everyone | Press **Silent: off** so it shows on |
| Test the microphone | **Settings**, **Test the microphone** |
| Quick settings | Edit the quick settings panel and add the **PTT** tile |
| Mute a member | Tap them in the list (red dot); tap again to unmute. Forgotten on channel change or restart |
| Change the volume | Press the volume keys as usual |
| Hear yourself | **Settings**, **Hear myself after talking**: your message plays when you stop |
| Check the setup | **Settings**, **Check the setup** |
| Create a private channel | Pick **+ New channel**, type a name, press Create |
| Add people | In the channel, press **Invite nearby**. Phones on the same WiFi get a Join prompt for 60 s |
| Rename or leave | **Rename** (this phone only) or **Leave** (needs a new invite to come back) |
| Widget | Long-press the home screen, Widgets, PTT. Tap TALK to talk, STOP to end |
| Disconnect | **Disconnect** at the top of the app, or in the notification. Stays off until you press **Connect** |
| Lock screen | **Settings**, tick **Talk button on lock screen**; the notification then shows a Talk action. On Xiaomi also allow lock screen notifications for PTT |
| Your name | **Settings**, **Your name**. Blank uses the phone's name |

## Limits

- Volume keys reach PTT through a media session while connected. If a music or video app is playing,
  it gets the volume keys instead.
- Android 12 gives volume keys only to apps that play sound. There, the setup page offers **Volume keys on stubborn phones**:
  PTT plays silence, volume down then up starts talking, and the next press stops. With the screen on you can also hold up.
  It uses more battery.
- Widgets cannot sense a held finger, so the widget and lock screen button toggle talking.
- Private channels over mobile data need UDP hole punching to succeed. It works on most networks and on IPv6.
  Some carriers use strict (symmetric) NAT; two such phones cannot reach each other, and there is no relay.
- Audio is 16 kHz mu-law. One minute of talking uses about 1 MB. Phones with a build before 1040 get 8 kHz, without resending.
- Some phones cut the WiFi while asleep and miss voices. For those, turn on **Never sleep** in Settings; it uses more battery.
- On Android 14 and later, PTT cannot restart by itself after a reboot or update. A notification asks you to tap it.
- Private channels do not go through the PC; a VPN that blocks UDP stops them.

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
| Volume key gesture | `VolumeGesture.kt`, `VolumeKeys.kt`; on Android 12 `PressGesture.kt`, `SilentKeys.kt` |
| What the phone must allow | `Setup.kt`, `SetupActivity.kt` |
| Numbered voice, resending, order | `VoiceFrame.kt`, `Outbox.kt`, `Inbox.kt` |
| The open channel through the PC | `Tunnel.kt`, `NetworkWatch.kt` |
| Battery: when to wake, locks | `Cadence.kt`, `Power.kt` |
| Headset and calls | `AudioRoute.kt` |
| On/off choices in Settings | `Option.kt` |
| Loudness, talk time, microphone test | `Sound.kt`, `TalkClock.kt`, `MicTest.kt` |
| Quick settings tile | `PttTile.kt` |
| Restart after reboot or update | `SystemEvents.kt` |
| Over the air updates | `Updater.kt`, `UpdateJob.kt`, `tools/PublishPhone.ps1`, `pc/OtaServer.py` |

On WiFi, a phone that joins sends a PROBE with its name to the whole network once, on UDP port 40000, and everyone
answers with a HELLO. While the screen is open it asks again every 15 s, and a silent member drops out after 40 s.
VOICE frames of 40 ms go straight to each member, which also wakes sleeping phones. They are numbered, and a listener
asks for missing ones with RESEND. VERSION tells the newest known build. BYE is sent on leaving.
Through the PC, the same packets use one TCP connection on port 8769.

An invite is an INVITE packet broadcast on the local network with the channel key, for 60 s.
Only phones on the same network receive it, so you can add only people near you.

On a private channel, each phone learns its public address from a STUN server, then posts a short
encrypted announcement (id, addresses, name) to the free ntfy.sh service. Phones then send UDP straight to each
other, which opens both NATs (hole punching). Audio never passes through any server.
A HELLO every 25 s keeps the path open, only while someone outside your network is there.

## Privacy

- No accounts, no analytics, nothing stored on the phone.
- WiFi channels never leave the local network.
- Private channels contact `stun.l.google.com` (to learn the public address) and `ntfy.sh`
  (to exchange addresses). Announcements are encrypted (AES-GCM) with the channel's random key,
  so ntfy.sh sees only the phone's IP address, a hashed topic and unreadable text. Caching is off.
- Updates come from your PC. Only when it is not found, the app asks `api.github.com`, at most once a day.
- Only phones that received an invite hold a private channel's key.

## Building

Needs JDK 17 and the Android SDK (platform 35).

```sh
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Unit tests: `./gradlew testDebugUnitTest`.

To publish an update from the PC, run `tools/PublishPhone.ps1`. It builds the APK into `pc/dist/phone-app`,
and the running PC app offers it. The PC tells the channel about it within 30 s. Android may ask to confirm an install; Xiaomi always does.
`sh tools/release.sh` still makes a GitHub release, the fallback for phones that cannot find the PC.
Every release must be signed with the same key as the installed app.

Requires Android 8.0 (API 26) or later.

## License

Proprietary. Copyright (c) 2026 Yuri (ThePenguinEmperor). All rights reserved.
No use, copying or redistribution without written permission. See [LICENSE](LICENSE).
