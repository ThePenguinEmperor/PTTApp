"""Live member table, kept only in memory, same rules as the Android app."""

import threading

TALK_S = 0.4


class Members:
    """Members of the current channel; one drops out after timeout_s without packets."""

    def __init__(self):
        self.timeout_s = 6.0
        self._table = {}
        self._muted = set()
        self._lock = threading.Lock()

    # region updates
    def seen(self, member_id, name, now):
        """Records a HELLO from a member."""
        with self._lock:
            old = self._table.get(member_id)
            last_talk = old["last_talk"] if old else 0.0
            self._table[member_id] = {"id": member_id, "name": name, "last_seen": now, "last_talk": last_talk}

    def heard(self, member_id, now):
        """Records audio from a member; unknown members get a placeholder name."""
        with self._lock:
            old = self._table.get(member_id)
            name = old["name"] if old else "Member " + str(member_id & 0xFFF)
            self._table[member_id] = {"id": member_id, "name": name, "last_seen": now, "last_talk": now}

    def remove(self, member_id):
        """Removes a member that said BYE."""
        with self._lock:
            self._table.pop(member_id, None)
            self._muted.discard(member_id)

    def grace(self, now, grace_s):
        """Gives everyone grace_s from now to answer before they time out."""
        seen = now - self.timeout_s + grace_s
        with self._lock:
            for member in self._table.values():
                member["last_seen"] = max(member["last_seen"], seen)

    def clear(self):
        """Forgets everyone, used when the channel changes."""
        with self._lock:
            self._table.clear()
            self._muted.clear()
    # endregion updates

    # region muting
    def toggle_mute(self, member_id):
        """Mutes or unmutes a member locally for this session; returns True when now muted."""
        with self._lock:
            if member_id in self._muted:
                self._muted.discard(member_id)
                return False
            self._muted.add(member_id)
            return True

    def is_muted(self, member_id):
        """True when this member's audio must not be played."""
        with self._lock:
            return member_id in self._muted
    # endregion muting

    def list(self, now):
        """Drops timed out members and returns copies, last talker first, then by name."""
        with self._lock:
            for member_id in [k for k, m in self._table.items() if now - m["last_seen"] > self.timeout_s]:
                self._table.pop(member_id)
                self._muted.discard(member_id)
            rows = [dict(m, talking=m["last_talk"] > 0 and now - m["last_talk"] < TALK_S, muted=m["id"] in self._muted)
                    for m in self._table.values()]
        return sorted(rows, key=lambda m: (-m["last_talk"], m["name"]))
