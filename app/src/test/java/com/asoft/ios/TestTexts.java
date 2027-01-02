package com.asoft.ios;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

/**
 * JVM test implementation of {@link Texts.Source}: reads app/src/main/res/values/strings.xml once with the JDK's XML
 * parser and resolves R.string / R.plurals ids to the same English strings Android compiles, with zero extra dependencies.
 */
public final class TestTexts {
    private static volatile Texts.Source cached;

    private TestTexts() {}

    public static Texts.Source load() {
        Texts.Source s = cached;
        if (s != null) {
            return s;
        }
        synchronized (TestTexts.class) {
            if (cached == null) {
                cached = parse(stringsXml());
            }
            return cached;
        }
    }

    private static File stringsXml() {
        for (String p : new String[] {"src/main/res/values/strings.xml", "app/src/main/res/values/strings.xml"}) {
            File f = new File(p);
            if (f.isFile()) {
                return f;
            }
        }
        throw new IllegalStateException("values/strings.xml not found from " + new File(".").getAbsolutePath());
    }

    private static Texts.Source parse(File file) {
        try {
            Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file);
            Map<String, String> byName = new HashMap<>();
            NodeList list = doc.getElementsByTagName("string");
            for (int i = 0; i < list.getLength(); i++) {
                Element e = (Element) list.item(i);
                byName.put(e.getAttribute("name"), unescape(e.getTextContent()));
            }
            Map<String, Map<String, String>> pluralsByName = new HashMap<>();
            NodeList plist = doc.getElementsByTagName("plurals");
            for (int i = 0; i < plist.getLength(); i++) {
                Element p = (Element) plist.item(i);
                Map<String, String> items = new HashMap<>();
                NodeList children = p.getElementsByTagName("item");
                for (int j = 0; j < children.getLength(); j++) {
                    Element it = (Element) children.item(j);
                    items.put(it.getAttribute("quantity"), unescape(it.getTextContent()));
                }
                pluralsByName.put(p.getAttribute("name"), items);
            }
            Map<Integer, String> strings = new HashMap<>();
            for (Field f : R.string.class.getFields()) {
                String v = byName.get(f.getName());
                if (v != null) {
                    strings.put(f.getInt(null), v);
                }
            }
            Map<Integer, Map<String, String>> plurals = new HashMap<>();
            for (Field f : R.plurals.class.getFields()) {
                Map<String, String> v = pluralsByName.get(f.getName());
                if (v != null) {
                    plurals.put(f.getInt(null), v);
                }
            }
            return new Texts.Source() {
                @Override
                public String string(int id, Object... args) {
                    String raw = strings.get(id);
                    if (raw == null) {
                        throw new IllegalArgumentException("Unknown string id: 0x" + Integer.toHexString(id));
                    }
                    return args.length == 0 ? raw : String.format(Locale.ROOT, raw, args);
                }

                @Override
                public String plural(int id, int quantity, Object... args) {
                    Map<String, String> items = plurals.get(id);
                    if (items == null) {
                        throw new IllegalArgumentException("Unknown plurals id: 0x" + Integer.toHexString(id));
                    }
                    String raw = quantity == 1 && items.containsKey("one") ? items.get("one") : items.get("other");
                    return args.length == 0 ? raw : String.format(Locale.ROOT, raw, args);
                }
            };
        } catch (Exception e) {
            throw new IllegalStateException("Failed to read " + file, e);
        }
    }

    /** Unescapes Android string resource escapes and collapses unquoted XML whitespace as aapt2 does. */
    static String unescape(String raw) {
        StringBuilder out = new StringBuilder(raw.length());
        int start = 0, end = raw.length();
        while (start < end && isXmlSpace(raw.charAt(start))) {
            start++;
        }
        while (end > start && isXmlSpace(raw.charAt(end - 1))) {
            end--;
        }
        boolean quoted = false;
        boolean pendingSpace = false;
        for (int i = start; i < end; i++) {
            char c = raw.charAt(i);
            if (!quoted && isXmlSpace(c)) {
                pendingSpace = true;
                continue;
            }
            if (pendingSpace) {
                out.append(' ');
                pendingSpace = false;
            }
            if (c == '\\' && i + 1 < end) {
                char n = raw.charAt(++i);
                switch (n) {
                    case 'n': out.append('\n'); break;
                    case 't': out.append('\t'); break;
                    case '\'': out.append('\''); break;
                    case '"': out.append('"'); break;
                    case '\\': out.append('\\'); break;
                    case 'u':
                        if (i + 4 < end) {
                            out.append((char) Integer.parseInt(raw.substring(i + 1, i + 5), 16));
                            i += 4;
                        } else {
                            out.append("\\u");
                        }
                        break;
                    default: out.append(n); break;
                }
            } else if (c == '"') {
                quoted = !quoted;
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    private static boolean isXmlSpace(char c) {
        return c == ' ' || c == '\t' || c == '\r' || c == '\n';
    }
}
