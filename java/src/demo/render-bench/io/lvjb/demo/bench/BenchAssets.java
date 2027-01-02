package io.lvjb.demo.bench;

import io.lvjb.runtime.AssetRegistry;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

/**
 * Pure java.base procedural PNG & animated GIF89a asset generator for RenderBenchApp.
 * Produces a bank of distinct RGBA PNG sprites and multi-frame animated GIFs
 * registered into {@link AssetRegistry} ("J:...") with zero external dependencies.
 */
public final class BenchAssets {

    public static final int SPRITE_COUNT = 24;
    public static final int SPRITE_SIZE  = 64;
    public static final int GIF_COUNT    = 3;
    public static final int GIF_SIZE     = 64;
    public static final int GIF_FRAMES   = 8;
    public static final int LOTTIE_COUNT = 2;
    public static final int LOTTIE_SIZE  = 64;

    private BenchAssets() {}

    public static String spritePath(int index) {
        int i = Math.floorMod(index, SPRITE_COUNT);
        return AssetRegistry.path("bench-spr-" + i + ".png");
    }

    public static String gifPath(int index) {
        int i = Math.floorMod(index, GIF_COUNT);
        return AssetRegistry.path("bench-gif-" + i + ".gif");
    }

    public static String lottiePath(int index) {
        int i = Math.floorMod(index, LOTTIE_COUNT);
        return AssetRegistry.path("bench-lottie-" + i + ".json");
    }

    /** Register all procedural sprites, animated GIFs, and Lottie JSONs into {@code assets}. */
    public static void registerAll(AssetRegistry assets) {
        for (int i = 0; i < SPRITE_COUNT; i++) {
            assets.register("bench-spr-" + i + ".png", buildSpritePng(i, SPRITE_SIZE, SPRITE_SIZE));
        }
        for (int g = 0; g < GIF_COUNT; g++) {
            assets.register("bench-gif-" + g + ".gif", buildAnimatedGif(g, GIF_SIZE, GIF_SIZE, GIF_FRAMES));
        }
        for (int l = 0; l < LOTTIE_COUNT; l++) {
            assets.register("bench-lottie-" + l + ".json", buildLottieJson(l));
        }
    }

    /** Procedural 60-frame Bodymovin/Lottie vector animation JSON (compatible with ThorVG 0.15 & 1.1.4). */
    public static byte[] buildLottieJson(int variant) {
        String cStroke = (variant == 0) ? "[0.129,0.588,0.953,1]" : "[0.149,0.651,0.604,1]";
        String cFill   = (variant == 0) ? "[1.0,0.596,0.0,1]"     : "[0.671,0.278,0.737,1]";
        String json = String.format(Locale.US,
                "{\"v\":\"5.7.4\",\"fr\":60,\"ip\":0,\"op\":60,\"w\":128,\"h\":128,\"nm\":\"BenchLottie%d\",\"ddd\":0,\"assets\":[],"
                + "\"layers\":["
                + "{\"ddd\":0,\"ind\":1,\"ty\":4,\"nm\":\"Ring\",\"sr\":1,"
                + "\"ks\":{\"o\":{\"a\":0,\"k\":100},\"r\":{\"a\":1,\"k\":[{\"t\":0,\"s\":[0]},{\"t\":60,\"s\":[360]}]},"
                + "\"p\":{\"a\":0,\"k\":[64,64,0]},\"a\":{\"a\":0,\"k\":[0,0,0]},\"s\":{\"a\":0,\"k\":[100,100,100]}},"
                + "\"shapes\":[{\"ty\":\"gr\",\"it\":["
                + "{\"d\":1,\"ty\":\"el\",\"s\":{\"a\":0,\"k\":[92,92]},\"p\":{\"a\":0,\"k\":[0,0]}},"
                + "{\"ty\":\"st\",\"c\":{\"a\":0,\"k\":%s},\"o\":{\"a\":0,\"k\":100},\"w\":{\"a\":0,\"k\":10},\"lc\":2,\"lj\":2},"
                + "{\"ty\":\"tr\",\"p\":{\"a\":0,\"k\":[0,0]},\"a\":{\"a\":0,\"k\":[0,0]},\"s\":{\"a\":0,\"k\":[100,100]},\"r\":{\"a\":0,\"k\":0},\"o\":{\"a\":0,\"k\":100}}"
                + "]},{\"ty\":\"tm\",\"s\":{\"a\":0,\"k\":0},\"e\":{\"a\":1,\"k\":[{\"t\":0,\"s\":[15]},{\"t\":30,\"s\":[90]},{\"t\":60,\"s\":[15]}]},\"o\":{\"a\":0,\"k\":0},\"m\":1}],"
                + "\"ip\":0,\"op\":60,\"st\":0},"
                + "{\"ddd\":0,\"ind\":2,\"ty\":4,\"nm\":\"Core\",\"sr\":1,"
                + "\"ks\":{\"o\":{\"a\":0,\"k\":100},\"r\":{\"a\":1,\"k\":[{\"t\":0,\"s\":[0]},{\"t\":60,\"s\":[-360]}]},"
                + "\"p\":{\"a\":0,\"k\":[64,64,0]},\"a\":{\"a\":0,\"k\":[0,0,0]},"
                + "\"s\":{\"a\":1,\"k\":[{\"t\":0,\"s\":[75,75,100]},{\"t\":30,\"s\":[115,115,100]},{\"t\":60,\"s\":[75,75,100]}]}},"
                + "\"shapes\":[{\"ty\":\"gr\",\"it\":["
                + "{\"ty\":\"rc\",\"d\":1,\"s\":{\"a\":0,\"k\":[40,40]},\"p\":{\"a\":0,\"k\":[0,0]},\"r\":{\"a\":0,\"k\":8}},"
                + "{\"ty\":\"fl\",\"c\":{\"a\":0,\"k\":%s},\"o\":{\"a\":0,\"k\":100}},"
                + "{\"ty\":\"tr\",\"p\":{\"a\":0,\"k\":[0,0]},\"a\":{\"a\":0,\"k\":[0,0]},\"s\":{\"a\":0,\"k\":[100,100]},\"r\":{\"a\":0,\"k\":0},\"o\":{\"a\":0,\"k\":100}}"
                + "]}],\"ip\":0,\"op\":60,\"st\":0}"
                + "]}", variant, cStroke, cFill);
        return json.getBytes(StandardCharsets.UTF_8);
    }

    /* ---- Procedural 32-bit RGBA PNG encoder (pure java.base) -------------- */
    public static byte[] buildSpritePng(int variant, int w, int h) {
        int[] basePalette = {
                0x2196F3, 0x26A69A, 0xFF9800, 0xAB47BC,
                0xEF5350, 0x42A5F5, 0x66BB6A, 0xEC407A,
                0x29B6F6, 0xFFA726, 0x7E57C2, 0x26C6DA
        };
        int c0 = basePalette[variant % basePalette.length];
        int c1 = basePalette[(variant + 4) % basePalette.length];
        int r0 = (c0 >> 16) & 0xFF, g0 = (c0 >> 8) & 0xFF, b0 = c0 & 0xFF;
        int r1 = (c1 >> 16) & 0xFF, g1 = (c1 >> 8) & 0xFF, b1 = c1 & 0xFF;
        int pattern = variant % 4;

        // Raw scanlines: 1 filter byte (0=None) + w*4 RGBA bytes per row
        byte[] raw = new byte[h * (1 + w * 4)];
        float cx = (w - 1) * 0.5f, cy = (h - 1) * 0.5f;
        float maxR = Math.min(w, h) * 0.48f;

        for (int y = 0; y < h; y++) {
            int rowOff = y * (1 + w * 4);
            raw[rowOff] = 0; // filter None
            for (int x = 0; x < w; x++) {
                float dx = x - cx, dy = y - cy;
                float dist = (float) Math.sqrt(dx * dx + dy * dy);
                float t = (float) (x + y) / (w + h);

                int r = (int) (r0 + (r1 - r0) * t);
                int g = (int) (g0 + (g1 - g0) * t);
                int b = (int) (b0 + (b1 - b0) * t);
                int a = 255;

                // Soft circular / rounded-badge alpha mask
                if (dist > maxR) {
                    a = 0;
                } else if (dist > maxR - 2.0f) {
                    a = Math.max(0, Math.min(255, (int) ((maxR - dist) * 127.5f)));
                }

                if (a > 0) {
                    // Inner geometric motif per variant
                    if (pattern == 0 && Math.abs(dist - maxR * 0.62f) < 3.0f) {
                        r = 255; g = 255; b = 255;
                    } else if (pattern == 1 && (((x + y + variant * 3) / 6) & 1) == 0) {
                        r = Math.min(255, r + 45); g = Math.min(255, g + 45); b = Math.min(255, b + 45);
                    } else if (pattern == 2 && (((x / 8) ^ (y / 8)) & 1) == 0) {
                        r = (r * 3) / 4; g = (g * 3) / 4; b = (b * 3) / 4;
                    } else if (pattern == 3) {
                        double ang = Math.atan2(dy, dx) + variant * 0.4;
                        if (Math.sin(ang * 5.0) > 0.35 && dist < maxR * 0.78f) {
                            r = 245; g = 248; b = 255;
                        }
                    }
                    // Center bright dot
                    if (dist < maxR * 0.22f) {
                        r = 255; g = 255; b = 255;
                    }
                }

                int p = rowOff + 1 + x * 4;
                raw[p]     = (byte) r;
                raw[p + 1] = (byte) g;
                raw[p + 2] = (byte) b;
                raw[p + 3] = (byte) a;
            }
        }
        return encodePngRgba(w, h, raw);
    }

    private static byte[] encodePngRgba(int w, int h, byte[] rawScanlines) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(w * h);
        // PNG signature
        out.write(new byte[]{(byte) 137, 80, 78, 71, 13, 10, 26, 10}, 0, 8);

        // IHDR: width, height, bitDepth=8, colorType=6 (RGBA), comp=0, filter=0, interlace=0
        ByteBuffer ihdr = ByteBuffer.allocate(13).order(ByteOrder.BIG_ENDIAN);
        ihdr.putInt(w).putInt(h).put((byte) 8).put((byte) 6).put((byte) 0).put((byte) 0).put((byte) 0);
        writePngChunk(out, "IHDR", ihdr.array());

        // IDAT: zlib-compressed scanlines
        Deflater def = new Deflater(Deflater.BEST_SPEED);
        def.setInput(rawScanlines);
        def.finish();
        ByteArrayOutputStream zbuf = new ByteArrayOutputStream(rawScanlines.length / 2);
        byte[] tmp = new byte[4096];
        while (!def.finished()) {
            int n = def.deflate(tmp);
            if (n > 0) zbuf.write(tmp, 0, n);
        }
        def.end();
        writePngChunk(out, "IDAT", zbuf.toByteArray());

        // IEND
        writePngChunk(out, "IEND", new byte[0]);
        return out.toByteArray();
    }

    private static void writePngChunk(ByteArrayOutputStream out, String type, byte[] data) {
        ByteBuffer hdr = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN);
        hdr.putInt(data.length);
        for (int i = 0; i < 4; i++) hdr.put((byte) type.charAt(i));
        byte[] hb = hdr.array();
        out.write(hb, 0, 8);
        out.write(data, 0, data.length);
        CRC32 crc = new CRC32();
        crc.update(hb, 4, 4);
        crc.update(data, 0, data.length);
        ByteBuffer cb = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN);
        cb.putInt((int) crc.getValue());
        out.write(cb.array(), 0, 4);
    }

    /* ---- Procedural animated GIF89a encoder (pure java.base) -------------- */
    /**
     * Generates a valid multi-frame GIF89a with a 16-color global palette (4-bit)
     * and uncompressed-clear-code LZW sub-blocks so every LVGL gifdec build
     * decodes it cleanly and rapidly.
     */
    public static byte[] buildAnimatedGif(int variant, int w, int h, int frames) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(w * h * frames);
        // Header: GIF89a
        out.write(new byte[]{'G', 'I', 'F', '8', '9', 'a'}, 0, 6);
        // Logical Screen Descriptor: w, h, GCT flag (1) | colorRes (3) | sort (0) | size (3 -> 2^4 = 16 colors)
        writeU16LE(out, w);
        writeU16LE(out, h);
        out.write(0xF3); // 1_111_0_011 -> 16-entry global color table
        out.write(0);    // bg color index
        out.write(0);    // pixel aspect ratio

        // 16-color Global Color Table (48 bytes)
        int[] pal = {
                0x101822, // 0: transparent / dark bg
                0x1B2838, // 1: card base
                0x2196F3, // 2: blue
                0x26A69A, // 3: teal
                0xFF9800, // 4: orange
                0xAB47BC, // 5: purple
                0xEF5350, // 6: red
                0x66BB6A, // 7: green
                0xEC407A, // 8: pink
                0x29B6F6, // 9: sky
                0xFFEE58, // 10: yellow
                0xFFFFFF, // 11: white
                0xB0BEC5, // 12: silver
                0x5C6BC0, // 13: indigo
                0x26C6DA, // 14: cyan
                0xFFA726  // 15: amber
        };
        for (int c : pal) {
            out.write((c >> 16) & 0xFF);
            out.write((c >> 8) & 0xFF);
            out.write(c & 0xFF);
        }

        // NETSCAPE2.0 looping application extension (infinite loop = 0)
        out.write(new byte[]{
                0x21, (byte) 0xFF, 0x0B,
                'N', 'E', 'T', 'S', 'C', 'A', 'P', 'E', '2', '.', '0',
                0x03, 0x01, 0x00, 0x00, 0x00
        }, 0, 19);

        byte[] pixels = new byte[w * h];
        float cx = (w - 1) * 0.5f, cy = (h - 1) * 0.5f;
        float maxR = Math.min(w, h) * 0.45f;

        for (int f = 0; f < frames; f++) {
            double phase = (f * 2.0 * Math.PI) / frames;
            // Graphic Control Extension: disposal=2 (restore bg), delay=3 (30ms), transparent idx=0
            out.write(new byte[]{
                    0x21, (byte) 0xF9, 0x04,
                    0x09,       // disposal=2 (010_00_1) + transparent flag=1
                    0x03, 0x00, // delay = 30 ms (3 * 10ms)
                    0x00,       // transparent index = 0
                    0x00
            }, 0, 8);

            // Render frame into 4-bit palette indices
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    float dx = x - cx, dy = y - cy;
                    float dist = (float) Math.sqrt(dx * dx + dy * dy);
                    byte idx = 0;
                    if (dist <= maxR) {
                        if (variant == 0) {
                            // Rotating radar / spinner ring
                            double ang = Math.atan2(dy, dx) - phase;
                            double norm = ((ang % (2.0 * Math.PI)) + 2.0 * Math.PI) % (2.0 * Math.PI);
                            if (dist > maxR * 0.55f) {
                                int sector = (int) ((norm / (2.0 * Math.PI)) * 6.0);
                                idx = (byte) (2 + ((sector + f) % 8));
                            } else {
                                idx = (dist < maxR * 0.22f) ? (byte) 11 : (byte) 1;
                            }
                        } else if (variant == 1) {
                            // Pulsing concentric wave rings
                            float wave = (dist * 0.35f) - (float) (phase * 1.5);
                            int band = Math.floorMod((int) Math.floor(wave), 6);
                            idx = (byte) (3 + band);
                        } else {
                            // Orbiting satellite dots
                            idx = (dist > maxR - 3.0f) ? (byte) 12 : (byte) 1;
                            for (int k = 0; k < 3; k++) {
                                double a = phase + k * (2.0 * Math.PI / 3.0);
                                float ox = cx + (float) Math.cos(a) * maxR * 0.58f;
                                float oy = cy + (float) Math.sin(a) * maxR * 0.58f;
                                float dd = (x - ox) * (x - ox) + (y - oy) * (y - oy);
                                if (dd < 42.0f) idx = (byte) (4 + k * 2);
                            }
                        }
                    }
                    pixels[y * w + x] = idx;
                }
            }

            // Image Descriptor
            out.write(0x2C);
            writeU16LE(out, 0);
            writeU16LE(out, 0);
            writeU16LE(out, w);
            writeU16LE(out, h);
            out.write(0x00); // no local color table, not interlaced

            // LZW-encoded image data (minCodeSize = 4, clearCode = 16, eoiCode = 17, 5-bit fixed codes)
            writeGifLzw4Bit(out, pixels);
        }

        out.write(0x3B); // GIF trailer
        return out.toByteArray();
    }

    /**
     * Emits valid GIF LZW stream with minCodeSize=4 (clear=16, eoi=17) using
     * 5-bit codes and emitting a clear code every 14 pixels so the code table
     * never grows past 5 bits (guaranteed valid, fast, and tiny).
     */
    private static void writeGifLzw4Bit(ByteArrayOutputStream out, byte[] pixels) {
        out.write(4); // LZW minimum code size
        byte[] block = new byte[255];
        int blockLen = 0;
        int bitBuf = 0;
        int bitCnt = 0;
        int sinceClear = 0;

        // Emit initial Clear code (16)
        bitBuf |= (16 << bitCnt);
        bitCnt += 5;

        for (byte px : pixels) {
            int code = px & 0x0F;
            bitBuf |= (code << bitCnt);
            bitCnt += 5;
            sinceClear++;
            if (sinceClear == 14) {
                bitBuf |= (16 << bitCnt);
                bitCnt += 5;
                sinceClear = 0;
            }
            while (bitCnt >= 8) {
                block[blockLen++] = (byte) (bitBuf & 0xFF);
                bitBuf >>>= 8;
                bitCnt -= 8;
                if (blockLen == 255) {
                    out.write(255);
                    out.write(block, 0, 255);
                    blockLen = 0;
                }
            }
        }
        // Emit EOI code (17)
        bitBuf |= (17 << bitCnt);
        bitCnt += 5;
        while (bitCnt > 0) {
            block[blockLen++] = (byte) (bitBuf & 0xFF);
            bitBuf >>>= 8;
            bitCnt -= 8;
            if (blockLen == 255) {
                out.write(255);
                out.write(block, 0, 255);
                blockLen = 0;
            }
        }
        if (blockLen > 0) {
            out.write(blockLen);
            out.write(block, 0, blockLen);
        }
        out.write(0); // block terminator
    }

    private static void writeU16LE(ByteArrayOutputStream out, int v) {
        out.write(v & 0xFF);
        out.write((v >>> 8) & 0xFF);
    }
}
