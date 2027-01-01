package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.AuthoritativeMovement;
import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.PlayerBlockUse;
import calcite.game.PlayDiggingBinding;
import calcite.game.Vec3;
import calcite.wire.PlayBlockUsePackets;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.ScalarItemStacks.Change;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.NumberValue;
import calcite.game.Aabb;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

/** Stock dry-air gate placement through actual item use, physical block and player saves. */
public final class StockGatePlacementTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final String DIM="minecraft:overworld";


    private static final int COUNT=13,OCCUPIED=13,PROBE=14;
    private static final Map<BlockPos,Integer> INITIAL=new HashMap<>();
    private record Gate(int block,String name){}
    private static final List<Gate> GATES=loadGates();
    private static List<Gate> loadGates(){
        try(var in=StockGatePlacementTest.class.getResourceAsStream("stock-fence-gate.tsv")){
            if(in==null)throw new AssertionError("source holder fixture");
            var rows=new ArrayList<Gate>();
            for(var line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).lines().toList()){
                var f=line.split("\t");
                rows.add(new Gate(Integer.parseInt(f[0]),"minecraft:"+f[1]));
            }
            if(rows.size()!=COUNT)throw new AssertionError(rows);
            return List.copyOf(rows);
        }catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    private static final List<String> WALLS=loadWalls();
    private static List<String> loadWalls(){
        try(var in=StockGatePlacementTest.class.getResourceAsStream("stock-gate-wall-tag.txt")){
            if(in==null)throw new AssertionError("source walls tag");
            var rows=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).lines().toList();
            if(rows.size()!=37)throw new AssertionError(rows);
            return rows;
        }catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    private static final String[] HORIZONTAL={"south","west","north","east"};
    private static final float[] YAW={0,90,180,270,-45,-135,45,135,Math.nextDown(45f),
            Math.nextUp(-45f),-270,720,-720};
    private static final int[] LOOK={0,1,2,3,0,3,1,2,0,0,1,0,0};
    private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    private static final int POWER=R.blockStates().decode(new StringTag("minecraft:redstone_block"));
    static {
        for(int i=0;i<COUNT;i++){
            var g=GATES.get(i);check(R.blockName(g.block).equals(g.name),"pinned gate type");
            var p=pos(i);INITIAL.put(p.offset(0,-1,0),powered(i)?POWER:STONE);
            if(i%3!=0){
                // One actual wall. Parallel-axis placement must leave in_wall false.
                boolean east=LOOK[i]%2==0;
                if(i%3==2)east=!east;
                // Use negative side for z-direction walls to avoid adjacent fixture cells.
                var wall=east?p.offset(1,0,0):p.offset(0,0,-1);
                INITIAL.put(wall,R.blockStates().decode(new StringTag(WALLS.get(i))));
            }
        }
        INITIAL.put(pos(OCCUPIED),STONE);INITIAL.put(pos(OCCUPIED).offset(0,-1,0),STONE);
        INITIAL.put(pos(PROBE).offset(0,-1,0),STONE);
    }
    private static BlockPos pos(int i){return new BlockPos(2+(i%5)*3,6,2+(i/5)*3);}
    private static int slot(BlockPos p){for(int i=0;i<COUNT;i++)if(pos(i).equals(p))return i;return -1;}
    private static boolean powered(int i){return i%4==1||i%4==2;}
    private static boolean inWall(int i){return i%3==1;}
    private static int gate(int i){
        var props=new CompoundTag(Map.of("facing",new StringTag(HORIZONTAL[LOOK[i]]),
                "in_wall",new StringTag(Boolean.toString(inWall(i))),
                "powered",new StringTag(Boolean.toString(powered(i))),
                "open",new StringTag(Boolean.toString(powered(i)))));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(GATES.get(i).name),"properties",props)));
    }
    private static Stack stack(int i){return new Stack(StockItemData.id(GATES.get(i).name),2,List.of());}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static AuthoritativeMovement.Snapshot motion(int i,Mode mode){
        var p=pos(i);var at=new Vec3(p.x()+.5,p.y(),p.z()-.5);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(at,zero,true,false,false,false,null,false);
        return new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(i<COUNT?YAW[i]:0,0),
                new AuthoritativeMovement.Profile(mode,AuthoritativeMovement.Abilities.SURVIVAL,
                        AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER),
                at,at,zero,0,0,0,false,0,true,false);
    }
    private static void use(LiveBlockUseIngress input,int i,int seq,float hitY)throws IOException{
        var support=pos(i).offset(0,-1,0);
        input.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,support.pack(),
                PlayerBlockUse.Face.UP.ordinal(),.5f,hitY,.5f,false,false,seq)),ignored->{},CENTER::equals);
        var acks=new ArrayList<byte[]>();input.beginTick(acks::add);
        check(acks.size()==1&&Arrays.equals(acks.getFirst(),PlayDiggingBinding.ack(seq)),"sequence acknowledged");
    }
    private record Edit(int slot,int flags,int state){}
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("stock-gate-placement");var disk=new Columns(dir);var age=new AtomicLong();
        var files=new PlayerSaveFiles(dir.resolve("players/data"),java.time.Clock.systemUTC());var player=new UUID(0,73);
        var prior=new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION)));
        int consumed=0;
        try{
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                var edits=new ArrayList<Edit>();var placed=new ArrayList<String>();var decisions=new ArrayList<Integer>();
                var random=new RandomGenerator(){
                    public long nextLong(){throw new AssertionError("no gameplay long draw");}
                    public float nextFloat(){throw new AssertionError("placement is not a swing");}
                };
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("block tick");}
                                public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError("fluid tick");}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;
                        var q=calcite.world.BlockPos.unpack(e.block().packedPosition());
                        int i=slot(new BlockPos(q.x(),q.y(),q.z()));
                        if(i>=0)edits.add(new Edit(i,wref[0].updateFlags(),e.block().stateId()));
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){throw new AssertionError();}
                        public void sound(BlockPos p,String id){throw new AssertionError("unexpected direct sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError();}
                        public void stockSound(BlockPos p,String id,float volume,float pitch,int except){
                            throw new AssertionError("placement must not swing");
                        }
                    },random,1,2,false,false,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                    bref[0]=blocks;sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    for(int i=0;i<COUNT;i++)check(world.state(pos(i)).orElseThrow()==(pass==0?0:gate(i)),"physical gate reopen "+i);
                    if(pass==1){
                        var saved=files.load(player).orElseThrow().data();
                        var reopened=new StockPlayInventoryOwner(saved,0,()->true);
                        check(reopened.held().equals(new Stack(stack(12).item(),1,List.of())),"cold player data");
                        continue;
                    }
                    var motion=new AtomicReference<>(motion(0,Mode.SURVIVAL));var protectedAt=new AtomicBoolean();
                    var blockedCube=new AtomicBoolean();var blockedUpper=new AtomicBoolean();var blockedPlugin=new AtomicBoolean();
                    var inventory=new StockPlayInventoryOwner(null,0,()->true);var stats=new PlayerStatistics(true);inventory.bindStatistics(stats);
                    var input=new LiveBlockUseIngress(world,blocks,inventory,motion::get,()->false,0,32,
                            p->true,p->protectedAt.get(),box->!blockedCube.get()&&(!blockedUpper.get()||box.maxY()<=pos(0).y()+1),
                            hand->{},null,false,MovementShapeCatalog.builtin(),player);
                    input.withPlayerEntity(73);input.onPlaced(state->placed.add(state));
                    input.withPlacement((at,against,s)->{
                        check(against.equals(at.offset(0,-1,0)),"normal placement against");
                        decisions.add(s);return new PreparedCohortService.PlacementDecision(s,blockedPlugin.get());
                    });
                    int sequence=1;inventory.inventory().setMenuSlot(36,stack(0));
                    protectedAt.set(true);use(input,0,sequence++,1);protectedAt.set(false);
                    motion.set(motion(0,Mode.SPECTATOR));use(input,0,sequence++,1);
                    motion.set(motion(0,Mode.ADVENTURE));use(input,0,sequence++,1);
                    motion.set(motion(0,Mode.SURVIVAL));
                    use(input,0,sequence++,.25f);
                    blockedCube.set(true);use(input,0,sequence++,1);blockedCube.set(false);
                    blockedUpper.set(true);use(input,0,sequence++,1);blockedUpper.set(false);
                    check(decisions.isEmpty(),"upper collision gate refused before plugin "+decisions);
                    blockedPlugin.set(true);use(input,0,sequence++,1);blockedPlugin.set(false);
                    check(decisions.equals(List.of(gate(0))),"plugin refusal saw source state");
                    motion.set(motion(OCCUPIED,Mode.SURVIVAL));use(input,OCCUPIED,sequence++,1);
                    motion.set(motion(0,Mode.SURVIVAL));
                    var patched=new Stack(stack(0).item(),2,List.of(new Change(Component.MAX_STACK_SIZE,new NumberValue(16))));
                    inventory.inventory().setMenuSlot(36,patched);use(input,0,sequence++,1);
                    check(inventory.held().equals(patched),"patch not lost");
                    check(edits.isEmpty()&&placed.isEmpty()&&stats.value("minecraft:used",GATES.get(0).name)==0,"nine genuine refusals");
                    // Every authenticated wall tag member, in both perpendicular axes, is
                    // consulted on an actual held column before item placement.
                    var probe=pos(PROBE);var east=probe.offset(1,0,0);var north=probe.offset(0,0,-1);
                    for(String wall:WALLS){
                        int s=R.blockStates().decode(new StringTag(wall));
                        check(world.replace(east,s,3).isPresent(),"wall source east");
                        int facing=blocks.redstonePlacement(GATES.get(0).name,probe,PlayerBlockUse.Face.UP,0).orElseThrow();
                        check("true".equals(blocks.prop(facing,"in_wall")),"east wall on S/N "+wall);
                        facing=blocks.redstonePlacement(GATES.get(0).name,probe,PlayerBlockUse.Face.UP,90).orElseThrow();
                        check("false".equals(blocks.prop(facing,"in_wall")),"parallel east wall "+wall);
                        world.replace(east,0,3);
                        check(world.replace(north,s,3).isPresent(),"wall source north");
                        facing=blocks.redstonePlacement(GATES.get(0).name,probe,PlayerBlockUse.Face.UP,90).orElseThrow();
                        check("true".equals(blocks.prop(facing,"in_wall")),"north wall on W/E "+wall);
                        facing=blocks.redstonePlacement(GATES.get(0).name,probe,PlayerBlockUse.Face.UP,0).orElseThrow();
                        check("false".equals(blocks.prop(facing,"in_wall")),"parallel north wall "+wall);
                        world.replace(north,0,3);
                    }
                    for(int i=0;i<COUNT;i++){
                        var mode=i%5==0?Mode.CREATIVE:Mode.SURVIVAL;motion.set(motion(i,mode));
                        var held=stack(i);inventory.inventory().setMenuSlot(36,held);
                        files.save(player,files.stockInventory().write(prior,inventory.inventory(),0));
                        use(input,i,sequence++,1);
                        int count=mode==Mode.CREATIVE?2:1;
                        if(count==1)consumed++;
                        check(inventory.held().equals(new Stack(held.item(),count,List.of())),"exact consumed/creative retained "+i);
                        check(world.state(pos(i)).orElseThrow()==gate(i),"source state "+i+" got "+R.commandText(world.state(pos(i)).orElseThrow()));
                        check(edits.getLast().equals(new Edit(i,3,gate(i))),"actual placement flags "+i);
                        check(stats.value("minecraft:used",GATES.get(i).name)==1,"one use stat");
                        check(placed.getLast().equals(R.commandText(gate(i)))&&decisions.getLast()==gate(i),"same accepted source state through plugin");
                        files.save(player,files.stockInventory().write(prior,inventory.inventory(),0));
                        var saved=PlayerSaveFiles.readOnly(dir.resolve("players/data")).load(player).orElseThrow().data();
                        check(files.stockInventory().restore(saved).menuSlot(36).equals(inventory.held()),"physical player inventory receipt "+i);
                    }
                    check(edits.size()==COUNT&&placed.size()==COUNT&&decisions.size()==COUNT+1,"one placement per admitted use");
                }
                var doc=disk.read(CENTER).orElseThrow();var saved=TICKS.read(CENTER,doc.tag());
                check(saved.blocks().isEmpty()&&saved.fluids().isEmpty(),"no invented ticks");
            }
        }finally{try(var fs=Files.walk(dir)){for(var f:fs.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("13 stock gates placed: "+consumed+" survival items consumed, 3 creative retained, 13 used stats/playerdata receipts, 148 wall tag projections, 9 refusals, Anvil and player reopen");
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;
        Columns(Path dir){this.dir=dir;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}
            catch(NoSuchFileException missing){return Optional.empty();}
        }
        void write(ChunkNbtDocument doc)throws IOException{
            var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);
            if(doc==null){
                doc=ChunkNbtDocument.createFull(p,0);
                for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(CENTER)&&y==0)INITIAL.forEach((at,s)->palette.set(at.x(),at.y(),at.z(),s));
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));
                doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{
            check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical owner compare and save");
            write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean ok){throw new AssertionError("unexpected generation");}
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return true;}
    }
}
