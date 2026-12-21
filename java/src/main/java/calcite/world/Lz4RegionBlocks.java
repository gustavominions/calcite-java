package calcite.world;

// Block-writing order ported from Calx runtime/calx_lz4.c, MIT; see META-INF/LICENSE-CALX.txt.

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Anvil's lz4-java block stream, not the LZ4 frame format. */
final class Lz4RegionBlocks {
    private static final byte[] MAGIC = "LZ4Block".getBytes(StandardCharsets.US_ASCII);
    private static final int RAW = 0x10, COMPRESSED = 0x20, SEED = 0x9747b28c;
    private static final int LEVEL = 6, BLOCK = 1 << (10 + LEVEL);
    private static final int HASH_LOG = 13, MATCH = 4, LAST_LITERALS = 5, SEARCH_LIMIT = 12;
    private static final int P1 = 0x9e3779b1, P2 = 0x85ebca77, P3 = 0xc2b2ae3d, P4 = 0x27d4eb2f, P5 = 0x165667b1;
    private Lz4RegionBlocks() {}

    static byte[] writeBlocks(byte[] data) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(data.length);
        if (data.length == 0) {
            header(out, RAW, 0, 0, 0);
            return out.toByteArray();
        }
        var block = new byte[BLOCK + BLOCK / 255 + 16];
        var table = new int[1 << HASH_LOG];
        for (int pos = 0; pos < data.length; pos += BLOCK) {
            int n = Math.min(BLOCK, data.length - pos);
            int packed = compressBlock(data, pos, n, block, table);
            int hash = checksum(data, pos, n);
            if (packed >= n) {
                header(out, RAW, n, n, hash);
                out.write(data, pos, n);
            } else {
                header(out, COMPRESSED, packed, n, hash);
                out.write(block, 0, packed);
            }
        }
        header(out, RAW, 0, 0, 0);
        return out.toByteArray();
    }

    private static int compressBlock(byte[] src, int start, int n, byte[] out, int[] table) {
        int dst = 0, anchor = start, end = start + n;
        search: if (n > SEARCH_LIMIT) {
            int lastSearch = end - SEARCH_LIMIT, matchEnd = end - LAST_LITERALS;
            Arrays.fill(table, 0);
            int at = start + 1;
            for (;;) {
                int ref, attempts = 64;
                for (;;) {
                    if (at > lastSearch) break search;
                    int word = read32(src, at), key = matchKey(word);
                    ref = start + table[key];
                    table[key] = at - start;
                    if (ref < at && read32(src, ref) == word) break;
                    at += attempts++ >>> 6;
                }
                while (at > anchor && ref > start && src[at - 1] == src[ref - 1]) {
                    at--;
                    ref--;
                }
                for (;;) {
                    int match = MATCH;
                    // Both ranges reference the original input; overlap is valid in an LZ4 match.
                    int extra = matchEnd - at - MATCH;
                    if (extra > 0 && src[at + MATCH] == src[ref + MATCH]) {
                        int diff = Arrays.mismatch(src, at + MATCH, matchEnd, src, ref + MATCH, ref + MATCH + extra);
                        match += diff < 0 ? extra : diff;
                    }
                    dst = putSequence(out, dst, src, anchor, at - anchor, at - ref, match);
                    at += match;
                    anchor = at;
                    if (at > lastSearch) break search;
                    table[matchKey(read32(src, at - 2))] = at - 2 - start;
                    int word = read32(src, at), key = matchKey(word);
                    ref = start + table[key];
                    table[key] = at - start;
                    if (ref >= at || read32(src, ref) != word) break;
                }
                at++;
            }
        }
        int literals = end - anchor;
        out[dst++] = (byte) (Math.min(literals, 15) << 4);
        if (literals >= 15) dst = putLength(out, dst, literals - 15);
        System.arraycopy(src, anchor, out, dst, literals);
        return dst + literals;
    }

    private static int matchKey(int word) { return (word * 0x9e3779b1) >>> (32 - HASH_LOG); }

    private static int putSequence(byte[] out, int dst, byte[] src, int anchor, int literals, int offset, int match) {
        int code = match - MATCH;
        out[dst++] = (byte) ((Math.min(literals, 15) << 4) | Math.min(code, 15));
        if (literals >= 15) dst = putLength(out, dst, literals - 15);
        System.arraycopy(src, anchor, out, dst, literals);
        dst += literals;
        out[dst++] = (byte) offset;
        out[dst++] = (byte) (offset >>> 8);
        return code >= 15 ? putLength(out, dst, code - 15) : dst;
    }

    private static int putLength(byte[] out, int dst, int length) {
        while (length >= 255) {
            out[dst++] = (byte) 255;
            length -= 255;
        }
        out[dst++] = (byte) length;
        return dst;
    }

    private static void header(ByteArrayOutputStream out, int method, int packed, int n, int checksum) {
        out.writeBytes(MAGIC);
        out.write(method | LEVEL);
        put32(out, packed); put32(out, n); put32(out, checksum);
    }
    private static void put32(ByteArrayOutputStream out, int n) {
        out.write(n); out.write(n >>> 8); out.write(n >>> 16); out.write(n >>> 24);
    }
    static byte[] readBlocks(byte[] encoded, int limit) throws IOException {
        byte[] out = new byte[0];
        int at = 0, written = 0;
        while (true) {
            if (encoded.length - at < 21) throw new EOFException("truncated LZ4 block header");
            if (!Arrays.equals(MAGIC, 0, MAGIC.length, encoded, at, at + MAGIC.length))
                throw new IOException("invalid LZ4 block signature");
            int token = encoded[at + 8] & 255;
            int method = token & 0xf0, level = token & 15;
            int packed = read32(encoded, at + 9), size = read32(encoded, at + 13), hash = read32(encoded, at + 17);
            at += 21;
            if ((method != RAW && method != COMPRESSED) || packed < 0 || size < 0 ||
                    size > (1 << (10 + level)) ||
                    (packed == 0) != (size == 0) || (method == RAW && packed != size))
                throw new IOException("invalid LZ4 block length or method");
            if (packed > encoded.length - at) throw new EOFException("truncated LZ4 block payload");
            if (size == 0) {
                if (hash != 0) throw new IOException("invalid LZ4 terminator");
                return written == out.length ? out : Arrays.copyOf(out, written);
            }
            if (size > limit - written) throw new IOException("LZ4 stream exceeds size limit");
            int next = at + packed, needed = written + size;
            if (needed > out.length) {
                // A terminator follows normal final blocks. This is only a sizing hint;
                // the next iteration still validates its full framing and checksum.
                boolean last = encoded.length - next >= 21 && read32(encoded, next + 13) == 0;
                int capacity = last ? needed : Math.max(needed, Math.min(limit, out.length * 2));
                out = Arrays.copyOf(out, capacity);
            }
            if (method == RAW) {
                if (checksum(encoded, at, size) != hash) throw new IOException("LZ4 block checksum mismatch");
                System.arraycopy(encoded, at, out, written, size);
            } else {
                decompressBlock(encoded, at, packed, out, written, needed);
                if (checksum(out, written, size) != hash) throw new IOException("LZ4 block checksum mismatch");
            }
            written = needed;
            at = next;
        }
    }
    private static void decompressBlock(byte[] in, int at, int packed, byte[] out, int start, int endOut) throws IOException {
        int pos = start, end = at + packed;
        while (at < end) {
            int code = in[at++] & 255;
            int literal = code >>> 4;
            if (literal == 15) {
                int extension;
                do {
                    if (at == end) throw new IOException("truncated LZ4 literal length");
                    extension = in[at++] & 255;
                    literal += extension;
                    if (literal > endOut - pos) throw new IOException("LZ4 literals exceed block length");
                } while (extension == 255);
            }
            if (literal > end - at || literal > endOut - pos) throw new IOException("truncated LZ4 literals");
            System.arraycopy(in, at, out, pos, literal);
            at += literal; pos += literal;
            if (at == end && pos == endOut) return;
            if (end - at < 2) throw new IOException("truncated LZ4 offset");
            int offset = (in[at] & 255) | ((in[at + 1] & 255) << 8);
            at += 2;
            if (offset < 1 || offset > pos - start) throw new IOException("invalid LZ4 offset");
            int match = (code & 15) + 4;
            if (match == 19) {
                int extension;
                do {
                    if (at == end) throw new IOException("truncated LZ4 match length");
                    extension = in[at++] & 255;
                    match += extension;
                    if (match > endOut - pos) throw new IOException("LZ4 match exceeds block length");
                } while (extension == 255);
            }
            if (match > endOut - pos) throw new IOException("LZ4 match exceeds block length");
            // Unlike memmove, an overlapping LZ4 back-reference repeats its prefix.
            if (match <= offset) {
                System.arraycopy(out, pos - offset, out, pos, match);
            } else if (offset == 1) {
                Arrays.fill(out, pos, pos + match, out[pos - 1]);
            } else {
                int copied = offset;
                System.arraycopy(out, pos - offset, out, pos, copied);
                while (copied < match) {
                    int copy = Math.min(copied, match - copied);
                    System.arraycopy(out, pos, out, pos + copied, copy);
                    copied += copy;
                }
            }
            pos += match;
        }
        if (pos != endOut) throw new IOException("LZ4 block length mismatch");
    }
    private static int read32(byte[] b, int i) {
        return (b[i] & 255) | ((b[i + 1] & 255) << 8) | ((b[i + 2] & 255) << 16) | (b[i + 3] << 24);
    }
    private static int round(int acc, int x) { return Integer.rotateLeft(acc + x * P2, 13) * P1; }
    private static int checksum(byte[] b, int pos, int n) {
        int end = pos + n;
        int hash;
        if (n >= 16) {
            int v1 = SEED + P1 + P2, v2 = SEED + P2, v3 = SEED, v4 = SEED - P1;
            do {
                v1 = round(v1, read32(b, pos)); v2 = round(v2, read32(b, pos + 4));
                v3 = round(v3, read32(b, pos + 8)); v4 = round(v4, read32(b, pos + 12));
                pos += 16;
            } while (pos <= end - 16);
            hash = Integer.rotateLeft(v1, 1) + Integer.rotateLeft(v2, 7) + Integer.rotateLeft(v3, 12) + Integer.rotateLeft(v4, 18);
        } else hash = SEED + P5;
        hash += n;
        while (pos <= end - 4) { hash = Integer.rotateLeft(hash + read32(b, pos) * P3, 17) * P4; pos += 4; }
        while (pos < end) hash = Integer.rotateLeft(hash + (b[pos++] & 255) * P5, 11) * P1;
        hash = (hash ^ (hash >>> 15)) * P2;
        hash = (hash ^ (hash >>> 13)) * P3;
        // StreamingXXHash32.asChecksum() exposes 28 bits in the lz4-java block stream.
        return (hash ^ (hash >>> 16)) & 0x0fffffff;
    }
}
