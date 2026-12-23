package calcite.world;

import calcite.data.JsonReader;
import calcite.data.ProgressJson;
import calcite.wire.NbtCodec.Tag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** CAL-3108: FlatLevelGeneratorSettings codec with JsonOps and NbtOps diagnostics. */
final class FlatSettingsCodec {
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private FlatSettingsCodec() {}

    record Definition(List<FlatWorldSettings.Layer> layers,String biome,Object overrides,boolean features,boolean lakes) {
        Definition { layers=List.copyOf(layers); }
    }
    record Read(Optional<Definition> settings,List<String> errors,boolean unknownBiome) {
        Read { errors=List.copyOf(errors); }
        FlatWorldSettings requireSettings() {
            if(unknownBiome&&settings.isPresent())
                System.getLogger(FlatWorldSettings.class.getName()).log(System.Logger.Level.ERROR,"Unknown biome, defaulting to plains");
            // The native decoder exposes partial results; do not use a partially read
            // persisted generator under the Java world's exclusive save lease.
            if(settings.isEmpty()||!errors.isEmpty())throw new InvalidFlatSettings(String.join("; ",errors));
            var spec=settings.orElseThrow();
            return new FlatWorldSettings(spec.layers(),spec.biome(),spec.overrides(),spec.features(),spec.lakes());
        }
    }
    static final class InvalidFlatSettings extends IllegalArgumentException {
        private static final long serialVersionUID=1L;
        InvalidFlatSettings(String message){super(message);}
    }
    static Read json(Object value){return read(value,false);}
    static Read saved(Tag value){return read(value,true);}

    private static Read read(Object raw,boolean saved) {
        var map=map(raw);
        if(map==null)return new Read(Optional.empty(),List.of(notMap(raw,saved)),false);
        var errors=new ArrayList<String>();
        var layers=new ArrayList<FlatWorldSettings.Layer>();
        boolean listed=false;
        if(!map.containsKey("layers"))errors.add(noKey("layers",raw,saved));
        else {
            var given=map.get("layers");
            var items=list(given);
            if(items==null)errors.add("Not a "+(saved?"list":"json array")+": "+shown(given,saved));
            else {
                listed=true;
                for(var item:items)readLayer(item,saved,layers,errors);
            }
        }
        boolean lakes=flag(map,"lakes",saved,errors),features=flag(map,"features",saved,errors);
        if(!listed)return new Read(Optional.empty(),errors,false);
        String biome=string(map.get("biome"));
        String name=biome==null?null:BlockEntitySaveOracle.parseId(biome).id();
        boolean unknown=true;
        if(name!=null)try {REG.biomes().decode(new StringTag(name));unknown=false;}
        catch(IllegalArgumentException invalid) { /* lenient biome field */ }
        if(unknown)name="minecraft:plains";
        long total=0;
        for(var layer:layers)total+=layer.height();
        if(total>FlatWorldSettings.MAX_HEIGHT)errors.add("Sum of layer heights is > "+FlatWorldSettings.MAX_HEIGHT);
        var result=new Definition(layers,name,jsonValue(map.get("structure_overrides")),features,lakes);
        return new Read(Optional.of(result),errors,unknown);
    }

    private static void readLayer(Object raw,boolean saved,List<FlatWorldSettings.Layer> rows,List<String> errors) {
        var info=map(raw);
        if(info==null){errors.add(notMap(raw,saved));return;}
        var problems=new ArrayList<String>(2);
        int n=0;String block=null;
        if(!info.containsKey("height"))problems.add(noKey("height",raw,saved));
        else {
            var height=info.get("height");
            var number=integer(height);
            if(number==null)problems.add(notA("number",height,saved));
            else if(number<0||number>FlatWorldSettings.MAX_HEIGHT)
                problems.add("Value "+number+" outside of range [0:"+FlatWorldSettings.MAX_HEIGHT+"]");
            else n=number;
        }
        if(!info.containsKey("block"))problems.add(noKey("block",raw,saved));
        else {
            var value=info.get("block");
            String name=string(value);
            if(name==null)problems.add(notA("string",value,saved));
            else {
                var id=BlockEntitySaveOracle.parseId(name);
                if(id.error()!=null)problems.add("Not a valid resource location: "+name+" "+id.error());
                else if(REG.blockTypeId(id.id())<0)
                    problems.add("Unknown registry key in ResourceKey[minecraft:root / minecraft:block]: "+id.id());
                else block=id.id();
            }
        }
        if(problems.isEmpty())rows.add(new FlatWorldSettings.Layer(n,block));
        else errors.add(String.join("; ",problems));
    }

    private static boolean flag(Map<?,?> root,String key,boolean saved,List<String> errors) {
        if(!root.containsKey(key))return false;
        var value=root.get(key);
        if(!saved&&value instanceof Boolean b)return b;
        if(saved){
            var number=integer(value);
            if(number!=null)return (number&255)!=0;
        }
        errors.add(notA(saved?"number":"boolean",value,saved));
        return false;
    }

    private static Map<?,?> map(Object raw) {
        return raw instanceof CompoundTag compound?compound.children():raw instanceof Map<?,?> m?m:null;
    }
    private static List<?> list(Object raw) {
        return raw instanceof Tag tag?ChunkSidecarNbt.elements(tag):raw instanceof List<?> items?items:null;
    }
    private static String string(Object value) {
        return value instanceof StringTag tag?tag.value():value instanceof String s?s:null;
    }
    private static Integer integer(Object value) {
        if(value instanceof Tag tag)value=ChunkSidecarNbt.number(tag);
        String text=value instanceof JsonReader.NumberToken n?n.text():value instanceof Number n?n.toString():null;
        if(text==null)return null;
        try{
            // Gson's integer takes the truncated whole part's low 32 bits. A
            // huge exponent need not construct a gigantic temporary BigInteger.
            var n=new BigDecimal(text);
            if(n.scale()<=-32||n.scale()>n.precision())return 0;
            return n.intValue();
        }catch(NumberFormatException|ArithmeticException invalid){return null;}
    }

    private static String noKey(String key,Object value,boolean saved) {
        return "No key "+key+" in MapLike["+shown(value,saved)+"]";
    }
    private static String notMap(Object value,boolean saved) {
        return "Not a "+(saved?"map":"JSON object")+": "+shown(value,saved);
    }
    private static String notA(String kind,Object raw,boolean saved) {
        return "Not a "+kind+(saved?"":": "+shown(raw,false));
    }
    private static String shown(Object raw,boolean saved) {
        return saved?raw instanceof Tag tag?CommandSnbtPrefix.print(tag):"END":ProgressJson.encode(jsonValue(raw),false);
    }
    private static Object jsonValue(Object raw) {
        if(raw instanceof StringTag s)return s.value();
        if(raw instanceof Tag t&&ChunkSidecarNbt.number(t)!=null)
            return new JsonReader.NumberToken(ChunkSidecarNbt.number(t).toString());
        if(raw instanceof Number n)return new JsonReader.NumberToken(n.toString());
        var map=map(raw);
        if(map!=null){
            var out=new LinkedHashMap<String,Object>();
            map.forEach((k,v)->out.put((String)k,jsonValue(v)));
            return out;
        }
        var list=list(raw);
        if(list!=null)return list.stream().map(FlatSettingsCodec::jsonValue).toList();
        return raw instanceof Tag?null:raw;
    }
}
