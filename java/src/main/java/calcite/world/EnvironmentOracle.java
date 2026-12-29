package calcite.world;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Detached projection of clock-based attributes. Explicit authentic vanilla asset input. */
public final class EnvironmentOracle {
    private static final int LIMIT = 32 << 20;
    private final EnvironmentAssets assets;
    private final Map<String,EnvironmentAttributes.Sampler> skySamplers=new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String,EnvironmentAttributes.Sampler> sunSamplers=new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String,EnvironmentAttributes.Sampler> burnSamplers=new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String,EnvironmentAttributes.Sampler> turtleEggSamplers=new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String,EnvironmentAttributes.Sampler> moonSamplers=new java.util.concurrent.ConcurrentHashMap<>();
    private EnvironmentOracle(EnvironmentAssets assets) { this.assets=assets; }

    public static EnvironmentOracle open(Path verifiedLocalBundle) throws IOException {
        return open(verifiedLocalBundle, false);
    }

    public static EnvironmentOracle open(Path verifiedLocalBundle, boolean language) throws IOException {
        return new EnvironmentOracle(EnvironmentAssets.load(verifiedLocalBundle, language));
    }

    public static EnvironmentOracle open(Path verifiedLocalBundle,boolean language,boolean density) throws IOException {
        return new EnvironmentOracle(EnvironmentAssets.load(verifiedLocalBundle,language,density));
    }

    public static EnvironmentOracle open(VerifiedVanillaBundle bundle,boolean language) throws IOException {
        return new EnvironmentOracle(EnvironmentAssets.load(bundle,language,false));
    }

    // Detached, authenticated stock owner for the native packed-language candidate.
    // No CLI, boot/cache, plugin or untrusted-input option enables this representation.
    static EnvironmentOracle openPackedLanguage(Path verifiedLocalBundle)throws IOException {
        return new EnvironmentOracle(EnvironmentAssets.load(VerifiedVanillaBundle.open(verifiedLocalBundle),true,false,true));
    }

    public List<StockTimeMarker> timeMarkers(){return assets.timeMarkers();}
    public List<StockClockTimeline> clockTimelines(){return assets.clockTimelines();}

    public StockDensityAssets stockDensity() { return assets.stockDensity(); }

    /** Sample the dimension's gameplay sky light using its clock and current weather. */
    public int skyDarken(String type,long ticks,float rain,float thunder) {
        var sampler=skySamplers.computeIfAbsent(type,key->{
            var dimension=assets.dimension(key);
            return EnvironmentAttributes.compile("minecraft:gameplay/sky_light_level",dimension.attributes(),
                    dimension.timelines(),true,assets::validClock);
        });
        return (int)(15f-sampler.at(ticks,rain,thunder).number());
    }

    /** Stock dimension sun-angle track; callers must exclude custom biome attributes. */
    public float sunAngle(String type,long ticks,float rain,float thunder) {
        var sampler=sunSamplers.computeIfAbsent(type,key->{
            var dimension=assets.dimension(key);
            return EnvironmentAttributes.compile("minecraft:visual/sun_angle",dimension.attributes(),
                    dimension.timelines(),true,assets::validClock);
        });
        return sampler.at(ticks,rain,thunder).number();
    }

    /** Whether the current dimension's gameplay environment enables undead sun burning. */
    public boolean monstersBurn(String type,long ticks,float rain,float thunder) {
        var sampler=burnSamplers.computeIfAbsent(type,key->{
            var dimension=assets.dimension(key);
            return EnvironmentAttributes.compile("minecraft:gameplay/monsters_burn",dimension.attributes(),
                    dimension.timelines(),true,assets::validClock);
        });
        return sampler.at(ticks,rain,thunder).flag();
    }

    /** Pinned stock turtle egg hatch chance; world packs with biome overrides are excluded by caller. */
    public float turtleEggHatchChance(String type,long ticks,float rain,float thunder){
        var sampler=turtleEggSamplers.computeIfAbsent(type,key->{
            var dimension=assets.dimension(key);
            return EnvironmentAttributes.compile("minecraft:gameplay/turtle_egg_hatch_chance",dimension.attributes(),dimension.timelines(),true,assets::validClock);
        });
        return sampler.at(ticks,rain,thunder).number();
    }

    /** Stock dimension moon phase from its effective overworld clock. */
    public float moonBrightness(String type,long overworldTicks){
        return calcite.game.LocalDifficulty.moonBrightness(moonPhase(type,overworldTicks));
    }
    /** Native phase number, with the same authenticated stock environment sampler. */
    public int moonPhase(String type,long overworldTicks){return moonPhase(type,overworldTicks,0,0);}
    /** Native world_row peeks the effective clock and current local weather
     * levels, without populating another caller's environment observation. */
    public int moonPhase(String type,long overworldTicks,float rain,float thunder){
        var sampler=moonSamplers.computeIfAbsent(type,key->{
            var dimension=assets.dimension(key);
            for(var timeline:dimension.timelines())
                if(timeline.get("tracks") instanceof Map<?,?> tracks&&
                        (tracks.containsKey("minecraft:visual/moon_phase")||tracks.containsKey("visual/moon_phase"))&&
                        !"minecraft:overworld".equals(timeline.get("clock")))
                    throw new IllegalArgumentException("unsupported stock moon clock");
            return EnvironmentAttributes.compile("minecraft:visual/moon_phase",dimension.attributes(),dimension.timelines(),true,assets::validClock);
        });
        return (int)sampler.at(overworldTicks,rain,thunder).number();
    }

    public BundledJsonTree componentJson() { return assets.componentJson(); }

    public Map<String, String> language() {
        return assets.language();
    }

    /** Registry names read from the same checksum-verified local bundle as environment assets. */
    public java.util.Set<String> entryNames(String registry) { return assets.entryNames(registry); }

    /** Verified local stock painting_variant dimensions; no custom registry admission. */
    public record StockPaintingSize(int width,int height){
        public StockPaintingSize{
            if(width<1||height<1||width>16||height>16)throw new IllegalArgumentException("painting size");
        }
    }
    public Map<String,StockPaintingSize> stockPaintingSizes(){return assets.stockPaintingSizes();}

    public Integer songTicks(String song) { return assets.songTicks(song); }

    /** Metadata only from the pinned stock song registry; no recording/audio lookup. */
    public record StockJukeboxSong(int ticks,int comparatorOutput){
        public long endTick(){return (long)ticks+20;}
        public boolean playing(long elapsed){return elapsed<=endTick();}
        public boolean finished(long elapsed){return elapsed>=endTick();}
    }
    public java.util.Optional<StockJukeboxSong> stockJukeboxSong(calcite.wire.NbtCodec.Tag record){
        if(!(record instanceof calcite.wire.NbtCodec.CompoundTag stack))return java.util.Optional.empty();
        var fields=stack.children();
        if(!(fields.get("id") instanceof calcite.wire.NbtCodec.StringTag id)||
                !(fields.get("count") instanceof calcite.wire.NbtCodec.IntTag count)||count.value()!=1)return java.util.Optional.empty();
        try{StockItemData.id(id.value());}catch(IllegalArgumentException unknown){return java.util.Optional.empty();}
        String song;
        if(fields.get("components") instanceof calcite.wire.NbtCodec.CompoundTag patch){
            var components=patch.children();
            if(components.containsKey("minecraft:jukebox_playable")){
                if(!(components.get("minecraft:jukebox_playable") instanceof calcite.wire.NbtCodec.StringTag key))
                    return java.util.Optional.empty(); // no inline/custom song
                try{song=EnvironmentAssets.qualified(key.value());}
                catch(IllegalArgumentException invalid){return java.util.Optional.empty();}
            }else if(components.containsKey("!minecraft:jukebox_playable"))return java.util.Optional.empty();
            else song=BlockSavedItems.defaultSong(id.value());
        }else if(fields.containsKey("components"))return java.util.Optional.empty();
        else song=BlockSavedItems.defaultSong(id.value());
        if(song==null)return java.util.Optional.empty();
        var ticks=assets.songTicks(song);var output=assets.songComparatorOutput(song);
        return ticks==null||output==null?java.util.Optional.empty():java.util.Optional.of(new StockJukeboxSong(ticks,output));
    }

    public byte[] run(Map<String,Object> input,List<byte[]> blobs) {
        if (!(input.get("weather") instanceof Boolean weather)) throw new IllegalArgumentException("`weather` must be a boolean");
        if (!(input.get("read") instanceof List<?> read) || read.size()>4096)
            throw new IllegalArgumentException("`read` must be a bounded array");
        if (blobs.size()!=1 || (blobs.getFirst().length&15)!=0)
            throw new IllegalArgumentException("`environment` takes one blob of 16-byte records");
        Map<?,?> names;
        List<Map<?,?>> timelines;
        if (input.containsKey("type")) {
            if (!(input.get("type") instanceof String name)) throw new IllegalArgumentException("`type` must be an identifier");
            if (input.containsKey("attributes_map") || input.containsKey("timelines"))
                throw new IllegalArgumentException("`type` is given without `attributes_map` or `timelines`");
            var dimension=assets.dimension(name);
            names=dimension.attributes();
            timelines=dimension.timelines();
        } else {
            Object provided=input.getOrDefault("attributes_map",Map.of());
            if (!(provided instanceof Map<?,?> a)) throw new IllegalArgumentException("`attributes_map` must be a map");
            names=a;
            Object layers=input.getOrDefault("timelines",List.of());
            if (!(layers instanceof List<?> list) || list.size()>4096)
                throw new IllegalArgumentException("`timelines` must be a bounded array");
            var copied=new ArrayList<Map<?,?>>();
            for (Object layer:list) {
                if (!(layer instanceof Map<?,?> timeline)) throw new IllegalArgumentException("timeline must be a map");
                copied.add(timeline);
            }
            timelines=List.copyOf(copied);
        }
        var samplers = new ArrayList<EnvironmentAttributes.Sampler>();
        var compiled = new HashMap<String,EnvironmentAttributes.Sampler>();
        int stride=0;
        for (Object raw:read) {
            if (!(raw instanceof String name)) throw new IllegalArgumentException("`read` must hold identifiers");
            if(EnvironmentAssets.qualified(name).equals("minecraft:visual/moon_phase"))throw new IllegalArgumentException("`"+name+"` is neither a float, a boolean nor a colour");
            var sampler=compiled.computeIfAbsent(name, key ->
                    EnvironmentAttributes.compile(key,names,timelines,weather,assets::validClock));
            samplers.add(sampler);
            stride+=switch (sampler.kind()) {
                case BOOL -> 1;
                case FLOAT -> 4;
                case RGB -> 12;
                case ARGB -> 16;
                case PHASE -> throw new AssertionError("phase not admitted");
            };
        }
        var bytes=ByteBuffer.wrap(blobs.getFirst());
        long requested=(long)stride*(bytes.remaining()/16);
        if (requested>LIMIT || bytes.remaining()>LIMIT) throw new IllegalArgumentException("environment sample exceeds byte budget");
        var out=ByteBuffer.allocate((int)requested);
        while (bytes.hasRemaining()) {
            long tick=bytes.getLong();
            float rain=bytes.getFloat(), thunder=bytes.getFloat();
            for (var sampler:samplers) {
                var value=sampler.at(tick,rain,thunder);
                switch (sampler.kind()) {
                    case PHASE -> throw new AssertionError("phase not admitted");
                    case BOOL -> out.put((byte)(value.flag()?1:0));
                    case FLOAT -> write(out,value.number());
                    case RGB,ARGB -> {
                        write(out,value.r());write(out,value.g());write(out,value.b());
                        if (sampler.kind()==EnvironmentAttributes.Kind.ARGB) write(out,value.number());
                    }
                }
            }
        }
        return out.array();
    }

    private static void write(ByteBuffer out,float value) { out.putInt(Float.floatToIntBits(value)); }
}
