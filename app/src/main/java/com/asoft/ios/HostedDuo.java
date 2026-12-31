package com.asoft.ios;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What is the iPhone Duo's own in a start (HostedService): its set in files/hostedduo carries the kernel, the GPU plug-in and,
 * beside the image, a folder cfg/ with duo.conf (the engine's settings of this device: the x1 instruction rewrite, the identity,
 * the panels), identity.adt, the code map and the table of the shared cache's CSSC islands. Beside the kernel lies the cache
 * file's table. Set up makes them (HostedDuoSetup), or a PC put them there. Nothing here reads or writes iOS 27's files.
 */
final class HostedDuo {
    private HostedDuo() {}

    static final String CFG = "cfg", CONF = "duo.conf", IDENTITY = "identity.adt", CODE_MAP = "cache-x1.dpcm", ISLANDS = "cache.x1islands";
    /** The cache file's table beside the kernel (HostedCacheFile's settings; the Duo's is a file of its set, not an asset). */
    static final String CACHE_TABLE = "kernel.kc.cachetab";
    /**
     * The kernel's words of the Duo. asoft-x1: the arm64e.x1 userland (the engine's side of it is duo.conf's x1=on).
     * asoft-memlimit (kernel patch 0161): iOS's camera service may use 400 MB instead of 150 while no app has the camera open. It
     * needs up to 333 MB here (S25, 2026-12-31); with 150 it was ended and started again every 10-15 s, and folding stood still.
     */
    static final String KERNEL_WORDS = "asoft-x1=1 asoft-memlimit=cameracaptured:400";

    static File conf(File root) {
        return new File(new File(root, CFG), CONF);
    }

    /** Why the set under @root cannot start on this phone (null: it can); @self the engine's own check of the CPU, or null. */
    static String refusal(File root, HostedSelftest.Result self) {
        String why = refusal(conf(root).isFile(), self != null && self.runsWithoutPac());
        return why != null ? why : tablesRefusal(HostedRun.image(root));
    }

    /**
     * The lines at the head of a cache file's table ("build 24C69", "image-hashes ..."), by their first word; empty when @table is
     * none. Text up to the runs, so the first 4 KiB hold every word that is asked for here.
     */
    static Map<String, String> tableHead(File table) {
        Map<String, String> out = new LinkedHashMap<>();
        byte[] b = new byte[4096];
        int n = 0;
        try (InputStream in = new FileInputStream(table)) {
            int r;
            while (n < b.length && (r = in.read(b, n, b.length - n)) > 0) {
                n += r;
            }
        } catch (IOException e) {
            return out;
        }
        for (String line : new String(b, 0, n, StandardCharsets.ISO_8859_1).split("\n")) {
            int sp = line.indexOf(' ');
            if (sp > 0 && !out.containsKey(line.substring(0, sp))) {
                out.put(line.substring(0, sp), line.substring(sp + 1).trim());
            }
        }
        return out;
    }

    /**
     * The tables of a set are made for the bytes of one image. The cache file's table names it (the SHA-256 of its chunk hash list): when
     * the set's manifest lists another one, the code map and the islands beside it are of other system files too, and the start is
     * refused in words. Null: they fit, or the set has no such table (an older one, from a PC), or no manifest that can be read.
     */
    static String tablesRefusal(File image) {
        File table = new File(image, CACHE_TABLE);
        if (!table.isFile()) {
            return null;
        }
        Map<String, String> head = tableHead(table);
        String want = head.get("image-hashes"), name = head.get("image"), have = null;
        try {
            Object files = HostedSetupCore.readObject(new File(image, HostedImage.MANIFEST)).get("files");
            for (Object f : files instanceof List ? (List<?>) files : new ArrayList<>()) {
                if (f instanceof Map && (name + ".hashes").equals(MiniJson.str((Map<?, ?>) f, "path"))) {
                    have = MiniJson.str((Map<?, ?>) f, "sha256");
                }
            }
        } catch (IOException | RuntimeException e) {
            return null;
        }
        if (have == null) {
            return null;
        }
        return have.equals(want) ? null : "The iPhone Duo's tables were made for other system files than this set has (" + CACHE_TABLE + " names another "
                + name + "): set it up again";
    }

    /**
     * The cache file's two settings for the set's own table, or null with the reason given to @why (HostedCacheFile.startSets).
     * @kitWords are the words this start gives: the kernel reads the cache file only with its 16 KiB pages.
     */
    static List<String> cacheFile(File image, boolean on, String kitWords, String runtimeJson, List<String> devArgs, String[] why) {
        File table = new File(image, CACHE_TABLE);
        if (!on) {
            why[0] = "turned off in the menu";
        } else if (!HostedBootWords.hasVm16k(kitWords)) {
            why[0] = "the set's kernel is not the kit's that reads it";
        } else if (!HostedRun.engineKnows(runtimeJson, HostedCacheFile.KEY) || !HostedRun.engineKnows(runtimeJson, HostedCacheFile.KEY_TABLE)) {
            why[0] = "this engine does not know the setting";
        } else if (!table.isFile()) {
            why[0] = "the set has no " + CACHE_TABLE;
        } else {
            why[0] = tablesRefusal(image);
        }
        if (why[0] != null) {
            return null;
        }
        List<String> s = HostedCacheFile.sets(table, devArgs);
        if (s == null) {
            why[0] = "the table's path cannot be given to the engine";
        }
        return s;
    }

    static String refusal(boolean confThere, boolean withoutPac) {
        if (withoutPac) {
            // iOS 27's way for such a CPU is a code map made for its own set; the Duo's was made for one with it
            return "This phone's CPU has no pointer authentication (Armv8.3 and newer cores have it); the iPhone Duo needs it.";
        }
        return confThere ? null : "The iPhone Duo's set is not whole: " + CFG + "/" + CONF + " is missing";
    }

    /** The engine, --session-abi 1 --mode overlay. */
    private static final int HEAD = 5;

    /**
     * Puts the set's duo.conf into @cmd (argv, the engine first) behind the ABI and the mode, before every other argument, and after them the three files the engine
     * takes by a full path, each when it is there, at its place under @root: the conf's own paths are of the build that wrote them. With a --config
     * among @devArgs (a dev build's dev-args.txt) nothing is added: that one is the user's.
     */
    static void configure(List<String> cmd, File root, List<String> devArgs) {
        File conf = conf(root);
        if (devArgs.contains("--config") || !conf.isFile()) {
            return;
        }
        // after "--session-abi 1 --mode overlay": HostedRun.ownCmdline knows a running engine by those right behind its name, and
        // with --config in front of them Turn off found "no xnuhost" and left the Duo running (S25, 2026-12-23)
        cmd.add(HEAD, "--config");
        cmd.add(HEAD + 1, conf.getPath());
        for (String[] f : new String[][] {{"depac-map", CODE_MAP}, {"identity", IDENTITY}, {"x1-table", ISLANDS}}) {
            File file = new File(conf.getParentFile(), f[1]);
            if (file.isFile()) {
                cmd.add("--set");
                cmd.add(f[0] + "=" + file.getPath());
            }
        }
    }
}
