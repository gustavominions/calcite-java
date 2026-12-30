package calcite.world;

import calcite.data.JsonReader;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Narrow, authenticated, read-only view of dimension, clock and timeline JSON in the official bundle. */
final class EnvironmentAssets {
    private static final int MAX_JSON = 256 << 10;
    private static final String DATA = "data/minecraft/";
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
    private final Map<String,Map<?,?>> paintings = new HashMap<>();
    private final Map<String,Map<?,?>> dimensions = new HashMap<>();
    private final Map<String,Map<?,?>> timelines = new HashMap<>();
    private final Map<String,Map<?,?>> tags = new HashMap<>();
    private final Set<String> clocks = new HashSet<>();
    private final Map<String,Set<String>> commandNames = new HashMap<>();

    private List<StockTimeMarker> timeMarkers=List.of();
    private List<StockClockTimeline> clockTimelines=List.of();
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
        return load(VerifiedVanillaBundle.open(path),language,density);
    }

    static EnvironmentAssets load(VerifiedVanillaBundle bundle,boolean language,boolean density)throws IOException {
        return load(bundle,language,density,false);
    }

    // Explicit internal candidate only; ordinary Java reads retain MapN.
    static EnvironmentAssets load(VerifiedVanillaBundle bundle,boolean language,boolean density,boolean packedLanguage)throws IOException {
        var result = new EnvironmentAssets();
        String english = null, deprecated = null;
        // Only the independently verified native language part of a held
        // boot can bypass the source JSON. Detached/packed candidates are
        // unchanged, and a missing/stale part falls back to the pinned JAR.
        var cachedLanguage=language&&!packedLanguage?bundle.readBootLanguage():null;
        boolean sourceLanguage=language&&cachedLanguage==null;
        var functions=new HashMap<String,Object>();
        var routers=new HashMap<String,Object>();
        var trial=new HashMap<String,Map<?,?>>();
        try (var zip = bundle.serverEntries()) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                String name = entry.getName();
                if (sourceLanguage && name.equals(LANG + "en_us.json")) english = utf8(zip, 2 << 20);
                if (sourceLanguage && name.equals(LANG + "deprecated.json")) deprecated = utf8(zip, MAX_JSON);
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
                else if (name.startsWith("painting_variant/")) result.read(result.paintings,name,"painting_variant/",zip);
                else if (name.startsWith("dimension_type/")) result.read(result.dimensions,name,"dimension_type/",zip);
                else if (name.startsWith(StockTrialSpawnerData.PREFIX)) result.read(trial,name,StockTrialSpawnerData.PREFIX,zip);
            }
        }
        if (result.dimensions.size() != 4 || result.clocks.isEmpty() || result.timelines.isEmpty() || result.tags.isEmpty())
            throw new IOException("missing verified vanilla environment data");
        if (language) {
            result.language=cachedLanguage!=null?cachedLanguage:readLanguage(english,deprecated,packedLanguage);
            if(cachedLanguage==null&&!packedLanguage)bundle.keepBootLanguage(result.language);
            result.componentJson=BundledJsonTree.open(bundle.gsonBytes());
        }
        if(density) {
            if(functions.isEmpty()||routers.isEmpty()) throw new IOException("missing stock density resources");
            result.stockDensity=new StockDensityAssets(functions,routers);
        }
        result.timeMarkers=StockTimeMarker.read(result.timelines);
        result.clockTimelines=StockClockTimeline.read(result.timelines);
        // Freeze the complete current stock trial registry before exposing its
        // same existing holder names; no new command or live spawner path.
        var trialData=StockTrialSpawnerData.load(trial);
        if(!trialData.rows().keySet().equals(result.commandNames.get(StockTrialSpawnerData.REGISTRY)))
            throw new IOException("incomplete verified stock trial spawner identities");
        result.commandNames.put(StockTrialSpawnerData.REGISTRY,trialData.rows().keySet());
        result.commandNames.replaceAll((key,names) -> Set.copyOf(names));
        return result;
    }

    List<StockTimeMarker> timeMarkers(){return timeMarkers;}
    List<StockClockTimeline> clockTimelines(){return clockTimelines;}
    Map<String, String> language() { return language; }
    StockDensityAssets stockDensity() { return stockDensity; }
    BundledJsonTree componentJson() { return componentJson; }

    private static String utf8(InputStream input, int limit) throws IOException {
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bounded(input, limit))).toString();
    }

    private static Map<String, String> readLanguage(String english, String deprecated,boolean packedLanguage) throws IOException {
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
            return packedLanguage?PackedStockLanguage.ofVerified(translations):Map.copyOf(translations);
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

    Map<String,EnvironmentOracle.StockPaintingSize> stockPaintingSizes(){
        var out=new HashMap<String,EnvironmentOracle.StockPaintingSize>();
        for(var entry:paintings.entrySet()){
            var fields=entry.getValue();
            if(!(fields.get("width") instanceof JsonReader.NumberToken w)||
                    !(fields.get("height") instanceof JsonReader.NumberToken h))
                throw new IllegalStateException("missing verified painting dimensions: "+entry.getKey());
            out.put(entry.getKey(),new EnvironmentOracle.StockPaintingSize(Integer.parseInt(w.text()),Integer.parseInt(h.text())));
        }
        if(!out.keySet().equals(entryNames("minecraft:painting_variant")))throw new IllegalStateException("incomplete verified stock painting table");
        return Map.copyOf(out);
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

    Integer songComparatorOutput(String song) {
        Map<?,?> fields=songs.get(song);
        if(fields==null)return null;
        if(!(fields.get("comparator_output") instanceof JsonReader.NumberToken value))
            throw new IllegalStateException("Missing verified jukebox comparator output: "+song);
        int output=Integer.parseInt(value.text());
        if(output<0||output>15)throw new IllegalStateException("Invalid verified jukebox comparator output: "+song);
        return output;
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

}
