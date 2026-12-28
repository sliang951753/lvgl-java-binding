# LVJB UI Architecture Guideline (UDF: MVVM + MVI)

This document defines the official application architecture standard for building
`io.lvjb.ui` applications — aligned with **Jetpack Compose (UDF / MVI + ViewModel)**
and **SwiftUI (Observable Store / The Composable Architecture)**.

---

## 1. Core Principle: Unidirectional Data Flow (UDF)

Every screen and application follows one strict loop:

```text
   ┌──────────────────────────────────────────────────────────┐
   │                                                          ▼
[ View (Pure El Builder) ] ── Intent / Action ──▶ [ ViewModel / Store ]
   ▲                                                          │
   │                                                    Pure Reducer +
   └──────────── Read-Only State / UiState ───────────── Side Effects (Repo)
```

- **State flows DOWN** (read-only) from the `ViewModel` / `Store` into pure `El` view functions.
- **Events / Intents flow UP** from `El` click/value handlers to the `ViewModel` / `Store`.
- **Views NEVER mutate application state directly.**

---

## 2. MVVM vs. MVI — When to Use Each in `lvjb`

| Dimension | MVVM (`ViewModel` + command methods) | MVI (`Store` + typed `Intent` + pure reducer) |
|---|---|---|
| **Best for** | Simple settings forms, small tools (1–3 screens) | Complex multi-screen apps, HMI consoles, Explorer, Settings with cross-cutting invariants (dirty tracking, modals, undo, keyboard focus) |
| **State shape** | Multiple fine-grained `ReadState<T>` cells (optimal for `El.scope` recomposition) | Single immutable `UiState` (or slice `ReadState<T>` projections derived from it) |
| **Event dispatch** | `vm.toggleWifi()`, `vm.save()` | `store.dispatch(new Intent.ToggleWifi())` |
| **Testability** | Unit test ViewModel methods directly | Unit test pure `reduce(state, intent)` + effect assertions with zero UI |

**Recommended `lvjb` Default: Hybrid UDF (MVI Intents + Fine-Grained `ReadState<T>` Projections)**
- Use **typed `Intent`s** (or a sealed-style interface hierarchy in Java 11) routed through a single `dispatch(Intent)` entry point so cross-cutting rules (dirty-flag tracking, closing keyboard on navigation, audit logging) live in **one** place.
- Expose **read-only** state (`ReadState<T>` / immutable snapshots) so `El.scope(...)` still achieves O(1) subtree recomposition without re-rendering unrelated panes.

---

## 3. The 6 Architecture Rules

### Rule 1 — Never Expose Mutable `State<T>` to Views
- **Forbidden**: `public final State<Boolean> darkMode = State.of(false);` mutated via `state.darkMode.set(true)` inside `*Page.java`.
- **Required**: Keep `State<T>` `private` inside the `ViewModel`/`Store` and expose read-only getters (`ReadState<T>` or `boolean isDarkMode()`).
- **Why**: Guarantees invariants (e.g., incrementing `dirtyCount`, closing open overlays, validating IP ranges) can never be bypassed by a View.

### Rule 2 — Pure, Stateless View Functions
- A View function has the signature:
  ```java
  static El render(UiState state, Consumer<Intent> dispatch, LayoutMetrics m, Theme t)
  ```
- Views compute layout and styling **only** from their parameters.
- No `java.nio.file`, no sockets, no timers, and no direct `State.set(...)` inside View classes.

### Rule 3 — Separate Ephemeral UI State from Application State
- **Ephemeral local UI state** (e.g., whether an accordion card is expanded, local hover/scroll): use `Remember.remember(() -> State.of(false))` inside `El.scope(...)` — equivalent to Compose `remember { mutableStateOf(...) }` or SwiftUI `@State`.
- **Application / Screen state** (navigation route, form data, dirty flag, active modal, domain entities): lives in the `ViewModel` / `Store`.

### Rule 4 — Immutable Domain Models (No Manual `*Version` Bump Counters)
- **Forbidden**: Mutating `net.ip = v` in place or calling `list.add(...)` followed by `version.set(version.peek() + 1)`.
- **Required**: Immutable value objects with `withX(...)` copy methods and unmodifiable lists (`Collections.unmodifiableList(new ArrayList<>(...))`). Setting the new immutable snapshot on `State<T>` automatically triggers reactive recomposition.

### Rule 5 — Isolate Side Effects Behind Repository / Effect Interfaces
- File I/O (`FileOps`), hardware self-tests, PLC polling, and system clock access must live behind small interfaces injected into the `ViewModel` / `Store`.
- This allows running **100% of business logic tests in pure JUnit 5** (`gradle :lvjb-core:test`) without starting LVGL or loading `liblvjb_native`.

### Rule 6 — Centralized Cross-Cutting Policies in `dispatch(Intent)`
- Navigation intents automatically dismiss open keyboards/transient popups.
- Configuration-mutation intents automatically mark `dirtyCount++`.
- `Save` intent atomically persists, resets `dirtyCount = 0`, and emits a `Success` / `Failed` feedback state.

---

## 4. Reference Java 11 Template (MVI Store + Pure View)

```java
// 1. Immutable State
public final class NetworkUiState {
    public final int activeTab;
    public final List<NetConfig> interfaces; // unmodifiable
    public final int dirtyCount;
    // constructor + withX(...) helpers
}

// 2. Typed Intents (Java 11 interface hierarchy)
public interface ConfigIntent {
    final class SelectNetTab implements ConfigIntent {
        public final int index;
        public SelectNetTab(int index) { this.index = index; }
    }
    final class UpdateIp implements ConfigIntent {
        public final String ip;
        public UpdateIp(String ip) { this.ip = ip; }
    }
    final class Save implements ConfigIntent {}
}

// 3. Store / ViewModel (owns private State<T>, exposes ReadState<T> + dispatch)
public final class ConfigStore {
    private final State<NetworkUiState> uiState;
    public ReadState<NetworkUiState> state() { return uiState; }

    public void dispatch(ConfigIntent intent) {
        NetworkUiState cur = uiState.peek();
        if (intent instanceof ConfigIntent.SelectNetTab) {
            uiState.set(cur.withActiveTab(((ConfigIntent.SelectNetTab) intent).index));
        } else if (intent instanceof ConfigIntent.UpdateIp) {
            uiState.set(cur.withActiveIp(((ConfigIntent.UpdateIp) intent).ip).incrementDirty());
        } else if (intent instanceof ConfigIntent.Save) {
            repo.save(cur.interfaces);
            uiState.set(cur.clearDirty());
        }
    }
}

// 4. Pure View (zero direct mutations)
public static El render(NetworkUiState s, Consumer<ConfigIntent> dispatch, Theme t) {
    return El.column(12).children(
        tabBar(s.activeTab, idx -> dispatch.accept(new ConfigIntent.SelectNetTab(idx)), t),
        button("Save", () -> dispatch.accept(new ConfigIntent.Save()), t)
    );
}
```

---

## 5. Code Review Checklist (Anti-Pattern Gate)

Before merging any new screen or demo:
- [ ] Zero `state.<field>.set(...)` calls in `*Page.java`, `*Screen.java`, `*Views.java`, or `*Dialogs.java`.
- [ ] Zero `*Version` / `bump*()` manual invalidation counters.
- [ ] Zero `java.nio.file` or I/O calls inside View builders.
- [ ] Every user interaction dispatches a named `Intent` or `ViewModel` command.
- [ ] Core state transitions and invariants have pure JUnit 5 unit tests (no native library required).
