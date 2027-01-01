package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.*;

/** The saved body read by an ordinary stock READ job. The narrow admitted
 * typed subset has no pending activation, copied foreign state or live writer. */
final class RetainedStockWhole {
    final ChunkNbtDocument doc;
    final List<CompoundTag> packed;
    private RetainedStockWhole(ChunkNbtDocument doc,List<CompoundTag> rows){
        this.doc=doc;packed=List.copyOf(rows);
    }
    static RetainedStockWhole read(ChunkNbtDocument doc,NoiseTerrain.Level level){
        var f=doc.tag().children();
        if(!(f.get("block_entities") instanceof ListTag rows)||(rows.elementType()!=0&&rows.elementType()!=10)||rows.elements().size()>1024)return null;
        if(!LegacyProtoCompletion.ordinaryRetainedReadShape(doc,new SavedChunkFeed.Dimension(level.minY(),level.height()/16,true)))return null;
        var accepted=new ArrayList<CompoundTag>();var places=new HashSet<FeatureRegion.Pos>();
        var registry=VanillaWorldRegistries.v26_4_1().blockStates();
        var palettes=new HashMap<Integer,RuntimePalette>();
        for(var value:rows.elements()){
            if(!(value instanceof CompoundTag row))return null;
            var r=row.children();
            if(!(r.get("x") instanceof IntTag x)||!(r.get("y") instanceof IntTag y)||!(r.get("z") instanceof IntTag z)
                    ||x.value()>>4!=doc.position().x()||z.value()>>4!=doc.position().z()||y.value()<level.minY()||y.value()>=level.topExclusive()
                    ||!new ByteTag((byte)0).equals(r.get("keepPacked"))||!new CompoundTag(Map.of()).equals(r.get("components"))
                    ||!(r.get("id") instanceof StringTag id)||!places.add(new FeatureRegion.Pos(x.value(),y.value(),z.value())))return null;
            var p=palettes.computeIfAbsent(y.value()>>4,sy->doc.section(sy).flatMap(s->s.palette(RuntimePalette.Kind.BLOCK_STATES,registry)).orElse(null));
            if(p==null)return null;
            var block=FeatureFacts.block(p.get(x.value()&15,y.value()&15,z.value()&15));
            if(id.value().equals("minecraft:chest")&&block.equals("minecraft:chest")){
                var required=Set.of("id","x","y","z","keepPacked","components","LootTable");
                if(!r.keySet().containsAll(required)||!new StringTag("minecraft:chests/simple_dungeon").equals(r.get("LootTable"))
                        ||r.size()!=required.size()&&!(r.size()==required.size()+1&&r.get("LootTableSeed") instanceof LongTag))return null;
            }else if(id.value().equals("minecraft:mob_spawner")&&block.equals("minecraft:spawner")){
                if(!r.keySet().equals(Set.of("id","x","y","z","keepPacked","components","Delay","MinSpawnDelay","MaxSpawnDelay","SpawnCount",
                        "MaxNearbyEntities","RequiredPlayerRange","SpawnRange","SpawnData","SpawnPotentials")))return null;
                if(!new ShortTag((short)20).equals(r.get("Delay"))||!new ShortTag((short)200).equals(r.get("MinSpawnDelay"))
                        ||!new ShortTag((short)800).equals(r.get("MaxSpawnDelay"))||!new ShortTag((short)4).equals(r.get("SpawnCount"))
                        ||!new ShortTag((short)6).equals(r.get("MaxNearbyEntities"))||!new ShortTag((short)16).equals(r.get("RequiredPlayerRange"))
                        ||!new ShortTag((short)4).equals(r.get("SpawnRange"))||!new ListTag(0,List.of()).equals(r.get("SpawnPotentials")))return null;
                if(!(r.get("SpawnData") instanceof CompoundTag spawn)||!spawn.children().keySet().equals(Set.of("entity"))
                        ||!(spawn.children().get("entity") instanceof CompoundTag entity)||!entity.children().keySet().equals(Set.of("id"))
                        ||!(entity.children().get("id") instanceof StringTag mob)
                        ||!Set.of("minecraft:zombie","minecraft:skeleton","minecraft:spider").contains(mob.value()))return null;
            }else return null;
            accepted.add(row);
        }
        return new RetainedStockWhole(doc,accepted);
    }
    void install(FeatureRegion.Chunk body){
        body.restoreStructuredFullImposter(doc);body.retainedWhole=true;
        for(var row:packed)body.putRetainedPacked(row);
    }
}
