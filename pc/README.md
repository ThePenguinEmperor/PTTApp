# PTT for Windows

Companion PC app for the Android PTT app. Same channels, same wire format; phones and PCs hear each other.

## Run

1. Install Python 3.10 or later from python.org (tick "Add to PATH"). No other packages are needed.
2. Double-click `MakeShortcut.bat` once; it puts a **PTT** icon on the desktop. Start the app from that icon
   (or with `Run.bat`, or `pythonw PttPc.py`).
3. When Windows Firewall asks, allow Python on **private networks**. Without it, nothing is heard.

Use a headset: the PC has no echo cancelling, so speakers would feed back into the microphone while you talk.

## Using it

| Action | How |
|---|---|
| Talk | Hold **PUSH TO TALK**, or hold **F8** in any app |
| Change the talk key | Press **Change key**, then the key (reset to F8 on restart) |
| WiFi channel | Pick **WiFi channel 1** to **9** |
| Create a private channel | Pick **New channel...** and type a name |
| Add people | In a private channel, press **Invite**. Phones and PCs on the same WiFi get a Join prompt for 60 s |
| Join a channel | Answer **Yes** to an invite. It stays saved; pick it anytime, on any network |
| Leave | **Leave** forgets the channel; a new invite is needed to come back |
| Go offline | **Disconnect** in the window or the tray menu; **Connect** joins the picked channel again |
| Hide or quit | Closing the window hides it in the tray. Click the tray icon to show it; right-click, **Quit** to exit |
| Mute a member | Click them in the list (red, "muted"); click again to unmute. Forgotten on channel change |

The app listens while it is in the tray, unless you disconnect.

## Files

| Part | File |
|---|---|
| Window, talk key, member list | `PttPc.py` |
| Tray icon and menu | `Tray.py` |
| Channel state, hello timer, invites | `Radio.py` |
| UDP link, LAN broadcast and peer to peer | `Link.py`, `NetInfo.py` |
| Wire format, codec, STUN | `Packet.py`, `Ulaw.py`, `Stun.py` |
| Address exchange (ntfy.sh) and AES-GCM | `Rendezvous.py`, `AesGcm.py` |
| Microphone and speakers (waveIn/waveOut) | `Voice.py` |
| Members, saved channels | `Members.py`, `Channels.py` |

Saved channels are kept in `%APPDATA%\PTTApp\channels.txt`. Nothing else is saved.

Tests, run from `pc/`: `python -m unittest discover -s tests -t . -v`
