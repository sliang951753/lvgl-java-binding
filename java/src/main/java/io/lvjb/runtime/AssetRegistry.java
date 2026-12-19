package io.lvjb.runtime;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * W4 Plan A: jar-packed assets. Java reads its OWN classpath resources
 * (getResourceAsStream) and registers name -> encoded bytes; the C side
 * owns an in-memory LVGL fs driver (letter 'J'). Nodes reference assets
 * with plain fs paths: node.set(PropId.IMG_SRC, AssetRegistry.path("logo")).
 *
 * ZERO C->Java upcalls: the bytes cross the wire once, as data. The same
 * driver serves IMG_SRC, ANIM_FRAMES, GIF_SRC, LOTTIE_SRC and (future)
 * jar-packed TTF paths.
 *
 * Registration is declarative state like FontRegistry: mutate, then
 * collectDiff() emits UPDATE ops on pseudo node 0 (ASSET_SRC BLOB).
 *
 * Wire blob v1 (LE), mirrored in lvjb_assets.c:
 * ASSET_SRC: ver u8=1 | flags u8 (bit0 remove) | pad u16 |
 *            nameLen u16 + utf8 | dataLen u32 + bytes (empty on remove)
 *
 * Names: 1..63 UTF-8 bytes, no ':' '/' or control chars (fs-path safe).
 */
public final class AssetRegistry {
    private static final int MAX_NAME_BYTES = 63;

    private final Map<String, byte[]> assets = new LinkedHashMap<>();
    private final Map<String, byte[]> dirty = new LinkedHashMap<>();
    private final List<String> removed = new ArrayList<>();

    /** Register (or replace) an asset from raw encoded bytes (PNG/GIF/JSON...). */
    public AssetRegistry register(String name, byte[] bytes) {
        checkName(name);
        if (bytes == null || bytes.length == 0) throw new IllegalArgumentException("empty asset");
        removed.remove(name);
        assets.put(name, bytes.clone());
        dirty.put(name, bytes.clone());
        return this;
    }

    /** Register from a classpath resource, e.g. "/assets/logo.png".
     * This is the jar story: the stream is read HERE, in Java, once. */
    public AssetRegistry registerResource(String name, String resourcePath) {
        try (InputStream in = AssetRegistry.class.getResourceAsStream(resourcePath)) {
            if (in == null) throw new IllegalArgumentException("resource not found: " + resourcePath);
            return register(name, readAll(in));
        } catch (IOException e) {
            throw new IllegalArgumentException("cannot read resource " + resourcePath, e);
        }
    }

    /** Register from any stream (caller keeps ownership; stream is closed). */
    public AssetRegistry register(String name, InputStream in) {
        try (InputStream s = in) {
            return register(name, readAll(s));
        } catch (IOException e) {
            throw new IllegalArgumentException("cannot read asset stream", e);
        }
    }

    /** Unregister. Open decoders keep the old bytes alive engine-side
     * (refcounted); new opens of the name fail until re-registered. */
    public AssetRegistry unregister(String name) {
        checkName(name);
        if (assets.remove(name) == null) throw new IllegalArgumentException("unknown asset " + name);
        dirty.remove(name);
        removed.add(name);
        return this;
    }

    public boolean hasPendingChanges() {
        return !dirty.isEmpty() || !removed.isEmpty();
    }

    /** LVGL fs path for a registered name ("J:logo"). */
    public static String path(String name) {
        checkName(name);
        return "J:" + name;
    }

    /** Collect pending registrations into a batch (pseudo node id 0).
     * Removals first, then registrations. Null when clean. */
    public ByteBuffer collectDiff() {
        if (!hasPendingChanges()) return null;
        BatchWriter w = new BatchWriter(64 * 1024);
        for (String name : removed)
            w.update(0, single(PropId.ASSET_SRC, blob(name, new byte[0], true)));
        removed.clear();
        for (Map.Entry<String, byte[]> e : dirty.entrySet())
            w.update(0, single(PropId.ASSET_SRC, blob(e.getKey(), e.getValue(), false)));
        dirty.clear();
        return w.finish(0);
    }

    private static Map<Integer, Object> single(int prop, byte[] b) {
        Map<Integer, Object> m = new LinkedHashMap<>();
        m.put(prop, b);
        return m;
    }

    private static byte[] blob(String name, byte[] data, boolean remove) {
        byte[] n = nameBytes(name);
        ByteBuffer b = ByteBuffer.allocate(6 + n.length + 4 + data.length)
                                 .order(ByteOrder.LITTLE_ENDIAN);
        b.put((byte) 1).put((byte) (remove ? 1 : 0)).putShort((short) 0)
         .putShort((short) n.length).put(n)
         .putInt(data.length).put(data);
        return b.array();
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int n;
        while ((n = in.read(chunk)) > 0) out.write(chunk, 0, n);
        return out.toByteArray();
    }

    private static void checkName(String name) { nameBytes(name); }

    private static byte[] nameBytes(String name) {
        if (name == null) throw new IllegalArgumentException("null name");
        byte[] b = name.getBytes(StandardCharsets.UTF_8);
        if (b.length == 0 || b.length > MAX_NAME_BYTES)
            throw new IllegalArgumentException("asset name 1.." + MAX_NAME_BYTES + " bytes: " + name);
        for (byte x : b)
            if (x == ':' || x == '/' || x < 0x20)
                throw new IllegalArgumentException("fs-unsafe char in asset name: " + name);
        return b;
    }
}