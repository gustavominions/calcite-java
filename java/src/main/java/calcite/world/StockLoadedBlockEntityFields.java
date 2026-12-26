package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.*;

/**
 * Native current stock FULL loaded fields of a crafter, end gateway,
 * beacon or vault. No block entity activation, teleport, effect, reward
 * or inventory execution: the physical owner detaches only these fields,
 * before projection, with the raw before-image retained by SavedWorldStart.
 */
final class StockLoadedBlockEntityFields {
    private StockLoadedBlockEntityFields(){}

    private static final List<String> CRAFTER=List.of("disabled_slots"), GATEWAY=List.of("exit_portal");
    private static final List<String> BEACON=List.of("Levels","primary_effect","secondary_effect"), VAULT=List.of("server_data");

    private static List<String> fields(CompoundTag row){
        var tags=row.children();
        if(!(tags.get("id") instanceof StringTag id))return null;
        return switch(id.value()){
            case "minecraft:crafter" -> tags.get("disabled_slots") instanceof IntArrayTag?CRAFTER:null;
            case "minecraft:end_gateway" -> tags.containsKey("exit_portal")?GATEWAY:null;
            case "minecraft:beacon" -> tags.containsKey("Levels")||tags.containsKey("primary_effect")||tags.containsKey("secondary_effect")?BEACON:null;
            case "minecraft:vault" -> tags.get("server_data") instanceof CompoundTag server
                    &&server.children().containsKey("total_ejections_needed")?VAULT:null;
            default -> null;
        };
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
            var normalized=ChunkNbtSnapshot.loadedStockMetadata(row);
            boolean changed=false;
            for(String key:keys)if(!Objects.equals(row.children().get(key),normalized.children().get(key))){
                changed=true;break;
            }
            if(!changed)continue;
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
