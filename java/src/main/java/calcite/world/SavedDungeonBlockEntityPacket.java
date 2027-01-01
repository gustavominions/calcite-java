package calcite.world;

import calcite.wire.NbtCodec.*;
import calcite.world.FeatureRegion.Pos;
import java.util.*;

/** The ordinary cold FULL projection of the already-supported real dungeon
 * rows. Native block_entity_map rebuilds a fresh pending JavaHashMap and
 * then a fastutil OpenHashMap; native own_of rebuilds a fresh filtered
 * JavaHashMap. This order belongs only to the verified packet source, not
 * to the physical block-entity list or to the generator's live map history. */
final class SavedDungeonBlockEntityPacket {
    private SavedDungeonBlockEntityPacket(){}
    private static final Set<String> CHEST=Set.of("LootTable","components","id","x","y","z","keepPacked");
    private static final Set<String> SPAWNER=Set.of("components","id","x","y","z","keepPacked","Delay","MinSpawnDelay","MaxSpawnDelay",
            "SpawnCount","MaxNearbyEntities","RequiredPlayerRange","SpawnRange","SpawnPotentials","SpawnData");
    private static final List<String> SHORTS=List.of("Delay","MinSpawnDelay","MaxSpawnDelay","SpawnCount","MaxNearbyEntities","RequiredPlayerRange","SpawnRange");
    private static final Set<String> NOT_UPDATE=Set.of("id","x","y","z","keepPacked","components","SpawnPotentials");
    private static final CompoundTag EMPTY=new CompoundTag(Map.of());

    static List<ChunkPacket.BlockEntity> project(ChunkPos chunk,WorldChunk world,Tag packed,List<ChunkPacket.BlockEntity> original){
        if(!(packed instanceof ListTag list)||list.elementType()!=10||list.elements().isEmpty()||original.size()!=list.elements().size())return original;
        var registry=VanillaWorldRegistries.v26_4_1();
        var pending=new GeneratedBlockEntityOrder.PendingPositions();
        var byPlace=new HashMap<Pos,ChunkPacket.BlockEntity>();
        for(int i=0;i<list.elements().size();i++){
            if(!(list.elements().get(i) instanceof CompoundTag tag))return original;
            var f=tag.children();
            if(!(f.get("x") instanceof IntTag x)||!(f.get("y") instanceof IntTag y)||!(f.get("z") instanceof IntTag z)||
                    !(f.get("id") instanceof StringTag kind)||!new ByteTag((byte)0).equals(f.get("keepPacked"))||!EMPTY.equals(f.get("components"))||
                    (x.value()>>4)!=chunk.x()||(z.value()>>4)!=chunk.z()||y.value()<world.minY()||y.value()>=world.maxYExclusive())return original;
            var at=new Pos(x.value(),y.value(),z.value());
            var sent=original.get(i);
            if(sent.x()!=(at.x()&15)||sent.y()!=at.y()||sent.z()!=(at.z()&15)||sent.kind()!=registry.blockEntityType(kind.value())||
                    !kind.value().equals(StockTemplateBlockEntities.typeForStockBlock(registry.blockType(world.block(at.x()&15,at.y(),at.z()&15)))))return original;
            if(kind.value().equals("minecraft:chest")){
                if(!f.keySet().containsAll(CHEST)||!new StringTag("minecraft:chests/simple_dungeon").equals(f.get("LootTable"))||
                        f.size()!=CHEST.size()&&!(f.size()==CHEST.size()+1&&f.get("LootTableSeed") instanceof LongTag)||sent.data()!=null)return original;
            }else if(kind.value().equals("minecraft:mob_spawner")){
                if(!f.keySet().equals(SPAWNER)||!(f.get("SpawnPotentials") instanceof ListTag potentials)||!potentials.elements().isEmpty()||
                        !(f.get("SpawnData") instanceof CompoundTag spawn)||!spawn.children().keySet().equals(Set.of("entity"))||
                        !(spawn.children().get("entity") instanceof CompoundTag mob)||!mob.children().keySet().equals(Set.of("id"))||
                        !(mob.children().get("id") instanceof StringTag))return original;
                for(var field:SHORTS)if(!(f.get(field) instanceof ShortTag))return original;
                // NBT read inserts saved fields in the default JavaHashMap;
                // own_of then walks that map and inserts into another default
                // JavaHashMap. Never copy its physical NBT's insertion order
                // directly into the update. The nested spawn entity is opaque.
                var read=new HashMap<String,Tag>();f.forEach(read::put);
                var update=new HashMap<String,Tag>();
                read.forEach((key,value)->{if(!NOT_UPDATE.contains(key))update.put(key,value);});
                var body=new CompoundTag(update);
                if(!body.equals(sent.data()))return original; // don't undo a caller's filtered/subset projection
                sent=new ChunkPacket.BlockEntity(sent.packedXz(),sent.y(),sent.kind(),body);
            }else return original;
            if(byPlace.putIfAbsent(at,sent)!=null)return original;
            pending.put(at);
        }
        // The stored FULL has no generator map_order. Native cold
        // block_entity_map walks its pending map, inserts into the open
        // table and enumerates the latter; neither key/coordinate sorting
        // nor the physical save list is its iterator order.
        var real=new GeneratedBlockEntityOrder.RealPositions();
        for(var at:pending.order())real.put(at);
        return real.order().stream().map(byPlace::get).toList();
    }
}
