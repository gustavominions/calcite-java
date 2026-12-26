package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.*;

/**
 * CAL-747 current stock FULL loaded fields of a crafter or end gateway.
 * No block entity construction, activation, teleport or inventory writes:
 * the physical owner detaches only the native field, before projection and
 * with its raw before-image retained by SavedWorldStart.
 */
final class StockLoadedBlockEntityFields {
    private StockLoadedBlockEntityFields(){}

    private static String field(CompoundTag row){
        if(!(row.children().get("id") instanceof StringTag id))return null;
        if(id.value().equals("minecraft:crafter")&&row.children().get("disabled_slots") instanceof IntArrayTag)
            return "disabled_slots";
        if(id.value().equals("minecraft:end_gateway")&&row.children().containsKey("exit_portal"))
            return "exit_portal";
        return null;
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
            String key=field(row);
            if(key==null)continue;
            // Do not materialize packed rows, infer coordinates or repair a
            // type that does not own the actual saved block at this position.
            var packed=row.children().get("keepPacked");
            if(packed!=null&&!(packed instanceof ByteTag b&&b.value()==0))continue;
            var pos=position(row);
            if(pos==null||!pos.chunk().equals(source.position())||pos.y()<dim.minY()||pos.y()>=dim.maxY())continue;
            var normalized=ChunkNbtSnapshot.loadedCrafterGateway(row);
            var value=normalized.children().get(key);
            if(Objects.equals(row.children().get(key),value))continue;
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
            if(value==null)fields.remove(key);else fields.put(key,value);
            if(next==null)next=new ArrayList<>(rows.elements());
            next.set(i,new CompoundTag(fields));
        }
        if(next==null)return source;
        var fields=new LinkedHashMap<>(root);
        fields.put("block_entities",new ListTag(10,next));
        return source.withTag(new CompoundTag(fields));
    }
}
