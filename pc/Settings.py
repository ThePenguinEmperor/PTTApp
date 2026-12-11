"""
PC app settings, the same as the phone's where they apply: name, hear yourself, plus the talk key.
Stored as JSON in %APPDATA%\\PTTApp\\settings.json, next to the saved channels.
"""

import os
import json
import socket

import Log

DEFAULTS = {"name": "", "hear_self": False, "key_code": 0x77, "key_name": "F8"}


# region storage
def _path():
    """Path of the settings file."""
    folder = os.path.join(os.environ.get("APPDATA", os.path.expanduser("~")), "PTTApp")
    return os.path.join(folder, "settings.json")


def load():
    """Returns all settings, defaults filled in for missing or unreadable values."""
    values = dict(DEFAULTS)
    try:
        with open(_path(), encoding="utf-8") as file:
            stored = json.load(file)
    except FileNotFoundError:
        return values
    except (OSError, ValueError) as e:
        Log.error("load settings", e)
        return values
    values.update({k: stored[k] for k in DEFAULTS if k in stored and type(stored[k]) is type(DEFAULTS[k])})
    return values


def save(values):
    """Writes all settings."""
    try:
        os.makedirs(os.path.dirname(_path()), exist_ok=True)
        with open(_path(), "w", encoding="utf-8") as file:
            json.dump(values, file)
    except OSError as e:
        Log.error("save settings", e)


def device_name(values):
    """The chosen name, or the computer name when none is set; '|' is not allowed in names."""
    name = values["name"].strip() or socket.gethostname()
    return name.replace("|", " ")
# endregion storage
