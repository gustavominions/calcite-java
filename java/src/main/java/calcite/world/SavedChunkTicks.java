package calcite.world;

// Scheduled-tick fields from pinned Calcite storage/chunk.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.game.BlockPos;
import calcite.game.BlockPos.ChunkPos;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;

/** The canonical saved fields of two prepared chunk tick queues, without the chunk's other data. */
public final class SavedChunkTicks {
    public interface Names {
        String name(int kind);
        int id(String name);
    }

    public record Queues(List<Saved> blocks, List<Saved> fluids) {
        public Queues {
            blocks = List.copyOf(blocks);
            fluids = List.copyOf(fluids);
        }
    }

    /** The detached generator stores registry block ordinals, not the live owner's default states. */
    static final SavedChunkTicks WORLDGEN=new SavedChunkTicks(new Names(){
        public String name(int id){return VanillaWorldRegistries.v26_4_1().blockName(id);}
        public int id(String name){return VanillaWorldRegistries.v26_4_1().blockTypeId(name);}
    },new Names(){
        private final List<String> names=List.of("minecraft:empty","minecraft:water","minecraft:lava");
        public String name(int id){return names.get(id);}
        public int id(String name){return names.indexOf(name);}
    });

    /** The stock simulation works with default block-state IDs after loading by registry name. */
    public static SavedChunkTicks stockOwner(){
        var registry=VanillaWorldRegistries.v26_4_1();
        return new SavedChunkTicks(new Names(){
            public String name(int kind){return registry.blockName(registry.blockType(kind));}
            public int id(String name){
                try{return registry.blockStates().decode(new StringTag(name));}catch(IllegalArgumentException unknown){return -1;}
            }
        },new Names(){
            public String name(int kind){return switch(kind){
                case 1->"minecraft:water";case 2->"minecraft:lava";default->throw new IllegalArgumentException("unknown fluid tick");
            };}
            public int id(String name){return switch(name){
                case "minecraft:water","minecraft:flowing_water"->1;case "minecraft:lava","minecraft:flowing_lava"->2;default->-1;
            };}
        });
    }

    private final Names blocks, fluids;

    public SavedChunkTicks(Names blocks, Names fluids) {
        this.blocks = Objects.requireNonNull(blocks);
        this.fluids = Objects.requireNonNull(fluids);
    }

    public CompoundTag pack(long gameTime, Queues queues) {
        var fields = new HashMap<String, Tag>();
        fields.put("LastUpdate", new LongTag(gameTime));
        fields.put("block_ticks", pack(queues.blocks(), blocks));
        fields.put("fluid_ticks", pack(queues.fluids(), fluids));
        return new CompoundTag(fields);
    }

    /** Read current valid tick entries, without making the chunk tick or rebasing its delays. */
    public Queues read(calcite.world.ChunkPos chunk, CompoundTag root) {
        return read(new ChunkPos(chunk.x(),chunk.z()),root);
    }

    public Queues read(ChunkPos chunk, CompoundTag root) {
        return new Queues(read(chunk, root.children().get("block_ticks"), blocks),
                read(chunk, root.children().get("fluid_ticks"), fluids));
    }

    private static ListTag pack(List<Saved> ticks, Names names) {
        var tags = new ArrayList<Tag>(ticks.size());
        for (var tick : ticks) {
            var xyz = tick.position();
            var data = new HashMap<String, Tag>();
            data.put("i", new StringTag(names.name(tick.kind())));
            data.put("x", new IntTag(xyz.x()));
            data.put("y", new IntTag(xyz.y()));
            data.put("z", new IntTag(xyz.z()));
            data.put("t", new IntTag(tick.delay()));
            data.put("p", new IntTag(tick.priority()));
            tags.add(new CompoundTag(data));
        }
        return new ListTag(tags.isEmpty() ? 0 : 10, tags);
    }

    private static List<Saved> read(ChunkPos chunk, Tag tag, Names names) {
        if (tag == null) return List.of();
        if (!(tag instanceof ListTag list) || (!list.elements().isEmpty() && list.elementType() != 10)) {
            throw new IllegalArgumentException("saved ticks must be a list of compounds");
        }
        var ticks = new ArrayList<Saved>(list.elements().size());
        for (var value : list.elements()) {
            var fields = ((CompoundTag) value).children();
            if (!(fields.get("i") instanceof StringTag key)) throw new IllegalArgumentException("missing saved tick kind");
            String name = key.value();
            if (name.startsWith(":")) name = "minecraft" + name;
            else if (name.indexOf(':') < 0) name = "minecraft:" + name;
            int kind = names.id(name);
            if (kind < 0) throw new IllegalArgumentException("unknown saved tick kind: " + name);
            var position = new BlockPos(number(fields.get("x")), number(fields.get("y")), number(fields.get("z")));
            int delay = number(fields.get("t")), priority = Math.clamp(number(fields.get("p")), -3, 3);
            if (position.chunk().equals(chunk)) ticks.add(new Saved(kind, position, delay, priority));
        }
        return List.copyOf(ticks);
    }

    private static int number(Tag tag) {
        var value = ChunkSidecarNbt.number(tag);
        if (value == null) throw new IllegalArgumentException("missing numeric saved tick field");
        return value.intValue();
    }
}
