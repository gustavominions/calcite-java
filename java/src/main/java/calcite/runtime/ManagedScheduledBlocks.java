package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Aabb;
import calcite.game.Vec3;
import calcite.game.FlowingFluid.Direction;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks.*;
import calcite.world.*;
import calcite.world.ManagedRuntimeLease.Due;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.*;

/** Actual native stock callback owner for the exclusive managed FULL lease.
 * Admits closed passive redstone geometry and bounded same-fluid stone
 * chambers across up to four already ticking/unpacked FULL columns, including
 * ordinary waterlogged slabs/stairs, mixed-liquid
 * solidification and native block, fluid and neighbor continuations. No new chunk authority, arbitrary blocks
 * or guest effects. */
final class ManagedScheduledBlocks implements TicketedStockSimulation.Hooks {
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static int id(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static final int TARGET=id("target"),LAMP=id("redstone_lamp"),OBSERVER=id("observer"),ROD=id("lightning_rod"),REPEATER=id("repeater"),COMPARATOR=id("comparator"),DAYLIGHT=id("daylight_detector"),FURNACE=id("furnace"),BLAST=id("blast_furnace"),SMOKER=id("smoker"),BREW=id("brewing_stand"),HOPPER=id("hopper"),BARREL=id("barrel"),CHEST=id("chest"),JUKEBOX=id("jukebox"),CAMPFIRE=id("campfire"),SOUL_CAMPFIRE=id("soul_campfire"),WIRE=id("redstone_wire"),LEVER=id("lever"),POWER=id("redstone_block"),STONE_BUTTON=id("stone_button"),BLACKSTONE_BUTTON=id("polished_blackstone_button"),TORCH=id("redstone_torch"),WALL_TORCH=id("redstone_wall_torch"),STONE=id("stone"),COBBLE=id("cobblestone"),OBSIDIAN=id("obsidian"),WATER=id("water"),LAVA=id("lava");
    private final TicketedStockWorld owner;
    private final TicketedStockLevel level;
    private final ManagedRuntimeLease lease;
    private final LiveSimulationHooks live;
    private record Key(boolean fluid,int kind,BlockPos pos){}
    private sealed interface Plan permits BlockPlan,FluidPlan {Due due();Set<calcite.world.ChunkPos> terrain();}
    private record Circuit(Map<BlockPos,Integer> components,Set<BlockPos> closure,Set<calcite.world.ChunkPos> terrain){}
    private record BlockPlan(Due due,Circuit circuit) implements Plan{public Set<calcite.world.ChunkPos> terrain(){return circuit.terrain;}}
    private record HopperPlan(Map<BlockPos,CompoundTag> rows,Circuit circuit){}
    private record Basin(Set<BlockPos> cells,Set<BlockPos> boundary,Set<calcite.world.ChunkPos> terrain){}
    private record FluidPlan(Due due,Basin basin) implements Plan{public Set<calcite.world.ChunkPos> terrain(){return basin==null?Set.of():basin.terrain;}}
    private Map<Key,Plan> batch=Map.of();
    private Plan active;
    private Map<BlockPos,Circuit> daylightRows=Map.of();
    private Circuit activeDaylight,activeStation,activeHopperCircuit,activeJukebox,activeCampfire;
    private record CampfireRowPlan(Circuit circuit,LiveStockStations.CampfirePlan plan){}
    private Map<BlockPos,CampfireRowPlan> campfireRows=Map.of();
    private boolean campfireRosterProved;
    private Map<BlockPos,Circuit> jukeboxRows=Map.of();
    private LiveSavedJukeboxes jukeboxes;
    private final LiveBlockPublications jukeboxEffects=new LiveBlockPublications();
    private final StockLevelRandom levelRandom;
    private Map<BlockPos,Circuit> stationRows=Map.of();
    private Map<BlockPos,HopperPlan> hopperRows=Map.of();
    private boolean hopperRosterProved;
    private StockStationRecipes stationRecipes;
    private LiveDaylightDetectors daylight;
    private java.util.function.Supplier<PreparedOverworldEnvironment.Levels> weatherLevels=()->new PreparedOverworldEnvironment.Levels(0,0,0,0);
    void bindManagedWeather(java.util.function.Supplier<PreparedOverworldEnvironment.Levels> levels){
        if(daylight!=null)throw new IllegalStateException("private daylight weather already bound");
        weatherLevels=Objects.requireNonNull(levels);
    }
    private boolean blockPhase,fluidPhase;
    private final Set<BlockPos> expectedFizz=new HashSet<>();
    private final LiveBlockPublications buttonEffects=new LiveBlockPublications(),receiverEffects=new LiveBlockPublications(),plateEffects=new LiveBlockPublications(),bulbEffects=new LiveBlockPublications(),torchEffects=new LiveBlockPublications();
    private final java.util.function.LongSupplier buttonSoundSeeds;
    private BlockPos expectedButton;
    private boolean buttonSound,buttonPost;
    private long managedSoundCount,buttonExpectedSeed;
    private record PlateCheck(BlockPos pos,int before,int after){}
    private PlateCheck expectedPlate;
    private boolean plateWritten,platePost,plateSound,plateScheduled;
    private String plateSoundKey;
    private long plateSoundSeed;
    private record BulbSound(BlockPos pos,int before,int after,String key,long seed){}
    private final Map<BlockPos,BulbSound> bulbSoundPending=new LinkedHashMap<>();
    private final List<BulbSound> bulbSounds=new ArrayList<>();
    private record TorchCheck(BlockPos pos,int before,int after,boolean burnout){}
    private final Map<BlockPos,ArrayDeque<Long>> torchHistory=new HashMap<>();
    private TorchCheck expectedTorch;
    private boolean torchWritten,torchEvent,torchRetry;
    private static final class ReceiverSwing{
        final BlockPos pos;final int before;final boolean open,oldState;
        boolean sounded;
        ReceiverSwing(BlockPos pos,int before,boolean open,boolean oldState){this.pos=pos;this.before=before;this.open=open;this.oldState=oldState;}
    }
    private record DoorFollower(BlockPos pos,int before,int after){}
    private DoorFollower doorFollower;
    private record ReceiverSound(BlockPos pos,String key,float pitch,long seed){}
    private final Map<BlockPos,ReceiverSwing> receiverSwings=new LinkedHashMap<>();
    private final List<ReceiverSound> receiverSounds=new ArrayList<>();
    private WorldgenRandom.Legacy receiverRandom;
    ManagedScheduledBlocks(TicketedStockWorld owner,ManagedRuntimeLease lease,StockLevelRandom random,StockGameRules rules)throws IOException{
        this.owner=owner;this.lease=lease;level=owner.level();levelRandom=random;buttonSoundSeeds=buttonEffects.soundSeeds(lease.generator().dimension());
        live=new LiveSimulationHooks(owner,true,MovementShapeCatalog.builtin(),lease.generator().stockFluidFacts(),lease.ticks(),
                name->REG.blockStates().decode(new StringTag(name)),kind->kind==1||kind==2?kind:0,
                1,2,false,rules.flag("water_source_conversion"),rules.flag("lava_source_conversion"),random,new LiveFluidWorld.Effects(){
                    private IllegalStateException denied(){return new IllegalStateException("unexpected gameplay effect in private scheduled owner");}
                    public void destroyWithDrops(BlockPos pos,int limit){throw denied();}
                    public boolean displace(BlockPos pos,int next,int limit){return replaceLiquid(pos,next);}
                    public void event(BlockPos pos,int id,int data){fluidEvent(pos,id,data);}
                    public void sound(BlockPos pos,String id){throw denied();}
                    public void stockSound(BlockPos pos,String id,float volume,float pitch,int except){managedStockSound(pos,id,volume,pitch,except);}
                    public void blockChanged(BlockPos pos){throw denied();}
                },this::published);
        live.blocks().bindManagedHopperRows();
        live.bindManagedStoneButtonPosts(buttonEffects,lease.generator().dimension(),this::managedButtonPost);
        live.bindManagedPlatePosts(plateEffects,lease.generator().dimension(),this::managedPlatePost);
        live.blocks().plateEntities(this::managedPlateCount);
        live.bindManagedPoweredReceivers(receiverEffects,lease.generator().dimension(),this::managedGatePost,this::managedOldStateCandidate);
    }
    private static IOException unsupported(){return new IOException("adopted resident turn would execute unsupported due block/fluid work");}
    private int state(BlockPos pos)throws IOException{return level.block(pos).orElseThrow(ManagedScheduledBlocks::unsupported);}
    private boolean ticking(BlockPos pos){return owner.simulation().adoptedQueueReady(pos.chunk());}
    private Set<calcite.world.ChunkPos> footprint(Collection<BlockPos> cells)throws IOException{
        var ticking=new LinkedHashSet<calcite.world.ChunkPos>();
        for(var cell:cells){if(!ticking(cell))throw unsupported();ticking.add(new calcite.world.ChunkPos(cell.x()>>4,cell.z()>>4));}
        if(ticking.size()>4)throw unsupported();
        var full=new LinkedHashSet<calcite.world.ChunkPos>();
        for(var column:ticking)for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
            var at=new calcite.world.ChunkPos(column.x()+x,column.z()+z);
            if(!level.fullResident(at)||!level.available(at))throw unsupported();full.add(at);
        }
        lease.verifyAdoptedFootprint(full,ticking);return Set.copyOf(full);
    }
    private boolean liquid(int state,int fluid){return live.blocks().blockKind(state)==(fluid==1?WATER:LAVA);}
    private boolean liquid(int state){return liquid(state,1)||liquid(state,2);}
    private boolean slab(int state){return live.blocks().name(state).endsWith("_slab");}
    private boolean container(int state){
        String wet=live.blocks().prop(state,"waterlogged");if(!"false".equals(wet)&&!"true".equals(wet))return false;
        if(LiveStairShape.handles(state))return true;
        String type=live.blocks().prop(state,"type");return slab(state)&&("top".equals(type)||"bottom".equals(type));
    }
    private boolean wall(int state){
        return state==STONE||state==COBBLE||state==OBSIDIAN||slab(state)&&"double".equals(live.blocks().prop(state,"type"))&&"false".equals(live.blocks().prop(state,"waterlogged"));
    }
    private boolean interior(int state){return live.blocks().isAir(state)||liquid(state)||container(state);}
    private Basin basin(BlockPos start)throws IOException{
        if(!ticking(start))throw unsupported();
        var cells=new LinkedHashSet<BlockPos>();var shell=new LinkedHashSet<BlockPos>();var fifo=new ArrayDeque<BlockPos>();fifo.add(start);cells.add(start);
        boolean lava=false,waterloggable=false;
        while(!fifo.isEmpty()){
            var pos=fifo.removeFirst();int s=state(pos);
            if(!ticking(pos)||!interior(s))throw unsupported();
            lava|=liquid(s,2);waterloggable|=container(s);
            // Native StairBlock.updateShape also reapplies corner geometry
            // on a water neighbor update. Admit all already-canonical stock
            // stair shapes, never repair arbitrary saved geometry as a side
            // effect of a private fluid lease.
            if(LiveStairShape.handles(s)){
                String wanted=LiveStairShape.updated(s,d->level.block(d.move(pos)).orElse(-1));
                if(wanted==null||!wanted.equals(live.blocks().prop(s,"shape")))throw unsupported();
            }
            for(var dir:Direction.values()){
                var at=dir.move(pos);if(cells.contains(at)||shell.contains(at))continue;
                int there=state(at);
                if(wall(there)){shell.add(at);continue;}
                if(!interior(there)||cells.size()>=128)throw unsupported();
                cells.add(at);fifo.addLast(at);
            }
        }
        // Lava-on-waterlogged contacts have additional native effect paths;
        // they are not part of this passive structural water holder.
        if(lava&&waterloggable)throw unsupported();
        return new Basin(Set.copyOf(cells),Set.copyOf(shell),footprint(cells));
    }
    private static boolean button(int kind){return kind==STONE_BUTTON||kind==BLACKSTONE_BUTTON;}
    private static boolean trapdoor(int kind){return LiveBlockUpdates.trapdoorMaterial(REG.blockType(kind))!=null;}
    private static boolean gate(int kind){return LiveBlockUpdates.fenceGateItem(REG.blockName(REG.blockType(kind)));}
    private static boolean door(int kind){return LiveBlockUpdates.stockDoorKind(REG.blockType(kind));}
    private static boolean bulb(int kind){return LiveBlockUpdates.stockCopperBulbKind(REG.blockType(kind));}
    private static boolean receiver(int kind){return trapdoor(kind)||gate(kind)||door(kind);}
    private BlockPos oppositeHalf(BlockPos pos,int state){
        return pos.offset(0,"lower".equals(live.blocks().prop(state,"half"))?1:-1,0);
    }
    private int oppositeState(int state){
        return live.blocks().with(state,"half","lower".equals(live.blocks().prop(state,"half"))?"upper":"lower");
    }
    private static boolean plate(int kind){return LivePressurePlateSupport.handles(kind);}
    private static boolean torch(int kind){return kind==TORCH||kind==WALL_TORCH;}
    private static boolean scheduledKind(int kind){return kind==TARGET||kind==LAMP||kind==OBSERVER||kind==ROD||kind==REPEATER||kind==COMPARATOR||button(kind)||plate(kind)||torch(kind);}
    private static boolean heat(int kind){return kind==FURNACE||kind==BLAST||kind==SMOKER;}
    private static boolean station(int kind){return heat(kind)||kind==BREW;}
    private static boolean hopperStoreKind(int kind){return kind==HOPPER||kind==BARREL||kind==CHEST;}
    private static boolean campfire(int kind){return kind==CAMPFIRE||kind==SOUL_CAMPFIRE;}
    private static boolean component(int kind){return scheduledKind(kind)||campfire(kind)||hopperStoreKind(kind)||station(kind)||kind==DAYLIGHT||kind==JUKEBOX||kind==WIRE||kind==LEVER||kind==POWER||receiver(kind)||bulb(kind);}
    private Circuit circuit(BlockPos start)throws IOException{
        int startKind=live.blocks().blockKind(state(start));boolean scheduledReceivers=scheduledKind(startKind);
        var components=new LinkedHashMap<BlockPos,Integer>();var closure=new LinkedHashSet<BlockPos>();var fifo=new ArrayDeque<BlockPos>();fifo.add(start);components.put(start,startKind);
        while(!fifo.isEmpty()){
            var pos=fifo.removeFirst();int s=state(pos),kind=live.blocks().blockKind(s);
            if(!component(kind)||!ticking(pos)||"true".equals(live.blocks().prop(s,"waterlogged")))throw unsupported();
            if(bulb(kind)&&!scheduledReceivers)throw unsupported();
            if(torch(kind)){
                var facing=live.blocks().facing(s);
                if(!scheduledReceivers||kind==WALL_TORCH&&facing==null||
                        state((kind==TORCH?Direction.DOWN:facing.opposite()).move(pos))!=STONE)throw unsupported();
            }
            if(receiver(kind)){
                if(!scheduledReceivers||trapdoor(kind)&&!"false".equals(live.blocks().prop(s,"waterlogged"))||
                        gate(kind)&&!"false".equals(live.blocks().prop(s,"in_wall"))||live.blocks().facing(s)==null)throw unsupported();
                if(door(kind)){
                    var other=oppositeHalf(pos,s);
                    if(state(other)!=oppositeState(s)||state(pos.offset(0,other.y()>pos.y()?-1:-2,0))!=STONE)throw unsupported();
                }
                requireButtonDispatch(pos);
            }
            // Ordinary support and existing native state readers; no players,
            // item frames, moving supports, mod states or door/loot receivers.
            if(kind==REPEATER||kind==COMPARATOR||kind==WIRE){
                if(state(pos.offset(0,-1,0))!=STONE)throw unsupported();
                if(kind==WIRE&&!live.blocks().managedWireShape(pos,s)||kind==REPEATER&&!live.blocks().managedRepeaterLock(pos,s))throw unsupported();
                if(kind==COMPARATOR){
                    var row=live.world().blockEntity(pos).orElseThrow(ManagedScheduledBlocks::unsupported);
                    if(!new StringTag("minecraft:comparator").equals(row.children().get("id"))||!(row.children().get("OutputSignal") instanceof IntTag out)||out.value()<0||out.value()>15)throw unsupported();
                }
            }
            if(hopperStoreKind(kind)){
                var row=live.world().blockEntity(pos).orElseThrow(ManagedScheduledBlocks::unsupported);
                if(!ManagedHopperContainer.canonical(row)||!new StringTag(live.blocks().name(s)).equals(row.children().get("id"))||
                        kind==CHEST&&!"single".equals(live.blocks().prop(s,"type")))throw unsupported();
            }
            if(station(kind)&&!ManagedHeatStation.canonicalStation(live.world().blockEntity(pos).orElseThrow(ManagedScheduledBlocks::unsupported)))throw unsupported();
            if(campfire(kind)){
                var row=live.world().blockEntity(pos).orElseThrow(ManagedScheduledBlocks::unsupported);
                if(!ManagedCampfireRow.canonical(row)||!"false".equals(live.blocks().prop(s,"waterlogged")))throw unsupported();
            }
            if(kind==JUKEBOX){
                var row=live.world().blockEntity(pos).orElseThrow(ManagedScheduledBlocks::unsupported);
                if(!ManagedJukeboxRow.canonical(row)||!"true".equals(live.blocks().prop(s,"has_record"))||!live.blocks().isAir(state(pos.offset(0,1,0))))throw unsupported();
            }
            if(kind==DAYLIGHT){
                var row=live.world().blockEntity(pos).orElseThrow(ManagedScheduledBlocks::unsupported);
                if(!row.children().equals(Map.of("id",new StringTag("minecraft:daylight_detector"),"x",new IntTag(pos.x()),"y",new IntTag(pos.y()),"z",new IntTag(pos.z()))))throw unsupported();
            }
            if(plate(kind)){
                if(!scheduledReceivers||state(pos.offset(0,-1,0))!=STONE)throw unsupported();
                requireButtonDispatch(pos);
            }
            if(kind==LEVER||button(kind)){
                String face=live.blocks().prop(s,"face");var facing=live.blocks().facing(s);
                if(facing==null||face==null||state(switch(face){case "floor"->pos.offset(0,-1,0);case "ceiling"->pos.offset(0,1,0);case "wall"->facing.opposite().move(pos);default->throw unsupported();})!=STONE)throw unsupported();
            }
            // Native conductor, diode-front, wire stair and comparator reads
            // reach at most two cells from an active component. Every such
            // receiver is either passive stone/air or another proved member.
            for(int x=-2;x<=2;x++)for(int y=-2;y<=2;y++)for(int z=-2;z<=2;z++){
                var at=pos.offset(x,y,z);if(!closure.add(at))continue;int there=state(at);
                if(there==STONE||live.blocks().isAir(there))continue;
                int other=live.blocks().blockKind(there);if(!component(other))throw unsupported();
                if(!components.containsKey(at)){
                    if(components.size()>=64)throw unsupported();components.put(at,other);fifo.addLast(at);
                }
            }
        }
        // The ordinary wire owner has no proved stepped-column feedback
        // convergence. Do not admit the missing vertical propagation through
        // a newly supported torch oscillator.
        if(components.containsValue(TORCH)||components.containsValue(WALL_TORCH))
            for(var cell:components.entrySet())if(cell.getValue()==WIRE){
                int wire=state(cell.getKey());
                for(String side:List.of("north","south","east","west"))
                    if("up".equals(live.blocks().prop(wire,side)))throw unsupported();
            }
        return new Circuit(Map.copyOf(components),Set.copyOf(closure),footprint(components.keySet()));
    }
    private long ownClock()throws IOException{
        return lease.localClocks().orElseThrow(()->new IOException("managed daylight requires exact local clock"))
                .clocks().stream().filter(c->c.name().equals("minecraft:overworld")).findFirst()
                .orElseThrow(()->new IOException("managed daylight clock source absent")).totalTicks();
    }
    private long clockValue(){try{return ownClock();}catch(IOException failure){throw new UncheckedIOException(failure);}}
    private Map<BlockPos,Circuit> planDaylight(long time)throws IOException{
        if(time%20!=0)return Map.of();
        var plans=new LinkedHashMap<BlockPos,Circuit>();
        for(var column:owner.simulation().tickingNow()){
            var at=new calcite.world.ChunkPos(column.x(),column.z());var full=level.full(at).orElseThrow(ManagedScheduledBlocks::unsupported);
            if(full.document()==null||!(full.document().tag().children().get("block_entities") instanceof ListTag rows))continue;
            for(var raw:rows.elements())if(raw instanceof CompoundTag row&&new StringTag("minecraft:daylight_detector").equals(row.children().get("id"))){
                if(!(row.children().get("x") instanceof IntTag x)||!(row.children().get("y") instanceof IntTag y)||!(row.children().get("z") instanceof IntTag z))throw unsupported();
                var pos=new BlockPos(x.value(),y.value(),z.value());if(!pos.chunk().equals(column)||plans.size()>=64||plans.putIfAbsent(pos,circuit(pos))!=null)throw unsupported();
            }
        }
        if(!plans.isEmpty()){
            ownClock();
            if(daylight==null){
                var environment=lease.stockEnvironment();String type=lease.generator().dimensionType();
                daylight=new LiveDaylightDetectors(level,live.world(),live.blocks(),
                        ()->{var levels=weatherLevels.get();return environment.skyDarken(type,clockValue(),levels.rainLevel(),levels.thunderLevel());},
                        ()->{var levels=weatherLevels.get();return environment.sunAngle(type,clockValue(),levels.rainLevel(),levels.thunderLevel());});
            }
        }
        return plans;
    }
    private Map<BlockPos,Circuit> planStations()throws IOException{
        var plans=new LinkedHashMap<BlockPos,Circuit>();
        for(var column:owner.simulation().tickingNow()){
            var at=new calcite.world.ChunkPos(column.x(),column.z());var full=level.full(at).orElseThrow(ManagedScheduledBlocks::unsupported);
            if(full.document()==null||!(full.document().tag().children().get("block_entities") instanceof ListTag rows))continue;
            for(var raw:rows.elements())if(raw instanceof CompoundTag row&&row.children().get("id") instanceof StringTag name&&ManagedHeatStation.stationKind(name.value())){
                if(!ManagedHeatStation.canonicalStation(row))throw unsupported();
                var pos=new BlockPos(((IntTag)row.children().get("x")).value(),((IntTag)row.children().get("y")).value(),((IntTag)row.children().get("z")).value());
                if(!pos.chunk().equals(column)||plans.size()>=64||plans.putIfAbsent(pos,circuit(pos))!=null)throw unsupported();
                if(stationRecipes==null){stationRecipes=lease.stockStations();live.bindStations(stationRecipes);}
                validateStation(pos,row);
            }
        }
        return plans;
    }
    private void validateStation(BlockPos pos,CompoundTag row)throws IOException{
        var menu=live.stations().menu(pos).orElseThrow(ManagedScheduledBlocks::unsupported);
        if(menu.kind()==StockStationMenu.Kind.BREWING_STAND){
            if(!ManagedBrewStation.canonical(row)||menu.slot(3)!=null&&!stationRecipes.acceptsReagent(menu.slot(3)))throw unsupported();
            for(int slot=0;slot<3;slot++){
                var bottle=menu.slot(slot);if(bottle!=null&&!stationRecipes.acceptsBottle(bottle))throw unsupported();
                var recipe=stationRecipes.brewing(bottle,menu.slot(3));if(recipe!=null&&!ManagedBrewStation.plainPotion(recipe.result()))throw unsupported();
            }
            if(menu.slot(4)!=null&&calcite.wire.ScalarItemStacks.builtin().effective(menu.slot(4),calcite.wire.ScalarItemStacks.Component.BREWING_FUEL) instanceof calcite.wire.StockItemWorldData.Fuel fuel){
                var resolved=StockStationMenu.stockFuel(menu.kind()).resolve(fuel);
                if(resolved.amount()<0||resolved.amount()>1_000_000||resolved.speed()!=1f&&resolved.speed()!=2f)throw unsupported();
            }
            return;
        }
        var heat=switch(menu.kind()){
            case FURNACE->calcite.wire.StockRecipeUpdate.Heat.SMELTING;case BLAST_FURNACE->calcite.wire.StockRecipeUpdate.Heat.BLASTING;
            case SMOKER->calcite.wire.StockRecipeUpdate.Heat.SMOKING;default->throw unsupported();
        };
        var recipe=stationRecipes.cooking(heat,menu.slot(0));
        if(recipe!=null&&(recipe.result()==null||!recipe.result().patch().isEmpty()||recipe.time()<1||recipe.time()>1_000_000||menu.data()[3]<=0))throw unsupported();
        for(var entry:((CompoundTag)row.children().get("RecipesUsed")).children().entrySet())
            if(!stationRecipes.registered(entry.getKey())||recipe!=null&&recipe.id().equals(entry.getKey())&&((IntTag)entry.getValue()).value()>=1_000_000)throw unsupported();
        if(menu.slot(1)!=null&&calcite.wire.ScalarItemStacks.builtin().effective(menu.slot(1),calcite.wire.ScalarItemStacks.Component.COOKING_FUEL) instanceof calcite.wire.StockItemWorldData.Fuel fuel){
            var resolved=StockStationMenu.stockFuel(menu.kind()).resolve(fuel);
            if(resolved.amount()<0||resolved.amount()>1_000_000||resolved.speed()!=1f&&resolved.speed()!=2f)throw unsupported();
        }
    }
    private HopperPlan hopperPlan(BlockPos pos)throws IOException{
        int self=state(pos);if(live.blocks().blockKind(self)!=HOPPER||!ticking(pos))throw unsupported();
        var direction=live.blocks().facing(self);if(direction==null||direction==Direction.UP)throw unsupported();
        var rows=new LinkedHashMap<BlockPos,CompoundTag>();for(var at:List.of(pos,Direction.UP.move(pos),direction.move(pos))){
            int block=state(at);String kind=live.blocks().name(block);
            if(!ManagedHopperContainer.kind(kind)){
                int other=live.blocks().blockKind(block);
                if(at.equals(pos)||block!=STONE&&!live.blocks().isAir(block)&&(!component(other)||station(other)||hopperStoreKind(other)))throw unsupported();continue;
            }
            if(kind.equals("minecraft:chest")&&!"single".equals(live.blocks().prop(block,"type")))throw unsupported();
            var row=live.world().blockEntity(at).orElseThrow(ManagedScheduledBlocks::unsupported);
            if(!ManagedHopperContainer.canonical(row)||!new StringTag(kind).equals(row.children().get("id")))throw unsupported();
            rows.put(at,row);
        }
        // Actual bounded redstone closure around each source/receiver:
        // inventories stay in the exact row pair, comparator notifications
        // may schedule their ordinary continuation, and all possible power
        // edges remain in the same admitted native circuit.
        var circuit=circuit(pos);if(!circuit.components.keySet().containsAll(rows.keySet()))throw unsupported();
        return new HopperPlan(Map.copyOf(rows),circuit);
    }
    private Map<BlockPos,HopperPlan> planHoppers()throws IOException{
        var plans=new LinkedHashMap<BlockPos,HopperPlan>();
        for(var column:owner.simulation().tickingNow()){
            var at=new calcite.world.ChunkPos(column.x(),column.z());var full=level.full(at).orElseThrow(ManagedScheduledBlocks::unsupported);
            if(full.document()==null||!(full.document().tag().children().get("block_entities") instanceof ListTag rows))continue;
            for(var raw:rows.elements())if(raw instanceof CompoundTag row&&new StringTag("minecraft:hopper").equals(row.children().get("id"))){
                if(!ManagedHopperContainer.canonical(row))throw unsupported();
                var pos=new BlockPos(((IntTag)row.children().get("x")).value(),((IntTag)row.children().get("y")).value(),((IntTag)row.children().get("z")).value());
                if(!pos.chunk().equals(column)||plans.size()>=64||plans.putIfAbsent(pos,hopperPlan(pos))!=null)throw unsupported();
            }
        }
        if(!plans.isEmpty()&&!hopperRosterProved){
            var suction=new LinkedHashSet<BlockPos>();for(var pos:plans.keySet())
                if(live.blocks().isAir(state(pos.offset(0,1,0)))&&live.blocks().isAir(state(pos.offset(0,2,0))))suction.add(pos);
            lease.prepareHopperRoster(plans.keySet(),suction);hopperRosterProved=true;
        }
        return plans;
    }
    private Map<BlockPos,Circuit> planJukeboxes()throws IOException{
        var plans=new LinkedHashMap<BlockPos,Circuit>();
        for(var column:owner.simulation().tickingNow()){
            var full=level.full(new calcite.world.ChunkPos(column.x(),column.z())).orElseThrow(ManagedScheduledBlocks::unsupported);
            if(full.document()==null||!(full.document().tag().children().get("block_entities") instanceof ListTag rows))continue;
            for(var raw:rows.elements())if(raw instanceof CompoundTag row&&new StringTag("minecraft:jukebox").equals(row.children().get("id"))){
                if(!ManagedJukeboxRow.canonical(row))throw unsupported();
                var pos=new BlockPos(((IntTag)row.children().get("x")).value(),((IntTag)row.children().get("y")).value(),((IntTag)row.children().get("z")).value());
                if(!pos.chunk().equals(column)||plans.size()>=64||plans.putIfAbsent(pos,circuit(pos))!=null)throw unsupported();
                if(jukeboxes==null){jukeboxes=new LiveSavedJukeboxes(level,live.world(),live.blocks(),lease.stockEnvironment(),jukeboxEffects,
                        lease.generator().dimension(),levelRandom);live.blocks().jukeboxes(jukeboxes);}
                jukeboxes.admit(column);jukeboxes.managedEffect(pos,row); // actual current held row proof before the turn
            }
        }
        return plans;
    }
    /** There is no public audience in the managed realm. Still account for
     * exactly the actual native stop control or visual note, never audio. */
    private void jukeboxReceipt(BlockPos pos,int expected)throws IOException{
        var packets=jukeboxEffects.drain();
        if(packets.size()!=(expected==0?0:1))throw new IOException("unexpected managed jukebox visual/control publication");
        if(expected==0)return;var packet=packets.getFirst();
        if(!packet.dimension().equals(lease.generator().dimension())||packet.light())throw unsupported();
        if(expected==1){
            if(!(calcite.wire.PlayBlockActionPackets.readResponse(packet.body()) instanceof calcite.wire.PlayBlockActionPackets.LevelEvent event)||
                    event.kind()!=1011||event.packedPosition()!=pos.pack()||event.data()!=0||event.global())throw unsupported();
        }else {
            var note=calcite.wire.PlayParticlePackets.decode(packet.body());
            if(note.particle().type()!=calcite.wire.PlayParticlePackets.Type.NOTE||note.x()!=pos.x()+.5||note.y()!=pos.y()+(double)1.2f||note.z()!=pos.z()+.5||note.count()!=0||
                    note.yDist()!=0||note.zDist()!=0||note.xMaxSpeed()!=1||note.yMaxSpeed()!=1||note.zMaxSpeed()!=1||
                    !Set.of(0f,1f/24f,2f/24f,3f/24f).contains(note.xDist()))throw unsupported();
        }
    }
    private Map<BlockPos,CampfireRowPlan> planCampfires()throws IOException{
        if(!lease.campfireMode())return Map.of();
        var plans=new LinkedHashMap<BlockPos,CampfireRowPlan>();
        for(var column:owner.simulation().tickingNow()){
            var at=new calcite.world.ChunkPos(column.x(),column.z());var full=level.full(at).orElseThrow(ManagedScheduledBlocks::unsupported);
            if(full.document()==null||!(full.document().tag().children().get("block_entities") instanceof ListTag rows))continue;
            for(var raw:rows.elements())if(raw instanceof CompoundTag row&&new StringTag("minecraft:campfire").equals(row.children().get("id"))){
                if(!ManagedCampfireRow.canonical(row))throw unsupported();
                var pos=new BlockPos(((IntTag)row.children().get("x")).value(),((IntTag)row.children().get("y")).value(),((IntTag)row.children().get("z")).value());
                if(!pos.chunk().equals(column)||plans.size()>=64)throw unsupported();
                if(stationRecipes==null){stationRecipes=lease.stockStations();live.bindStations(stationRecipes);}
                if(plans.putIfAbsent(pos,new CampfireRowPlan(circuit(pos),live.stations().planManagedCampfire(pos,row)))!=null)throw unsupported();
            }
        }
        if(!plans.isEmpty()&&!campfireRosterProved){lease.prepareCampfireRoster();campfireRosterProved=true;}
        return plans;
    }
    void prepare(List<Due> due,long time)throws IOException{
        if(!batch.isEmpty()||active!=null||blockPhase||fluidPhase||activeDaylight!=null||activeStation!=null||activeHopperCircuit!=null||activeJukebox!=null||activeCampfire!=null||!campfireRows.isEmpty()||!jukeboxRows.isEmpty()||!daylightRows.isEmpty()||!stationRows.isEmpty()||!hopperRows.isEmpty())throw new IOException("private scheduled batch still outstanding");
        var jukeboxPlan=planJukeboxes();var campfirePlan=planCampfires();var daylightPlan=planDaylight(time);var stationPlan=planStations();var hopperPlan=planHoppers();
        var planned=new LinkedHashMap<Key,Plan>();var occupied=new HashSet<BlockPos>();var basins=new HashMap<BlockPos,Basin>();var circuits=new HashMap<BlockPos,Circuit>();
        // Verify blocks before fluids, like the actual scheduler phases. The
        // complete footprints must not overlap across different owners.
        for(boolean fluid:List.of(false,true))for(var current:due){
            if(current.fluid()!=fluid)continue;var row=current.row();int kind=row.kind();var pos=row.position();
            if(fluid){
                if(kind!=1&&kind!=2||!ticking(pos))throw unsupported();
                if(wall(state(pos))){
                    if(planned.put(new Key(true,kind,pos),new FluidPlan(current,null))!=null)throw unsupported();continue;
                }
                var chamber=basins.get(pos);
                if(chamber==null){
                    chamber=basin(pos);
                    if(chamber.cells.stream().anyMatch(occupied::contains)||chamber.boundary.stream().anyMatch(occupied::contains))throw unsupported();
                    for(var cell:chamber.cells)if(basins.putIfAbsent(cell,chamber)!=null)throw unsupported();
                }
                if(planned.put(new Key(true,kind,pos),new FluidPlan(current,chamber))!=null)throw unsupported();continue;
            }
            if(!scheduledKind(kind)||!ticking(pos)||live.blocks().blockKind(state(pos))!=kind)throw unsupported();
            if(button(kind)||plate(kind))requireButtonDispatch(pos);
            var board=circuits.get(pos);
            if(board==null){
                board=circuit(pos);if(board.closure.stream().anyMatch(occupied::contains))throw unsupported();occupied.addAll(board.closure);
                for(var cell:board.components.keySet())if(circuits.putIfAbsent(cell,board)!=null)throw unsupported();
            }
            if(!Objects.equals(board.components.get(pos),kind)||planned.put(new Key(false,kind,pos),new BlockPlan(current,board))!=null)throw unsupported();
        }
        if(planned.keySet().stream().anyMatch(key->!key.fluid&&plate(key.kind)))preparePlateRoster();
        batch=planned;daylightRows=daylightPlan;stationRows=stationPlan;hopperRows=hopperPlan;jukeboxRows=jukeboxPlan;campfireRows=campfirePlan;
    }
    private boolean replaceLiquid(BlockPos pos,int next){
        if(!(active instanceof FluidPlan plan)||plan.basin==null||!plan.basin.cells.contains(pos)||!liquid(next))throw new IllegalStateException("private fluid displacement outside exact chamber");
        try{
            // Only ordinary water/lava blocks (no drops or block
            // entities) may be replaced by the existing stock editor here.
            if(!liquid(state(pos)))throw unsupported();
            return live.world().replace(pos,next).isPresent();
        }catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    private void published(LiveChunkEditor.Edit edit){
        if(edit.block()==null)return;
        var at=calcite.world.BlockPos.unpack(edit.block().packedPosition());var pos=new BlockPos(at.x(),at.y(),at.z());int next=edit.block().stateId();
        Circuit board=active instanceof BlockPlan block?block.circuit:activeDaylight!=null?activeDaylight:activeStation!=null?activeStation:activeHopperCircuit!=null?activeHopperCircuit:activeJukebox!=null?activeJukebox:activeCampfire;
        if(board!=null){
            Integer kind=board.components.get(pos);int before=live.world().previousState();
            if(kind==null||live.blocks().blockKind(before)!=kind||live.blocks().blockKind(next)!=kind)throw new IllegalStateException("private circuit changed foreign block identity");
            if(doorFollower!=null&&!doorFollower.pos.equals(pos))throw new IllegalStateException("private door pair publication interrupted");
            if(button(kind)&&(!pos.equals(expectedButton)||!"true".equals(live.blocks().prop(before,"powered"))||!"false".equals(live.blocks().prop(next,"powered"))))
                throw new IllegalStateException("private button changed outside its actual release");
            if(plate(kind)){
                if(expectedPlate==null||plateWritten||!expectedPlate.equals(new PlateCheck(pos,before,next))||live.world().updateFlags()!=2)
                    throw new IllegalStateException("private plate changed outside its physical scheduled count");
                plateWritten=true;
            }
            List<String> mutable=torch(kind)?List.of("lit"):bulb(kind)?List.of("powered","lit"):plate(kind)?List.of(live.blocks().prop(before,"power")==null?"powered":"power"):kind==TARGET||kind==DAYLIGHT?List.of("power"):kind==LAMP||heat(kind)?List.of("lit"):kind==HOPPER?List.of("enabled"):kind==BREW?List.of("has_bottle_0","has_bottle_1","has_bottle_2"):kind==OBSERVER||kind==ROD||kind==COMPARATOR||button(kind)?List.of("powered"):
                    kind==REPEATER?List.of("powered","locked"):kind==WIRE?List.of("power","north","south","west","east"):
                    receiver(kind)?List.of("open","powered"):List.of();
            int expected=before;for(String prop:mutable)expected=live.blocks().with(expected,prop,live.blocks().prop(next,prop));
            if(expected!=next||expected==before)throw new IllegalStateException("private circuit changed unrelated block facts");
            if(receiver(kind))receiverPublished(pos,before,next,kind);
            if(bulb(kind))bulbPublished(pos,before,next);
            if(torch(kind)){
                if(expectedTorch==null||torchWritten||!expectedTorch.pos.equals(pos)||expectedTorch.before!=before||
                        expectedTorch.after!=next||live.world().updateFlags()!=3)throw new IllegalStateException("private torch changed outside its scheduled support check");
                torchWritten=true;
            }
            return;
        }
        if(active instanceof FluidPlan fluid&&fluid.basin!=null&&fluid.basin.cells.contains(pos)){
            int before=live.world().previousState();
            if((liquid(next)||live.blocks().isAir(next))&&(liquid(before)||live.blocks().isAir(before)))return;
            // FlowingFluid.placeLiquid may only install source water while
            // retaining every existing passive slab/stair state property.
            if(fluid.due.row().kind()==1&&container(before)&&"false".equals(live.blocks().prop(before,"waterlogged"))&&
                    next==live.blocks().with(before,"waterlogged","true"))return;
            // Native FlowingFluid.spreadTo turns water below lava into
            // stone; LiquidBlock.liquidChanged converts source/flowing
            // lava beside water into obsidian/cobblestone respectively.
            boolean down=next==STONE&&fluid.due.row().kind()==2&&pos.equals(Direction.DOWN.move(fluid.due.row().position()))&&liquid(before,1);
            boolean contact=liquid(before,2)&&(next==OBSIDIAN&&"0".equals(live.blocks().prop(before,"level"))||
                    next==COBBLE&&!"0".equals(live.blocks().prop(before,"level")));
            if(contact){
                boolean water=false;try{for(var dir:List.of(Direction.UP,Direction.NORTH,Direction.SOUTH,Direction.WEST,Direction.EAST))
                    if(liquid(state(dir.move(pos)),1)){water=true;break;}}catch(IOException failure){throw new UncheckedIOException(failure);}
                contact=water;
            }
            if((down||contact)&&expectedFizz.add(pos))return;
        }
        throw new IllegalStateException("unexpected private scheduled terrain publication");
    }
    private void fluidEvent(BlockPos pos,int id,int data){
        if(id==1502){
            if(expectedTorch==null||!expectedTorch.burnout||!expectedTorch.pos.equals(pos)||!torchWritten||torchEvent||data!=0)
                throw new IllegalStateException("private torch burnout outside the real off edge");
            torchEvent=true;torchEffects.levelEvent(lease.generator().dimension(),pos,id,data);return;
        }
        // Existing realm is private and has no recipients. Account for the
        // native fizz at the actual committed conversion location, never an
        // arbitrary effect and never discard a real expected conversion.
        if(!(active instanceof FluidPlan)||id!=calcite.game.FlowingFluid.LAVA_FIZZ||data!=0||!expectedFizz.remove(pos))
            throw new IllegalStateException("unexpected private liquid contact event");
    }
    void verifySchedule(boolean fluid,Tick tick){
        long delay=tick.trigger()-owner.gameTime();
        Circuit board=active instanceof BlockPlan block?block.circuit:activeDaylight!=null?activeDaylight:activeStation!=null?activeStation:activeHopperCircuit!=null?activeHopperCircuit:activeJukebox!=null?activeJukebox:activeCampfire;
        if(board!=null&&!fluid&&Objects.equals(board.components.get(tick.position()),tick.kind())){
            int kind=tick.kind(),priority=tick.priority();
            // Native checkRepeater/checkComparator, observer pulse, lamp
            // release. The actual scheduler records accepted kind/order,
            // priority and trigger; no synthesized continuation.
            if(torch(kind)&&priority==0){
                if(delay==2)return;
                if(delay==160&&expectedTorch!=null&&expectedTorch.burnout&&expectedTorch.pos.equals(tick.position())&&torchEvent&&!torchRetry){
                    torchRetry=true;return;
                }
            }
            if(plate(kind)&&expectedPlate!=null&&!plateScheduled&&expectedPlate.pos.equals(tick.position())&&platePower(expectedPlate.after)>0&&
                    priority==0&&delay==(live.blocks().prop(expectedPlate.before,"power")==null?20:10))return;
            if(kind==REPEATER&&delay>=2&&delay<=8&&(delay&1)==0&&(priority==-3||priority==-2||priority==-1)||
                    kind==COMPARATOR&&delay==2&&(priority==0||priority==-1)||kind==OBSERVER&&delay==2&&priority==0||kind==LAMP&&delay==4&&priority==0)return;
        }else if(active instanceof FluidPlan plan&&plan.basin!=null&&fluid&&tick.priority()==0&&(tick.kind()==1||tick.kind()==2)&&plan.basin.cells.contains(tick.position())&&
                (tick.kind()==1?delay==5:delay==30||delay==120))return;
        throw new IllegalStateException("unadmitted private scheduled continuation");
    }
    void acceptSchedule(boolean fluid,Tick tick,boolean loaded,boolean duplicate){
        if(!loaded)throw new IllegalStateException("private scheduled continuation lost its actual queue owner");
        if(!fluid&&plate(tick.kind())){
            if(duplicate||plateScheduled)throw new IllegalStateException("managed plate continuation was not a new native queue row");
            plateScheduled=true;
        }
        if(!duplicate)try{lease.acceptedAdoptedSchedule(fluid,tick,owner.gameTime());}catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    // BLOCK_DEACTIVATE's full native dispatch radius is already held. The
    // adopted owner admits no actor listener types; also prove the actual
    // receiver rows here rather than silently suppressing a real event.
    private void requireButtonDispatch(BlockPos pos)throws IOException{
        int radius=LiveSavedVibrations.NOTE_POST_RADIUS;
        for(int cx=(pos.x()-radius)>>4;cx<=(pos.x()+radius)>>4;cx++)for(int cz=(pos.z()-radius)>>4;cz<=(pos.z()+radius)>>4;cz++){
            var at=new calcite.world.ChunkPos(cx,cz);
            var full=level.full(at);if(!level.blocksTicking(at)||full.isEmpty()||full.orElseThrow().document()==null)throw unsupported();
            var tag=full.orElseThrow().document().tag().children().get("block_entities");
            if(tag!=null&&!(tag instanceof ListTag))throw unsupported();
            if(tag instanceof ListTag rows)for(var raw:rows.elements()){
                if(!(raw instanceof CompoundTag row)||!(row.children().get("id") instanceof StringTag id)||
                        Set.of("minecraft:sculk_sensor","minecraft:calibrated_sculk_sensor","minecraft:sculk_shrieker","minecraft:sculk_catalyst").contains(id.value()))
                    throw unsupported();
            }
        }
    }
    private long nextManagedSoundSeed(){
        long seed=buttonSoundSeeds.getAsLong();
        if(seed!=RegionCounters.mix(++managedSoundCount*RegionCounters.GOLDEN))throw new IllegalStateException("managed stock sound seed order differs");
        return seed;
    }
    private void managedStockSound(BlockPos pos,String id,float volume,float pitch,int except){
        if(id.equals("minecraft:block.copper_bulb.turn_on")||id.equals("minecraft:block.copper_bulb.turn_off")){
            managedBulbSound(pos,id,volume,pitch,except);return;
        }
        if(expectedPlate!=null&&pos.equals(expectedPlate.pos)&&id.endsWith("_pressure_plate.click_off")){
            managedPlateSound(pos,id,volume,pitch,except);return;
        }
        if(pos.equals(expectedButton)&&id.equals("minecraft:block.stone_button.click_off")){managedButtonSound(pos,id,volume,pitch,except);return;}
        var swing=receiverSwings.get(pos);
        if(swing==null||swing.sounded||receiverRandom==null||volume!=1f||except!=-1)throw new IllegalStateException("unexpected private powered receiver sound");
        int kind=live.blocks().blockKind(swing.before);
        int type=REG.blockType(kind);
        String family;
        if(door(kind))family=(switch(type){
            case 308->"iron";case 715->"cherry_wood";case 720->"bamboo_wood";case 999,1000->"nether_wood";
            case 1190,1191,1192,1193,1194,1195,1196,1197->"copper";default->"wooden";})+"_door.";
        else if(trapdoor(kind))family=LiveBlockUpdates.trapdoorMaterial(type)+"_trapdoor.";
        else family=(switch(type){case 695->"cherry_wood_";case 700->"bamboo_wood_";case 993,994->"nether_wood_";default->"";})+"fence_gate.";
        String key="minecraft:block."+family+(swing.open?"open":"close");
        float wanted=receiverRandom.nextFloat()*.1f+.9f;
        if(!key.equals(id)||Float.floatToRawIntBits(wanted)!=Float.floatToRawIntBits(pitch))throw new IllegalStateException("private receiver native sound/pitch differs");
        swing.sounded=true;
        long seed=nextManagedSoundSeed();receiverSounds.add(new ReceiverSound(pos,key,pitch,seed));
        receiverEffects.stockBlockSound(lease.generator().dimension(),pos,key,volume,pitch,seed,except);
    }
    private LiveSavedVibrations.Candidate managedOldStateCandidate(BlockPos pos,int before,boolean opened){
        if(!(active instanceof BlockPlan plan)||receiverRandom==null||doorFollower!=null||!Objects.equals(plan.circuit.components.get(pos),live.blocks().blockKind(before))||
                !(trapdoor(live.blocks().blockKind(before))||door(live.blocks().blockKind(before)))||Boolean.toString(opened).equals(live.blocks().prop(before,"open"))||
                live.world().state(pos).orElse(-1)!=before||receiverSwings.putIfAbsent(pos,new ReceiverSwing(pos,before,opened,true))!=null)
            throw new IllegalStateException("private receiver candidate not from its actual old state");
        return null; // existing native old-state source-less dispatcher follows in bound owner
    }
    private void receiverPublished(BlockPos pos,int before,int after,int kind){
        String open=live.blocks().prop(after,"open"),powered=live.blocks().prop(after,"powered");
        if(!(active instanceof BlockPlan)||receiverRandom==null||!Objects.equals(open,powered)||powered.equals(live.blocks().prop(before,"powered")))
            throw new IllegalStateException("unexpected private receiver power edge");
        if(door(kind)){
            if(live.world().updateFlags()!=2)throw new IllegalStateException("private door publication did not use native flags");
            // The ordinary editor writes both halves into the same durable
            // chunk image, then publishes the notified half followed by its
            // shape counterpart. Only the first may draw pitch or post.
            if(doorFollower!=null){
                if(!doorFollower.equals(new DoorFollower(pos,before,after))||receiverSwings.containsKey(pos))
                    throw new IllegalStateException("private door counterpart out of order");
                doorFollower=null;return;
            }
            var other=oppositeHalf(pos,before);
            if(live.world().state(other).orElse(-1)!=oppositeState(after))
                throw new IllegalStateException("private door published without its durable counterpart");
            doorFollower=new DoorFollower(other,oppositeState(before),oppositeState(after));
        }
        if(open.equals(live.blocks().prop(before,"open"))){
            if(receiverSwings.containsKey(pos))throw new IllegalStateException("silent receiver has a swing");
            return;
        }
        boolean opened=Boolean.parseBoolean(open);
        if(trapdoor(kind)||door(kind)){
            var pending=receiverSwings.remove(pos);
            // Native old-state sound/candidate precedes this committed write.
            if(pending==null||!pending.oldState||pending.before!=before||pending.open!=opened||!pending.sounded)
                throw new IllegalStateException("private receiver published before its native feedback");
        }else if(receiverSwings.putIfAbsent(pos,new ReceiverSwing(pos,before,opened,false))!=null)
            throw new IllegalStateException("private gate released a second unresolved swing");
    }
    private void managedGatePost(BlockPos pos,boolean opened){
        var pending=receiverSwings.remove(pos);int after=live.world().state(pos).orElse(-1);
        if(pending==null||pending.oldState||pending.open!=opened||!pending.sounded||after<0||live.blocks().blockKind(after)!=live.blocks().blockKind(pending.before)||
                !Boolean.toString(opened).equals(live.blocks().prop(after,"open"))||!Boolean.toString(opened).equals(live.blocks().prop(after,"powered")))
            throw new IllegalStateException("private gate posted before its native new-state sound");
        // Existing source-less new-state dispatcher follows.
    }
    private void receiverReceipt()throws IOException{
        var packets=receiverEffects.drain();
        if(doorFollower!=null||!receiverSwings.isEmpty()||packets.size()!=receiverSounds.size()||
                receiverRandom!=null&&!receiverRandom.snapshot().equals(levelRandom.snapshot()))throw unsupported();
        for(int i=0;i<packets.size();i++){
            var p=packets.get(i);var want=receiverSounds.get(i);var decoded=calcite.wire.PlaySoundPackets.decode(p.body());
            int id=calcite.wire.ScalarItemStacks.builtin().stockSoundId(want.key());
            if(!p.dimension().equals(lease.generator().dimension())||p.light()||p.except()!=-1||
                    !(decoded instanceof calcite.wire.PlaySoundPackets.At at)||!at.holder().equals(new calcite.wire.PlaySoundPackets.Registered(id))||
                    at.source()!=calcite.wire.PlaySoundPackets.Source.BLOCKS||!at.position().equals(calcite.wire.PlaySoundPackets.Position.fromBlocks(want.pos().x()+.5,want.pos().y()+.5,want.pos().z()+.5))||
                    at.volume()!=1f||Float.floatToRawIntBits(at.pitch())!=Float.floatToRawIntBits(want.pitch())||at.seed()!=want.seed())throw unsupported();
        }
        receiverRandom=null;receiverSounds.clear();
    }
    private boolean powered(int s){return "true".equals(live.blocks().prop(s,"powered"));}
    private boolean lit(int s){return "true".equals(live.blocks().prop(s,"lit"));}
    private void managedBulbSound(BlockPos pos,String key,float volume,float pitch,int except){
        int before=live.world().previousState(),after=live.world().state(pos).orElse(-1),kind=live.blocks().blockKind(before);
        String expected="minecraft:block.copper_bulb.turn_"+(lit(before)?"off":"on");
        // The authoritative physical edit precedes feedback; flags-3 outward
        // publication has not occurred yet. Only the rising edge may sound.
        if(!(active instanceof BlockPlan plan)||!bulb(kind)||!Objects.equals(plan.circuit.components.get(pos),kind)||
                after<0||powered(before)||!powered(after)||lit(before)==lit(after)||!key.equals(expected)||
                live.world().updateFlags()!=3||volume!=1f||pitch!=1f||except!=-1||bulbSoundPending.containsKey(pos))
            throw new IllegalStateException("unexpected private copper bulb sound");
        long seed=nextManagedSoundSeed();
        var sound=new BulbSound(pos,before,after,key,seed);bulbSoundPending.put(pos,sound);bulbSounds.add(sound);
        bulbEffects.stockBlockSound(lease.generator().dimension(),pos,key,volume,pitch,seed,except);
    }
    private void bulbPublished(BlockPos pos,int before,int after){
        boolean on=powered(after);
        if(!(active instanceof BlockPlan)||live.world().updateFlags()!=3||powered(before)==on||
                lit(after)!=(on?!lit(before):lit(before)))throw new IllegalStateException("private copper bulb lost its edge state");
        var sound=bulbSoundPending.remove(pos);
        if(on?(sound==null||sound.before!=before||sound.after!=after):sound!=null)
            throw new IllegalStateException("private copper bulb feedback order");
    }
    private void bulbReceipt()throws IOException{
        var packets=bulbEffects.drain();
        if(!bulbSoundPending.isEmpty()||packets.size()!=bulbSounds.size())throw unsupported();
        for(int i=0;i<packets.size();i++){
            var p=packets.get(i);var want=bulbSounds.get(i);var decoded=calcite.wire.PlaySoundPackets.decode(p.body());
            int sound=calcite.wire.ScalarItemStacks.builtin().stockSoundId(want.key());
            var pos=want.pos;
            if(!p.dimension().equals(lease.generator().dimension())||p.light()||p.except()!=-1||
                    !(decoded instanceof calcite.wire.PlaySoundPackets.At at)||!at.holder().equals(new calcite.wire.PlaySoundPackets.Registered(sound))||
                    at.source()!=calcite.wire.PlaySoundPackets.Source.BLOCKS||!at.position().equals(calcite.wire.PlaySoundPackets.Position.fromBlocks(pos.x()+.5,pos.y()+.5,pos.z()+.5))||
                    at.volume()!=1f||at.pitch()!=1f||at.seed()!=want.seed())throw unsupported();
        }
        bulbSounds.clear();
    }
    private void expectTorch(BlockPos pos,int before){
        long now=owner.gameTime();
        // Native Level's recent toggles are ephemeral (including on a
        // cold owner reopen). Forget only entries strictly older than 60.
        for(var it=torchHistory.values().iterator();it.hasNext();){
            var times=it.next();while(!times.isEmpty()&&now-times.getFirst()>60)times.removeFirst();
            if(times.isEmpty())it.remove();
        }
        boolean lit=lit(before),powered=live.blocks().managedTorchPowered(before,pos);
        var times=torchHistory.get(pos);int count=times==null?0:times.size();
        int after=before;boolean burnout=false;
        if(lit&&powered){
            after=live.blocks().with(before,"lit","false");
            torchHistory.computeIfAbsent(pos,unused->new ArrayDeque<>()).addLast(now);
            burnout=count+1>=8;
        }else if(!lit&&!powered&&count<8)after=live.blocks().with(before,"lit","true");
        expectedTorch=new TorchCheck(pos,before,after,burnout);
    }
    private void torchReceipt()throws IOException{
        var packets=torchEffects.drain();
        boolean changed=expectedTorch!=null&&expectedTorch.before!=expectedTorch.after;
        boolean burned=expectedTorch!=null&&expectedTorch.burnout;
        if(changed!=torchWritten||burned!=torchEvent||burned!=torchRetry||packets.size()!=(burned?1:0))throw unsupported();
        if(expectedTorch!=null&&live.world().state(expectedTorch.pos).orElse(-1)!=expectedTorch.after)throw unsupported();
        if(burned){
            var p=packets.getFirst();var pos=expectedTorch.pos;
            if(!p.dimension().equals(lease.generator().dimension())||p.light()||p.except()!=-1||p.radius()!=64||
                    !(calcite.wire.PlayBlockActionPackets.readResponse(p.body()) instanceof calcite.wire.PlayBlockActionPackets.LevelEvent event)||
                    event.kind()!=1502||event.packedPosition()!=pos.pack()||event.data()!=0||event.global())throw unsupported();
        }
        expectedTorch=null;torchWritten=false;torchEvent=false;torchRetry=false;
    }
    private LiveItemEntities physicalPlateRoster(){
        return owner.liveItems(lease.generator().dimension()).orElseThrow(()->new IllegalStateException("managed plate has no resident owner"));
    }
    private void preparePlateRoster()throws IOException{
        var items=physicalPlateRoster();
        for(var at:level.entityListing().keySet()){
            if(!level.fullResident(at)||!level.available(at))throw unsupported();
            items.activate(at);
        }
        // Do not equate opaque physical rows with an empty touch box.
        items.requirePrivateManagedRoots();
    }
    private boolean listed(Vec3 p){return level.entitiesListed(ChunkPos.containing(p.x(),p.z()));}
    private int managedPlateCount(Aabb box,boolean livingOnly){
        var items=physicalPlateRoster();
        if(!items.loadedColumns().containsAll(level.entityListing().keySet()))
            throw new IllegalStateException("managed plate resident listing changed after preflight");
        int count=items.plateResidentCount(box,level::entitiesListed);
        if(!livingOnly){
            for(var item:items.views()){
                var p=item.position();
                if(listed(p)&&box.intersects(new Aabb(p.x()-.125,p.y(),p.z()-.125,p.x()+.125,p.y()+.25,p.z()+.125)))count++;
            }
            for(var orb:items.orbViews()){
                var p=orb.position();
                if(listed(p)&&box.intersects(new Aabb(p.x()-.25,p.y(),p.z()-.25,p.x()+.25,p.y()+calcite.game.ExperienceOrb.HEIGHT,p.z()+.25)))count++;
            }
        }
        return count;
    }
    private int platePower(int s){
        var power=live.blocks().prop(s,"power");
        return power==null?("true".equals(live.blocks().prop(s,"powered"))?15:0):Integer.parseInt(power);
    }
    private void expectPlate(BlockPos pos,int before){
        int old=platePower(before);if(old==0)return; // native stale unpressed scheduled row
        var name=live.blocks().name(before);
        boolean livingOnly=name.equals("minecraft:stone_pressure_plate")||name.equals("minecraft:polished_blackstone_pressure_plate");
        var box=new Aabb(pos.x()+.0625,pos.y(),pos.z()+.0625,pos.x()+.9375,pos.y()+.25,pos.z()+.9375);
        int count=managedPlateCount(box,livingOnly);
        int weight=name.equals("minecraft:light_weighted_pressure_plate")?15:name.equals("minecraft:heavy_weighted_pressure_plate")?150:0;
        int power=weight==0?(count>0?15:0):(int)Math.ceil((float)Math.min(count,weight)/weight*15F);
        expectedPlate=new PlateCheck(pos,before,weight==0?live.blocks().with(before,"powered",Boolean.toString(power>0)):live.blocks().with(before,"power",Integer.toString(power)));
        if(power==0){
            String material=switch(REG.blockType(before)){
                case 307,1038->"stone";case 309,310,311,312,313,315,316,317,318->"wooden";case 314->"cherry_wood";
                case 319->"bamboo_wood";case 528,529->"metal";case 987,988->"nether_wood";
                default->throw new IllegalStateException("unknown native pressure plate sound");};
            plateSoundKey="minecraft:block."+material+"_pressure_plate.click_off";
        }
    }
    private void managedPlateSound(BlockPos pos,String id,float volume,float pitch,int except){
        if(!plateWritten||plateSound||platePost||!id.equals(plateSoundKey)||volume!=1f||pitch!=1f||except!=-1)
            throw new IllegalStateException("unexpected private plate release sound");
        plateSound=true;plateSoundSeed=nextManagedSoundSeed();
        plateEffects.stockBlockSound(lease.generator().dimension(),pos,id,volume,pitch,plateSoundSeed,except);
    }
    private void managedPlatePost(BlockPos pos){
        if(expectedPlate==null||!pos.equals(expectedPlate.pos)||!plateSound||platePost||
                live.world().state(pos).orElse(-1)!=expectedPlate.after||platePower(expectedPlate.after)!=0)
            throw new IllegalStateException("private pressure plate event before actual release");
        platePost=true;
    }
    private void plateReceipt()throws IOException{
        var packets=plateEffects.drain();
        boolean changed=expectedPlate!=null&&expectedPlate.before!=expectedPlate.after;
        boolean released=expectedPlate!=null&&platePower(expectedPlate.after)==0;
        boolean scheduled=expectedPlate!=null&&!released;
        if(changed!=plateWritten||scheduled!=plateScheduled||released!=plateSound||released!=platePost||packets.size()!=(released?1:0))throw unsupported();
        if(expectedPlate!=null&&live.world().state(expectedPlate.pos).orElse(-1)!=expectedPlate.after)throw unsupported();
        if(released){
            var p=packets.getFirst();var decoded=calcite.wire.PlaySoundPackets.decode(p.body());
            int sound=calcite.wire.ScalarItemStacks.builtin().stockSoundId(plateSoundKey);
            var pos=expectedPlate.pos;
            if(!p.dimension().equals(lease.generator().dimension())||p.light()||p.except()!=-1||
                    !(decoded instanceof calcite.wire.PlaySoundPackets.At at)||!at.holder().equals(new calcite.wire.PlaySoundPackets.Registered(sound))||
                    at.source()!=calcite.wire.PlaySoundPackets.Source.BLOCKS||!at.position().equals(calcite.wire.PlaySoundPackets.Position.fromBlocks(pos.x()+.5,pos.y()+.5,pos.z()+.5))||
                    at.volume()!=1f||at.pitch()!=1f||at.seed()!=plateSoundSeed)throw unsupported();
        }
        expectedPlate=null;plateWritten=false;plateScheduled=false;plateSound=false;platePost=false;plateSoundKey=null;
    }
    private void managedButtonSound(BlockPos pos,String id,float volume,float pitch,int except){
        if(!pos.equals(expectedButton)||buttonSound||buttonPost||!id.equals("minecraft:block.stone_button.click_off")||volume!=1f||pitch!=1f||except!=-1)
            throw new IllegalStateException("unexpected private button sound");
        buttonSound=true;
        buttonExpectedSeed=nextManagedSoundSeed();buttonEffects.stockBlockSound(lease.generator().dimension(),pos,id,volume,pitch,buttonExpectedSeed,except);
    }
    private void managedButtonPost(BlockPos pos){
        if(!pos.equals(expectedButton)||!buttonSound||buttonPost||!"false".equals(live.blocks().prop(live.world().state(pos).orElseThrow(),"powered")))
            throw new IllegalStateException("unexpected private BLOCK_DEACTIVATE post");
        buttonPost=true; // actual existing saved-event dispatcher follows
    }
    private void buttonReceipt()throws IOException{
        var packets=buttonEffects.drain();
        if(expectedButton==null){
            if(buttonSound||buttonPost||!packets.isEmpty())throw unsupported();return;
        }
        if(!buttonSound||!buttonPost||packets.size()!=1)throw unsupported();
        var p=packets.getFirst();var decoded=calcite.wire.PlaySoundPackets.decode(p.body());
        int sound=calcite.wire.ScalarItemStacks.builtin().stockSoundId("minecraft:block.stone_button.click_off");
        if(!p.dimension().equals(lease.generator().dimension())||p.light()||p.except()!=-1||
                !(decoded instanceof calcite.wire.PlaySoundPackets.At at)||!at.holder().equals(new calcite.wire.PlaySoundPackets.Registered(sound))||
                at.source()!=calcite.wire.PlaySoundPackets.Source.BLOCKS||!at.position().equals(calcite.wire.PlaySoundPackets.Position.fromBlocks(expectedButton.x()+.5,expectedButton.y()+.5,expectedButton.z()+.5))||
                at.volume()!=1f||at.pitch()!=1f||at.seed()!=buttonExpectedSeed)throw unsupported();
        expectedButton=null;buttonSound=false;buttonPost=false;
    }
    private void callback(boolean fluid,Owned owned){
        var tick=owned.tick();var key=new Key(fluid,tick.kind(),tick.position());var plan=batch.get(key);
        if(plan==null||active!=null||tick.trigger()!=owner.gameTime()||tick.priority()!=plan.due().row().priority())throw new IllegalStateException("unadmitted private scheduled callback");
        try{
            if(fluid?!fluidPhase:!blockPhase){lease.beginAdoptedPhase(fluid,owner.gameTime());if(fluid)fluidPhase=true;else blockPhase=true;}
            active=plan;if(!expectedFizz.isEmpty())throw new IOException("previous native fluid conversion still outstanding");lease.beginAdoptedCallback(plan.due(),plan.terrain(),owner.gameTime());
            if(plan instanceof BlockPlan block){
                if(!Objects.equals(block.circuit.components.get(tick.position()),live.blocks().blockKind(state(tick.position()))))throw unsupported();
                if(expectedTorch!=null||torchWritten||torchEvent||torchRetry||!bulbSoundPending.isEmpty()||!bulbSounds.isEmpty()||expectedPlate!=null||plateWritten||plateScheduled||plateSound||platePost||expectedButton!=null||buttonSound||buttonPost||receiverRandom!=null||doorFollower!=null||!receiverSwings.isEmpty()||!receiverSounds.isEmpty())throw unsupported();
                if(block.circuit.components.values().stream().anyMatch(kind->receiver(kind)||bulb(kind)||torch(kind)))receiverRandom=WorldgenRandom.Legacy.fromState(levelRandom.snapshot());
                if(button(tick.kind())&&"true".equals(live.blocks().prop(state(tick.position()),"powered")))expectedButton=tick.position();
                if(plate(tick.kind()))expectPlate(tick.position(),state(tick.position()));
                if(torch(tick.kind()))expectTorch(tick.position(),state(tick.position()));
                live.block(owned);torchReceipt();plateReceipt();buttonReceipt();receiverReceipt();bulbReceipt();
            }else {live.fluid(owned);if(!expectedFizz.isEmpty())throw new IOException("native liquid conversion event missing");}
            lease.completedAdoptedCallback(plan.due(),owner.gameTime());batch.remove(key);
        }catch(IOException failure){throw new UncheckedIOException(failure);}
        finally{active=null;}
    }
    @Override public void block(Owned owned){callback(false,owned);}
    @Override public void fluid(Owned owned){callback(true,owned);}
    void completedTurn()throws IOException{
        if(!batch.isEmpty()||active!=null||activeDaylight!=null||activeStation!=null||activeHopperCircuit!=null||activeJukebox!=null||activeCampfire!=null||!campfireRows.isEmpty()||!jukeboxRows.isEmpty()||!daylightRows.isEmpty()||!stationRows.isEmpty()||!hopperRows.isEmpty()||!expectedFizz.isEmpty()||expectedTorch!=null||torchWritten||torchEvent||torchRetry||!bulbSoundPending.isEmpty()||!bulbSounds.isEmpty()||expectedPlate!=null||plateWritten||plateScheduled||plateSound||platePost||expectedButton!=null||buttonSound||buttonPost||receiverRandom!=null||doorFollower!=null||!receiverSwings.isEmpty()||!receiverSounds.isEmpty())throw new IOException("private managed scheduled batch did not fully execute");
        blockPhase=false;fluidPhase=false;
    }
    @Override public void blockEntities(Set<BlockPos.ChunkPos> columns)throws IOException{
        if(daylightRows.isEmpty()&&stationRows.isEmpty()&&hopperRows.isEmpty()&&jukeboxRows.isEmpty()&&campfireRows.isEmpty())return;
        if(active!=null||activeDaylight!=null||activeStation!=null||activeHopperCircuit!=null||activeJukebox!=null||activeCampfire!=null||!batch.isEmpty())throw unsupported();
        var turn=daylightRows.isEmpty()?null:daylight.begin(owner.gameTime());if(!daylightRows.isEmpty()&&turn==null)throw unsupported();
        // The actual ordinary row traversal order shared by environmental
        // detectors and station inventories. Each row has its own before-image
        // and exact terrain permit; no synthetic scheduled callbacks.
        for(var column:columns){
            var at=new calcite.world.ChunkPos(column.x(),column.z());var full=level.full(at).orElse(null);
            if(full==null||full.document()==null||!(full.document().tag().children().get("block_entities") instanceof ListTag rows))continue;
            for(var raw:rows.elements())if(raw instanceof CompoundTag row&&row.children().get("id") instanceof StringTag kind){
                boolean detector=turn!=null&&kind.value().equals("minecraft:daylight_detector"),station=ManagedHeatStation.stationKind(kind.value()),hopper=kind.value().equals("minecraft:hopper"),jukebox=kind.value().equals("minecraft:jukebox"),campfire=kind.value().equals("minecraft:campfire");
                if(!detector&&!station&&!hopper&&!jukebox&&!campfire)continue;
                var pos=new BlockPos(((IntTag)row.children().get("x")).value(),((IntTag)row.children().get("y")).value(),((IntTag)row.children().get("z")).value());
                if(campfire){
                    var prior=campfireRows.get(pos);var now=circuit(pos);
                    var plan=live.stations().planManagedCampfire(pos,row);
                    if(prior==null||!prior.circuit.components.equals(now.components)||!prior.circuit.terrain.equals(now.terrain)||!prior.plan.equals(plan))throw unsupported();
                    LiveItemEntities.BlockDrops drops=null;
                    if(!plan.outputs().isEmpty()){
                        drops=owner.liveItems(lease.generator().dimension()).orElseThrow(ManagedScheduledBlocks::unsupported)
                                .prepareManagedCampfireSpills(pos,plan.outputs(),levelRandom).orElseThrow(ManagedScheduledBlocks::unsupported);
                    }
                    var names=plan.outputs().stream().map(item->StockItemData.name(item.item())).toList();
                    activeCampfire=now;try{
                        lease.beginAdoptedCampfire(pos,row,plan.after(),now.terrain,names,drops==null?List.of():drops.managedSpillRows(),owner.gameTime());
                        live.stations().commitManagedCampfire(pos,plan,drops==null?()->{}:drops::commit);
                        lease.completedAdoptedCampfire(pos,owner.gameTime());campfireRows.remove(pos);
                    }finally{activeCampfire=null;}continue;
                }
                if(jukebox){
                    var prior=jukeboxRows.get(pos);var now=circuit(pos);
                    if(prior==null||!prior.components.equals(now.components)||!prior.terrain.equals(now.terrain))throw unsupported();
                    int expected=jukeboxes.managedEffect(pos,row);activeJukebox=now;try{
                        lease.beginAdoptedJukebox(pos,row,now.terrain,owner.gameTime());
                        if(!jukeboxes.tickRow(column,row))throw unsupported();jukeboxReceipt(pos,expected);
                        lease.completedAdoptedJukebox(pos,owner.gameTime());jukeboxRows.remove(pos);
                    }finally{activeJukebox=null;}continue;
                }
                if(hopper){
                    // A prior row may have transferred into this hopper in
                    // the same actual native traversal. Re-read the current
                    // exact source rows, never replay the stale saved image.
                    var prior=hopperRows.get(pos);var now=hopperPlan(pos);
                    if(prior==null||!prior.rows.keySet().equals(now.rows.keySet())||!prior.circuit.components.equals(now.circuit.components)||!prior.circuit.terrain.equals(now.circuit.terrain))throw unsupported();
                    var source=lease.hopperItemSource(pos);
                    var items=owner.liveItems(lease.generator().dimension()).orElseThrow(ManagedScheduledBlocks::unsupported);
                    items.verifyManagedHopperReach(pos,source);
                    LiveItemEntities.ManagedHopperItem suction=null;
                    if(source.isPresent()){
                        if(!live.blocks().isAir(state(pos.offset(0,1,0)))||!live.blocks().isAir(state(pos.offset(0,2,0))))throw unsupported();
                        suction=items.prepareManagedHopperItem(source.orElseThrow());
                    }
                    activeHopperCircuit=now.circuit;try{
                        lease.beginAdoptedHopper(pos,now.rows,now.circuit.terrain,owner.gameTime());
                        live.blocks().tickManagedHopper(pos,state(pos),now.rows.keySet(),suction,lease);
                        lease.completedAdoptedHopper(pos,owner.gameTime());hopperRows.remove(pos);
                    }finally{activeHopperCircuit=null;}continue;
                }
                var prior=(station?stationRows:daylightRows).get(pos);if(prior==null)throw unsupported();
                var now=circuit(pos);if(!prior.components.equals(now.components)||!prior.terrain.equals(now.terrain))throw unsupported();
                if(station){
                    validateStation(pos,row);activeStation=now;try{
                        lease.beginAdoptedStation(pos,row,now.terrain,owner.gameTime());
                        live.stations().tickManagedStation(pos,row);
                        lease.completedAdoptedStation(pos,owner.gameTime());stationRows.remove(pos);
                    }finally{activeStation=null;}
                }else{
                    activeDaylight=now;try{
                        lease.beginAdoptedDaylight(pos,now.terrain,owner.gameTime());
                        if(!turn.tickRow(column,row))throw unsupported();
                        lease.completedAdoptedDaylight(pos,owner.gameTime());daylightRows.remove(pos);
                    }finally{activeDaylight=null;}
                }
            }
        }
        if(!daylightRows.isEmpty()||!stationRows.isEmpty()||!hopperRows.isEmpty()||!jukeboxRows.isEmpty()||!campfireRows.isEmpty())throw unsupported();
    }
    @Override public void beginTick()throws IOException{live.beginTick();}
    @Override public void beforeUnpack(BlockPos.ChunkPos at){
        try{lease.adoptedUnpack(at,owner.gameTime());}catch(IOException failure){lease.fence();throw new UncheckedIOException(failure);}
    }
    @Override public void save(BlockPos.ChunkPos at,SavedChunkTicks.Queues queues,long time)throws IOException{
        live.world().flush();lease.stageAdoptedQueues(at,queues,time);
    }
    @Override public void unavailable(calcite.world.ChunkPos at,IOException failure){throw new UncheckedIOException(failure);}
}
