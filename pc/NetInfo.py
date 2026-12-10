"""Local network addresses from the Windows IP helper API."""

import socket
import ctypes
import ipaddress
from ctypes import wintypes

import Log

_DISCONNECTED = 0x0008


class _IpAddrRow(ctypes.Structure):
    """MIB_IPADDRROW: addresses are stored in network byte order."""
    _fields_ = [("addr", wintypes.DWORD), ("index", wintypes.DWORD), ("mask", wintypes.DWORD),
                ("bcast", wintypes.DWORD), ("reasm", wintypes.DWORD), ("unused", wintypes.USHORT), ("type", wintypes.USHORT)]


# region addresses
def ipv4_addresses():
    """Returns (address, broadcast) strings for each connected IPv4 interface, loopback excluded."""
    iphlpapi = ctypes.windll.iphlpapi
    size = wintypes.ULONG(0)
    iphlpapi.GetIpAddrTable(None, ctypes.byref(size), False)
    if size.value == 0:
        return []
    buffer = ctypes.create_string_buffer(size.value)
    if iphlpapi.GetIpAddrTable(buffer, ctypes.byref(size), False) != 0:
        return []
    count = wintypes.DWORD.from_buffer(buffer).value
    result = []
    for row in (_IpAddrRow * count).from_buffer(buffer, 4):
        address = ipaddress.IPv4Address(socket.ntohl(row.addr))
        broadcast = ipaddress.IPv4Address(socket.ntohl(row.addr | (~row.mask & 0xFFFFFFFF)))
        if not (address.is_loopback or address.is_link_local or address.is_unspecified or row.type & _DISCONNECTED):
            result.append((str(address), str(broadcast)))
    return result


def ipv6_addresses():
    """Returns the global IPv6 addresses of this PC."""
    try:
        infos = socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET6)
    except OSError as e:
        Log.error("ipv6_addresses", e)
        return []
    addresses = {ipaddress.IPv6Address(info[4][0].split("%")[0]) for info in infos}
    return [str(a) for a in addresses if not (a.is_link_local or a.is_loopback or a.is_site_local)]
# endregion addresses
