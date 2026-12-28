package io.lvjb.ui;

import java.util.Objects;

/**
 * Top-level application layout shell — the Jetpack Compose {@code Scaffold}
 * analog. Composes optional {@code topBar}, {@code sideBar}, main {@code body},
 * {@code bottomBar}, floating {@code snackbar}, and modal {@code dialog} layers
 * into a single full-size root stack without boilerplate.
 *
 * <pre>{@code
 * return Scaffold.builder()
 *     .topBar(headerBar(state, dispatch))
 *     .sideBar(navRail(state, dispatch))
 *     .body(contentArea(state, dispatch))
 *     .bottomBar(statusBar(state))
 *     .snackbar(SnackbarHost.banner(state.toast))
 *     .dialog(DialogHost.show(state.showModal, onDismiss, () -> ...))
 *     .build();
 * }</pre>
 */
public final class Scaffold {

    private Scaffold() {}

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private String key;
        private Integer backgroundArgb;
        private El topBar;
        private El sideBar;
        private El body;
        private El bottomBar;
        private El snackbar;
        private El dialog;

        public Builder key(String key) {
            this.key = Objects.requireNonNull(key, "key");
            return this;
        }

        public Builder background(int argb) {
            this.backgroundArgb = argb;
            return this;
        }

        public Builder topBar(El topBar) {
            this.topBar = topBar;
            return this;
        }

        public Builder sideBar(El sideBar) {
            this.sideBar = sideBar;
            return this;
        }

        public Builder body(El body) {
            this.body = body;
            return this;
        }

        public Builder bottomBar(El bottomBar) {
            this.bottomBar = bottomBar;
            return this;
        }

        public Builder snackbar(El snackbar) {
            this.snackbar = snackbar;
            return this;
        }

        public Builder dialog(El dialog) {
            this.dialog = dialog;
            return this;
        }

        public El build() {
            int bg = backgroundArgb != null ? backgroundArgb : ThemeScope.current().bg;

            El bodySlot = El.box()
                    .fillMaxHeight()
                    .flexGrow(1)
                    .padAll(0)
                    .radius(0)
                    .borderWidth(0)
                    .bgColor(0x00000000)
                    .scrollable(false)
                    .scrollbarMode(0)
                    .children(body);

            El middle;
            if (sideBar != null) {
                El sb = sideBar;
                El bs = bodySlot;
                if (sb.key != null) bs = bs.key("__scaf_body");
                middle = El.row(0)
                        .fillMaxWidth()
                        .flexGrow(1)
                        .padAll(0)
                        .radius(0)
                        .borderWidth(0)
                        .bgColor(0x00000000)
                        .scrollable(false)
                        .scrollbarMode(0)
                        .children(sb, bs);
            } else {
                middle = El.box()
                        .fillMaxWidth()
                        .flexGrow(1)
                        .padAll(0)
                        .radius(0)
                        .borderWidth(0)
                        .bgColor(0x00000000)
                        .scrollable(false)
                        .scrollbarMode(0)
                        .children(body);
            }

            El tb = topBar;
            El bb = bottomBar;
            if ((tb != null && tb.key != null) || (bb != null && bb.key != null)) {
                if (tb != null && tb.key == null) tb = tb.key("__scaf_top");
                middle = middle.key("__scaf_mid");
                if (bb != null && bb.key == null) bb = bb.key("__scaf_bot");
            }

            El chrome = El.column(0)
                    .fillMaxSize()
                    .padAll(0)
                    .radius(0)
                    .borderWidth(0)
                    .bgColor(0x00000000)
                    .scrollable(false)
                    .scrollbarMode(0)
                    .children(tb, middle, bb);

            El sn = snackbar;
            El dl = dialog;
            if ((sn != null && sn.key != null) || (dl != null && dl.key != null)) {
                chrome = chrome.key("__scaf_chrome");
                if (sn != null && sn.key == null) sn = sn.key("__scaf_snack");
                if (dl != null && dl.key == null) dl = dl.key("__scaf_dlg");
            }

            El root = El.stack()
                    .fillMaxSize()
                    .padAll(0)
                    .radius(0)
                    .borderWidth(0)
                    .bgColor(bg)
                    .scrollable(false)
                    .scrollbarMode(0)
                    .children(chrome, sn, dl);

            return key != null ? root.key(key) : root;
        }
    }
}
