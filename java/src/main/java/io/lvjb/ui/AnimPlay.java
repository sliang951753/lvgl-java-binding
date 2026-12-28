package io.lvjb.ui;

import io.lvjb.runtime.Transition;

/**
 * Type-safe playback state for {@link AnimTimeline} (replaces raw {@code int} constants).
 */
public enum AnimPlay {
    STOPPED(Transition.STOPPED),
    PLAYING(Transition.PLAYING),
    PAUSED(Transition.PAUSED);

    final int wireValue;

    AnimPlay(int wireValue) {
        this.wireValue = wireValue;
    }
}
