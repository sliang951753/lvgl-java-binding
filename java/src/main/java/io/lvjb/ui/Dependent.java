package io.lvjb.ui;

/** Something invalidated by a state change (Host scope or derived cell). */
interface Dependent {
    void invalidate();
}