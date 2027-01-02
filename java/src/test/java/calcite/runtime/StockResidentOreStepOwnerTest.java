package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ScheduledBlockTicks;
import calcite.game.ChunkTickets;
import calcite.game.FlowingFluid.Direction;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import static calcite.runtime.StockAnimalStepOwnerTest.*;
import static calcite.runtime.StockSavedSlimeOwnerTest.eq;
import static calcite.runtime.StockSavedSlimeOwnerTest.vec;

/** Pinned native interact_ore masks and actual held resident -> deferred terrain edit. */
public final class StockResidentOreStepOwnerTest {
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final BlockPos ORE=new BlockPos(8,63,8);
    private static final Vec3 FEET=new Vec3(8.5,64,8.5);
    private static final UUID ID=new UUID(41925,1);
    private static int state(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static int ore(String kind,boolean lit){return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+kind),
            "properties",new CompoundTag(Map.of("lit",new StringTag(Boolean.toString(lit)))))));}
    private static final int[] ORES={ore("redstone_ore",false),ore("redstone_ore",true),ore("deepslate_redstone_ore",false),ore("deepslate_redstone_ore",true)};
    private static final int AIR=state("air"),STONE=state("stone"),GLASS=state("glass");
    private record Native(int ore,int mask,long seed,long after,int next,int flags,int writes){}
    private static Native row(String s){var r=s.split("\\|");return new Native(Integer.parseInt(r[0]),Integer.parseInt(r[1]),Long.parseLong(r[2]),Long.parseLong(r[3]),Integer.parseInt(r[4]),Integer.parseInt(r[5]),Integer.parseInt(r[6]));}
    private static int neighbor(int mask,Direction d){return (mask&(1<<d.ordinal()))!=0?STONE:d==Direction.UP?AIR:d==Direction.WEST?GLASS:AIR;}
    private static void masks(List<Native> rows){
        eq(rows.size(),256);eq(StockOreStep.solidRender(STONE),true);eq(StockOreStep.solidRender(GLASS),false);
        eq(StockOreStep.solidRender(AIR),false);for(int sid:ORES)eq(StockOreStep.solidRender(sid),true);
        for(var r:rows){
            var reads=new ArrayList<BlockPos>();
            var cut=Objects.requireNonNull(StockOreStep.observe(ORE,ORES[r.ore],at->{reads.add(at);
                for(var d:Direction.values())if(d.move(ORE).equals(at))return OptionalInt.of(neighbor(r.mask,d));
                throw new AssertionError("unexpected neighbor");}));
            eq(reads,Arrays.stream(Direction.values()).map(d->d.move(ORE)).toList());
            eq(cut.exposed(),(~r.mask)&63);eq(cut.after(),ORES[r.next]);
            var rng=new StockLevelRandom(r.seed);StockOreStep.draw(cut,()->{rng.nextFloat();rng.nextFloat();});
            eq(rng.snapshot().seed(),r.after);eq(cut.before()==cut.after()?0:1,r.writes);eq(cut.before()==cut.after()?0:3,r.flags);
        }
        eq(StockOreStep.observe(ORE,ORES[0],at->at.equals(Direction.EAST.move(ORE))?OptionalInt.empty():OptionalInt.of(STONE)),null);
    }
    private static final class Columns implements TicketedStockChunks.Storage{
        final Path dir;final Native initial;final boolean blocked;
        Columns(Path dir,Native initial,boolean blocked)throws IOException{this.dir=Files.createDirectories(dir);this.initial=initial;this.blocked=blocked;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{
            try(var region=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(region,p);}
            catch(NoSuchFileException e){return Optional.empty();}
        }
        void write(ChunkNbtDocument doc)throws IOException{
            var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);
            if(doc==null){
                doc=ChunkNbtDocument.createFull(p,-4);
                if(p.equals(C)){
                    var base=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
                    var above=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
                    base.set(ORE.x(),15,ORE.z(),ORES[initial.ore]);
                    for(var d:Direction.values()){
                        var at=d.move(ORE);int state=neighbor(initial.mask,d);
                        if(at.y()==64)above.set(at.x(),0,at.z(),state);
                        else base.set(at.x(),at.y()&15,at.z(),state);
                    }
                    if(blocked)above.set(10,1,8,state("water"));
                    doc=doc.withSection(ChunkSectionNbt.create(3).withPalette(base.kind(),REG.blockStates(),base))
                            .withSection(ChunkSectionNbt.create(4).withPalette(above.kind(),REG.blockStates(),above));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);
            return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permitted)throws IOException{
            if(!permitted.get()||!Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()))throw new AssertionError("stale terrain");write(after);
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permit){throw new AssertionError("unrequested generation");}
    }
    private static void actual(Native before,Native after,boolean blocked)throws Exception{
        var root=Files.createTempDirectory("stock-resident-ore-step");
        try{
            var input=new LinkedHashMap<String,Tag>();input.put("id",new StringTag("minecraft:cow"));input.put("UUID",LiveItemEntities.uuidTag(ID));
            input.put("Pos",vec(FEET));input.put("Motion",vec(new Vec3(.012,-.022,.006)));input.put("fall_distance",new DoubleTag(0));
            input.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));input.put("Health",new FloatTag(10));input.put("Air",new ShortTag((short)300));
            for(String flag:List.of("NoAI","NoGravity","OnGround","PersistenceRequired"))input.put(flag,new ByteTag((byte)1));input.put("Age",new IntTag(0));
            var disk=new ItemEntityAnvil(root.resolve("entities"));disk.initializeIfAbsent(C,List.of(new CompoundTag(input)),0,()->{});
            var store=new Columns(root.resolve("region"),before,blocked);
            for(int phase=0;phase<(blocked?1:2);phase++){
                var nativeRow=phase==0?before:after;var rng=new StockLevelRandom(nativeRow.seed);var age=new AtomicLong(phase);var changes=new ArrayList<Integer>();
                var ref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                try(var level=new TicketedStockLevel(2,1,store,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                            new TicketedStockSimulation.Hooks(){
                                public void block(ScheduledBlockTicks.Owned b){ref[0].tick(b.tick().kind(),b.tick().position());}
                                public void fluid(ScheduledBlockTicks.Owned b){throw new AssertionError();}
                                public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long tick)throws IOException{wref[0].saveTicks(p,q,tick,TICKS);}
                            },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(C,new ChunkTickets.Ticket(ChunkTickets.Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var shapes=MovementShapeCatalog.builtin();
                    var play=new LivePlayWorld(level,false,e->{if(e.block()!=null){changes.add(wref[0].updateFlags());ref[0].changed(e,wref[0].updateFlags());}});wref[0]=play;play.bind(sim);
                    var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int count){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){throw new AssertionError();}public void sound(BlockPos p,String key){throw new AssertionError();}public void blockChanged(BlockPos p){}
                    },new Random(0),1,2,false,true,true);
                    var blocks=new LiveBlockUpdates(play,n->REG.blockStates().decode(new StringTag(n)),fluids,512);ref[0]=blocks;
                    var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->false,()->false);
                    physics.residentFluids(new LiveFluidCurrents(play,fluids));physics.oreStepDraws(sim::drawOreStepFace);
                    sim.bindRandomTicks(()->0,rng);
                    var entities=new LiveItemEntities(physics,disk,new java.util.concurrent.atomic.AtomicInteger()::incrementAndGet,UUID::randomUUID);
                    entities.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(41925L,0),0));entities.bindResidentIdleAmbient(sound->{});
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)entities.activate(new ChunkPos(x,z));
                    sim.tickAt(false,age.get(),0);
                    eq(level.block(ORE).orElseThrow(),ORES[nativeRow.ore]);var seed=rng.snapshot().seed();
                    age.incrementAndGet();entities.tick(List.of(C),age.get(),2);entities.flush((int)age.get(),()->{});
                    eq(entities.mobViews().getFirst().position(),FEET);eq(entities.mobViews().getFirst().health(),10F);
                    eq(rng.snapshot().seed(),blocked?seed:nativeRow.after);
                    eq(level.block(ORE).orElseThrow(),ORES[blocked?nativeRow.ore:nativeRow.next]);
                    eq(changes,blocked||nativeRow.writes==0?List.of():List.of(3));
                }
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    public static void main(String[] args)throws Exception{
        List<Native> nativeRows=Files.readAllLines(Path.of(args.length>0?args[0]:"java/src/test/resources/calcite/runtime/stock-resident-ore-step.tsv")).stream().map(StockResidentOreStepOwnerTest::row).toList();
        masks(nativeRows);
        int cases=0;for(int ore=0;ore<4;ore++)for(int mask:List.of(0,9,60,61)){
            actual(nativeRows.get(ore*64+mask),nativeRows.get((ore|1)*64+mask),false);cases++;
        }
        actual(nativeRows.get(61),null,true);
        System.out.println("StockResidentOreStepOwnerTest: 256 native directional masks, "+cases+" actual ordinary resident terrain turns and "+cases+" cold lit repeats, exact shared RNG/flags3, mixed wet shell refusal");
    }
}
