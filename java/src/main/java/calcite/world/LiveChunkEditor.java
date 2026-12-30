package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.LongArrayTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import calcite.wire.PlayBlockActionPackets;
import calcite.world.SavedChunkFeed.LoadedChunk;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Lighting and document projection for one edit in a live, loaded 3x3 neighborhood. */
public final class LiveChunkEditor {
    private static final Comparator<ChunkPos> COLUMN_ORDER = Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z);
    private LiveChunkEditor() {}
    public static boolean hasBlockEntity(int state) { return BlockEntityStates.hasBlockEntity(state); }
    public record Change(ChunkPos position, ChunkPacket packet, ChunkNbtDocument document) {}
    public record LightChange(ChunkPos position, ChunkPacket.Light snapshot, Set<Integer> sky, Set<Integer> block) {
        public LightChange {
            Objects.requireNonNull(position);
            Objects.requireNonNull(snapshot);
            sky = Set.copyOf(sky);
            block = Set.copyOf(block);
            if (sky.stream().anyMatch(i -> i < 0 || i > 256) || block.stream().anyMatch(i -> i < 0 || i > 256))
                throw new IllegalArgumentException("light section mark outside the packet span");
        }
    }
    /** A null block denotes a lighting-only publication from a column lifecycle change. */
    public record Edit(PlayBlockActionPackets.Update block, List<Change> changes, List<LightChange> lights) {
        public Edit {
            changes = List.copyOf(changes);
            lights = List.copyOf(lights);
        }
        public Edit(PlayBlockActionPackets.Update block, List<Change> changes) { this(block, changes, List.of()); }
    }
    private record Marks(Set<Integer> sky, Set<Integer> block) {
        Marks() { this(new TreeSet<>(), new TreeSet<>()); }
    }

    private static boolean comparator(int state) {
        String text = VanillaWorldRegistries.v26_4_1().commandText(state);
        return text.equals("minecraft:comparator") || text.startsWith("minecraft:comparator[");
    }
    private static boolean hopper(int state) {
        String text=VanillaWorldRegistries.v26_4_1().commandText(state);
        return text.equals("minecraft:hopper")||text.startsWith("minecraft:hopper[");
    }
    private static boolean banner(int state) {
        var registry=VanillaWorldRegistries.v26_4_1();
        return registry.blockName(registry.blockType(state)).endsWith("_banner");
    }

    /** Supported stock signs are passive saved rows; wall hanging support is not ported. */
    private static String passiveSign(int state){
        var r=VanillaWorldRegistries.v26_4_1();
        if(state<0||state>=r.blockStates().size()||!BlockEntityStates.hasBlockEntity(state))return null;
        String name=r.blockName(r.blockType(state));
        if(!name.endsWith("_sign")||name.endsWith("_wall_hanging_sign"))return null;
        return name.endsWith("_hanging_sign")?"minecraft:hanging_sign":"minecraft:sign";
    }
    private static boolean ownsPassiveSign(LoadedChunk middle,BlockPos pos,String kind){
        if(!middle.entityPositions().contains(pos)||!(middle.originalDocument().tag().children().get("block_entities") instanceof ListTag rows))return false;
        int count=0;
        for(var raw:rows.elements())if(raw instanceof CompoundTag row&&at(row,pos)){
            if(++count!=1||!new StringTag(kind).equals(row.children().get("id"))||!SavedPendingBlockEntity.plainPassiveSign(row))return false;
        }
        return count==1;
    }
    private static boolean signRemovalState(int state){
        return state==0||VanillaWorldRegistries.v26_4_1().commandText(state).equals("minecraft:water[level=0]");
    }
    /** Floor/wall skulls share a passive skull block entity, not a tick owner. */
    public static boolean skull(int state) {
        var registry=VanillaWorldRegistries.v26_4_1();
        if(state<0||state>=registry.blockStates().size()||!BlockEntityStates.hasBlockEntity(state))return false;
        return switch(registry.blockName(registry.blockType(state))) {
            case "minecraft:skeleton_skull","minecraft:skeleton_wall_skull",
                 "minecraft:wither_skeleton_skull","minecraft:wither_skeleton_wall_skull",
                 "minecraft:zombie_head","minecraft:zombie_wall_head","minecraft:player_head","minecraft:player_wall_head",
                 "minecraft:creeper_head","minecraft:creeper_wall_head","minecraft:dragon_head","minecraft:dragon_wall_head",
                 "minecraft:piglin_head","minecraft:piglin_wall_head" -> true;
            default -> false;
        };
    }

    /** A passive skull with one exact saved block entity may drop and retire normally. */
    public static boolean canRemoveSkull(LoadedChunk middle,BlockPos pos){
        return middle!=null&&middle.position().equals(pos.chunk())&&pos.y()>=middle.world().minY()
                &&pos.y()<middle.world().maxYExclusive()&&skull(middle.world().block(pos.x()&15,pos.y(),pos.z()&15))
                &&ownsSkull(middle,pos);
    }

    private static boolean ownsSkull(LoadedChunk middle,BlockPos pos) {
        if(!middle.entityPositions().contains(pos)
                || !(middle.originalDocument().tag().children().get("block_entities") instanceof ListTag list))return false;
        int count=0;
        for(Tag tag:list.elements())if(tag instanceof CompoundTag e&&at(e,pos)) {
            if(!new StringTag("minecraft:skull").equals(e.children().get("id"))||++count!=1)return false;
        }
        return count==1;
    }

    /** Only admitted passive banners may use this dedicated removal path. */
    public static boolean canRemoveBanner(LoadedChunk middle, BlockPos pos) {
        if(middle==null || !middle.position().equals(pos.chunk()) || pos.y()<middle.world().minY()
                || pos.y()>=middle.world().maxYExclusive() || !middle.entityPositions().contains(pos))return false;
        if(!banner(middle.world().block(pos.x()&15,pos.y(),pos.z()&15)))return false;
        if(!(middle.originalDocument().tag().children().get("block_entities") instanceof ListTag list))return false;
        int matches=0;
        for(Tag tag:list.elements())if(tag instanceof CompoundTag e && at(e,pos)) {
            if(!new StringTag("minecraft:banner").equals(e.children().get("id")))return false;
            if(++matches!=1)return false;
        }
        return matches==1;
    }

    /** Canonical passive bell's dedicated natural shape-removal owner. */
    public static boolean canRemoveBell(LoadedChunk middle,BlockPos pos){
        if(middle==null||!middle.position().equals(pos.chunk())||pos.y()<middle.world().minY()||
                pos.y()>=middle.world().maxYExclusive()||!middle.entityPositions().contains(pos)||
                !StockBellShape.handles(middle.world().block(pos.x()&15,pos.y(),pos.z()&15))||
                !(middle.originalDocument().tag().children().get("block_entities") instanceof ListTag rows))return false;
        int count=0;
        for(var raw:rows.elements())if(raw instanceof CompoundTag e&&at(e,pos)){
            if(++count!=1||!new StringTag("minecraft:bell").equals(e.children().get("id"))||
                    !e.children().keySet().equals(java.util.Set.of("id","x","y","z")))return false;
        }
        return count==1;
    }

    private static boolean at(CompoundTag e,BlockPos pos) {
        return new IntTag(pos.x()).equals(e.children().get("x"))
                &&new IntTag(pos.y()).equals(e.children().get("y"))
                &&new IntTag(pos.z()).equals(e.children().get("z"));
    }

    /** Supported stock counted container entity kind, excluding other families. */
    public static String countedId(int state){
        var r=VanillaWorldRegistries.v26_4_1();
        if(state<0||state>=r.blockStates().size()||!BlockEntityStates.hasBlockEntity(state))return null;
        String block=r.blockName(r.blockType(state));
        return switch(block){
            case "minecraft:chest","minecraft:trapped_chest","minecraft:barrel"->block;
            default->null;
        };
    }
    private static final Set<String> COMMAND_INERT_EXTRA=Set.of("minecraft:barrier","minecraft:sandstone",
            "minecraft:mossy_cobblestone","minecraft:oak_planks");
    /** Explicit ordinary non-fluid inert stock states for native command edits. */
    public static boolean commandInertState(int state){
        var r=VanillaWorldRegistries.v26_4_1();
        if(state<0||state>=r.blockStates().size())return false;
        return StockTemplatePlacement.inert(state)||COMMAND_INERT_EXTRA.contains(r.blockName(r.blockType(state)))&&
                !r.commandText(state).contains("waterlogged=true");
    }
    /** Single ordinary closed stock chest/barrel, never a paired/trapped
     * chest or open barrel. Native clone can retire its resolved inventory
     * with UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS. */
    public static boolean cloneContainerState(int state){
        String kind=countedId(state);
        if(kind==null)return false;
        String text=VanillaWorldRegistries.v26_4_1().commandText(state);
        return kind.equals("minecraft:chest")&&text.contains("type=single")&&!text.contains("waterlogged=true")
                ||kind.equals("minecraft:barrel")&&text.contains("open=false");
    }
    /** Canonical scalar stock Items only; unknown data/loot/name/lock,
     * duplicate slots and nested/custom item payloads stay outside the owner. */
    public static Optional<ListTag> cloneContainerItems(int state,BlockPos pos,CompoundTag row){
        if(!cloneContainerState(state)||row==null||!at(row,pos)||
                !new StringTag(countedId(state)).equals(row.children().get("id"))||
                !Set.of("id","x","y","z","Items").containsAll(row.children().keySet()))return Optional.empty();
        return scalarContainerItems(row);
    }
    /** Native saved upgrade's dry single stock chest identity. Not a
     * claim that trapped/paired chests can be cloned, opened or retired. */
    static boolean upgradeChestState(int state){
        String kind=countedId(state);
        if(!"minecraft:chest".equals(kind)&&!"minecraft:trapped_chest".equals(kind))return false;
        String text=VanillaWorldRegistries.v26_4_1().commandText(state);
        return text.contains("type=single")&&!text.contains("waterlogged=true");
    }
    static boolean upgradeChestRow(BlockPos pos,CompoundTag row){
        if(row==null||!at(row,pos)||!(row.children().get("id") instanceof StringTag id)||
                !Set.of("minecraft:chest","minecraft:trapped_chest").contains(id.value())||
                !Set.of("id","x","y","z","Items","components").containsAll(row.children().keySet())||
                row.children().containsKey("components")&&!(row.children().get("components") instanceof CompoundTag c&&c.children().isEmpty()))return false;
        var items=scalarContainerItems(row);
        return items.isPresent()&&(!row.children().containsKey("Items")||items.get().equals(row.children().get("Items")));
    }
    static boolean upgradeChestItems(int state,BlockPos pos,CompoundTag row){
        return upgradeChestState(state)&&upgradeChestRow(pos,row)&&new StringTag(countedId(state)).equals(row.children().get("id"));
    }
    private static Optional<ListTag> scalarContainerItems(CompoundTag row){
        Tag raw=row.children().get("Items");
        if(raw==null)return Optional.of(new ListTag(0,List.of()));
        if(!(raw instanceof ListTag list)||!list.elements().isEmpty()&&list.elementType()!=10)return Optional.empty();
        var ordered=new TreeMap<Integer,Tag>();
        for(var value:list.elements()){
            if(!(value instanceof CompoundTag item)||!(item.children().get("Slot") instanceof calcite.wire.NbtCodec.ByteTag slot))return Optional.empty();
            int n=Byte.toUnsignedInt(slot.value());
            if(n>=27||ordered.containsKey(n))return Optional.empty();
            var decoded=StockItemData.fromSavedPlay(item);
            if(decoded.status()!=StockItemData.Read.DecodedStatus.OK||decoded.stack()==null||!decoded.stack().patch().isEmpty())return Optional.empty();
            try{
                var encoded=StockItemData.toSavedPlay(decoded.stack());if(encoded==null)return Optional.empty();
                var fields=new LinkedHashMap<>(encoded.children());fields.put("Slot",slot);
                var canonical=new CompoundTag(fields);
                if(!canonical.equals(item))return Optional.empty();
                ordered.put(n,canonical);
            }catch(calcite.wire.ProtocolException invalid){return Optional.empty();}
        }
        return Optional.of(new ListTag(ordered.isEmpty()?0:10,new ArrayList<>(ordered.values())));
    }
    /** Checked native command skip-drop transition. The next block is an
     * admitted inert state or an ordinary closed container, never arbitrary
     * block-entity destruction or custom data. */
    static boolean canCommandContainerReplace(LoadedChunk middle,BlockPos pos,int state,CompoundTag expected){
        if(middle==null||!middle.position().equals(pos.chunk())||pos.y()<middle.world().minY()||pos.y()>=middle.world().maxYExclusive()||
                (!commandInertState(state)&&!cloneContainerState(state))||
                !middle.entityPositions().contains(pos)||!(middle.originalDocument().tag().children().get("block_entities") instanceof ListTag rows))return false;
        int old=middle.world().block(pos.x()&15,pos.y(),pos.z()&15);
        if(cloneContainerItems(old,pos,expected).isEmpty())return false;
        int matches=0;
        for(var raw:rows.elements())if(raw instanceof CompoundTag row&&at(row,pos)){
            if(++matches!=1||!row.equals(expected))return false;
        }
        return matches==1;
    }
    /** Only an empty, validated container can enter the ordinary edit's destructive transition. */
    private static boolean emptyCounted(LoadedChunk middle,BlockPos pos,String kind){
        if(!middle.entityPositions().contains(pos)
                ||!(middle.originalDocument().tag().children().get("block_entities") instanceof ListTag rows))return false;
        int matches=0;
        for(var raw:rows.elements())if(raw instanceof CompoundTag e&&at(e,pos)){
            if(!new StringTag(kind).equals(e.children().get("id"))||++matches!=1
                    ||e.children().containsKey("LootTable"))return false;
            Tag items=e.children().get("Items");
            if(items!=null&&!(items instanceof ListTag list&&list.elements().isEmpty()))return false;
        }
        return matches==1;
    }
    /** Apply supported passive and redstone entity lifecycles to a projected edit. */
    public static Change projectEntityTransition(Change change, LoadedChunk prior, BlockPos pos, int old, int state) {
        String fromContainer=countedId(old),toContainer=countedId(state);
        if(comparator(old)==comparator(state)&&hopper(old)==hopper(state)&&skull(old)==skull(state)
                &&Objects.equals(fromContainer,toContainer)&&!(state==0&&BlockEntityStates.hasBlockEntity(old)&&banner(old))
                &&!(passiveSign(old)!=null&&signRemovalState(state))&&!(state==0&&StockBellShape.handles(old)))return change;
        var doc=change.document();
        var entities=new ArrayList<Tag>();
        if(doc.tag().children().get("block_entities") instanceof ListTag list)
            for(Tag tag:list.elements()) {
                if(tag instanceof CompoundTag entity && new IntTag(pos.x()).equals(entity.children().get("x"))
                        && new IntTag(pos.y()).equals(entity.children().get("y"))
                        && new IntTag(pos.z()).equals(entity.children().get("z")))continue;
                entities.add(tag);
            }
        var packet=change.packet();
        var projected=new ArrayList<>(packet.blockEntities());
        projected.removeIf(e->e.x()==(pos.x()&15)&&e.y()==pos.y()&&e.z()==(pos.z()&15));
        if(comparator(state)) {
            var entity=new CompoundTag(Map.of("id",new StringTag("minecraft:comparator"),"x",new IntTag(pos.x()),
                    "y",new IntTag(pos.y()),"z",new IntTag(pos.z()),"OutputSignal",new IntTag(0)));
            entities.add(entity);
            FreshStockLighting.project(change.position(),entity).ifPresent(projected::add);
        } else if(skull(state)) {
            var entity=new CompoundTag(Map.of("id",new StringTag("minecraft:skull"),"x",new IntTag(pos.x()),
                    "y",new IntTag(pos.y()),"z",new IntTag(pos.z())));
            entities.add(entity);
            FreshStockLighting.project(change.position(),entity).ifPresent(projected::add);
        } else if(toContainer!=null){
            var entity=new CompoundTag(Map.of("id",new StringTag(toContainer),"x",new IntTag(pos.x()),
                    "y",new IntTag(pos.y()),"z",new IntTag(pos.z()),"Items",new ListTag(0,List.of())));
            entities.add(entity);
            FreshStockLighting.project(change.position(),entity).ifPresent(projected::add);
        } else if(hopper(state)) {
            var entity=new CompoundTag(Map.of("id",new StringTag("minecraft:hopper"),"x",new IntTag(pos.x()),
                    "y",new IntTag(pos.y()),"z",new IntTag(pos.z()),"Items",new ListTag(0,List.of()),
                    "TransferCooldown",new IntTag(-1)));
            entities.add(entity);
            FreshStockLighting.project(change.position(),entity).ifPresent(projected::add);
        }
        var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("block_entities",new ListTag(entities.isEmpty()?0:10,entities));
        var updated=new ChunkPacket(change.position(),packet.heightmaps(),packet.sections(),projected,packet.light());
        return new Change(change.position(),updated,doc.withTag(new CompoundTag(fields)));
    }

    /** Whether the ordinary editor can replace this block without a block-entity lifecycle. */
    public static boolean canReplace(LoadedChunk middle, BlockPos pos, int state) {
        if (middle == null || state < 0 || state >= LightStates.vanilla26_4_1().stateCount()
                || !middle.position().equals(pos.chunk())
                || pos.y() < middle.world().minY() || pos.y() >= middle.world().maxYExclusive()) return false;
        int old = middle.world().block(pos.x() & 15, pos.y(), pos.z() & 15);
        if (BlockEntityStates.hasBlockEntity(old) && BlockEntityStates.hasBlockEntity(state)) {
            var registry = VanillaWorldRegistries.v26_4_1();
            String before = registry.commandText(old), after = registry.commandText(state);
            int a = before.indexOf('['), b = after.indexOf('[');
            if (before.substring(0,a < 0 ? before.length() : a).equals(after.substring(0,b < 0 ? after.length() : b)))
                return true;
        }
        // Empty stock containers have their own owner and one saved empty tag.
        String priorContainer=countedId(old),nextContainer=countedId(state);
        if(priorContainer!=null&&!BlockEntityStates.hasBlockEntity(state))return emptyCounted(middle,pos,priorContainer);
        if(nextContainer!=null&&!BlockEntityStates.hasBlockEntity(old))return !middle.entityPositions().contains(pos);
        String priorSign=passiveSign(old);
        if(priorSign!=null&&signRemovalState(state))return ownsPassiveSign(middle,pos,priorSign);
        // Skull placement and removal use the passive entity lifecycle above.
        if(skull(old)&&!BlockEntityStates.hasBlockEntity(state))return ownsSkull(middle,pos);
        if(skull(state)&&!BlockEntityStates.hasBlockEntity(old))return !middle.entityPositions().contains(pos);
        // Comparator creation, removal and property changes have a defined entity lifecycle below.
        if (comparator(old) && !BlockEntityStates.hasBlockEntity(state) || comparator(state)
                && !BlockEntityStates.hasBlockEntity(old) && !middle.entityPositions().contains(pos)
                || hopper(state) && !BlockEntityStates.hasBlockEntity(old) && !middle.entityPositions().contains(pos)
                || comparator(old) && comparator(state)) return true;
        return old == state || !BlockEntityStates.hasBlockEntity(old) && !BlockEntityStates.hasBlockEntity(state)
                && !middle.entityPositions().contains(pos);
    }

    /**
     * The caller owns all nine mutable columns and must retain them until the resulting changes
     * have been persisted. Block-entity lifecycle belongs to the block-entity owner.
     */
    public static Optional<Edit> replace(Map<ChunkPos, LoadedChunk> neighborhood, BlockPos pos,
                                         int state, boolean hasSky) throws IOException {
        Objects.requireNonNull(pos);
        var center = pos.chunk();
        var middle = neighborhood.get(center);
        if (!canReplace(middle, pos, state)) return Optional.empty();
        int old = middle.world().block(pos.x() & 15, pos.y(), pos.z() & 15);
        if (old == state) return Optional.empty();
        var columns = new LinkedHashMap<ChunkPos, LoadedChunk>();
        for (int x = center.x() - 1; x <= center.x() + 1; x++) for (int z = center.z() - 1; z <= center.z() + 1; z++) {
            var at = new ChunkPos(x, z);
            var chunk = neighborhood.get(at);
            if (chunk == null || chunk.world().minY() != middle.world().minY()
                    || chunk.world().sectionCount() != middle.world().sectionCount()) return Optional.empty();
            columns.put(at, chunk);
        }
        var states = LightStates.vanilla26_4_1();
        var sources = new HashMap<ChunkPos, SkyLightSources>();
        if (hasSky) for (var c : columns.values()) {
            var source = new SkyLightSources(c.world(), states);
            source.fillFrom();
            sources.put(c.position(), source);
        }
        var light = new WorldLighting(middle.world().minY(), middle.world().sectionCount(), hasSky, states,
                at -> columns.containsKey(at) ? columns.get(at).world() : null, sources::get);
        var arrivals = columns.values().stream().map(c ->
                new WorldLighting.Arrival(c.position(), true, c.block(), hasSky ? c.sky() : List.of())).toList();
        light.initializeArrivals(arrivals, List.copyOf(columns.keySet()));
        light.runLightUpdates();
        var publications = new ArrayList<WorldLighting.Run>();
        var batch = new LightUpdateBatch(light, publications::add);
        int[] previous = {-1};
        batch.addTask(() -> previous[0] = light.editBlock(pos, state));
        if (previous[0] < 0) return Optional.empty();
        batch.finishStep();
        var layers = new HashMap<ChunkPos, Set<Integer>>();
        var changed = new TreeSet<ChunkPos>(COLUMN_ORDER);
        changed.add(center);
        var sections = new ArrayList<LightSectionTopology.Section>();
        for (var update : publications) {
            sections.addAll(update.block().changed());
            update.sky().ifPresent(s -> sections.addAll(s.changed()));
        }
        for (var section : sections) {
            var at = new ChunkPos(section.x(), section.z());
            int bottom = middle.world().minY() >> 4;
            if (!columns.containsKey(at) || section.y() < bottom - 1
                    || section.y() > bottom + middle.world().sectionCount()) continue;
            changed.add(at);
            layers.computeIfAbsent(at, ignored -> new TreeSet<>()).add(section.y());
        }
        var results = new ArrayList<Change>();
        for (var at : changed) {
            var chunk = columns.get(at);
            var doc = chunk.originalDocument();
            var registry = VanillaWorldRegistries.v26_4_1();
            var lightSections = layers.getOrDefault(at, Set.of());
            var affected = new TreeSet<>(lightSections);
            if (at.equals(center)) affected.add(pos.sectionY());
            for (int y : affected) {
                var existed = doc.section(y);
                var section = existed.orElseGet(() -> ChunkSectionNbt.create(y));
                if (at.equals(center) && y == pos.sectionY())
                    section = chunk.world().copySectionPalettes(section, registry.blockStates(), registry.biomes());
                if (lightSections.contains(y)) {
                    var location = new LightSectionTopology.Section(at.x(), y, at.z());
                    var block = light.dataForPacket(false, location).filter(l -> !l.isEmpty()).orElse(null);
                    var sky = hasSky ? light.dataForPacket(true, location).filter(l -> !l.isEmpty()).orElse(null) : null;
                    section = section.withLight(false, block);
                    if (hasSky) section = section.withLight(true, sky);
                    if (existed.isEmpty() && !(at.equals(center) && y == pos.sectionY()) && block == null && sky == null) continue;
                }
                doc = doc.withSection(section);
            }
            if (at.equals(center)) {
                var fields = new LinkedHashMap<String, Tag>(doc.tag().children());
                var heights = new LinkedHashMap<String, Tag>();
                if (fields.get("Heightmaps") instanceof CompoundTag prior) heights.putAll(prior.children());
                for (var kind : List.of(WorldChunk.Heightmap.WORLD_SURFACE, WorldChunk.Heightmap.OCEAN_FLOOR,
                        WorldChunk.Heightmap.MOTION_BLOCKING, WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES))
                    heights.put(kind.name(), new LongArrayTag(chunk.world().heightWords(kind)));
                fields.put("Heightmaps", new CompoundTag(heights));
                doc = doc.withTag(new CompoundTag(fields));
            }
            var projected = chunk.projected();
            var packet = ChunkPacket.fromWorld(at, chunk.world(), light.lightData(at), projected);
            var result=new Change(at,packet,doc);
            if(at.equals(center))result=projectEntityTransition(result,chunk,pos,old,state);
            results.add(result);
        }
        int firstSection = (middle.world().minY() >> 4) - 1;
        int highestMark = middle.world().sectionCount() + 1;
        var marks = new TreeMap<ChunkPos,Marks>(COLUMN_ORDER);
        for (var update : publications) {
            markLightUpdates(columns, marks, update.block().notificationTargets(), firstSection, highestMark, false);
            update.sky().ifPresent(s -> markLightUpdates(columns, marks, s.notificationTargets(), firstSection, highestMark, true));
        }
        var lights = new ArrayList<LightChange>(marks.size());
        marks.forEach((column, mark) -> lights.add(new LightChange(column, light.lightData(column), mark.sky(), mark.block())));
        return Optional.of(new Edit(new PlayBlockActionPackets.Update(pos.pack(), state), results, lights));
    }

    private static void markLightUpdates(Map<ChunkPos,LoadedChunk> columns, Map<ChunkPos,Marks> marks,
                                         Set<LightSectionTopology.Section> sections, int first, int last, boolean sky) {
        for (var section : sections) {
            int index = section.y() - first;
            var pos = new ChunkPos(section.x(), section.z());
            if (index < 0 || index > last || !columns.containsKey(pos)) continue;
            var mark = marks.computeIfAbsent(pos, ignored -> new Marks());
            (sky ? mark.sky() : mark.block()).add(index);
        }
    }
}
