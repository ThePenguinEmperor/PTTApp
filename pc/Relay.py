"""
Passes the WiFi channel on to phones that cannot reach the WiFi themselves, for example behind PhoneBox's VPN.
Each phone keeps one TCP connection; every packet goes after a 2 byte length, and an empty frame says "ready".
"""

import socket
import struct
import threading

import Log
import Packet
import OtaServer

PORT = 8769
SEND_MS = 1000
_LENGTH = struct.Struct(">H")


# region format
def frame(data):
    """One packet with its length in front."""
    return _LENGTH.pack(len(data)) + data


def read_frame(stream):
    """Reads one packet's bytes from a binary stream; None at its end."""
    head = stream.read(_LENGTH.size)
    if len(head) < _LENGTH.size:
        return None
    size = _LENGTH.unpack(head)[0]
    data = stream.read(size)
    return data if len(data) == size else None
# endregion format


class Relay:
    """TCP side of the channel. Clients are served only while a listener is set."""

    def __init__(self):
        self._listener = None
        self._clients = {}
        self._open = set()
        self._lock = threading.Lock()
        self._send_lock = threading.Lock()
        self._server = self._listen()
        if self._server is not None:
            threading.Thread(target=self._accept_loop, daemon=True).start()

    # region control
    def set_listener(self, listener):
        """Calls listener(packet, is_new) from a client's thread; None drops every client."""
        self._listener = listener
        if listener is None:
            with self._lock:
                clients = list(self._open)
            for client in clients:
                self._drop(client)

    def has(self, member_id):
        """True while this member is connected here."""
        with self._lock:
            return member_id in self._clients

    def send(self, packet):
        """Sends a packet to every client except its own sender."""
        with self._lock:
            targets = [client for member_id, client in self._clients.items() if member_id != packet.sender]
        for client in targets:
            self._write(client, packet.encode())

    def send_to(self, member_id, packet):
        """Sends a packet to one client."""
        with self._lock:
            client = self._clients.get(member_id)
        if client is not None:
            self._write(client, packet.encode())
    # endregion control

    # region connections
    def _listen(self):
        server = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        try:
            server.bind(("", PORT))
            server.listen()
            return server
        except OSError as e:
            Log.error("relay", e)
            server.close()
            return None

    def _accept_loop(self):
        while True:
            try:
                client, address = self._server.accept()
            except OSError as e:
                Log.error("relay accept", e)
                return
            if self._listener is None or not OtaServer.is_allowed(address[0]):
                client.close()
                continue
            threading.Thread(target=self._serve, args=(client,), daemon=True).start()

    def _serve(self, client):
        with self._lock:
            self._open.add(client)
        member_id = None
        try:
            client.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
            client.setsockopt(socket.SOL_SOCKET, socket.SO_KEEPALIVE, 1)
            client.setsockopt(socket.SOL_SOCKET, socket.SO_SNDTIMEO, SEND_MS)
            client.sendall(frame(b""))
            stream = client.makefile("rb")
            data = read_frame(stream)
            while data is not None:
                packet = Packet.Packet.decode(data)
                listener = self._listener
                if listener is None:
                    break
                if packet is not None:
                    is_new = member_id != packet.sender
                    member_id = packet.sender
                    with self._lock:
                        self._clients[member_id] = client
                    listener(packet, is_new)
                data = read_frame(stream)
        except OSError as e:
            Log.error("relay client", e)
        finally:
            with self._lock:
                self._open.discard(client)
                if self._clients.get(member_id) is client:
                    self._clients.pop(member_id)
            client.close()

    def _write(self, client, data):
        try:
            with self._send_lock:
                client.sendall(frame(data))
        except OSError as e:
            Log.error("relay send", e)
            self._drop(client)

    def _drop(self, client):
        """Ends the connection, which also ends its reading thread."""
        try:
            client.shutdown(socket.SHUT_RDWR)
        except OSError:
            client.close()
    # endregion connections
