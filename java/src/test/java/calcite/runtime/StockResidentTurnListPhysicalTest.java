package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import static calcite.runtime.StockOrbLavaOwnerTest.*;

/** The actual held resident owner with a large admitted idle tail, a ticking
 * column, periodic relists and physical cold re-open. --bench measures only
 * resident turns, never storage setup, flushing or reporting. */
public final class StockResidentTurnListPhysicalTest {
    private static final int ACTORS=2052;
    private static CompoundTag row(int id,Vec3 at){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:item"));f.put("UUID",LiveItemEntities.uuidTag(new UUID(1829,id)));
        f.put("Pos",vec(at));f.put("Motion",vec(new Vec3(0,0,0)));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Health",new ShortTag((short)5));f.put("Age",new ShortTag((short)0));f.put("PickupDelay",new ShortTag((short)32767));
        f.put("Item",new CompoundTag(Map.of("id",new StringTag("minecraft:dirt"),"count",new IntTag(64))));
        f.put("NoGravity",new ByteTag((byte)1));f.put("fall_distance",new DoubleTag(0));f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));
        f.put("OnGround",new ByteTag((byte)0));f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));
        return new CompoundTag(f);
    }
    private static Tag sorted(Tag t){
        if(t instanceof CompoundTag c){var fields=new TreeMap<String,Tag>();c.children().forEach((k,v)->fields.put(k,sorted(v)));return new CompoundTag(fields);}
        if(t instanceof ListTag list)return new ListTag(list.elementType(),list.elements().stream().map(StockResidentTurnListPhysicalTest::sorted).toList());
        return t;
    }
    private static String validate(ItemEntityAnvil disk,List<ChunkPos> cols,int ownTurns)throws Exception{
        var hash=java.security.MessageDigest.getInstance("SHA-256");var raw=java.security.MessageDigest.getInstance("SHA-256");
        int n=0;
        for(var col:cols){
            var snapshot=disk.read(col);raw.update(snapshot.digest().orElseThrow().getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            eq(snapshot.entities().size(),col.equals(COL)?4:256);
            for(var saved:snapshot.entities()){
                eq(saved.children().get("Age"),new ShortTag((short)(col.equals(COL)?ownTurns:0)));
                eq(saved.children().get("Motion"),vec(new Vec3(0,0,0)));n++;
                hash.update(calcite.wire.NbtCodec.writeNetwork(sorted(saved)));
            }
        }
        eq(n,ACTORS);
        return java.util.HexFormat.of().formatHex(hash.digest())+" "+java.util.HexFormat.of().formatHex(raw.digest());
    }
    private static void run(boolean benchmark)throws Exception{
        var dir=Files.createTempDirectory("stock-resident-turn-list");var time=new AtomicLong();var cols=new ArrayList<ChunkPos>();
        try{
            var terrain=new StockOrbLavaOwnerTest.Columns(dir.resolve("region"),null);var disk=new ItemEntityAnvil(dir.resolve("entity"));int id=0;
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
                var col=new ChunkPos(x,z);cols.add(col);var doc=ChunkNbtDocument.createFull(col,-4);var tags=new LinkedHashMap<>(doc.tag().children());
                tags.put("isLightOn",new ByteTag((byte)1));terrain.write(doc.withTag(new CompoundTag(tags)));
                var rows=new ArrayList<CompoundTag>();
                for(int n=0;n<(col.equals(COL)?4:256);n++){
                    var at=new Vec3(x*16+1.25+(n%8)*1.75,100+16*(n/64),z*16+1.25+((n/8)%8)*1.75);
                    rows.add(row(++id,at));
                }
                disk.initializeIfAbsent(col,rows,0,()->{});
            }
            eq(id,ACTORS);int firstPass=benchmark?1900:12;
            var cpu=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                try(var level=new TicketedStockLevel(2,1,terrain,p->{throw new AssertionError("generation");},new StockOrbLavaOwnerTest.Immediate(),false,TICKS,time::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                        new TicketedStockSimulation.Hooks(){
                            public void block(ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                            public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                            public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                        },time::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new ChunkTickets.Ticket(ChunkTickets.Type.FORCED,31))));
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,false,e->{if(e.block()!=null)bref[0].changed(e,wref[0].updateFlags());});wref[0]=play;play.bind(sim);
                    var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                        public void event(BlockPos p,int id,int n){throw new AssertionError("event");}
                        public void sound(BlockPos p,String sound){throw new AssertionError("sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid");}
                    },new Random(0),1,2,false,false,false);
                    bref[0]=new LiveBlockUpdates(play,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                    var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,true);physics.residentFluids(new LiveFluidCurrents(play,fluids));
                    var items=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);
                    var listing=new LinkedHashMap<ChunkPos,Long>();long stamp=0;
                    for(var col:cols){check(level.fullResident(col),"real existing FULL column");items.activate(col);listing.put(col,++stamp);}
                    eq(items.views().size(),ACTORS);
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,time.get(),0);
                    int batches=benchmark&&pass==0?19:1,turns=pass==1?4:benchmark?100:12;
                    for(int batch=0;batch<batches;batch++){
                        long wall=0,spent=0,allocated=0;
                        for(int turn=0;turn<turns;turn++){
                            long now=time.incrementAndGet();sim.tickAt(false,now,0);
                            if(now%25==0||!benchmark&&now%3==0)listing.put(cols.get((int)(now/25%cols.size())),++stamp);
                            long start=System.nanoTime(),c0=cpu.getCurrentThreadCpuTime(),a0=cpu.getCurrentThreadAllocatedBytes();
                            items.tick(List.of(COL),listing,now,2);
                            allocated+=cpu.getCurrentThreadAllocatedBytes()-a0;spent+=cpu.getCurrentThreadCpuTime()-c0;wall+=System.nanoTime()-start;
                        }
                        if(benchmark&&pass==0&&batch>=12)System.out.printf(Locale.ROOT,"%d %.3f %.3f %d%n",batch-12,wall/1e6,spent/1e6,allocated);
                    }
                    eq(items.views().size(),ACTORS);items.flush(Math.toIntExact(time.get()),()->{});
                    eq(time.get(),(long)(pass==0?firstPass:firstPass+4));System.out.println("physical "+time.get()+" "+validate(disk,cols,Math.toIntExact(time.get())));
                }
                disk=new ItemEntityAnvil(dir.resolve("entity"));
            }
        }finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String...args)throws Exception{run(args.length!=0&&args[0].equals("--bench"));}
}
