package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** CAL-1778: canonical NBT of saved template starts, as their piece loaders write them. */
final class SavedTemplateStarts {
    private static final Set<String> TEMPLATES=Set.of("iglu","nefos","ecp","wmp","shipwreck","orp","rupo");
    private SavedTemplateStarts(){}

    static ChunkNbtDocument reload(ChunkNbtDocument document,SavedTemplateGeometry geometry) {
        var fields=document.tag().children();
        if(!(fields.get("structures") instanceof CompoundTag structures)
                ||!(structures.children().get("starts") instanceof CompoundTag starts))return document;
        LinkedHashMap<String,Tag> rebuilt=null;
        for(var e:starts.children().entrySet()){
            // Stay within the known stock starts, with their own canonical key.
            // Do not erase custom registry entries or an unresolved mixed start.
            if(!e.getKey().equals(SavedStructureIndex.stock(e.getKey()))
                    ||!(e.getValue() instanceof CompoundTag saved))continue;
            var next=start(document.position(),saved,geometry);
            if(next==null||next.equals(saved))continue;
            if(rebuilt==null)rebuilt=new LinkedHashMap<>(starts.children());
            rebuilt.put(e.getKey(),next);
        }
        if(rebuilt==null)return document;
        var changed=new LinkedHashMap<>(structures.children());changed.put("starts",new CompoundTag(rebuilt));
        var root=new LinkedHashMap<>(fields);root.put("structures",new CompoundTag(changed));
        return document.withTag(new CompoundTag(root));
    }

    private static CompoundTag start(ChunkPos at,CompoundTag saved,SavedTemplateGeometry geometry) {
        var fields=saved.children();
        if(!(fields.get("Children") instanceof ListTag pieces)||pieces.elements().isEmpty())return null;
        var children=new ArrayList<Tag>(pieces.elements().size());
        for(var raw:pieces.elements()){
            if(!(raw instanceof CompoundTag piece))return null;
            var normalized=piece(piece.children(),geometry);
            // The complete native reader can discard failed pieces and reconstruct
            // monuments. Until those owners are ported, keep such starts intact.
            if(normalized==null)return null;
            children.add(normalized);
        }
        var result=new HashMap<String,Tag>();
        result.put("ChunkX",new IntTag(at.x()));result.put("ChunkZ",new IntTag(at.z()));
        result.put("references",new IntTag(integer(fields,"references")));
        result.put("Children",new ListTag(10,children));
        return new CompoundTag(result);
    }

    private static CompoundTag piece(Map<String,Tag> source,SavedTemplateGeometry geometry) {
        String kind=SavedStructureIndex.pieceKind(SavedStructureIndex.text(source,"id"));
        if(kind==null||!TEMPLATES.contains(kind)&&!kind.equals("jigsaw")
                ||!SavedStructureIndex.fieldsLoad(kind,source)
                ||kind.equals("jigsaw")&&!ordinaryElement(source.get("pool_element"))
                ||new BlockEntitySaveOracle.Reader(source).vector("BB",6)==null)return null;
        var box=geometry.loadedBox(kind,source);
        if(box==null)return null; // unavailable or older unresolved template
        var out=new HashMap<String,Tag>();
        out.put("id",new StringTag("minecraft:"+kind));
        out.put("BB",new IntArrayTag(new int[]{box.minX(),box.minY(),box.minZ(),box.maxX(),box.maxY(),box.maxZ()}));
        int direction=integer(source,"O");
        out.put("O",new IntTag(kind.equals("jigsaw")?(direction==-1?-1:Math.abs(direction%4)):2));
        putInts(out,source,"GD");
        if(kind.equals("jigsaw")) {
            putInts(out,source,"PosX","PosY","PosZ","ground_level_delta");
            out.put("pool_element",source.get("pool_element")); // native keeps the validated original element
            putText(out,source,"rotation");
            var junctions=new ArrayList<Tag>();
            if(source.get("junctions") instanceof ListTag list)for(var row:list.elements()){
                if(!(row instanceof CompoundTag c))continue;
                var j=new HashMap<String,Tag>();
                for(String name:List.of("source_x","source_ground_y","source_z","delta_y")){
                    var n=BlockEntitySaveOracle.number(c.children().get(name));
                    j.put(name,new IntTag(n==null?0:n.intValue())); // codec gets Number.intValue, not floor
                }
                j.put("dest_proj",new StringTag("rigid".equals(SavedStructureIndex.text(c.children(),"dest_proj"))
                        ?"rigid":"terrain_matching"));
                junctions.add(new CompoundTag(j));
            }
            out.put("junctions",new ListTag(junctions.isEmpty()?0:10,junctions));
            if("ignore_waterlogging".equals(SavedStructureIndex.text(source,"liquid_settings")))
                out.put("liquid_settings",new StringTag("ignore_waterlogging"));
            return new CompoundTag(out);
        }
        putInts(out,source,"TPX","TPY","TPZ");
        putText(out,source,"Template");
        switch(kind){
            case "iglu","nefos" -> putText(out,source,"Rot");
            case "ecp" -> {putText(out,source,"Rot");putFlags(out,source,"OW");}
            case "wmp" -> putText(out,source,"Rot","Mi");
            case "shipwreck" -> {
                putFlags(out,source,"isBeached");putText(out,source,"Rot");putFlags(out,source,"height_adjusted");
            }
            case "orp" -> {
                putText(out,source,"Rot");out.put("Integrity",floating(source,"Integrity"));
                putText(out,source,"BiomeType");putFlags(out,source,"IsLarge");
            }
            case "rupo" -> {
                putText(out,source,"Rotation","Mirror","VerticalPlacement");
                var props=((CompoundTag)source.get("Properties")).children();
                var p=new HashMap<String,Tag>();
                for(String flag:List.of("cold","mossiness","air_pocket","overgrown","vines","replace_with_blackstone")){
                    var n=BlockEntitySaveOracle.number(props.get(flag));
                    p.put(flag,flag.equals("mossiness")?floating(props,flag):BlockEntitySaveOracle.flag(n!=null&&n.doubleValue()!=0));
                }
                out.put("Properties",new CompoundTag(p));
            }
            default -> {}
        }
        return new CompoundTag(out);
    }

    // Inline processors and custom density constraints need their full codecs
    // before the saved loader can safely discard or canonicalize a piece.
    private static boolean ordinaryElement(Tag element) {
        if(!(element instanceof CompoundTag row))return false;
        var fields=row.children();
        String kind=BlockEntitySaveOracle.parseId(SavedStructureIndex.text(fields,"element_type")).id();
        if(kind==null||fields.containsKey("corner_constraint"))return false;
        return switch(kind){
            case "minecraft:empty_pool_element" -> true;
            case "minecraft:single_pool_element","minecraft:legacy_single_pool_element" ->
                    fields.get("processors") instanceof StringTag id&&BlockEntitySaveOracle.parseId(id.value()).id()!=null;
            case "minecraft:feature_pool_element" -> fields.get("feature") instanceof StringTag id
                    &&BlockEntitySaveOracle.parseId(id.value()).id()!=null;
            case "minecraft:list_pool_element" -> fields.get("elements") instanceof ListTag children
                    &&!children.elements().isEmpty()&&children.elements().stream().allMatch(SavedTemplateStarts::ordinaryElement);
            default -> false;
        };
    }

    // NumericTag.getIntOr rounds a floating value down; DFU's codec int does not.
    static int integer(Map<String,Tag> fields,String key) {
        var n=BlockEntitySaveOracle.number(fields.get(key));
        if(n==null)return 0;
        return n instanceof Float||n instanceof Double?(int)Math.floor(n.doubleValue()):n.intValue();
    }
    private static void putInts(Map<String,Tag> out,Map<String,Tag> src,String... keys) {
        for(String key:keys)out.put(key,new IntTag(integer(src,key)));
    }
    private static void putText(Map<String,Tag> out,Map<String,Tag> src,String... keys) {
        for(String key:keys)out.put(key,new StringTag(SavedStructureIndex.text(src,key)));
    }
    private static void putFlags(Map<String,Tag> out,Map<String,Tag> src,String... keys) {
        for(String key:keys){
            var n=BlockEntitySaveOracle.number(src.get(key));
            boolean flag=n!=null&&(n instanceof Float||n instanceof Double
                    ?(byte)Math.clamp(Math.floor(n.doubleValue()),-128,127)!=0:n.byteValue()!=0);
            out.put(key,BlockEntitySaveOracle.flag(flag));
        }
    }
    private static FloatTag floating(Map<String,Tag> source,String key) {
        var n=BlockEntitySaveOracle.number(source.get(key));
        float f=n==null?0:n.floatValue();
        return new FloatTag(f==0f?0f:f);
    }
}
