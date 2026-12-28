package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.*;
import calcite.world.PreparedOverworldEnvironment.Weather;
import java.io.IOException;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

/** WeatherData and per-realm border payloads, separate from save publication. */
public final class SavedWorldWeather {
    private static final Weather FRESH=new Weather(0,0,0,false,false,true);
    private static final String SETTINGS="calcite:world_settings";

    private SavedWorldWeather() {}

    public record Banks(Weather shared,Map<String,Weather> overrides) {
        public Banks {
            Objects.requireNonNull(shared);
            overrides=Map.copyOf(overrides);
        }
    }

    /** No paths or writes: the caller stages these named NBT documents under its save lease. */
    public record Update(Optional<Named> global,Map<String,Named> borders) {
        public Update {
            Objects.requireNonNull(global);
            borders=Collections.unmodifiableMap(new LinkedHashMap<>(borders));
        }
    }

    /** WeatherData.CODEC reads the five fields together or leaves fresh dirty weather. */
    public static Weather load(Tag data) {
        if(!(data instanceof CompoundTag tag))return FRESH;
        var fields=tag.children();
        Number clear=ChunkSidecarNbt.number(fields.get("clear_weather_time"));
        Number rain=ChunkSidecarNbt.number(fields.get("rain_time"));
        Number thunder=ChunkSidecarNbt.number(fields.get("thunder_time"));
        Number raining=ChunkSidecarNbt.number(fields.get("raining"));
        Number thundering=ChunkSidecarNbt.number(fields.get("thundering"));
        if(clear==null||rain==null||thunder==null||raining==null||thundering==null)return FRESH;
        return new Weather(clear.intValue(),rain.intValue(),thunder.intValue(),
                raining.doubleValue()!=0D,thundering.doubleValue()!=0D,false);
    }

    public static CompoundTag pack(Weather weather) {
        var fields=new HashMap<String,Tag>();
        fields.put("clear_weather_time",new IntTag(weather.clearTime()));
        fields.put("rain_time",new IntTag(weather.rainTime()));
        fields.put("thunder_time",new IntTag(weather.thunderTime()));
        fields.put("raining",flag(weather.raining()));
        fields.put("thundering",flag(weather.thundering()));
        return new CompoundTag(fields);
    }

    /**
     * Only dirty banks not already published by this owner need staging. Prior bank identities
     * correspond to the last completed publication; a new equal dirty bank is still a new step.
     */
    public static Update plan(Optional<Named> global,Map<String,Named> borders,Banks next,
                              Optional<Banks> published)throws IOException {
        return plan(global,borders,next,published,java.util.Set.of());
    }
    static Update plan(Optional<Named> global,Map<String,Named> borders,Banks next,
                       Optional<Banks> published,java.util.Set<String> authorized)throws IOException{
        if(published.isPresent()){
            var oldKeys=published.orElseThrow().overrides().keySet();
            var owned=new java.util.HashSet<>(oldKeys);owned.addAll(authorized);
            if(!owned.containsAll(next.overrides().keySet())||!next.overrides().keySet().containsAll(oldKeys))
                throw new IOException("saved weather override ownership changed");
        }
        var prior=published.orElse(null);
        var globalUpdate=Optional.<Named>empty();
        if(next.shared().dirty()&&(prior==null||prior.shared()!=next.shared()))
            globalUpdate=Optional.of(globalDocument(global,next.shared()));
        var localUpdates=new LinkedHashMap<String,Named>();
        for(var entry:new TreeMap<>(next.overrides()).entrySet()){
            String dimension=entry.getKey();
            var bank=entry.getValue();
            if(!bank.dirty()||(prior!=null&&prior.overrides().get(dimension)==bank))continue;
            var border=borders.get(dimension);
            if(border==null)throw new IOException("missing saved border with weather override for "+dimension);
            localUpdates.put(dimension,overrideDocument(border,bank,authorized.contains(dimension)));
        }
        return new Update(globalUpdate,localUpdates);
    }

    private static Named globalDocument(Optional<Named> source,Weather weather)throws IOException {
        var version=new IntTag(MinecraftProtocol.DATA_VERSION);
        if(source.isEmpty()){
            var root=new HashMap<String,Tag>();
            root.put("data",pack(weather));
            root.put("DataVersion",version);
            return new Named("",new CompoundTag(root));
        }
        var doc=source.orElseThrow();
        var root=compound(doc.tag(),"weather root");
        int from=version(root);
        if(from<1343||from>MinecraftProtocol.DATA_VERSION)throw new IOException("unsupported weather save version");
        // Weather has no saved-data fix. Do not drop opaque fields from the captured document.
        var old=root.children().get("data");
        var payload=old instanceof CompoundTag c?merge(c,pack(weather)):pack(weather);
        return new Named(doc.name(),replace(replace(root,"data",payload),"DataVersion",version));
    }

    private static Named overrideDocument(Named doc,Weather weather,boolean authorized)throws IOException {
        var root=compound(doc.tag(),"world border root");
        // A weather write cannot claim to migrate the border or its clock and permission fields.
        if(version(root)!=MinecraftProtocol.DATA_VERSION)
            throw new IOException("saved border requires migration before writing its weather override");
        var border=compound(root.children().get("data"),"world border data");
        var raw=border.children().get(SETTINGS);
        var settings=raw==null&&authorized?new CompoundTag(Map.of()):compound(raw,"world border dimension settings");
        if(!settings.children().containsKey("weather")&&!authorized)throw new IOException("missing original weather override");
        var old=settings.children().get("weather");
        var payload=old instanceof CompoundTag c?merge(c,pack(weather)):pack(weather);
        return new Named(doc.name(),replace(root,"data",replace(border,SETTINGS,replace(settings,"weather",payload))));
    }

    private static int version(CompoundTag root)throws IOException {
        var tag=root.children().get("DataVersion");
        if(tag==null)return 1343;
        if(tag instanceof IntTag version)return version.value();
        throw new IOException("invalid weather envelope version");
    }

    private static ByteTag flag(boolean value){return new ByteTag((byte)(value?1:0));}

    private static CompoundTag compound(Tag tag,String what)throws IOException {
        if(tag instanceof CompoundTag c)return c;
        throw new IOException("expected "+what+" compound");
    }

    private static CompoundTag merge(CompoundTag captured,CompoundTag updates){
        var fields=new LinkedHashMap<>(captured.children());
        fields.putAll(updates.children());
        return new CompoundTag(fields);
    }

    private static CompoundTag replace(CompoundTag parent,String key,Tag value){
        var fields=new LinkedHashMap<>(parent.children());
        fields.put(key,value);
        return new CompoundTag(fields);
    }
}
