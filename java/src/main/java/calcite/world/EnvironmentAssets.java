package calcite.world;

import calcite.data.JsonReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipInputStream;

/** Narrow, authenticated, read-only view of dimension, clock and timeline JSON in the official bundle. */
final class EnvironmentAssets {
    private static final int BUNDLE_BYTES = 64_187_408;
    private static final int MAX_INNER = 32 << 20, MAX_JSON = 256 << 10;
    private static final String BUNDLE_SHA = "ca9ff6a1b27e603d4abb3660eb00884019675471f8cfe99a4f4659d2c79ffa96";
    private static final String INNER_SHA = "806f583879ef42ce53b9f2bc27d4af5334168e1d1a6ce39112cfa5c9421aca5f";
    private static final String SERVER = "META-INF/versions/26.4.1/server-26.4.1.jar";
    private static final String DATA = "data/minecraft/";
    private static final String GSON = "META-INF/libraries/com/google/code/gson/gson/2.15.0/gson-2.15.0.jar";
    private static final String GSON_SHA = "96d3dd843dc2911de01cdabcd50064cb9e860353102a0a78c96fd833d396fc7d";
    private static final String LANG = "assets/minecraft/lang/";
    private static final Pattern NUMBER_FORMAT = Pattern.compile("%([0-9]+\\$)?[0-9.]*[df]");
    private static final Set<String> COMMAND_REGISTRIES = Set.of("worldgen/feature","worldgen/structure",
            "worldgen/template_pool","world_clock","timeline","damage_type","enchantment","dialog",
             "worldgen/biome","trim_pattern","trim_material","jukebox_song","test_instance","test_environment","trial_spawner",
            "cat_variant","cat_sound_variant","wolf_variant","wolf_sound_variant","pig_variant","pig_sound_variant",
            "cow_variant","cow_sound_variant","chicken_variant","chicken_sound_variant","frog_variant",
            "zombie_nautilus_variant","painting_variant","banner_pattern","block_transformer","dispense_behavior",
            "instrument","decorated_pot_pattern");

    record Dimension(Map<?,?> attributes, List<Map<?,?>> timelines) {}

    private final Map<String,Map<?,?>> songs = new HashMap<>();
    private final Map<String,Map<?,?>> dimensions = new HashMap<>();
    private final Map<String,Map<?,?>> timelines = new HashMap<>();
    private final Map<String,Map<?,?>> tags = new HashMap<>();
    private final Set<String> clocks = new HashSet<>();
    private final Map<String,Set<String>> commandNames = new HashMap<>();

    private Map<String, String> language;
    private StockDensityAssets stockDensity;
    private BundledJsonTree componentJson;

    static EnvironmentAssets load(Path path) throws IOException {
        return load(path, false);
    }

    static EnvironmentAssets load(Path path, boolean language) throws IOException {
        return load(path,language,false);
    }

    static EnvironmentAssets load(Path path, boolean language, boolean density) throws IOException {
        byte[] outer;
        try (var input = Files.newInputStream(path)) { outer = input.readNBytes(BUNDLE_BYTES + 1); }
        if (outer.length != BUNDLE_BYTES || !BUNDLE_SHA.equals(sha(outer)))
            throw new IOException("environment bundle SHA-256 differs from pinned Mojang 26.4.1");
        byte[] server = null, gson = null;
        // Use the bytes that were verified, not a second filesystem read of a replaceable path.
        try (var zip = new ZipInputStream(new ByteArrayInputStream(outer))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if(entry.getName().equals(SERVER)) server=bounded(zip,MAX_INNER);
                else if(language&&entry.getName().equals(GSON)) gson=bounded(zip,1<<20);
                if(server!=null&&(!language||gson!=null)) break;
            }
        }
        if (server == null || !INNER_SHA.equals(sha(server))) throw new IOException("nested server JAR differs from pinned bundle");
        var result = new EnvironmentAssets();
        String english = null, deprecated = null;
        var functions=new HashMap<String,Object>();
        var routers=new HashMap<String,Object>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(server))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                String name = entry.getName();
                if (language && name.equals(LANG + "en_us.json")) english = utf8(zip, 2 << 20);
                if (language && name.equals(LANG + "deprecated.json")) deprecated = utf8(zip, MAX_JSON);
                if (!(name.startsWith(DATA) && name.endsWith(".json"))) continue;
                name = name.substring(DATA.length(),name.length()-5);
                result.addCommandName(name);
                if(density&&name.startsWith("worldgen/density_function/"))
                    functions.put("minecraft:"+name.substring("worldgen/density_function/".length()),
                            JsonReader.parseFrame(utf8(zip,MAX_JSON)));
                else if(density&&name.startsWith("worldgen/noise_settings/"))
                    routers.put("minecraft:"+name.substring("worldgen/noise_settings/".length()),
                            JsonReader.parseFrame(utf8(zip,MAX_JSON)));
                if (name.startsWith("world_clock/")) result.clocks.add("minecraft:" + name.substring("world_clock/".length()));
                else if (name.startsWith("timeline/")) result.read(result.timelines,name,"timeline/",zip);
                else if (name.startsWith("tags/timeline/")) result.read(result.tags,name,"tags/timeline/",zip);
                else if (name.startsWith("jukebox_song/")) result.read(result.songs,name,"jukebox_song/",zip);
                else if (name.startsWith("dimension_type/")) result.read(result.dimensions,name,"dimension_type/",zip);
            }
        }
        if (result.dimensions.size() != 4 || result.clocks.isEmpty() || result.timelines.isEmpty() || result.tags.isEmpty())
            throw new IOException("missing verified vanilla environment data");
        if (language) {
            result.language=readLanguage(english,deprecated);
            if(gson==null||!GSON_SHA.equals(sha(gson))) throw new IOException("bundled Gson differs from pinned build");
            result.componentJson=BundledJsonTree.open(gson);
        }
        if(density) {
            if(functions.isEmpty()||routers.isEmpty()) throw new IOException("missing stock density resources");
            result.stockDensity=new StockDensityAssets(functions,routers);
        }
        result.commandNames.replaceAll((key,names) -> Set.copyOf(names));
        return result;
    }

    Map<String, String> language() { return language; }
    StockDensityAssets stockDensity() { return stockDensity; }
    BundledJsonTree componentJson() { return componentJson; }

    private static String utf8(InputStream input, int limit) throws IOException {
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bounded(input, limit))).toString();
    }

    private static Map<String, String> readLanguage(String english, String deprecated) throws IOException {
        if (english == null || deprecated == null) throw new IOException("missing verified vanilla language data");
        var translations = new HashMap<String, String>();
        try {
            if (!(JsonReader.parseDocument(english) instanceof Map<?, ?> words)
                    || !(JsonReader.parseDocument(deprecated) instanceof Map<?, ?> changes)
                    || !(changes.get("removed") instanceof List<?> removed)
                    || !(changes.get("renamed") instanceof Map<?, ?> renamed))
                throw new IOException("invalid vanilla language data");
            for (var entry : words.entrySet()) {
                String value = switch (entry.getValue()) {
                    case String text -> text;
                    case JsonReader.NumberToken number -> number.text();
                    case Boolean flag -> flag.toString();
                    case null, default -> throw new IOException("invalid vanilla language value");
                };
                translations.put((String) entry.getKey(), NUMBER_FORMAT.matcher(value).replaceAll("%$1s"));
            }
            for (Object key : removed) {
                if (!(key instanceof String name)) throw new IOException("invalid removed vanilla language key");
                translations.remove(name);
            }
            for (var entry : renamed.entrySet()) {
                if (!(entry.getValue() instanceof String name)) throw new IOException("invalid renamed vanilla language key");
                String found = translations.remove(entry.getKey());
                if (found == null) translations.remove(name);
                else translations.put(name, found);
            }
            return Map.copyOf(translations);
        } catch (IllegalArgumentException malformed) {
            throw new IOException("invalid vanilla language JSON", malformed);
        }
    }

    private void addCommandName(String entry) {
        int at=entry.indexOf('/');
        if(entry.startsWith("tags/item/")||entry.startsWith("tags/block/")) {
            int end=entry.indexOf('/',at+1);
            String registry=entry.substring(at+1,end);
            commandNames.computeIfAbsent("minecraft:"+registry+"_tag",key -> new HashSet<>())
                    .add("minecraft:"+entry.substring(end+1));
            return;
        }
        if (entry.startsWith("worldgen/")) at=entry.indexOf('/',at+1);
        if (at<0) return;
        String registry=entry.substring(0,at);
        if (COMMAND_REGISTRIES.contains(registry))
            commandNames.computeIfAbsent("minecraft:"+registry,key -> new HashSet<>())
                    .add("minecraft:"+entry.substring(at+1));
    }

    Integer songTicks(String song) {
        Map<?,?> fields=songs.get(song);
        if(fields==null) return null;
        if(!(fields.get("length_in_seconds") instanceof JsonReader.NumberToken duration))
            throw new IllegalStateException("Missing verified jukebox duration: "+song);
        float seconds=Float.parseFloat(duration.text());
        if(!Float.isFinite(seconds) || seconds<=0 || seconds>86_400)
            throw new IllegalStateException("Invalid verified jukebox duration: "+song);
        return (int)Math.ceil(seconds*20.0f);
    }

    Set<String> entryNames(String registry) { return commandNames.get(registry); }

    private void read(Map<String,Map<?,?>> out,String entry,String prefix,InputStream input) throws IOException {
        String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bounded(input,MAX_JSON))).toString();
        Object object;
        try { object = JsonReader.parseDocument(text); }
        catch (IllegalArgumentException malformed) { throw new IOException("invalid environment resource: " + entry,malformed); }
        if (!(object instanceof Map<?,?> map) || out.putIfAbsent("minecraft:" + entry.substring(prefix.length()),map) != null)
            throw new IOException("unexpected environment resource: " + entry);
    }

    Dimension dimension(String id) {
        Map<?,?> type = dimensions.get(qualified(id));
        if (type == null) throw new IllegalArgumentException("no dimension type `" + id + "`");
        Map<?,?> attributes = type.get("attributes") instanceof Map<?,?> map ? map : Map.of();
        var names = new LinkedHashSet<String>();
        Object held = type.get("timelines");
        if (held instanceof String text) resolve(text,names,new HashSet<>());
        else if (held instanceof List<?> list) for (Object item : list) {
            if (!(item instanceof String name)) throw new IllegalArgumentException("non-string dimension timeline entry");
            resolve(name,names,new HashSet<>());
        }
        var layers = new ArrayList<Map<?,?>>();
        for (String name : names) layers.add(timelines.get(name));
        return new Dimension(attributes,List.copyOf(layers));
    }

    boolean validClock(String id) { return clocks.contains(qualified(id)); }

    private void resolve(String item, LinkedHashSet<String> output, Set<String> open) {
        if (!item.startsWith("#")) {
            String id = qualified(item);
            if (!timelines.containsKey(id)) throw new IllegalArgumentException("unknown timeline " + id);
            output.add(id);
            return;
        }
        String name = qualified(item.substring(1));
        if (!open.add(name)) throw new IllegalArgumentException("cyclic timeline tag " + name);
        Map<?,?> parts = tags.get(name);
        if (parts == null || !(parts.get("values") instanceof List<?> list))
            throw new IllegalArgumentException("unknown timeline tag " + name);
        for (Object raw : list) {
            if (raw instanceof String value) resolve(value,output,open);
            else if (raw instanceof Map<?,?> entry && entry.get("id") instanceof String value) {
                String id = value.startsWith("#") ? qualified(value.substring(1)) : qualified(value);
                boolean exists = value.startsWith("#") ? tags.containsKey(id) : timelines.containsKey(id);
                if (exists || !Boolean.FALSE.equals(entry.get("required"))) resolve(value,output,open);
            } else throw new IllegalArgumentException("malformed timeline tag " + name);
        }
        open.remove(name);
    }

    static String qualified(String text) {
        int colon = text.indexOf(':');
        String name = colon < 0 ? "minecraft:" + text : colon == 0 ? "minecraft:" + text.substring(1) : text;
        if (!name.matches("[a-z0-9_.-]+:[a-z0-9_/.-]*") || name.startsWith("..:"))
            throw new IllegalArgumentException("invalid resource identifier: " + text);
        return name;
    }

    private static byte[] bounded(InputStream input,int max) throws IOException {
        byte[] bytes = input.readNBytes(max+1);
        if (bytes.length > max) throw new IOException("environment resource exceeds input budget");
        return bytes;
    }

    private static String sha(byte[] input) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input)); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
