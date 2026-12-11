package com.asoft.ios;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Property lists as an .ipa holds them: an Info.plist (binary "bplist00" or XML) and a code signature's entitlements (XML).
 * Values come back as Map (String keys, in file order), List, String, Long, Double, Boolean, byte[] (data) and Double for a
 * date (seconds since 2001). Only what reading an app needs: no UIDs (keyed archives), no writing of binary lists. The XML
 * writer and the DER encoder are for entitlements (booleans, strings, integers, arrays and dictionaries of those), which a
 * code signature carries in both forms. No Android classes: the JVM tests run it.
 */
final class Plist {
    private Plist() {}

    static final class Bad extends IOException {
        Bad(String why) {
            super(why);
        }
    }

    /** A binary or XML property list. */
    static Object parse(byte[] b) throws Bad {
        if (b.length >= 8 && new String(b, 0, 8, StandardCharsets.ISO_8859_1).equals("bplist00")) {
            return new Binary(b).root();
        }
        return new Xml(new String(b, StandardCharsets.UTF_8)).root();
    }

    /** @o's string value of @key, or "" (the key absent or not a string). */
    static String str(Object o, String key) {
        Object v = o instanceof Map ? ((Map<?, ?>) o).get(key) : null;
        return v instanceof String ? (String) v : "";
    }

    // ---- binary (bplist00) ----

    private static final class Binary {
        private final byte[] b;
        private final int offSize, refSize;
        private final long count, top, table;
        private int depth;

        Binary(byte[] b) throws Bad {
            this.b = b;
            if (b.length < 40) {
                throw new Bad("a binary property list shorter than its trailer");
            }
            int t = b.length - 32;
            offSize = b[t + 6] & 0xff;
            refSize = b[t + 7] & 0xff;
            count = be(t + 8, 8);
            top = be(t + 16, 8);
            table = be(t + 24, 8);
            if (offSize < 1 || offSize > 8 || refSize < 1 || refSize > 8 || count < 1 || top >= count
                    || table < 8 || table + count * offSize > t) {
                throw new Bad("a binary property list whose trailer does not fit it");
            }
        }

        Object root() throws Bad {
            return object(top);
        }

        private long be(long at, int n) throws Bad {
            if (at < 0 || at + n > b.length) {
                throw new Bad("a binary property list read past its end");
            }
            long v = 0;
            for (int i = 0; i < n; i++) {
                v = v << 8 | (b[(int) at + i] & 0xff);
            }
            return v;
        }

        private long offset(long ref) throws Bad {
            if (ref < 0 || ref >= count) {
                throw new Bad("a binary property list refers to object " + ref + " of " + count);
            }
            return be(table + ref * offSize, offSize);
        }

        /** The length that follows marker @low at @at: {length, where the content starts}. */
        private long[] length(long at, int low) throws Bad {
            if (low != 15) {
                return new long[] {low, at + 1};
            }
            int m = (int) be(at + 1, 1);
            if ((m & 0xf0) != 0x10) {
                throw new Bad("a binary property list length that is not an integer");
            }
            int n = 1 << (m & 0xf);
            return new long[] {be(at + 2, n), at + 2 + n};
        }

        private Object object(long ref) throws Bad {
            if (++depth > 64) {
                throw new Bad("a binary property list nested deeper than 64");
            }
            try {
                long at = offset(ref);
                int m = (int) be(at, 1);
                int hi = m >> 4, low = m & 0xf;
                switch (hi) {
                    case 0x0:
                        return low == 8 ? Boolean.FALSE : low == 9 ? Boolean.TRUE : null;
                    case 0x1: {
                        int n = 1 << low;
                        return n == 16 ? be(at + 9, 8) : be(at + 1, n);
                    }
                    case 0x2:
                        return low == 2 ? (double) Float.intBitsToFloat((int) be(at + 1, 4)) : Double.longBitsToDouble(be(at + 1, 8));
                    case 0x3:
                        return Double.longBitsToDouble(be(at + 1, 8));
                    case 0x4: {
                        long[] l = length(at, low);
                        return slice(l[1], l[0]);
                    }
                    case 0x5: {
                        long[] l = length(at, low);
                        return new String(slice(l[1], l[0]), StandardCharsets.US_ASCII);
                    }
                    case 0x6: {
                        long[] l = length(at, low);
                        return new String(slice(l[1], l[0] * 2), StandardCharsets.UTF_16BE);
                    }
                    case 0xa: {
                        long[] l = length(at, low);
                        List<Object> out = new ArrayList<>();
                        for (long i = 0; i < l[0]; i++) {
                            out.add(object(be(l[1] + i * refSize, refSize)));
                        }
                        return out;
                    }
                    case 0xd: {
                        long[] l = length(at, low);
                        Map<String, Object> out = new LinkedHashMap<>();
                        for (long i = 0; i < l[0]; i++) {
                            Object k = object(be(l[1] + i * refSize, refSize));
                            Object v = object(be(l[1] + (l[0] + i) * refSize, refSize));
                            out.put(String.valueOf(k), v);
                        }
                        return out;
                    }
                    default:
                        return null;        // UID, set: not in an Info.plist
                }
            } finally {
                depth--;
            }
        }

        private byte[] slice(long at, long n) throws Bad {
            if (n < 0 || at + n > b.length) {
                throw new Bad("a binary property list object runs past its end");
            }
            byte[] out = new byte[(int) n];
            System.arraycopy(b, (int) at, out, 0, (int) n);
            return out;
        }
    }

    // ---- XML ----

    private static final class Xml {
        private final String s;
        private int at;

        Xml(String s) {
            this.s = s;
        }

        Object root() throws Bad {
            String t;
            while ((t = tag()) != null) {
                if (t.equals("plist") || t.startsWith("plist ")) {
                    Object v = value(tag());
                    return v;
                }
            }
            throw new Bad("no <plist> in the property list");
        }

        /** The next element's tag text ("dict", "/dict", "true/"), skipping <?..?>, <!..> and comments; null at the end. */
        private String tag() throws Bad {
            while (true) {
                int lt = s.indexOf('<', at);
                if (lt < 0) {
                    return null;
                }
                if (s.startsWith("<!--", lt)) {
                    int e = s.indexOf("-->", lt);
                    if (e < 0) {
                        throw new Bad("an XML comment that does not end");
                    }
                    at = e + 3;
                    continue;
                }
                int gt = s.indexOf('>', lt);
                if (gt < 0) {
                    throw new Bad("an XML tag that does not end");
                }
                at = gt + 1;
                char c = s.charAt(lt + 1);
                if (c == '?' || c == '!') {
                    continue;
                }
                return s.substring(lt + 1, gt).trim();
            }
        }

        /** The text up to </@name>, unescaped. */
        private String text(String name) throws Bad {
            int e = s.indexOf("</" + name, at);
            if (e < 0) {
                throw new Bad("<" + name + "> does not end");
            }
            String raw = s.substring(at, e);
            at = s.indexOf('>', e) + 1;
            return raw.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&");
        }

        private Object value(String t) throws Bad {
            if (t == null) {
                throw new Bad("the property list ends early");
            }
            switch (t) {
                case "true/":
                    return Boolean.TRUE;
                case "false/":
                    return Boolean.FALSE;
                case "string/":
                    return "";
                case "dict/":
                    return new LinkedHashMap<String, Object>();
                case "array/":
                    return new ArrayList<Object>();
                case "string":
                    return text("string");
                case "integer":
                    try {
                        return Long.parseLong(text("integer").trim());
                    } catch (NumberFormatException e) {
                        throw new Bad("an <integer> that is not a number");
                    }
                case "real":
                    try {
                        return Double.parseDouble(text("real").trim());
                    } catch (NumberFormatException e) {
                        throw new Bad("a <real> that is not a number");
                    }
                case "date":
                    text("date");
                    return 0.0;
                case "data":
                    try {
                        return java.util.Base64.getMimeDecoder().decode(text("data").replaceAll("\\s", ""));
                    } catch (IllegalArgumentException e) {
                        throw new Bad("a <data> that is not base64");
                    }
                case "array": {
                    List<Object> out = new ArrayList<>();
                    String n;
                    while (!"/array".equals(n = tag())) {
                        out.add(value(n));
                    }
                    return out;
                }
                case "dict": {
                    Map<String, Object> out = new LinkedHashMap<>();
                    String n;
                    while (!"/dict".equals(n = tag())) {
                        if (!"key".equals(n)) {
                            throw new Bad("a <dict> entry without a <key>");
                        }
                        String k = text("key");
                        out.put(k, value(tag()));
                    }
                    return out;
                }
                default:
                    throw new Bad("a property list element <" + t + "> that is not known");
            }
        }
    }

    /** @d as an XML property list, keys sorted, tabs as Apple's tools write them. */
    static byte[] xml(Map<String, Object> d) throws Bad {
        StringBuilder b = new StringBuilder();
        b.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        b.append("<!DOCTYPE plist PUBLIC \"-//Apple//DTD PLIST 1.0//EN\" \"http://www.apple.com/DTDs/PropertyList-1.0.dtd\">\n");
        b.append("<plist version=\"1.0\">\n");
        xmlValue(b, d, 0);
        b.append("</plist>\n");
        return b.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void indent(StringBuilder b, int n) {
        for (int i = 0; i < n; i++) {
            b.append('\t');
        }
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static void xmlValue(StringBuilder b, Object v, int depth) throws Bad {
        indent(b, depth);
        if (v instanceof Boolean) {
            b.append((Boolean) v ? "<true/>" : "<false/>").append('\n');
        } else if (v instanceof Long || v instanceof Integer) {
            b.append("<integer>").append(v).append("</integer>\n");
        } else if (v instanceof String) {
            b.append("<string>").append(escape((String) v)).append("</string>\n");
        } else if (v instanceof List) {
            if (((List<?>) v).isEmpty()) {
                b.append("<array/>\n");
                return;
            }
            b.append("<array>\n");
            for (Object x : (List<?>) v) {
                xmlValue(b, x, depth + 1);
            }
            indent(b, depth);
            b.append("</array>\n");
        } else if (v instanceof Map) {
            Map<String, Object> sorted = sortedByKey((Map<?, ?>) v);
            if (sorted.isEmpty()) {
                b.append("<dict/>\n");
                return;
            }
            b.append("<dict>\n");
            for (Map.Entry<String, Object> e : sorted.entrySet()) {
                indent(b, depth + 1);
                b.append("<key>").append(escape(e.getKey())).append("</key>\n");
                xmlValue(b, e.getValue(), depth + 1);
            }
            indent(b, depth);
            b.append("</dict>\n");
        } else {
            throw new Bad("an entitlement value of type " + (v == null ? "null" : v.getClass().getSimpleName()) + " cannot be written");
        }
    }

    /** Keys in the order of their UTF-8 bytes (CoreEntitlements' DER order; the XML takes the same). */
    private static Map<String, Object> sortedByKey(Map<?, ?> m) {
        Map<String, Object> out = new TreeMap<>((x, y) -> {
            byte[] a = x.getBytes(StandardCharsets.UTF_8), c = y.getBytes(StandardCharsets.UTF_8);
            for (int i = 0; i < Math.min(a.length, c.length); i++) {
                int d = (a[i] & 0xff) - (c[i] & 0xff);
                if (d != 0) {
                    return d;
                }
            }
            return a.length - c.length;
        });
        for (Map.Entry<?, ?> e : m.entrySet()) {
            out.put(String.valueOf(e.getKey()), e.getValue());
        }
        return out;
    }

    // ---- DER (CoreEntitlements) ----

    /** The DER entitlements blob's body for @d: [APPLICATION 16] { INTEGER 1, [CONTEXT 16] { SEQUENCE {key, value} ... } }. */
    static byte[] der(Map<String, Object> d) throws Bad {
        return derTag(0x70, cat(derTag(0x02, new byte[] {1}), derDict(d)));
    }

    private static byte[] derDict(Map<?, ?> d) throws Bad {
        ByteArrayOutputStream items = new ByteArrayOutputStream();
        for (Map.Entry<String, Object> e : sortedByKey(d).entrySet()) {
            byte[] item = derTag(0x30, cat(derTag(0x0c, e.getKey().getBytes(StandardCharsets.UTF_8)), derValue(e.getValue())));
            items.write(item, 0, item.length);
        }
        return derTag(0xb0, items.toByteArray());
    }

    private static byte[] derValue(Object v) throws Bad {
        if (v instanceof Boolean) {
            return derTag(0x01, new byte[] {(byte) ((Boolean) v ? 0xff : 0)});
        }
        if (v instanceof Long || v instanceof Integer) {
            return derTag(0x02, java.math.BigInteger.valueOf(((Number) v).longValue()).toByteArray());
        }
        if (v instanceof String) {
            return derTag(0x0c, ((String) v).getBytes(StandardCharsets.UTF_8));
        }
        if (v instanceof List) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            for (Object x : (List<?>) v) {
                byte[] e = derValue(x);
                o.write(e, 0, e.length);
            }
            return derTag(0x30, o.toByteArray());
        }
        if (v instanceof Map) {
            return derDict((Map<?, ?>) v);
        }
        throw new Bad("an entitlement value of type " + (v == null ? "null" : v.getClass().getSimpleName()) + " cannot be written as DER");
    }

    private static byte[] derTag(int tag, byte[] body) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(tag);
        int n = body.length;
        if (n < 0x80) {
            o.write(n);
        } else {
            int bytes = (32 - Integer.numberOfLeadingZeros(n) + 7) / 8;
            o.write(0x80 | bytes);
            for (int i = bytes - 1; i >= 0; i--) {
                o.write(n >>> (8 * i));
            }
        }
        o.write(body, 0, body.length);
        return o.toByteArray();
    }

    private static byte[] cat(byte[] a, byte[] b) {
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }
}
