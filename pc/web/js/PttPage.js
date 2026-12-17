/**
 * PTT window page: builds the layout with jinker and mirrors the Python state polled through pywebview.
 */
class PttPage {
    static POLL_MS = 100;
    static MOUSE_KEYS = { 1: [4, 'Middle mouse'], 2: [2, 'Right mouse'], 3: [5, 'Mouse back'], 4: [6, 'Mouse forward'] };

    /**
     * Builds the layout; polling starts once the pywebview bridge is ready.
     */
    constructor(api) {
        this.api = api;
        this.state = null;
        this.choices_key = '';
        this.asked_invite = '';
        this.build();
        set_app_theme('dark');
        document.addEventListener('keydown', e => this.on_key(e));
        document.addEventListener('mousedown', e => this.on_mouse_key(e), true);
        document.addEventListener('mouseup', e => this.block_side_buttons(e), true);
        this.poll();
    }

    // #region layout
    /**
     * Places every element in the ptt_app grid.
     */
    build() {
        let oc = document.oc;
        oc.configure_grid('ptt_app', { gap: 8 });
        oc.configure_column('ptt_app', 1, { weight: 1 });
        oc.configure_row('ptt_app', 5, { weight: 1 });
        this.channel_select = oc.object_generate('select', {
            parent: 'ptt_app', row: 1, col: 1, sticky: 'ew', class_name: 'ptt_select',
            events: { change: () => this.on_choice() }
        });
        this.invite_button = oc.object_generate('button', { parent: 'ptt_app', row: 1, col: 2, text: 'Invite', class_name: 'ptt_small', events: { click: () => this.on_invite() } });
        this.leave_button = oc.object_generate('button', { parent: 'ptt_app', row: 1, col: 3, text: 'Leave', class_name: 'ptt_small', events: { click: () => this.on_leave() } });
        this.talk_button = oc.object_generate('button', { parent: 'ptt_app', row: 2, col: 1, col_span: 3, sticky: 'ew', text: 'PUSH TO TALK', class_name: 'ptt_talk' });
        this.talk_button.addEventListener('pointerdown', e => this.on_talk_press(e, true));
        this.talk_button.addEventListener('pointerup', e => this.on_talk_press(e, false));
        this.talk_button.addEventListener('pointercancel', e => this.on_talk_press(e, false));
        this.key_label = oc.object_generate('div', { parent: 'ptt_app', row: 3, col: 1, sticky: 'w', class_name: 'ptt_muted_text' });
        this.online_button = oc.object_generate('button', { parent: 'ptt_app', row: 3, col: 2, class_name: 'ptt_small', events: { click: () => this.on_online() } });
        oc.object_generate('button', { parent: 'ptt_app', row: 3, col: 3, text: 'Settings', class_name: 'ptt_small', events: { click: () => this.open_settings() } });
        this.status_label = oc.object_generate('div', { parent: 'ptt_app', row: 4, col: 1, col_span: 2, sticky: 'w', class_name: 'ptt_muted_text' });
        this.call_button = oc.object_generate('button', { parent: 'ptt_app', row: 4, col: 3, text: 'Call all', class_name: 'ptt_small', events: { click: () => this.api.call() } });
        this.member_list = oc.object_generate('div', { parent: 'ptt_app', row: 5, col: 1, col_span: 3, sticky: 'nsew', class_name: 'ptt_members' });
    }

    /**
     * Applies a state snapshot from Python to every element.
     */
    render(state) {
        this.state = state;
        this.render_choices(state);
        this.invite_button.style.display = state.saved && state.online ? '' : 'none';
        this.leave_button.style.display = state.saved ? '' : 'none';
        this.talk_button.textContent = state.talking ? 'TALKING' : 'PUSH TO TALK';
        this.talk_button.classList.toggle('ptt_live', state.talking);
        this.talk_button.disabled = !state.online;
        this.key_label.textContent = state.choosing_key ? 'Press a key...' : 'Hold ' + state.key_name + ' in any app to talk';
        this.online_button.textContent = state.online ? 'Disconnect' : 'Connect';
        this.call_button.disabled = !state.online;
        this.status_label.textContent = state.online
            ? state.notice || state.where + ' - ' + state.members.length + ' online' + (state.inviting ? ' - inviting nearby' : '')
            : 'Offline - press Connect';
        this.render_members(state.members);
        if (state.invite && state.invite.key !== this.asked_invite) {
            this.ask_invite(state.invite);
        }
    }

    /**
     * Rebuilds the channel options only when the list changed, so an open dropdown is not disturbed.
     */
    render_choices(state) {
        let key = JSON.stringify(state.choices);
        if (key !== this.choices_key) {
            this.choices_key = key;
            this.channel_select.replaceChildren(...state.choices.concat(['+ New channel']).map((name, i) => new Option(name, String(i))));
        }
        if (document.activeElement !== this.channel_select) {
            this.channel_select.value = String(state.selected);
        }
    }

    /**
     * Draws members: green dot while talking, red name when muted. Clicking a member toggles mute.
     */
    render_members(members) {
        let rows = members.map(member => {
            let row = document.createElement('div');
            row.className = 'ptt_member' + (member.muted ? ' ptt_member_muted' : '');
            let dot = document.createElement('span');
            dot.className = 'ptt_dot' + (member.talking ? ' ptt_dot_live' : '');
            row.append(dot, member.name + (member.muted ? '  (muted)' : ''));
            if (!member.me) {
                row.addEventListener('click', () => this.api.toggle_mute(member.id));
            }
            return row;
        });
        this.member_list.replaceChildren(...rows);
    }
    // #endregion layout

    /**
     * Opens the settings popup: name, hear yourself, the talk key and starting with Windows, saved at once on change.
     */
    open_settings() {
        let state = this.state;
        new PopupOverlay(box => {
            let oc = document.oc;
            oc.configure_grid(box, { gap: 8 });
            oc.configure_column(box, 1, { weight: 1 });
            oc.object_generate('h3', { parent: box, row: 1, col: 1, col_span: 2, text: 'Settings' });
            oc.object_generate('div', { parent: box, row: 2, col: 1, col_span: 2, text: 'YOUR NAME', class_name: 'ptt_section' });
            let name = oc.object_generate('input', { parent: box, row: 3, col: 1, col_span: 2, sticky: 'ew', class_name: 'ptt_select', value: state.name, placeholder: state.shown_name });
            oc.object_generate('div', { parent: box, row: 4, col: 1, col_span: 2, text: 'Others see this name in their member list. Empty uses the computer name.', class_name: 'ptt_muted_text' });
            name.addEventListener('change', () => this.api.save_settings(name.value, this.state.hear_self));
            oc.object_generate('div', { parent: box, row: 5, col: 1, col_span: 2, text: 'TALK KEY', class_name: 'ptt_section' });
            this.settings_key = oc.object_generate('div', { parent: box, row: 6, col: 1, sticky: 'w', text: state.key_name });
            oc.object_generate('button', { parent: box, row: 6, col: 2, text: 'Change', class_name: 'ptt_small', events: { click: () => this.on_change_key() } });
            oc.object_generate('div', { parent: box, row: 7, col: 1, col_span: 2, text: 'Press Change, then a key or a mouse button (middle, right or side). Hold it in any app to talk.', class_name: 'ptt_muted_text' });
            oc.object_generate('div', { parent: box, row: 8, col: 1, col_span: 2, text: 'SOUND', class_name: 'ptt_section' });
            let holder = oc.object_generate('div', { parent: box, row: 9, col: 1, col_span: 2, sticky: 'w' });
            new ToggleSwitch(holder, { label: 'Hear myself after talking', checked: state.hear_self, on_change: on => this.api.save_settings(name.value, on) });
            oc.object_generate('div', { parent: box, row: 10, col: 1, col_span: 2, text: 'Plays your message back when you stop, just as the others get it.', class_name: 'ptt_muted_text' });
            oc.object_generate('div', { parent: box, row: 11, col: 1, col_span: 2, text: 'WINDOWS', class_name: 'ptt_section' });
            let starter = oc.object_generate('div', { parent: box, row: 12, col: 1, col_span: 2, sticky: 'w' });
            new ToggleSwitch(starter, { label: 'Start with Windows', checked: state.autostart, on_change: on => this.api.set_autostart(on) });
            oc.object_generate('div', { parent: box, row: 13, col: 1, col_span: 2, text: 'Starts in the tray, so phones behind a VPN and updates always find this PC.', class_name: 'ptt_muted_text' });
        }, { width: 320 }, () => this.on_settings_closed()).open();
    }

    /**
     * Ends key choosing when the settings popup closes.
     */
    on_settings_closed() {
        this.settings_key = null;
        this.api.cancel_key_choice();
    }

    /**
     * Waits for the next key press to become the talk key.
     */
    on_change_key() {
        this.settings_key.textContent = 'Press a key...';
        this.api.start_key_choice();
    }

    // #region events
    /**
     * Joins the picked channel, or asks for a name when New channel is picked.
     */
    async on_choice() {
        let index = Number(this.channel_select.value);
        this.channel_select.blur();
        if (index < this.state.choices.length) {
            await this.api.choose(index);
            return;
        }
        let name = await UserPromptInput.ask({ title: 'New channel', text: 'Channel name', options: { Create: 'create', Cancel: 'cancel' } });
        if (name && name.trim()) {
            await this.api.create_channel(name);
        }
    }

    /**
     * Starts the 60 second invite broadcast.
     */
    async on_invite() {
        await this.api.invite();
        MessageBox.info('Inviting everyone on this WiFi for 60 s', this.invite_button, { timeout: 3000, position: 'bottom' });
    }

    /**
     * Forgets the current saved channel after a confirmation.
     */
    async on_leave() {
        let ok = await UserPrompt.ask({ title: 'Leave', text: 'Forget this channel? A new invite is needed to come back.', options: { Leave: true, Cancel: false }, timeout: 0 });
        if (ok) {
            await this.api.leave();
        }
    }

    /**
     * Disconnects, or connects to the channel shown in the picker.
     */
    async on_online() {
        await this.api.toggle_online(Number(this.channel_select.value));
    }

    /**
     * Holds talking while the pointer holds the button.
     */
    on_talk_press(e, down) {
        if (down) {
            this.talk_button.setPointerCapture(e.pointerId);
        }
        this.api.set_mouse(down);
    }

    /**
     * Takes the next key as the talk key while choosing; keyCode is the Windows virtual key code.
     */
    on_key(e) {
        if (this.state && this.state.choosing_key && e.key !== 'Escape') {
            e.preventDefault();
            let name = e.key === ' ' ? 'Space' : (e.key.length === 1 ? e.key.toUpperCase() : e.key);
            this.api.set_key(e.keyCode, name);
            if (this.settings_key) {
                this.settings_key.textContent = name;
            }
        }
    }

    /**
     * Takes a mouse button other than the left one as the talk key while choosing.
     */
    on_mouse_key(e) {
        let mouse_key = PttPage.MOUSE_KEYS[e.button];
        if (mouse_key && this.state && this.state.choosing_key) {
            e.preventDefault();
            e.stopPropagation();
            this.api.set_key(mouse_key[0], mouse_key[1]);
            if (this.settings_key) {
                this.settings_key.textContent = mouse_key[1];
            }
        }
        this.block_side_buttons(e);
    }

    /**
     * Stops the side mouse buttons from navigating the page back or forward.
     */
    block_side_buttons(e) {
        if (e.button === 3 || e.button === 4) {
            e.preventDefault();
        }
    }

    /**
     * Asks once about an invite; it auto-declines after 60 s.
     */
    async ask_invite(invite) {
        this.asked_invite = invite.key;
        let accept = await UserPrompt.ask({ title: 'Invite', text: invite.from + ' invites you to the channel ' + invite.name + '.', options: { Join: true, Decline: false }, timeout: 60, default_value: false });
        await this.api.answer_invite(invite.key, accept === true);
    }

    /**
     * Reads the state every POLL_MS.
     */
    async poll() {
        try {
            this.render(await this.api.get_state());
        } catch (e) {
            console.error('poll: ' + e);
        }
        setTimeout(() => this.poll(), PttPage.POLL_MS);
    }
    // #endregion events
}

window.addEventListener('pywebviewready', () => {
    window.ptt_page = new PttPage(window.pywebview.api);
});
