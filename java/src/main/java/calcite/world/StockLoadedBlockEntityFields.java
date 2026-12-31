package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.*;

/**
 * Native current stock FULL loaded fields of a crafter, end gateway,
 * beacon, vault or jigsaw. No block entity activation, teleport, effect, reward
 * or inventory/structure execution: the physical owner detaches only these fields,
 * before projection, with the raw before-image retained by SavedWorldStart.
 */
final class StockLoadedBlockEntityFields {
    private StockLoadedBlockEntityFields(){}

    private static final List<String> CRAFTER=List.of("disabled_slots"), GATEWAY=List.of("exit_portal");
    private static final List<String> BEACON=List.of("Levels","primary_effect","secondary_effect"), VAULT=List.of("server_data");
    private static final List<String> JIGSAW=List.of("name","target","pool","final_state","joint","placement_priority","selection_priority","components");
    private static final Set<String> JIGSAW_FIELDS=Set.of("id","x","y","z","keepPacked",
            "name","target","pool","final_state","joint","placement_priority","selection_priority","components");

    private static List<String> fields(CompoundTag row){
        var tags=row.children();
        if(!(tags.get("id") instanceof StringTag id))return null;
        return switch(id.value()){
            case "minecraft:crafter" -> tags.get("disabled_slots") instanceof IntArrayTag?CRAFTER:null;
            case "minecraft:end_gateway" -> tags.containsKey("exit_portal")?GATEWAY:null;
            case "minecraft:beacon" -> tags.containsKey("Levels")||tags.containsKey("primary_effect")||tags.containsKey("secondary_effect")?BEACON:null;
            case "minecraft:vault" -> tags.get("server_data") instanceof CompoundTag server
                    &&server.children().containsKey("total_ejections_needed")?VAULT:null;
            case "minecraft:jigsaw" -> JIGSAW_FIELDS.containsAll(tags.keySet())&&
                    (!tags.containsKey("components")||tags.get("components") instanceof CompoundTag components
                            &&components.children().isEmpty())?JIGSAW:null;
            default -> null;
        };
    }

    /** Static stock data only. No jigsaw generation or editor path, and no
     * custom/opaque components, names, pools or final block IDs. The final
     * state text is preserved as the native codec reads it, never executed. */
    private static CompoundTag jigsaw(CompoundTag row,VanillaWorldRegistries registry,int state){
        String text=registry.commandText(state);
        String prefix="minecraft:jigsaw[orientation=";
        if(!text.startsWith(prefix)||!text.endsWith("]"))return row;
        String orientation=text.substring(prefix.length(),text.length()-1);
        var fields=BlockEntitySaveOracle.readCurrentJigsaw(row.children(),
                !orientation.startsWith("up")&&!orientation.startsWith("down"));
        if(fields==null)return row;
        for(String key:List.of("name","target","pool"))
            if(!(fields.get(key) instanceof StringTag id)||!id.value().startsWith("minecraft:"))return row;
        String finalState=((StringTag)fields.get("final_state")).value();
        int props=finalState.indexOf('[');
        String block=props<0?finalState:finalState.substring(0,props);
        if(!block.contains(":"))block="minecraft:"+block;
        if(!block.startsWith("minecraft:")||registry.blockTypeId(block)<0)return row;
        fields.put("components",new CompoundTag(Map.of()));
        return new CompoundTag(fields);
    }

    private static boolean changed(CompoundTag before,CompoundTag after,List<String> keys){
        for(String key:keys)if(!Objects.equals(before.children().get(key),after.children().get(key)))return true;
        return false;
    }

    /** The vault's nested native codec omits one transient field. Keep
     * surviving opaque server tags in their captured physical order. */
    private static Tag orderedValue(CompoundTag row,CompoundTag normalized,String key){
        var value=normalized.children().get(key);
        if(key.equals("server_data")&&value instanceof CompoundTag canonical
                &&row.children().get(key) instanceof CompoundTag prior){
            var nested=new LinkedHashMap<String,Tag>();
            for(String old:prior.children().keySet())if(canonical.children().containsKey(old))
                nested.put(old,canonical.children().get(old));
            canonical.children().forEach(nested::putIfAbsent);
            return new CompoundTag(nested);
        }
        return value;
    }

    private static BlockPos position(CompoundTag row){
        var tags=row.children();
        return tags.get("x") instanceof IntTag x&&tags.get("y") instanceof IntTag y&&tags.get("z") instanceof IntTag z
                ?new BlockPos(x.value(),y.value(),z.value()):null;
    }

    static ChunkNbtDocument canonicalCurrent(ChunkNbtDocument source,SavedChunkFeed.Dimension dim){
        var root=source.tag().children();
        if(!new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1).equals(root.get("DataVersion"))||
                source.status().filter(s->s.equals("minecraft:full")||s.equals("full")).isEmpty()||
                !new IntTag(dim.minSection()).equals(root.get("yPos"))||
                !(root.get("block_entities") instanceof ListTag rows)||rows.elementType()!=10)
            return source;
        List<Tag> next=null;
        Set<BlockPos> duplicates=null;
        Map<Integer,Optional<RuntimePalette>> palettes=null;
        var registry=VanillaWorldRegistries.v26_4_1();
        for(int i=0;i<rows.elements().size();i++){
            if(!(rows.elements().get(i) instanceof CompoundTag row))continue;
            var keys=fields(row);
            if(keys==null)continue;
            // Do not materialize packed rows, infer coordinates or repair a
            // type that does not own the actual saved block at this position.
            var packed=row.children().get("keepPacked");
            if(packed!=null&&!(packed instanceof ByteTag b&&b.value()==0))continue;
            var pos=position(row);
            if(pos==null||!pos.chunk().equals(source.position())||pos.y()<dim.minY()||pos.y()>=dim.maxY())continue;
            // The orientation-dependent jigsaw codec cannot be evaluated
            // until the actual matching saved block palette has been read.
            var normalized=keys==JIGSAW?row:ChunkNbtSnapshot.loadedStockMetadata(row);
            if(keys!=JIGSAW&&!changed(row,normalized,keys))continue;
            if(duplicates==null){
                duplicates=new HashSet<>();
                var seen=new HashSet<BlockPos>();
                for(var candidate:rows.elements())if(candidate instanceof CompoundTag compound){
                    var at=position(compound);
                    if(at!=null&&!seen.add(at))duplicates.add(at);
                }
            }
            if(duplicates.contains(pos))continue;
            if(palettes==null)palettes=new HashMap<>();
            Optional<RuntimePalette> palette;
            try{
                palette=palettes.computeIfAbsent(pos.sectionY(),y->source.section(y)
                        .flatMap(s->s.palette(RuntimePalette.Kind.BLOCK_STATES,registry.blockStates())));
            }catch(IllegalArgumentException malformed){
                // Strict terrain loading/recovery still owns structural errors.
                return source;
            }
            if(palette.isEmpty())continue;
            int state=palette.orElseThrow().get(pos.x()&15,pos.y()&15,pos.z()&15);
            if(!BlockEntityStates.hasBlockEntity(state)||
                    registry.blockType(state)!=registry.blockTypeId(((StringTag)row.children().get("id")).value()))continue;
            if(keys==JIGSAW){
                normalized=jigsaw(row,registry,state);
                if(!changed(row,normalized,keys))continue;
            }
            // Preserve all other fields (including opaque extension payloads
            // and their ordering) rather than writing the whole oracle result.
            var fields=new LinkedHashMap<>(row.children());
            for(String key:keys){
                var value=orderedValue(row,normalized,key);
                if(Objects.equals(row.children().get(key),value))continue;
                if(value==null)fields.remove(key);else fields.put(key,value);
            }
            if(next==null)next=new ArrayList<>(rows.elements());
            next.set(i,new CompoundTag(fields));
        }
        if(next==null)return source;
        var fields=new LinkedHashMap<>(root);
        fields.put("block_entities",new ListTag(10,next));
        return source.withTag(new CompoundTag(fields));
    }
}
