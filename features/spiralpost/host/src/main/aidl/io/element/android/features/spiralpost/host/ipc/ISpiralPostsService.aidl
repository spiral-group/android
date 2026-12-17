// Copyright 2026 the Spiral authors.
// SPDX-License-Identifier: AGPL-3.0-or-later
package io.element.android.features.spiralpost.host.ipc;

import io.element.android.features.spiralpost.host.ipc.ISpiralPostsClient;
import io.element.android.features.spiralpost.host.ipc.SpiralPostHover;
import io.element.android.features.spiralpost.host.ipc.SpiralPostMount;
import io.element.android.features.spiralpost.host.ipc.SpiralPostOpen;
import io.element.android.features.spiralpost.host.ipc.SpiralPostText;
import io.element.android.features.spiralpost.host.ipc.SpiralPostTouch;

// The main process -> :posts. A slot is one live post's window and WebView; a generation is one mount in it, issued by the main
// process. Oneway calls on one binder arrive in the order they were made.
oneway interface ISpiralPostsService {
    // The shell's policy comes with the hello, written by the SDK in the main process: `:posts` loads no SDK, and serves no shell without it.
    void hello(ISpiralPostsClient client, String shellPolicy);
    // Opens the slot's window, or moves it to another row of the same window: either way a fresh surface package comes back.
    void open(int slot, in SpiralPostOpen open);
    void resize(int slot, int width, int height);
    void setVisible(int slot, boolean visible);
    // The slot's pixel rows from top to bottom (exclusive) show where it is; a screen reader keeps to them
    void shown(int slot, int top, int bottom);
    void mount(int slot, long generation, in SpiralPostMount mount);
    void reply(int slot, long generation, String requestId, in SpiralPostText payload);
    void push(int slot, long generation, in SpiralPostText message);
    void unmount(int slot, long generation);
    // A kept app is back in a row (W9 § 4.5.1, § 8.9): answer `revealed` once its page has laid out at the row's size and drawn.
    void reveal(int slot, long generation, long reveal, int width, int height);
    // A touch on the slot's row or viewer, for the mount of that generation (AD68 (1)): its window sits below the app's and gets no input
    // of its own, so the main process forwards every touch it owns, an ACTION_CANCEL included when the list takes the gesture.
    void touch(int slot, long generation, in SpiralPostTouch touch);
    // A screen reader's finger exploring the slot's row or viewer (TalkBack's touch exploration), for the mount of that generation: the
    // main process forwards it as it forwards touches, so the page's own nodes are found under the finger. A hover is never a touch.
    void hover(int slot, long generation, in SpiralPostHover hover);
    // The person pressed BACK while the slot's page held the keyboard: the keyboard goes and the page's field lets go of focus.
    void blur(int slot, long generation);
    // The answer to the slot's `field`: its row is placed, so the keyboard may open for the page's field, if the page still holds it.
    void keyboard(int slot, long generation);
    void close(int slot);
}
