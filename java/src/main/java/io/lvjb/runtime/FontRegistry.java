package io.lvjb.runtime;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * M4d TTF fonts: Java registers NAMES + ALIASES + FILE PATHS + fallback
 * chains only. The font ENGINE is a platform decision on the C side
 * (FreeType via LVGL's font manager here); nothing engine-specific ever
 * appears in this class or on the wire.
 *
 * Registration is declarative state, not imperative calls: mutate the
 * registry, then {@link #collectDiff()} emits UPDATE ops on the pseudo
 * node id 0 (FONT_SRC/FONT_ALIAS BLOB props). Nodes reference fonts with
 * {@link #font(String, int, int, int, String...)} via PropId.FONT.
 *
 * Wire blobs v1 (LE), mirrored byte-for-byte in lvjb_fonts.c:
 *
 * FONT_SRC:   ver u8=1 | flags u8 (bit0 remove) | pad u16 |
 *             name_len u16 + utf8 | path_len u16 + utf8 (empty on remove)
 * FONT_ALIAS: ver u8=1 | flags u8 (bit0 remove) | pad u16 |
 *             alias_len u16 + utf8 | target_len u16 + utf8 (empty on remove)
 * FONT:       ver u8=1 | style u8 (bit0 ITALIC, bit1 BOLD) | kerning u8
 *             (0 normal, 1 none) | render u8 (0 bitmap; platform hint) |
 *             size u16 | chain_count u16 | (name_len u16 + utf8)...
 *
 * Names: 1..31 UTF-8 bytes, no ',' (LVGL font-manager family separator).
 * Registration order matters: sources before aliases before first tick.
 */
public final class FontRegistry {
    /** Font style bits for {@link #font}. */
    public static final int STYLE_NORMAL = 0, STYLE_ITALIC = 1, STYLE_BOLD = 2;
    /** Kerning modes. */
    public static final int KERNING_NORMAL = 0, KERNING_NONE = 1;
    /** Render mode hint (platform may ignore; bitmap is the portable v1). */
    public static final int RENDER_BITMAP = 0;

    private static final int MAX_NAME_BYTES = 31;
    private static final int MAX_CHAIN = 8;

    private static final class Src {
        final String name, path;
        Src(String name, String path) { this.name = name; this.path = path; }
    }

    private final Map<String, Src> srcs = new LinkedHashMap<>();
    private final Map<String, String> aliases = new LinkedHashMap<>();
    private final Map<String, Src> dirtySrcs = new LinkedHashMap<>();
    private final Map<String, String> dirtyAliases = new LinkedHashMap<>();
    private final java.util.List<String> removedSrcs = new java.util.ArrayList<>();
    private final java.util.List<String> removedAliases = new java.util.ArrayList<>();

    /** Register (or replace) a font resource: logical name -> TTF file path.
     * The path is resolved by the PLATFORM (absolute path recommended). */
    public FontRegistry register(String name, String path) {
        checkName(name);
        if (path == null || path.isEmpty()) throw new IllegalArgumentException("path");
        if (removedSrcs.remove(name)) { /* re-register after remove: net update */ }
        srcs.put(name, new Src(name, path));
        dirtySrcs.put(name, new Src(name, path));
        return this;
    }

    /** Unregister a resource. C refuses while fonts still reference it;
     * delete the using nodes (or re-point them) first. */
    public FontRegistry unregister(String name) {
        checkName(name);
        if (srcs.remove(name) == null) throw new IllegalArgumentException("unknown font " + name);
        dirtySrcs.remove(name);
        removedSrcs.add(name);
        return this;
    }

    /** Alias: another name for a resource (or another alias). Aliases are
     * resolved on the C side at font-creation time. */
    public FontRegistry alias(String alias, String target) {
        checkName(alias);
        checkName(target);
        if (alias.equals(target)) throw new IllegalArgumentException("self alias");
        removedAliases.remove(alias);
        aliases.put(alias, target);
        dirtyAliases.put(alias, target);
        return this;
    }

    public FontRegistry removeAlias(String alias) {
        checkName(alias);
        if (aliases.remove(alias) == null) throw new IllegalArgumentException("unknown alias " + alias);
        dirtyAliases.remove(alias);
        removedAliases.add(alias);
        return this;
    }

    public boolean hasPendingChanges() {
        return !dirtySrcs.isEmpty() || !dirtyAliases.isEmpty()
                || !removedSrcs.isEmpty() || !removedAliases.isEmpty();
    }

    /**
     * Collect pending registrations into a batch (pseudo node id 0).
     * Order: removals, then registrations, then aliases — so a same-tick
     * replace of name+alias lands in a usable order. Null when clean.
     */
    public ByteBuffer collectDiff() {
        if (!hasPendingChanges()) return null;
        BatchWriter w = new BatchWriter(16 * 1024);
        Map<Integer, Object> props = new LinkedHashMap<>();
        // NOTE: one UPDATE op carries one value per prop id; multiple
        // registrations of the same prop need separate UPDATE ops.
        for (String name : removedSrcs) w.update(0, single(PropId.FONT_SRC, srcBlob(name, "", true)));
        removedSrcs.clear();
        for (Src s : dirtySrcs.values()) w.update(0, single(PropId.FONT_SRC, srcBlob(s.name, s.path, false)));
        dirtySrcs.clear();
        for (String a : removedAliases) w.update(0, single(PropId.FONT_ALIAS, aliasBlob(a, "", true)));
        removedAliases.clear();
        for (Map.Entry<String, String> e : dirtyAliases.entrySet())
            w.update(0, single(PropId.FONT_ALIAS, aliasBlob(e.getKey(), e.getValue(), false)));
        dirtyAliases.clear();
        return w.finish(0); // font-config batches carry no tree seq
    }

    private static Map<Integer, Object> single(int prop, byte[] blob) {
        Map<Integer, Object> m = new LinkedHashMap<>();
        m.put(prop, blob);
        return m;
    }

    /**
     * FONT prop blob: ordered fallback chain. First name that has the
     * glyph wins; LVGL additionally appends its built-in default font.
     * size: pixel size (>0). style: STYLE_* bits. kerning: KERNING_*.
     */
    public static byte[] font(String primary, int size, int style, int kerning, String... fallbacks) {
        if (size <= 0 || size > 0xFFFF) throw new IllegalArgumentException("size " + size);
        if ((style & ~3) != 0) throw new IllegalArgumentException("style " + style);
        if (kerning != 0 && kerning != 1) throw new IllegalArgumentException("kerning " + kerning);
        int count = 1 + (fallbacks == null ? 0 : fallbacks.length);
        if (count > MAX_CHAIN) throw new IllegalArgumentException("chain > " + MAX_CHAIN);
        String[] chain = new String[count];
        chain[0] = primary;
        for (int i = 1; i < count; i++) chain[i] = fallbacks[i - 1];
        int bytes = 8;
        byte[][] names = new byte[count][];
        for (int i = 0; i < count; i++) {
            names[i] = nameBytes(chain[i]);
            bytes += 2 + names[i].length;
        }
        ByteBuffer b = ByteBuffer.allocate(bytes).order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte) 1).put((byte) style).put((byte) kerning).put((byte) RENDER_BITMAP)
         .putShort((short) size).putShort((short) count);
        for (byte[] n : names) b.putShort((short) n.length).put(n);
        return b.array();
    }

    /** Convenience: normal style, normal kerning. */
    public static byte[] font(String primary, int size, String... fallbacks) {
        return font(primary, size, STYLE_NORMAL, KERNING_NORMAL, fallbacks);
    }

    private static byte[] srcBlob(String name, String path, boolean remove) {
        byte[] n = nameBytes(name);
        byte[] p = remove ? new byte[0] : path.getBytes(StandardCharsets.UTF_8);
        ByteBuffer b = ByteBuffer.allocate(4 + 2 + n.length + 2 + p.length)
                .order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte) 1).put((byte) (remove ? 1 : 0)).putShort((short) 0)
         .putShort((short) n.length).put(n)
         .putShort((short) p.length).put(p);
        return b.array();
    }

    private static byte[] aliasBlob(String alias, String target, boolean remove) {
        byte[] a = nameBytes(alias);
        byte[] t = remove ? new byte[0] : nameBytes(target);
        ByteBuffer b = ByteBuffer.allocate(4 + 2 + a.length + 2 + t.length)
                .order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte) 1).put((byte) (remove ? 1 : 0)).putShort((short) 0)
         .putShort((short) a.length).put(a)
         .putShort((short) t.length).put(t);
        return b.array();
    }

    private static void checkName(String name) {
        nameBytes(name); // validation only
    }

    private static byte[] nameBytes(String name) {
        if (name == null) throw new IllegalArgumentException("null name");
        byte[] b = name.getBytes(StandardCharsets.UTF_8);
        if (b.length == 0 || b.length > MAX_NAME_BYTES)
            throw new IllegalArgumentException("font name 1.." + MAX_NAME_BYTES + " bytes: " + name);
        for (byte x : b) if (x == ',') throw new IllegalArgumentException("',' in font name: " + name);
        return b;
    }
}