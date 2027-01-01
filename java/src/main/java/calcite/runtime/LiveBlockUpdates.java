package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Aabb;
import calcite.game.PlayerBlockUse;
import calcite.game.FlowingFluid;
import calcite.game.FlowingFluid.Direction;
import calcite.game.NeighborUpdates;
import calcite.game.RedstoneOrientation;
import calcite.game.SignalQueries;
import calcite.game.ComparatorLogic;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.world.LiveChunkEditor;
import calcite.world.StockTripwireShape;
import calcite.world.StockBellShape;
import calcite.world.VanillaWorldRegistries;
import calcite.world.VanillaLeafStates;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;

/** Neighbor notifications and scheduled redstone updates on the live block owner. */
public final class LiveBlockUpdates implements NeighborUpdates.World {
    /** Block registry IDs used by the saved tick codec. */
    public interface BlockIds { int id(String name); }
    private record State(String name, Map<String,String> properties) {}
    private final LivePlayWorld world;
    private final BlockIds ids;
    private final LiveFluidWorld fluids;
    private final LiveWaterBlocks waterBlocks;
    private java.util.function.Consumer<BlockPos> stationRetired=p->{};
    private java.util.function.Consumer<BlockPos.ChunkPos> stationUnloaded=p->{};
    void stationLifecycle(LiveStockStations owner,java.util.function.Consumer<BlockPos> retired,java.util.function.Consumer<BlockPos.ChunkPos> unloaded){
        stationRetired=Objects.requireNonNull(retired);stationUnloaded=Objects.requireNonNull(unloaded);hoppers.stationOwner(owner);
    }
    java.util.random.RandomGenerator stationLevelRandom(){return fluids.random();}
    void brewingFinished(BlockPos pos){fluids.eventFrom(pos,1035,0,-1);}
    @FunctionalInterface interface NaturalPlantRemoval{
        boolean remove(BlockPos pos,int state,int replacement,java.util.random.RandomGenerator random);
    }
    private NaturalPlantRemoval naturalPlantRemoval=(p,s,n,r)->false;
    void naturalPlantRemoval(NaturalPlantRemoval removal){naturalPlantRemoval=Objects.requireNonNull(removal);}
    private java.util.function.Consumer<BlockPos> soilPushUp=pos->{};
    private LiveSoilCover.DirtVibrations soilDirtVibrations;
    void soilDirtVibrations(LiveSoilCover.DirtVibrations output){soilDirtVibrations=Objects.requireNonNull(output);}
    void soilPushUp(java.util.function.Consumer<BlockPos> pushUp){soilPushUp=Objects.requireNonNull(pushUp);}
    private LiveBigDripleafTilt.Changed dripleafVibrations=(p,b,n)->{};
    void dripleafVibrations(LiveBigDripleafTilt.Changed output){dripleafVibrations=Objects.requireNonNull(output);}
    private java.util.function.BiFunction<BlockPos,Integer,LiveSavedVibrations.Candidate> projectileDripleafVibrations=(p,s)->null;
    void projectileDripleafVibrations(java.util.function.BiFunction<BlockPos,Integer,LiveSavedVibrations.Candidate> prepare){
        projectileDripleafVibrations=Objects.requireNonNull(prepare);
    }
    private LiveSnifferEggs snifferEggs;
    void snifferEggs(LiveSnifferEggs owner){snifferEggs=Objects.requireNonNull(owner);}
    private LiveDriedGhast driedGhast;
    void driedGhast(LiveDriedGhast owner){driedGhast=Objects.requireNonNull(owner);}
    private LiveEyeblossoms eyeblossoms;
    void eyeblossoms(LiveEyeblossoms value){eyeblossoms=Objects.requireNonNull(value);}
    private final VanillaWorldRegistries registry = VanillaWorldRegistries.v26_4_1();
    private final Map<Integer, State> descriptions = new HashMap<>();
    private record TorchToggle(BlockPos pos,long when){}
    private final java.util.ArrayDeque<TorchToggle> torchToggles=new java.util.ArrayDeque<>();
    private final Map<BlockPos,Integer> torchCounts=new HashMap<>();
    private final NeighborUpdates neighbors;
    private final boolean ordinaryNotices;
    private final SignalQueries signals;
    private final ComparatorLogic comparators;
    private final LiveAnalogOutputs analog;
    private LiveSavedJukeboxes jukeboxes;
    void jukeboxes(LiveSavedJukeboxes owner){jukeboxes=Objects.requireNonNull(owner);analog.jukeboxes(owner);}
    void jukeboxStopped(BlockPos pos){
        int state=read(pos);
        neighbors.around(pos,blockKind(state),pos,null,null);
        analogChanged(pos);
    }
    private java.util.function.BiFunction<BlockPos,Direction,OptionalInt> frames=(p,d)->OptionalInt.empty();
    void bindFrameSignals(TicketedStockLevel level,LiveItemEntities items){
        Objects.requireNonNull(level);Objects.requireNonNull(items);
        frames=(p,d)->level.entitiesListed(new calcite.world.ChunkPos(p.x()>>4,p.z()>>4))
                ?items.frameSignal(p,d):OptionalInt.empty();
    }
    private final LivePistons pistons;
    private final LiveHoppers hoppers;
    final LiveNoteBlocks notes;
    final LiveBells bells;
    final StockEmptyCrafter crafters;
    private java.util.function.BiFunction<BlockPos,Integer,LiveSavedVibrations.Candidate> bellVibrations=(p,s)->null;
    void bellVibrations(java.util.function.BiFunction<BlockPos,Integer,LiveSavedVibrations.Candidate> prepare){
        bellVibrations=Objects.requireNonNull(prepare);
    }
    private LivePortalShape stockPortalShape;
    void bindStockPortalShape(TicketedStockLevel level){stockPortalShape=new LivePortalShape(level,world);}
    private LiveDrySulfur drySulfur;
    void bindStockDrySulfur(){drySulfur=new LiveDrySulfur(world,fluids);}
    private LiveStockStations campfireSignal;
    void bindStockCampfireSignal(LiveStockStations stations){campfireSignal=Objects.requireNonNull(stations);}
    private LiveScaffoldingSupport scaffolding;
    void bindStockScaffolding(){scaffolding=new LiveScaffoldingSupport(world,fluids,this::blockKind);}
    private boolean stockCompost;
    void bindStockCompost(){stockCompost=true;}
    private boolean stockFlowerPots;
    void bindStockFlowerPots(){stockFlowerPots=true;}
    private boolean stockCakeCandles;
    void bindStockCakeCandles(){stockCakeCandles=true;}
    private LiveDaylightDetectors daylight;
    void daylight(LiveDaylightDetectors owner){daylight=Objects.requireNonNull(owner);}
    boolean useDaylight(BlockPos pos,calcite.game.AuthoritativeMovement.Mode mode){
        if(daylight==null||mode!=calcite.game.AuthoritativeMovement.Mode.SURVIVAL
                &&mode!=calcite.game.AuthoritativeMovement.Mode.CREATIVE)return false;
        try{return daylight.invert(pos);}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    @FunctionalInterface interface PoweredSwingVibrations {
        LiveSavedVibrations.Candidate prepare(BlockPos pos,int expected,boolean opened);
    }
    private PoweredSwingVibrations trapdoorVibrations=(p,s,o)->null;
    private PoweredSwingVibrations doorVibrations=(p,s,o)->null;
    void doorVibrations(PoweredSwingVibrations output){doorVibrations=Objects.requireNonNull(output);}
    void trapdoorVibrations(PoweredSwingVibrations output){trapdoorVibrations=Objects.requireNonNull(output);}
    private java.util.function.ObjIntConsumer<BlockPos> emptyDispenserVibrations=(p,s)->{};
    void emptyDispenserVibrations(java.util.function.ObjIntConsumer<BlockPos> output){emptyDispenserVibrations=Objects.requireNonNull(output);}
    private java.util.function.Consumer<BlockPos> stoneButtonVibrations=p->{};
    void stoneButtonVibrations(java.util.function.Consumer<BlockPos> output){stoneButtonVibrations=Objects.requireNonNull(output);}
    private java.util.function.BiConsumer<BlockPos,Boolean> fenceGateVibrations=(p,opened)->{};
    void fenceGateVibrations(java.util.function.BiConsumer<BlockPos,Boolean> output){fenceGateVibrations=Objects.requireNonNull(output);}
    @FunctionalInterface public interface PlateCount { int count(Aabb box, boolean livingOnly); }
    private PlateCount plateCount = (box,living) -> 0;
    private boolean plateCountBound;
    private java.util.function.Consumer<BlockPos> scheduledPlateRelease=pos->{};
    void scheduledPlateRelease(java.util.function.Consumer<BlockPos> release){scheduledPlateRelease=Objects.requireNonNull(release);}
    private java.util.function.BiConsumer<BlockPos,Boolean> tripwireVibrations=(p,on)->{};
    void tripwireVibrations(java.util.function.BiConsumer<BlockPos,Boolean> output){tripwireVibrations=Objects.requireNonNull(output);}

    public LiveBlockUpdates(LivePlayWorld world, BlockIds ids, LiveFluidWorld fluids, int maxUpdates) {
        this.world = Objects.requireNonNull(world); this.ids = Objects.requireNonNull(ids);
        this.fluids = Objects.requireNonNull(fluids);
        world.targetPlacementKind(()->ids.id("minecraft:target"));
        world.observerPlacement(()->ids.id("minecraft:observer"),(pos,state)->diodeFront(state,pos));
        world.switchRemoval(this::attachedNeighbours);
        world.diodeRemoval((p,state)->diodeFront(state,p));
        waterBlocks = new LiveWaterBlocks(world, fluids, this::blockKind,
                pos -> liquidChanged(pos, fluids.state(pos)));
        waterBlocks.spongeNeighborBudget(maxUpdates);
        neighbors = new NeighborUpdates(this, maxUpdates);
        ordinaryNotices=maxUpdates!=0;
        analog = new LiveAnalogOutputs(world, this::name, this::prop, this::conductor);
        var signalWorld = new ComparatorLogic.World() {
            public int state(BlockPos pos) { return read(pos); }
            public SignalQueries.Kind kind(int s) { return LiveBlockUpdates.this.kind(s); }
            public boolean conductor(int s, BlockPos p) { return LiveBlockUpdates.this.conductor(s,p); }
            public boolean source(int s) { return LiveBlockUpdates.this.source(s); }
            public int weak(int s, BlockPos p, Direction d, boolean wires) { return LiveBlockUpdates.this.weak(s,p,d,wires); }
            public int strong(int s, BlockPos p, Direction d, boolean wires) { return LiveBlockUpdates.this.strong(s,p,d,wires); }
            public int wirePower(int s) { return LiveBlockUpdates.this.wirePower(s); }
            public OptionalInt analogOutput(BlockPos p,int s,Direction d) { return analog.output(p,s,d); }
            public OptionalInt frameSignal(BlockPos p,Direction d) { return frames.apply(p,d); }
        };
        signals = new SignalQueries(signalWorld);
        comparators = new ComparatorLogic(signalWorld);
        pistons = new LivePistons(world,this,signals);
        hoppers = new LiveHoppers(world,this);
        notes = new LiveNoteBlocks(this,world);
        bells = new LiveBells(world,world.stockLevel(),fluids);
        crafters = new StockEmptyCrafter(world,world.stockLevel(),this,fluids);
    }
    void cartographySound(BlockPos pos){
        fluids.stockSound(pos,"minecraft:ui.cartography_table.take_result",1F,1F);
    }
    private State describe(int state) {
        return descriptions.computeIfAbsent(state, id -> {
            String text = registry.commandText(id);
            int start = text.indexOf('[');
            String name = text.substring(0, start < 0 ? text.length() : start);
            var properties = new HashMap<String,String>();
            if (start >= 0) for (String part : text.substring(start + 1, text.length() - 1).split(",")) {
                int split = part.indexOf('=');
                if (split > 0) properties.put(part.substring(0, split), part.substring(split + 1));
            }
            return new State(name, Map.copyOf(properties));
        });
    }
    String name(int state) { return describe(state).name(); }
    String prop(int state, String key) { return describe(state).properties().get(key); }
    private boolean is(int state, String name) { return name(state).equals("minecraft:" + name); }
    boolean isAir(int state) { return is(state,"air")||is(state,"cave_air")||is(state,"void_air"); }
    private boolean flag(int state, String key) { return "true".equals(prop(state, key)); }
    int with(int state, String key, String value) {
        var properties = new HashMap<>(describe(state).properties());
        if (!properties.containsKey(key)) return state;
        properties.put(key, value);
        var tags = new HashMap<String,calcite.wire.NbtCodec.Tag>();
        properties.forEach((k,v) -> tags.put(k, new StringTag(v)));
        return registry.blockStates().decode(new CompoundTag(Map.of("id", new StringTag(name(state)),
                "properties", new CompoundTag(tags))));
    }
    @Override public OptionalInt state(BlockPos pos) { return world.state(pos); }
    int read(BlockPos pos) { return state(pos).orElse(0); }
    private void set(BlockPos pos, int state) {
        try { world.replace(pos, state); } catch (IOException failure) { throw new UncheckedIOException(failure); }
    }
    int blockKind(int state) { return ids.id(name(state)); }
    boolean redstoneItem(String item) {
        return fenceGateItem(item) || item.equals("minecraft:lever") || item.equals("minecraft:repeater") || item.equals("minecraft:comparator") || item.equals("minecraft:hopper") || item.equals("minecraft:redstone") || item.startsWith("minecraft:") &&
                (item.endsWith("_button") || item.endsWith("_pressure_plate"));
    }
    /** Resolve a mounted button, lever or plate against its actual support face. */
    OptionalInt redstonePlacement(String item,BlockPos at,PlayerBlockUse.Face face,float yaw) {
        if(!redstoneItem(item))return OptionalInt.empty();
        int s=registry.blockStates().decode(new StringTag(item.equals("minecraft:redstone")?"minecraft:redstone_wire":item));
        if(fenceGateItem(item)){
            // FenceGateBlock.getStateForPlacement uses the player's horizontal
            // direction, a perpendicular walls tag check and the real signal.
            // Keep the stock placement scope fully held; unknown inputs are
            // not treated as air at a column or build-height boundary.
            for(int x=-2;x<=2;x++)for(int y=-2;y<=2;y++)for(int z=-2;z<=2;z++)
                if(state(at.offset(x,y,z)).isEmpty())return OptionalInt.empty();
            Direction direction=horizontalYaw(yaw);
            boolean wall=direction==Direction.NORTH||direction==Direction.SOUTH
                    ?stockWall(read(Direction.WEST.move(at)))||stockWall(read(Direction.EAST.move(at)))
                    :stockWall(read(Direction.NORTH.move(at)))||stockWall(read(Direction.SOUTH.move(at)));
            boolean powered=signals.hasNeighbor(at,true);
            return OptionalInt.of(with(with(with(with(s,"facing",side(direction)),"open",Boolean.toString(powered)),
                    "powered",Boolean.toString(powered)),"in_wall",Boolean.toString(wall)));
        }
        if(item.equals("minecraft:redstone")) {
            var below=state(Direction.DOWN.move(at));
            if(below.isEmpty()||!fluids.fullFace(below.getAsInt(),Direction.UP))return OptionalInt.empty();
            for(var d:HORIZONTAL)s=with(s,side(d),"side");
            return OptionalInt.of(wireConnections(s,at));
        }
        if(item.equals("minecraft:hopper")) {
            Direction outward=Direction.valueOf(face.name());
            Direction toward=outward.opposite();
            if(toward==Direction.UP)toward=Direction.DOWN;
            s=with(s,"facing",toward.name().toLowerCase(java.util.Locale.ROOT));
            return OptionalInt.of(with(s,"enabled",Boolean.toString(!signals.hasNeighbor(at,true))));
        }
        if(item.equals("minecraft:repeater") || item.equals("minecraft:comparator")) {
            var below=state(Direction.DOWN.move(at));
            if(below.isEmpty()||!fluids.fullFace(below.getAsInt(),Direction.UP))return OptionalInt.empty();
            String facing=switch(Math.floorMod((int)Math.floor(yaw/90F+.5F),4)){
                case 0->"north";case 1->"east";case 2->"south";default->"west";};
            s=with(s,"facing",facing);
            if(item.equals("minecraft:comparator"))return OptionalInt.of(s);
            var direction=facing(s);
            return OptionalInt.of(with(s,"locked",Boolean.toString(signals.repeaterLocked(at,direction))));
        }
        if(item.endsWith("_pressure_plate")) {
            var below=Direction.DOWN.move(at);
            var support=state(below);
            return support.isPresent()&&fluids.fullFace(support.getAsInt(),Direction.UP)?OptionalInt.of(s):OptionalInt.empty();
        }
        Direction outward=Direction.valueOf(face.name());
        var support=state(outward.opposite().move(at));
        if(support.isEmpty()||!fluids.fullFace(support.getAsInt(),outward))return OptionalInt.empty();
        String mount=outward==Direction.UP?"floor":outward==Direction.DOWN?"ceiling":"wall";
        String facing=outward==Direction.UP||outward==Direction.DOWN
                ?switch(Math.floorMod((int)Math.floor(yaw/90F+.5F),4)){
                    case 0->"south";case 1->"west";case 2->"north";default->"east";}
                :outward.name().toLowerCase(java.util.Locale.ROOT);
        s=with(with(s,"face",mount),"facing",facing);
        return OptionalInt.of(with(s,"powered","false"));
    }
    /** Bind the live entity query for pressure plate checks on this level. */
    public void plateEntities(PlateCount count) { plateCount=Objects.requireNonNull(count);plateCountBound=true; }

    /** Invoke after each committed edit, including player and fluid edits. */
    public void changed(LiveChunkEditor.Edit edit) {
        changed(edit, 3);
    }
    /** Notify neighbors only when the caller requested it. Shape updates still run. */
    public void changed(LiveChunkEditor.Edit edit, int flags) {
        var packed = calcite.world.BlockPos.unpack(edit.block().packedPosition());
        var pos = new BlockPos(packed.x(), packed.y(), packed.z());
        int next = edit.block().stateId();
        if (!name(world.previousState()).equals(name(next))) {
            stationRetired.accept(pos);
            if(StockBellShape.handles(world.previousState()))bells.forget(pos);
            waterBlocks.placed(pos,next);
            fluidPlaced(pos,next);
            if(pistons.base(next))pistons.check(pos,next);
            if(is(world.previousState(),"hopper"))hoppers.forget(pos);
            if(is(next,"hopper"))world.blockEntity(pos).ifPresent(hoppers::resume);
        }
        // ComposterBlock.onPlace: the level-seven transition owns its ready tick.
        if(is(next,"composter")&&"7".equals(prop(next,"level")))
            world.scheduleBlock(blockKind(next),pos,20,0);
        // Native ScaffoldingBlock.onPlace also runs on its same-type distance/bottom writes.
        if(scaffolding!=null&&LiveScaffoldingSupport.dry(next))scaffolding.schedule(pos,next);
        var spongeWaterTicks=world.spongeWaterTicks(pos,next,flags);
        if(spongeWaterTicks!=null){
            // This scoped atomic source-water receipt already proved all six
            // native neighbor/shape owners, including still-present sources
            // whose final held palette is now air. Reproduce their native
            // water scheduling attempts; no other block effect is due here.
            // A reentrant wet publication carries a deferred receipt for
            // the existing after-publication sound hook to replay between
            // the inner and outer sounds, not before the inner sound here.
            if(next!=waterBlocks.wetSponge())waterBlocks.replaySpongeWaterTicks(spongeWaterTicks);
            return;
        }
        if ((flags & 1) != 0) neighbors.around(pos, blockKind(edit.block().stateId()), pos, null, null);
        if ((flags & 1) != 0 && (analog.output(pos,world.previousState(),Direction.NORTH).isPresent()
                || analog.output(pos,next,Direction.NORTH).isPresent())) analogChanged(pos);
        if((flags&16)==0)
            for (var d : Direction.values()) neighbors.shape(d.move(pos), d.opposite(), edit.block().stateId(), flags & 2, 511);
    }
    /** Notify a comparator beside a changed analog source or one block beyond a conductor. */
    public void analogChanged(BlockPos pos) {
        int source=blockKind(read(pos));
        for(var d:HORIZONTAL) {
            var beside=d.move(pos); var cell=state(beside);
            if(cell.isEmpty())continue;
            int s=cell.getAsInt();
            if(is(s,"comparator"))neighbors.simple(beside,source,pos,null);
            else if(conductor(s,beside)) {
                var beyond=d.move(beside); var far=state(beyond);
                if(far.isPresent()&&is(far.getAsInt(),"comparator"))neighbors.simple(beyond,source,pos,null);
            }
        }
    }
    /** Deferred native TreeFeature.updateShapeAtEdge face pair, after every
     * flags19 write has reached its real owner. */
    void stockTreeEdge(BlockPos pos,Direction direction)throws IOException{
        var other=direction.move(pos);int first=world.state(pos).orElseThrow(),second=world.state(other).orElseThrow();
        neighbors.shape(pos,direction,second,2,512);
        neighbors.shape(other,direction.opposite(),world.state(pos).orElseThrow(),2,512);
    }
    /** A multi-insert crafter destination must not collapse native visible
     * intermediate comparator changes into a single final notification. */
    boolean hasStockOutputComparator(BlockPos pos){
        for(var d:HORIZONTAL){
            var beside=d.move(pos);var cell=state(beside);if(cell.isEmpty())continue;
            int s=cell.getAsInt();if(is(s,"comparator"))return true;
            if(conductor(s,beside)){
                var far=state(d.move(beside));if(far.isPresent()&&is(far.getAsInt(),"comparator"))return true;
            }
        }
        return false;
    }
    private record ChestComparator(BlockPos receiver,int state,Direction facing,int output,int priority){}
    record ChestLootTick(int kind,BlockPos receiver,int priority){}
    record ChestLootNotices(java.util.List<ChestLootTick> attempts,java.util.List<BlockPos.ChunkPos> receivers){
        ChestLootNotices{attempts=java.util.List.copyOf(attempts);receivers=java.util.List.copyOf(receivers);}
    }
    /** Native unpack_loot commits its markers, then sets each placed slot
     * and runs output-signal notifications in N/E/S/W order. The admitted
     * held comparator branch only schedules work, without changing blocks.
     * Prepare those exact attempts on every intermediate private source row
     * before saving the final chest; do not mutate its queue before receipt.
     * All source/receiver columns remain in the same existing MCA and
     * ordinary stock comparator support/read boundaries must be explicit. */
    ChestLootNotices stockChestLootNotices(BlockPos pos,StockPendingChestPreparation.Result prepared,LiveItemEntities items)throws IOException{
        var receivers=new java.util.ArrayList<ChestComparator>();
        var columns=new java.util.LinkedHashSet<BlockPos.ChunkPos>();
        for(var d:HORIZONTAL){
            var beside=d.move(pos);var next=state(beside);if(next.isEmpty())return null;
            BlockPos receiver;int s;
            if(is(next.getAsInt(),"comparator")){
                receiver=beside;s=next.getAsInt();
            }else if(conductor(next.getAsInt(),beside)){
                var far=state(d.move(beside));if(far.isEmpty())return null;
                if(!is(far.getAsInt(),"comparator"))continue;
                if(!is(next.getAsInt(),"stone")||!items.stockChestLootFrameClear(pos)||frames.apply(pos,d.opposite()).isPresent())return null;
                receiver=d.move(beside);s=far.getAsInt();
                // The conductor's six direct inputs must be known inert
                // stock terrain, the chest or its own read-facing comparator.
                for(var side:Direction.values()){
                    var near=side.move(beside);var cell=state(near);
                    if(cell.isEmpty()||!near.equals(pos)&&!near.equals(receiver)&&
                            !is(cell.getAsInt(),"air")&&!is(cell.getAsInt(),"stone"))return null;
                }
                if(signals.signal(beside,d.opposite(),true)!=0)return null;
            }else continue;
            // Distinct current FULL columns can share the one exact inline
            // region receipt. Distinct MCA files cannot.
            if(!ordinaryNotices||(receiver.x()>>9)!=(pos.x()>>9)||(receiver.z()>>9)!=(pos.z()>>9)||facing(s)!=d.opposite())return null;
            var support=Direction.DOWN.move(receiver);
            if(fluids.rigidSupport(support,state(support).orElse(-1))!=1)return null;
            // Only existing known stock side signals and front diode priority;
            // no other pending input owner, shape or uncertain block read.
            Direction f=d.opposite();
            for(var side:HORIZONTAL)if(side!=f){
                var q=side.move(receiver);var cell=state(q);if(cell.isEmpty())return null;
                int v=cell.getAsInt();
                if(side==d){if(!is(v,"air")&&!is(v,"stone")&&!is(v,"repeater")&&!is(v,"comparator"))return null;}
                else if(!is(v,"air")&&!is(v,"stone")&&!is(v,"redstone_wire")&&!is(v,"redstone_block"))return null;
            }
            var row=world.blockEntity(receiver);
            if(row.isEmpty()||!world.uniqueBlockEntity(receiver,row.get()))return null;
            var fields=row.get().children();
            if(!java.util.Set.of("id","x","y","z","OutputSignal","keepPacked","components").containsAll(fields.keySet())||
                    !new StringTag("minecraft:comparator").equals(fields.get("id"))||
                    !(fields.get("OutputSignal") instanceof IntTag output)||output.value()<0||output.value()>15||
                    fields.containsKey("keepPacked")&&!new calcite.wire.NbtCodec.ByteTag((byte)0).equals(fields.get("keepPacked"))||
                    fields.containsKey("components")&&(!(fields.get("components") instanceof CompoundTag components)||!components.children().isEmpty()))return null;
            if(!world.stockChestComparatorQueueReady(receiver))return null;
            if(comparators.input(receiver,f)!=0)return null; // pending single chest, no other input
            columns.add(receiver.chunk());
            if(!world.willBlockTickThisTick(blockKind(s),receiver))
                receivers.add(new ChestComparator(receiver,s,f,output.value(),diodePrioritized(receiver,f)?-1:0));
        }
        if(receivers.isEmpty())return new ChestLootNotices(java.util.List.of(),java.util.List.copyOf(columns));
        var slots=new java.util.TreeMap<Integer,calcite.wire.NbtCodec.Tag>();
        var attempts=new java.util.ArrayList<ChestLootTick>();
        // Native fill.placed() is insertion order, NOT final sorted Items.
        for(var placement:prepared.fill().placed()){
            var fields=new java.util.LinkedHashMap<>(calcite.world.StockItemData.toSavedPlay(placement.stack()).children());
            fields.put("Slot",new calcite.wire.NbtCodec.ByteTag((byte)placement.slot()));
            slots.put(placement.slot(),new CompoundTag(fields));
            int input=analog.stockChestLootSignal(new calcite.wire.NbtCodec.ListTag(10,new java.util.ArrayList<>(slots.values())));
            for(var receiver:receivers){
                var value=comparators.calculateWithInput(receiver.receiver(),receiver.facing(),"subtract".equals(prop(receiver.state(),"mode")),input);
                if(value.output()!=receiver.output()||value.powered()!=flag(receiver.state(),"powered"))
                    attempts.add(new ChestLootTick(blockKind(receiver.state()),receiver.receiver(),receiver.priority()));
            }
        }
        return new ChestLootNotices(attempts,java.util.List.copyOf(columns));
    }
    private static final Direction[] SHAPE_ORDER={Direction.WEST,Direction.EAST,Direction.NORTH,Direction.SOUTH,Direction.DOWN,Direction.UP};
    void lidChanged(BlockPos pos,int state){
        for(var d:SHAPE_ORDER)neighbors.shape(d.move(pos),d.opposite(),state,3,512);
        neighbors.around(pos,blockKind(state),pos,null,null);
    }
    void trappedChanged(BlockPos pos,int state){
        int id=blockKind(state);
        neighbors.around(pos,id,pos,null,null);
        neighbors.around(Direction.DOWN.move(pos),id,pos,null,null);
    }
    /** Native BlockDataAccessor.setData: setChanged comparator output,
     * then sendBlockUpdated, after the existing saved inventory owner commits. */
    void stockContainerDataChanged(BlockPos pos){analogChanged(pos);fluids.blockChanged(pos);}
    void cloneNeighborUpdate(BlockPos pos,int previous){neighbors.around(pos,blockKind(previous),pos,null,null);}
    void templateNeighborUpdate(BlockPos pos){neighbors.around(pos,blockKind(read(pos)),pos,null,null);}
    void pistonNotify(BlockPos pos) {
        neighbors.around(pos,blockKind(read(pos)),pos,null,null);
    }
    void pistonBodyPush(LivePistons.BodyPush push){pistons.bodyPush(push);}
    void bindStockHopperStations(StockStationRecipes recipes){hoppers.bindStations(recipes);}
    private boolean stockScheduledDropper;
    void bindOrdinaryHopperRows(){hoppers.bindOrdinaryRows();stockScheduledDropper=true;}
    boolean tickOrdinaryHopperRow(BlockPos.ChunkPos column,CompoundTag row)throws IOException{return hoppers.tickOrdinaryRow(column,row);}
    void bindManagedHopperRows(){hoppers.bindManagedRows();}
    void tickManagedHopper(BlockPos pos,int state,java.util.Set<BlockPos> stores,LiveItemEntities.ManagedHopperItem suction,calcite.world.ManagedRuntimeLease lease)throws IOException{hoppers.tickManaged(pos,state,stores,suction,lease);}
    void resumeBlockEntity(calcite.wire.NbtCodec.CompoundTag entity) { pistons.resume(entity); hoppers.resume(entity); }
    void unloadBlockEntities(BlockPos.ChunkPos chunk) { hoppers.unload(chunk);notes.unload(chunk);bells.unload(chunk);stationUnloaded.accept(chunk); }
    int noteInstrument(BlockPos pos,int state){
        return calcite.world.StockNoteInstruments.update(state,read(pos.offset(0,1,0)),read(pos.offset(0,-1,0)));
    }
    boolean useNote(BlockPos pos){
        var current=state(pos);
        if(current.isEmpty()||!is(current.getAsInt(),"note_block"))return false;
        int tuned=with(current.getAsInt(),"note",Integer.toString((Integer.parseInt(prop(current.getAsInt(),"note"))+1)%25));
        try{
            if(world.replace(pos,tuned).isEmpty())return false;
        }catch(IOException failure){throw new UncheckedIOException(failure);}
        notes.play(pos,tuned);
        return true;
    }
    int floorHead(String item,BlockPos p,float yaw){
        int state=registry.blockStates().decode(new StringTag(item));
        state=with(state,"rotation",Integer.toString(Math.floorMod((int)Math.floor(yaw*16F/360F+.5F),16)));
        return with(state,"powered",Boolean.toString(signals.hasNeighbor(p,true)));
    }
    private static boolean stockPlantUser(calcite.game.AuthoritativeMovement.Mode mode){
        return mode==calcite.game.AuthoritativeMovement.Mode.SURVIVAL||mode==calcite.game.AuthoritativeMovement.Mode.CREATIVE;
    }
    /** FlowerPotBlock.useItemOn for the ordinary held stock plant. */
    PlayerBlockUse.BlockResult fillFlowerPot(BlockPos pos,int expected,calcite.wire.ScalarItemStacks.Stack held,
            calcite.game.AuthoritativeMovement.Mode mode,StockPlayInventoryOwner inventory,
            PlayerBlockUse.Effects<calcite.wire.ScalarItemStacks.Stack> effects){
        if(!stockFlowerPots||!StockFlowerPots.handles(expected))return PlayerBlockUse.BlockResult.EMPTY;
        if(!stockPlantUser(mode)||!Objects.equals(held,inventory.held()))return PlayerBlockUse.BlockResult.REFUSED;
        int next=StockFlowerPots.potted(held);
        if(next<0)return PlayerBlockUse.BlockResult.EMPTY;
        if(expected!=StockFlowerPots.EMPTY){effects.quiet();return PlayerBlockUse.BlockResult.DONE;}
        if(held==null||!held.patch().isEmpty())return PlayerBlockUse.BlockResult.REFUSED;
        Runnable finish=()->{
            if(!Objects.equals(held,inventory.held()))throw new IllegalStateException("flower pot held stock changed");
            inventory.countCustom("pot_flower");
            if(mode!=calcite.game.AuthoritativeMovement.Mode.CREATIVE&&!inventory.consumeHeld(held))
                throw new IllegalStateException("flower pot item commit changed");
        };
        try{return world.replaceFlowerPot(pos,expected,next,finish)?PlayerBlockUse.BlockResult.DONE:PlayerBlockUse.BlockResult.REFUSED;}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    /** FlowerPotBlock.useWithoutItem with a validated ordinary inventory result. */
    PlayerBlockUse.BlockResult emptyFlowerPot(BlockPos pos,int expected,calcite.game.AuthoritativeMovement.Mode mode,
            StockPlayInventoryOwner inventory,PlayerBlockUse.Effects<calcite.wire.ScalarItemStacks.Stack> effects){
        if(!stockFlowerPots||!StockFlowerPots.handles(expected))return PlayerBlockUse.BlockResult.PASS;
        if(!stockPlantUser(mode))return PlayerBlockUse.BlockResult.REFUSED;
        if(expected==StockFlowerPots.EMPTY){effects.quiet();return PlayerBlockUse.BlockResult.DONE;}
        var plant=StockFlowerPots.plant(expected);
        if(plant==null)return PlayerBlockUse.BlockResult.REFUSED;
        var give=inventory.prepareGive(plant,1);
        // Native discards the unfit remainder for infinite materials. Ordinary
        // survival overflow needs the distinct player-toss owner, not this slice.
        if(!give.overflow().isEmpty()&&mode!=calcite.game.AuthoritativeMovement.Mode.CREATIVE)return PlayerBlockUse.BlockResult.REFUSED;
        try{return world.replaceFlowerPot(pos,expected,StockFlowerPots.EMPTY,give::commit)?
                PlayerBlockUse.BlockResult.DONE:PlayerBlockUse.BlockResult.REFUSED;}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    /** Native CakeBlock.eat on a validated ordinary player status owner. */
    PlayerBlockUse.BlockResult eatPlainCake(BlockPos pos,int expected,calcite.game.AuthoritativeMovement.Mode mode,
            StockPlayInventoryOwner inventory,StockPlayVitals vitals){
        int next=StockCakeBites.next(expected);
        if(next<0||vitals==null)return PlayerBlockUse.BlockResult.PASS;
        if(!stockPlantUser(mode))return PlayerBlockUse.BlockResult.REFUSED;
        var status=vitals.status();
        if(status.health()<=0||mode!=calcite.game.AuthoritativeMovement.Mode.CREATIVE&&status.food()>=20)
            return PlayerBlockUse.BlockResult.PASS;
        int food=status.food();int saturation=Float.floatToRawIntBits(status.saturation());
        Runnable finish=()->{
            if(vitals.status()!=status||status.food()!=food||Float.floatToRawIntBits(status.saturation())!=saturation||status.health()<=0)
                throw new IllegalStateException("cake player status changed before receipt");
            inventory.countCustom("eat_cake_slice");
            status.eat(2,.1f);
        };
        try{return world.bitePlainCake(pos,expected,next,finish)?PlayerBlockUse.BlockResult.DONE:PlayerBlockUse.BlockResult.REFUSED;}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    /** Native CandleCakeBlock.eat: one ordinary bite, then the stock candle
     * loot after the block publication, then actual player handover. */
    PlayerBlockUse.BlockResult eatCandleCake(BlockPos pos,int expected,calcite.game.AuthoritativeMovement.Mode mode,
            StockPlayInventoryOwner inventory,StockPlayVitals vitals,LiveItemEntities items,
            StockBlockLoot loot,java.util.function.BooleanSupplier dropsOn){
        int next=StockCakeBites.candleCakeNext(expected);
        if(next<0||vitals==null||!stockCakeCandles)return PlayerBlockUse.BlockResult.PASS;
        if(!stockPlantUser(mode))return PlayerBlockUse.BlockResult.REFUSED;
        var status=vitals.status();
        if(status.health()<=0||mode!=calcite.game.AuthoritativeMovement.Mode.CREATIVE&&status.food()>=20)
            return PlayerBlockUse.BlockResult.PASS;
        var candle=StockCakeBites.candle(expected);
        if(candle==null||loot==null||dropsOn==null||!loot.supports(expected)||
                !loot.tableName(expected).orElse("").equals("minecraft:blocks/"+name(expected).substring("minecraft:".length())))
            return PlayerBlockUse.BlockResult.REFUSED;
        boolean drop=dropsOn.getAsBoolean();
        if(drop&&(items==null||!items.canStageSeededBlockDrop(pos)))return PlayerBlockUse.BlockResult.REFUSED;
        int food=status.food();int saturation=Float.floatToRawIntBits(status.saturation());
        Runnable finish=()->{
            if(vitals.status()!=status||status.food()!=food||Float.floatToRawIntBits(status.saturation())!=saturation||status.health()<=0)
                throw new IllegalStateException("candle cake player status changed before receipt");
            var random=fluids.random();
            var rolled=loot.drops(expected,null,random);
            if(!rolled.equals(java.util.List.of(candle)))throw new IllegalStateException("stock candle cake loot changed");
            if(drop)try{
                var reserve=items.prepareBlockDrops(pos,rolled,random).orElseThrow(()->new IllegalStateException("candle cake drop owner withdrew"));
                reserve.commit();
            }catch(IOException failure){throw new UncheckedIOException(failure);}
            else {
                // Native pop_resource draws its offset before checking block_drops.
                random.nextDouble();random.nextDouble();random.nextDouble();
            }
            inventory.countCustom("eat_cake_slice");status.eat(2,.1f);
        };
        try{return world.biteCandleCake(pos,expected,next,finish)?PlayerBlockUse.BlockResult.DONE:PlayerBlockUse.BlockResult.REFUSED;}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    /** Native CakeBlock.useItemOn: whole ordinary cake + stock candle. */
    PlayerBlockUse.BlockResult candleOnCake(BlockPos pos,int expected,calcite.wire.ScalarItemStacks.Stack held,
            calcite.game.AuthoritativeMovement.Mode mode,StockPlayInventoryOwner inventory){
        if(!stockCakeCandles||expected!=StockCakeCandles.WHOLE)return PlayerBlockUse.BlockResult.EMPTY;
        int next=StockCakeCandles.cake(held);
        if(next<0)return PlayerBlockUse.BlockResult.EMPTY;
        if(!stockPlantUser(mode)||held==null||!held.patch().isEmpty()||!Objects.equals(held,inventory.held()))
            return PlayerBlockUse.BlockResult.REFUSED;
        Runnable finish=()->{
            if(!Objects.equals(held,inventory.held()))throw new IllegalStateException("cake candle held stock changed");
            if(mode!=calcite.game.AuthoritativeMovement.Mode.CREATIVE&&!inventory.consumeHeld(held))
                throw new IllegalStateException("cake candle item commit changed");
            inventory.countUsed(held.item());
        };
        try{return world.placeCakeCandle(pos,expected,next,
                ()->fluids.stockSound(pos,"minecraft:block.cake.add_candle",1f,1f),finish)?
                PlayerBlockUse.BlockResult.DONE:PlayerBlockUse.BlockResult.REFUSED;}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    // The pinned 26.4.1 block registry holds 17 candle types followed
    // by the corresponding 17 candle cake types.
    static boolean stockCandleKind(int kind){return kind>=1044&&kind<=1077;}
    /** The in-place stock FireChargeItem.useOn branch only. Adjacent
     * fire placement, spread and all non-stock transforms are separate. */
    boolean chargeLight(BlockPos pos,int expected,calcite.wire.ScalarItemStacks.Stack held,
            calcite.game.AuthoritativeMovement.Mode mode,StockPlayInventoryOwner inventory){
        if(!stockCakeCandles||!stockPlantUser(mode)||held==null||!held.patch().isEmpty()
                ||!calcite.world.StockItemData.name(held.item()).equals("minecraft:fire_charge")
                ||!Objects.equals(held,inventory.held())||!StockChargeLight.lightable(world,pos,expected))return false;
        int next=with(expected,"lit","true");
        Runnable sound=()->{
            var random=fluids.random();float a=random.nextFloat(),b=random.nextFloat();
            fluids.stockSound(pos,"minecraft:item.firecharge.use",1f,(a-b)*.2f+1f);
        };
        Runnable finish=()->{
            if(!Objects.equals(held,inventory.held()))throw new IllegalStateException("held fire charge changed before receipt");
            if(mode!=calcite.game.AuthoritativeMovement.Mode.CREATIVE&&!inventory.consumeHeld(held))
                throw new IllegalStateException("fire charge item commit changed");
            inventory.countUsed(held.item());
        };
        try{return world.chargeLight(pos,expected,next,sound,finish);}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    /** Ordinarily worn, unenchanted stock flint/steel on an existing valid
     * virtual lightable block. Breaking and enchanted wear remain distinct. */
    boolean flintLight(BlockPos pos,int expected,calcite.wire.ScalarItemStacks.Stack held,
            calcite.game.AuthoritativeMovement.Mode mode,StockPlayInventoryOwner inventory){
        if(!stockCakeCandles||!stockPlantUser(mode)||!fluids.stockPlayerCategorySoundBound()||held==null||held.count()!=1
                ||!calcite.world.StockItemData.name(held.item()).equals("minecraft:flint_and_steel")
                ||!Objects.equals(held,inventory.held())||!StockChargeLight.lightable(world,pos,expected))return false;
        var codec=calcite.wire.ScalarItemStacks.builtin();
        for(var change:held.patch())if(change.component()!=calcite.wire.ScalarItemStacks.Component.DAMAGE
                ||!(change.value() instanceof calcite.wire.ScalarItemStacks.NumberValue))return false;
        if(!(codec.effective(held,calcite.wire.ScalarItemStacks.Component.MAX_DAMAGE) instanceof calcite.wire.ScalarItemStacks.NumberValue max)
                ||max.value()!=64)return false;
        int damage=codec.effective(held,calcite.wire.ScalarItemStacks.Component.DAMAGE) instanceof calcite.wire.ScalarItemStacks.NumberValue n?n.value():0;
        if(damage<0||damage>=max.value()||mode!=calcite.game.AuthoritativeMovement.Mode.CREATIVE&&damage>=max.value()-1)return false;
        int next=with(expected,"lit","true");
        Runnable sound=()->fluids.stockPlayerCategorySound(pos,"minecraft:item.flintandsteel.use",1f,
                fluids.random().nextFloat()*.4f+.8f);
        Runnable finish=()->{
            if(!Objects.equals(held,inventory.held()))throw new IllegalStateException("held flint tool changed before receipt");
            if(mode!=calcite.game.AuthoritativeMovement.Mode.CREATIVE&&!inventory.wearInHand(0,held,1))
                throw new IllegalStateException("ordinary flint tool wear changed");
            inventory.countUsed(held.item());
        };
        try{return world.flintLight(pos,expected,next,sound,finish);}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    boolean manualExtinguish(BlockPos pos,int expected,double hitY,calcite.game.AuthoritativeMovement.Mode mode){
        if(mode!=calcite.game.AuthoritativeMovement.Mode.SURVIVAL&&mode!=calcite.game.AuthoritativeMovement.Mode.CREATIVE)return false;
        int kind=registry.blockType(expected);
        if(!stockCandleKind(kind)||!flag(expected,"lit"))return false;
        if(kind<=1060&&flag(expected,"waterlogged"))return false;
        // CandleCakeBlock's candle hit is strictly above the middle of the cake.
        if(kind>=1061&&!(hitY-pos.y()>.5))return false;
        int next=with(expected,"lit","false");
        try{return world.replaceManualCandle(pos,expected,next,
                ()->fluids.stockSound(pos,"minecraft:block.candle.extinguish",1f,1f));}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    /** Native CAL-310 named stock BLOCK_INTERACT loot, pop_resource,
     * pick sound, then flags 2; no new listener or custom provider. */
    PlayerBlockUse.BlockResult harvestBerries(BlockPos pos,int expected,calcite.game.AuthoritativeMovement.Mode mode,
            LiveItemEntities items,StockBlockLoot loot,java.util.function.BooleanSupplier dropsOn){
        if(!stockCakeCandles||StockBerryHarvest.next(expected)<0)return PlayerBlockUse.BlockResult.PASS;
        if(!stockPlantUser(mode)||loot==null||dropsOn==null||!loot.supportsBerryHarvest(expected))
            return PlayerBlockUse.BlockResult.REFUSED;
        boolean drop=dropsOn.getAsBoolean();
        if(drop&&(items==null||!items.canStageSeededBlockDrop(pos)))return PlayerBlockUse.BlockResult.REFUSED;
        Runnable harvest=()->{
            var random=fluids.random();
            var rolled=loot.berryHarvest(expected,random);
            if(drop)try{
                items.prepareBlockDrops(pos,rolled,random).orElseThrow(()->new IllegalStateException("berry drop owner withdrew")).commit();
            }catch(IOException failure){throw new UncheckedIOException(failure);}
            else for(var stack:rolled){random.nextDouble();random.nextDouble();random.nextDouble();}
            float pitch=StockBerryHarvest.sweet(expected)?.8f+random.nextFloat()*.4f:random.nextFloat()*(1.2f-.8f)+.8f;
            fluids.stockSound(pos,StockBerryHarvest.sound(expected),1f,pitch);
        };
        try{return world.harvestBerries(pos,expected,StockBerryHarvest.next(expected),harvest)?
                PlayerBlockUse.BlockResult.DONE:PlayerBlockUse.BlockResult.REFUSED;}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    boolean quietEmptyLectern(int state,calcite.game.AuthoritativeMovement.Mode mode){
        return stockCakeCandles&&stockPlantUser(mode)&&StockLecternPlacement.empty(state);
    }
    @FunctionalInterface interface CauldronUseEvents{void post(BlockPos at,int state,String event);}
    private CauldronUseEvents cauldronUseEvents=(at,state,event)->{};
    void cauldronUseEvents(CauldronUseEvents output){cauldronUseEvents=Objects.requireNonNull(output);}
    /** The real stock cauldron interaction: native state, sound and
     * source-less event ordering precede the reserved hand/stat receipt. */
    PlayerBlockUse.BlockResult useStockCauldron(BlockPos pos,int expected,calcite.wire.ScalarItemStacks.Stack held,
            PlayerBlockUse.Hand hand,calcite.game.AuthoritativeMovement.Mode mode,StockPlayInventoryOwner inventory,
            PlayerBlockUse.Effects<calcite.wire.ScalarItemStacks.Stack> effects){
        if(!stockCakeCandles||!stockPlantUser(mode)||world.state(pos).orElse(-1)!=expected)return PlayerBlockUse.BlockResult.REFUSED;
        var above=world.state(pos.offset(0,1,0));
        var plan=StockCauldronUse.plan(expected,above.isPresent()&&fluids.waterType(fluids.liquid(above.getAsInt()).id()),held,
                mode==calcite.game.AuthoritativeMovement.Mode.CREATIVE);
        if(plan==null)return PlayerBlockUse.BlockResult.EMPTY;
        try{
            var receipt=inventory.prepareCauldronHand(hand==PlayerBlockUse.Hand.MAIN?0:1,held,plan);
            if(receipt==null||!world.replaceStockCauldron(pos,expected,plan.state()))return PlayerBlockUse.BlockResult.REFUSED;
            if(plan.handed()==StockCauldronUse.Handed.QUIET){effects.quiet();return PlayerBlockUse.BlockResult.DONE;}
            if(plan.lower())cauldronUseEvents.post(pos,plan.state(),"minecraft:block_change");
            if(plan.sound()!=null)fluids.stockSound(pos,"minecraft:"+plan.sound(),1f,1f);
            if(plan.event()!=null)cauldronUseEvents.post(pos,plan.state(),"minecraft:"+plan.event());
            receipt.commit().run();
            if(receipt.replaced())effects.replace(null);
            inventory.countCustom(plan.custom());
            if(plan.used()!=null)inventory.countUsed(calcite.world.StockItemData.id(plan.used()));
            return PlayerBlockUse.BlockResult.DONE;
        }catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    /** Native LecternBlock.placeBook for ordinary writable book content. */
    PlayerBlockUse.BlockResult insertLecternBook(BlockPos pos,int expected,calcite.wire.ScalarItemStacks.Stack held,
            calcite.game.AuthoritativeMovement.Mode mode,StockPlayInventoryOwner inventory){
        if(!stockCakeCandles||!StockLecternPlacement.empty(expected)||!StockLecternPlacement.book(held))
            return PlayerBlockUse.BlockResult.EMPTY;
        if(!stockPlantUser(mode)||flag(expected,"powered")||!Objects.equals(held,inventory.held()))return PlayerBlockUse.BlockResult.REFUSED;
        try{
            var book=StockLecternPlacement.bookTag(held);var old=world.blockEntity(pos);
            if(book==null||old.isEmpty()||!StockLecternPlacement.row(pos,old.get()))return PlayerBlockUse.BlockResult.REFUSED;
            int next=with(expected,"has_book","true");
            Runnable finish=()->{
                // The existing non-experimental source orientation consumes no RNG.
                neighbors.around(Direction.DOWN.move(pos),blockKind(expected),pos,null,null);
                fluids.stockSound(pos,"minecraft:item.book.put",1f,1f);
                if(!Objects.equals(held,inventory.held()))throw new IllegalStateException("lectern held book changed before receipt");
                if(mode!=calcite.game.AuthoritativeMovement.Mode.CREATIVE&&!inventory.consumeHeld(held))
                    throw new IllegalStateException("lectern held book changed");
            };
            return world.insertLecternBook(pos,expected,next,old.get(),book,()->prepareLecternOldNotices(pos),finish)?
                    PlayerBlockUse.BlockResult.DONE:PlayerBlockUse.BlockResult.REFUSED;
        }catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    private record LecternTick(int kind,BlockPos pos,int priority){}
    /** Native setChanged while the actual old empty lectern still exists.
     * Ordinary supported comparator neighborChanged here only schedules a
     * tick; reserve that decision before replacing the state and publish it
     * after the physical receipt, before the normal flags3 notification. */
    private Runnable prepareLecternOldNotices(BlockPos source){
        var proposed=new java.util.ArrayList<LecternTick>();
        for(var d:HORIZONTAL){
            var beside=d.move(source);var first=state(beside);
            if(first.isEmpty())return null;
            var beyond=d.move(beside);var second=state(beyond);
            if(second.isEmpty())return null;
            BlockPos receiver;int s;
            if(is(first.getAsInt(),"comparator")){receiver=beside;s=first.getAsInt();}
            else if(conductor(first.getAsInt(),beside)&&is(second.getAsInt(),"comparator")){
                // This scoped source only crosses an ordinary static solid;
                // other conductor or frame/input ownership remains separate.
                if(!is(first.getAsInt(),"stone")||frames.apply(source,d.opposite()).isPresent())return null;
                receiver=beyond;s=second.getAsInt();
            }else continue;
            if(!ordinaryNotices)continue;
            var below=Direction.DOWN.move(receiver);
            if(facing(s)!=d.opposite()||fluids.rigidSupport(below,state(below).orElse(-1))!=1)return null;
            var row=world.blockEntity(receiver);
            if(row.isEmpty()||!world.uniqueBlockEntity(receiver,row.get()))return null;
            var fields=row.get().children();
            if(!new StringTag("minecraft:comparator").equals(fields.get("id"))
                    ||!(fields.get("OutputSignal") instanceof IntTag signal)||signal.value()<0||signal.value()>15)return null;
            int kind=blockKind(s);
            if(world.willBlockTickThisTick(kind,receiver))continue;
            var result=comparators.calculate(receiver,d.opposite(),"subtract".equals(prop(s,"mode")));
            // Know precisely that the old input is the empty lectern. Do not
            // silently unpack another input owner or reorder its callbacks.
            if(comparators.input(receiver,d.opposite())!=0||result.output()!=0||result.powered())return null;
            if(signal.value()!=0||flag(s,"powered"))
                proposed.add(new LecternTick(kind,receiver,diodePrioritized(receiver,d.opposite())?-1:0));
        }
        return ()->{for(var tick:proposed)world.scheduleBlock(tick.kind(),tick.pos(),2,tick.priority());};
    }
    /** Native chiseled bookshelf addBook/removeBook through the selected
     * stock face slot and actual held canonical saved book row. */
    PlayerBlockUse.BlockResult useChiseledBookshelf(PlayerBlockUse.Hit hit,int expected,calcite.wire.ScalarItemStacks.Stack held,
            calcite.game.AuthoritativeMovement.Mode mode,StockPlayInventoryOwner inventory,boolean remove,
            PlayerBlockUse.Effects<calcite.wire.ScalarItemStacks.Stack> effects){
        if(!stockCakeCandles||!StockChiseledBookshelf.handles(expected))return remove?PlayerBlockUse.BlockResult.PASS:PlayerBlockUse.BlockResult.EMPTY;
        if(!remove&&!StockChiseledBookshelf.book(held))return PlayerBlockUse.BlockResult.EMPTY;
        int slot=StockChiseledBookshelf.slot(expected,hit);
        if(slot<0)return PlayerBlockUse.BlockResult.PASS;
        if(!stockPlantUser(mode))return PlayerBlockUse.BlockResult.REFUSED;
        boolean occupied=StockChiseledBookshelf.occupied(expected,slot);
        if(!remove&&occupied)return PlayerBlockUse.BlockResult.EMPTY;
        if(remove&&!occupied){effects.quiet();return PlayerBlockUse.BlockResult.DONE;}
        var pos=hit.pos();var old=world.blockEntity(pos);
        var books=old.isEmpty()?null:StockChiseledBookshelf.read(pos,expected,old.get());
        if(books==null)return PlayerBlockUse.BlockResult.REFUSED;
        var book=remove?books.stacks()[slot]:held;
        if(book==null)return PlayerBlockUse.BlockResult.REFUSED;
        var tag=StockChiseledBookshelf.bookTag(book);
        if(tag==null||!Objects.equals(held,inventory.held()))return PlayerBlockUse.BlockResult.REFUSED;
        var give=remove?inventory.prepareGive(book,1):null;
        // Native overflow is a distinct server-only hand item spill. Refuse
        // that unsupported case rather than discarding or inventing its RNG.
        if(give!=null&&!give.overflow().isEmpty())return PlayerBlockUse.BlockResult.REFUSED;
        int next=with(expected,"slot_"+slot+"_occupied",Boolean.toString(!remove));
        Runnable finish=()->{
            String sound="minecraft:block.chiseled_bookshelf."+(remove?"pickup":"insert")+(StockChiseledBookshelf.enchanted(book)?".enchanted":"");
            fluids.stockSound(pos,sound,1f,1f);
            if(!Objects.equals(held,inventory.held()))throw new IllegalStateException("bookshelf hand changed before receipt");
            if(remove)give.commit();
            else {
                inventory.countUsed(held.item());
                if(mode!=calcite.game.AuthoritativeMovement.Mode.CREATIVE&&!inventory.consumeHeld(held))throw new IllegalStateException("bookshelf held book changed");
            }
        };
        try{return world.useChiseledBookshelf(pos,expected,next,old.get(),slot,remove?null:tag,finish)?
                PlayerBlockUse.BlockResult.DONE:PlayerBlockUse.BlockResult.REFUSED;}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    /** Native ComposterBlock.extractProduce on the actual seeded item owner. */
    PlayerBlockUse.BlockResult harvestComposter(BlockPos pos,int expected,calcite.game.AuthoritativeMovement.Mode mode,
            LiveItemEntities items){
        if(!stockCompost||!is(expected,"composter")||!"8".equals(prop(expected,"level")))return PlayerBlockUse.BlockResult.PASS;
        if(!stockPlantUser(mode)||items==null||!items.canStageSeededBlockDrop(pos))return PlayerBlockUse.BlockResult.REFUSED;
        int next=with(expected,"level","0");
        Runnable produce=()->{
            var random=fluids.random();
            // Native offsetRandomXZ does these two operations in f32 before
            // the offset is widened and added to the block center.
            double dx=(random.nextFloat()-.5f)*.7f,dz=(random.nextFloat()-.5f)*.7f;
            var at=new calcite.game.Vec3(pos.x()+.5+dx,pos.y()+1.01,pos.z()+.5+dz);
            var item=new calcite.wire.ScalarItemStacks.Stack(calcite.world.StockItemData.id("minecraft:bone_meal"),1,java.util.List.of());
            try{items.prepareCommandDrops(at,java.util.List.of(item),random).orElseThrow(()->
                    new IllegalStateException("composter produce owner withdrew")).commit();}
            catch(IOException failure){throw new UncheckedIOException(failure);}
        };
        try{return world.harvestComposter(pos,expected,next,produce,
                ()->fluids.stockSound(pos,"minecraft:block.composter.empty",1f,1f))?
                PlayerBlockUse.BlockResult.DONE:PlayerBlockUse.BlockResult.REFUSED;}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    /** The actual pose cycle only: axe revival/wax/scrape remain separate. */
    PlayerBlockUse.BlockResult cycleStatuePose(BlockPos pos,int expected,calcite.wire.ScalarItemStacks.Stack held,
            calcite.game.AuthoritativeMovement.Mode mode,StockPlayInventoryOwner inventory){
        if(!stockCakeCandles||!StockStatuePose.handles(expected))return PlayerBlockUse.BlockResult.EMPTY;
        if(StockStatuePose.passes(expected,held))return PlayerBlockUse.BlockResult.PASS;
        if(!stockPlantUser(mode)||!Objects.equals(held,inventory.held()))return PlayerBlockUse.BlockResult.REFUSED;
        var pose=StockStatuePose.next(prop(expected,"copper_golem_pose"));if(pose==null)return PlayerBlockUse.BlockResult.REFUSED;
        try{return world.cycleStatuePose(pos,expected,with(expected,"copper_golem_pose",pose),
                ()->fluids.stockSound(pos,"minecraft:entity.copper_golem_become_statue",1f,1f))?
                PlayerBlockUse.BlockResult.DONE:PlayerBlockUse.BlockResult.REFUSED;}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    /** Main-hand ordinary stock compostable item use. Unknown provider
     * names/stack patches and custom packs never acquire an action. */
    PlayerBlockUse.BlockResult feedComposter(BlockPos pos,calcite.wire.ScalarItemStacks.Stack held,
            calcite.game.AuthoritativeMovement.Mode mode,StockPlayInventoryOwner inventory){
        if(!stockCompost||mode!=calcite.game.AuthoritativeMovement.Mode.SURVIVAL
                &&mode!=calcite.game.AuthoritativeMovement.Mode.CREATIVE
                ||!Objects.equals(held,inventory.held()))return PlayerBlockUse.BlockResult.EMPTY;
        var current=state(pos);
        if(current.isEmpty()||!is(current.getAsInt(),"composter"))return PlayerBlockUse.BlockResult.EMPTY;
        var weight=StockCompostProvider.threshold(held);
        if(weight.isEmpty())return PlayerBlockUse.BlockResult.EMPTY;
        int s=current.getAsInt(),fill=Integer.parseInt(prop(s,"level"));
        if(fill>=8)return PlayerBlockUse.BlockResult.EMPTY;
        if(fill==7)return PlayerBlockUse.BlockResult.DONE;
        boolean rises=StockCompostProvider.rises(weight.getAsInt(),fill,fluids.random());
        int next=rises?with(s,"level",Integer.toString(fill+1)):s;
        Runnable finish=()->{
            // Actual Handed.Spent / ITEM_USED occur only for levels below seven.
            if(!Objects.equals(held,inventory.held()))throw new IllegalStateException("compost held stock changed");
            if(rises&&fill==6)world.scheduleBlock(blockKind(s),pos,20,0);
            fluids.event(pos,1500,rises?1:0);
            inventory.countUsed(held.item());
            if(mode!=calcite.game.AuthoritativeMovement.Mode.CREATIVE&&!inventory.consumeHeld(held))
                throw new IllegalStateException("compost item commit changed");
        };
        if(rises)try{
            if(!world.replaceComposterLevel(pos,s,next,finish))return PlayerBlockUse.BlockResult.REFUSED;
        }catch(IOException failure){throw new UncheckedIOException(failure);}
        else finish.run();
        return PlayerBlockUse.BlockResult.DONE;
    }
    /** Called after the ordinary use gate and reach checks. */
    public boolean useLever(BlockPos pos) {
        var current = state(pos);
        if (current.isEmpty() || !is(current.getAsInt(), "lever")) return false;
        int s = current.getAsInt();
        try {
            if (world.replace(pos, with(s, "powered", Boolean.toString(!flag(s, "powered")))).isEmpty()) return false;
            attachedNeighbours(pos,s);
            fluids.stockSound(pos,"minecraft:block.lever.click",.3f,flag(s,"powered")?.5f:.6f);
            return true;
        }
        catch (IOException failure) { throw new UncheckedIOException(failure); }
    }
    /** Press a stock button and schedule its release on the level clock. */
    public boolean useButton(BlockPos pos) {return useButton(pos,-1);}
    public boolean useButton(BlockPos pos,int player) {
        var current = state(pos);
        if (current.isEmpty() || !button(current.getAsInt())) return false;
        int s = current.getAsInt();
        if (flag(s,"powered")) return true;
        try {
            if (world.replace(pos, with(s,"powered","true")).isEmpty()) return false;
            attachedNeighbours(pos,s);
            world.scheduleBlock(blockKind(s),pos,buttonDelay(s),0);
            buttonClick(s,pos,true,player);
            return true;
        } catch (IOException failure) { throw new UncheckedIOException(failure); }
    }
    /** FenceGateBlock.useWithoutItem. Opening may turn the gate away from the player. */
    public boolean useFenceGate(BlockPos pos,float yaw,int player) {
        var current=state(pos);
        if(current.isEmpty()||!fenceGate(current.getAsInt()))return false;
        int s=current.getAsInt();
        boolean open=!flag(s,"open");
        int next=with(s,"open",Boolean.toString(open));
        if(open){
            Direction looking=horizontalYaw(yaw);
            if(facing(s)==looking.opposite())next=with(next,"facing",side(looking));
        }
        try {
            if(world.replace(pos,next,10).isEmpty())return false;
        }catch(IOException failure){throw new UncheckedIOException(failure);}
        fenceGateSound(pos,s,open,player);
        return true;
    }
    private static Direction horizontalYaw(float yaw){
        // Direction.fromYRot, using the f32 player's yaw promoted to f64.
        return switch(((int)Math.floor((double)yaw/90.0+.5))&3){
            case 0 -> Direction.SOUTH;
            case 1 -> Direction.WEST;
            case 2 -> Direction.NORTH;
            default -> Direction.EAST;
        };
    }
    private void fenceGateSound(BlockPos pos,int s,boolean open,int except){
        String material=switch(registry.blockType(s)){
            case 695 -> "cherry_wood_";
            case 700 -> "bamboo_wood_";
            case 993,994 -> "nether_wood_";
            default -> "";
        };
        float pitch=fluids.random().nextFloat()*.1f+.9f;
        fluids.stockSound(pos,"minecraft:block."+material+"fence_gate."+(open?"open":"close"),1f,pitch,except);
    }
    /** Ordinary stock DoorBlock.useWithoutItem for a physically held intact pair. */
    public boolean useDoor(BlockPos pos,int player) {
        var current=state(pos);
        if(current.isEmpty())return false;
        int s=current.getAsInt();
        if(!stockDoor(s)||registry.blockType(s)==308)return false; // Iron is not hand-operable.
        boolean lower="lower".equals(prop(s,"half"));
        var other=pos.offset(0,lower?1:-1,0);
        var counterpart=state(other);
        String opposite=lower?"upper":"lower";
        if(counterpart.isEmpty()||registry.blockType(counterpart.getAsInt())!=registry.blockType(s)
                ||!opposite.equals(prop(counterpart.getAsInt(),"half")))return false;
        var support=state(pos.offset(0,lower?-1:-2,0));
        if(support.isEmpty()||!fluids.fullFace(support.getAsInt(),Direction.UP))return false;
        boolean open=!flag(s,"open");
        int next=with(s,"open",Boolean.toString(open));
        try {
            if(world.replace(pos,next,10).isEmpty())return false;
            // The other half follows through the native shape notification, not an
            // independent interaction or extra sound. Require its actual receipt.
            if(state(other).orElse(-1)!=with(next,"half",opposite))
                throw new IOException("stock door counterpart not updated");
        }catch(IOException failure){throw new UncheckedIOException(failure);}
        doorSound(pos,s,open,player);
        return true;
    }
    private void doorSound(BlockPos pos,int s,boolean open,int except){
        String material=switch(registry.blockType(s)){
            case 308 -> "iron";
            case 715 -> "cherry_wood";
            case 720 -> "bamboo_wood";
            case 999,1000 -> "nether_wood";
            case 1190,1191,1192,1193,1194,1195,1196,1197 -> "copper";
            default -> "wooden";
        };
        float pitch=fluids.random().nextFloat()*.1f+.9f;
        fluids.stockSound(pos,"minecraft:block."+material+"_door."+(open?"open":"close"),1f,pitch,except);
    }
    private boolean stockDoor(int s){return stockDoorKind(registry.blockType(s));}
    static boolean stockDoorKind(int kind){
        return switch(kind){
            case 265,308,711,712,713,714,715,716,717,718,719,720,999,1000,
                 1190,1191,1192,1193,1194,1195,1196,1197 -> true;
            default -> false;
        };
    }
    /** Only the native weathering lower half and its matching, supported,
     * unpowered counterpart. Shape/power effects outside this ordinary
     * local source remain with their existing owners. */
    boolean weatherCopperDoorReady(BlockPos pos,int expected,int next){
        if(!LiveCopperWeathering.lowerDoor(expected)||LiveCopperWeathering.doorNext(expected)!=next||
                next<0||state(pos).orElse(-1)!=expected||flag(expected,"powered"))return false;
        var upper=pos.offset(0,1,0);
        var support=state(pos.offset(0,-1,0));
        return state(upper).orElse(-1)==with(expected,"half","upper")&&support.isPresent()&&
                fluids.fullFace(support.getAsInt(),Direction.UP)&&
                !signals.hasNeighbor(pos,true)&&!signals.hasNeighbor(upper,true);
    }
    boolean weatherCopperDoor(BlockPos pos,int expected,int next)throws IOException{
        if(!weatherCopperDoorReady(pos,expected,next))return false;
        return world.replaceStockWeatheredCopperDoorPair(pos,expected,next,pos.offset(0,1,0),
                with(expected,"half","upper"),with(next,"half","upper"));
    }
    /** Native DoorBlock.neighborChanged for an intact, fully held stock pair. */
    private void doorPower(BlockPos pos,int s,int source,boolean poweredHere){
        if(source==blockKind(s))return;
        boolean lower="lower".equals(prop(s,"half"));
        var other=pos.offset(0,lower?1:-1,0);
        String opposite=lower?"upper":"lower";
        int oldOther=with(s,"half",opposite);
        if(state(other).orElse(-1)!=oldOther)return; // Refuse missing or inconsistent halves.
        var support=state(pos.offset(0,lower?-1:-2,0));
        if(support.isEmpty()||!fluids.fullFace(support.getAsInt(),Direction.UP))return;
        boolean powered=poweredHere||signals.hasNeighbor(other,true);
        if(powered==flag(s,"powered"))return;
        int next=with(with(s,"powered",Boolean.toString(powered)),"open",Boolean.toString(powered));
        int nextOther=with(next,"half",opposite);
        boolean swing=flag(s,"open")!=powered;
        Runnable before=swing?()->doorSound(pos,s,powered,-1):null;
        try{world.replacePoweredDoorPair(pos,s,next,other,oldOther,nextOther,before,swing?()->doorVibrations.prepare(pos,s,powered):null);}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    /** Ordinary manually opened stock trapdoor; iron remains non-hand-operable. */
    public boolean useTrapdoor(BlockPos pos,int player) {
        var current=state(pos);
        if(current.isEmpty())return false;
        int s=current.getAsInt();
        String material=trapdoorMaterial(registry.blockType(s));
        if(material==null||registry.blockType(s)==584)return false; // Iron is not opened by hand.
        boolean open=!flag(s,"open");
        int next=with(s,"open",Boolean.toString(open));
        try {
            if(world.replace(pos,next,2).isEmpty())return false;
        } catch(IOException failure){throw new UncheckedIOException(failure);}
        if(flag(next,"waterlogged"))fluids.scheduleDefault(pos,fluids.waterFluid());
        trapdoorSound(pos,material,open,player);
        return true;
    }
    /** Pinned CAL-2676 toggle facts, including iron for redstone receivers. */
    static String trapdoorMaterial(int kind){
        return switch(kind){
            case 369,370,371,372,373,375,376,377,378 -> "wooden";
            case 374 -> "cherry_wood";
            case 379 -> "bamboo_wood";
            case 584 -> "iron";
            case 991,992 -> "nether_wood";
            case 1198,1199,1200,1201,1202,1203,1204,1205 -> "copper";
            default -> null;
        };
    }
    private void trapdoorSound(BlockPos pos,String material,boolean open,int except){
        float pitch=fluids.random().nextFloat()*.1f+.9f;
        fluids.stockSound(pos,"minecraft:block."+material+"_trapdoor."+(open?"open":"close"),1f,pitch,except);
    }
    private void trapdoorPower(BlockPos pos,int s,boolean powered,String material){
        if(powered==flag(s,"powered"))return;
        int next=with(with(s,"open",Boolean.toString(powered)),"powered",Boolean.toString(powered));
        // Native orders sound before the block's publication and water after it.
        // Keep callbacks with the one durable stock receipt so a failed write
        // cannot consume the float, emit the sound or lose the pending water check.
        boolean swing=flag(s,"open")!=powered;
        Runnable before=swing?()->trapdoorSound(pos,material,powered,-1):null;
        Runnable after=flag(next,"waterlogged")?()->fluids.scheduleDefault(pos,fluids.waterFluid()):null;
        try{world.replacePoweredTrapdoor(pos,s,next,before,after,swing?()->trapdoorVibrations.prepare(pos,s,powered):null);}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    @FunctionalInterface interface AxeStripEvent{
        void post(BlockPos pos,int before,int after,java.util.UUID source);
    }
    private AxeStripEvent axeStripEvents=(p,b,a,source)->{};
    void axeStripEvents(AxeStripEvent output){axeStripEvents=Objects.requireNonNull(output);}
    /** The actual held stock axe owner, not a block-name command or a
     * placement fallback. State and tool are checked before the physical edit. */
    boolean stripAxe(BlockPos pos,int expected,calcite.wire.ScalarItemStacks.Stack held,
            PlayerBlockUse.Hand hand,calcite.wire.ScalarItemStacks.Stack offhand,boolean shift,
            calcite.game.AuthoritativeMovement.Mode mode,int player,java.util.UUID source,StockPlayInventoryOwner inventory){
        if(player<0||source==null||world.state(pos).orElse(-1)!=expected)return false;
        int slot=hand==PlayerBlockUse.Hand.MAIN?36+inventory.selected():45;
        if(!Objects.equals(held,inventory.inventory().menuSlot(slot))||
                !Objects.equals(offhand,inventory.inventory().menuSlot(45)))return false;
        int next=StockAxeStrip.plan(expected,held,hand,offhand,shift,mode);
        if(next<0)return false;
        try{if(world.replace(pos,next,11).isEmpty())return false;}
        catch(IOException failure){throw new UncheckedIOException(failure);}
        if(mode!=calcite.game.AuthoritativeMovement.Mode.CREATIVE&&
                !inventory.wearInHand(hand==PlayerBlockUse.Hand.MAIN?0:1,held,1))
            throw new IllegalStateException("stock axe changed during committed strip");
        fluids.stockSound(pos,"minecraft:item.axe.strip",1f,1f,player);
        axeStripEvents.post(pos,expected,next,source);
        inventory.countUsed(held.item());
        return true;
    }
    private LiveMatureSapling stockTreeMeal;
    void bindStockTreeMeal(LiveMatureSapling owner){stockTreeMeal=Objects.requireNonNull(owner);}
    boolean handlesStockMeal(int state){return StockBoneMeal.handles(state)||stockTreeMeal!=null&&LiveMatureSapling.supports(state);}
    boolean growStockPlant(BlockPos clicked,int expected,int minY,int maxY,java.util.function.Predicate<BlockPos> allowed)throws IOException{
        if(!(fluids.random() instanceof StockLevelRandom random))return false;
        if(stockTreeMeal!=null&&LiveMatureSapling.supports(expected))return stockTreeMeal.meal(expected,clicked,random,minY,maxY,allowed);
        return StockBoneMeal.grow(new StockBoneMeal.Level(){
            public int get(BlockPos p){return world.state(p).orElse(-1);}
            public boolean height(BlockPos p){return p.y()>=minY&&p.y()<maxY;}
            public int light(BlockPos p){return Math.max(world.light(p,false),world.hasSky()?world.light(p,true):0);}
            public boolean writable(BlockPos p,int s)throws IOException{return height(p)&&allowed.test(p)&&world.stockPlantCell(p,s);}
            public boolean put(BlockPos p,int s,int flags)throws IOException{return world.replace(p,s,flags).isPresent();}
        },clicked,expected,random);
    }
    void stockMealEvent(BlockPos p,int except){fluids.eventFrom(p,1505,15,except);}
    private AxeStripEvent soilToolEvents=(p,b,a,source)->{};
    void soilToolEvents(AxeStripEvent output){soilToolEvents=Objects.requireNonNull(output);}
    /** Stock hoe/shovel authored soil transforms. No supplied component,
     * alternate loot table, arbitrary face-drop or new permission accepted. */
    boolean transformStockSoil(BlockPos pos,int expected,calcite.wire.ScalarItemStacks.Stack held,
            PlayerBlockUse.Hand hand,PlayerBlockUse.Face face,calcite.wire.ScalarItemStacks.Stack offhand,boolean shift,
            calcite.game.AuthoritativeMovement.Mode mode,int player,java.util.UUID source,StockPlayInventoryOwner inventory,
            LiveItemEntities items,StockBlockLoot loot,java.util.function.BooleanSupplier dropsOn,java.util.Set<java.util.UUID> online){
        if(!stockCakeCandles||player<0||source==null||world.state(pos).orElse(-1)!=expected)return false;
        int slot=hand==PlayerBlockUse.Hand.MAIN?36+inventory.selected():45;
        if(!Objects.equals(held,inventory.inventory().menuSlot(slot))||!Objects.equals(offhand,inventory.inventory().menuSlot(45)))return false;
        var plan=StockSoilTool.plan(expected,world.state(pos.offset(0,1,0)).orElse(-1),face,held,hand,offhand,shift,mode);
        if(plan==null)return false;
        boolean drop=plan.roots()&&dropsOn!=null&&dropsOn.getAsBoolean();
        if(plan.roots()&&(loot==null||!loot.stockSoilRootsReady()||dropsOn==null||online==null||!online.contains(source)||
                !(fluids.random() instanceof StockLevelRandom)||drop&&(items==null||!items.canStageStockRoots(face.neighbor(pos)))))return false;
        Runnable before=()->{
            if(plan.roots()){
                var roots=loot.stockSoilRoots();var toss=StockSoilTool.pop(pos,face,fluids.random());
                if(drop)try{items.stockRootsDrop(toss,roots,online);}catch(IOException failure){throw new UncheckedIOException(failure);}
            }
            if(mode!=calcite.game.AuthoritativeMovement.Mode.CREATIVE&&
                    !inventory.wearInHand(hand==PlayerBlockUse.Hand.MAIN?0:1,held,1))
                throw new IllegalStateException("stock soil tool changed during committed use");
        };
        Runnable after=()->{
            fluids.stockSound(pos,plan.sound(),1F,1F,player);
            soilToolEvents.post(pos,expected,plan.state(),source);
            inventory.countUsed(held.item());
        };
        try{return world.replaceStockSoilTool(pos,expected,plan.state(),before,after);}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }

    private AxeStripEvent copperToolEvents=(p,b,a,source)->{};
    void copperToolEvents(AxeStripEvent output){copperToolEvents=Objects.requireNonNull(output);}
    boolean stockCopperToolsActive(){return stockCakeCandles;}
    /** Native axe updateFromNeighbourShapes, for the actual held dry
     * stock geometry. No unsupported target removal or water schedule. */
    private int copperToolShape(BlockPos pos,int next){
        for(var d:SHAPE_ORDER)if(world.state(d.move(pos)).isEmpty())return -1;
        if(LiveStairShape.handles(next)){
            String shape=LiveStairShape.updated(next,d->world.state(d.move(pos)).orElse(-1));
            if(shape==null)return -1;
            return with(next,"shape",shape);
        }
        if(StockCopperTools.bar(next)){
            for(var d:SHAPE_ORDER){
                if(d==Direction.DOWN||d==Direction.UP)continue;
                int neighbor=world.state(d.move(pos)).orElseThrow();
                boolean linked=LiveFencePaneSupport.pane(neighbor)||fluids.wallJoin(neighbor)==1;
                int join=LiveFencePaneSupport.join(linked,fluids.connectionException(neighbor),
                        ()->fluids.growingPlantSupport(d.move(pos),neighbor,d.opposite()));
                if(join<0)return -1;
                next=with(next,side(d),Boolean.toString(join==1));
            }
        }
        if(StockCopperTools.lantern(next)){
            var d=flag(next,"hanging")?Direction.UP:Direction.DOWN;
            var support=d.move(pos);int state=world.state(support).orElse(-1);
            if(LiveLanternSupport.support(state,d.opposite(),()->fluids.plantCenterSupport(support,state,d.opposite()))!=1)return -1;
        }
        return next;
    }
    /** Actual stock honeycomb/axe uses the existing permission and held
     * player owner. Native honeycomb is not the generic transformer path. */
    boolean transformStockCopper(BlockPos pos,int expected,calcite.wire.ScalarItemStacks.Stack held,
            PlayerBlockUse.Hand hand,calcite.wire.ScalarItemStacks.Stack offhand,boolean shift,
            calcite.game.AuthoritativeMovement.Mode mode,int player,java.util.UUID source,StockPlayInventoryOwner inventory){
        if(!stockCakeCandles||player<0||source==null||world.state(pos).orElse(-1)!=expected)return false;
        int slot=hand==PlayerBlockUse.Hand.MAIN?36+inventory.selected():45;
        if(!Objects.equals(held,inventory.inventory().menuSlot(slot))||!Objects.equals(offhand,inventory.inventory().menuSlot(45)))return false;
        var plan=StockCopperTools.plan(expected,held,hand,offhand,shift,mode);
        if(plan==null)return false;
        int next=plan.shape()?copperToolShape(pos,plan.state()):plan.state();
        if(next<0)return false;
        // Native bulb onPlace calls checkAndFlip. An already coherent edge
        // produces no extra event; inconsistent power needs its own receipt.
        if(StockCopperTools.bulb(next)&&signals.hasNeighbor(pos,true)!=flag(next,"powered"))return false;
        final int target=next;
        Runnable before=()->{
            if(mode==calcite.game.AuthoritativeMovement.Mode.CREATIVE)return;
            if(plan.wax()){
                if(!Objects.equals(held,inventory.inventory().menuSlot(slot)))throw new IllegalStateException("stock wax hand changed");
                inventory.inventory().setMenuSlot(slot,held.count()==1?null:new calcite.wire.ScalarItemStacks.Stack(held.item(),held.count()-1,held.patch()));
            }else if(!inventory.wearInHand(hand==PlayerBlockUse.Hand.MAIN?0:1,held,1))
                throw new IllegalStateException("stock copper axe changed during committed use");
        };
        Runnable after=()->{
            if(plan.wax()){
                copperToolEvents.post(pos,expected,target,source);
                fluids.eventFrom(pos,3003,0,player);
                fluids.stockSound(pos,plan.sound(),1F,1F,player);
            }else{
                fluids.stockSound(pos,plan.sound(),1F,1F,player);
                fluids.eventFrom(pos,plan.event(),0,player);
                copperToolEvents.post(pos,expected,target,source);
            }
            inventory.countUsed(held.item());
        };
        try{
            if(!StockCopperTools.door(expected))return world.replaceStockCopperTool(pos,expected,target,before,after);
            // Native door transform explicitly skips target shape; its
            // SHAPE_DOOR notification makes the other half follow the new
            // door type. Require the actual intact, neutral supported pair.
            boolean lower="lower".equals(prop(expected,"half"));String opposite=lower?"upper":"lower";
            var other=pos.offset(0,lower?1:-1,0);int oldOther=world.state(other).orElse(-1);
            var support=pos.offset(0,lower?-1:-2,0);int below=world.state(support).orElse(-1);
            if(oldOther!=with(expected,"half",opposite)||below<0||!fluids.fullFace(below,Direction.UP)||
                    flag(expected,"powered")||signals.hasNeighbor(pos,true)||signals.hasNeighbor(other,true))return false;
            return world.replaceStockCopperDoorPair(pos,expected,target,other,oldOther,with(target,"half",opposite),before,after);
        }catch(IOException failure){throw new UncheckedIOException(failure);}
    }

    private AxeStripEvent shearsBlockEvents=(p,b,a,source)->{};
    void shearsBlockEvents(AxeStripEvent output){shearsBlockEvents=Objects.requireNonNull(output);}
    boolean stockShearsBlockActive(){return stockCakeCandles;}
    private boolean currentShears(int expected,BlockPos pos,calcite.wire.ScalarItemStacks.Stack held,
            PlayerBlockUse.Hand hand,calcite.game.AuthoritativeMovement.Mode mode,StockPlayInventoryOwner inventory){
        int slot=hand==PlayerBlockUse.Hand.MAIN?36+inventory.selected():45;
        return stockCakeCandles&&world.state(pos).orElse(-1)==expected&&StockShearsBlock.validTool(held,mode)&&Objects.equals(held,inventory.inventory().menuSlot(slot));
    }
    /** Native GrowingPlantHeadBlock max age, preserving its exact berries
     * and held actual plant support without a new general growth owner. */
    boolean cropStockHead(BlockPos pos,int expected,calcite.wire.ScalarItemStacks.Stack held,PlayerBlockUse.Hand hand,
            calcite.game.AuthoritativeMovement.Mode mode,int player,java.util.UUID source,StockPlayInventoryOwner inventory){
        int next=StockShearsBlock.grown(expected);
        if(next<0||player<0||source==null||!currentShears(expected,pos,held,hand,mode,inventory))return false;
        var cell=calcite.world.VanillaPlantHeadTick.cell(expected);var toward=cell.family().growsUp()?Direction.UP:Direction.DOWN;
        int front=world.state(toward.move(pos)).orElse(-1);if(front<0||LiveGrowingPlants.survives(expected,pos,world,fluids)!=1)return false;
        var there=calcite.world.VanillaPlantHeadTick.cell(front);if(there!=null&&there.family()==cell.family())return false;
        Runnable before=()->fluids.stockSound(pos,"minecraft:block.growing_plant.crop",1F,1F,player);
        Runnable after=()->{
            shearsBlockEvents.post(pos,expected,next,source);
            if(mode!=calcite.game.AuthoritativeMovement.Mode.CREATIVE&&
                    !inventory.wearInHand(hand==PlayerBlockUse.Hand.MAIN?0:1,held,1))throw new IllegalStateException("stock crop shears changed");
            inventory.countUsed(held.item());
        };
        try{return world.replaceStockShears(pos,expected,next,before,after);}catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    /** Native pumpkin useItemOn. The existing held body owner makes only
     * its official fixed seed stack; unsupported golem pattern refuses.
     * Native carve_pumpkin does not consult blockDrops. */
    PlayerBlockUse.BlockResult carveStockPumpkin(BlockPos pos,int expected,calcite.wire.ScalarItemStacks.Stack held,PlayerBlockUse.Hand hand,
            PlayerBlockUse.Face face,float yaw,calcite.game.AuthoritativeMovement.Mode mode,int player,java.util.UUID source,
            StockPlayInventoryOwner inventory,LiveItemEntities items,StockBlockLoot loot,java.util.Set<java.util.UUID> online){
        if(!StockShearsBlock.pumpkin(expected)||!StockShearsBlock.candidate(held))return PlayerBlockUse.BlockResult.EMPTY;
        if(player<0||source==null||!currentShears(expected,pos,held,hand,mode,inventory)||items==null||loot==null||
                !loot.stockPumpkinCarveReady()||online==null||!online.contains(source)||!(fluids.random() instanceof StockLevelRandom))return PlayerBlockUse.BlockResult.REFUSED;
        var toward=StockShearsBlock.toward(face,yaw);int next=StockShearsBlock.carved(toward);
        if(!items.canStageStockPumpkin(toward.neighbor(pos)))return PlayerBlockUse.BlockResult.REFUSED;
        Runnable before=()->{
            var seeds=loot.stockPumpkinCarve();var toss=StockShearsBlock.spill(pos,toward,fluids.random());
            try{items.stockPumpkinDrop(toss,seeds,online);}catch(IOException failure){throw new UncheckedIOException(failure);}
            fluids.stockSound(pos,"minecraft:block.pumpkin.carve",1F,1F);
        };
        Runnable after=()->{
            shearsBlockEvents.post(pos,expected,next,source);inventory.countUsed(held.item());
            if(mode!=calcite.game.AuthoritativeMovement.Mode.CREATIVE&&
                    !inventory.wearInHand(hand==PlayerBlockUse.Hand.MAIN?0:1,held,1))throw new IllegalStateException("stock pumpkin shears changed");
        };
        try{return world.replaceStockShears(pos,expected,next,before,after)?PlayerBlockUse.BlockResult.DONE:PlayerBlockUse.BlockResult.REFUSED;}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }

    boolean copperTrapdoorItem(BlockPos pos,calcite.wire.ScalarItemStacks.Stack held,
            calcite.game.AuthoritativeMovement.Mode mode,int player,StockPlayInventoryOwner inventory){
        if(mode!=calcite.game.AuthoritativeMovement.Mode.SURVIVAL&&mode!=calcite.game.AuthoritativeMovement.Mode.CREATIVE)return false;
        var state=state(pos);
        if(state.isEmpty()||!Objects.equals(held,inventory.held()))return false;
        var plan=LiveCopperTrapdoorTransforms.plan(state.getAsInt(),held);
        if(plan==null)return false;
        try {
            if(world.replace(pos,plan.state(),11).isEmpty())return false;
        }catch(IOException failure){throw new UncheckedIOException(failure);}
        // Commit stock only after successful world persistence. This bounded
        // receipt allows only ordinary nonbreaking axes, with no stochastic wear.
        if(mode!=calcite.game.AuthoritativeMovement.Mode.CREATIVE){
            boolean committed=plan.wax()?inventory.consumeHeld(held):inventory.wearInHand(0,held,1);
            if(!committed)throw new IllegalStateException("copper trapdoor held stock changed");
        }
        if(plan.wax())fluids.eventFrom(pos,3003,0,player);
        fluids.stockSound(pos,plan.sound(),1f,1f,player);
        if(!plan.wax())fluids.eventFrom(pos,plan.event(),0,player);
        inventory.countUsed(held.item());
        return true;
    }
    public boolean useRepeater(BlockPos pos) {
        var current=state(pos);
        if(current.isEmpty()||!is(current.getAsInt(),"repeater"))return false;
        int s=current.getAsInt();
        try {
            return world.replace(pos,with(s,"delay",Integer.toString((delay(s)/2)%4+1))).isPresent();
        } catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    public boolean useComparator(BlockPos pos){return useComparator(pos,-1);}
    public boolean useComparator(BlockPos pos,int player) {
        var current=state(pos);
        if(current.isEmpty()||!is(current.getAsInt(),"comparator"))return false;
        int s=current.getAsInt();
        if(world.blockEntity(pos).filter(row->new StringTag("minecraft:comparator").equals(row.children().get("id"))
                &&row.children().get("OutputSignal") instanceof IntTag).isEmpty())return false;
        boolean subtract="compare".equals(prop(s,"mode"));
        int next=with(s,"mode",subtract?"subtract":"compare");
        Runnable sound=()->fluids.stockSound(pos,"minecraft:block.comparator.click",.3f,subtract?.55f:.5f,player);
        // Native refreshOutputState runs immediately on use, unlike the
        // scheduled receiver check, including its retained BE output and front.
        Runnable refresh=()->{
            var observed=state(pos);
            if(observed.isPresent()&&is(observed.getAsInt(),"comparator"))tickComparator(observed.getAsInt(),pos);
        };
        try{return world.replaceComparatorMode(pos,s,next,sound,refresh);}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    /** Initialize a newly placed diode against its current input. */
    public void placed(BlockPos pos,int s) {
        if(is(s,"repeater"))checkRepeater(s,pos);
        if(is(s,"comparator"))checkComparator(s,pos);
        if(is(s,"hopper"))checkHopperPower(s,pos);
        if(is(s,"redstone_wire"))updateWire(pos,s);
        String coral=livingCoral(s);
        if(coral!=null&&!coral.endsWith("_block"))scheduleDryCoral(pos,s);
    }
    /** Called after checking that the stepping entity can crack ice. */
    public void brittleStepped(BlockPos pos) {
        var current = state(pos);
        if (current.isPresent()) waterBlocks.stepped(pos,current.getAsInt());
    }
    private String livingCoral(int s) {
        String key=name(s);
        return switch(key) {
            case "minecraft:tube_coral_block","minecraft:brain_coral_block","minecraft:bubble_coral_block",
                 "minecraft:fire_coral_block","minecraft:horn_coral_block",
                 "minecraft:tube_coral","minecraft:brain_coral","minecraft:bubble_coral","minecraft:fire_coral","minecraft:horn_coral",
                 "minecraft:tube_coral_fan","minecraft:brain_coral_fan","minecraft:bubble_coral_fan",
                 "minecraft:fire_coral_fan","minecraft:horn_coral_fan",
                 "minecraft:tube_coral_wall_fan","minecraft:brain_coral_wall_fan","minecraft:bubble_coral_wall_fan",
                 "minecraft:fire_coral_wall_fan","minecraft:horn_coral_wall_fan" -> key.substring(10);
            default -> null;
        };
    }
    private boolean dryCoral(BlockPos pos,int s) {
        if(flag(s,"waterlogged"))return false;
        for(var direction:Direction.values()) {
            var beside=state(direction.move(pos));
            if(beside.isEmpty()||fluids.waterType(fluids.liquid(beside.getAsInt()).id()))return false;
        }
        return true;
    }
    private void scheduleDryCoral(BlockPos pos,int s) {
        if(dryCoral(pos,s))world.scheduleBlock(blockKind(s),pos,60+fluids.nextInt(40),0);
    }
    private void tickCoral(BlockPos pos,int s,String coral) {
        if(!dryCoral(pos,s))return;
        int dead=registry.blockStates().decode(new StringTag("minecraft:dead_"+coral));
        if(!coral.endsWith("_block"))dead=with(dead,"waterlogged","false");
        if(coral.endsWith("_wall_fan"))dead=with(dead,"facing",Objects.requireNonNullElse(prop(s,"facing"),"north"));
        try { world.replace(pos,dead,2); }
        catch(IOException failure) { throw new UncheckedIOException(failure); }
    }
    /** Actual ordinary held water source into the already selected container.
     * Reuse native douse/scheduling owner and require the durable new state. */
    boolean bucketWaterlog(BlockPos pos,int before,int wet){
        if(world.state(pos).orElse(-1)!=before||!fluids.waterloggable(before)||fluids.doubleSlab(before))return false;
        int expected=fluids.withWaterlogged(before);
        if(fluids.campfire(before)||fluids.candle(before)&&fluids.lit(before))expected=fluids.withoutLit(expected);
        if(wet!=fluids.withWaterlogged(before))return false;
        calcite.game.FlowingFluid.placeLiquid(fluids,pos,before,new calcite.game.FlowingFluid.Liquid(fluids.waterFluid(),8,true));
        return world.state(pos).orElse(-1)==expected;
    }
    /** Run liquid contact and scheduling after an accepted bucket placement. */
    void fluidPlaced(BlockPos pos,int state) {
        var current=world.state(pos);
        if(current.isEmpty()||current.getAsInt()!=state)return;
        if(fluids.liquidBlock(state)) {
            liquidChanged(pos,state);
            return;
        }
        int fluid=fluids.liquid(state).id();
        if(fluid!=0)fluids.scheduleDefault(pos,fluid);
    }
    private static final Direction[] LAVA_CONTACT={Direction.UP,Direction.NORTH,Direction.SOUTH,Direction.WEST,Direction.EAST};
    private static final Direction[] WATER_CONTACT={Direction.SOUTH,Direction.WEST,Direction.NORTH,Direction.EAST};
    private String liquidContact(BlockPos pos,FlowingFluid.Liquid fluid) {
        if(fluid.id()==fluids.lavaFluid()) {
            boolean soulSoil=is(read(Direction.DOWN.move(pos)),"soul_soil");
            for(var direction:LAVA_CONTACT) {
                int there=read(direction.move(pos));
                if(fluids.waterType(fluids.liquid(there).id()))return fluid.source()?"obsidian":"cobblestone";
                if(soulSoil&&is(there,"blue_ice"))return "basalt";
            }
        } else if(fluids.waterType(fluid.id())) {
            for(var direction:WATER_CONTACT)
                if(is(read(direction.move(pos)),"blue_ice"))return "brittle_ice";
        }
        return null;
    }
    private void liquidChanged(BlockPos pos,int s) {
        var fluid=fluids.liquid(s);
        String into=liquidContact(pos,fluid);
        if(into==null)fluids.scheduleDefault(pos,fluid.id());
        else {
            int next=registry.blockStates().decode(new StringTag("minecraft:"+into));
            try {
                if(world.replace(pos,next,3).isPresent()&&fluid.id()==fluids.lavaFluid())
                    fluids.event(pos,FlowingFluid.LAVA_FIZZ,0);
            } catch(IOException failure) { throw new UncheckedIOException(failure); }
        }
        if(bubbleSource(s)&&bubbleMaker(read(Direction.DOWN.move(pos))))
            world.scheduleBlock(blockKind(s),pos,20,0);
    }
    private boolean bubbleSource(int s) {
        return is(s,"water")&&"0".equals(prop(s,"level"));
    }
    private boolean bubbleMaker(int s) {
        return is(s,"soul_sand")||is(s,"magma_block");
    }
    private void tickBubbleColumn(BlockPos pos,int current) {
        int below=read(Direction.DOWN.move(pos));
        int next;
        if(is(below,"bubble_column"))next=below;
        else if(bubbleMaker(below)) {
            int bubble=registry.blockStates().decode(new StringTag("minecraft:bubble_column"));
            next=with(bubble,"drag",Boolean.toString(is(below,"magma_block")));
        } else if(is(current,"bubble_column"))
            next=registry.blockStates().decode(new StringTag("minecraft:water"));
        else return;

        try {
            if(current!=next&&world.replace(pos,next,2).isEmpty())return;
            for(var at=Direction.UP.move(pos);;at=Direction.UP.move(at)) {
                var above=state(at);
                if(above.isEmpty())return;
                int s=above.getAsInt();
                if(s==next||(!is(s,"bubble_column")&&!bubbleSource(s)))return;
                if(world.replace(at,next,2).isEmpty())return;
            }
        } catch(IOException failure) { throw new UncheckedIOException(failure); }
    }
    double bucketFluidHeight(BlockPos pos,calcite.game.BlockRaycast.FluidMode mode) {
        if(mode==calcite.game.BlockRaycast.FluidMode.NONE)return 0;
        var state=world.state(pos);
        if(state.isEmpty())return 0;
        var fluid=fluids.liquid(state.getAsInt());
        if(fluid.id()==0||mode==calcite.game.BlockRaycast.FluidMode.SOURCE_ONLY&&!fluid.source())return 0;
        var above=world.state(pos.offset(0,1,0));
        if(above.isPresent()&&fluids.liquid(above.getAsInt()).id()==fluid.id())return 1;
        return fluid.amount()/9.0;
    }
    private int diodeInput(BlockPos pos,Direction facing){
        var behind=facing.move(pos);
        int power=signals.signal(behind,facing,true);
        if(power<15){
            int rear=read(behind);
            if(is(rear,"redstone_wire"))power=Math.max(power,wirePower(rear));
        }
        return power;
    }
    private boolean diodePrioritized(BlockPos pos,Direction facing){
        Direction front=facing.opposite();
        int ahead=read(front.move(pos));
        var kind=kind(ahead);
        return (kind==SignalQueries.Kind.REPEATER||kind==SignalQueries.Kind.COMPARATOR)&&facing(ahead)!=front;
    }
    private void checkRepeater(int s,BlockPos pos) {
        var facing=facing(s);
        if(facing==null||signals.repeaterLocked(pos,facing))return;
        boolean powered=flag(s,"powered"),input=diodeInput(pos,facing)>0;
        int kind=blockKind(s);
        if(powered==input||world.willBlockTickThisTick(kind,pos))return;
        world.scheduleBlock(kind,pos,delay(s),diodePrioritized(pos,facing)?-3:powered?-2:-1);
    }
    private int comparatorOutput(BlockPos pos) {
        var entity=world.blockEntity(pos);
        if(entity.isPresent()&&new StringTag("minecraft:comparator").equals(entity.get().children().get("id"))
                &&entity.get().children().get("OutputSignal") instanceof IntTag output)return output.value();
        return 0;
    }
    private void checkHopperPower(int s,BlockPos pos) {
        boolean enabled=!signals.hasNeighbor(pos,true);
        if(enabled!=flag(s,"enabled")) {
            int next=with(s,"enabled",Boolean.toString(enabled));
            // Native HopperBlock.checkPoweredState uses UPDATE_CLIENTS. The
            // Java transfer wake must not be lost or issued before a durable
            // enabled publication, including a storage retry.
            try{world.replaceHopperPower(pos,s,next,enabled?()->hoppers.enabled(pos,next):null);}
            catch(IOException failure){throw new UncheckedIOException(failure);}
        }
    }
    private void checkComparator(int s,BlockPos pos) {
        var facing=facing(s);
        if(facing==null||facing==Direction.UP||facing==Direction.DOWN)return;
        int kind=blockKind(s);
        if(world.willBlockTickThisTick(kind,pos))return;
        var result=comparators.calculate(pos,facing,"subtract".equals(prop(s,"mode")));
        if(result.output()!=comparatorOutput(pos)||result.powered()!=flag(s,"powered")) {
            world.scheduleBlock(kind,pos,2,diodePrioritized(pos,facing)?-1:0);
        }
    }
    private void tickComparator(int s,BlockPos pos) {
        var facing=facing(s);
        if(facing==null||facing==Direction.UP||facing==Direction.DOWN)return;
        var result=comparators.calculate(pos,facing,"subtract".equals(prop(s,"mode")));
        int old=comparatorOutput(pos);
        try {
            world.blockEntityField(pos,"OutputSignal",new IntTag(result.output()));
            if(old==result.output()&&!"compare".equals(prop(s,"mode")))return;
            if(flag(s,"powered")!=result.powered())world.replace(pos,with(s,"powered",Boolean.toString(result.powered())),2);
            diodeFront(s,pos);
        } catch(IOException failure) { throw new UncheckedIOException(failure); }
    }
    private void diodeFront(int s,BlockPos pos) {
        var facing=facing(s);
        if(facing==null)return;
        var front=facing.opposite().move(pos);
        neighbors.simple(front,blockKind(s),pos,null);
        neighbors.around(front,blockKind(s),pos,facing,null);
    }
    private boolean button(int s) { return name(s).endsWith("_button"); }
    private boolean plate(int s) { return name(s).endsWith("_pressure_plate"); }
    private int platePower(int s) {
        if (!plate(s)) return 0;
        if (prop(s,"powered")!=null) return flag(s,"powered")?15:0;
        return Integer.parseInt(Objects.requireNonNullElse(prop(s,"power"),"0"));
    }
    private int plateWeight(int s) {
        return is(s,"light_weighted_pressure_plate")?15:is(s,"heavy_weighted_pressure_plate")?150:0;
    }
    // CAL-2676 toggle_sound_blocks / toggle_sounds_on / toggle_sounds_off.
    // Block type ordinals are distinct from the saved tick kind (default state).
    private void plateClick(int state, BlockPos pos, boolean on) {
        String material=switch(registry.blockType(state)) {
            case 307,1038 -> "stone";
            case 309,310,311,312,313,315,316,317,318 -> "wooden";
            case 314 -> "cherry_wood";
            case 319 -> "bamboo_wood";
            case 528,529 -> "metal";
            case 987,988 -> "nether_wood";
            default -> null;
        };
        if(material!=null)fluids.stockSound(pos,"minecraft:block."+material+"_pressure_plate.click_"+(on?"on":"off"),1f,1f,-1);
    }
    /** Called for entities entering the plate's touch box. Powered plates use their scheduled tick. */
    public void plateEntered(BlockPos pos) {
        var current=state(pos);
        if(current.isPresent() && plate(current.getAsInt()) && platePower(current.getAsInt())==0)
            checkPlate(current.getAsInt(),pos,false);
    }
    private void checkPlate(int s,BlockPos pos,boolean scheduled) {
        var touch=new Aabb(pos.x()+.0625,pos.y(),pos.z()+.0625,pos.x()+.9375,pos.y()+.25,pos.z()+.9375);
        boolean living=is(s,"stone_pressure_plate")||is(s,"polished_blackstone_pressure_plate");
        int count=Math.max(0,plateCount.count(touch,living)),weight=plateWeight(s);
        int power=weight==0?(count>0?15:0):(int)Math.ceil((float)Math.min(count,weight)/weight*15F);
        int old=platePower(s);
        if(old!=power) {
            int next=weight==0?with(s,"powered",Boolean.toString(power>0)):with(s,"power",Integer.toString(power));
            try {
                if(world.replace(pos,next,2).isEmpty())return;
            } catch(IOException failure) {throw new UncheckedIOException(failure);}
            neighbors.around(pos,blockKind(s),pos,null,null);
            neighbors.around(Direction.DOWN.move(pos),blockKind(s),pos,null,null);
        }
        // Publish after both neighbor sets, before the possible recheck. A
        // weighted plate changing between two nonzero strengths does not click.
        if((old>0)!=(power>0)){
            plateClick(s,pos,power>0);
            if(scheduled&&old>0)scheduledPlateRelease.accept(pos);
        }
        if(power>0)world.scheduleBlock(blockKind(s),pos,weight==0?20:10,0);
    }
    private void buttonClick(int s,BlockPos pos,boolean on,int except) {
        // CAL-2676 toggle sound table for the pinned stock button block ordinals.
        String material=switch(registry.blockType(s)){
            case 324,1039 -> "stone";
            case 499,500,501,502,503,505,506,507,508 -> "wooden";
            case 504 -> "cherry_wood";
            case 509 -> "bamboo_wood";
            case 997,998 -> "nether_wood";
            default -> null;
        };
        if(material!=null)fluids.stockSound(pos,"minecraft:block."+material+"_button.click_"+(on?"on":"off"),1f,1f,except);
    }
    private int buttonDelay(int s) {
        return is(s,"stone_button") || is(s,"polished_blackstone_button") ? 20 : 30;
    }
    private Direction support(int s) {
        return switch (Objects.requireNonNullElse(prop(s,"face"),"wall")) {
            case "floor" -> Direction.DOWN;
            case "ceiling" -> Direction.UP;
            default -> facing(s) == null ? Direction.DOWN : facing(s).opposite();
        };
    }
    private void attachedNeighbours(BlockPos pos,int s) {
        int kind=blockKind(s);
        neighbors.around(pos,kind,pos,null,null);
        var attached=support(s).move(pos);
        neighbors.around(attached,kind,pos,null,null);
    }
    @Override public boolean needsNeighbor(int s) {
        return pistons.base(s) || pistons.head(s) || waterBlocks.handlesNeighbor(s) || fluids.liquidBlock(s) || is(s,"redstone_lamp") || is(s,"redstone_wire") || is(s,"repeater") || is(s,"comparator") || is(s,"hopper")
                || is(s,"redstone_torch") || is(s,"redstone_wall_torch")
                || stockCopperBulbKind(registry.blockType(s))||is(s,"note_block")||fenceGate(s)||trapdoorMaterial(registry.blockType(s))!=null||stockDoor(s)
                ||stockSkullKind(registry.blockType(s))||StockEmptyDispenser.kind(registry.blockType(s))||LiveBigDripleaf.leaf(s)||StockBellShape.handles(s)||StockEmptyCrafter.handles(s);
    }
    @Override public boolean needsShape(int s) {
        // Native Facts.is_plain_shape: only checked ordinary dry material
        // states can bypass dispatch. The queued notice and budget remain.
        return !fluids.inertPlainShape(s)&&needsShapeSlow(s);
    }
    boolean needsShapeSlow(int s) {
        if(stockPortalShape!=null&&LivePortalShape.handles(s))return true;
        if(drySulfur!=null&&LiveDrySulfur.handles(s))return true;
        if(campfireSignal!=null&&LiveCampfireSignal.dry(s))return true;
        if(scaffolding!=null&&LiveScaffoldingSupport.dry(s))return true;
        if(stockDoor(s)||LivePairedPlants.handles(s)||StockTripwireShape.handles(s)||StockBellShape.handles(s))return true;
        return fluids.liquid(s).id()!=0||is(s,"redstone_wire")||is(s,"observer")||LiveDiodeSupport.handles(s)||LiveStairShape.handles(s)||LiveWallShape.handles(s)||LiveFencePaneSupport.handles(s)||leaves(s)||livingCoral(s)!=null
                ||snowyGround(s)||hugeMushroom(s)||fenceGate(s)||is(s,"note_block")
                ||LiveChorusGrowth.plant(s)||LiveChorusGrowth.flower(s)||LiveBambooGrowth.handles(s)||LiveVineGrowth.vine(s)||LiveMushroomSpread.mushroom(s)||LiveColumnPlants.handles(s)||LiveGrowingPlants.handles(s)||LiveCropSupport.handles(s)||LiveMultifaceSupport.handles(s)||LivePaleMossCarpet.handles(s)||LiveGroundCover.handles(s)||LiveSnowLayerSupport.handles(s)||LiveCrystalSupport.handles(s)||LiveDeadCoralSupport.handles(s)||LiveCocoaSupport.handles(s)||LiveFrogspawnSupport.handles(s)||LiveFireShapes.handles(s)||LiveConcreteContact.handles(s)||LiveAquaticSupport.handles(s)||LiveSmallDripleaf.handles(s)||LiveBigDripleaf.handles(s)||LiveCeilingPlants.handles(s)||LiveLanternSupport.handles(s)||LiveTorchLadderSupport.handles(s)||LiveCakeSupport.handles(s)||LiveFaceSwitchSupport.handles(s)||LivePressurePlateSupport.handles(s)||LiveSignSupport.handles(s)||LiveBannerSupport.handles(s)||LiveSpecialVegetationSupport.handles(s)||LiveDoubleVegetation.handles(s)||LiveMangroveSupport.handles(s)||LiveHangingMoss.handles(s)||LiveVegetationSupport.handles(s)
                ||LiveSoilCover.handles(s);
    }
    @Override public boolean experimental() { return false; }
    @Override public RedstoneOrientation initial(Direction front) { return null; }
    private boolean snowyGround(int s) {
        return is(s,"grass_block")||is(s,"podzol")||is(s,"mycelium");
    }
    private boolean hugeMushroom(int s) {
        return is(s,"brown_mushroom_block")||is(s,"red_mushroom_block")||is(s,"mushroom_stem");
    }
    boolean fenceGate(int s) {return fenceGateItem(name(s));}
    static boolean fenceGateItem(String item) {
        return switch(item) {
            case "minecraft:oak_fence_gate","minecraft:spruce_fence_gate","minecraft:birch_fence_gate",
                 "minecraft:jungle_fence_gate","minecraft:acacia_fence_gate","minecraft:cherry_fence_gate",
                 "minecraft:dark_oak_fence_gate","minecraft:pale_oak_fence_gate","minecraft:mangrove_fence_gate",
                 "minecraft:poplar_fence_gate","minecraft:bamboo_fence_gate","minecraft:crimson_fence_gate",
                 "minecraft:warped_fence_gate" -> true;
            default -> false;
        };
    }
    private boolean snowCover(int s) {
        return is(s,"snow")||is(s,"snow_block")||is(s,"powder_snow");
    }
    private boolean stockWall(int s) {
        return switch(name(s)) {
            case "minecraft:cobblestone_wall","minecraft:mossy_cobblestone_wall","minecraft:brick_wall",
                 "minecraft:prismarine_wall","minecraft:red_sandstone_wall","minecraft:mossy_stone_brick_wall",
                 "minecraft:granite_wall","minecraft:stone_brick_wall","minecraft:nether_brick_wall",
                 "minecraft:andesite_wall","minecraft:red_nether_brick_wall","minecraft:sandstone_wall",
                 "minecraft:end_stone_brick_wall","minecraft:diorite_wall","minecraft:blackstone_wall",
                 "minecraft:polished_blackstone_brick_wall","minecraft:polished_blackstone_wall",
                 "minecraft:cobbled_deepslate_wall","minecraft:polished_deepslate_wall","minecraft:deepslate_tile_wall",
                 "minecraft:deepslate_brick_wall","minecraft:mud_brick_wall","minecraft:tuff_wall",
                 "minecraft:polished_tuff_wall","minecraft:tuff_brick_wall","minecraft:resin_brick_wall",
                 "minecraft:cinnabar_wall","minecraft:polished_cinnabar_wall","minecraft:cinnabar_brick_wall",
                 "minecraft:sulfur_wall","minecraft:polished_sulfur_wall","minecraft:sulfur_brick_wall",
                 "minecraft:packed_ice_brick_wall","minecraft:snow_brick_wall","minecraft:calcite_wall",
                 "minecraft:polished_calcite_wall","minecraft:polished_calcite_brick_wall" -> true;
            default -> false;
        };
    }
    private void shapeFlag(BlockPos pos,int s,String key,boolean value,int flags) {
        if(flag(s,key)==value)return;
        try { world.replace(pos,with(s,key,Boolean.toString(value)),flags & 2); }
        catch(IOException failure) { throw new UncheckedIOException(failure); }
    }
    /** Only the existing inert dry local projection uses the typed codec.
     * Unrecognized property schema retains the old path, not a new edit. */
    private void dryShapeFlag(BlockPos pos,int s,String key,boolean value,int next,int flags) {
        if(next<0){shapeFlag(pos,s,key,value,flags);return;}
        if(next!=s)try{world.replace(pos,next,flags&2);}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    @Override public void shape(int s, BlockPos pos, Direction direction, int neighbor, int flags, int limit) {
        if(stockPortalShape!=null&&LivePortalShape.handles(s)){
            try{
                if(stockPortalShape.updatedHeld(s,pos,direction,neighbor)==0
                        &&naturalPlantRemoval.remove(pos,s,0,fluids.random())){
                    // The verified vanilla portal loot table is empty. Retain
                    // the existing ordinary committed destruction owner.
                    fluids.event(pos,2001,s);
                }
            }catch(IOException failure){throw new UncheckedIOException(failure);}
            return;
        }
        if(drySulfur!=null&&LiveDrySulfur.handles(s)){drySulfur.shape(pos,s,flags);return;}
        if(campfireSignal!=null&&LiveCampfireSignal.dry(s)){
            int next=LiveCampfireSignal.next(s,direction,neighbor);
            if(next>=0&&next!=s)try{
                world.replaceStockCampfireSignal(pos,s,neighbor,next,flags&2,()->campfireSignal.campfireSignalChanged(pos));
            }catch(IOException failure){throw new UncheckedIOException(failure);}
            return;
        }
        if(scaffolding!=null&&LiveScaffoldingSupport.dry(s)){
            scaffolding.schedule(pos,s);
            return;
        }
        if(StockBellShape.handles(s)){
            var connected=Direction.values()[StockBellShape.support(s)];
            int next=StockBellShape.updated(s,direction.ordinal(),()->{
                var p=connected.move(pos);int support=world.state(p).orElse(-1);
                if(connected==Direction.UP)
                    return LiveLanternSupport.support(support,Direction.DOWN,()->fluids.plantCenterSupport(p,support,Direction.DOWN));
                return fluids.growingPlantSupport(p,support,connected.opposite());
            },face->fluids.growingPlantSupport(direction.move(pos),neighbor,Direction.values()[face]));
            if(next==0){
                if(naturalPlantRemoval.remove(pos,s,0,fluids.random()))fluids.event(pos,2001,s);
            }else if(next!=s)try{world.replace(pos,next,flags&2);}catch(IOException failure){throw new UncheckedIOException(failure);}
            return;
        }
        if(StockTripwireShape.handles(s)){
            int next=StockTripwireShape.updated(s,direction.ordinal(),neighbor);
            if(next!=s)try{world.replace(pos,next,flags&2);}catch(IOException failure){throw new UncheckedIOException(failure);}
            return;
        }
        if(LiveFencePaneSupport.handles(s)){
            boolean wet=fluids.waterlogged(s);
            if(wet)fluids.scheduleDefault(pos,fluids.waterFluid());
            if(direction==Direction.UP||direction==Direction.DOWN)return;
            boolean linked=LiveFencePaneSupport.fence(s)?LiveFencePaneSupport.sameFence(s,neighbor)||
                    fenceGate(neighbor)&&LiveFencePaneSupport.gateAcross(facing(neighbor),direction):
                    LiveFencePaneSupport.pane(neighbor)||fluids.wallJoin(neighbor)==1;
            int next=LiveFencePaneSupport.join(linked,fluids.connectionException(neighbor),()->fluids.growingPlantSupport(direction.move(pos),neighbor,direction.opposite()));
            if(next>=0){
                if(wet)shapeFlag(pos,s,side(direction),next==1,flags);
                else dryShapeFlag(pos,s,LiveDryShapeProjection.face(direction),next==1,
                        LiveDryShapeProjection.face(s,direction,next==1),flags);
            }
            return;
        }
        if(LiveWallShape.handles(s)){
            if(fluids.waterlogged(s))fluids.scheduleDefault(pos,fluids.waterFluid());
            if(direction==Direction.DOWN)return;
            var abovePos=pos.offset(0,1,0);
            int above=direction==Direction.UP?neighbor:world.state(abovePos).orElse(-1);
            int cover=fluids.wallCover(abovePos,above);
            if(cover<0)return;
            boolean post=LiveWallShape.handles(above)&&LiveWallShape.post(above);
            int override=fluids.wallPostOverride(above);
            if(override<0)return;
            int join=0;
            if(direction!=Direction.UP){
                boolean linked=fluids.wallJoin(neighbor)==1||LiveFencePaneSupport.pane(neighbor)||
                        fenceGate(neighbor)&&LiveFencePaneSupport.gateAcross(facing(neighbor),direction);
                join=LiveFencePaneSupport.join(linked,fluids.connectionException(neighbor),()->fluids.growingPlantSupport(direction.move(pos),neighbor,direction.opposite()));
                if(join<0)return;
            }
            int next=LiveWallShape.updated(s,direction,cover,join==1,post,override==1);
            if(next!=s)try{world.replace(pos,next,flags&2);}catch(IOException failure){throw new UncheckedIOException(failure);}
            return;
        }
        if(LiveStairShape.handles(s)){
            boolean wet=fluids.waterlogged(s);
            if(wet)fluids.scheduleDefault(pos,fluids.waterFluid());
            if(direction!=Direction.UP&&direction!=Direction.DOWN){
                String shape=LiveStairShape.updated(s,d->world.state(d.move(pos)).orElse(-1));
                if(shape!=null){
                    int next=wet?-1:LiveDryShapeProjection.stairs(s,shape);
                    try{
                        if(next<0){
                            if(!shape.equals(prop(s,"shape")))world.replace(pos,with(s,"shape",shape),flags&2);
                        }else if(next!=s)world.replace(pos,next,flags&2);
                    }catch(IOException failure){throw new UncheckedIOException(failure);}
                }
            }
            return;
        }
        if(LiveDiodeSupport.handles(s)){
            if(direction==Direction.DOWN){
                int support=fluids.rigidSupport(Direction.DOWN.move(pos),neighbor);
                if(support<0)return;
                if(support==0){
                    if(naturalPlantRemoval.remove(pos,s,0,fluids.random()))fluids.event(pos,2001,s);
                    return;
                }
            }
            var face=facing(s);
            if(is(s,"repeater")&&face!=null&&LiveDiodeSupport.refreshLock(face,direction))
                shapeFlag(pos,s,"locked",signals.repeaterLocked(pos,face),flags);
            return;
        }
        if(stockDoor(s)){
            // SHAPE_DOOR: copy the opposite half's facts, keeping our own half.
            // This stock owner admits only the same type and opposite half;
            // malformed/missing halves and support-loss drops are not claimed.
            String half=prop(s,"half");
            boolean lower="lower".equals(half);
            if(direction==(lower?Direction.UP:Direction.DOWN)&&stockDoor(neighbor)
                    &&registry.blockType(s)==registry.blockType(neighbor)
                    &&(lower?"upper":"lower").equals(prop(neighbor,"half"))){
                int next=with(neighbor,"half",half);
                if(next!=s)try{world.replace(pos,next,flags&2);}
                catch(IOException failure){throw new UncheckedIOException(failure);}
            }
            return;
        }
        if(LiveSoilCover.handles(s)){
            if(direction==Direction.UP&&!LiveSoilCover.survives(s,neighbor,fluids))
                world.scheduleBlock(blockKind(s),pos,1,0);
            return;
        }
        if(LiveSpecialVegetationSupport.handles(s)){
            if(LiveSpecialVegetationSupport.invalid(s,pos,world,fluids)&&naturalPlantRemoval.remove(pos,s,0,fluids.random()))
                fluids.event(pos,2001,s);
            return;
        }
        if(LiveMultifaceSupport.handles(s)){
            boolean wet=fluids.waterlogged(s);
            if(wet)fluids.scheduleDefault(pos,fluids.waterFluid());
            int next=LiveMultifaceSupport.updated(s,pos,direction,neighbor,fluids);
            if(next==0){
                int replacement=wet?fluids.legacyLiquidState(fluids.waterFluid(),0):0;
                if(naturalPlantRemoval.remove(pos,s,replacement,fluids.random()))fluids.event(pos,2001,s);
            }else if(next>0&&next!=s)try{world.replace(pos,next,flags&2);}
            catch(IOException failure){throw new UncheckedIOException(failure);}
            return;
        }
        if(LivePaleMossCarpet.handles(s)){
            int next=LivePaleMossCarpet.updated(s,pos,world,fluids);
            if(next==0){
                if(naturalPlantRemoval.remove(pos,s,0,fluids.random()))fluids.event(pos,2001,s);
            }else if(next>0&&next!=s)try{world.replace(pos,next,flags&2);}
            catch(IOException failure){throw new UncheckedIOException(failure);}
            return;
        }
        if(LiveConcreteContact.handles(s)){
            if(LiveConcreteContact.touchesWater(d->{
                var p=d.move(pos);int state=world.state(p).orElse(-1);
                if(state<0)return -1;
                if(fluids.liquid(state).id()!=fluids.waterFluid())return 0;
                int full=fluids.growingPlantSupport(p,state,d.opposite());
                return full<0?-1:full==0?1:0;
            }))try{world.replace(pos,LiveConcreteContact.concrete(s),flags&2);}
            catch(IOException failure){throw new UncheckedIOException(failure);}
            // Dry powder's FallingBlock scheduler/entity owner remains unported.
            return;
        }
        if(LiveFireShapes.handles(s)){
            var below=pos.offset(0,-1,0);
            int next=LiveFireShapes.updated(s,d->world.state(d.move(pos)).orElse(-1),
                    ()->fluids.growingPlantSupport(below,world.state(below).orElse(-1),Direction.UP),fluids::fireFuel);
            if(next==0){
                if(naturalPlantRemoval.remove(pos,s,0,fluids.random()))fluids.event(pos,2001,s);
            }else if(next>0&&next!=s)try{world.replace(pos,next,flags&2);}
            catch(IOException failure){throw new UncheckedIOException(failure);}
            return;
        }
        if(LiveFrogspawnSupport.handles(s)){
            int support=world.state(pos.offset(0,-1,0)).orElse(-1);
            if(support>=0&&!LiveFrogspawnSupport.survives(fluids.liquid(support).id()==fluids.waterFluid(),fluids.liquid(s).id()==0)
                    &&naturalPlantRemoval.remove(pos,s,0,fluids.random()))fluids.event(pos,2001,s);
            return;
        }
        if(LiveCocoaSupport.handles(s)){
            var face=facing(s);
            if(face!=null&&LiveCocoaSupport.invalid(face,direction,()->world.state(direction.move(pos)).orElse(-1))
                    &&naturalPlantRemoval.remove(pos,s,0,fluids.random()))fluids.event(pos,2001,s);
            return;
        }
        if(LiveDeadCoralSupport.handles(s)){
            boolean wet=fluids.waterlogged(s);
            if(wet)fluids.scheduleDefault(pos,fluids.waterFluid());
            var support=LiveDeadCoralSupport.wall(s)?facing(s).opposite():Direction.DOWN;
            if(LiveDeadCoralSupport.invalid(support,direction,()->fluids.growingPlantSupport(
                    support.move(pos),world.state(support.move(pos)).orElse(-1),support.opposite()))){
                int replacement=wet?fluids.legacyLiquidState(fluids.waterFluid(),0):0;
                if(naturalPlantRemoval.remove(pos,s,replacement,fluids.random()))fluids.event(pos,2001,s);
            }
            return;
        }
        if(LiveCrystalSupport.handles(s)){
            boolean wet=LiveCrystalSupport.cluster(s)&&fluids.waterlogged(s);
            if(wet)fluids.scheduleDefault(pos,fluids.waterFluid());
            var face=facing(s);
            if(face!=null&&LiveCrystalSupport.invalid(face,direction,()->fluids.growingPlantSupport(direction.move(pos),world.state(direction.move(pos)).orElse(-1),face))){
                int replacement=wet?fluids.legacyLiquidState(fluids.waterFluid(),0):0;
                if(naturalPlantRemoval.remove(pos,s,replacement,fluids.random()))fluids.event(pos,2001,s);
            }
            return;
        }
        if(LiveSnowLayerSupport.handles(s)){
            var below=pos.offset(0,-1,0);
            int support=world.state(below).orElse(-1);
            if(fluids.snowLayerSupport(below,support)==0&&naturalPlantRemoval.remove(pos,s,0,fluids.random()))
                fluids.event(pos,2001,s);
            return;
        }
        if(LiveGroundCover.handles(s)){
            if(LiveGroundCover.invalid(s,pos,world,fluids)&&naturalPlantRemoval.remove(pos,s,0,fluids.random()))
                fluids.event(pos,2001,s);
            return;
        }
        if(LiveAquaticSupport.handles(s)){
            var liquid=fluids.liquid(s);
            if(LiveAquaticSupport.invalid(s,pos,direction,neighbor,world,fluids)){
                int replacement=liquid.id()==fluids.waterFluid()?fluids.legacyLiquidState(fluids.waterFluid(),0):0;
                if(naturalPlantRemoval.remove(pos,s,replacement,fluids.random()))fluids.event(pos,2001,s);
            }else if(LiveAquaticSupport.waterTick(s,fluids.waterlogged(s)))
                fluids.scheduleDefault(pos,fluids.waterFluid());
            return;
        }
        if(LiveBigDripleaf.handles(s)){
            boolean wet=fluids.waterlogged(s);
            int support=(direction==Direction.DOWN||LiveBigDripleaf.stem(s)&&direction==Direction.UP)
                    ?LiveBigDripleaf.survives(s,()->world.state(pos.offset(0,-1,0)).orElse(-1),
                    ()->world.state(pos.offset(0,1,0)).orElse(-1)):-1;
            if(!LiveBigDripleaf.stem(s)&&direction==Direction.DOWN&&support==0){
                int replacement=wet?fluids.legacyLiquidState(fluids.waterFluid(),0):0;
                if(naturalPlantRemoval.remove(pos,s,replacement,fluids.random()))fluids.event(pos,2001,s);
                return;
            }
            if(LiveBigDripleaf.stem(s)&&(direction==Direction.DOWN||direction==Direction.UP)&&support==0)
                world.scheduleBlock(blockKind(s),pos,1,0);
            if(wet)fluids.scheduleDefault(pos,fluids.waterFluid());
            if(!LiveBigDripleaf.stem(s)&&direction==Direction.UP&&LiveBigDripleaf.leaf(neighbor)){
                int next=LiveBigDripleaf.stemFor(s);
                try{world.replace(pos,next,flags&2);}catch(IOException failure){throw new UncheckedIOException(failure);}
            }
            return;
        }
        if(LiveSmallDripleaf.handles(s)){
            // Native SmallDripleafBlock.updateShape ticks contained water
            // before delegating to the DoublePlantBlock shape condition.
            boolean wet=fluids.waterlogged(s);
            if(wet)fluids.scheduleDefault(pos,fluids.waterFluid());
            if(LiveSmallDripleaf.invalid(s,pos,direction,neighbor,world,fluids)){
                int replacement=wet?fluids.legacyLiquidState(fluids.waterFluid(),0):0;
                if(naturalPlantRemoval.remove(pos,s,replacement,fluids.random()))fluids.event(pos,2001,s);
            }
            return;
        }
        if(LiveDoubleVegetation.handles(s)){
            if(LiveDoubleVegetation.invalid(s,pos,direction,neighbor,world)&&naturalPlantRemoval.remove(pos,s,0,fluids.random()))
                fluids.event(pos,2001,s);
            return;
        }
        if(LiveVegetationSupport.handles(s)){
            if(LiveVegetationSupport.invalid(s,pos,world)&&naturalPlantRemoval.remove(pos,s,0,fluids.random()))
                fluids.event(pos,2001,s);
            return;
        }
        if(LiveCropSupport.handles(s)){
            int next=LiveCropSupport.updated(s,pos,direction,neighbor,world);
            if(next==0){
                if(naturalPlantRemoval.remove(pos,s,0,fluids.random()))fluids.event(pos,2001,s);
            }else if(next!=s)try{world.replace(pos,next,flags&2);}
            catch(IOException failure){throw new UncheckedIOException(failure);}
            return;
        }
        if(LiveMangroveSupport.handles(s)){
            // MangrovePropaguleBlock.updateShape schedules its contained
            // water before the ordinary tag-based survival check.
            boolean wet=fluids.waterlogged(s);
            if(wet)fluids.scheduleDefault(pos,fluids.waterFluid());
            if(LiveMangroveSupport.invalid(s,pos,world)){
                int replacement=wet?fluids.legacyLiquidState(fluids.waterFluid(),0):0;
                if(naturalPlantRemoval.remove(pos,s,replacement,fluids.random()))fluids.event(pos,2001,s);
            }
            return;
        }
        if(LiveBannerSupport.handles(s)){
            var toward=LiveBannerSupport.toward(s,facing(s));
            if(LiveBannerSupport.invalid(toward,direction,()->fluids.staticSolid(world.state(toward.move(pos)).orElse(-1)))
                    &&naturalPlantRemoval.remove(pos,s,0,fluids.random()))fluids.event(pos,2001,s);
            return;
        }
        if(LiveSignSupport.handles(s)){
            boolean wet=fluids.waterlogged(s);
            var toward=LiveSignSupport.toward(s,facing(s));
            if(LiveSignSupport.invalid(toward,direction,()->{
                var support=toward.move(pos);int state=world.state(support).orElse(-1);
                return LiveSignSupport.ceiling(s)?fluids.plantCenterSupport(support,state,Direction.DOWN):fluids.staticSolid(state);
            })){
                int replacement=wet?fluids.legacyLiquidState(fluids.waterFluid(),0):0;
                if(naturalPlantRemoval.remove(pos,s,replacement,fluids.random()))fluids.event(pos,2001,s);
            }else if(wet)fluids.scheduleDefault(pos,fluids.waterFluid());
            return;
        }
        if(LivePressurePlateSupport.handles(s)){
            if(LivePressurePlateSupport.invalid(direction,()->fluids.plateSupport(pos.offset(0,-1,0),world.state(pos.offset(0,-1,0)).orElse(-1)))
                    &&naturalPlantRemoval.remove(pos,s,0,fluids.random()))fluids.event(pos,2001,s);
            return;
        }
        if(LiveFaceSwitchSupport.handles(s)){
            var toward=support(s);
            if(LiveFaceSwitchSupport.invalid(toward,direction,()->{
                var p=toward.move(pos);return fluids.growingPlantSupport(p,world.state(p).orElse(-1),toward.opposite());
            })&&naturalPlantRemoval.remove(pos,s,0,fluids.random()))fluids.event(pos,2001,s);
            return;
        }
        if(LiveCakeSupport.handles(s)){
            if(LiveCakeSupport.invalid(direction,()->fluids.staticSolid(world.state(pos.offset(0,-1,0)).orElse(-1)))
                    &&naturalPlantRemoval.remove(pos,s,0,fluids.random()))fluids.event(pos,2001,s);
            return;
        }
        if(LiveTorchLadderSupport.handles(s)){
            boolean floor=LiveTorchLadderSupport.floor(s),wet=LiveTorchLadderSupport.ladder(s)&&fluids.waterlogged(s);
            var toward=floor?Direction.DOWN:facing(s).opposite();
            if(LiveTorchLadderSupport.invalid(toward,direction,()->{
                var support=toward.move(pos);int soil=world.state(support).orElse(-1);
                return floor?fluids.plantCenterSupport(support,soil,Direction.UP):fluids.growingPlantSupport(support,soil,toward.opposite());
            })){
                int replacement=wet?fluids.legacyLiquidState(fluids.waterFluid(),0):0;
                if(naturalPlantRemoval.remove(pos,s,replacement,fluids.random()))fluids.event(pos,2001,s);
            }else if(wet)fluids.scheduleDefault(pos,fluids.waterFluid());
            return;
        }
        if(LiveLanternSupport.handles(s)){
            boolean wet=fluids.waterlogged(s),hanging=flag(s,"hanging");
            if(wet)fluids.scheduleDefault(pos,fluids.waterFluid());
            if(LiveLanternSupport.invalid(hanging,direction,()->{
                var support=direction.move(pos);int soil=world.state(support).orElse(-1);
                return LiveLanternSupport.support(soil,direction.opposite(),()->fluids.plantCenterSupport(support,soil,direction.opposite()));
            })){
                int replacement=wet?fluids.legacyLiquidState(fluids.waterFluid(),0):0;
                if(naturalPlantRemoval.remove(pos,s,replacement,fluids.random()))fluids.event(pos,2001,s);
            }
            return;
        }
        if(LiveCeilingPlants.handles(s)){
            boolean wet=fluids.waterlogged(s);
            int shape=LiveCeilingPlants.shape(s,direction,wet,()->LiveCeilingPlants.support(s,pos,world,fluids));
            if(shape==LiveCeilingPlants.REMOVE){
                int replacement=wet?fluids.legacyLiquidState(fluids.waterFluid(),0):0;
                if(naturalPlantRemoval.remove(pos,s,replacement,fluids.random()))fluids.event(pos,2001,s);
            }else if(shape==LiveCeilingPlants.WATER_TICK)fluids.scheduleDefault(pos,fluids.waterFluid());
            return;
        }
        if(LiveHangingMoss.handles(s)){
            try{LiveHangingMoss.shape(s,pos,flags,world,fluids,this::blockKind);}
            catch(IOException failure){throw new UncheckedIOException(failure);}
            return;
        }
        if(LiveGrowingPlants.handles(s)){
            try{LiveGrowingPlants.shape(s,pos,direction,neighbor,flags,world,fluids,this::blockKind);}
            catch(IOException failure){throw new UncheckedIOException(failure);}
            return;
        }
        if(LivePairedPlants.handles(s)){
            if(LivePairedPlants.updated(s,pos,direction,neighbor,world)==0
                    &&naturalPlantRemoval.remove(pos,s,0,fluids.random()))
                fluids.event(pos,2001,s);
            return;
        }
        if(LiveColumnPlants.handles(s)){
            if(LiveColumnPlants.survives(s,pos,p->world.state(p).orElse(-1),fluids)==0)
                world.scheduleBlock(blockKind(s),pos,1,0);
            return;
        }
        if(LiveMushroomSpread.mushroom(s)){
            var below=pos.offset(0,-1,0);var held=state(below);
            if(held.isPresent()&&fluids.mushroomSupport(below,held.getAsInt())==0)fluids.displace(pos,0,limit);
            return;
        }
        if(LiveVineGrowth.vine(s)){
            if(direction!=Direction.DOWN){
                int next=LiveVineGrowth.updated(s,pos,world,fluids);
                if(next==0)fluids.displace(pos,0,limit);
                else if(next>0&&next!=s)try{world.replace(pos,next,flags&2);}
                catch(IOException failure){throw new UncheckedIOException(failure);}
            }
            return;
        }
        if(LiveBambooGrowth.handles(s)){
            var below=state(pos.offset(0,-1,0));
            if(below.isPresent()&&!LiveBambooGrowth.supported(below.getAsInt())){
                if(s==LiveBambooGrowth.SAPLING){fluids.displace(pos,0,limit);return;}
                else world.scheduleBlock(blockKind(s),pos,1,0);
            }
            if(direction==Direction.UP&&LiveBambooGrowth.stalk(neighbor)){
                int next=s==LiveBambooGrowth.SAPLING?LiveBambooGrowth.DEFAULT:LiveBambooGrowth.thicker(s,neighbor);
                if(next!=s)try{world.replace(pos,next,flags&2);}
                catch(IOException failure){throw new UncheckedIOException(failure);}
            }
            return;
        }
        if(LiveChorusGrowth.plant(s)||LiveChorusGrowth.flower(s)){
            if(LiveChorusGrowth.flower(s)&&direction==Direction.UP)return;
            int keep=LiveChorusGrowth.survives(s,pos,p->world.state(p).orElse(-1));
            if(keep==0)world.scheduleBlock(blockKind(s),pos,1,0);
            else if(keep==1&&LiveChorusGrowth.plant(s))
                shapeFlag(pos,s,side(direction),LiveChorusGrowth.joins(neighbor,direction),flags);
            return;
        }
        if(is(s,"note_block")){
            if(direction==Direction.UP||direction==Direction.DOWN){
                int updated=noteInstrument(pos,s);
                if(updated!=s)try {world.replace(pos,updated,flags&2);}
                catch(IOException failure){throw new UncheckedIOException(failure);}
            }
            return;
        }
        if(snowyGround(s)) {
            if(direction==Direction.UP){
                boolean snowy=snowCover(neighbor);
                dryShapeFlag(pos,s,"snowy",snowy,LiveDryShapeProjection.snowy(s,snowy),flags);
            }
            return;
        }
        if(hugeMushroom(s)) {
            if(name(s).equals(name(neighbor)))dryShapeFlag(pos,s,LiveDryShapeProjection.face(direction),false,
                    LiveDryShapeProjection.face(s,direction,false),flags);
            return;
        }
        if(fenceGate(s)) {
            var facing=facing(s);
            if(facing==null||direction==Direction.DOWN||direction==Direction.UP
                    ||direction==facing||direction==facing.opposite())return;
            boolean inWall=stockWall(neighbor);
            if(!inWall) {
                var opposite=state(direction.opposite().move(pos));
                if(opposite.isEmpty())return;
                inWall=stockWall(opposite.getAsInt());
            }
            shapeFlag(pos,s,"in_wall",inWall,flags);
            return;
        }
        if(leaves(s)) {
            if(VanillaLeafStates.wet(s))fluids.scheduleDefault(pos,fluids.waterFluid());
            if(VanillaLeafStates.schedulesDistance(s,neighbor))world.scheduleBlock(blockKind(s),pos,1,0);
            return;
        }
        if(is(s,"observer")) {
            if(facing(s)==direction&&!flag(s,"powered"))world.scheduleBlock(blockKind(s),pos,2,0);
            return;
        }
        if(is(s,"redstone_wire")){
            int next=wireConnections(s,pos);
            if(next!=s)set(pos,next);
            return;
        }
        var liquid=fluids.liquid(s);
        if(liquid.id()!=0&&(!fluids.liquidBlock(s)||liquid.source()||fluids.liquid(neighbor).source()))
            fluids.scheduleDefault(pos,liquid.id());
        if(is(s,"bubble_column")) {
            int below=read(Direction.DOWN.move(pos));
            if(direction==Direction.DOWN||direction==Direction.UP&&bubbleSource(neighbor)
                    ||(!is(below,"bubble_column")&&!bubbleMaker(below)))
                world.scheduleBlock(blockKind(s),pos,5,0);
        } else if(direction==Direction.DOWN&&bubbleSource(s)&&bubbleMaker(neighbor))
            world.scheduleBlock(blockKind(s),pos,20,0);

        String coral=livingCoral(s);
        if(coral==null)return;
        if(coral.endsWith("_block"))scheduleDryCoral(pos,s);
        else {
            // The support-face update also needs the block's dynamic survival check.
            Direction support=coral.endsWith("_wall_fan")?facing(s).opposite():Direction.DOWN;
            if(direction!=support)scheduleDryCoral(pos,s);
        }
    }
    @Override public void neighbor(int s, BlockPos pos, int source, BlockPos origin, boolean moved,
                                   RedstoneOrientation orientation) {
        if(pistons.base(s)) { pistons.check(pos,s); return; }
        if(pistons.head(s)) { pistons.headChanged(pos,s); return; }
        if (waterBlocks.handlesNeighbor(s)) {
            waterBlocks.neighbor(s,pos,source==blockKind(s));
            return;
        }
        if(fluids.liquidBlock(s)) {
            liquidChanged(pos,s);
            return;
        }
        if(LiveDiodeSupport.handles(s)){
            var current=world.state(pos);
            if(current.isEmpty()||registry.blockType(current.getAsInt())!=registry.blockType(s))return;
            var below=Direction.DOWN.move(pos);
            int support=fluids.rigidSupport(below,world.state(below).orElse(-1));
            if(support==1){if(is(s,"repeater"))checkRepeater(s,pos);else checkComparator(s,pos);}
            else if(support==0&&naturalPlantRemoval.remove(pos,s,0,fluids.random())){
                // Native neighborChanged uses dropResources + removeBlock,
                // not destroyBlock's break particle, then six neighbor sets.
                for(var d:Direction.values())neighbors.around(d.move(pos),blockKind(s),pos,null,null);
            }
            return;
        }
        boolean powered = signals.hasNeighbor(pos, true);
        if(LiveBigDripleaf.leaf(s)){
            if(powered)runDripleafTilt(s,pos,true);
            return;
        }
        String trapdoor=trapdoorMaterial(registry.blockType(s));
        if(stockDoor(s)){
            doorPower(pos,s,source,powered);
        } else if(trapdoor!=null){
            trapdoorPower(pos,s,powered,trapdoor);
        } else if(fenceGate(s)){
            // FenceGateBlock.neighborChanged. A changed power state sets both
            // properties, before a sound, which is only emitted for an actual swing.
            if(powered!=flag(s,"powered")){
                int next=with(with(s,"powered",Boolean.toString(powered)),"open",Boolean.toString(powered));
                try {
                    if(world.replace(pos,next,2).isEmpty())return;
                }catch(IOException failure){throw new UncheckedIOException(failure);}
                if(flag(s,"open")!=powered){
                    fenceGateSound(pos,s,powered,-1);
                    fenceGateVibrations.accept(pos,powered);
                }
            }
        } else if(StockEmptyCrafter.handles(s)){
            try{crafters.power(pos,s,powered);}catch(IOException failure){throw new UncheckedIOException(failure);}
        } else if(StockBellShape.handles(s)){
            if(powered!=flag(s,"powered")&&bells.held(pos)){
                var row=world.blockEntity(pos).orElseThrow();var face=facing(s);
                int next=with(s,"powered",Boolean.toString(powered));
                try{
                    world.replaceBellPower(pos,s,next,row,powered?()->bells.ring(pos,face):null,
                            powered?()->bellVibrations.apply(pos,s):null);
                }catch(IOException failure){throw new UncheckedIOException(failure);}
            }
        } else if(is(s,"note_block")){
            if(powered!=flag(s,"powered")){
                if(powered)notes.playPowered(pos,s);
                set(pos,with(s,"powered",Boolean.toString(powered)));
            }
        } else if (is(s, "redstone_lamp")) {
            if (powered && !flag(s,"lit")) lampLit(pos,s,true);
            else if (!powered && flag(s,"lit")) world.scheduleBlock(blockKind(s), pos, 4, 0);
        } else if (StockEmptyDispenser.kind(registry.blockType(s))) {
            // Native dispensers also read the power received at the block above.
            emptyDispenserPower(pos,s,powered||signals.hasNeighbor(pos.offset(0,1,0),true));
        } else if (stockSkullKind(registry.blockType(s))) {
            // AbstractSkullBlock.neighborChanged: only POWERED changes, with
            // UPDATE_CLIENTS. The passive skull block entity is retained.
            if(powered!=flag(s,"powered"))try{
                world.replace(pos,with(s,"powered",Boolean.toString(powered)),2);
            }catch(IOException failure){throw new UncheckedIOException(failure);}
        } else if (stockCopperBulbKind(registry.blockType(s))) {
            bulbPower(pos,s,powered);
        } else if (is(s, "redstone_wire")) {
            updateWire(pos,s);
        } else if (is(s,"hopper")) {
            checkHopperPower(s,pos);
        } else if (is(s,"redstone_torch") || is(s,"redstone_wall_torch")) {
            int kind=blockKind(s);
            if(flag(s,"lit")==torchPowered(s,pos)&&!world.willBlockTickThisTick(kind,pos))
                world.scheduleBlock(kind,pos,2,0);
        }
    }
    /** Native empty dispenser/dropper trigger, without advertising any
     * nonempty dispense behavior. A falling state edge remains safe even
     * if an item arrived since the supported empty rising edge. */
    private void emptyDispenserPower(BlockPos pos,int state,boolean powered){
        if(powered==flag(state,"triggered"))return;
        if(powered&&!StockEmptyDispenser.empty(world,pos,state))return;
        int next=with(state,"triggered",Boolean.toString(powered));
        try{world.replaceDispenserPower(pos,state,next,powered?()->world.scheduleBlock(blockKind(state),pos,4,0):null);}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    // Pinned 26.4.1 registry: seven pairs of floor/wall skull types.
    static boolean stockSkullKind(int kind){return kind>=510&&kind<=523;}
    static boolean stockCopperBulbKind(int kind){return kind>=1214&&kind<=1221;}
    /** CopperBulbBlock.checkAndFlip: only a rising edge flips light and clicks. */
    private void bulbPower(BlockPos pos,int s,boolean powered){
        if(powered==flag(s,"powered"))return;
        int next=with(s,"powered",Boolean.toString(powered));
        Runnable sound=null;
        if(powered){
            boolean lit=!flag(s,"lit");
            next=with(next,"lit",Boolean.toString(lit));
            sound=()->fluids.stockSound(pos,lit?"minecraft:block.copper_bulb.turn_on":"minecraft:block.copper_bulb.turn_off",1f,1f,-1);
        }
        try{world.replaceCopperBulbPower(pos,s,next,sound);}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    /** RedstoneLampBlock receiver and tick both use UPDATE_CLIENTS only;
     * shape propagation still runs, but not an unrelated neighbor notification. */
    private void lampLit(BlockPos pos,int s,boolean lit){
        try{world.replace(pos,with(s,"lit",Boolean.toString(lit)),2);}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    /** Native ownerless projectile tilt_leaf(full,true), not entity step. */
    LiveItemEntities.DripleafLandPlan prepareProjectileDripleaf(BlockPos at,int before,int receivers,long time){
        if(!LiveBigDripleaf.leaf(before)||world.state(at).orElse(-1)!=before||time!=world.gameTime())return null;
        int next=with(before,"tilt","full");
        var receiver=receivers==1&&before!=next?projectileDripleafVibrations.apply(at,before):null;
        if(receivers!=0&&(receivers!=1||receiver==null))return null;
        return new LiveItemEntities.DripleafLandPlan(at,before,next,Math.addExact(time,100),receiver);
    }
    boolean commitProjectileDripleaf(LiveItemEntities.DripleafLandPost post)throws IOException{
        world.flush();
        if(post.completed)return true;
        var plan=post.plan;
        if(!LiveBigDripleaf.leaf(plan.before())||!LiveBigDripleaf.leaf(plan.next())||!prop(plan.next(),"tilt").equals("full"))return false;
        // Native tilt_leaf always sounds/schedules, even if the state already
        // equals full; scheduler's existing pending key is never refreshed.
        return world.replaceProjectileDripleaf(plan,()->{
            float pitch=LiveBigDripleafTilt.pitch(fluids.random().nextFloat());
            fluids.stockSound(plan.pos(),"minecraft:block.big_dripleaf.tilt_down",1F,pitch);
            world.scheduleBlockAt(blockKind(plan.before()),plan.pos(),plan.due(),0);
            post.completed=true;
        });
    }
    /** Dispatch after the scheduled kind has been checked against the current block. */
    private void runDripleafTilt(int state,BlockPos at,boolean powered){
        String before=prop(state,"tilt"),after=LiveBigDripleafTilt.next(before,powered);
        if(before.equals(after))return;
        int next=with(state,"tilt",after);
        try{if(world.replace(at,next,2).isEmpty())return;}
        catch(IOException failure){throw new UncheckedIOException(failure);}
        dripleafVibrations.changed(at,state,next);
        float pitch=LiveBigDripleafTilt.pitch(fluids.random().nextFloat());
        fluids.stockSound(at,"minecraft:block.big_dripleaf.tilt_"+(after.equals("none")?"up":"down"),1f,pitch);
        int delay=LiveBigDripleafTilt.delay(after);
        if(delay>0)world.scheduleBlock(blockKind(state),at,delay,0);
    }
    // Ordinary attached, supported stock line. Unknown or wider dynamics are
    // refused before issuing a write or a deadline, not approximated as air.
    // This owns the source tick only, not placement, destruction or shearing.
    private record TripwireLine(BlockPos from,int first,Direction way,BlockPos to,int other,
                                java.util.List<BlockPos> wires,boolean powered){}
    private boolean tripwireSide(int s,Direction d){
        return d!=Direction.DOWN&&d!=Direction.UP&&flag(s,side(d));
    }
    private TripwireLine tripwireLine(BlockPos from,int first,BlockPos changedWire,boolean wirePower){
        if(!is(first,"tripwire_hook")||!flag(first,"attached"))return null;
        Direction way=facing(first);
        if(way==null||way.ordinal()<2)return null;
        if(!is(world.state(way.opposite().move(from)).orElse(0),"stone"))return null;
        var path=new java.util.ArrayList<BlockPos>(40);boolean powered=false,found=changedWire==null;
        var to=from;
        for(int distance=1;distance<42;distance++){
            to=way.move(to);int s=world.state(to).orElse(-1);
            if(s<0)return null;
            if(is(s,"tripwire_hook")){
                if(!found||distance<2||facing(s)!=way.opposite()||!flag(s,"attached")||
                        flag(s,"powered")!=flag(first,"powered")||
                        !is(world.state(way.move(to)).orElse(0),"stone"))return null;
                var all=new java.util.HashSet<>(path);all.add(from);all.add(to);
                var halo=new java.util.HashSet<>(all);
                halo.add(way.opposite().move(from));halo.add(way.move(to));
                // Only passive cells and ordinary lamp receivers can observe
                // the nested notifications in this admitted line. No piston,
                // fluid, hook removal, provider or plugin feedback assumption.
                for(var at:halo)for(var d:Direction.values()){
                    var beside=d.move(at);if(all.contains(beside))continue;
                    int b=world.state(beside).orElse(-1);if(b<0)return null;
                    if(!is(b,"air")&&!is(b,"stone")&&!is(b,"redstone_lamp"))return null;
                }
                return new TripwireLine(from,first,way,to,s,java.util.List.copyOf(path),powered);
            }
            if(!StockTripwireShape.handles(s)||!flag(s,"attached")||flag(s,"disarmed"))return null;
            for(var side:HORIZONTAL)if(tripwireSide(s,side)!=(side==way||side==way.opposite()))return null;
            path.add(to);
            if(to.equals(changedWire)){powered|=wirePower;found=true;}else powered|=flag(s,"powered");
        }
        return null;
    }
    private void tripwireNotice(BlockPos at,int s,Direction d){
        neighbors.around(at,blockKind(s),at,null,null);
        neighbors.around(d.opposite().move(at),blockKind(s),at,null,null);
    }
    private void tripwireEmit(BlockPos at,boolean was,boolean powered){
        if(was==powered)return;
        fluids.stockSound(at,"minecraft:block.tripwire.click_"+(powered?"on":"off"),.4f,powered?.6f:.5f);
        tripwireVibrations.accept(at,powered);
    }
    private void tripwireApply(TripwireLine line)throws IOException{
        boolean old=flag(line.first(),"powered"),next=line.powered();
        int same=with(line.first(),"powered",Boolean.toString(next));
        int far=with(line.other(),"powered",Boolean.toString(next));
        if(far!=line.other()&&world.replace(line.to(),far,3).isEmpty())return;
        tripwireNotice(line.to(),far,line.way().opposite());
        if(world.state(line.from()).orElse(-1)!=line.first())return;
        tripwireEmit(line.to(),old,next);
        tripwireEmit(line.from(),old,next);
        if(same!=line.first()&&world.replace(line.from(),same,3).isEmpty())return;
        tripwireNotice(line.from(),same,line.way());
    }
    private void tripwireHookTick(BlockPos pos,int s)throws IOException{
        var line=tripwireLine(pos,s,null,false);if(line!=null)tripwireApply(line);
    }
    private void tripwireWireTick(BlockPos pos,int s)throws IOException{
        if(!flag(s,"powered")||!flag(s,"attached")||!plateCountBound)return;
        // The native tick samples the actual attached contact box. The
        // existing held, non-spectator pressure-body count supplies this cut.
        var box=new Aabb(pos.x(),pos.y()+.0625,pos.z(),pos.x()+1.,pos.y()+.15625,pos.z()+1.);
        boolean pressed=plateCount.count(box,false)>0;
        for(var way:new Direction[]{Direction.SOUTH,Direction.WEST}){
            var at=pos;
            for(int distance=1;distance<42;distance++){
                at=way.move(at);int neighbor=world.state(at).orElse(-1);if(neighbor<0)return;
                if(StockTripwireShape.handles(neighbor))continue;
                if(!is(neighbor,"tripwire_hook")||facing(neighbor)!=way.opposite())break;
                var line=tripwireLine(at,neighbor,pos,pressed);
                if(line==null)return;
                // Native checkPressed publishes the source first and then
                // recalculates the line with the source's new state.
                if(!pressed){
                    if(world.replace(pos,with(s,"powered","false"),3).isEmpty())return;
                    world.scheduleBlock(blockKind(neighbor),at,10,0);
                    tripwireApply(line);
                }
                world.scheduleBlock(blockKind(s),pos,pressed?10:1,0);
                return;
            }
        }
    }
    public void tick(int kind, BlockPos pos) {
        var current = state(pos);
        if (current.isEmpty()) return;
        int s = current.getAsInt();
        if (blockKind(s) != kind) return;
        if(scaffolding!=null&&LiveScaffoldingSupport.dry(s)){scaffolding.tick(pos,s);return;}
        try{
            if(is(s,"tripwire_hook")){tripwireHookTick(pos,s);return;}
            if(StockTripwireShape.handles(s)){tripwireWireTick(pos,s);return;}
        }catch(IOException failure){throw new UncheckedIOException(failure);}
        try{if(snifferEggs!=null&&snifferEggs.scheduled(s,pos))return;
            if(driedGhast!=null&&driedGhast.scheduled(s,pos))return;}
        catch(IOException failure){throw new UncheckedIOException(failure);}
        if(StockEmptyCrafter.handles(s)){crafters.scheduled(pos,s);return;}
        if(StockEmptyDispenser.kind(registry.blockType(s))){
            // dispense_from finds no nonempty slot: failure level event then activation post,
            // without a random selection or requiring the trigger still high.
            if(StockEmptyDispenser.empty(world,pos,s)){
                fluids.event(pos,1001,0);
                emptyDispenserVibrations.accept(pos,s);
            }else if(stockScheduledDropper&&StockScheduledDropper.handles(s)){
                try{StockScheduledDropper.tick(world,this,pos,s,fluids.random());}
                catch(IOException failure){throw new UncheckedIOException(failure);}
            }
            return;
        }

        // SculkSensorBlock.tick (world/sources.calx): retain the sensor's other
        // properties and its live block entity. An arbitrary saved cooldown
        // can still carry power, so only the active transition clears it.
        if(sculkSensor(s)) {
            String phase=prop(s,"sculk_sensor_phase");
            if("active".equals(phase)) {
                set(pos,with(with(s,"sculk_sensor_phase","cooldown"),"power","0"));
                world.scheduleBlock(kind,pos,10,0);
                neighbors.around(pos,kind,pos,null,null);
                neighbors.around(Direction.DOWN.move(pos),kind,pos,null,null);
            } else if("cooldown".equals(phase)) {
                set(pos,with(s,"sculk_sensor_phase","inactive"));
                if(!flag(s,"waterlogged")) {
                    float pitch=fluids.random().nextFloat()*.2f+.8f;
                    fluids.stockSound(pos,"minecraft:block.sculk_sensor.clicking_stop",1f,pitch);
                }
            }
            return;
        }
        // Ordinary non-summoning shriekers have no server-side warden response.
        // Leave the summoning branch to a future implementation of tryRespond.
        if(is(s,"sculk_shrieker")) {
            if(!flag(s,"can_summon")&&flag(s,"shrieking"))
                set(pos,with(s,"shrieking","false"));
            return;
        }
        if(LiveSoilCover.handles(s)){
            // Farmland rechecks survival at execution; a queued path tick always converts.
            if(!LiveSoilCover.path(s)){
                var above=state(pos.offset(0,1,0));
                if(above.isEmpty()||LiveSoilCover.survives(s,above.getAsInt(),fluids))return;
            }
            try{
                if(soilDirtVibrations!=null)world.replaceSoilDirt(pos,s,LiveSoilCover.DIRT,()->soilPushUp.accept(pos),
                        ()->soilDirtVibrations.changed(pos,s,LiveSoilCover.DIRT));
                else {soilPushUp.accept(pos);world.replace(pos,LiveSoilCover.DIRT,3);}
            }catch(IOException failure){throw new UncheckedIOException(failure);}
            return;
        }
        if(LiveBigDripleaf.leaf(s)){
            runDripleafTilt(s,pos,signals.hasNeighbor(pos,true));
            return;
        }
        if(LiveBigDripleaf.stem(s)){
            if(LiveBigDripleaf.survives(s,()->world.state(pos.offset(0,-1,0)).orElse(-1),
                    ()->world.state(pos.offset(0,1,0)).orElse(-1))==0){
                int replacement=fluids.waterlogged(s)?fluids.legacyLiquidState(fluids.waterFluid(),0):0;
                if(naturalPlantRemoval.remove(pos,s,replacement,fluids.random()))fluids.event(pos,2001,s);
            }
            return;
        }
        if(LiveHangingMoss.handles(s)){
            if(LiveHangingMoss.support(pos,world,fluids)==0
                    &&naturalPlantRemoval.remove(pos,s,0,fluids.random()))
                fluids.event(pos,2001,s);
            return;
        }
        if(LiveGrowingPlants.handles(s)){
            if(LiveGrowingPlants.survives(s,pos,world,fluids)==0){
                int replacement=LiveGrowingPlants.water(s)?fluids.legacyLiquidState(fluids.waterFluid(),0):0;
                if(naturalPlantRemoval.remove(pos,s,replacement,fluids.random()))fluids.event(pos,2001,s);
            }
            return;
        }
        if(LiveColumnPlants.handles(s)){
            if(LiveColumnPlants.survives(s,pos,p->world.state(p).orElse(-1),fluids)==0
                    &&naturalPlantRemoval.remove(pos,s,0,fluids.random()))
                fluids.event(pos,2001,s);
            return;
        }
        try{if(eyeblossoms!=null&&eyeblossoms.scheduled(s,pos,fluids.random()))return;}
        catch(IOException failure){throw new UncheckedIOException(failure);}
        if(LiveBambooGrowth.stalk(s)){
            var below=state(pos.offset(0,-1,0));
            if(below.isPresent()&&!LiveBambooGrowth.supported(below.getAsInt()))fluids.displace(pos,0,512);
            return;
        }
        if(LiveChorusGrowth.plant(s)||LiveChorusGrowth.flower(s)){
            if(LiveChorusGrowth.survives(s,pos,p->world.state(p).orElse(-1))==0)
                fluids.displace(pos,0,512);
            return;
        }
        if(calcite.world.LiveChunkEditor.countedId(s)!=null){world.containers.recheck(pos);return;}
        if (is(s,"hopper")) { hoppers.tick(pos,s); return; }
        if(pistons.base(s)) { pistons.act(pos,s); return; }
        if(pistons.moving(s)) { pistons.tickMoving(pos,s); return; }
        if (is(s,"frosted_ice")) {
            waterBlocks.tick(pos,s);
            return;
        }
        if(is(s,"cauldron")||is(s,"water_cauldron")) {
            tickCauldron(pos,s);
            return;
        }
        if(leaves(s)) {
            tickLeaves(pos,s);
            return;
        }
        if(is(s,"observer")) {
            tickObserver(pos,s,kind);
            return;
        }
        if(is(s,"composter")){
            if("7".equals(prop(s,"level")))try{
                world.replaceComposterLevel(pos,s,with(s,"level","8"),
                        ()->fluids.stockSound(pos,"minecraft:block.composter.ready",1f,1f));
            }catch(IOException failure){throw new UncheckedIOException(failure);}
            return;
        }
        if(is(s,"target")) {
            if(targetPower(s)!=0)set(pos,with(s,"power","0"));
            return;
        }
        if(is(s,"lectern")) {
            // LecternBlock.changePowered and updateBelow. The stock simulation
            // has the native non-experimental neighbor order (no RNG draw).
            if(flag(s,"powered"))set(pos,with(s,"powered","false"));
            neighbors.around(Direction.DOWN.move(pos),kind,pos,null,null);
            return;
        }
        if(is(s,"sculk_catalyst")) {
            // SculkCatalystBlock.tick clears the bloom, not its saved cursors.
            if(flag(s,"bloom"))set(pos,with(s,"bloom","false"));
            return;
        }
        if(lightningRod(s)) {
            tickLightningRod(pos,s,kind);
            return;
        }
        String coral=livingCoral(s);
        if(coral!=null) {
            tickCoral(pos,s,coral);
            return;
        }
        if(is(s,"bubble_column")||bubbleSource(s)) {
            tickBubbleColumn(pos,s);
            return;
        }
        if (plate(s)) {
            if(platePower(s)>0)checkPlate(s,pos,true);
        } else if (button(s)) {
            if (flag(s,"powered")) {
                try {
                    if(world.replace(pos,with(s,"powered","false"),3).isEmpty())return;
                } catch(IOException failure){throw new UncheckedIOException(failure);}
                attachedNeighbours(pos,s);
                buttonClick(s,pos,false,-1);
                if(is(s,"stone_button")||is(s,"polished_blackstone_button"))stoneButtonVibrations.accept(pos);
            }
        } else if (is(s,"redstone_lamp")) {
            if (flag(s,"lit") && !signals.hasNeighbor(pos,true)) lampLit(pos,s,false);
        } else if (is(s,"comparator")) {
            tickComparator(s,pos);
        } else if (is(s,"repeater")) {
            Direction facing = facing(s);
            if (facing == null || signals.repeaterLocked(pos, facing)) return;
            boolean input = diodeInput(pos,facing)>0;
            boolean powered=flag(s,"powered");
            if(powered&&input)return;
            // Native DiodeBlock.tick changes the powered fact with flags 2,
            // and its directed front follows before a short-pulse off tick.
            try{
                if(world.replace(pos,with(s,"powered",Boolean.toString(!powered)),2).isEmpty())return;
            }catch(IOException failure){throw new UncheckedIOException(failure);}
            diodeFront(s,pos);
            if(!powered&&!input)world.scheduleBlock(kind,pos,delay(s),-2);
        } else if (is(s,"redstone_torch") || is(s,"redstone_wall_torch")) {
            tickTorch(s,pos);
        }
    }
    /** RedstoneWallTorchBlock samples its actual support, not the floor. */
    private boolean torchPowered(int s,BlockPos pos){
        Direction back=Direction.DOWN;
        if(is(s,"redstone_wall_torch")){
            Direction f=facing(s);
            if(f==null)return false;
            back=f.opposite();
        }
        return signals.signal(back.move(pos),back,true)>0;
    }
    boolean managedTorchPowered(int s,BlockPos pos){return torchPowered(s,pos);}
    private void forgetTorchToggles(long now){
        // The native history belongs to the level and discards an entry
        // only when it is strictly older than 60 ticks.
        while(!torchToggles.isEmpty()&&now-torchToggles.peekFirst().when()>60){
            var gone=torchToggles.removeFirst().pos();
            torchCounts.compute(gone,(p,n)->n==null||n==1?null:n-1);
        }
    }
    private void torchTurnedOff(BlockPos pos){
        long now=world.gameTime();forgetTorchToggles(now);
        torchToggles.addLast(new TorchToggle(pos,now));
        if(torchCounts.merge(pos,1,Integer::sum)>=8){
            fluids.event(pos,1502,0);
            var at=state(pos);
            if(at.isPresent())world.scheduleBlock(blockKind(at.getAsInt()),pos,160,0);
        }
    }
    private void tickTorch(int s,BlockPos pos){
        boolean powered=torchPowered(s,pos);
        forgetTorchToggles(world.gameTime());
        if(flag(s,"lit")){
            if(powered)try{
                world.replaceTorchOff(pos,s,with(s,"lit","false"),()->torchTurnedOff(pos));
            }catch(IOException failure){throw new UncheckedIOException(failure);}
        }else if(!powered&&torchCounts.getOrDefault(pos,0)<8){
            set(pos,with(s,"lit","true"));
        }
    }
    @FunctionalInterface interface DrippedCauldronVibrations{void filled(BlockPos pos,int before,int after);}
    private DrippedCauldronVibrations drippedCauldronVibrations;
    void drippedCauldronVibrations(DrippedCauldronVibrations output){drippedCauldronVibrations=Objects.requireNonNull(output);}
    static int drippedCauldronResult(int before,boolean water){
        var r=VanillaWorldRegistries.v26_4_1();
        if(before<0||before>=r.blockStates().size())return -1;
        String kind=r.commandText(before);
        if(kind.equals("minecraft:cauldron"))return r.blockStates().decode(new StringTag(water?"minecraft:water_cauldron":"minecraft:lava_cauldron"));
        if(!water)return -1;
        for(int n=1;n<3;n++)if(kind.equals("minecraft:water_cauldron[level="+n+"]"))
            return r.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:water_cauldron"),
                    "properties",new CompoundTag(Map.of("level",new StringTag(Integer.toString(n+1)))))));
        return -1;
    }
    static boolean validDrippedCauldron(int before,int after){
        return after>=0&&(after==drippedCauldronResult(before,true)||after==drippedCauldronResult(before,false));
    }
    private boolean descendingSpeleothem(int s) {
        return "down".equals(prop(s,"vertical_direction"))
                &&(is(s,"pointed_dripstone")||is(s,"icicle")||is(s,"sulfur_spike"));
    }
    private void tickCauldron(BlockPos pos,int s) {
        BlockPos tip=null;
        int tipState=-1;
        for(int i=1;i<11;i++) {
            var at=pos.offset(0,i,0);
            var cell=state(at);
            if(cell.isEmpty())return;
            int above=cell.getAsInt();
            if(descendingSpeleothem(above)&&"tip".equals(prop(above,"thickness"))&&!flag(above,"waterlogged")) {
                tip=at;
                tipState=above;
                break;
            }
            // Only clear air columns are owned here; shaped openings need the drip collision context.
            if(!fluids.air(above))return;
        }
        if(tip==null)return;
        FlowingFluid.Liquid source=null;
        for(int i=1;i<11;i++) {
            BlockPos at=tip.offset(0,i,0);
            var root=state(at);
            if(root.isEmpty())return;
            int above=root.getAsInt();
            if(!name(above).equals(name(tipState))) {
                var beyond=state(Direction.UP.move(at));
                if(beyond.isEmpty())return;
                source=fluids.liquid(beyond.getAsInt());
                break;
            }
            if(!descendingSpeleothem(above))return;
        }
        if(source==null||!source.source())return;
        boolean water=fluids.waterType(source.id());
        if(!water&&source.id()!=fluids.lavaFluid())return;
        int next=drippedCauldronResult(s,water);
        if(next<0)return;
        try {
            if(drippedCauldronVibrations!=null){
                world.replaceDrippedCauldron(pos,s,next,()->{
                    drippedCauldronVibrations.filled(pos,s,next);
                    fluids.event(pos,water?1047:1046,0);
                });
            }else if(world.replace(pos,next,3).isPresent()) {
                fluids.blockChanged(pos);
                fluids.event(pos,water?1047:1046,0);
            }
        } catch(IOException failure) { throw new UncheckedIOException(failure); }
    }
    private static final Direction[] LEAF_READ_ORDER=Direction.values();
    private boolean leaves(int s) {return VanillaLeafStates.leaf(s);}
    private void tickLeaves(BlockPos pos,int s) {
        int distance=VanillaLeafStates.scheduledDistance(d->read(LEAF_READ_ORDER[d].move(pos)));
        int next=VanillaLeafStates.withDistance(s,distance);
        if(next!=s)set(pos,next);
    }
    private boolean lightningRod(int s) {
        return switch(name(s)) {
            case "minecraft:lightning_rod","minecraft:exposed_lightning_rod",
                 "minecraft:weathered_lightning_rod","minecraft:oxidized_lightning_rod",
                 "minecraft:waxed_lightning_rod","minecraft:waxed_exposed_lightning_rod",
                 "minecraft:waxed_weathered_lightning_rod","minecraft:waxed_oxidized_lightning_rod" -> true;
            default -> false;
        };
    }
    boolean savedSensorInactive(int state){return sculkSensor(state)&&"inactive".equals(prop(state,"sculk_sensor_phase"));}
    /** Native calibrated back input, only known air/direct stock target or redstone block. */
    OptionalInt isolatedCalibratedBackSignal(BlockPos pos,int state){
        if(!is(state,"calibrated_sculk_sensor")||!savedSensorInactive(state))return OptionalInt.empty();
        Direction face=facing(state);if(face==null)return OptionalInt.empty();
        Direction back=face.opposite();var inputPos=back.move(pos);var input=world.state(inputPos);
        if(input.isEmpty())return OptionalInt.empty();int s=input.getAsInt();
        if(!isAir(s)&&!is(s,"target")&&!is(s,"redstone_block"))return OptionalInt.empty();
        if(conductor(s,inputPos)){
            // Prove the direct inputs of a potentially conducting stock target
            // are neutral except this checked inactive sensor. No unknown wire,
            // solid-conductor chain or arbitrary source inference.
            for(var side:Direction.values()){
                var neighbor=side.move(inputPos);var value=world.state(neighbor);
                if(value.isEmpty()||!isAir(value.getAsInt())&&!(neighbor.equals(pos)&&value.getAsInt()==state))
                    return OptionalInt.empty();
            }
        }
        return OptionalInt.of(signals.signal(inputPos,back,true));
    }
    boolean savedOrdinaryShrieker(int state){return is(state,"sculk_shrieker")&&!flag(state,"can_summon");}
    boolean savedShriekerInactive(int state){return savedOrdinaryShrieker(state)&&!flag(state,"shrieking");}
    boolean activateSavedShrieker(BlockPos pos,CompoundTag expected,CompoundTag listener,int state,Runnable particles)throws IOException{
        if(!savedShriekerInactive(state))return false;
        int next=with(state,"shrieking","true");
        return world.editSavedShrieker(pos,expected,listener,state,next,particles,()->{
            // Native ordinary tryShriek: flags2, block tick +90, event3007.
            // Retain this continuation with the committed edit across a disk
            // refusal, rather than publishing a sound/queue before the save.
            world.scheduleBlock(blockKind(state),pos,90,0);
            fluids.event(pos,3007,0);
            analogChanged(pos);
        });
    }
    boolean savedOrdinarySensorActive(int state){
        return is(state,"sculk_sensor")&&"active".equals(prop(state,"sculk_sensor_phase"));
    }
    boolean savedOrdinarySensorInactive(int state){
        return is(state,"sculk_sensor")&&savedSensorInactive(state);
    }
    boolean activateSavedSensorTendrils(BlockPos pos,CompoundTag expected,CompoundTag listener,int power,int state,
            LiveSavedVibrations.Candidate receiver,Runnable particles)throws IOException{
        if(!savedOrdinarySensorInactive(state)||power<1||power>15)return false;
        int active=with(with(state,"sculk_sensor_phase","active"),"power",Integer.toString(power));
        return world.editSavedSensorTendrils(pos,expected,listener,state,active,receiver,particles,()->{
            world.scheduleBlock(blockKind(state),pos,30,0);
            neighbors.around(pos,blockKind(state),pos,null,null);
            neighbors.around(Direction.DOWN.move(pos),blockKind(state),pos,null,null);
            // The durable receiver candidate already belongs to this exact
            // sensor's source-bearing tendrils event (no generic emitter).
            if(!flag(state,"waterlogged")){
                float pitch=fluids.random().nextFloat()*.2f+.8f;
                fluids.stockSound(pos,"minecraft:block.sculk_sensor.clicking",1f,pitch);
            }
            analogChanged(pos);
        });
    }
    boolean activateSavedSensor(BlockPos pos,CompoundTag expected,CompoundTag listener,int frequency,int power,int state)throws IOException{
        if(!savedSensorInactive(state)||power<1||power>15)return false;
        int active=with(with(state,"sculk_sensor_phase","active"),"power",Integer.toString(power));
        if(!world.editSavedSensor(pos,expected,listener,frequency,state,active))return false;
        int kind=blockKind(state);
        world.scheduleBlock(kind,pos,is(state,"calibrated_sculk_sensor")?10:30,0);
        neighbors.around(pos,kind,pos,null,null);
        neighbors.around(Direction.DOWN.move(pos),kind,pos,null,null);
        // Caller only admits isolated non-resonating stock sensor geometry.
        if(!flag(state,"waterlogged")){
            float pitch=fluids.random().nextFloat()*.2f+.8f;
            fluids.stockSound(pos,"minecraft:block.sculk_sensor.clicking",1f,pitch);
        }
        return true;
    }
    private boolean sculkSensor(int s) { return is(s,"sculk_sensor")||is(s,"calibrated_sculk_sensor"); }
    /** Native block-specific effects of an accepted stock snowball hit. */
    void snowballBlockHit(calcite.game.BlockRaycast.Hit hit)throws IOException {snowballBlockHit(hit,false);}
    void snowballBlockHit(calcite.game.BlockRaycast.Hit hit,boolean bell)throws IOException {
        if(hit==null||hit.missed()||hit.border())return;
        BlockPos pos=hit.block();
        var current=state(pos);
        if(current.isEmpty())return;
        int s=current.getAsInt();
        switch(name(s)){
            // AmethystBlock and AmethystClusterBlock's complete pinned class closure.
            case "minecraft:amethyst_block","minecraft:budding_amethyst","minecraft:small_amethyst_bud",
                 "minecraft:medium_amethyst_bud","minecraft:large_amethyst_bud","minecraft:amethyst_cluster" -> {
                float pitch=.5f+fluids.random().nextFloat()*1.2f;
                fluids.stockSound(pos,"minecraft:block.amethyst_block.chime",1f,pitch);
                return;
            }
            case "minecraft:bell" -> {
                if(bell&&bells.held(pos)&&StockBellShape.properHit(s,hit.face().ordinal(),hit.point().y()-pos.y()))
                    bells.ring(pos,hit.face());
                return;
            }
            case "minecraft:target" -> {}
            default -> {return;}
        }
        int kind=blockKind(s);
        if(world.hasBlockTick(kind,pos))return;
        int power=targetStrength(hit.face(),hit.point()),next=with(s,"power",Integer.toString(power));
        // Native queues a pulse even when the computed strength didn't change.
        // Do not queue a write for a Java column that refused a real change.
        if(next!=s&&world.replace(pos,next,3).isEmpty())return;
        world.scheduleBlock(kind,pos,8,0);
    }
    /** Only the ownerless ordinary arrow's proved first contact can use
     * this internal native 20-tick target continuation. */
    LiveItemEntities.ArrowTargetPost prepareArrowTarget(calcite.game.BlockRaycast.Hit hit,long time){
        if(hit==null||hit.missed()||hit.border()||time!=world.gameTime())return null;
        int state=read(hit.block());if(state<0||!is(state,"target"))return null;
        int kind=blockKind(state),power=targetStrength(hit.face(),hit.point());
        return new LiveItemEntities.ArrowTargetPost(hit.block(),state,with(state,"power",Integer.toString(power)),
                world.hasBlockTick(kind,hit.block()),Math.addExact(time,20));
    }
    boolean commitArrowTarget(LiveItemEntities.ArrowTargetPost post)throws IOException{
        if(post==null||!is(post.before(),"target")||!is(post.next(),"target"))return false;
        if(post.pending())return true; // Existing pulse is not refreshed.
        return world.replaceArrowTargetPower(post.pos(),post.before(),post.next(),blockKind(post.before()),post.due());
    }
    static int targetStrength(Direction face,calcite.game.Vec3 point){
        double dx=Math.abs(point.x()-Math.floor(point.x())-.5);
        double dy=Math.abs(point.y()-Math.floor(point.y())-.5);
        double dz=Math.abs(point.z()-Math.floor(point.z())-.5);
        double far=switch(face){
            case UP,DOWN->Math.max(dx,dz);
            case NORTH,SOUTH->Math.max(dx,dy);
            case EAST,WEST->Math.max(dy,dz);
        };
        double share=Math.clamp((.5-far)/.5,0.,1.);
        return Math.max(1,(int)Math.ceil(15.*share));
    }
    private int targetPower(int s) {
        return Integer.parseInt(prop(s,"power"));
    }
    private void tickLightningRod(BlockPos pos,int s,int kind) {
        var facing=facing(s);
        if(facing==null)return;
        try {
            if(flag(s,"powered")&&world.replace(pos,with(s,"powered","false"),3).isEmpty())return;
        } catch(IOException failure) { throw new UncheckedIOException(failure); }
        neighbors.around(facing.opposite().move(pos),kind,pos,null,null);
    }
    private void tickObserver(BlockPos pos,int s,int kind) {
        Direction front=facing(s);
        if(front==null)return;
        boolean powered=flag(s,"powered");
        try {
            int next=with(s,"powered",Boolean.toString(!powered));
            if(world.replace(pos,next,2).isEmpty())return;
        } catch(IOException failure) { throw new UncheckedIOException(failure); }
        if(!powered)world.scheduleBlock(kind,pos,2,0);
        BlockPos output=front.opposite().move(pos);
        neighbors.simple(output,kind,pos,null);
        neighbors.around(output,kind,pos,front,null);
    }
    private int delay(int s) {
        try { return Integer.parseInt(Objects.requireNonNullElse(prop(s,"delay"),"1")) * 2; }
        catch (NumberFormatException invalid) { return 2; }
    }
    Direction facing(int s) {
        String facing = prop(s,"facing");
        if (facing == null) return null;
        return switch (facing) {
            case "north" -> Direction.NORTH; case "south" -> Direction.SOUTH;
            case "west" -> Direction.WEST; case "east" -> Direction.EAST;
            case "up" -> Direction.UP; case "down" -> Direction.DOWN; default -> null;
        };
    }
    private int wireStrength(BlockPos pos) {
        int direct=signals.bestNeighbor(pos,false);
        if(direct==15)return 15;
        int wire=0;
        boolean aboveChecked=false,aboveConducts=false;
        for(var d:HORIZONTAL){
            var at=d.move(pos);int next=read(at);
            wire=Math.max(wire,wirePower(next));
            if(conductor(next,at)){
                if(!aboveChecked){
                    aboveChecked=true;var above=Direction.UP.move(pos);
                    aboveConducts=conductor(read(above),above);
                }
                if(!aboveConducts)wire=Math.max(wire,wirePower(read(Direction.UP.move(at))));
            }else wire=Math.max(wire,wirePower(read(Direction.DOWN.move(at))));
        }
        return Math.max(direct,Math.max(0,wire-1));
    }
    private static final Direction[] HORIZONTAL={Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST};
    private String side(Direction d){return d.name().toLowerCase(java.util.Locale.ROOT);}
    private boolean joinsWire(int s,Direction d) {
        if(is(s,"redstone_wire"))return true;
        if(d==null)return false;
        if(is(s,"repeater")||is(s,"comparator"))return facing(s)==d||facing(s)==d.opposite();
        if(is(s,"observer"))return facing(s)==d;
        return source(s);
    }
    private String wireSide(BlockPos pos,Direction d,boolean up) {
        var at=d.move(pos);int next=read(at);
        if(up&&fluids.fullFace(next,Direction.UP)&&joinsWire(read(Direction.UP.move(at)),null))
            return fluids.fullFace(next,d.opposite())?"up":"side";
        if(joinsWire(next,d))return "side";
        if(!conductor(next,at)&&joinsWire(read(Direction.DOWN.move(at)),null))return "side";
        return "none";
    }
    private int wireConnections(int s,BlockPos pos) {
        boolean dot=true;
        for(var d:HORIZONTAL)if(!"none".equals(prop(s,side(d))))dot=false;
        var sides=new HashMap<Direction,String>();
        var above=Direction.UP.move(pos);
        boolean up=!conductor(read(above),above);
        boolean ns=true,ew=true;
        for(var d:HORIZONTAL){
            String connection=wireSide(pos,d,up);sides.put(d,connection);
            if(!connection.equals("none")){if(d==Direction.NORTH||d==Direction.SOUTH)ns=false;else ew=false;}
        }
        boolean empty=sides.values().stream().allMatch("none"::equals);
        for(var d:HORIZONTAL){
            String value=sides.get(d);
            if(value.equals("none")&&!(dot&&empty)&&
                    ((d==Direction.NORTH||d==Direction.SOUTH)?ew:ns))value="side";
            s=with(s,side(d),value);
        }
        return s;
    }
    /** Current ordinary wire connectivity and repeater lock are required
     * before a private circuit can lend a scheduled redstone callback. */
    boolean managedWireShape(BlockPos pos,int state){return is(state,"redstone_wire")&&wireConnections(state,pos)==state;}
    boolean managedRepeaterLock(BlockPos pos,int state){var face=facing(state);return face!=null&&flag(state,"locked")==signals.repeaterLocked(pos,face);}
    private void updateWire(BlockPos pos,int s) {
        int power=wireStrength(pos);
        if(power==wirePower(s))return;
        // The native default evaluator changes only the power property,
        // publishes with flags 2, then notifies the seven centers. A
        // one-ring flags-3 set misses wires on descending/ascending steps.
        if(read(pos)==s)try{
            if(world.replace(pos,with(s,"power",Integer.toString(power)),2).isEmpty())return;
        }catch(IOException failure){throw new UncheckedIOException(failure);}
        int kind=blockKind(s);
        StockWireNotices.around(pos,(at,origin)->neighbors.around(at,kind,origin,null,null));
    }
    public SignalQueries.Kind kind(int s) {
        if (is(s,"redstone_block")) return SignalQueries.Kind.BLOCK;
        if (is(s,"redstone_wire")) return SignalQueries.Kind.WIRE;
        if (is(s,"repeater")) return SignalQueries.Kind.REPEATER;
        if (is(s,"comparator")) return SignalQueries.Kind.COMPARATOR;
        return SignalQueries.Kind.OTHER;
    }
    public boolean conductor(int s, BlockPos pos) {
        return ResidentSpawnPosition.conductor(s,ResidentSpawnPosition.lidded(s)?world.lids.progress(pos):0);
    }
    public boolean source(int s) {
        return plate(s) || button(s) || is(s,"redstone_block") || is(s,"redstone_wire") || is(s,"lever") || is(s,"repeater") || is(s,"comparator")
                || is(s,"redstone_torch") || is(s,"redstone_wall_torch") || is(s,"observer")
                || is(s,"tripwire_hook") || is(s,"target") || is(s,"daylight_detector") || sculkSensor(s) || is(s,"trapped_chest") || lightningRod(s) || is(s,"lectern") || jukeboxes!=null&&is(s,"jukebox");
    }
    public int weak(int s, BlockPos pos, Direction d, boolean wires) {
        if (plate(s)) return platePower(s);
        if (button(s)) return flag(s,"powered") ? 15 : 0;
        if (is(s,"redstone_block")) return 15;
        if (is(s,"trapped_chest"))return Math.clamp(world.containers.count(pos),0,15);
        if(jukeboxes!=null&&is(s,"jukebox"))return jukeboxes.signal(pos);
        if (is(s,"lever") || is(s,"tripwire_hook") || lightningRod(s) || is(s,"lectern")) return flag(s,"powered") ? 15 : 0;
        if (is(s,"target")||is(s,"sculk_sensor")||is(s,"daylight_detector")) return targetPower(s);
        if (is(s,"calibrated_sculk_sensor")) return facing(s)==d?0:targetPower(s);
        if (is(s,"redstone_wire")) {
            if(!wires||d==Direction.DOWN)return 0;
            if(d==Direction.UP)return wirePower(s);
            return !"none".equals(prop(wireConnections(s,pos),side(d.opposite())))?wirePower(s):0;
        }
        if (is(s,"comparator")) return facing(s)==d?comparatorOutput(pos):0;
        if (is(s,"repeater") || is(s,"observer")) return flag(s,"powered") && facing(s) == d ? 15 : 0;
        if (is(s,"redstone_torch") || is(s,"redstone_wall_torch"))
            return flag(s,"lit") && d != Direction.UP ? 15 : 0;
        return 0;
    }
    public int strong(int s, BlockPos pos, Direction d, boolean wires) {
        if (plate(s)) return d==Direction.UP?platePower(s):0;
        if (sculkSensor(s)) return d==Direction.UP?targetPower(s):0;
        if (is(s,"lectern")) return d==Direction.UP&&flag(s,"powered")?15:0;
        if (is(s,"trapped_chest"))return d==Direction.UP?weak(s,pos,d,wires):0;
        if (button(s)) return flag(s,"powered") && support(s) == d.opposite() ? 15 : 0;
        if (is(s,"repeater") || is(s,"comparator") || is(s,"observer")) return weak(s,pos,d,wires);
        if (lightningRod(s)||is(s,"tripwire_hook")) return flag(s,"powered") && facing(s)==d ? 15 : 0;
        if (is(s,"lever")) return flag(s,"powered") && support(s) == d.opposite() ? 15 : 0;
        if ((is(s,"redstone_torch") || is(s,"redstone_wall_torch")) && d == Direction.DOWN && flag(s,"lit")) return 15;
        return is(s,"redstone_wire") && wires ? weak(s,pos,d,true) : 0;
    }
    public int wirePower(int s) {
        if (!is(s,"redstone_wire")) return 0;
        return Integer.parseInt(Objects.requireNonNullElse(prop(s,"power"),"0"));
    }
}
