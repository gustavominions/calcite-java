package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ScheduledBlockTicks.Tick;
import calcite.world.ChunkPos;
import calcite.world.ChunkPacket;
import calcite.world.FreshStockLighting;
import calcite.world.LiveChunkEditor;
import calcite.world.VanillaWorldRegistries;
import calcite.world.SavedChunkFeed.LoadedChunk;
import calcite.world.SavedChunkTicks;
import calcite.world.ChunkPacket;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Owner-thread block changes shared by Play sessions and scheduled work in one dimension. */
public final class LivePlayWorld {
    public record PistonPlan(BlockPos base,boolean extending,List<BlockPos> moved,List<BlockPos> destroyed,List<BlockPos> affected) {
        public PistonPlan {
            moved=List.copyOf(moved);destroyed=List.copyOf(destroyed);affected=List.copyOf(affected);
        }
    }
    public record PistonReceipt(BlockPos base,boolean extending,List<BlockPos> moved,List<BlockPos> destinations,
                                List<Integer> states,List<BlockPos> destroyed) {
        public PistonReceipt{
            moved=List.copyOf(moved);destinations=List.copyOf(destinations);
            states=List.copyOf(states);destroyed=List.copyOf(destroyed);
            if(moved.size()!=destinations.size()||moved.size()!=states.size())
                throw new IllegalArgumentException("piston receipt rows");
        }
    }
    private Consumer<PistonReceipt> pistonObserver;
    public Runnable onPistonCommitted(Consumer<PistonReceipt> observer){
        check();Objects.requireNonNull(observer);
        if(pistonObserver!=null)throw new IllegalStateException("piston observer already bound");
        pistonObserver=observer;
        return ()->{check();if(pistonObserver==observer)pistonObserver=null;};
    }
    boolean observesPistons(){check();return pistonObserver!=null;}
    void pistonCommitted(PistonReceipt receipt){check();if(pistonObserver!=null)pistonObserver.accept(receipt);}
    private java.util.function.Predicate<PistonPlan> pistonListener;
    public Runnable onPistonMove(java.util.function.Predicate<PistonPlan> listener){
        check();Objects.requireNonNull(listener);
        if(pistonListener!=null)throw new IllegalStateException("piston listener already bound");
        pistonListener=listener;
        return ()->{check();if(pistonListener==listener)pistonListener=null;};
    }
    boolean listensForPistons(){check();return pistonListener!=null;}
    boolean cancelPiston(PistonPlan plan){check();return pistonListener!=null&&pistonListener.test(plan);}
    private final Thread owner = Thread.currentThread();
    private final TicketedStockLevel level;
    final LiveShulkerLids lids;
    final LiveContainerOpeners containers;
    private final boolean sky;
    private final Consumer<LiveChunkEditor.Edit> changed;
    private final LinkedHashMap<ChunkPos, FreshStockLighting.Full> pending = new LinkedHashMap<>();
    private record PowerFeedback(Runnable before, Runnable after) {}
    private record Publication(LiveChunkEditor.Edit edit, int flags, int previousState, PowerFeedback feedback,List<BlockPos> spongeWaterTicks) {}
    private Publication activePublication;
    private final ArrayDeque<Publication> publications = new ArrayDeque<>();
    private int updateFlags = 3;
    private int previousState;
    private long order;
    private TicketedStockSimulation simulation;
    private Supplier<TicketedStockSimulation> simulationSource;
    private String dimension = "minecraft:overworld";
    private LiveSnifferEggs snifferEggs;
    void snifferEggs(LiveSnifferEggs owner){check();snifferEggs=Objects.requireNonNull(owner);}
    private LiveWaterBlocks wetSpongePlacement;
    void wetSpongePlacement(LiveWaterBlocks owner){check();wetSpongePlacement=Objects.requireNonNull(owner);}
    private java.util.function.IntSupplier targetPlacementKind;
    void targetPlacementKind(java.util.function.IntSupplier kind){check();targetPlacementKind=Objects.requireNonNull(kind);}
    private java.util.function.IntSupplier observerPlacementKind;
    private java.util.function.ObjIntConsumer<BlockPos> observerPlacementFront;
    void observerPlacement(java.util.function.IntSupplier kind,java.util.function.ObjIntConsumer<BlockPos> front){
        check();observerPlacementKind=Objects.requireNonNull(kind);observerPlacementFront=Objects.requireNonNull(front);
    }
    private java.util.function.ObjIntConsumer<BlockPos> switchRemoval;
    void switchRemoval(java.util.function.ObjIntConsumer<BlockPos> output){check();switchRemoval=Objects.requireNonNull(output);}
    private java.util.function.ObjIntConsumer<BlockPos> diodeRemoval;
    void diodeRemoval(java.util.function.ObjIntConsumer<BlockPos> output){check();diodeRemoval=Objects.requireNonNull(output);}
    private static final class ObserverStates {
        private static final calcite.world.VanillaWorldRegistries R=calcite.world.VanillaWorldRegistries.v26_4_1();
        private static final int KIND=R.blockTypeId("minecraft:observer");
        private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
        private static final int[] ON=new int[6],OFF=new int[6];
        static{
            int i=0;
            for(var direction:calcite.game.FlowingFluid.Direction.values()){
                ON[i]=state(direction,true);OFF[i]=state(direction,false);i++;
            }
        }
        private static int state(calcite.game.FlowingFluid.Direction direction,boolean powered){
            return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:observer"),
                    "properties",new CompoundTag(Map.of("facing",new StringTag(direction.name().toLowerCase(java.util.Locale.ROOT)),
                            "powered",new StringTag(Boolean.toString(powered)))))));
        }
        static boolean isObserver(int state){return R.blockType(state)==KIND;}
        static int off(int state){
            if(isObserver(state))for(int i=0;i<ON.length;i++)if(ON[i]==state)return OFF[i];
            return state;
        }
    }
    private static final class TargetStates {
        private static final calcite.world.VanillaWorldRegistries R=calcite.world.VanillaWorldRegistries.v26_4_1();
        private static final int OFF=R.blockStates().decode(new StringTag("minecraft:target"));
        private static final java.util.BitSet ALL=states();
        // Pinned removal_classes: all classes other than BlockBehaviour (37).
        // Its old-block hooks happen before TargetBlock.onPlace in native.
        private static final int[] NON_PLAIN_REMOVAL={
            114,136,137,150,222,223,224,225,226,227,228,229,230,231,232,233,234,235,
            243,245,246,253,267,306,307,309,310,311,312,313,314,315,316,317,318,319,
            322,323,324,336,352,440,456,457,499,500,501,502,503,504,505,506,507,508,
            509,527,528,529,530,534,539,540,744,745,746,747,748,749,750,751,752,753,
            754,755,756,757,758,759,760,761,939,940,941,945,987,988,997,998,1038,1039,
            1141,1142,1222,1223,1224,1225,1226,1227,1228,1229,1230,1231,1232,1233,1234,1235,1236,1237,
            1238,1239,1240,1241,1242,1243,1244,1245,1298,1299
        };
        static boolean plainRemoval(int before){
            return !LiveChunkEditor.hasBlockEntity(before)&&
                    java.util.Arrays.binarySearch(NON_PLAIN_REMOVAL,R.blockType(before))<0;
        }
        private static java.util.BitSet states(){
            var bits=new java.util.BitSet(R.blockStates().size());
            for(int power=0;power<=15;power++){
                int state=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:target"),
                        "properties",new CompoundTag(Map.of("power",new StringTag(Integer.toString(power)))))));
                bits.set(state);
            }
            return bits;
        }
    }

    public LivePlayWorld(TicketedStockLevel level, boolean sky, Consumer<LiveChunkEditor.Edit> changed) {
        this.level = Objects.requireNonNull(level);
        this.sky = sky;
        lids=new LiveShulkerLids(level);
        containers=new LiveContainerOpeners(level,this);
        this.changed = Objects.requireNonNull(changed);
    }
    public LivePlayWorld(TicketedStockWorld dimension, boolean sky, Consumer<LiveChunkEditor.Edit> changed) {
        this(dimension.level(), sky, changed);
        this.dimension = dimension.dimension();
        simulationSource = dimension::simulation;
    }
    String dimension() { return dimension; }
    boolean hasSky() { return sky; }
    boolean ownedBy(TicketedStockLevel source){check();return level==source;}
    boolean loadedColumn(int x,int z) { check(); return level.loadedColumn(x,z); }
    boolean fluidSections(int x,int z,int minY,int maxY) { check(); return level.fluidSections(x,z,minY,maxY); }
    int light(BlockPos pos, boolean sky) { check(); return level.light(pos, sky); }
    boolean hasBlockTick(int kind, BlockPos pos) { check(); return simulation().hasBlockTick(kind, pos); }
    java.util.Optional<List<Tick>> cloneBlockTickCut(BlockPos min,BlockPos max,int dx,int dy,int dz)throws IOException{
        check();return simulation().cloneBlockTickCut(min,max,dx,dy,dz);
    }
    void cloneBlockTicks(List<Tick> ticks,int dx,int dy,int dz)throws IOException{
        check();simulation().cloneBlockTicks(ticks,dx,dy,dz);
    }
    /** A resolved idle stock container, checked against its unique physical
     * row, can participate in the native temporary barrier transition. */
    boolean cloneContainerOwned(BlockPos pos,int state,CompoundTag row){
        check();return row!=null&&containers.cloneIdle(pos)&&uniqueBlockEntity(pos,row)&&
                LiveChunkEditor.cloneContainerItems(state,position(pos),row).isPresent();
    }
    boolean cloneStockReplace(BlockPos pos,int expected,int state,CompoundTag expectedEntity,int flags)throws IOException{
        return commandStockReplace(pos,expected,state,expectedEntity,flags,false);
    }
    boolean directStockReplace(BlockPos pos,int expected,int state,CompoundTag expectedEntity,boolean strict)throws IOException{
        return commandStockReplace(pos,expected,state,expectedEntity,strict?834:258,true);
    }
    private java.util.function.Consumer<LiveItemEntities.PassiveFarmShape> passiveFarmShapes;
    void bindPassiveFarmShapes(java.util.function.Consumer<LiveItemEntities.PassiveFarmShape> sink){
        check();
        if(passiveFarmShapes!=null)throw new IllegalStateException("passive navigation already bound");
        passiveFarmShapes=Objects.requireNonNull(sink);
    }
    private static final class NeutralShape {
        private static final calcite.world.ChunkSectionNbt.Registry STATES=VanillaWorldRegistries.v26_4_1().blockStates();
        private static final int STONE=STATES.decode(new StringTag("minecraft:stone"));
        private static final int DIRT=STATES.decode(new StringTag("minecraft:dirt"));
        private static final int GRASS=STATES.decode(new StringTag("minecraft:grass_block"));
        static boolean cube(int state){return state==STONE||state==DIRT||state==GRASS;}
        static boolean change(int old,int now){return old==0&&cube(now)||now==0&&cube(old);}
    }
    private boolean commandStockReplace(BlockPos pos,int expected,int state,CompoundTag expectedEntity,int flags,boolean direct)throws IOException{
        check();flush();
        boolean fromContainer=expectedEntity!=null&&cloneContainerOwned(pos,expected,expectedEntity);
        boolean toContainer=LiveChunkEditor.cloneContainerState(state);
        if((!StockWorldCommands.cloneInert(expected)&&!fromContainer)||(!StockWorldCommands.cloneInert(state)&&!toContainer)||
                (direct?flags!=258&&flags!=834:flags!=2&&flags!=3&&flags!=834)||
                !direct&&fromContainer&&(flags!=834||!VanillaWorldRegistries.v26_4_1().commandText(state).equals("minecraft:barrier[waterlogged=false]"))||
                !fromContainer&&blockEntity(pos).isPresent()||
                !direct&&toContainer&&!VanillaWorldRegistries.v26_4_1().commandText(expected).equals("minecraft:barrier[waterlogged=false]"))
            throw new IOException("clone stock owner lost preflight");
        var held=level.editable(new ChunkPos(pos.x()>>4,pos.z()>>4));
        if(held.isEmpty()||this.state(pos).orElse(-1)!=expected||!fromContainer&&
                !LiveChunkEditor.canReplace(held.orElseThrow(),position(pos),state))throw new IOException("clone lost held before-image");
        if(expected==state)return false;
        // This is the actual existing strict direct command owner.
        // Before and after the one committed neutral shape we can see
        // the real synchronous sent-block cut; no other editor is
        // inferred to have that order.
        LiveItemEntities.PassiveFarmShape pathEdit=null;
        if(direct&&flags==834&&passiveFarmShapes!=null&&expectedEntity==null
                &&NeutralShape.change(expected,state)&&!level.hasRegisteredPlayers()){
            var col=new ChunkPos(pos.x()>>4,pos.z()>>4);
            var body=held.orElseThrow().world();long residency=level.fullResidencyOrder(col);
            if(residency!=0)pathEdit=new LiveItemEntities.PassiveFarmShape(pos,body,residency,
                    body.blockVersion(),body.stockFarmPathVersion(),level.itemSourceGameTime());
        }
        var lighting=level.lighting();
        var edit=(fromContainer?lighting.replaceCommandContainer(position(pos),state,expectedEntity):lighting.replace(position(pos),state))
                .orElseThrow(()->new IOException("clone stock edit unavailable"));
        finishReplacement(edit,expected,flags);
        if(pathEdit!=null&&stablePassiveSupport()&&level.itemSourceGameTime()==pathEdit.time()
                &&this.state(pos).orElse(-1)==state&&pathEdit.body().blockVersion()==pathEdit.beforeBlock()+1)
            passiveFarmShapes.accept(pathEdit);
        return true;
    }
    /** Native loads copied container input after all final states. The target
     * is the empty row from the real counted container lifecycle, not a new
     * generic block-entity insertion API. Only checked canonical Items load. */
    void cloneLoadContainer(BlockPos target,int state,BlockPos source,CompoundTag copied)throws IOException{
        check();flush();
        var items=LiveChunkEditor.cloneContainerItems(state,position(source),copied).orElseThrow(()->new IOException("clone copied row lost preflight"));
        var row=blockEntity(target).orElseThrow(()->new IOException("clone target container missing"));
        if(this.state(target).orElse(-1)!=state||!cloneContainerOwned(target,state,row)||
                !LiveChunkEditor.cloneContainerItems(state,position(target),row).orElseThrow().elements().isEmpty())
            throw new IOException("clone target is not a fresh empty container");
        blockEntityField(target,"Items",items);
    }
    boolean cloneSourceTicksAbsent(BlockPos min,BlockPos max)throws IOException {check();return simulation().cloneSourceTicksAbsent(min,max);}
    boolean willBlockTickThisTick(int kind,BlockPos pos){check();return simulation().willBlockTickThisTick(kind,pos);}
    /** Bind once after the dimension's simulation has been constructed. */
    public void bind(TicketedStockSimulation simulation) {
        check();
        if (this.simulation != null) throw new IllegalStateException("simulation already bound");
        this.simulation = Objects.requireNonNull(simulation);
    }
    private TicketedStockSimulation simulation() {
        return simulation != null ? simulation : Objects.requireNonNull(simulationSource, "simulation is not bound").get();
    }
    long gameTime() { check(); return simulation().gameTime(); }
    public OptionalInt state(BlockPos pos) { check(); return level.block(pos); }
    StockDryMapRaster.Banner stockMapBannerAt(BlockPos at,int expectedState){
        check();return level.stockMapBannerAt(at,expectedState);
    }
    /** Read the saved block entity from the currently held column. */
    public Optional<CompoundTag> blockEntity(BlockPos pos) {
        check();
        var full = level.full(new ChunkPos(pos.x() >> 4, pos.z() >> 4));
        if (full.isEmpty() || full.get().document() == null) return Optional.empty();
        return full.get().document().stockBlockEntityAt(pos);
    }
    /** Check exact unique identity at the physically held coordinate. */
    boolean uniqueBlockEntity(BlockPos pos,CompoundTag expected){
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        var full=level.full(at);
        return full.isPresent()&&full.get().document()!=null&&full.get().document().stockUniqueBlockEntity(pos,expected);
    }
    /** One checked ordinary stock campfire completion and optional same-column source-less receiver. */
    boolean completeSavedCampfire(BlockPos pos,int state,CompoundTag expected,int slot,LiveSavedVibrations.Candidate candidate)throws IOException{
        check();flush();
        if(slot<0||LiveStockStations.ordinaryCompletedSlot(expected)!=slot||!LiveStockStations.litStockCampfire(state)||
                level.block(pos).orElse(-1)!=state||!uniqueBlockEntity(pos,expected))return false;
        var fields=new LinkedHashMap<>(expected.children());
        int[] times=((IntArrayTag)fields.get("CookingTimes")).value();times[slot]++;
        fields.put("Items",new ListTag(0,List.of()));fields.put("CookingTimes",new IntArrayTag(times));
        return writeCampfireTurn(pos,expected,new CompoundTag(fields),candidate);
    }
    /** The complete canonical four-slot ordinary cooking turn. No other block
     * entity, admission, or spill source may use this checked receipt. */
    boolean completeNativeCampfire(BlockPos pos,int state,CompoundTag expected,CompoundTag updated,
                                   LiveSavedVibrations.Candidate candidate)throws IOException{
        check();flush();
        if(!LiveStockStations.litStockCampfire(state)||!LiveStockStations.ordinaryNativeCampfireRow(expected)||
                !LiveStockStations.ordinaryNativeCampfireRow(updated)||level.block(pos).orElse(-1)!=state||
                !uniqueBlockEntity(pos,expected))return false;
        if(!expected.children().keySet().equals(updated.children().keySet())||!expected.children().entrySet().stream().allMatch(e->e.getKey().equals("Items")||e.getKey().equals("CookingTimes")||
                e.getValue().equals(updated.children().get(e.getKey()))))return false;
        var oldItems=((ListTag)expected.children().get("Items")).elements();var nextItems=new ArrayList<Tag>();
        int[] times=((IntArrayTag)expected.children().get("CookingTimes")).value();
        int[] totals=((IntArrayTag)expected.children().get("CookingTotalTimes")).value();
        for(var raw:oldItems){
            var item=(CompoundTag)raw;int slot=((ByteTag)item.children().get("Slot")).value();
            if(++times[slot]<totals[slot])nextItems.add(item);
        }
        if(nextItems.size()==oldItems.size()||!updated.children().get("Items").equals(new ListTag(nextItems.isEmpty()?0:10,nextItems))||
                !updated.children().get("CookingTimes").equals(new IntArrayTag(times)))return false;
        return writeCampfireTurn(pos,expected,updated,candidate);
    }
    private boolean writeCampfireTurn(BlockPos pos,CompoundTag expected,CompoundTag updated,
                                      LiveSavedVibrations.Candidate candidate)throws IOException{
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        if(candidate!=null&&(!candidate.target().chunk().equals(pos.chunk())||candidate.target().equals(pos)||
                !uniqueBlockEntity(candidate.target(),candidate.expected())))return false;
        var full=level.full(at).orElseThrow();var doc=full.document();var root=new LinkedHashMap<>(doc.tag().children());
        var list=(ListTag)root.get("block_entities");var entries=new ArrayList<Tag>(list.elements());
        int index=entries.indexOf(expected);entries.set(index,updated);
        var packet=full.packet();var projected=new ArrayList<>(packet.blockEntities());
        projected.removeIf(e->e.x()==(pos.x()&15)&&e.y()==pos.y()&&e.z()==(pos.z()&15));
        FreshStockLighting.project(at,updated).ifPresent(projected::add);
        if(candidate!=null){
            int receiverIndex=entries.indexOf(candidate.expected());
            var receiverFields=new LinkedHashMap<>(candidate.expected().children());receiverFields.put("listener",candidate.listener());
            var receiver=new CompoundTag(receiverFields);entries.set(receiverIndex,receiver);
            var target=candidate.target();
            projected.removeIf(e->e.x()==(target.x()&15)&&e.y()==target.y()&&e.z()==(target.z()&15));
            FreshStockLighting.project(at,receiver).ifPresent(projected::add);
        }
        root.put("block_entities",new ListTag(10,entries));
        var done=new ChunkPacket(at,packet.heightmaps(),packet.sections(),projected,packet.light());
        level.save(at,new FreshStockLighting.Full(done,full.ticks(),doc.withTag(new CompoundTag(root))));
        return true;
    }
    /** The quiet ordinary player-open source, not a generic loot or BE
     * mutation. Check the current holder and consume the exact pending
     * record in its existing durable column writer before the menu. */
    boolean fillStockPendingChest(BlockPos pos,int expectedState,StockBlockLoot loot,LiveBlockUpdates blocks,LiveItemEntities items)throws IOException{
        check();if(!stablePassiveSupport()||level.block(pos).orElse(-1)!=expectedState)return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);var held=level.editable(at).orElse(null);
        var full=level.full(at).orElse(null);
        if(held==null||full==null||full.document()==null||!stablePassiveSupport())return false;
        var source=blockEntity(pos).orElse(null);
        if(source==null||!uniqueBlockEntity(pos,source))return false;
        if(source.children().get("LootTableSeed")==null||new LongTag(0).equals(source.children().get("LootTableSeed")))
            if(!level.stockPendingChestSequenceReady())return false;
        var worldAt=position(pos);
        var stored=new calcite.world.SavedChunkFeed.StoredColumn(held.world(),held.sky(),held.block(),full.document());
        var prepared=StockPendingChestPreparation.prepareLive(loot,stored,worldAt).orElse(null);
        if(prepared==null||prepared.before()!=full.document()||level.full(at).orElse(null)!=full||
                !stablePassiveSupport()||level.block(pos).orElse(-1)!=expectedState||!uniqueBlockEntity(pos,source))return false;
        // Chest contents and the removed seed/table are not an update tag.
        // Keep the existing packet row and its native position in the map.
        var updated=prepared.after().stockBlockEntityAt(pos).orElse(null);
        var prior=FreshStockLighting.project(at,source).orElse(null);
        if(updated==null||prior==null||prior.data()!=null||!prior.equals(FreshStockLighting.project(at,updated).orElse(null))||
                full.packet().blockEntities().stream().filter(e->e.x()==(pos.x()&15)&&e.y()==pos.y()&&e.z()==(pos.z()&15)).count()!=1||
                !full.packet().blockEntities().contains(prior))return false;
        var plan=blocks.stockChestLootNotices(pos,prepared,items);
        if(plan==null||level.full(at).orElse(null)!=full||!stablePassiveSupport())return false;
        var notices=plan.attempts();
        if(plan.receivers().stream().anyMatch(q->!q.equals(pos.chunk()))){
            if(simulation==null&&simulationSource==null||!level.stockPendingChestColumnsReady(prepared.sequence()!=null))return false;
            long now=simulation().gameTime();
            var selected=new java.util.LinkedHashSet<BlockPos.ChunkPos>();selected.add(pos.chunk());selected.addAll(plan.receivers());
            var updatedColumns=new LinkedHashMap<ChunkPos,FreshStockLighting.Full>();
            var rows=new java.util.ArrayList<StockPendingChestSequenceCut.Column>();
            for(var q:selected){
                var column=new ChunkPos(q.x(),q.z());
                var original=column.equals(at)?full:level.full(column).orElse(null);
                if(original==null||original.document()==null||level.editable(column).isEmpty())return false;
                var queues=simulation().stockChestLootQueueAfter(q,now,order,
                        notices.stream().filter(t->t.receiver().chunk().equals(q)).toList());
                if(queues==null)return false;
                var document=column.equals(at)?prepared.after():original.document();
                var fields=new LinkedHashMap<>(document.tag().children());
                fields.putAll(SavedChunkTicks.stockOwner().pack(now,queues).children());
                var next=document.withTag(new CompoundTag(fields));
                rows.add(new StockPendingChestSequenceCut.Column(original.document(),next));
                updatedColumns.put(column,new FreshStockLighting.Full(original.packet(),queues,next));
            }
            if(!stablePassiveSupport())return false;
            var cut=new StockPendingChestSequenceCut(pos,prepared,rows);
            if(!level.saveStockPendingChestColumns(updatedColumns,now,cut))return false;
            for(var tick:notices)scheduleBlock(tick.kind(),tick.receiver(),2,tick.priority());
        }else if(prepared.sequence()!=null){
            if(simulation==null&&simulationSource==null||!prepared.sequence().current())return false;
            long now=simulation().gameTime();
            var queues=simulation().stockChestLootQueueAfter(pos.chunk(),now,order,notices);
            if(queues==null)return false;
            var fields=new LinkedHashMap<>(prepared.after().tag().children());
            fields.putAll(SavedChunkTicks.stockOwner().pack(now,queues).children());
            var next=prepared.after().withTag(new CompoundTag(fields));
            var cut=new StockPendingChestSequenceCut(pos,prepared,next);
            if(!level.saveStockPendingChestSequence(at,new FreshStockLighting.Full(full.packet(),queues,next),now,cut))return false;
            for(var tick:notices)scheduleBlock(tick.kind(),tick.receiver(),2,tick.priority());
        }else if(notices.isEmpty())level.save(at,new FreshStockLighting.Full(full.packet(),full.ticks(),prepared.after()));
        else{
            long now=simulation().gameTime();
            var queues=simulation().stockChestLootQueueAfter(pos.chunk(),now,order,notices);
            if(queues==null)return false;
            var fields=new LinkedHashMap<>(prepared.after().tag().children());
            fields.putAll(SavedChunkTicks.stockOwner().pack(now,queues).children());
            // The same held physical column owns both the consumed chest
            // and accepted receiver ticks. A cold reopen cannot lose work
            // in the interval between its row receipt and menu exposure.
            level.saveAt(at,new FreshStockLighting.Full(full.packet(),queues,prepared.after().withTag(new CompoundTag(fields))),now);
            // Preserve native sub-tick advancement even for duplicate attempts.
            for(var tick:notices)scheduleBlock(tick.kind(),tick.receiver(),2,tick.priority());
        }
        return true;
    }
    boolean stockChestComparatorQueueReady(BlockPos receiver){
        check();return (simulation!=null||simulationSource!=null)&&simulation().adoptedQueueReady(receiver.chunk());
    }
    /** Update an existing block entity without changing its position or block state. */
    public boolean blockEntityField(BlockPos pos, String field, Tag value) throws IOException {
        return blockEntityFields(pos,Map.of(field,value));
    }
    /** Persist a group of block-entity fields in one column write. */
    public boolean blockEntityFields(BlockPos pos, Map<String,Tag> changes) throws IOException {
        return blockEntityFields(pos,changes,java.util.Set.of());
    }
    /** Persist field replacements and removals together. */
    public boolean blockEntityFields(BlockPos pos, Map<String,Tag> changes, java.util.Set<String> removals) throws IOException {
        check();
        if (changes.keySet().stream().anyMatch(List.of("id", "x", "y", "z")::contains)
                ||removals.stream().anyMatch(List.of("id", "x", "y", "z")::contains))
            throw new IllegalArgumentException("block entity identity");
        var at = new ChunkPos(pos.x() >> 4, pos.z() >> 4);
        var full = level.full(at);
        var entity = blockEntity(pos);
        if (full.isEmpty() || entity.isEmpty()) return false;
        var before = full.get();
        var fields = new LinkedHashMap<>(entity.get().children());
        removals.forEach(fields::remove);
        fields.putAll(changes);
        if (fields.equals(entity.get().children())) return false;
        var updated = new CompoundTag(fields);
        var root = new LinkedHashMap<>(before.document().tag().children());
        var list = (ListTag) root.get("block_entities");
        var entries = new ArrayList<Tag>(list.elements());
        entries.set(entries.indexOf(entity.get()), updated);
        root.put("block_entities", new ListTag(10, entries));
        var packet = before.packet();
        var projected = new ArrayList<>(packet.blockEntities());
        projected.removeIf(e -> e.x() == (pos.x() & 15) && e.y() == pos.y() && e.z() == (pos.z() & 15));
        FreshStockLighting.project(at, updated).ifPresent(projected::add);
        var next = new ChunkPacket(at, packet.heightmaps(), packet.sections(), projected, packet.light());
        level.save(at, new FreshStockLighting.Full(next, before.ticks(), before.document().withTag(new CompoundTag(root))));
        return true;
    }
    /** Publish a checked stock sensor activation and its arrived listener in one column image. */
    boolean editSavedSensor(BlockPos pos,CompoundTag expected,CompoundTag listener,int frequency,int before,int state)throws IOException{
        check();flush();
        Tag id=expected.children().get("id");
        if(frequency<1||frequency>15||
                !new StringTag("minecraft:sculk_sensor").equals(id)&&!new StringTag("minecraft:calibrated_sculk_sensor").equals(id))return false;
        return editSavedVibrationState(pos,expected,listener,"last_vibration_frequency",frequency,before,state,3,null,null);
    }

    /** Commit the non-summoning shrieker's state, cleared listener and warning level together. */
    boolean editSavedShrieker(BlockPos pos,CompoundTag expected,CompoundTag listener,int before,int state,
                              Runnable particles,Runnable after)throws IOException{
        check();flush();
        if(!new StringTag("minecraft:sculk_shrieker").equals(expected.children().get("id")))return false;
        return editSavedVibrationState(pos,expected,listener,"warning_level",0,before,state,2,new PowerFeedback(particles,after),null);
    }

    /** One physically checked sensor and the same-column tendrils receiver. */
    boolean editSavedSensorTendrils(BlockPos pos,CompoundTag expected,CompoundTag listener,int before,int active,
            LiveSavedVibrations.Candidate receiver,Runnable particles,Runnable after)throws IOException{
        check();flush();
        if(!new StringTag("minecraft:sculk_sensor").equals(expected.children().get("id"))||
                receiver==null||receiver.target().equals(pos)||!receiver.target().chunk().equals(pos.chunk())||
                !new StringTag("minecraft:sculk_shrieker").equals(receiver.expected().children().get("id"))||
                blockEntity(receiver.target()).filter(receiver.expected()::equals).isEmpty())return false;
        return editSavedVibrationState(pos,expected,listener,"last_vibration_frequency",2,before,active,3,
                new PowerFeedback(particles,after),receiver);
    }
    private boolean editSavedVibrationState(BlockPos pos,CompoundTag expected,CompoundTag listener,String field,
            int value,int before,int state,int flags,PowerFeedback feedback,LiveSavedVibrations.Candidate receiver)throws IOException{
        var center=new ChunkPos(pos.x()>>4,pos.z()>>4);
        var loaded=level.editable(center);
        var current=level.block(pos);
        if(loaded.isEmpty()||current.isEmpty()||current.getAsInt()!=before||!blockEntity(pos).filter(expected::equals).isPresent()
                ||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        var changes=new ArrayList<LiveChunkEditor.Change>();
        boolean combined=false;
        for(var change:edit.orElseThrow().changes()){
            if(!change.position().equals(center)){changes.add(change);continue;}
            var root=new LinkedHashMap<>(change.document().tag().children());
            var rows=new ArrayList<Tag>(((ListTag)root.get("block_entities")).elements());
            int index=rows.indexOf(expected);
            if(index<0)throw new IOException("held vibration row vanished during activation");
            var fields=new LinkedHashMap<>(expected.children());
            fields.put("listener",listener);fields.put(field,new IntTag(value));
            var updated=new CompoundTag(fields);
            rows.set(index,updated);root.put("block_entities",new ListTag(10,rows));
            var packet=change.packet();var projected=new ArrayList<>(packet.blockEntities());
            projected.removeIf(e->e.x()==(pos.x()&15)&&e.y()==pos.y()&&e.z()==(pos.z()&15));
            FreshStockLighting.project(center,updated).ifPresent(projected::add);
            changes.add(new LiveChunkEditor.Change(center,new ChunkPacket(center,packet.heightmaps(),packet.sections(),projected,packet.light()),
                    change.document().withTag(new CompoundTag(root))));
            combined=true;
        }
        if(!combined)throw new IOException("saved vibration activation omitted its column");
        var source=edit.orElseThrow();
        var combinedEdit=new LiveChunkEditor.Edit(source.block(),changes,source.lights());
        if(receiver!=null)combinedEdit=withVibrationCandidate(combinedEdit,center,receiver);
        queueReplacement(combinedEdit,before,flags,feedback);
        flush();
        return true;
    }

    /**
     * A single isolated dry sculk-regrow/discharge edit and its catalyst cursor receipt.
     * Both are projected into the same column document before normal commit
     * and publication, leaving no split vein/charge save.
     */
    boolean editCatalystVein(BlockPos origin,CompoundTag expected,ListTag cursors,BlockPos vein,int before,int state)throws IOException{
        check();
        if(!LiveCatalystCursors.validVeinEdit(before,state))throw new IllegalArgumentException("not isolated sculk vein transition");
        if(!origin.chunk().equals(vein.chunk())||!new StringTag("minecraft:sculk_catalyst").equals(expected.children().get("id")))return false;
        flush();
        var at=new ChunkPos(origin.x()>>4,origin.z()>>4);
        var loaded=level.editable(at);var current=level.block(vein);
        if(loaded.isEmpty()||current.isEmpty()||current.getAsInt()!=before||blockEntity(vein).isPresent()||
                !blockEntity(origin).filter(expected::equals).isPresent()||
                !LiveChunkEditor.canReplace(loaded.get(),position(vein),state))return false;
        var edit=level.lighting().replace(position(vein),state);
        if(edit.isEmpty())return false;
        var changes=catalystReceipt(at,origin,expected,cursors,edit.get().changes());
        var combinedEdit=new LiveChunkEditor.Edit(edit.get().block(),changes,edit.get().lights());
        finishReplacement(combinedEdit,current.getAsInt(),3);
        return true;
    }
    /** Preflight the one local saved partial vein and its complete authored
     * face sequence. No general multi-edit operation or source growth. */
    boolean canEditCatalystPartialVein(BlockPos origin,CompoundTag expected,BlockPos vein,
                                      LiveCatalystCursors.PartialSpread plan)throws IOException{
        check();
        if(level.hasRegisteredPlayers()||!stablePassiveSupport()||!origin.chunk().equals(vein.chunk())||
                !LiveCatalystCursors.validPartialOwner(expected,vein)||
                plan==null||!plan.equals(LiveCatalystCursors.partialSpread(plan.before()))||
                !LiveCatalystCursors.partialEnclosure(this,vein)||!uniqueBlockEntity(origin,expected))return false;
        var at=new ChunkPos(origin.x()>>4,origin.z()>>4);var loaded=level.editable(at);
        if(loaded.isEmpty()||!level.blocksTicking(at)||level.block(vein).orElse(-1)!=plan.before())return false;
        for(int state:plan.writes())if(!LiveChunkEditor.canReplace(loaded.get(),position(vein),state))return false;
        return true;
    }
    /** Native spread_all emits each same-position face with flags 2. Commit
     * the entire sequence's final palette/light and cursor once, then publish
     * those ordered native writes to the already-proved inert neighbors. */
    boolean editCatalystPartialVein(BlockPos origin,CompoundTag expected,ListTag cursors,BlockPos vein,
                                    LiveCatalystCursors.PartialSpread plan)throws IOException{
        check();if(plan==null||!LiveCatalystCursors.validPartialResult(expected,vein,cursors,plan))return false;
        flush();if(!canEditCatalystPartialVein(origin,expected,vein,plan))return false;
        var at=new ChunkPos(origin.x()>>4,origin.z()>>4);var lighting=level.lighting();int before=plan.before();
        for(int state:plan.writes()){
            if(lighting.editBlock(position(vein),state)!=before)throw new IllegalStateException("held partial vein changed after preflight");
            before=state;
        }
        var step=lighting.finishStep();var changes=catalystReceipt(at,origin,expected,cursors,step.changes());
        before=plan.before();boolean first=true;
        for(int state:plan.writes()){
            queueReplacement(new LiveChunkEditor.Edit(new calcite.wire.PlayBlockActionPackets.Update(vein.pack(),state),
                    first?changes:List.of(),first?step.lights():List.of()),before,2);
            before=state;first=false;
        }
        flush();return true;
    }
    private List<LiveChunkEditor.Change> catalystReceipt(ChunkPos at,BlockPos origin,CompoundTag expected,
                                                         ListTag cursors,List<LiveChunkEditor.Change> input){
        var changes=new ArrayList<LiveChunkEditor.Change>();
        boolean combined=false;
        for(var change:input){
            if(!change.position().equals(at)){changes.add(change);continue;}
            var root=new LinkedHashMap<>(change.document().tag().children());
            var rows=new ArrayList<Tag>(((ListTag)root.get("block_entities")).elements());
            int index=rows.indexOf(expected);
            if(index<0)throw new IllegalStateException("held catalyst vanished during isolated edit");
            var fields=new LinkedHashMap<>(expected.children());
            fields.put("cursors",cursors);var updated=new CompoundTag(fields);
            rows.set(index,updated);root.put("block_entities",new ListTag(10,rows));
            var packet=change.packet();var projected=new ArrayList<>(packet.blockEntities());
            projected.removeIf(e->e.x()==(origin.x()&15)&&e.y()==origin.y()&&e.z()==(origin.z()&15));
            FreshStockLighting.project(at,updated).ifPresent(projected::add);
            var next=new ChunkPacket(at,packet.heightmaps(),packet.sections(),projected,packet.light());
            changes.add(new LiveChunkEditor.Change(at,next,change.document().withTag(new CompoundTag(root))));
            combined=true;
        }
        if(!combined)throw new IllegalStateException("isolated edit missing held column receipt");
        return changes;
    }
    /** Read-only preflight before the substrate cursor consumes a random draw. */
    boolean canEditCatalystSubstrate(BlockPos origin,CompoundTag expected,BlockPos vein,int oldVein,int newVein,
                                     BlockPos substrate)throws IOException{
        check();
        if(!origin.chunk().equals(vein.chunk())||!origin.chunk().equals(substrate.chunk())||
                !new StringTag("minecraft:sculk_catalyst").equals(expected.children().get("id")))return false;
        var at=new ChunkPos(origin.x()>>4,origin.z()>>4);
        var loaded=level.editable(at);var old=level.block(substrate);var veinState=level.block(vein);
        return loaded.isPresent()&&old.isPresent()&&veinState.isPresent()&&veinState.getAsInt()==oldVein&&
                LiveCatalystCursors.validSubstrateEdit(vein,substrate,old.getAsInt(),oldVein,newVein)&&
                blockEntity(vein).isEmpty()&&blockEntity(substrate).isEmpty()&&
                blockEntity(origin).filter(expected::equals).isPresent()&&
                LiveChunkEditor.canReplace(loaded.get(),position(substrate),LiveCatalystCursors.substrateSculk())&&
                LiveChunkEditor.canReplace(loaded.get(),position(vein),newVein);
    }
    /** Two isolated plain edits plus the cursor row in the same physical column.
     * The caller has proved that both sets of ordinary neighboring updates
     * are inert and the substrate's original collision shape is full. */
    boolean editCatalystSubstrate(BlockPos origin,CompoundTag expected,ListTag cursors,
                                  BlockPos vein,int oldVein,int newVein,BlockPos substrate)throws IOException{
        check();flush();
        if(!canEditCatalystSubstrate(origin,expected,vein,oldVein,newVein,substrate))return false;
        var at=new ChunkPos(origin.x()>>4,origin.z()>>4);
        int old=level.block(substrate).orElseThrow(),sculk=LiveCatalystCursors.substrateSculk();
        var lighting=level.lighting();
        if(lighting.editBlock(position(substrate),sculk)!=old||
                lighting.editBlock(position(vein),newVein)!=oldVein)
            throw new IllegalStateException("isolated substrate changed after preflight");
        var step=lighting.finishStep();
        var changes=catalystReceipt(at,origin,expected,cursors,step.changes());
        // Both palettes, the cursor and final light layers are persisted
        // before either ordinary block notification sees them. Preserve the
        // source edit order. The two blocks are plain, not entity transitions.
        queueReplacement(new LiveChunkEditor.Edit(new calcite.wire.PlayBlockActionPackets.Update(substrate.pack(),sculk),
                changes,step.lights()),old,3);
        queueReplacement(new LiveChunkEditor.Edit(new calcite.wire.PlayBlockActionPackets.Update(vein.pack(),newVein),
                List.of(),List.of()),oldVein,3);
        flush();
        return true;
    }
    /** Verify a trusted plugin binding refers to this live level. */
    public boolean owns(TicketedStockLevel candidate) { check(); return level == candidate; }
    private static calcite.world.BlockPos position(BlockPos pos) {
        return new calcite.world.BlockPos(pos.x(), pos.y(), pos.z());
    }
    /** A native same-fill pour has a real held owner but no redundant
     * block publication. A changed fill follows the ordinary flags3 edit. */
    boolean replaceStockCauldron(BlockPos pos,int before,int after)throws IOException{
        check();flush();
        if(!StockCauldronUse.handles(before)||!StockCauldronUse.handles(after)||level.block(pos).orElse(-1)!=before)return false;
        var body=level.editable(new ChunkPos(pos.x()>>4,pos.z()>>4));
        if(body.isEmpty()||!LiveChunkEditor.canReplace(body.get(),position(pos),after))return false;
        return before==after||replace(pos,after,3).isPresent();
    }
    /** Apply and persist an ordinary block edit, publishing only after the affected columns save. */
    public Optional<LiveChunkEditor.Edit> replace(BlockPos pos, int state) throws IOException {
        return replace(pos, state, 3);
    }
    private LiveShelfChain shelfChain;
    void bindStockShelfChains(){shelfChain=new LiveShelfChain(this);}
    private LivePlainRail plainRails;
    void bindStockPlainRails(){plainRails=new LivePlainRail(this);}
    /** The two low bits control neighbor notifications and client publication.
     * Native UPDATE_IMMEDIATE (8) carries no extra server-side packet field. */
    public Optional<LiveChunkEditor.Edit> replace(BlockPos pos, int state, int flags) throws IOException {
        check();
        if ((flags & ~11) != 0) throw new IllegalArgumentException("unsupported block update flags");
        flush();
        var center = new ChunkPos(pos.x() >> 4, pos.z() >> 4);
        var loaded = level.editable(center);
        if (loaded.isEmpty() || !LiveChunkEditor.canReplace(loaded.orElseThrow(), position(pos), state))
            return Optional.empty();
        int before = level.block(pos).orElseThrow(() -> new IOException("edited block lost its ticket"));
        if(shelfChain!=null&&LiveShelfChain.source(before,state,flags)){
            var plan=shelfChain.held(pos,before,state,flags);
            if(plan!=null)return commitStockShelfChain(plan);
        }
        if(plainRails!=null&&LivePlainRail.source(before,state,flags)){
            var plan=plainRails.held(pos,before,state,flags);
            if(plan!=null)return commitStockPlainRail(plan);
        }
        if(wetSpongePlacement!=null){
            var nested=activePublication==null?wetSpongePlacement.reentrantSourceSponge(pos,before,state,flags):null;
            if(nested!=null){
                if(!nested.equals(wetSpongePlacement.reentrantSourceSponge(pos,before,state,flags)))return Optional.empty();
                return commitSourceSponge(pos,nested.removals(),wetSpongePlacement,nested.deferredTimers());
            }
            var plan=wetSpongePlacement.sourceSponge(pos,before,state,flags);
            if(plan!=null)return replaceSourceSponge(pos,plan,wetSpongePlacement);
        }
        boolean driedSponge=wetSpongePlacement!=null&&wetSpongePlacement.normalizeWetSponge(pos,before,state,flags);
        if(driedSponge)state=wetSpongePlacement.sponge();
        // TargetBlock.onPlace rewrites a newly placed powered target to power 0,
        // with UPDATE_CLIENTS | UPDATE_KNOWN_SHAPE, unless its release is already
        // pending. Native suppresses the superseded outer block publication.
        // Resolve this shape-preserving transition before the physical save.
        // Non-plain removed blocks preserve existing Java cleanup flags.
        if(targetPlacementKind!=null&&(simulation!=null||simulationSource!=null)&&state!=TargetStates.OFF
                &&TargetStates.ALL.get(state)&&!TargetStates.ALL.get(before)
                &&!hasBlockTick(targetPlacementKind.getAsInt(),pos)){
            state=TargetStates.OFF;
            // The ordinary Java replacement path still owns non-plain old
            // block cleanup. Keep its existing notifications for those
            // predecessors until native after-removal dispatch is complete.
            if(TargetStates.plainRemoval(before))flags=18;
        }
        // ObserverBlock.onPlace, same restricted plain-removal route as
        // TargetBlock. Native supersedes the outer powered publication, then
        // tells the actual output end of the unpowered observer.
        boolean resetObserver=false;
        if(observerPlacementKind!=null&&(simulation!=null||simulationSource!=null)){
            int off=ObserverStates.off(state);
            if(off!=state&&!ObserverStates.isObserver(before)&&TargetStates.plainRemoval(before)
                    &&!hasBlockTick(observerPlacementKind.getAsInt(),pos)){
                state=off;flags=18;resetObserver=true;
            }
        }
        var edit = level.lighting().replace(position(pos), state);
        if (edit.isEmpty()) return Optional.empty();
        if(driedSponge){
            queueReplacement(edit.orElseThrow(),before,3,new PowerFeedback(null,()->wetSpongePlacement.normalizedWetSpongeDried(pos)));
            flush();
        }else if(resetObserver){
            int off=state;
            queueReplacement(edit.orElseThrow(),before,flags,new PowerFeedback(null,()->observerPlacementFront.accept(pos,off)));
            flush();
        }else if(observerPlacementKind!=null&&(simulation!=null||simulationSource!=null)
                &&(flags&1)!=0&&(state==0||state==ObserverStates.STONE)
                &&ObserverStates.off(before)!=before&&hasBlockTick(observerPlacementKind.getAsInt(),pos)){
            // Native afterRemoval runs once the old powered observer has
            // been removed, before the outer block update. Restrict to the
            // ordinary plain air/stone destination and its existing editor.
            int off=ObserverStates.off(before);
            queueReplacement(edit.orElseThrow(),before,flags,new PowerFeedback(()->observerPlacementFront.accept(pos,off),null));
            flush();
        }else if(switchRemoval!=null&&(flags&1)!=0&&(LiveFaceSwitchSupport.poweredRemoval(before,state)||LivePressurePlateSupport.poweredRemoval(before,state))){
            int removed=before;
            queueReplacement(edit.orElseThrow(),before,flags,new PowerFeedback(()->switchRemoval.accept(pos,removed),null));
            flush();
        }else if(diodeRemoval!=null&&(flags&1)!=0&&LiveDiodeSupport.removed(before,state)){
            int removed=before;
            queueReplacement(edit.orElseThrow(),before,flags,new PowerFeedback(()->diodeRemoval.accept(pos,removed),null));
            flush();
        }else if(snifferEggs!=null&&snifferEggs.ordinaryPlacement(pos,before,state,flags)){
            int egg=state;
            queueReplacement(edit.orElseThrow(),before,flags,new PowerFeedback(()->snifferEggs.placed(pos,egg),null));
            flush();
        }else finishReplacement(edit.orElseThrow(), before, flags);
        return edit;
    }

    /** Native single-throat cold sponge BFS: one same-column physical receipt,
     * ordered source-water flags11, final wet flags2, then registered sound. */
    private Optional<LiveChunkEditor.Edit> replaceSourceSponge(BlockPos pos,List<LiveWaterBlocks.WaterRemoval> plan,LiveWaterBlocks owner)throws IOException{
        if(plan.isEmpty()||!plan.equals(owner.sourceSponge(pos,owner.air(),owner.sponge(),3)))return Optional.empty();
        return commitSourceSponge(pos,plan,owner,null);
    }
    private Optional<LiveChunkEditor.Edit> commitSourceSponge(BlockPos pos,List<LiveWaterBlocks.WaterRemoval> plan,LiveWaterBlocks owner,List<BlockPos> deferredTimers)throws IOException{
        int air=owner.air(),wet=owner.wetSponge(),source=owner.water();
        var center=new ChunkPos(pos.x()>>4,pos.z()>>4);var loaded=level.editable(center);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),wet)||level.block(pos).orElse(-1)!=air)return Optional.empty();
        for(var removal:plan){var water=removal.pos();
            if(!LiveChunkEditor.canReplace(loaded.get(),position(water),air)||level.block(water).orElse(-1)!=source)return Optional.empty();
        }
        var lighting=level.lighting();
        for(var removal:plan)if(lighting.editBlock(position(removal.pos()),air)!=source)
            throw new IllegalStateException("source sponge water changed after preflight");
        if(lighting.editBlock(position(pos),wet)!=air)throw new IllegalStateException("source sponge changed after preflight");
        var step=lighting.finishStep();boolean first=true;
        for(var removal:plan){
            var waterEdit=new LiveChunkEditor.Edit(new calcite.wire.PlayBlockActionPackets.Update(removal.pos().pack(),air),
                    first?step.changes():List.of(),first?step.lights():List.of());
            queueReplacement(waterEdit,source,11,null,removal.nativeTimerAttempts());first=false;
        }
        var wetUpdate=new calcite.wire.PlayBlockActionPackets.Update(pos.pack(),wet);
        queueReplacement(new LiveChunkEditor.Edit(wetUpdate,List.of(),List.of()),air,2,new PowerFeedback(null,()->{
            owner.normalizedSpongeAbsorbed(pos);
            if(deferredTimers!=null){
                owner.replaySpongeWaterTicks(deferredTimers);
                // Native outer BFS took its first water before reentry. Its
                // same-state wet set sends no redundant block update, but
                // sponge_absorb_with_notice still emits the second sound.
                owner.normalizedSpongeAbsorbed(pos);
            }
        }),deferredTimers);
        flush();
        return Optional.of(new LiveChunkEditor.Edit(wetUpdate,step.changes(),step.lights()));
    }
    /** Read only the currently publishing proved plain-water receipt. Its
     * native neighbor/shape scheduling is replayed by the existing block owner
     * after outward publication, instead of sampling the already final palette. */
    List<BlockPos> spongeWaterTicks(BlockPos pos,int state,int flags){
        check();var active=activePublication;
        if(active==null||active.spongeWaterTicks()==null)return null;
        if((flags!=11||state!=wetSpongePlacement.air())&&(flags!=2||state!=wetSpongePlacement.wetSponge())
                ||active.edit().block()==null||active.edit().block().packedPosition()!=pos.pack())
            throw new IllegalStateException("wrong sponge water publication");
        return active.spongeWaterTicks();
    }

    /** Source-water lit campfire: native sound/post before flags3,
     * with the private candidate and same campfire block entity held in
     * the same physical receipt and water scheduling after publication. */
    boolean replaceSourceDousedCampfire(BlockPos pos,int expected,int state,Runnable before,Runnable after,
                                        java.util.function.Supplier<LiveSavedVibrations.Candidate> prepareCandidate)throws IOException{
        check();flush();
        if(!LiveFluidWorld.validSourceCampfireDouse(expected,state)||level.block(pos).orElse(-1)!=expected)return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        var campfire=blockEntity(pos);
        if(campfire.isEmpty()||!new StringTag("minecraft:campfire").equals(campfire.orElseThrow().children().get("id"))||
                !(loaded.orElseThrow().originalDocument().tag().children().get("block_entities") instanceof ListTag rows))return false;
        int owners=0;
        for(Tag raw:rows.elements())if(raw instanceof CompoundTag row){
            var fields=row.children();
            if(new IntTag(pos.x()).equals(fields.get("x"))&&new IntTag(pos.y()).equals(fields.get("y"))&&
                    new IntTag(pos.z()).equals(fields.get("z"))&&(++owners!=1||!campfire.orElseThrow().equals(row)))return false;
        }
        if(owners!=1)return false;
        var candidate=prepareCandidate.get();
        if(candidate!=null&&(!candidate.target().chunk().equals(pos.chunk())||candidate.target().equals(pos)||
                !blockEntity(candidate.target()).filter(candidate.expected()::equals).isPresent()))
            throw new IOException("source-water campfire lost its checked vibration receiver");
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        var replacement=candidate==null?edit.orElseThrow():withVibrationCandidate(edit.orElseThrow(),at,candidate);
        queueReplacement(replacement,expected,3,new PowerFeedback(before,after));
        flush();
        return true;
    }

    /** Same-kind native campfire shape change, with the existing unique
     * cooking row retained. Its native ticker rebind clears only the transient
     * recipe hint before the normal flags-2 publication. */
    boolean replaceStockCampfireSignal(BlockPos pos,int expected,int support,int state,int flags,Runnable retireHint)throws IOException{
        check();flush();
        if((flags&~2)!=0||state==expected||LiveCampfireSignal.next(expected,calcite.game.FlowingFluid.Direction.DOWN,support)!=state
                ||level.block(pos).orElse(-1)!=expected||level.block(pos.offset(0,-1,0)).orElse(-1)!=support)return false;
        var row=blockEntity(pos);
        if(row.isEmpty()||!LiveStockStations.ordinaryNativeCampfireRow(row.get())||!uniqueBlockEntity(pos,row.get()))return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        queueReplacement(edit.orElseThrow(),expected,flags,new PowerFeedback(retireHint,null));
        flush();return true;
    }

    /** The first bite of a stock candle cake leaves plain cake, then its
     * exact loot and handover belong to the durable flags-3 publication. */
    boolean biteCandleCake(BlockPos pos,int expected,int state,Runnable after)throws IOException{
        check();flush();
        if(StockCakeBites.candleCakeNext(expected)!=state||state<0||level.block(pos).orElse(-1)!=expected)return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        queueReplacement(edit.orElseThrow(),expected,3,new PowerFeedback(null,after));
        flush();return true;
    }

    /** Ordinary cake bite, including the last dry cake's removal to air. */
    boolean bitePlainCake(BlockPos pos,int expected,int state,Runnable after)throws IOException{
        check();flush();
        if(StockCakeBites.next(expected)!=state||state<0||level.block(pos).orElse(-1)!=expected)return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        queueReplacement(edit.orElseThrow(),expected,3,new PowerFeedback(null,after));
        flush();return true;
    }

    /** Whole ordinary cake accepts one stock candle. Native sound precedes
     * the flags-3 publication, but the save must already be durable. */
    boolean placeCakeCandle(BlockPos pos,int expected,int state,Runnable sound,Runnable after)throws IOException{
        check();flush();
        if(expected!=StockCakeCandles.WHOLE||!StockCakeCandles.defaultCandleCake(state)
                ||level.block(pos).orElse(-1)!=expected)return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        queueReplacement(edit.orElseThrow(),expected,3,new PowerFeedback(sound,after));
        flush();return true;
    }

    /** In-place stock fire charge lighting: native sound precedes the
     * outward flags3 state, with inventory handover after physical commit. */
    boolean chargeLight(BlockPos pos,int expected,int state,Runnable sound,Runnable after)throws IOException{
        return lightStockBlock(pos,expected,state,3,sound,after);
    }
    boolean flintLight(BlockPos pos,int expected,int state,Runnable sound,Runnable after)throws IOException{
        return lightStockBlock(pos,expected,state,11,sound,after);
    }
    private boolean lightStockBlock(BlockPos pos,int expected,int state,int flags,Runnable sound,Runnable after)throws IOException{
        check();flush();
        if(level.block(pos).orElse(-1)!=expected||!StockChargeLight.valid(this,pos,expected,state))return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        queueReplacement(edit.orElseThrow(),expected,flags,new PowerFeedback(sound,after));
        flush();return true;
    }

    /** Preserve the actual physical statue entity and all non-pose properties. */
    boolean cycleStatuePose(BlockPos pos,int expected,int state,Runnable sound)throws IOException{
        check();flush();
        if(!StockStatuePose.valid(expected,state)||level.block(pos).orElse(-1)!=expected
                ||blockEntity(pos).filter(row->StockStatuePose.row(pos,row)).isEmpty())return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        queueReplacement(edit.orElseThrow(),expected,3,new PowerFeedback(sound,null));
        flush();return true;
    }

    /** The only cross-type transition here is a native passive, dry, adjacent
     * statue age. Retain the exact current block entity and ordinary lighting. */
    boolean stockWeatheredStatueReady(BlockPos pos,int expected,int state)throws IOException{
        check();
        if(!stablePassiveSupport()||level.block(pos).orElse(-1)!=expected||
                level.editable(new ChunkPos(pos.x()>>4,pos.z()>>4)).isEmpty())return false;
        var row=blockEntity(pos).orElse(null);
        return row!=null&&uniqueBlockEntity(pos,row)&&level.lighting().canWeatherStockStatue(position(pos),expected,state,row);
    }
    boolean replaceStockWeatheredStatue(BlockPos pos,int expected,int state)throws IOException{
        check();flush();
        if(!stockWeatheredStatueReady(pos,expected,state))return false;
        var row=blockEntity(pos).orElseThrow();
        var edit=level.lighting().weatherStockStatue(position(pos),expected,state,row);
        if(edit.isEmpty())return false;
        finishReplacement(edit.orElseThrow(),expected,3);return true;
    }

    /** Manual AbstractCandleBlock extinguish: flags 11 then the registered
     * block sound, after the actual state is committed. */
    boolean replaceManualCandle(BlockPos pos,int expected,int state,Runnable sound)throws IOException{
        check();flush();
        var registry=calcite.world.VanillaWorldRegistries.v26_4_1();
        int kind=registry.blockType(expected);
        if(!LiveBlockUpdates.stockCandleKind(kind)||registry.blockType(state)!=kind
                ||level.block(pos).orElse(-1)!=expected)return false;
        String before=registry.commandText(expected);
        if(!before.contains("lit=true")||(kind<=1060&&!before.contains("waterlogged=false"))
                ||!registry.commandText(state).equals(before.replace("lit=true","lit=false")))return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        queueReplacement(edit.orElseThrow(),expected,11,new PowerFeedback(null,sound));
        flush();return true;
    }

    /** A scheduled source-water lit stock candle's wet/unlit flags11
     * replacement; retain sound, post and water schedule after durability. */
    boolean replaceSourceDousedCandle(BlockPos pos,int expected,int state,Runnable after)throws IOException{
        check();flush();
        if(!LiveFluidWorld.validSourceCandleDouse(expected,state)||level.block(pos).orElse(-1)!=expected)return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        queueReplacement(edit.orElseThrow(),expected,11,new PowerFeedback(null,after));
        flush();
        return true;
    }

    /** Natural snow-layer melt after the checked existing empty-loot receipt;
     * native old-state destroy post occurs after the durable flags3 removal. */
    boolean replaceThermalSnow(BlockPos pos,int expected,Runnable after)throws IOException{
        check();flush();
        if(!LiveThermalMelt.validSnowMelt(expected,0)||level.block(pos).orElse(-1)!=expected)return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),0))return false;
        var edit=level.lighting().replace(position(pos),0);
        if(edit.isEmpty())return false;
        queueReplacement(edit.orElseThrow(),expected,3,new PowerFeedback(null,after));
        flush();return true;
    }
    /** Actual random stock ice melt: old-state source-less BLOCK_DESTROY before
     * replacement, native water neighbor notification only after durability. */
    boolean replaceThermalIce(BlockPos pos,int expected,int state,
                             java.util.function.Supplier<LiveSavedVibrations.Candidate> prepare,Runnable waterAfter)throws IOException{
        check();flush();
        if(!LiveThermalMelt.validIceMelt(expected,state)||level.block(pos).orElse(-1)!=expected)return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        // Native event is before melting, with the old ice geometry and state.
        var candidate=prepare.get();
        if(candidate!=null&&(!candidate.target().chunk().equals(pos.chunk())||candidate.target().equals(pos)||
                !blockEntity(candidate.target()).filter(candidate.expected()::equals).isPresent()))
            throw new IOException("thermal ice lost the checked vibration receiver");
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        var replacement=candidate==null?edit.orElseThrow():withVibrationCandidate(edit.orElseThrow(),at,candidate);
        queueReplacement(replacement,expected,3,new PowerFeedback(null,waterAfter));
        flush();return true;
    }

    /** Real ordinary farmland/path to dirt: preserve the existing top-1/16
     * lift before outward flags3 publication, then native new-state post.
     * A refused physical save cannot displace any live body. */
    boolean replaceSoilDirt(BlockPos pos,int expected,int state,Runnable lift,Runnable after)throws IOException{
        check();flush();
        if(!LiveSoilCover.validDirtConversion(expected,state)||level.block(pos).orElse(-1)!=expected)return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        queueReplacement(edit.orElseThrow(),expected,3,new PowerFeedback(lift,after));
        flush();return true;
    }
    /** Actual unpotted stock flower turn: flags3, native old-state post,
     * trail, neighbor scheduling and sound. Retain the continuation on save refusal. */
    boolean replaceTurnedEyeblossom(BlockPos pos,int expected,int state,Runnable after)throws IOException{
        check();flush();
        if(!LiveEyeblossoms.validTurn(expected,state)||level.block(pos).orElse(-1)!=expected)return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        queueReplacement(edit.orElseThrow(),expected,3,new PowerFeedback(null,after));
        flush();return true;
    }
    /** Stock dried ghast's bounded stage transition: wet-only sound, flags2, old-state post. */
    boolean replaceDriedGhastStage(BlockPos pos,int expected,int state,Runnable before,Runnable after)throws IOException{
        check();flush();
        if(!LiveDriedGhast.valid(expected,state)||LiveDriedGhast.wet(expected)!=(before!=null)||level.block(pos).orElse(-1)!=expected)return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        queueReplacement(edit.orElseThrow(),expected,2,new PowerFeedback(before,after));
        flush();return true;
    }
    /** First stock sniffer-egg crack: native crack sound and same-block onPlace
     * (boost event, source post, new timer) before the outward flags2 publication. */
    boolean replaceSnifferEggCrack(BlockPos pos,int expected,int state,Runnable before)throws IOException{
        check();flush();
        if(!LiveSnifferEggs.firstCrack(expected,state)||level.block(pos).orElse(-1)!=expected)return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        queueReplacement(edit.orElseThrow(),expected,2,new PowerFeedback(before,null));
        flush();return true;
    }
    /** Actual stock turtle egg pre-hatch crack, native sound/onPlace then flags2 and old-state post. */
    boolean replaceTurtleEggCrack(BlockPos pos,int expected,int state,Runnable before,Runnable after)throws IOException{
        check();flush();
        if(!LiveTurtleEggs.valid(expected,state)||level.block(pos).orElse(-1)!=expected)return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        queueReplacement(edit.orElseThrow(),expected,2,new PowerFeedback(before,after));
        flush();return true;
    }
    /** Actual random stock berry age increment: new-state post after flags2. */
    boolean replaceGrownBerry(BlockPos pos,int expected,int state,Runnable after)throws IOException{
        check();flush();
        if(!LiveRandomBlockTicks.validBerryGrowth(expected,state)||level.block(pos).orElse(-1)!=expected)return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        queueReplacement(edit.orElseThrow(),expected,2,new PowerFeedback(null,after));
        flush();return true;
    }

    /** Scheduled primary frosted age increment, same geometry before/after.
     * Retain candidate and native delay draw in the durable flags2 receipt. */
    boolean replaceFrostedAge(BlockPos pos,int expected,int state,
                             java.util.function.Supplier<LiveSavedVibrations.Candidate> prepare,Runnable schedule)throws IOException{
        check();flush();
        if(!LiveWaterBlocks.validFrostedAge(expected,state)||level.block(pos).orElse(-1)!=expected)return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        // Native posts after flags2 with the old ice state. This single
        // age change keeps support and occluder geometry unchanged.
        var candidate=prepare.get();
        if(candidate!=null&&(!candidate.target().chunk().equals(pos.chunk())||candidate.target().equals(pos)||
                !blockEntity(candidate.target()).filter(candidate.expected()::equals).isPresent()))
            throw new IOException("scheduled frosted age lost its checked vibration receiver");
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        var replacement=candidate==null?edit.orElseThrow():withVibrationCandidate(edit.orElseThrow(),at,candidate);
        queueReplacement(replacement,expected,2,new PowerFeedback(null,schedule));
        flush();return true;
    }

    /** Real scheduled drip cauldron: native post and level event after flags3.
     * Keep the actual feedback with the physical replacement through a retry. */
    boolean replaceDrippedCauldron(BlockPos pos,int expected,int state,Runnable after)throws IOException{
        check();flush();
        if(!LiveBlockUpdates.validDrippedCauldron(expected,state)||level.block(pos).orElse(-1)!=expected)return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        queueReplacement(edit.orElseThrow(),expected,3,new PowerFeedback(null,after));
        flush();return true;
    }

    /** Stock weather fill: changes only a real cauldron layer and retains
     * its source-less post after the durable flags3 publication, including retry. */
    boolean replacePrecipitatedCauldron(BlockPos pos,int expected,int state,Runnable after)throws IOException{
        check();flush();
        if(!LivePrecipitation.validFill(expected,state)||level.block(pos).orElse(-1)!=expected)return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        queueReplacement(edit.orElseThrow(),expected,3,new PowerFeedback(null,after));
        flush();
        return true;
    }

    /** Stock trapdoor power edges have feedback before block publication and water after it.
     * Retain both operations with the pending edit until the physical save succeeds. */
    boolean replacePoweredTrapdoor(BlockPos pos,int expected,int state,Runnable before,Runnable after,
                                    java.util.function.Supplier<LiveSavedVibrations.Candidate> prepareCandidate)throws IOException{
        check();flush();
        var registry=calcite.world.VanillaWorldRegistries.v26_4_1();
        int kind=registry.blockType(expected);
        if(LiveBlockUpdates.trapdoorMaterial(kind)==null||registry.blockType(state)!=kind
                ||level.block(pos).orElse(-1)!=expected)return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        // Native source-less trapdoor event is posted with the old block state.
        // Prepare against that still-held geometry; never emit or alter the
        // receiver before the replacement has a durable same-column receipt.
        var candidate=prepareCandidate==null?null:prepareCandidate.get();
        if(candidate!=null&&(!candidate.target().chunk().equals(pos.chunk())||candidate.target().equals(pos)||
                !blockEntity(candidate.target()).filter(candidate.expected()::equals).isPresent()))
            throw new IOException("powered trapdoor lost the checked vibration receiver");
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        var replacement=candidate==null?edit.orElseThrow():withVibrationCandidate(edit.orElseThrow(),at,candidate);
        queueReplacement(replacement,expected,2,new PowerFeedback(before,after));
        flush();
        return true;
    }

    private LiveChunkEditor.Edit withVibrationCandidate(LiveChunkEditor.Edit edit,ChunkPos center,
                                                        LiveSavedVibrations.Candidate candidate)throws IOException{
        var changes=new ArrayList<LiveChunkEditor.Change>();
        boolean merged=false;
        for(var change:edit.changes()){
            if(!change.position().equals(center)){changes.add(change);continue;}
            var root=new LinkedHashMap<>(change.document().tag().children());
            if(!(root.get("block_entities") instanceof ListTag old))throw new IOException("powered source omitted the checked receiver rows");
            var entries=new ArrayList<Tag>(old.elements());
            int index=entries.indexOf(candidate.expected());
            if(index<0||entries.lastIndexOf(candidate.expected())!=index)throw new IOException("powered source lost the unique receiver row");
            var fields=new LinkedHashMap<>(candidate.expected().children());
            fields.put("listener",candidate.listener());
            var receiver=new CompoundTag(fields);entries.set(index,receiver);
            root.put("block_entities",new ListTag(10,entries));
            var packet=change.packet();var projected=new ArrayList<>(packet.blockEntities());
            var at=candidate.target();
            projected.removeIf(e->e.x()==(at.x()&15)&&e.y()==at.y()&&e.z()==(at.z()&15));
            FreshStockLighting.project(center,receiver).ifPresent(projected::add);
            var updated=new ChunkPacket(center,packet.heightmaps(),packet.sections(),projected,packet.light());
            changes.add(new LiveChunkEditor.Change(center,updated,change.document().withTag(new CompoundTag(root))));
            merged=true;
        }
        if(!merged)throw new IOException("powered source omitted its receiver column");
        return new LiveChunkEditor.Edit(edit.block(),changes,edit.lights());
    }

    /** Exact ordinary dry copper tool transition with expected held
     * state, native wear before publication and feedback after it. */
    boolean replaceStockCopperTool(BlockPos pos,int expected,int state,Runnable before,Runnable after)throws IOException{
        check();flush();
        if(!StockCopperTools.valid(expected,state)||StockCopperTools.door(expected)||level.block(pos).orElse(-1)!=expected)return false;
        var col=new ChunkPos(pos.x()>>4,pos.z()>>4);var loaded=level.editable(col);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        var edit=level.lighting().replace(position(pos),state);if(edit.isEmpty())return false;
        queueReplacement(edit.orElseThrow(),expected,11,new PowerFeedback(before,after));flush();return true;
    }
    /** An intact neutral door's clicked half and shape-following half share
     * a durable physical step; the clicked flags11 and counterpart flags2
     * are distinct outward native receipts in that order. */
    boolean replaceStockCopperDoorPair(BlockPos pos,int expected,int state,BlockPos other,int oldOther,int nextOther,
                                       Runnable before,Runnable after)throws IOException{
        check();flush();
        if(!StockCopperTools.valid(expected,state)||!StockCopperTools.valid(oldOther,nextOther))return false;
        return commitStockCopperDoorPair(pos,expected,state,other,oldOther,nextOther,11,before,after);
    }
    /** Native WeatheringCopperDoorBlock.randomTick: SetBlockAndUpdate from
     * the lower half, then its shape-following upper half. No tool event,
     * wear, interaction or player admission enters this source. */
    boolean replaceStockWeatheredCopperDoorPair(BlockPos pos,int expected,int state,BlockPos upper,int oldUpper,int nextUpper)throws IOException{
        check();flush();
        if(!LiveCopperWeathering.lowerDoor(expected)||LiveCopperWeathering.doorNext(expected)!=state||
                LiveCopperWeathering.doorNext(oldUpper)!=nextUpper||state<0||nextUpper<0)return false;
        return commitStockCopperDoorPair(pos,expected,state,upper,oldUpper,nextUpper,3,null,null);
    }
    private boolean commitStockCopperDoorPair(BlockPos pos,int expected,int state,BlockPos other,int oldOther,int nextOther,
                                       int flags,Runnable before,Runnable after)throws IOException{
        var r=calcite.world.VanillaWorldRegistries.v26_4_1();
        if(!StockCopperTools.door(expected)||!StockCopperTools.door(state)||
                r.blockType(expected)!=r.blockType(oldOther)||r.blockType(state)!=r.blockType(nextOther)||
                pos.x()!=other.x()||pos.z()!=other.z()||Math.abs(pos.y()-other.y())!=1||
                level.block(pos).orElse(-1)!=expected||level.block(other).orElse(-1)!=oldOther)return false;
        String a=r.commandText(expected),b=r.commandText(state);
        String opposite=a.contains("half=lower")?"upper":"lower";String half=opposite.equals("upper")?"lower":"upper";
        if(!r.commandText(oldOther).equals(a.replace("half="+half,"half="+opposite))||
                !r.commandText(nextOther).equals(b.replace("half="+half,"half="+opposite))||
                other.y()!=pos.y()+(half.equals("lower")?1:-1))return false;
        var col=new ChunkPos(pos.x()>>4,pos.z()>>4);var loaded=level.editable(col);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state)||!LiveChunkEditor.canReplace(loaded.get(),position(other),nextOther))return false;
        var lighting=level.lighting();
        if(lighting.editBlock(position(pos),state)!=expected||lighting.editBlock(position(other),nextOther)!=oldOther)
            throw new IllegalStateException("stock copper door lost its checked pair");
        var step=lighting.finishStep();
        var first=new LiveChunkEditor.Edit(new calcite.wire.PlayBlockActionPackets.Update(pos.pack(),state),step.changes(),step.lights());
        queueReplacement(first,expected,flags,new PowerFeedback(before,null));
        queueReplacement(new LiveChunkEditor.Edit(new calcite.wire.PlayBlockActionPackets.Update(other.pack(),nextOther),List.of(),List.of()),oldOther,2,new PowerFeedback(null,after));
        flush();return true;
    }

    /** The complete powered stock pair is a single same-column durable receipt;
     * outward publications remain the notified half then its shape-following half. */
    boolean replacePoweredDoorPair(BlockPos pos,int expected,int state,BlockPos other,int oldOther,int nextOther,
                                   Runnable before,java.util.function.Supplier<LiveSavedVibrations.Candidate> prepareCandidate)throws IOException{
        check();flush();
        var registry=calcite.world.VanillaWorldRegistries.v26_4_1();
        int kind=registry.blockType(expected);
        if(!LiveBlockUpdates.stockDoorKind(kind)||registry.blockType(state)!=kind
                ||registry.blockType(oldOther)!=kind||registry.blockType(nextOther)!=kind
                ||pos.x()!=other.x()||pos.z()!=other.z()||Math.abs(pos.y()-other.y())!=1
                ||level.block(pos).orElse(-1)!=expected||level.block(other).orElse(-1)!=oldOther)return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state)
                ||!LiveChunkEditor.canReplace(loaded.get(),position(other),nextOther))return false;
        // Native event originates at the triggering, still-old half. Fold a
        // checked ordinary receiver into the same durable pair image.
        var candidate=prepareCandidate==null?null:prepareCandidate.get();
        if(candidate!=null&&(!candidate.target().chunk().equals(pos.chunk())||candidate.target().equals(pos)||candidate.target().equals(other)||
                !blockEntity(candidate.target()).filter(candidate.expected()::equals).isPresent()))
            throw new IOException("powered door lost the checked vibration receiver");
        var lighting=level.lighting();
        if(lighting.editBlock(position(pos),state)!=expected||lighting.editBlock(position(other),nextOther)!=oldOther)
            throw new IllegalStateException("intact powered door changed after preflight");
        var step=lighting.finishStep();
        var first=new LiveChunkEditor.Edit(new calcite.wire.PlayBlockActionPackets.Update(pos.pack(),state),
                step.changes(),step.lights());
        queueReplacement(candidate==null?first:withVibrationCandidate(first,at,candidate),expected,2,new PowerFeedback(before,null));
        queueReplacement(new LiveChunkEditor.Edit(new calcite.wire.PlayBlockActionPackets.Update(other.pack(),nextOther),
                List.of(),List.of()),oldOther,2);
        flush();
        return true;
    }

    /** Manual comparator mode switch: durable mode, then ordered sound,
     * outward state publication and immediate refresh. No scheduled substitute. */
    boolean replaceComparatorMode(BlockPos pos,int expected,int state,Runnable sound,Runnable refresh)throws IOException{
        check();flush();
        var registry=calcite.world.VanillaWorldRegistries.v26_4_1();
        int kind=registry.blockType(expected);
        if(kind!=registry.blockTypeId("minecraft:comparator")||registry.blockType(state)!=kind
                ||level.block(pos).orElse(-1)!=expected)return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        queueReplacement(edit.orElseThrow(),expected,2,new PowerFeedback(sound,refresh));
        flush();
        return true;
    }

    /** Checked same-column shelf metadata chain. The native onPlace's
     * nested left/right/center publications are emitted in order; the
     * superseded outer center state is never published. */
    private Optional<LiveChunkEditor.Edit> commitStockShelfChain(LiveShelfChain.Plan plan)throws IOException{
        var root=plan.root();var col=new ChunkPos(root.x()>>4,root.z()>>4);var loaded=level.editable(col);
        if(loaded.isEmpty())return Optional.empty();
        for(var write:plan.writes()){
            if(level.block(write.pos()).orElse(-1)!=write.before()||
                    !LiveChunkEditor.canReplace(loaded.get(),position(write.pos()),write.after()))return Optional.empty();
        }
        var lighting=level.lighting();
        for(var write:plan.writes())
            if(lighting.editBlock(position(write.pos()),write.after())!=write.before())
                throw new IllegalStateException("empty shelf metadata source changed after preflight");
        var step=lighting.finishStep();boolean first=true;
        for(var write:plan.writes()){
            var edit=new LiveChunkEditor.Edit(new calcite.wire.PlayBlockActionPackets.Update(write.pos().pack(),write.after()),
                    first?step.changes():List.of(),first?step.lights():List.of());
            queueReplacement(edit,write.publicationBefore(),write.flags());first=false;
        }
        flush();
        return Optional.of(new LiveChunkEditor.Edit(new calcite.wire.PlayBlockActionPackets.Update(root.pack(),plan.finalState()),
                step.changes(),step.lights()));
    }

    /** Native flat plain-rail onPlace geometry, on an inert checked
     * same-column shell. Commit only the final cells, preserving the
     * nested root/endpoints/outer-root publication order. */
    private Optional<LiveChunkEditor.Edit> commitStockPlainRail(LivePlainRail.Plan plan)throws IOException{
        var root=plan.root();var col=new ChunkPos(root.x()>>4,root.z()>>4);var loaded=level.editable(col);
        if(loaded.isEmpty())return Optional.empty();
        for(var write:plan.writes()){
            if(level.block(write.pos()).orElse(-1)!=write.before()||
                    !LiveChunkEditor.canReplace(loaded.get(),position(write.pos()),write.after()))return Optional.empty();
        }
        var lighting=level.lighting();
        for(var write:plan.writes())
            if(lighting.editBlock(position(write.pos()),write.after())!=write.before())
                throw new IllegalStateException("flat rail source changed after preflight");
        var step=lighting.finishStep();boolean first=true;
        for(var write:plan.writes()){
            var edit=new LiveChunkEditor.Edit(new calcite.wire.PlayBlockActionPackets.Update(write.pos().pack(),write.after()),
                    first?step.changes():List.of(),first?step.lights():List.of());
            queueReplacement(edit,write.publicationBefore(),write.flags());first=false;
        }
        flush();
        return Optional.of(new LiveChunkEditor.Edit(new calcite.wire.PlayBlockActionPackets.Update(root.pack(),plan.finalState()),
                step.changes(),step.lights()));
    }

    /** Native cold icicle's new hanging tip and vertical thickness shape
     * updates share one held physical step. Publish creation flags3, then
     * the lower-to-upper native shape-following flags2 changes. */
    boolean canCommitColdIcicle(LiveColdIcicle.Growth plan,LiveFluidWorld fluids)throws IOException{
        check();
        if(!LiveColdIcicle.valid(plan)||!fluids.air(plan.target())||!stablePassiveSupport())return false;
        var root=plan.root();var at=new ChunkPos(root.x()>>4,root.z()>>4);var held=level.editable(at);
        if(held.isEmpty())return false;
        for(int i=0;i<plan.chain().size();i++)
            if(level.block(root.offset(0,-i,0)).orElse(-1)!=plan.chain().get(i))return false;
        for(var change:plan.changes())
            if(level.block(change.pos()).orElse(-1)!=change.before()||
                    !LiveChunkEditor.canReplace(held.get(),position(change.pos()),change.after()))return false;
        return true;
    }
    boolean commitColdIcicle(LiveColdIcicle.Growth plan,LiveFluidWorld fluids)throws IOException{
        check();flush();
        if(!canCommitColdIcicle(plan,fluids))return false;
        var lighting=level.lighting();
        for(var change:plan.changes())
            if(lighting.editBlock(position(change.pos()),change.after())!=change.before())
                throw new IllegalStateException("cold icicle source changed after preflight");
        var step=lighting.finishStep();boolean first=true;
        for(var change:plan.changes()){
            var edit=new LiveChunkEditor.Edit(new calcite.wire.PlayBlockActionPackets.Update(change.pos().pack(),change.after()),
                    first?step.changes():List.of(),first?step.lights():List.of());
            queueReplacement(edit,change.before(),change.flags());first=false;
        }
        flush();return true;
    }

    /** Dry speleothem's bounded local source and both possible native growth
     * plans have been checked before its real level RNG is drawn. */
    boolean canCommitStockSpeleothem(LiveDrySpeleothemGrowth.Growth plan)throws IOException{
        check();
        if(!LiveDrySpeleothemGrowth.valid(plan)||!stablePassiveSupport())return false;
        var root=plan.root();var at=new ChunkPos(root.x()>>4,root.z()>>4);
        var held=level.editable(at);if(held.isEmpty())return false;
        if(plan.profile().dripstone&&level.block(root.offset(0,2,0)).orElse(-1)!=plan.source())return false;
        for(int i=0;i<plan.before().size();i++)
            if(level.block(root.offset(0,1-i,0)).orElse(-1)!=plan.before().get(i))return false;
        var projected=new java.util.HashMap<BlockPos,Integer>();
        for(var change:plan.changes()){
            if(projected.getOrDefault(change.pos(),level.block(change.pos()).orElse(-1))!=change.before()
                    ||held.get().entityPositions().contains(position(change.pos()))
                    ||!LiveChunkEditor.canReplace(held.get(),position(change.pos()),change.after()))return false;
            projected.put(change.pos(),change.after());
        }
        return true;
    }
    boolean commitStockSpeleothem(LiveDrySpeleothemGrowth.Growth plan)throws IOException{
        check();flush();if(!canCommitStockSpeleothem(plan))return false;
        var lighting=level.lighting();
        for(var change:plan.changes())
            if(lighting.editBlock(position(change.pos()),change.after())!=change.before())
                throw new IllegalStateException("dry speleothem source changed after preflight");
        var step=lighting.finishStep();boolean first=true;
        for(var change:plan.changes()){
            var edit=new LiveChunkEditor.Edit(new calcite.wire.PlayBlockActionPackets.Update(change.pos().pack(),change.after()),
                    first?step.changes():List.of(),first?step.lights():List.of());
            queueReplacement(edit,change.before(),change.flags());first=false;
        }
        flush();return true;
    }

    /** A stock bulb receiver's rising feedback precedes the flags-3
     * outward block publication, once that exact edit is durable. */
    boolean replaceCopperBulbPower(BlockPos pos,int expected,int state,Runnable sound)throws IOException{
        check();flush();
        var registry=calcite.world.VanillaWorldRegistries.v26_4_1();
        int kind=registry.blockType(expected);
        if(!LiveBlockUpdates.stockCopperBulbKind(kind)||registry.blockType(state)!=kind
                ||level.block(pos).orElse(-1)!=expected)return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        queueReplacement(edit.orElseThrow(),expected,3,sound==null?null:new PowerFeedback(sound,null));
        flush();
        return true;
    }

    private boolean stockCrafterRecipes;
    void bindStockCrafterRecipes(){check();if(stockCrafterRecipes)throw new IllegalStateException("crafter already bound");stockCrafterRecipes=true;}
    boolean hasStockCrafterRecipes(){check();return stockCrafterRecipes;}

    /** The successful ordinary system craft moves every output into the same
     * physical column before accepting the grid decrement. No unowned drop,
     * another region, partial destination insertion or mutable context can escape. */
    boolean completeStockCrafter(BlockPos pos,int before,int next,CompoundTag source,BlockPos dest,int destState,
            CompoundTag target,StockCrafterGrid.Plan plan)throws IOException{
        check();flush();
        if(!stockCrafterRecipes||!pos.chunk().equals(dest.chunk())||pos.equals(dest)||
                state(pos).orElse(-1)!=before||state(dest).orElse(-1)!=destState||
                !StockEmptyCrafter.canonical(pos,before,source,true)||!uniqueBlockEntity(pos,source)||
                !StockCrafterGrid.canonicalDestination(dest,destState,target)||!uniqueBlockEntity(dest,target)||!containers.cloneIdle(dest))return false;
        var sourceFields=new LinkedHashMap<>(source.children());sourceFields.put("Items",plan.source());
        sourceFields.put("crafting_ticks_remaining",new IntTag(6));var updatedSource=new CompoundTag(sourceFields);
        var targetFields=new LinkedHashMap<>(target.children());targetFields.put("Items",plan.target());var updatedTarget=new CompoundTag(targetFields);
        if(!StockEmptyCrafter.canonical(pos,next,updatedSource,true)||!StockCrafterGrid.canonicalDestination(dest,destState,updatedTarget))return false;
        var center=new ChunkPos(pos.x()>>4,pos.z()>>4);var held=level.editable(center);
        if(held.isEmpty()||!LiveChunkEditor.canReplace(held.get(),position(pos),next))return false;
        if(next==before){
            var old=level.full(center).orElseThrow();var change=craftRows(center,old.packet(),old.document(),pos,source,updatedSource,dest,target,updatedTarget);
            level.save(center,new FreshStockLighting.Full(change.packet(),old.ticks(),change.document()));return true;
        }
        var edit=level.lighting().replace(position(pos),next);if(edit.isEmpty())return false;
        var changes=new ArrayList<LiveChunkEditor.Change>();boolean merged=false;
        for(var change:edit.orElseThrow().changes()){
            if(!change.position().equals(center)){changes.add(change);continue;}
            changes.add(craftRows(center,change.packet(),change.document(),pos,source,updatedSource,dest,target,updatedTarget));merged=true;
        }
        if(!merged)throw new IOException("crafter commit missing its column");
        queueReplacement(new LiveChunkEditor.Edit(edit.orElseThrow().block(),changes,edit.orElseThrow().lights()),before,2,null);
        flush();return true;
    }
    private static LiveChunkEditor.Change craftRows(ChunkPos center,ChunkPacket packet,calcite.world.ChunkNbtDocument document,
            BlockPos pos,CompoundTag source,CompoundTag updatedSource,BlockPos dest,CompoundTag target,CompoundTag updatedTarget)throws IOException{
        var root=new LinkedHashMap<>(document.tag().children());
        if(!(root.get("block_entities") instanceof ListTag raw))throw new IOException("crafter commit rows missing");
        var rows=new ArrayList<Tag>(raw.elements());int a=rows.indexOf(source),b=rows.indexOf(target);
        if(a<0||b<0||a==b||rows.lastIndexOf(source)!=a||rows.lastIndexOf(target)!=b)throw new IOException("crafter commit rows changed");
        rows.set(a,updatedSource);rows.set(b,updatedTarget);root.put("block_entities",new ListTag(10,rows));
        var projected=new ArrayList<>(packet.blockEntities());
        for(var p:List.of(pos,dest))projected.removeIf(e->e.x()==(p.x()&15)&&e.y()==p.y()&&e.z()==(p.z()&15));
        FreshStockLighting.project(center,updatedSource).ifPresent(projected::add);FreshStockLighting.project(center,updatedTarget).ifPresent(projected::add);
        return new LiveChunkEditor.Change(center,new ChunkPacket(center,packet.heightmaps(),packet.sections(),projected,packet.light()),document.withTag(new CompoundTag(root)));
    }

    boolean idleStockHopperPair(BlockPos from,BlockPos into){check();return containers.cloneIdle(from)&&containers.cloneIdle(into);}
    /** Existing ordinary held same-column hopper/holder pair. Only the
     * typed native transfer plan may replace these two inventory rows. */
    boolean completeStockHopperPair(BlockPos from,int aState,CompoundTag a,BlockPos into,int bState,CompoundTag b,
            StockHopperStation.Plan plan)throws IOException{
        check();flush();
        if(!from.chunk().equals(into.chunk())||from.equals(into)||state(from).orElse(-1)!=aState||state(into).orElse(-1)!=bState||
                !uniqueBlockEntity(from,a)||!uniqueBlockEntity(into,b)||!containers.cloneIdle(from)||!containers.cloneIdle(into)||
                !StockHopperStation.matches(from,aState,a,plan.source())||!StockHopperStation.matches(into,bState,b,plan.target()))return false;
        var center=new ChunkPos(from.x()>>4,from.z()>>4);var held=level.editable(center);if(held.isEmpty())return false;
        var old=level.full(center).orElseThrow();
        var change=craftRows(center,old.packet(),old.document(),from,a,plan.source(),into,b,plan.target());
        level.save(center,new FreshStockLighting.Full(change.packet(),old.ticks(),change.document()));return true;
    }

    /** One already admitted scheduled stock dropper's two held ordinary
     * rows. Validate the exact deterministic selected-slot projection again;
     * no general container edit or arbitrary receipt is accepted. */
    boolean completeStockDropper(StockScheduledDropper.Pair pair,StockScheduledDropper.Plan plan)throws IOException{
        check();flush();
        var from=pair.source();var into=pair.target();var center=new ChunkPos(from.x()>>4,from.z()>>4);
        if(!stockCrafterRecipes||!from.chunk().equals(into.chunk())||from.equals(into)||!stablePassiveSupport()
                ||!level.stockDropperTickReady(center)||level.fullResidencyOrder(center)!=pair.publication()
                ||state(from).orElse(-1)!=pair.sourceState()||state(into).orElse(-1)!=pair.targetState()
                ||!uniqueBlockEntity(from,pair.before())||!uniqueBlockEntity(into,pair.destination())
                ||!idleStockHopperPair(from,into)||!StockScheduledDropper.canonical(from,pair.sourceState(),pair.before(),true)
                ||!StockScheduledDropper.canonical(into,pair.targetState(),pair.destination(),false)
                ||!plan.equals(StockScheduledDropper.project(pair,plan.chosen())))return false;
        var held=level.editable(center);if(held.isEmpty())return false;
        var old=level.full(center).orElseThrow();
        var change=craftRows(center,old.packet(),old.document(),from,pair.before(),plan.source(),into,pair.destination(),plan.target());
        level.save(center,new FreshStockLighting.Full(change.packet(),old.ticks(),change.document()));
        return true;
    }

    /** The ordinary held beacon changes only its native saved Levels.
     * No general field, menu or outward block-entity update is granted. */
    boolean commitStockBeaconLevels(BlockPos pos,CompoundTag expected,int levels)throws IOException{
        check();
        if(levels<0||levels>4||level.hasRegisteredPlayers()||!stablePassiveSupport()||
                !LiveStockBeacons.valid(pos,expected)||!LiveStockBeacons.beaconState(state(pos).orElse(-1))||
                !uniqueBlockEntity(pos,expected))return false;
        return blockEntityField(pos,"Levels",new IntTag(levels));
    }

    /** Persist one exact named stock trial spawner turn in the held row and
     * state. The checked row never becomes a general block-entity write. */
    boolean commitStockTrialTurn(BlockPos pos,int before,CompoundTag row,LiveStockTrialSpawners.Turn turn,
                                 Runnable beforePublication,Runnable afterPublication)throws IOException{
        check();flush();
        int next=turn.state();var updated=turn.row();
        if(!LiveStockTrialSpawners.isTrial(row)||!LiveStockTrialSpawners.isTrial(updated)||
                !LiveStockTrialSpawners.trialState(before)||!LiveStockTrialSpawners.trialState(next)||
                state(pos).orElse(-1)!=before||!uniqueBlockEntity(pos,row))return false;
        var center=new ChunkPos(pos.x()>>4,pos.z()>>4);var held=level.editable(center);
        if(held.isEmpty()||!LiveChunkEditor.canReplace(held.get(),position(pos),next))return false;
        if(next==before){
            var full=level.full(center).orElseThrow();
            var change=trialRow(center,full.packet(),full.document(),pos,row,updated,next);
            // lead_block_entity_values alone has no notification; the
            // native next-spawn selection explicitly marks the row updated.
            level.save(center,new FreshStockLighting.Full(change.packet(),full.ticks(),change.document()));
            // A same-state reward changes Packed and emits one actual
            // item/event, not a markUpdated comparator or BE packet.
            if(turn.markUpdated()||turn.reward()!=null){
                if(beforePublication!=null)beforePublication.run();
                if(turn.markUpdated()&&afterPublication!=null)afterPublication.run();
            }
            return true;
        }
        var edit=level.lighting().replace(position(pos),next);if(edit.isEmpty())return false;
        var changes=new ArrayList<LiveChunkEditor.Change>();boolean merged=false;
        for(var change:edit.get().changes()){
            if(!change.position().equals(center)){changes.add(change);continue;}
            changes.add(trialRow(center,change.packet(),change.document(),pos,row,updated,next));merged=true;
        }
        if(!merged)throw new IOException("trial state replacement omitted held row");
        var replacement=new LiveChunkEditor.Edit(edit.get().block(),changes,edit.get().lights());
        queueReplacement(replacement,before,3,new PowerFeedback(beforePublication,afterPublication));
        flush();return true;
    }
    private static LiveChunkEditor.Change trialRow(ChunkPos center,ChunkPacket packet,
            calcite.world.ChunkNbtDocument doc,BlockPos pos,CompoundTag before,CompoundTag after,int next)throws IOException{
        var root=new LinkedHashMap<>(doc.tag().children());var rows=new ArrayList<Tag>(((ListTag)root.get("block_entities")).elements());
        int index=rows.indexOf(before);
        if(index<0||rows.lastIndexOf(before)!=index)throw new IOException("held trial source row changed");
        rows.set(index,after);root.put("block_entities",new ListTag(10,rows));
        var projected=new ArrayList<>(packet.blockEntities());
        projected.removeIf(e->e.x()==(pos.x()&15)&&e.y()==pos.y()&&e.z()==(pos.z()&15));
        FreshStockLighting.project(center,after,LiveStockTrialSpawners.active(next)).ifPresent(projected::add);
        return new LiveChunkEditor.Change(center,new ChunkPacket(center,packet.heightmaps(),packet.sections(),projected,packet.light()),
                doc.withTag(new CompoundTag(root)));
    }

    /** A checked stock crafter's scalar trigger/countdown fields share the
     * same physical state and row image before publication. */
    boolean replaceEmptyCrafter(BlockPos pos,int before,int next,CompoundTag row,String field,int value,
            int flags,Runnable schedule)throws IOException{
        check();flush();
        if(!(field.equals("triggered")||field.equals("crafting_ticks_remaining"))||
                state(pos).orElse(-1)!=before||!StockEmptyCrafter.canonical(pos,before,row,stockCrafterRecipes)||!uniqueBlockEntity(pos,row))return false;
        var fields=new LinkedHashMap<>(row.children());fields.put(field,new IntTag(value));
        var updated=new CompoundTag(fields);
        if(!StockEmptyCrafter.canonical(pos,next,updated,stockCrafterRecipes))return false;
        var center=new ChunkPos(pos.x()>>4,pos.z()>>4);var held=level.editable(center);
        if(held.isEmpty()||!LiveChunkEditor.canReplace(held.get(),position(pos),next))return false;
        if(next==before)return schedule==null&&!updated.equals(row)&&blockEntityField(pos,field,new IntTag(value));
        var edit=level.lighting().replace(position(pos),next);if(edit.isEmpty())return false;
        var changes=new ArrayList<LiveChunkEditor.Change>();boolean merged=false;
        for(var change:edit.get().changes()){
            if(!change.position().equals(center)){changes.add(change);continue;}
            var root=new LinkedHashMap<>(change.document().tag().children());
            if(!(root.get("block_entities") instanceof ListTag raw))throw new IOException("crafter row missing from state replacement");
            var rows=new ArrayList<Tag>(raw.elements());int index=rows.indexOf(row);
            if(index<0||rows.lastIndexOf(row)!=index)throw new IOException("crafter row changed before state replacement");
            rows.set(index,updated);root.put("block_entities",new ListTag(10,rows));
            var packet=change.packet();var projected=new ArrayList<>(packet.blockEntities());
            projected.removeIf(e->e.x()==(pos.x()&15)&&e.y()==pos.y()&&e.z()==(pos.z()&15));
            FreshStockLighting.project(center,updated).ifPresent(projected::add);
            var nextPacket=new ChunkPacket(center,packet.heightmaps(),packet.sections(),projected,packet.light());
            changes.add(new LiveChunkEditor.Change(center,nextPacket,change.document().withTag(new CompoundTag(root))));merged=true;
        }
        if(!merged)throw new IOException("crafter state replacement missing its column");
        var replacement=new LiveChunkEditor.Edit(edit.get().block(),changes,edit.get().lights());
        queueReplacement(replacement,before,flags,schedule==null?null:new PowerFeedback(schedule,null));
        flush();return true;
    }

    /** Native ordinary empty dispenser/dropper trigger, flags 2. The
     * four-turn dispense must be scheduled before the outward rising state,
     * but never before the corresponding physical replacement. */
    boolean replaceDispenserPower(BlockPos pos,int expected,int state,Runnable schedule)throws IOException{
        check();flush();
        var registry=calcite.world.VanillaWorldRegistries.v26_4_1();
        int kind=registry.blockType(expected);
        if(!StockEmptyDispenser.kind(kind)||registry.blockType(state)!=kind||level.block(pos).orElse(-1)!=expected
                ||!StockEmptyDispenser.matches(this,pos,expected))return false;
        String old=registry.commandText(expected),next=registry.commandText(state);
        boolean rising=old.contains("triggered=false");
        if(!next.equals(old.replace(rising?"triggered=false":"triggered=true",rising?"triggered=true":"triggered=false"))
                ||(rising&&(schedule==null||!StockEmptyDispenser.empty(this,pos,expected)))||(!rising&&schedule!=null))return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        queueReplacement(edit.orElseThrow(),expected,2,schedule==null?null:new PowerFeedback(schedule,null));
        flush();return true;
    }

    /** Native hopper power edges use flags 2. Keep the existing Java
     * scheduled transfer wake behind the durable enabled receipt. */
    boolean replaceHopperPower(BlockPos pos,int expected,int state,Runnable wake)throws IOException{
        check();flush();
        var registry=calcite.world.VanillaWorldRegistries.v26_4_1();
        int kind=registry.blockType(expected);
        if(kind!=registry.blockTypeId("minecraft:hopper")||registry.blockType(state)!=kind
                ||level.block(pos).orElse(-1)!=expected)return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        queueReplacement(edit.orElseThrow(),expected,2,wake==null?null:new PowerFeedback(null,wake));
        flush();
        return true;
    }

    /** A stock torch's off-edge history/event is owned by the durable
     * flags-3 publication. A pending write retry must record it once. */
    boolean replaceTorchOff(BlockPos pos,int expected,int state,Runnable after)throws IOException{
        check();flush();
        var registry=calcite.world.VanillaWorldRegistries.v26_4_1();
        int kind=registry.blockType(expected);
        if(kind!=registry.blockTypeId("minecraft:redstone_torch")&&kind!=registry.blockTypeId("minecraft:redstone_wall_torch")
                ||registry.blockType(state)!=kind||level.block(pos).orElse(-1)!=expected)return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        queueReplacement(edit.orElseThrow(),expected,3,new PowerFeedback(null,after));
        flush();
        return true;
    }

    /** Plain stock flower pot replacement with the existing item receipt
     * after the flags-3 publication. No detached inventory mutation. */
    boolean replaceFlowerPot(BlockPos pos,int expected,int state,Runnable after)throws IOException{
        check();flush();
        if(expected==state||!StockFlowerPots.handles(expected)||!StockFlowerPots.handles(state)
                ||(expected!=StockFlowerPots.EMPTY&&state!=StockFlowerPots.EMPTY)
                ||level.block(pos).orElse(-1)!=expected)return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        queueReplacement(edit.orElseThrow(),expected,3,new PowerFeedback(null,after));
        flush();return true;
    }

    /** No generated or absent columns are acquired. The actual FULL nine
     * holders are borrowed by a private dry-tree planner for this turn. */
    Optional<calcite.world.StockLiveTreePlan.Plan> prepareStockLiveTree(calcite.world.StockLiveTreePlan planner,String id,BlockPos root,
            List<calcite.world.BlockPos> sources,calcite.world.WorldgenRandom.Legacy.State random)throws IOException{
        check();flush();
        var columns=new ArrayList<calcite.world.WorldChunk>();
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
            var at=new ChunkPos((root.x()>>4)+dx,(root.z()>>4)+dz);
            var held=level.editable(at);
            if(held.isEmpty()||!held.get().entityPositions().isEmpty())return Optional.empty();
            columns.add(held.get().world());
        }
        return planner.prepare(id,position(root),sources,columns,random);
    }

    /** Consume only the immutable plan from the checked stock feature owner.
     * The native temporary sapling removal and feature writes retain exact
     * flags and chronological publication; dynamic/guest effects are fenced. */
    boolean commitStockLiveTree(calcite.world.StockLiveTreePlan.Plan plan,StockLevelRandom random,
            calcite.world.WorldgenRandom.Legacy.State before,LiveBlockUpdates blocks)throws IOException{
        check();flush();
        var projected=new java.util.HashMap<calcite.world.BlockPos,Integer>();
        var held=new java.util.HashMap<ChunkPos,LoadedChunk>();
        for(var row:plan.edits()){
            var p=row.pos();var at=p.chunk();var col=held.get(at);
            if(col==null){var found=level.editable(at);if(found.isEmpty())return false;col=found.get();held.put(at,col);}
            int current=projected.getOrDefault(p,col.world().block(p.x()&15,p.y(),p.z()&15));
            if(current!=row.before()||!calcite.world.StockLiveTreePlan.validWrite(row)||col.entityPositions().contains(p)||
                    !LiveChunkEditor.canReplace(col,p,row.after()))return false;
            projected.put(p,row.after());
        }
        // No mutation or random advancement was made on rejected plans.
        random.commitTreeState(before,plan.random());
        for(var row:plan.edits()){
            var p=row.pos();var at=new BlockPos(p.x(),p.y(),p.z());
            if(level.block(at).orElse(-1)!=row.before())throw new IOException("tree held write lost before-image");
            if(row.before()==row.after())continue;
            var edit=level.lighting().replace(p,row.after()).orElseThrow(()->new IOException("tree edit lost its held source"));
            finishReplacement(edit,row.before(),row.flags());
        }
        for(var face:plan.edges()){
            var p=face.pos();
            blocks.stockTreeEdge(new BlockPos(p.x(),p.y(),p.z()),calcite.game.FlowingFluid.Direction.values()[face.direction()]);
        }
        return true;
    }

    /** Native advanceTree's stage0 -> stage1, flags 260 (no client state
     * update). Only this exact same-block, no-entity transition is admitted. */
    boolean advanceStockSapling(BlockPos pos,int before,int after)throws IOException{
        check();flush();
        if(!LiveSaplingGrowth.transition(before,after)||level.block(pos).orElse(-1)!=before||!stockPlantCell(pos,after))return false;
        var edit=level.lighting().replace(position(pos),after);if(edit.isEmpty())return false;
        finishReplacement(edit.get(),before,260);
        return true;
    }
    /** Even an accepted no-change growth (beetroot) requires a held, writable FULL cell. */
    boolean stockPlantCell(BlockPos pos,int next)throws IOException{
        check();flush();var held=level.editable(new ChunkPos(pos.x()>>4,pos.z()>>4));
        return held.isPresent()&&!held.get().entityPositions().contains(position(pos))
                &&LiveChunkEditor.canReplace(held.get(),position(pos),next);
    }

    /** Native hidden cactus/cane age increment or reset. Keep the
     * ordinary replace flags gate unchanged: only our current held
     * same-block stock age transition may publish flags260 here. */
    boolean advanceStockColumnAge(BlockPos pos,int before,int after)throws IOException{
        check();flush();
        if(!calcite.world.VanillaColumnTick.hiddenAgeTransition(before,after)||
                level.block(pos).orElse(-1)!=before||!stockPlantCell(pos,after))return false;
        var edit=level.lighting().replace(position(pos),after);
        if(edit.isEmpty())return false;
        finishReplacement(edit.get(),before,260);
        return true;
    }

    /** Exact ordinary soil transformer: a held expected state, durable
     * state first, loot/wear before outward flags11, then sound/event. */
    boolean replaceStockSoilTool(BlockPos pos,int expected,int state,Runnable before,Runnable after)throws IOException{
        check();flush();
        if(!StockSoilTool.valid(expected,state)||level.block(pos).orElse(-1)!=expected)return false;
        var col=new ChunkPos(pos.x()>>4,pos.z()>>4);var loaded=level.editable(col);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        queueReplacement(edit.orElseThrow(),expected,11,new PowerFeedback(before,after));
        flush();return true;
    }

    /** Actual held native shears crop or guarded plain pumpkin. Native
     * pre-state sound/drop, outward flags, then source event and tool wear
     * remain in the one definitive terrain receipt. */
    boolean replaceStockShears(BlockPos pos,int expected,int state,Runnable before,Runnable after)throws IOException{
        check();flush();boolean carve=StockShearsBlock.carveValid(expected,state);
        if(!carve&&!StockShearsBlock.cropValid(expected,state)||level.block(pos).orElse(-1)!=expected)return false;
        var col=new ChunkPos(pos.x()>>4,pos.z()>>4);var loaded=level.editable(col);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        if(carve&&!StockShearsBlock.noGolem(pos,p->level.block(p).orElse(-1)))return false;
        var edit=level.lighting().replace(position(pos),state);if(edit.isEmpty())return false;
        queueReplacement(edit.orElseThrow(),expected,carve?11:3,new PowerFeedback(before,after));flush();return true;
    }

    /** Ordinary berry harvest: stock drops and sound before outward flags 2
     * only after a durable expected-state replacement. */
    boolean harvestBerries(BlockPos pos,int expected,int state,Runnable harvest)throws IOException{
        check();flush();
        if(StockBerryHarvest.next(expected)<0||StockBerryHarvest.next(expected)!=state||level.block(pos).orElse(-1)!=expected)return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        queueReplacement(edit.orElseThrow(),expected,2,new PowerFeedback(harvest,null));
        flush();return true;
    }

    /** Commit the checked existing lectern row and has_book state in the
     * same held physical image. The sound/handover follow the state receipt. */
    boolean insertLecternBook(BlockPos pos,int before,int state,CompoundTag old,CompoundTag book,
                              java.util.function.Supplier<Runnable> prepareNotice,Runnable after)throws IOException{
        check();flush();
        if(!StockLecternPlacement.next(before,state)||level.block(pos).orElse(-1)!=before||!StockLecternPlacement.row(pos,old)
                ||!uniqueBlockEntity(pos,old)
                ||!new StringTag("minecraft:writable_book").equals(book.children().get("id"))
                ||!new IntTag(1).equals(book.children().get("count")))return false;
        var notice=prepareNotice.get();
        if(notice==null)return false;
        return editStockBookRow(pos,before,state,old,StockLecternPlacement.insert(old,book),notice,after);
    }

    boolean useChiseledBookshelf(BlockPos pos,int before,int state,CompoundTag old,int slot,CompoundTag book,Runnable after)throws IOException{
        check();flush();
        if(!StockChiseledBookshelf.next(before,state,slot,book!=null))return false;
        var books=StockChiseledBookshelf.read(pos,before,old);
        if(books==null)return false;
        var updated=books.changed(slot,book);
        if(StockChiseledBookshelf.read(pos,state,updated)==null)return false;
        return editStockBookRow(pos,before,state,old,updated,null,after);
    }

    private boolean editStockBookRow(BlockPos pos,int before,int state,CompoundTag old,CompoundTag updated,Runnable notice,Runnable after)throws IOException{
        var center=new ChunkPos(pos.x()>>4,pos.z()>>4);
        var loaded=level.editable(center);
        if(loaded.isEmpty()||level.block(pos).orElse(-1)!=before||!blockEntity(pos).filter(old::equals).isPresent()
                ||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        var changes=new ArrayList<LiveChunkEditor.Change>();boolean combined=false;
        for(var change:edit.orElseThrow().changes()){
            if(!change.position().equals(center)){changes.add(change);continue;}
            var root=new LinkedHashMap<>(change.document().tag().children());
            var rows=new ArrayList<Tag>(((ListTag)root.get("block_entities")).elements());
            int index=rows.indexOf(old);
            if(index<0)throw new IOException("held stock book row vanished during edit");

            rows.set(index,updated);root.put("block_entities",new ListTag(10,rows));
            var packet=change.packet();var projected=new ArrayList<>(packet.blockEntities());
            projected.removeIf(e->e.x()==(pos.x()&15)&&e.y()==pos.y()&&e.z()==(pos.z()&15));
            FreshStockLighting.project(center,updated).ifPresent(projected::add);
            changes.add(new LiveChunkEditor.Change(center,new ChunkPacket(center,packet.heightmaps(),packet.sections(),projected,packet.light()),
                    change.document().withTag(new CompoundTag(root))));
            combined=true;
        }
        if(!combined)throw new IOException("held stock book edit omitted its column");
        var source=edit.orElseThrow();
        queueReplacement(new LiveChunkEditor.Edit(source.block(),changes,source.lights()),before,3,new PowerFeedback(notice,after));
        flush();return true;
    }

    /** Native full composter produce before outward flags 3, then empty
     * sound; both callbacks follow the physical block replacement. */
    boolean harvestComposter(BlockPos pos,int expected,int state,Runnable produce,Runnable sound)throws IOException{
        check();flush();
        var registry=calcite.world.VanillaWorldRegistries.v26_4_1();
        if(!registry.commandText(expected).equals("minecraft:composter[level=8]")
                ||!registry.commandText(state).equals("minecraft:composter[level=0]")
                ||level.block(pos).orElse(-1)!=expected)return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        queueReplacement(edit.orElseThrow(),expected,3,new PowerFeedback(produce,sound));
        flush();return true;
    }

    /** Ordinary composter level receipt. Item/ready feedback follows the
     * actual flags-3 publication and remains pending across a write refusal. */
    boolean replaceComposterLevel(BlockPos pos,int expected,int state,Runnable after)throws IOException{
        check();flush();
        var registry=calcite.world.VanillaWorldRegistries.v26_4_1();
        int kind=registry.blockType(expected);
        if(kind!=registry.blockTypeId("minecraft:composter")||registry.blockType(state)!=kind
                ||level.block(pos).orElse(-1)!=expected)return false;
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return false;
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return false;
        queueReplacement(edit.orElseThrow(),expected,3,new PowerFeedback(null,after));
        flush();
        return true;
    }

    /** Place a skull with its copied components in the same column save as the block. */
    Optional<LiveChunkEditor.Edit> placeSkull(BlockPos pos,int state,Map<String,Tag> data)throws IOException {
        check();
        if(!LiveChunkEditor.skull(state)||!java.util.Set.of("profile","note_block_sound","custom_name").containsAll(data.keySet()))
            return Optional.empty();
        if(data.isEmpty())return replace(pos,state);
        flush();
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        int old=level.block(pos).orElse(-1);
        if(old<0||LiveChunkEditor.hasBlockEntity(old))return Optional.empty();
        var loaded=level.editable(at);
        if(loaded.isEmpty()||!LiveChunkEditor.canReplace(loaded.get(),position(pos),state))return Optional.empty();
        var edit=level.lighting().replace(position(pos),state);
        if(edit.isEmpty())return Optional.empty();
        var changes=new ArrayList<LiveChunkEditor.Change>();
        for(var c:edit.get().changes()) {
            if(!c.position().equals(at)){changes.add(c);continue;}
            var fields=new LinkedHashMap<>(c.document().tag().children());
            var entities=new ArrayList<Tag>();
            CompoundTag skull=null;
            for(var tag:((ListTag)fields.get("block_entities")).elements()){
                if(tag instanceof CompoundTag e&&new IntTag(pos.x()).equals(e.children().get("x"))
                        &&new IntTag(pos.y()).equals(e.children().get("y"))&&new IntTag(pos.z()).equals(e.children().get("z"))){
                    var values=new LinkedHashMap<>(e.children());values.putAll(data);
                    skull=new CompoundTag(values);entities.add(skull);
                }else entities.add(tag);
            }
            if(skull==null)throw new IllegalStateException("missing placed skull");
            fields.put("block_entities",new ListTag(10,entities));
            var packet=c.packet();
            var projection=new ArrayList<>(packet.blockEntities());
            projection.removeIf(e->e.x()==(pos.x()&15)&&e.y()==pos.y()&&e.z()==(pos.z()&15));
            FreshStockLighting.project(at,skull).ifPresent(projection::add);
            changes.add(new LiveChunkEditor.Change(at,new ChunkPacket(at,packet.heightmaps(),packet.sections(),projection,packet.light()),
                    c.document().withTag(new CompoundTag(fields))));
        }
        var result=new LiveChunkEditor.Edit(edit.get().block(),changes,edit.get().lights());
        finishReplacement(result,old,3);
        return Optional.of(result);
    }

    /** Passive skulls must retain their saved identity until drops and removal commit. */
    boolean canMineSkull(BlockPos pos){
        check();
        try {
            return level.editable(new ChunkPos(pos.x()>>4,pos.z()>>4))
                    .filter(c->LiveChunkEditor.canRemoveSkull(c,position(pos))).isPresent();
        } catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }

    Optional<LiveChunkEditor.Edit> removeSkull(BlockPos pos,CompoundTag expected)throws IOException{
        check();flush();
        if(!canMineSkull(pos)||blockEntity(pos).filter(expected::equals).isEmpty())return Optional.empty();
        return replace(pos,0);
    }

    /** Banners have no live container or ticker to retire. */
    public boolean canMineBanner(BlockPos pos) {
        check();
        try {
            return level.editable(new ChunkPos(pos.x()>>4,pos.z()>>4))
                    .filter(c->LiveChunkEditor.canRemoveBanner(c,position(pos))).isPresent();
        } catch(IOException failure) { throw new java.io.UncheckedIOException(failure); }
    }

    public Optional<LiveChunkEditor.Edit> removeBanner(BlockPos pos,CompoundTag expected) throws IOException {
        check();
        flush();
        if(!canMineBanner(pos)||!blockEntity(pos).filter(expected::equals).isPresent())return Optional.empty();
        int old=level.block(pos).orElseThrow();
        var edit=level.lighting().removeBanner(position(pos));
        if(edit.isPresent())finishReplacement(edit.orElseThrow(),old,3);
        return edit;
    }

    /** Source-specific full dripleaf tilt, with a checked optional sensor
     * selector in the same physical document. The retained feedback owns the
     * native pitch draw, registered sound and already captured due tick. */
    boolean replaceProjectileDripleaf(LiveItemEntities.DripleafLandPlan plan,Runnable feedback)throws IOException{
        check();flush();
        var pos=plan.pos();if(state(pos).orElse(-1)!=plan.before()||!LiveBigDripleaf.leaf(plan.before())||
                !LiveBigDripleaf.leaf(plan.next()))return false;
        var center=new ChunkPos(pos.x()>>4,pos.z()>>4);var held=level.editable(center);
        if(held.isEmpty()||!LiveChunkEditor.canReplace(held.orElseThrow(),position(pos),plan.next()))return false;
        var candidate=plan.receiver();
        if(candidate!=null&&(!candidate.target().chunk().equals(pos.chunk())||candidate.target().equals(pos)||
                !blockEntity(candidate.target()).filter(candidate.expected()::equals).isPresent()))return false;
        if(plan.before()==plan.next()){if(candidate!=null)return false;feedback.run();return true;}
        var edit=level.lighting().replace(position(pos),plan.next());
        if(edit.isEmpty())return false;
        var replacement=candidate==null?edit.orElseThrow():withVibrationCandidate(edit.orElseThrow(),center,candidate);
        queueReplacement(replacement,plan.before(),2,new PowerFeedback(null,feedback));flush();return true;
    }

    /** The arrow's native target pulse: flags3 first, then its already
     * captured due tick. A refused durable change retains that continuation. */
    boolean replaceArrowTargetPower(BlockPos pos,int before,int next,int kind,long due)throws IOException{
        check();flush();
        var registry=calcite.world.VanillaWorldRegistries.v26_4_1();int target=registry.blockTypeId("minecraft:target");
        if(registry.blockType(before)!=target||registry.blockType(next)!=target||
                state(pos).orElse(-1)!=before||hasBlockTick(kind,pos))return false;
        var held=level.editable(new ChunkPos(pos.x()>>4,pos.z()>>4));
        if(held.isEmpty()||!LiveChunkEditor.canReplace(held.orElseThrow(),position(pos),next))return false;
        Runnable schedule=()->simulation().scheduleBlock(new Tick(kind,pos,due,0,order++));
        if(next==before){schedule.run();return true;}
        var edit=level.lighting().replace(position(pos),next);
        if(edit.isEmpty())return false;
        queueReplacement(edit.get(),before,3,new PowerFeedback(null,schedule));
        flush();return true;
    }

    TicketedStockLevel stockLevel(){check();return level;}
    /** Redstone-only ordinary bell transition, preserving the exact passive row. */
    boolean replaceBellPower(BlockPos pos,int expected,int next,CompoundTag row,Runnable ring,
            java.util.function.Supplier<LiveSavedVibrations.Candidate> prepare)throws IOException{
        check();flush();
        if(!calcite.world.StockBellShape.handles(expected)||!calcite.world.StockBellShape.handles(next)||
                !LiveBells.canonical(row,pos)||!uniqueBlockEntity(pos,row)||state(pos).orElse(-1)!=expected)return false;
        var center=new ChunkPos(pos.x()>>4,pos.z()>>4);var held=level.editable(center);
        if(held.isEmpty()||!LiveChunkEditor.canReplace(held.get(),position(pos),next))return false;
        var candidate=prepare==null?null:prepare.get();
        var edit=level.lighting().replace(position(pos),next);
        if(edit.isEmpty())return false;
        var replacement=candidate==null?edit.get():withVibrationCandidate(edit.get(),center,candidate);
        // The native ring's event/sound precede flags3; they remain attached
        // to the durable state continuation, including a known save retry.
        queueReplacement(replacement,expected,3,new PowerFeedback(ring,null));
        flush();return true;
    }

    /** Natural BellBlock support loss only; ordinary unrestricted edits
     * still cannot delete a bell block entity. */
    boolean canRemoveBellShape(BlockPos pos){
        check();
        try{return level.editable(new ChunkPos(pos.x()>>4,pos.z()>>4))
                .filter(c->LiveChunkEditor.canRemoveBell(c,position(pos))).isPresent();}
        catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
    }
    Optional<LiveChunkEditor.Edit> removeBellShape(BlockPos pos,CompoundTag expected)throws IOException{
        check();flush();
        if(!canRemoveBellShape(pos)||blockEntity(pos).filter(expected::equals).isEmpty())return Optional.empty();
        int old=level.block(pos).orElseThrow();
        var edit=level.lighting().removeBell(position(pos));
        if(edit.isPresent())finishReplacement(edit.orElseThrow(),old,3);
        return edit;
    }

    private static boolean movingPiston(int state) {
        String text = calcite.world.VanillaWorldRegistries.v26_4_1().commandText(state);
        return text.equals("minecraft:moving_piston") || text.startsWith("minecraft:moving_piston[");
    }

    /**
     * Install or finish a moving piston together with its block entity. The supplied entity
     * belongs to the new moving state. A null entity removes the previous moving entity.
     */
    public Optional<LiveChunkEditor.Edit> replaceMoving(BlockPos pos, int state, CompoundTag entity, int flags)
            throws IOException {
        check();
        if ((flags & ~3) != 0) throw new IllegalArgumentException("unsupported block update flags");
        flush();
        var at = new ChunkPos(pos.x() >> 4, pos.z() >> 4);
        var loaded = level.editable(at);
        var previous = level.block(pos);
        if (loaded.isEmpty() || previous.isEmpty() || state < 0
                || state >= calcite.world.LightStates.vanilla26_4_1().stateCount()) return Optional.empty();
        int old = previous.getAsInt();
        if (old == state || (!movingPiston(old) && !movingPiston(state))) return Optional.empty();
        if (movingPiston(state) != (entity != null)) throw new IllegalArgumentException("moving piston entity required");
        if (entity != null && (!new StringTag("minecraft:piston").equals(entity.children().get("id"))
                || !new IntTag(pos.x()).equals(entity.children().get("x"))
                || !new IntTag(pos.y()).equals(entity.children().get("y"))
                || !new IntTag(pos.z()).equals(entity.children().get("z"))))
            throw new IllegalArgumentException("invalid moving piston entity");
        var existing = blockEntity(pos);
        if (movingPiston(old) && (existing.isEmpty()
                || !new StringTag("minecraft:piston").equals(existing.get().children().get("id"))))
            return Optional.empty();
        if (!movingPiston(old) && existing.isPresent()) return Optional.empty();
        if ((!movingPiston(old) && calcite.world.BlockEntityStates.hasBlockEntity(old))
                || (!movingPiston(state) && calcite.world.BlockEntityStates.hasBlockEntity(state))) return Optional.empty();
        var edit = level.lighting().replaceMoving(position(pos), state);
        if (edit.isEmpty()) return Optional.empty();
        var result = edit.orElseThrow();
        var changes = new ArrayList<LiveChunkEditor.Change>();
        for (var change : result.changes()) {
            if (!change.position().equals(at)) { changes.add(change); continue; }
            var fields = new LinkedHashMap<>(change.document().tag().children());
            var entries = new ArrayList<Tag>();
            if (fields.get("block_entities") instanceof ListTag list) for (var tag : list.elements()) {
                if (tag instanceof CompoundTag prior && new IntTag(pos.x()).equals(prior.children().get("x"))
                        && new IntTag(pos.y()).equals(prior.children().get("y"))
                        && new IntTag(pos.z()).equals(prior.children().get("z"))) continue;
                entries.add(tag);
            }
            if (entity != null) entries.add(entity);
            fields.put("block_entities", new ListTag(entries.isEmpty() ? 0 : 10, entries));
            var packet = change.packet();
            var projected = new ArrayList<>(packet.blockEntities());
            projected.removeIf(e -> e.x() == (pos.x() & 15) && e.y() == pos.y() && e.z() == (pos.z() & 15));
            if (entity != null) FreshStockLighting.project(at, entity).ifPresent(projected::add);
            var next = new ChunkPacket(at, packet.heightmaps(), packet.sections(), projected, packet.light());
            changes.add(new LiveChunkEditor.Change(at, next, change.document().withTag(new CompoundTag(fields))));
        }
        var updated = new LiveChunkEditor.Edit(result.block(), changes, result.lights());
        finishReplacement(updated, old, flags);
        return Optional.of(updated);
    }

    private void finishReplacement(LiveChunkEditor.Edit edit, int before, int flags) throws IOException {
        queueReplacement(edit,before,flags);
        flush();
    }
    private void queueReplacement(LiveChunkEditor.Edit edit, int before, int flags) throws IOException {
        queueReplacement(edit,before,flags,null);
    }
    private void queueReplacement(LiveChunkEditor.Edit edit, int before, int flags,PowerFeedback feedback) throws IOException {
        queueReplacement(edit,before,flags,feedback,null);
    }
    private void queueReplacement(LiveChunkEditor.Edit edit, int before, int flags,PowerFeedback feedback,List<BlockPos> spongeWaterTicks) throws IOException {
        for (var delta : edit.changes()) {
            var prior = level.full(delta.position()).orElseThrow(() -> new IOException("edited column lost its ticket"));
            pending.put(delta.position(), new FreshStockLighting.Full(delta.packet(), prior.ticks(), delta.document()));
        }
        publications.addLast(new Publication(edit, flags, before,feedback,spongeWaterTicks));
    }
    private long stockBlockPublicationVersion;
    long stockBlockPublicationVersion(){check();return stockBlockPublicationVersion;}

    /** No unresolved stock terrain publication or before-image for a passive support check. */
    boolean stablePassiveSupport(){check();return pending.isEmpty()&&publications.isEmpty()&&activePublication==null;}

    /** Retry outstanding writes before releasing the owner. Failed entries remain pending. */
    public void flush() throws IOException {
        check();
        for (var entry : List.copyOf(pending.entrySet())) {
            level.save(entry.getKey(), entry.getValue());
            pending.remove(entry.getKey());
        }
        // Remove before calling out because neighbor updates may themselves edit the world.
        while (!publications.isEmpty()) {
            var publication = publications.removeFirst();
            var previousPublication=activePublication;activePublication=publication;
            int previous = updateFlags;
            int oldState = previousState;
            updateFlags = publication.flags();
            previousState = publication.previousState();
            var update=publication.edit().block();
            if(update!=null)stockBlockPublicationVersion++;
            if(update!=null&&lids.present())lids.changed(update.packedPosition(),previousState,update.stateId());
            if(update!=null&&containers.present())containers.changed(update.packedPosition(),previousState,update.stateId());
            try {
                if(publication.feedback()!=null&&publication.feedback().before()!=null)publication.feedback().before().run();
                changed.accept(publication.edit());
                if(publication.feedback()!=null&&publication.feedback().after()!=null)publication.feedback().after().run();
            } finally { updateFlags = previous; previousState = oldState; activePublication=previousPublication; }
        }
    }
    /** Flags for the publication currently being delivered to the live simulation hooks. */
    public int updateFlags() { check(); return updateFlags; }
    int previousState() { check(); return previousState; }
    public void scheduleBlock(int kind, BlockPos pos, int delay, int priority) {
        check();
        scheduleBlockAt(kind,pos,simulation().gameTime()+Math.max(0,delay),priority);
    }
    long nextScheduledOrder(){check();return order;}
    void scheduleBlockAt(int kind,BlockPos pos,long due,int priority){
        check();simulation().scheduleBlock(new Tick(kind,pos,due,priority,order++));
    }
    public void scheduleFluid(int kind, BlockPos pos, int delay, int priority) {
        check();
        var ticks = simulation();
        ticks.scheduleFluid(new Tick(kind, pos, ticks.gameTime() + Math.max(0, delay), priority, order++));
    }
    /** Persist the actual pending queues with the latest edited document before ticket release. */
    public void saveTicks(calcite.game.BlockPos.ChunkPos chunk, SavedChunkTicks.Queues queues,
                          long gameTime, SavedChunkTicks codec) throws IOException {
        check();
        flush();
        var at = new ChunkPos(chunk.x(), chunk.z());
        var before = level.full(at).orElseThrow(() -> new IOException("tick column is no longer held"));
        var document = Objects.requireNonNull(before.document(), "stock document");
        var fields = new LinkedHashMap<>(document.tag().children());
        fields.putAll(codec.pack(gameTime, queues).children());
        var updated = document.withTag(new calcite.wire.NbtCodec.CompoundTag(fields));
        level.saveAt(at, new FreshStockLighting.Full(before.packet(), queues, updated),gameTime);
    }
    private void check() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("live world belongs to its tick owner");
    }
}
