package calcite.runtime;

import calcite.wire.NbtCodec.*;
import calcite.wire.ProtocolException;
import calcite.world.BlockPos;
import calcite.world.ChunkNbtDocument;
import calcite.world.LiveChunkEditor;
import calcite.world.RuntimePalette;
import calcite.world.VanillaWorldRegistries;
import calcite.world.SavedChunkFeed;
import calcite.world.StockItemData;

import java.util.*;

/**
 * Detached preparation of a held canonical stock chest's nonzero saved seed.
 * No caller-supplied table, RNG, registry, luck or world sequence. This is not
 * a live-menu authorization or a commit API. A storage owner must still prove
 * the exact original bytes and perform its durable publication.
 */
final class StockPendingChestPreparation {
    record Result(ChunkNbtDocument before,ChunkNbtDocument after,StockContainerLootFill.Result fill){}
    private static final Set<String> FIELDS=Set.of("id","x","y","z","LootTable","LootTableSeed","components","keepPacked");
    private StockPendingChestPreparation(){}
    static Optional<Result> prepare(StockBlockLoot loot,SavedChunkFeed.StoredColumn held,BlockPos at)throws ProtocolException{
        return prepare(loot,held,at,false);
    }
    /** The live caller must still prove and publish the held source. */
    static Optional<Result> prepareLive(StockBlockLoot loot,SavedChunkFeed.StoredColumn held,BlockPos at)throws ProtocolException{
        return prepare(loot,held,at,true);
    }
    private static Optional<Result> prepare(StockBlockLoot loot,SavedChunkFeed.StoredColumn held,BlockPos at,boolean live)throws ProtocolException{
        var doc=held.document();
        if(!doc.position().equals(at.chunk())||!doc.status().orElse("").equals("minecraft:full")||
                !new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1).equals(doc.tag().children().get("DataVersion"))||
                at.y()<held.world().minY()||at.y()>=held.world().maxYExclusive())return Optional.empty();
        int state=held.world().block(at.x()&15,at.y(),at.z()&15);
        if(!"minecraft:chest".equals(LiveChunkEditor.countedId(state))||!LiveChunkEditor.cloneContainerState(state)||!persistedStateAgrees(doc,at,state))return Optional.empty();
        if(!(doc.tag().children().get("block_entities") instanceof ListTag rows))return Optional.empty();
        int index=-1;
        CompoundTag source=null;
        for(int i=0;i<rows.elements().size();i++)if(rows.elements().get(i) instanceof CompoundTag row&&samePosition(row,at)){
            if(index>=0)return Optional.empty();
            index=i;source=row;
        }
        if(source==null)return Optional.empty();
        var m=source.children();
        if(!FIELDS.containsAll(m.keySet())||!new StringTag("minecraft:chest").equals(m.get("id"))||
                !(m.get("LootTable") instanceof StringTag authored)||!(m.get("LootTableSeed") instanceof LongTag seed)||seed.value()==0||
                m.containsKey("keepPacked")&&!new ByteTag((byte)0).equals(m.get("keepPacked"))||
                m.containsKey("components")&&(!(m.get("components") instanceof CompoundTag c)||!c.children().isEmpty()))return Optional.empty();
        StockBlockLoot.AuthoredEnchantedTable selected=null;
        for(var table:StockBlockLoot.AuthoredEnchantedTable.values())
            if(table.key.startsWith("chests/")&&authored.value().equals("minecraft:"+table.key)){selected=table;break;}
        if(selected==null)return Optional.empty();
        StockContainerLootFill.Result fill;
        if(live){
            try{fill=loot.seededStockChest(selected,seed.value());}
            catch(StockBlockLoot.UnsupportedLoot unavailable){return Optional.empty();}
            if(fill.overflow())return Optional.empty(); // only complete quiet fills
        }else{
            var rng=new Random(seed.value());
            fill=StockContainerLootFill.fill(loot.authoredRoll(selected).apply(rng),new boolean[27],rng);
        }
        // Native writes physical slots in ascending order when the entity is saved.
        var placed=new ArrayList<>(fill.placed());
        placed.sort(Comparator.comparingInt(StockContainerLootFill.Placement::slot));
        var items=new ArrayList<Tag>(placed.size());
        for(var placement:placed){
            var slotted=new LinkedHashMap<>(StockItemData.toSavedPlay(placement.stack()).children());
            slotted.put("Slot",new ByteTag((byte)placement.slot()));
            var item=new CompoundTag(slotted);
            if(live){
                var decoded=StockItemData.fromOwnedStockPlay(item);
                if(decoded.status()!=StockItemData.Read.DecodedStatus.OK||decoded.stack()==null||decoded.partial()||
                        !StockItemData.toSavedPlay(decoded.stack()).equals(StockItemData.toSavedPlay(placement.stack())))return Optional.empty();
                // The actual ordinary storage screen uses this stock codec.
                // Check every generated stack before consuming the pending row.
                calcite.wire.ScalarItemStacks.builtin().stockMapCodec().write(new calcite.wire.PacketWriter(),decoded.stack());
            }
            items.add(item);
        }
        var fields=new LinkedHashMap<>(m);
        fields.remove("LootTable");fields.remove("LootTableSeed");fields.put("Items",new ListTag(items.isEmpty()?0:10,items));
        var changed=new ArrayList<>(rows.elements());changed.set(index,new CompoundTag(fields));
        var root=new LinkedHashMap<>(doc.tag().children());root.put("block_entities",new ListTag(10,changed));
        return Optional.of(new Result(doc,doc.withTag(new CompoundTag(root)),fill));
    }
    private static boolean persistedStateAgrees(ChunkNbtDocument doc,BlockPos at,int state){
        try{
            var blocks=VanillaWorldRegistries.v26_4_1().blockStates();
            boolean found=false;
            for(var section:doc.sections())if(section.y()==(at.y()>>4)){
                if(found)return false;
                var palette=section.palette(RuntimePalette.Kind.BLOCK_STATES,blocks);
                if(palette.isEmpty()||palette.get().get(at.x()&15,at.y()&15,at.z()&15)!=state)return false;
                found=true;
            }
            return found;
        }catch(IllegalArgumentException bad){return false;}
    }
    private static boolean samePosition(CompoundTag row,BlockPos at){
        var m=row.children();
        return new IntTag(at.x()).equals(m.get("x"))&&new IntTag(at.y()).equals(m.get("y"))&&new IntTag(at.z()).equals(m.get("z"));
    }
}
