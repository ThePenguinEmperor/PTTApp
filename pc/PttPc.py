"""
PTT for Windows, the companion of the Android app. Start with Run.bat, or: pythonw PttPc.py
Hold the push to talk button, or the talk key (F8 by default) from any app. Closing the window hides it in the tray.
"""

import time
import queue
import ctypes
import tkinter as tk
from tkinter import ttk
from tkinter import messagebox
from tkinter import simpledialog

from Link import LAN, NET
from Tray import Tray
from Radio import Radio, TICK_S

POLL_MS = 50
WIFI_CHOICES = ["WiFi channel " + str(n) for n in range(1, 10)]
NEW_CHOICE = "New channel..."
DEFAULT_KEY = (0x77, "F8")
ROW_HEIGHT = 26


class PttWindow:
    """The single window: channel picker, push to talk, members by last talker. Click a member to mute it."""

    def __init__(self, root):
        self.root = root
        self.radio = Radio()
        self.key_code, self.key_name = DEFAULT_KEY
        self._mouse_down = False
        self._choosing_key = False
        self._asking = False
        self._rows = []
        self._tray_commands = queue.Queue()
        self._build()
        self._fill_choices()
        self.tray = Tray("PTT", self._tray_menu, self._tray_commands.put)
        root.protocol("WM_DELETE_WINDOW", self.root.withdraw)
        root.after(POLL_MS, self._poll)
        root.after(int(TICK_S * 1000), self._tick)

    # region layout
    def _build(self):
        self.root.title("PTT")
        self.root.geometry("340x460")
        top = ttk.Frame(self.root, padding=8)
        top.pack(fill="x")
        self.choice = ttk.Combobox(top, state="readonly")
        self.choice.pack(side="left", fill="x", expand=True)
        self.choice.bind("<<ComboboxSelected>>", lambda e: self._on_choice())
        self.invite_button = ttk.Button(top, text="Invite", width=7, command=self._on_invite)
        self.leave_button = ttk.Button(top, text="Leave", width=7, command=self._on_leave)
        self.talk_button = tk.Label(self.root, text="PUSH TO TALK", height=4, bg="#2d6cdf", fg="white", font=("Segoe UI", 16, "bold"))
        self.talk_button.pack(fill="x", padx=8)
        self.talk_button.bind("<ButtonPress-1>", lambda e: self._set_mouse(True))
        self.talk_button.bind("<ButtonRelease-1>", lambda e: self._set_mouse(False))
        keys = ttk.Frame(self.root, padding=8)
        keys.pack(fill="x")
        self.key_label = ttk.Label(keys)
        self.key_label.pack(side="left")
        ttk.Button(keys, text="Change key", command=self._on_change_key).pack(side="right")
        self.online_button = ttk.Button(keys, width=11, command=self._on_online)
        self.online_button.pack(side="right", padx=4)
        self.status = ttk.Label(self.root, padding=(8, 0))
        self.status.pack(fill="x")
        self.list = tk.Canvas(self.root, highlightthickness=0, bg="white")
        self.list.pack(fill="both", expand=True, padx=8, pady=8)
        self.list.bind("<Button-1>", self._on_member_click)
        self.root.bind("<Key>", self._on_key)
        self._show_key()

    def _fill_choices(self):
        """Lists WiFi channels, saved channels and the new channel entry, and selects the current one."""
        names = [c["name"] for c in self.radio.channels]
        self.choice["values"] = WIFI_CHOICES + names + [NEW_CHOICE]
        current = self.radio.current_channel()
        index = len(WIFI_CHOICES) + self.radio.channels.index(current) if current else self.radio.channel - 1
        self.choice.current(index)
        for button in (self.invite_button, self.leave_button):
            if current:
                button.pack(side="left", padx=(4, 0))
            else:
                button.pack_forget()

    def _draw(self):
        """Redraws members: green dot while talking, red name when muted."""
        self.list.delete("all")
        self._rows = self.radio.members.list(time.time())
        for i, member in enumerate(self._rows):
            y = i * ROW_HEIGHT + ROW_HEIGHT // 2
            color = "#2ecc40" if member["talking"] else "#cccccc"
            self.list.create_oval(6, y - 6, 18, y + 6, fill=color, outline="")
            label = member["name"] + ("  (muted)" if member["muted"] else "")
            self.list.create_text(28, y, text=label, anchor="w", fill="#c0392b" if member["muted"] else "black", font=("Segoe UI", 11))
        where = self._where()
        inviting = " - inviting nearby" if time.time() < self.radio.invite_until else ""
        self.status["text"] = where + " - " + str(len(self._rows)) + " online" + inviting if self.radio.online else "Offline - press Connect"
        self.online_button["text"] = "Disconnect" if self.radio.online else "Connect"
        self.talk_button["bg"] = "#e74c3c" if self.radio.talking else "#2d6cdf"
        self.talk_button["text"] = "TALKING" if self.radio.talking else "PUSH TO TALK"

    def _where(self):
        current = self.radio.current_channel()
        return "Internet: " + current["name"] if current else "WiFi channel " + str(self.radio.channel)

    def _show_key(self):
        self.key_label["text"] = "Press a key..." if self._choosing_key else "Hold " + self.key_name + " in any app to talk"
        self.root.focus_set()
    # endregion layout

    # region events
    def _on_online(self):
        """Disconnects, or connects again to the channel shown in the picker."""
        if self.radio.online:
            self.radio.go_offline()
        else:
            self._on_choice()

    def _on_choice(self):
        index = self.choice.current()
        if index < len(WIFI_CHOICES):
            self.radio.connect(LAN, index + 1, "")
        elif index < len(WIFI_CHOICES) + len(self.radio.channels):
            self.radio.connect(NET, 0, self.radio.channels[index - len(WIFI_CHOICES)]["key"])
        else:
            name = simpledialog.askstring("New channel", "Channel name:", parent=self.root)
            if name:
                self.radio.create_channel(name)
        self._fill_choices()

    def _on_invite(self):
        self.radio.invite()
        self._draw()

    def _on_leave(self):
        current = self.radio.current_channel()
        if current and messagebox.askyesno("Leave", "Forget the channel " + current["name"] + "?", parent=self.root):
            self.radio.leave()
            self._fill_choices()

    def _on_change_key(self):
        self._choosing_key = True
        self._show_key()

    def _on_key(self, event):
        """Takes the next key as the talk key; on Windows, Tk keycode is the virtual key code."""
        if self._choosing_key:
            self.key_code, self.key_name = event.keycode, event.keysym
            self._choosing_key = False
            self._show_key()

    def _on_member_click(self, event):
        index = event.y // ROW_HEIGHT
        if index < len(self._rows) and self._rows[index]["id"] != self.radio.my_id:
            self.radio.members.toggle_mute(self._rows[index]["id"])
            self._draw()

    def _set_mouse(self, down):
        self._mouse_down = down
        self._poll_talk()

    def _poll_talk(self):
        """Talks while the mouse holds the button or the talk key is down anywhere in Windows."""
        key_down = not self._choosing_key and ctypes.windll.user32.GetAsyncKeyState(self.key_code) & 0x8000
        if self._mouse_down or key_down:
            self.radio.start_talk()
        else:
            self.radio.stop_talk()

    def _poll(self):
        if self._run_tray_commands():
            return
        self._poll_talk()
        if self.radio.invites and not self._asking:
            self._ask_invite(self.radio.invites.pop(0))
        self._draw()
        self.root.after(POLL_MS, self._poll)

    def _ask_invite(self, channel):
        """Asks about one invite; polling goes on under the dialog, so further invites wait."""
        self._asking = True
        self.root.deiconify()
        question = channel["from"] + " invites you to the channel " + channel["name"] + ". Join?"
        self.radio.answer(channel, messagebox.askyesno("Invite", question, parent=self.root))
        self._asking = False
        self._fill_choices()

    def _tick(self):
        self.radio.tick()
        status = self._where() + " - " + str(len(self._rows)) + " online" if self.radio.online else "Offline"
        self.tray.set_tip("PTT: " + status)
        self.root.after(int(TICK_S * 1000), self._tick)

    def _tray_menu(self):
        """Tray menu entries; read on the tray thread."""
        return [("show", "Show"), ("online", "Disconnect" if self.radio.online else "Connect"), ("quit", "Quit")]

    def _run_tray_commands(self):
        """Runs queued tray menu choices; returns True after Quit."""
        while not self._tray_commands.empty():
            command = self._tray_commands.get()
            if command == "show":
                self.root.deiconify()
                self.root.lift()
            elif command == "online":
                self._on_online()
            elif command == "quit":
                self._quit()
                return True
        return False

    def _quit(self):
        self.radio.close()
        self.tray.close()
        self.root.destroy()
    # endregion events


if __name__ == "__main__":
    window = PttWindow(tk.Tk())
    window.root.mainloop()
