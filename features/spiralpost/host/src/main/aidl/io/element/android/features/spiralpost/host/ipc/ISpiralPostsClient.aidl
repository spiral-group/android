// Copyright 2026 the Spiral authors.
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.element.android.features.spiralpost.host.ipc;

import io.element.android.features.spiralpost.host.ipc.SpiralPostsReady;
import io.element.android.features.spiralpost.host.ipc.SpiralPostSurface;

// :posts -> the main process (W9 § 8, I1b § 11). Everything here comes from a process that runs hostile code: the main process
// checks each call (SpiralPostWire) and drops what doesn't fit. Oneway, so a stuck main never holds :posts, nor the other way.
oneway interface ISpiralPostsClient {
    void ready(in SpiralPostsReady ready);
    // The slot's window, answering the open whose sequence it carries: the main process drops one answering an older open.
    void surface(int slot, long sequence, in SpiralPostSurface surface);
    void mounted(int slot, long generation, int outcome, String detail);
    void request(int slot, long generation, String requestId, String method, String args);
    void gone(int slot, long generation, int reason);
    // The answer to the main process's `reveal` of the same slot, mount and number (SpiralRevealOutcome).
    void revealed(int slot, long generation, long reveal, int outcome);
    // The slot's page asked its parents not to intercept the gesture that went down at `downTime` (a drag the page keeps, a selection):
    // the main process holds its list still for that gesture only, if it is still going on and began on that post (AD68 (1)).
    void claim(int slot, long generation, long downTime);
    // The slot's page holds the keyboard (`editing`) or let it go: while it does, BACK closes the keyboard, not the screen.
    void editing(int slot, long generation, boolean editing);
    // The slot's page took a tap into a field and wants the keyboard: where the field sits in the slot's window, as the page laid it out
    // (hostile). The main process places the slot's row so the field stays in sight as the keyboard opens, then answers `keyboard`; a
    // field it refuses gets no answer. At most one per tap.
    void field(int slot, long generation, int left, int top, int right, int bottom);
    // The reader acted on one of the slot's page's nodes through an accessibility service (click, long click, set text, a scroll, a
    // slider's step: TalkBack, Switch Access, Voice Access), or a hardware key activated what the page focuses (Enter, Space, the D-pad's
    // centre): what a touch is for a finger, as the action never passes through the main process; `field` when it landed on one of the
    // page's fields, whose place `field` tells next, as after a tap. Hostile like the rest: the main process takes it only while an
    // accessibility service is on or the post's window has the input there, and the post shows ready, within a budget.
    void activated(int slot, long generation, boolean field);
    // A screen reader's swipe through the slot's page landed where the list hides the post (under the room's bar, past the list's end):
    // the place in the slot's window the main process brings into sight, as a list does for its own items. Hostile like the rest: taken
    // only while a screen reader explores by touch there and the post shows ready, within a budget, and only inside the row.
    void sight(int slot, long generation, int left, int top, int right, int bottom);
}
