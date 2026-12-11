package com.asoft.ios;

import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * A zip (an .ipa) read where it lies inside a bigger file: the inbox disk keeps each .ipa at an offset, and java.util.zip's
 * ZipFile only opens a whole file. Stored and deflated entries, zip64; what the guest's asoft-ipa reads the same way. No
 * Android classes: the JVM tests run it.
 */
final class IpaZip {
    static final class Bad extends IOException {
        Bad(String why) {
            super(why);
        }
    }

    static final class Entry {
        final String name;
        final int method;
        final long csize, usize, local;
        final int crc;
        /** The Unix mode from the external attributes (0 when the zip was made elsewhere). */
        final int mode;

        Entry(String name, int method, long csize, long usize, long local, int crc, int mode) {
            this.name = name;
            this.method = method;
            this.csize = csize;
            this.usize = usize;
            this.local = local;
            this.crc = crc;
            this.mode = mode;
        }

        boolean isDir() {
            return name.endsWith("/") || (mode & 0170000) == 0040000;
        }

        boolean isLink() {
            return (mode & 0170000) == 0120000;
        }
    }

    private final RandomAccessFile f;
    private final long base, size;
    final List<Entry> entries;

    /** The zip at [@base, @base + @size) of @f (left open: the caller owns it). */
    IpaZip(RandomAccessFile f, long base, long size) throws IOException {
        this.f = f;
        this.base = base;
        this.size = size;
        this.entries = Collections.unmodifiableList(read());
    }

    private byte[] at(long off, int n) throws IOException {
        if (off < 0 || off + n > size) {
            throw new Bad("the .ipa is damaged: a read past its end");
        }
        byte[] b = new byte[n];
        f.seek(base + off);
        f.readFully(b);
        return b;
    }

    private static int le16(byte[] b, int o) {
        return (b[o] & 0xff) | (b[o + 1] & 0xff) << 8;
    }

    private static long le32(byte[] b, int o) {
        return (b[o] & 0xffL) | (b[o + 1] & 0xffL) << 8 | (b[o + 2] & 0xffL) << 16 | (b[o + 3] & 0xffL) << 24;
    }

    private static long le64(byte[] b, int o) {
        return le32(b, o) | le32(b, o + 4) << 32;
    }

    private List<Entry> read() throws IOException {
        if (size < 22) {
            throw new Bad("this file is not a zip (" + size + " bytes)");
        }
        int tail = (int) Math.min(size, 65557);
        byte[] t = at(size - tail, tail);
        int eocd = -1;
        for (int i = tail - 22; i >= 0; i--) {
            if (le32(t, i) == 0x06054b50L) {
                eocd = i;
                break;
            }
        }
        if (eocd < 0) {
            throw new Bad("this file is not a zip (no end of central directory)");
        }
        long count = le16(t, eocd + 10), cdsize = le32(t, eocd + 12), cdoff = le32(t, eocd + 16);
        if ((count == 0xffff || cdsize == 0xffffffffL || cdoff == 0xffffffffL) && eocd >= 20 && le32(t, eocd - 20) == 0x07064b50L) {
            long z64 = le64(t, eocd - 20 + 8);
            byte[] r = at(z64, 56);
            if (le32(r, 0) != 0x06064b50L) {
                throw new Bad("the .ipa is damaged: its zip64 end record is missing");
            }
            count = le64(r, 32);
            cdsize = le64(r, 40);
            cdoff = le64(r, 48);
        }
        if (cdoff + cdsize > size || cdsize > (256 << 20) || count > 1_000_000) {
            throw new Bad("the .ipa is damaged: its central directory lies outside it");
        }
        byte[] cd = at(cdoff, (int) cdsize);
        List<Entry> out = new ArrayList<>();
        int o = 0;
        for (long i = 0; i < count; i++) {
            if (o + 46 > cd.length || le32(cd, o) != 0x02014b50L) {
                throw new Bad("the .ipa is damaged: a central directory entry is broken");
            }
            int made = le16(cd, o + 4), method = le16(cd, o + 10), nlen = le16(cd, o + 28), xlen = le16(cd, o + 30),
                    clen = le16(cd, o + 32);
            int crc = (int) le32(cd, o + 16);
            long attr = le32(cd, o + 38);
            long csize = le32(cd, o + 20), usize = le32(cd, o + 24), local = le32(cd, o + 42);
            if (o + 46 + nlen + xlen + clen > cd.length) {
                throw new Bad("the .ipa is damaged: a central directory entry is cut short");
            }
            for (int x = o + 46 + nlen; x + 4 <= o + 46 + nlen + xlen; ) {
                int id = le16(cd, x), len = le16(cd, x + 2);
                if (id == 1) {
                    int q = x + 4;
                    if (usize == 0xffffffffL && q + 8 <= x + 4 + len) { usize = le64(cd, q); q += 8; }
                    if (csize == 0xffffffffL && q + 8 <= x + 4 + len) { csize = le64(cd, q); q += 8; }
                    if (local == 0xffffffffL && q + 8 <= x + 4 + len) { local = le64(cd, q); }
                }
                x += 4 + len;
            }
            String name = new String(cd, o + 46, nlen, StandardCharsets.UTF_8);
            int mode = (made >> 8) == 3 ? (int) (attr >>> 16) : 0;
            out.add(new Entry(name, method, csize, usize, local, crc, mode));
            o += 46 + nlen + xlen + clen;
        }
        return out;
    }

    /** The entry by its exact name, or null. */
    Entry find(String name) {
        for (Entry e : entries) {
            if (e.name.equals(name)) {
                return e;
            }
        }
        return null;
    }

    /** The bytes of @e (small entries: an Info.plist, a link's target). */
    byte[] read(Entry e) throws IOException {
        if (e.usize > (64 << 20)) {
            throw new Bad(e.name + " is too big to read whole (" + e.usize + " bytes)");
        }
        byte[] out = new byte[(int) e.usize];
        try (InputStream in = open(e)) {
            int got = 0;
            while (got < out.length) {
                int n = in.read(out, got, out.length - got);
                if (n < 0) {
                    break;
                }
                got += n;
            }
            if (got != out.length) {
                throw new Bad("the .ipa is damaged: " + e.name + " is shorter than the zip says");
            }
        }
        return out;
    }

    /**
     * The content of @e as a stream; its last read checks the size and the CRC (an IOException when they are not the zip's).
     * The stream reads @f: one at a time.
     */
    InputStream open(Entry e) throws IOException {
        byte[] lh = at(e.local, 30);
        if (le32(lh, 0) != 0x04034b50L) {
            throw new Bad("the .ipa is damaged: the local header of " + e.name + " is missing");
        }
        long data = e.local + 30 + le16(lh, 26) + le16(lh, 28);
        if (data + e.csize > size) {
            throw new Bad("the .ipa is damaged: " + e.name + " runs past its end");
        }
        if (e.method != 0 && e.method != 8) {
            throw new Bad(e.name + " uses compression method " + e.method + ", which is not supported");
        }
        return new EntryStream(e, data);
    }

    private final class EntryStream extends InputStream {
        private final Entry e;
        private long at, left, produced;
        private final Inflater inf;
        private final byte[] in = new byte[1 << 16];
        private final CRC32 crc = new CRC32();
        private boolean done;

        EntryStream(Entry e, long data) {
            this.e = e;
            this.at = data;
            this.left = e.csize;
            this.inf = e.method == 8 ? new Inflater(true) : null;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
        }

        private int fill() throws IOException {
            int n = (int) Math.min(left, in.length);
            if (n > 0) {
                f.seek(base + at);
                f.readFully(in, 0, n);
                at += n;
                left -= n;
            }
            return n;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (done) {
                return -1;
            }
            if (len == 0) {
                return 0;
            }
            int n;
            if (inf == null) {
                if (left == 0) {
                    return finish();
                }
                n = (int) Math.min(len, left);
                f.seek(base + at);
                f.readFully(b, off, n);
                at += n;
                left -= n;
            } else {
                try {
                    while ((n = inf.inflate(b, off, len)) == 0) {
                        if (inf.finished() || inf.needsDictionary()) {
                            return finish();
                        }
                        if (inf.needsInput()) {
                            int got = fill();
                            if (got == 0) {
                                // a raw deflate stream may want one more (dummy) byte before it says it is finished
                                inf.setInput(new byte[1], 0, 1);
                                if ((n = inf.inflate(b, off, len)) == 0) {
                                    return finish();
                                }
                                break;
                            }
                            inf.setInput(in, 0, got);
                        }
                    }
                } catch (DataFormatException x) {
                    throw new Bad("the .ipa is damaged: " + e.name + " does not inflate (" + x.getMessage() + ")");
                }
            }
            crc.update(b, off, n);
            produced += n;
            if (produced > e.usize) {
                throw new Bad("the .ipa is damaged: " + e.name + " is longer than the zip says");
            }
            return n;
        }

        private int finish() throws IOException {
            done = true;
            if (produced != e.usize || (int) crc.getValue() != e.crc) {
                throw new Bad(String.format(java.util.Locale.ROOT, "the .ipa is damaged: %s is %d bytes, CRC %08x; the zip says %d, %08x",
                        e.name, produced, (int) crc.getValue(), e.usize, e.crc));
            }
            return -1;
        }

        @Override
        public void close() {
            if (inf != null) {
                inf.end();
            }
        }
    }
}
