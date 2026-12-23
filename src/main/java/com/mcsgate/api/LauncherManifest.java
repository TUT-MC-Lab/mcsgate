package com.mcsgate.api;

import com.google.gson.Gson;
import net.neoforged.fml.ModList;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.jar.JarFile;
import java.util.regex.Pattern;

final class LauncherManifest {
    private record Rules(List<String> excludedFiles, List<String> blockedClientModIds) {}
    private record Cached(long modified, long size, String hash, List<Map<String,String>> ids) {}
    private static final Map<Path,Cached> cache = new HashMap<>();
    private static final Pattern FIELD = Pattern.compile("(?m)^\\s*(modId|version)\\s*=\\s*['\"]([^'\"]+)['\"]");

    private static List<Map<String,String>> readIds(Path path) {
        try (JarFile jar = new JarFile(path.toFile())) {
            var entry = jar.getEntry("META-INF/neoforge.mods.toml");
            if (entry == null) entry = jar.getEntry("META-INF/mods.toml");
            if (entry == null) return List.of();
            String text = new String(jar.getInputStream(entry).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            var ids = new ArrayList<Map<String,String>>();
            for (String section : text.split("(?m)(?=^[ \\t]*\\[)")) {
                if (!section.stripLeading().startsWith("[[mods]]")) continue;
                var fields = new HashMap<String,String>();
                var matcher = FIELD.matcher(section);
                while (matcher.find()) fields.put(matcher.group(1),matcher.group(2));
                if (fields.containsKey("modId")) {
                    fields.putIfAbsent("version","");
                    ids.add(fields);
                }
            }
            return ids;
        } catch (IOException ex) { return List.of(); }
    }

    static synchronized Map<String,Object> scan(ApiSession session) throws Exception {
        Path rulesPath = Path.of("config/tut-launcher-manifest.json");
        Rules rules = Files.exists(rulesPath)
                ? new Gson().fromJson(Files.readString(rulesPath),Rules.class)
                : new Rules(List.of(),List.of());
        List<Object> mods = new ArrayList<>();
        try (var files = Files.list(Path.of("mods"))) {
            for (Path path : files.sorted().toList()) {
                String file = path.getFileName().toString();
                if (!file.endsWith(".jar") || !Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)
                        || (rules.excludedFiles()!=null && rules.excludedFiles().contains(file))) continue;
                long modified = Files.getLastModifiedTime(path).toMillis(), size = Files.size(path);
                Cached item = cache.get(path);
                if (item == null || item.modified()!=modified || item.size()!=size) {
                    MessageDigest hash = MessageDigest.getInstance("SHA-256");
                    try (var stream = new DigestInputStream(Files.newInputStream(path),hash)) {
                        stream.transferTo(OutputStream.nullOutputStream());
                    }
                    item = new Cached(modified,size,HexFormat.of().formatHex(hash.digest()),readIds(path));
                    cache.put(path,item);
                }
                mods.add(Map.of("file",file,"size",size,"sha256",item.hash(),"ids",item.ids()));
            }
        }
        String version = ModList.get().getModContainerById("neoforge")
                .map(m -> m.getModInfo().getVersion().toString()).orElse(session.server().cfg().neoforgeVersion);
        return Map.of("minecraft",session.server().server().getServerVersion(),"neoforge",version,
                "java",21,"mods",mods,"blockedClientModIds",
                rules.blockedClientModIds()==null ? List.of() : rules.blockedClientModIds());
    }
}
