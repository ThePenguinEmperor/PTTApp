"""
Saved channels, same form as the Android app: "key|name" per line, the key being 32 hex digits.
Stored in %APPDATA%\\PTTApp\\channels.txt; this is the only thing the PC app saves.
"""

import os
import re
import secrets

import Log

_KEY = re.compile("[0-9a-f]{32}")


# region codec
def create(name):
    """Makes a new channel with a fresh random key."""
    clean = name.strip().replace("|", " ")
    return {"key": secrets.token_hex(16), "name": clean}


def decode(text):
    """Reads "key|name"; None when the key is not 32 hex digits or the name is empty."""
    parts = text.strip().split("|", 1)
    if len(parts) < 2 or not _KEY.fullmatch(parts[0]) or not parts[1].strip():
        return None
    return {"key": parts[0], "name": parts[1]}
# endregion codec


# region storage
def _path():
    """Path of the saved channel file."""
    folder = os.path.join(os.environ.get("APPDATA", os.path.expanduser("~")), "PTTApp")
    return os.path.join(folder, "channels.txt")


def load():
    """Returns the saved channels, oldest first."""
    try:
        with open(_path(), encoding="utf-8") as file:
            found = [decode(line) for line in file]
    except FileNotFoundError:
        return []
    except OSError as e:
        Log.error("load channels", e)
        return []
    return [c for c in found if c is not None]


def save(channels):
    """Writes the whole channel list."""
    try:
        os.makedirs(os.path.dirname(_path()), exist_ok=True)
        with open(_path(), "w", encoding="utf-8") as file:
            file.writelines(c["key"] + "|" + c["name"] + "\n" for c in channels)
    except OSError as e:
        Log.error("save channels", e)
# endregion storage
