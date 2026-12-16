"""
Channel state for the PC app, mirroring the Android PttService: link, voice, members, invites and presence.
Members are asked to answer only while the window is open, so sleeping phones are left alone.
WiFi channels 1 to 9 use LAN broadcast; saved channels go peer to peer over the internet, keyed by their secret.
"""

import math
import time
import random

import Log
import Ulaw
import Packet
import NetInfo
import Channels
import Settings
import OtaServer
import VoiceFrame
from Voice import Voice, double, halve
from Relay import Relay
from Link import Link, LAN, NET
from Members import Members
from Rendezvous import Rendezvous

TICK_S = 1.0
KEEPALIVE_S = 25.0
PROBE_S = 60.0
MEMBER_TIMEOUT_S = 150.0
ANSWER_S = 5.0
INVITE_SWEEP_S = 20.0
INVITE_S = 60.0
CALL_S = 5.0
RING_S = 3.0
NOTICE_S = 8.0
BUILD_S = 30.0


class Radio:
    """One live channel at a time; the screen polls its fields."""

    def __init__(self):
        self.members = Members()
        self.my_id = random.randint(-2 ** 31, 2 ** 31 - 1)
        self.settings = Settings.load()
        self.my_name = Settings.device_name(self.settings)
        self.channels = Channels.load()
        self.invites = []
        self.invite_until = 0.0
        self._declined = set()
        self.mode = LAN
        self.channel = 1
        self.net_key = ""
        self.talking = False
        self.online = False
        self._notice = ""
        self._notice_until = 0.0
        self._last_call = 0.0
        self._last_ring = 0.0
        self._outbox = VoiceFrame.Outbox()
        self._modern = set()
        self._greeted = set()
        self._build = 0
        self._build_at = 0.0
        self._voice = Voice(self._send_audio, self._send_end, self._ask_again)
        self._link = None
        self._relay = Relay()
        self._rendezvous = None
        self._watched = True
        self._last_keep = 0.0
        self._last_probe = 0.0
        self._last_sweep = 0.0
        self._addresses = []
        self.connect(LAN, 1, "")

    # region controls
    def connect(self, mode, channel, net_key):
        """Switches to WiFi channel 1 to 9 (LAN) or to a saved channel by key (NET)."""
        self._disconnect()
        self.mode, self.channel, self.net_key = mode, channel, net_key
        self.invite_until = 0.0
        self.online = True
        self.members.clear()
        self.members.timeout_s = MEMBER_TIMEOUT_S if self._watched else math.inf
        self._addresses = NetInfo.ipv4_addresses()
        try:
            self._link = Link(mode, self.my_id, self._relay, self._on_packet, lambda address: self._announce())
        except OSError as e:
            Log.error("link", e)
            self._link = None
        if mode == NET:
            self._rendezvous = Rendezvous(net_key, self._on_announce)
            self._announce()
        self._find_members()
        self.tick()

    def set_watched(self, watched):
        """Tells whether the window is open; members are asked to answer only then."""
        if watched and not self._watched:
            self.members.timeout_s = MEMBER_TIMEOUT_S
            self.members.grace(time.time(), ANSWER_S)
            self._last_probe = 0.0
        elif not watched:
            self.members.timeout_s = math.inf
        self._watched = watched

    def update_settings(self, name, hear_self, key_code, key_name):
        """Saves the settings; a new name is told to the channel at once."""
        self.settings.update({"name": name.strip(), "hear_self": hear_self, "key_code": key_code, "key_name": key_name})
        Settings.save(self.settings)
        new_name = Settings.device_name(self.settings)
        if new_name != self.my_name:
            self.my_name = new_name
            self.members.remove(self.my_id)
            if self._link is not None:
                self._link.send(self._hello())
            self._announce()
            self.tick()

    def go_offline(self):
        """Leaves the air without quitting: says goodbye, stops talking and forgets the member list."""
        self.stop_talk()
        self._disconnect()
        self._relay.set_listener(None)
        self.online = False
        self.members.clear()

    def start_talk(self):
        """Starts transmitting; ignored while offline."""
        if self.online and not self.talking:
            self.talking = True
            self._voice.drop(self.my_id)
            self._voice.beep(True)
            self._voice.set_talk(True)

    def stop_talk(self):
        """Stops transmitting."""
        if self.talking:
            self.talking = False
            self._voice.set_talk(False)
            self._voice.beep(False)

    def call(self):
        """Rings everyone on the channel; not again within CALL_S."""
        now = time.time()
        if self._link is None or now - self._last_call < CALL_S:
            return
        self._last_call = now
        self._link.send(Packet.Packet(Packet.CALL, self._channel_byte(), self.my_id, self.my_name.encode("utf-8")))
        self._show("Calling everyone on this channel")

    def notice(self):
        """A short message to show now, or an empty string."""
        return self._notice if time.time() < self._notice_until else ""

    def create_channel(self, name):
        """Saves a new channel and joins it; returns it, or None for an empty name."""
        channel = Channels.create(name)
        if not channel["name"]:
            return None
        self._save(channel)
        self.connect(NET, 0, channel["key"])
        return channel

    def invite(self):
        """Offers the current saved channel to everyone on this WiFi, once a tick for INVITE_S."""
        self.invite_until = time.time() + INVITE_S
        self._last_sweep = 0.0
        self.tick()

    def answer(self, channel, accept):
        """Answers an invite; accepting saves and joins the channel, declining ignores it for this session."""
        if not accept:
            self._declined.add(channel["key"])
            return
        self._save({"key": channel["key"], "name": channel["name"]})
        self.connect(NET, 0, channel["key"])

    def leave(self):
        """Forgets the current saved channel and returns to WiFi channel 1."""
        self.channels = [c for c in self.channels if c["key"] != self.net_key]
        Channels.save(self.channels)
        self.connect(LAN, 1, "")

    def current_channel(self):
        """The saved channel in use, or None on a WiFi channel."""
        found = [c for c in self.channels if c["key"] == self.net_key] if self.mode == NET else []
        return found[0] if found else None

    def close(self):
        """Says goodbye and frees the network and audio."""
        self._disconnect()
        self._relay.set_listener(None)
        self._voice.close()

    def _save(self, channel):
        if all(c["key"] != channel["key"] for c in self.channels):
            self.channels.append(channel)
            Channels.save(self.channels)

    def _disconnect(self):
        if self._link is not None:
            self._link.send(Packet.Packet(Packet.BYE, self._channel_byte(), self.my_id))
            self._link.close()
        if self._rendezvous is not None:
            self._rendezvous.close()
        self._link = None
        self._rendezvous = None
        self._greeted.clear()
    # endregion controls

    # region traffic
    def tick(self):
        """Runs every TICK_S: own entry, presence, network changes and idle audio cleanup."""
        self._voice.cleanup()
        if not self.online:
            return
        now = time.time()
        self.members.seen(self.my_id, self.my_name + " (you)", now)
        if self._link is not None:
            self._check_network()
            self._keep_presence(now)
            self._check_build(now)
        self._send_invite(now)

    def _check_network(self):
        """Looks for members again after this PC's addresses changed."""
        addresses = NetInfo.ipv4_addresses()
        if addresses != self._addresses:
            self._addresses = addresses
            self._link.refresh()
            self._announce()
            self._find_members()

    def _keep_presence(self, now):
        if self._watched and now - self._last_probe >= PROBE_S:
            self._last_probe = now
            self._link.send(self._probe())
        if self.mode == NET and now - self._last_keep >= KEEPALIVE_S:
            self._last_keep = now
            self._link.refresh()
            self._link.keep_alive(self._hello())

    def _check_build(self, now):
        """Tells the channel when a newer phone app was published here."""
        if now - self._build_at < BUILD_S:
            return
        self._build_at = now
        found = OtaServer.newest(OtaServer.folder())
        build = found[0] if found else 0
        if build != self._build:
            self._build = build
            self._link.send(self._version())

    def _find_members(self):
        """Asks the whole network once who is here; this also introduces this PC to sleeping phones."""
        self._last_probe = time.time()
        if self._link is None:
            return
        self._link.send(self._probe())
        if self.mode == LAN:
            self._link.sweep(self._probe())

    def _send_invite(self, now):
        channel = self.current_channel()
        if channel is not None and self._link is not None and now < self.invite_until:
            body = channel["key"] + "|" + channel["name"] + "|" + self.my_name
            packet = Packet.Packet(Packet.INVITE, 0, self.my_id, body.encode("utf-8"))
            self._link.broadcast(packet)
            if now - self._last_sweep >= INVITE_SWEEP_S:
                self._last_sweep = now
                self._link.sweep(packet)

    def _channel_byte(self):
        return self.channel if self.mode == LAN else 0

    def _hello(self):
        return Packet.Packet(Packet.HELLO, self._channel_byte(), self.my_id, self.my_name.encode("utf-8"))

    def _probe(self):
        return Packet.Packet(Packet.PROBE, self._channel_byte(), self.my_id, self.my_name.encode("utf-8"))

    def _version(self):
        return Packet.Packet(Packet.VERSION, self._channel_byte(), self.my_id, VoiceFrame.version(self._build))

    def _announce(self):
        if self._link is not None and self._rendezvous is not None:
            self._rendezvous.publish(str(self.my_id) + "|" + self._link.candidates() + "|" + self.my_name)

    def _on_announce(self, text):
        parts = text.split("|", 2)
        if len(parts) < 3 or not parts[0].lstrip("-").isdigit() or int(parts[0]) == self.my_id:
            return
        member_id = int(parts[0])
        now = time.time()
        is_new = all(m["id"] != member_id for m in self.members.list(now))
        self.members.seen(member_id, parts[2], now)
        if self._link is not None:
            self._link.add_peer(member_id, parts[1], self._hello())
        if is_new:
            self._announce()

    def _send_audio(self, pcm):
        """Sends numbered voice; older apps on the channel also get the voice they know."""
        now = time.time()
        self.members.heard(self.my_id, now)
        body = self._outbox.add(Ulaw.encode(pcm))
        self._send(Packet.VOICE, body)
        others = {m["id"] for m in self.members.list(now)} - {self.my_id}
        if not others or others - self._modern:
            self._send(Packet.AUDIO, Ulaw.encode(halve(pcm)))
        self._hear_myself(body)

    def _send_end(self):
        """Sent twice, since nobody can ask for a lost end."""
        end = self._outbox.finish()
        if end is not None:
            self._send(Packet.VOICE, end)
            self._send(Packet.VOICE, end)
            self._hear_myself(end)

    def _hear_myself(self, body):
        if self.settings["hear_self"]:
            self._voice.receive(self.my_id, VoiceFrame.read_voice(body), True)

    def _send(self, kind, body):
        if self._link is not None:
            self._link.send(Packet.Packet(kind, self._channel_byte(), self.my_id, body))

    def _reply(self, member_id, packet):
        if self._link is not None:
            self._link.reply(member_id, packet)

    def _ask_again(self, talker, numbers):
        if talker in self._modern:
            self._reply(talker, Packet.Packet(Packet.RESEND, self._channel_byte(), self.my_id, VoiceFrame.resend(talker, numbers)))

    def _on_voice(self, packet, now):
        frame = VoiceFrame.read_voice(packet.body)
        if frame is None:
            return
        self._modern.add(packet.sender)
        if frame[2] is not None:
            self.members.heard(packet.sender, now)
        if not self.members.is_muted(packet.sender):
            self._voice.receive(packet.sender, frame)

    def _on_audio(self, packet, now):
        """Voice from an older app; a newer one sends it beside VOICE for others."""
        if packet.sender in self._modern:
            return
        self.members.heard(packet.sender, now)
        if not self.members.is_muted(packet.sender):
            self._voice.play(packet.sender, double(Ulaw.decode(packet.body)))

    def _on_packet(self, packet):
        if packet.kind == Packet.INVITE:
            self._on_invite(packet.body.decode("utf-8", "replace"))
            return
        if packet.channel != self._channel_byte():
            return
        now = time.time()
        if packet.kind == Packet.HELLO:
            self.members.seen(packet.sender, packet.body.decode("utf-8", "replace"), now)
            if packet.sender not in self._greeted:
                self._greeted.add(packet.sender)
                self._reply(packet.sender, self._version())
        elif packet.kind == Packet.PROBE:
            self.members.seen(packet.sender, packet.body.decode("utf-8", "replace"), now)
            self._reply(packet.sender, self._hello())
            self._reply(packet.sender, self._version())
        elif packet.kind == Packet.AUDIO:
            self._on_audio(packet, now)
        elif packet.kind == Packet.VOICE:
            self._on_voice(packet, now)
        elif packet.kind == Packet.VERSION:
            self._modern.add(packet.sender)
        elif packet.kind == Packet.RESEND:
            for body in self._outbox.again(VoiceFrame.read_resend(packet.body, self.my_id)):
                self._reply(packet.sender, Packet.Packet(Packet.VOICE, self._channel_byte(), self.my_id, body))
        elif packet.kind == Packet.CALL:
            self._on_call(packet, now)
        elif packet.kind == Packet.BYE:
            self.members.remove(packet.sender)
            if self._link is not None:
                self._link.remove_peer(packet.sender)

    def _on_call(self, packet, now):
        """Rings for a CALL; it may arrive twice, as a broadcast and directly."""
        name = packet.body.decode("utf-8", "replace")
        self.members.seen(packet.sender, name, now)
        if self.members.is_muted(packet.sender) or now - self._last_ring < RING_S:
            return
        self._last_ring = now
        self._show(name + " is calling")
        self._voice.ring()

    def _show(self, text):
        self._notice = text
        self._notice_until = time.time() + NOTICE_S

    def _on_invite(self, body):
        """Queues an invite for the screen unless the channel is saved, already offered or declined."""
        parts = body.split("|", 2)
        channel = Channels.decode(parts[0] + "|" + parts[1]) if len(parts) == 3 else None
        known = [c["key"] for c in self.channels + self.invites] + list(self._declined)
        if channel is None or channel["key"] in known:
            return
        channel["from"] = parts[2]
        self.invites.append(channel)
    # endregion traffic
