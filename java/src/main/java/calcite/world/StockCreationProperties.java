package calcite.world;

import calcite.config.OrderedProperties;
import calcite.data.JsonReader;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

/** Stock new-world properties only. Saved generators are never rebuilt from properties. */
record StockCreationProperties(long seed,boolean flat,CompoundTag settings) {
    static StockCreationProperties decode(OrderedProperties p,boolean bonus,Path assets,VerifiedVanillaBundle bundle)throws IOException {
        String seedText=Objects.toString(p.get("level-seed"),"").trim();
        long seed;
        if(seedText.isEmpty())seed=new java.security.SecureRandom().nextLong();
        else try{seed=Long.parseLong(seedText);}catch(NumberFormatException text){seed=seedText.hashCode();}
        String type=Objects.toString(p.get("level-type"),"minecraft:normal");
        // ServerProperties.from lowercases level-type before resolving the
        // seven stock presets. Keep the existing unsupported/pack policy
        // for names that are not one of those authenticated built-ins.
        var normalized=BlockEntitySaveOracle.parseId(type.toLowerCase(Locale.ROOT));
        var parsed=normalized.error()==null&&StockWorldInitializer.STOCK_PRESETS.contains(normalized.id())
                ?normalized:BlockEntitySaveOracle.parseId(type);
        String preset=parsed.error()==null?parsed.id():null;
        if(preset!=null&&!preset.startsWith("minecraft:"))
            throw new IOException("unsupported pack creation preset: "+type);
        if(preset==null||!StockWorldInitializer.STOCK_PRESETS.contains(preset)){
            System.err.println("Failed to parse level-type "+type+", defaulting to minecraft:normal");
            preset="minecraft:normal";
        }
        boolean flat=preset.equals("minecraft:flat")||preset.equals("minecraft:flat_all_dimensions");
        boolean structures=Boolean.parseBoolean(Objects.toString(p.get("generate-structures"),"true"));
        CompoundTag custom=null;
        if(preset.equals("minecraft:flat")){
            var raw=JsonReader.parseFirstDocument(Objects.toString(p.get("generator-settings"),"{}"))
                    .map(JsonReader.FirstValue::value).orElse(null);
            if(!(raw instanceof Map<?,?> map))throw new IOException("generator-settings must be a JSON object");
            FlatSettingsCodec.Definition spec;
            if(map.isEmpty())spec=new FlatSettingsCodec.Definition(List.of(new FlatWorldSettings.Layer(1,"minecraft:bedrock"),
                    new FlatWorldSettings.Layer(2,"minecraft:dirt"),new FlatWorldSettings.Layer(1,"minecraft:grass_block")),
                    "minecraft:plains",List.of("minecraft:strongholds","minecraft:villages"),false,false);
            else{
                var decoded=FlatSettingsCodec.json(raw);
                if(decoded.settings().isEmpty()||!decoded.errors().isEmpty())
                    throw new IOException("invalid flat generator-settings: "+String.join("; ",decoded.errors()));
                if(decoded.unknownBiome())System.err.println("Unknown biome, defaulting to plains");
                spec=decoded.settings().orElseThrow();
            }
            var fields=new HashMap<String,Tag>();
            if(spec.overrides()!=null){
                Tag resolved;
                if(map.isEmpty())resolved=new ListTag(8,List.of(new StringTag("minecraft:strongholds"),new StringTag("minecraft:villages")));
                else if(spec.overrides() instanceof List<?> empty && empty.isEmpty())resolved=new ListTag(0,List.of());
                else resolved=resolve(spec.overrides(),StructureAssets.open(assets.resolve("structures.json.gz"),bundle));
                if(resolved!=null)fields.put("structure_overrides",resolved);
            }
            var layers=new ArrayList<Tag>();
            for(var layer:spec.layers()){
                var row=new HashMap<String,Tag>();row.put("height",new IntTag(layer.height()));row.put("block",new StringTag(layer.block()));
                layers.add(new CompoundTag(row));
            }
            fields.put("layers",new ListTag(layers.isEmpty()?0:10,layers));fields.put("lakes",new ByteTag((byte)(spec.lakes()?1:0)));
            fields.put("features",new ByteTag((byte)(spec.features()?1:0)));fields.put("biome",new StringTag(spec.biome()));
            custom=new CompoundTag(fields);
        }
        return new StockCreationProperties(seed,flat,
                StockWorldInitializer.presetSettings(seed,preset,bonus,structures,custom));
    }
    // FlatSettings.decoded_in: one invalid member discards the entire lenient
    // override, not just the missing set. Singleton direct holders save as strings.
    private static Tag resolve(Object raw,StructureAssets assets){
        if(raw instanceof String tag&&tag.startsWith("#")){
            var id=BlockEntitySaveOracle.parseId(tag.substring(1));
            if(id.error()!=null)return null;
            try{assets.setTag(id.id());return new StringTag("#"+id.id());}
            catch(IllegalArgumentException missing){return null;}
        }
        List<?> values=raw instanceof String?List.of(raw):raw instanceof List<?> l?l:List.of();
        if(values.isEmpty())return null;
        var ids=new ArrayList<Tag>(values.size());
        for(Object value:values){
            if(!(value instanceof String name))return null;
            var id=BlockEntitySaveOracle.parseId(name);
            if(id.error()!=null||assets.sets().stream().noneMatch(set->set.name().equals(id.id())))return null;
            ids.add(new StringTag(id.id()));
        }
        return ids.size()==1?ids.getFirst():new ListTag(8,ids);
    }
}
