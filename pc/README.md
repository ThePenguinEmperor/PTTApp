# PTT for Windows

Companion PC app for the Android PTT app. Same channels, same wire format; phones and PCs hear each other.

## Run

The app is a single `dist\PTT.exe` with a pywebview window built on [jinker](https://github.com/ThePenguinEmperor/JsTk).

1. To build it, install Python 3.10 or later (tick "Add to PATH"), then double-click `Build.bat`.
   It installs pywebview and PyInstaller, builds `dist\PTT.exe` and puts a **PTT** icon on the desktop.
2. Start PTT from the desktop icon. `PTT.exe` can be copied to any Windows 10 or 11 PC; it needs nothing installed.
3. When Windows Firewall asks, allow PTT on **private networks**. Without it, nothing is heard.

From source: `pythonw PttPc.py` (needs `pip install pywebview`).

Use a headset: the PC has no echo cancelling, so speakers would feed back into the microphone while you talk.

## Using it

| Action | How |
|---|---|
| Talk | Hold **PUSH TO TALK**, or hold the talk key (**F8** by default) in any app. A beep marks start and end |
| Call everyone | Press **Call all**. Phones and PCs on the channel ring and show your name |
| Settings | **Settings**: your name, the talk key, and hear yourself after talking. Saved for next time |
| Change the talk key | **Settings**, **Change**, then press a key or a mouse button (middle, right or side) |
| WiFi | **WiFi - everyone here** is the one open channel for everyone on this network |
| Create a private channel | Pick **+ New channel** and type a name |
| Add people | In a private channel, press **Invite**. Phones and PCs on the same WiFi get a Join prompt for 60 s |
| Join a channel | Answer **Yes** to an invite. It stays saved; pick it anytime, on any network |
| Leave | **Leave** forgets the channel; a new invite is needed to come back |
| Go offline | **Disconnect** in the window or the tray menu; **Connect** joins the picked channel again |
| Open again | Starting PTT while it runs brings back the open window; only one copy runs |
| Start with Windows | **Settings**, **Start with Windows**. It starts in the tray, so phones always find it |
| Hide or quit | Closing the window hides it in the tray. Click the tray icon to show it; right-click, **Quit** to exit |
| Mute a member | Click them in the list (red, "muted"); click again to unmute. Forgotten on channel change |

The app listens while it is in the tray, unless you disconnect.

## For the phones

- **Updates:** offers the newest `dist\phone-app\PTT-<build>.apk` on TCP port 8768. `..\tools\PublishPhone.ps1` builds it.
  A new build is told to the channel within 30 s.
- **WiFi channel for phones without WiFi:** passes it on over TCP port 8769, for phones behind a VPN, on Tailscale or on USB.
  It works while PTT is connected, also from the tray.

Both answer only this PC, the local network and Tailscale.

## Files

| Part | File |
|---|---|
| App, page bridge, talk key | `PttPc.py` |
| Page (jinker layout, prompts) | `web/index.html`, `web/js/PttPage.js`, `web/css/PttStyles.css` |
| jinker library (copy of JsTk `web/js`) | `web/jinker/` |
| Build, icon, shortcut | `Build.ps1`, `tools/MakeIcon.py`, `MakeShortcut.ps1` |
| Tray icon and menu, start with Windows | `Tray.py`, `Autostart.py` |
| Channel state, hello timer, invites | `Radio.py` |
| UDP link, LAN broadcast and peer to peer | `Link.py`, `NetInfo.py` |
| Phone updates, WiFi channel over TCP | `OtaServer.py`, `Relay.py` |
| Wire format, codec, STUN | `Packet.py`, `Ulaw.py`, `Stun.py` |
| Address exchange (ntfy.sh) and AES-GCM | `Rendezvous.py`, `AesGcm.py` |
| Microphone and speakers (waveIn/waveOut) | `Voice.py` |
| Numbered voice, resending, order | `VoiceFrame.py`, `Inbox.py` |
| Members, saved channels, settings | `Members.py`, `Channels.py`, `Settings.py` |

Saved channels and settings are kept in `%APPDATA%\PTTApp` (`channels.txt`, `settings.json`). Nothing else is saved.

Tests, run from `pc/`: `python -m unittest discover -s tests -t . -v`
