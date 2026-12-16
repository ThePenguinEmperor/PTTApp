"""
Serverless UDP transport, same as the Android app.
A LAN socket on PORT always runs, so LAN invites arrive in either mode.
LAN: HELLO and BYE are broadcast to every local subnet; voice goes unicast to each known member, because a
sleeping phone gets no broadcasts, falling back to broadcast. It is sent from and received on the PORT socket,
as the phones expect. NET: direct peer to peer from a second, dual stack socket.
The relay passes the WiFi channel on to phones that reach only this PC, in either mode.
All sends run on one worker thread, so callers may be on the UI thread.
"""

import time
import queue
import socket
import threading

import Log
import Stun
import NetInfo
import Packet

LAN = 0
NET = 1
PORT = 40000
FAR_PEER_S = 90.0
SWEEP_BURST = 16
SWEEP_PAUSE_S = 0.01


class Link:
    """UDP link for one channel; NET peers are reached at the candidate address they answer from."""

    def __init__(self, mode, self_id, relay, on_packet, on_public):
        self.mode = mode
        self._relay = relay
        self._self_id = self_id
        self.public_address = ""
        self._on_packet = on_packet
        self._on_public = on_public
        self._peers = {}
        self._lan_peers = {}
        self._broadcasts = []
        self._lock = threading.Lock()
        self._tasks = queue.Queue()
        self._running = True
        self._lan_socket = self._open_lan_socket()
        self._socket = self._lan_socket if mode == LAN else self._open_net_socket()
        self.refresh()
        threading.Thread(target=self._work_loop, daemon=True).start()
        for sock in {self._lan_socket, self._socket}:
            threading.Thread(target=self._receive_loop, args=(sock,), daemon=True).start()
        relay.set_listener(self._on_relayed)

    # region sending
    def send(self, packet):
        """Queues a packet for every member of the channel."""
        data = packet.encode()
        self._tasks.put(lambda: [self._send_to(data, t) for t in self._targets(packet.kind)])
        if self.mode == LAN:
            self._relay.send(packet)

    def broadcast(self, packet):
        """Queues a packet as a broadcast on every local subnet, in either mode."""
        data = packet.encode()
        self._tasks.put(lambda: [self._send_to(data, t, self._lan_socket) for t in self._broadcasts])
        self._relay.send(packet)

    def reply(self, peer_id, packet):
        """Answers one member at the address it was last heard from."""
        if self._relay.has(peer_id):
            self._relay.send_to(peer_id, packet)
            return
        data = packet.encode()
        with self._lock:
            peer = self._peers.get(peer_id)
            target = self._lan_peers.get(peer_id) if self.mode == LAN else peer and peer["confirmed"]
        if target:
            self._tasks.put(lambda: self._send_to(data, target))

    def keep_alive(self, packet):
        """Sends only to NET peers behind NAT, to keep the path open; drops those that went silent."""
        data = packet.encode()
        oldest = time.time() - FAR_PEER_S
        with self._lock:
            far = {k: p for k, p in self._peers.items() if not p["confirmed"] or not NetInfo.is_near(p["confirmed"][0])}
            for peer_id in [k for k, p in far.items() if p["last_seen"] < oldest]:
                self._peers.pop(peer_id)
                far.pop(peer_id)
            targets = self._addresses(far.values())
        self._tasks.put(lambda: [self._send_to(data, t) for t in targets])

    def sweep(self, packet):
        """Sends to every address of the local network, since sleeping phones get no broadcasts."""
        data = packet.encode()
        self._tasks.put(lambda: self._sweep_now(data))

    def refresh(self):
        """Re-reads broadcast addresses; in NET mode also asks STUN for the public address again."""
        self._tasks.put(self._refresh_now)

    def add_peer(self, peer_id, candidates, hello):
        """Adds or updates a NET peer and punches toward it; candidates are "host port" pairs joined by commas."""
        data = hello.encode()
        self._tasks.put(lambda: self._add_peer_now(peer_id, candidates, data))

    def remove_peer(self, peer_id):
        """Forgets a NET peer."""
        with self._lock:
            self._peers.pop(peer_id, None)
            self._lan_peers.pop(peer_id, None)

    def candidates(self):
        """This PC's NET candidates: public address, local IPv4 and global IPv6, as for add_peer."""
        port = str(self._socket.getsockname()[1])
        local = [a for a, b in NetInfo.ipv4_addresses()] + NetInfo.ipv6_addresses()
        found = ([self.public_address] if self.public_address else []) + [a + " " + port for a in local]
        return ",".join(found)

    def close(self):
        """Stops after queued sends finish and frees the port."""
        self._running = False
        self._tasks.put(self._socket.close)
        self._tasks.put(self._lan_socket.close)
        self._tasks.put(None)
    # endregion sending

    # region worker
    def _open_lan_socket(self):
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
        sock.bind(("", PORT))
        return sock

    def _open_net_socket(self):
        sock = socket.socket(socket.AF_INET6, socket.SOCK_DGRAM)
        sock.setsockopt(socket.IPPROTO_IPV6, socket.IPV6_V6ONLY, 0)
        sock.bind(("::", 0))
        return sock

    def _targets(self, kind):
        with self._lock:
            if self.mode == NET:
                return self._addresses(self._peers.values())
        return self._lan_targets(kind)

    def _lan_targets(self, kind):
        with self._lock:
            known = list(set(self._lan_peers.values()))
        if kind in (Packet.AUDIO, Packet.VOICE):
            return known or self._broadcasts
        return self._broadcasts + known

    def _addresses(self, peers):
        """Each peer's confirmed address, or all its candidates while none has answered; every address once."""
        found = [t for peer in peers for t in ([peer["confirmed"]] if peer["confirmed"] else peer["candidates"])]
        return list(dict.fromkeys(found))

    def _sweep_now(self, data):
        hosts = NetInfo.lan_hosts()
        for start in range(0, len(hosts), SWEEP_BURST):
            for host in hosts[start:start + SWEEP_BURST]:
                self._send_to(data, (host, PORT), self._lan_socket)
            time.sleep(SWEEP_PAUSE_S)

    def _refresh_now(self):
        self._broadcasts = [(b, PORT) for a, b in NetInfo.ipv4_addresses()]
        if self.mode == LAN:
            return
        target = self._resolve(Stun.HOST, Stun.PORT, socket.AF_INET)
        if target is not None:
            self._send_to(Stun.request(), target)

    def _add_peer_now(self, peer_id, candidates, data):
        found = []
        for pair in candidates.split(","):
            parts = pair.strip().split(" ")
            target = self._resolve(parts[0], int(parts[1])) if len(parts) == 2 and parts[1].isdigit() else None
            if target is not None:
                found.append(target)
        with self._lock:
            old = self._peers.get(peer_id)
            confirmed = old["confirmed"] if old and old["confirmed"] in found else None
            self._peers[peer_id] = {"candidates": found, "confirmed": confirmed, "last_seen": time.time()}
        for target in found:
            self._send_to(data, target)

    def _resolve(self, host, port, family=socket.AF_UNSPEC):
        """Returns a socket address for this socket's family; IPv4 becomes IPv4-mapped on the NET socket."""
        family = socket.AF_INET if self.mode == LAN else family
        try:
            info = socket.getaddrinfo(host, port, family, socket.SOCK_DGRAM)[0]
        except OSError as e:
            Log.error("resolve " + host, e)
            return None
        if self.mode == NET and info[0] == socket.AF_INET:
            return ("::ffff:" + info[4][0], port, 0, 0)
        return info[4]

    def _send_to(self, data, target, sock=None):
        try:
            (sock or self._socket).sendto(data, target)
        except OSError as e:
            Log.error("send", e)

    def _work_loop(self):
        while True:
            task = self._tasks.get()
            if task is None:
                return
            task()
    # endregion worker

    # region receiving
    def _receive_loop(self, sock):
        """ConnectionResetError is Windows reporting an ICMP unreachable for an earlier send; it is skipped."""
        while self._running:
            try:
                data, source = sock.recvfrom(2048)
            except ConnectionResetError:
                continue
            except OSError as e:
                if self._running:
                    Log.error("receive", e)
                return
            if self.mode == NET and Stun.is_response(data):
                self._on_stun(Stun.parse(data))
                continue
            packet = Packet.Packet.decode(data)
            if packet is None or packet.sender == self._self_id or self._relay.has(packet.sender):
                continue
            if sock is self._lan_socket:
                self._remember(packet, source)
                self._relay.send(packet)
            if self.mode == NET and sock is self._socket:
                with self._lock:
                    if packet.sender in self._peers:
                        self._peers[packet.sender].update(confirmed=source, last_seen=time.time())
            self._on_packet(packet)

    def _remember(self, packet, source):
        with self._lock:
            if packet.kind == Packet.BYE:
                self._lan_peers.pop(packet.sender, None)
            elif packet.kind != Packet.INVITE:
                self._lan_peers[packet.sender] = (source[0], PORT)

    def _on_relayed(self, packet, is_new):
        """Passes a relayed phone's packet to the WiFi, the other relayed phones and this PC."""
        data = packet.encode()
        with self._lock:
            self._lan_peers.pop(packet.sender, None)
        self._tasks.put(lambda: [self._send_to(data, t, self._lan_socket) for t in self._lan_targets(packet.kind)])
        self._relay.send(packet)
        if is_new:
            self.sweep(packet)
        self._on_packet(packet)

    def _on_stun(self, address):
        if address is not None and address != self.public_address:
            self.public_address = address
            self._on_public(address)
    # endregion receiving
