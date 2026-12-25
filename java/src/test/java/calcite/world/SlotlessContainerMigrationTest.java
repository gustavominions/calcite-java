package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.List;

/** CAL-3228: an old nested container's missing or nonnumeric slot defaults to zero. */
public final class SlotlessContainerMigrationTest {
    public static void main(String[] args) {
        String text="{DataVersion:3700,Status:\"minecraft:full\",block_entities:[{id:\"minecraft:chest\",x:0,y:0,z:0,Items:[{Slot:0b,id:\"minecraft:shulker_box\",Count:1b,tag:{BlockEntityTag:{id:\"minecraft:shulker_box\",Items:[{id:\"minecraft:stone\",Count:3b},{Slot:4b,id:\"minecraft:dirt\",Count:1b},{Slot:\"x\",id:\"minecraft:sand\",Count:2b}]}}}]}]}";
        CompoundTag original=(CompoundTag)CommandSnbtPrefix.read(text,0).orElseThrow().value();
        var migrated=HistoricalEraPipeline.chunkWithItems(original,3700,3839,"minecraft:overworld","minecraft:noise");
        CompoundTag block=(CompoundTag)list(migrated.data().children().get("block_entities")).getFirst();
        CompoundTag shulker=(CompoundTag)list(block.children().get("Items")).getFirst();
        CompoundTag components=(CompoundTag)shulker.children().get("components");
        var slots=list(components.children().get("minecraft:container"));
        if(slots.size()!=3) throw new AssertionError("lost container items: "+slots);
        String[] names={"minecraft:stone","minecraft:dirt","minecraft:sand"};
        int[] indices={0,4,0}, counts={3,1,2};
        for(int i=0;i<slots.size();i++){
            CompoundTag entry=(CompoundTag)slots.get(i), stack=(CompoundTag)entry.children().get("item");
            if(!new IntTag(indices[i]).equals(entry.children().get("slot"))
                    || !new StringTag(names[i]).equals(stack.children().get("id"))
                    || !new IntTag(counts[i]).equals(stack.children().get("count"))
                    || stack.children().containsKey("Slot"))
                throw new AssertionError("wrong migrated slot: "+entry);
        }
        if(!original.children().get("DataVersion").equals(migrated.data().children().get("DataVersion")))
            throw new AssertionError("detached stages advanced version");
        System.out.println("CAL-3228 slotless nested container: 3 entries, original order, slot default and item values match");
    }
    private static List<Tag> list(Tag v){return ChunkSidecarNbt.elements((ListTag)v);}
}
