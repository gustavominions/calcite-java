package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.MovementShapeCatalog;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.random.RandomGenerator;

/** From actual held random tick producer to cold saved scheduled native drip consumer. */
public final class StockDripstoneTimerProducerTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(0,2,false);
    private static final BlockPos CAULDRON=new BlockPos(6,4,8);
    private static final int EMPTY=state("cauldron"),WATER=state("water"),LAVA=state("lava"),STONE=state("stone"),
            TIP=state("pointed_dripstone","thickness","tip","vertical_direction","down","waterlogged","false"),
            WATER1=state("water_cauldron","level","1"),WATER3=state("water_cauldron","level","3"),LAVACAULDRON=state("lava_cauldron");
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static int state(String name,String... properties){var p=new LinkedHashMap<String,Tag>();for(int i=0;i<properties.length;i+=2)p.put(properties[i],new StringTag(properties[i+1]));return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(p))));}
    private record Case(boolean water,int length,int distance,int initial,int expected,float first,float second,boolean schedules){}
    private static List<Case> cases(){return List.of(
            new Case(true,1,1,EMPTY,WATER1,Math.nextDown(.17578125f),.005f,true),
            new Case(false,1,10,EMPTY,LAVACAULDRON,Math.nextDown(.05859375f),.005f,true),
            new Case(true,1,3,WATER3,WATER3,0f,.5f,true),
            new Case(true,1,4,EMPTY,EMPTY,.17578125f,.005f,false),
            new Case(false,1,2,EMPTY,EMPTY,.06f,.5f,false),
            new Case(true,2,2,EMPTY,WATER1,.01f,.005f,true),
            new Case(false,5,5,EMPTY,LAVACAULDRON,.01f,.005f,true),
            new Case(true,11,9,EMPTY,EMPTY,.01f,.005f,true),
            new Case(true,12,3,EMPTY,EMPTY,.01f,.005f,false));}
    public static void main(String[] args)throws Exception{
        if(args.length==1&&args[0].equals("--reference")){reference();return;}
        for(Case c:cases())run(c);
        System.out.println("stock drip producer: 9 actual random/Anvil fixtures, two draws each, 6 exact tip-relative timer receipts, lengths 1/2/5/11 and known beyond-bound 12; cold actual fill/full and long-chain recheck refusal");
    }
    private static void reference(){
        for(int length:List.of(1,2,5,11,12))for(boolean water:List.of(false,true))for(int d=1;d<=10;d++){
            float threshold=water?.17578125f:.05859375f;
            for(float value:new float[]{0f,Math.nextDown(threshold),threshold,Math.nextUp(threshold),.5f}){
                int offset=LiveStockDripstone.tipOffset(chain(length,0),i->chain(length,i));
                check(offset==(length<=11?length-1:-1),"known native bounded tip");
                boolean yes=offset>=0&&LiveStockDripstone.transfers(value,water);
                System.out.println(length+"|"+(water?1:0)+"|"+d+"|"+Float.floatToRawIntBits(value)+"|"+(yes?LiveStockDripstone.delay(d):0));
            }
        }
    }
    private static int chain(int length,int depth){
        if(depth>=length)return 0;
        if(depth==length-1)return TIP;
        String thickness=depth==0?"base":depth==length-2?"frustum":"middle";
        return state("pointed_dripstone","thickness",thickness,"vertical_direction","down","waterlogged","false");
    }
    private static int kind(int s){return R.blockStates().decode(new StringTag(R.blockName(R.blockType(s))));}
    private static int savedState(ChunkNbtDocument doc,BlockPos p)throws IOException{return SavedChunkFeed.decodeStock(doc,BOUNDS).world().block(p.x()&15,p.y(),p.z()&15);}
    private static void run(Case c)throws Exception{
        var tip=CAULDRON.offset(0,c.distance(),0);var root=tip.offset(0,c.length()-1,0);int delay=50+c.distance();var age=new AtomicLong(0);var dir=Files.createTempDirectory("drip-producer");
        var disk=new Columns(dir,c,tip);var draws=new AtomicInteger();var tips=new AtomicInteger();var fills=new AtomicInteger();var timerCalls=new AtomicInteger();var edits=new AtomicInteger();
        var pubs=new LiveBlockPublications();
        try{
            for(int pass=0;pass<(c.schedules()?2:1);pass++){
                var wref=new LivePlayWorld[1];var bref=new LiveBlockUpdates[1];
                try(var level=new TicketedStockLevel(2,1,disk,p->{throw new AssertionError("generation");},new Immediate(),false,TICKS,age::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                    new TicketedStockSimulation.Hooks(){
                        public void block(calcite.game.ScheduledBlockTicks.Owned t){check(t.tick().position().equals(CAULDRON)&&timerCalls.incrementAndGet()==1,"actual cold drip timer");bref[0].tick(t.tick().kind(),t.tick().position());}
                        public void fluid(calcite.game.ScheduledBlockTicks.Owned t){throw new AssertionError();}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                        public void beginTick()throws IOException{wref[0].flush();}
                    },age::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var world=new LivePlayWorld(level,false,e->{
                        if(e.block()==null)return;var at=calcite.world.BlockPos.unpack(e.block().packedPosition());
                        if(at.x()==CAULDRON.x()&&at.y()==CAULDRON.y()&&at.z()==CAULDRON.z())check(wref[0].updateFlags()==3&&edits.incrementAndGet()==1,"actual scheduled fill flags");
                        bref[0].changed(e,wref[0].updateFlags());
                    });wref[0]=world;world.bind(sim);
                    var random=new RandomGenerator(){
                        public long nextLong(){throw new AssertionError("native growth blocked by stone");}
                        public float nextFloat(){
                            int n=draws.getAndIncrement();
                            if(n==0)return c.first();
                            check(n==1&&world.hasBlockTick(kind(c.initial()),CAULDRON)==c.schedules(),"native timer before second growth draw");return c.second();
                        }
                    };
                    var fluids=new LiveFluidWorld(world,MovementShapeCatalog.builtin(),new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                        public void event(BlockPos p,int id,int data){
                            if(id==1504){check(p.equals(tip)&&data==0&&tips.incrementAndGet()==1&&draws.get()==1&&
                                    !world.hasBlockTick(kind(c.initial()),CAULDRON),"native tip event before schedule and second draw");}
                            else check(p.equals(CAULDRON)&&id==(c.water()?1047:1046)&&data==0&&fills.incrementAndGet()==1&&edits.get()==1,"actual scheduled fill event");
                            pubs.levelEvent("minecraft:overworld",p,id,data);
                        }
                        public void sound(BlockPos p,String id){throw new AssertionError();}
                        public void blockChanged(BlockPos p){throw new AssertionError("no surrogate");}
                    },random,1,2,false,true,false);
                    var blocks=new LiveBlockUpdates(world,n->R.blockStates().decode(new StringTag(n)),fluids,512);bref[0]=blocks;
                    var v=new LiveSavedVibrations(level,world,blocks);v.feedback((from,target,ticks)->{throw new AssertionError("no saved receiver");});blocks.drippedCauldronVibrations(v::drippedCauldronFilled);
                    var owner=new LiveRandomBlockTicks(level,world,fluids,false);owner.stockDripstone(new LiveStockDripstone(world,fluids,blocks::blockKind));
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,age.get(),0);
                    check(world.state(tip).orElseThrow()==TIP&&world.state(root).orElseThrow()==chain(c.length(),0)&&world.state(CAULDRON).orElseThrow()==c.initial(),"held stone-root drip geometry");
                    if(pass==0){
                        owner.tick(root,random);
                        check(draws.get()==2&&tips.get()==(c.schedules()?1:0)&&timerCalls.get()==0&&fills.get()==0,"exact native two draws, tip event and no premature fill");
                        var packets=pubs.drain();check(packets.size()==(c.schedules()?1:0),"only tip event on random tick");
                        if(c.schedules()){
                            String wire=HexFormat.of().formatHex(packets.getFirst().body());
                            String expected=switch(c.distance()){
                                case 1 -> "30000005e000000180000080050000000000";
                                case 10 -> "30000005e0000001800000800e0000000000";
                                case 3 -> "30000005e000000180000080070000000000";
                                case 2 -> "30000005e000000180000080060000000000";
                                case 5 -> "30000005e000000180000080090000000000";
                                case 9 -> "30000005e0000001800000800d0000000000";
                                default -> throw new AssertionError("missing independent wire witness");
                            };
                            check(wire.equals(expected),"exact native-format tip event");System.out.println("W|"+c.length()+"|"+c.distance()+"|"+wire);
                        }
                    }else{
                        age.set(delay-1);sim.tickAt(true,age.get(),0);check(timerCalls.get()==0&&world.state(CAULDRON).orElseThrow()==c.initial(),"not early");
                        age.set(delay);sim.tickAt(true,age.get(),0);check(timerCalls.get()==1&&world.state(CAULDRON).orElseThrow()==c.expected(),"actual native delayed recheck");
                        check(fills.get()==(c.expected()!=c.initial()?1:0)&&draws.get()==2,"no extra RNG, full water no fill");
                    }
                }
                var doc=disk.read(CENTER).orElseThrow();check(savedState(doc,CAULDRON)==(pass==0?c.initial():c.expected()),"physical source fill");
                var queue=TICKS.read(CENTER,doc.tag());check(queue.blocks().equals(pass==0&&c.schedules()?List.of(new Saved(kind(c.initial()),CAULDRON,delay,0)):List.of()),"physical new/consumed drip timer "+queue);
            }
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    private static final class Columns implements TicketedStockChunks.Storage {
        private final Path dir;private final Case c;private final BlockPos tip;
        Columns(Path dir,Case c,BlockPos tip){this.dir=dir;this.c=c;this.tip=tip;}
        Optional<ChunkNbtDocument> read(ChunkPos p)throws IOException{try(var f=AnvilRegionFile.openReadOnly(dir,p.regionX(),p.regionZ())){return ChunkNbtDocument.readFrom(f,p);}catch(NoSuchFileException missing){return Optional.empty();}}
        void write(ChunkNbtDocument doc)throws IOException{var p=doc.position();try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}}
        private void at(RuntimePalette palette,int section,BlockPos p,int state){if((p.y()>>4)==section)palette.set(p.x()&15,p.y()&15,p.z()&15,state);}
        public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
            var doc=read(p).orElse(null);if(doc==null){
                doc=ChunkNbtDocument.createFull(p,0);
                for(int y=0;y<2;y++){
                    var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                    if(p.equals(CENTER)){
                        at(palette,y,CAULDRON,c.initial());at(palette,y,CAULDRON.offset(0,-1,0),STONE);
                        var root=tip.offset(0,c.length()-1,0);
                        for(int depth=0;depth<c.length();depth++)at(palette,y,root.offset(0,-depth,0),chain(c.length(),depth));
                        at(palette,y,root.offset(0,1,0),STONE);at(palette,y,root.offset(0,2,0),c.water()?WATER:LAVA);
                    }
                    doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
                }
                var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(f));write(doc);
            }
            var decoded=SavedChunkFeed.decodeStock(doc,BOUNDS);return Optional.of(new FreshStockLighting.Full(decoded.packet(),TICKS.read(p,doc.tag()),doc));
        }
        public void save(ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean ok)throws IOException{check(ok.get()&&Arrays.equals(read(p).orElseThrow().bytes(),before.bytes()),"physical CAS");write(after);}
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean ok){throw new AssertionError("generation");}
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable job){job.run();}public void shutdown(){}public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}public boolean isTerminated(){return false;}public boolean awaitTermination(long t,TimeUnit u){return true;}
    }
}
