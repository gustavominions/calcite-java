package calcite.runtime;

import calcite.game.BlockPos.ChunkPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public final class WeatherProposalPlanTest {
    static ChunkPos p(int x,int z){return new ChunkPos(x,z);}
    static calcite.world.ChunkPos w(int x,int z){return new calcite.world.ChunkPos(x,z);}
    static final List<ChunkPos> CENTERS=List.of(p(3,0),p(2,-2),p(64,0),p(127,0),p(0,0),p(128,0),p(65,0),p(-2,0),p(63,0));
    static final class Disk implements TicketedStockChunks.Storage {
        final Path dir;
        int loads,writes;
        Disk(Path dir){this.dir=dir;}
        ChunkNbtDocument read(calcite.world.ChunkPos at)throws IOException{
            try(var f=AnvilRegionFile.openReadOnly(dir,at.regionX(),at.regionZ())){return ChunkNbtDocument.readFrom(f,at).orElseThrow();}
        }
        void seed(calcite.world.ChunkPos at,int plant)throws IOException{
            var doc=ChunkNbtDocument.createFull(at,-4);
            var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(tags));
            if(CENTERS.contains(p(at.x(),at.z()))){
                var props=ChunkProperties.vanilla26_4_1();
                var states=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,props.stateCount(),plant);
                doc=doc.withSection(ChunkSectionNbt.create(-4).withPalette(RuntimePalette.Kind.BLOCK_STATES,VanillaWorldRegistries.v26_4_1().blockStates(),states));
            }
            try(var f=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
        }
        public Optional<FreshStockLighting.Full> load(calcite.world.ChunkPos at)throws IOException{
            loads++;var doc=read(at);var chunk=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true));
            return Optional.of(new FreshStockLighting.Full(chunk.packet(),new SavedChunkTicks.Queues(List.of(),List.of()),doc));
        }
        public void save(calcite.world.ChunkPos p,ChunkNbtDocument before,ChunkNbtDocument after,AtomicBoolean permit)throws IOException{
            if(!permit.get()||!Arrays.equals(read(p).bytes(),before.bytes()))throw new IOException("stale physical FULL");
            try(var f=AnvilRegionFile.open(dir,p.regionX(),p.regionZ(),true)){after.writeTo(f,AnvilCompression.DEFLATE,1);writes++;}
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(calcite.world.ChunkPos p,FreshStockLighting.Generated data,AtomicBoolean permit){
            throw new AssertionError("admission cannot generate");
        }
    }
    static void eq(Object actual,Object expected){if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);}
    static void run(Path dir)throws Exception{
        var disk=new Disk(dir);
        var physical=new LinkedHashSet<calcite.world.ChunkPos>();
        for(var c:CENTERS)for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)physical.add(w(c.x()+dx,c.z()+dz));
        var props=ChunkProperties.vanilla26_4_1();int plant=java.util.stream.IntStream.range(0,props.stateCount()).filter(props::ticking).findFirst().orElseThrow();
        var original=new HashMap<calcite.world.ChunkPos,byte[]>();
        for(var at:physical)disk.seed(at,plant);

        var layout=new RegionLayout();var near=new RegionLayout.Player(1,0,0,0,2,0);var far=new RegionLayout.Player(2,0,64,0,2,1);
        var ticket=new RegionLayout.Ticket(0,128,0,1);
        layout.update(List.of(near,far),List.of(ticket));var before=layout.snapshot();eq(before.splitWorkRegions(0).size(),3);
        try(var level=TicketedStockReadinessTest.level(disk)){
            for(var at:physical)eq(level.holdPregen(at),true);
            level.settleBetweenTicks();for(var at:physical)TicketedStockReadinessTest.install(level,at);
            for(var at:physical)original.put(at,disk.read(at).bytes());
            int writes=disk.writes,loaded=disk.loads;var rng=new StockLevelRandom(42);var seed=rng.snapshot();
            var plan=WeatherProposalPlan.capture(before,0,CENTERS,level);
            eq(plan.ordered().stream().map(WeatherProposalPlan.Admission::center).toList(),CENTERS);
            eq(plan.ordered().stream().map(a->a.route()+":"+a.slot()).toList(),
                List.of("NO_OWNER:-1","BORDER:0","SLOT:1","BORDER:2","SLOT:0","SLOT:2","SLOT:1","BORDER:0","SLOT:1"));
            eq(plan.admitted(),8);eq(plan.dispatch(),true);eq(disk.loads,loaded);eq(disk.writes,writes);
            var calls=new AtomicInteger();Executor ex=r->{calls.incrementAndGet();r.run();};
            var proposals=RegionalWeatherSelections.prepare(before,0,CENTERS,level,3,0,seed,ex);
            eq(calls.get(),Math.min(3,Runtime.getRuntime().availableProcessors()));eq(proposals!=null,true);
            for(int i=0;i<CENTERS.size();i++)eq(proposals.get(CENTERS.get(i),0,level)!=null,i!=0);

            // Move a real roster to a new barrier. The old cut still has the prior
            // claims; the next cut cannot submit the west centers under a stale slot.
            var moved=new RegionLayout.Player(1,0,-128,0,2,0);layout.update(List.of(moved,far),List.of(ticket));
            eq(WeatherProposalPlan.capture(layout.snapshot(),0,CENTERS,level).admitted(),5);
            eq(WeatherProposalPlan.capture(before,0,CENTERS,level).admitted(),8);

            // One outside corner departs while its center remains live. Old accepted
            // selections for that center withdraw; another slot's proposal stays live.
            var corner=w(-3,1);var west=p(-2,0);long prior=level.fullResidencyOrder(corner);
            eq(level.unholdPregen(corner),true);level.settleBetweenTicks();eq(level.fullResidencyOrder(corner),0L);
            eq(level.fullResident(w(-2,0)),true);eq(proposals.get(west,0,level),null);
            eq(proposals.get(p(64,0),0,level)!=null,true);
            var after=WeatherProposalPlan.capture(before,0,CENTERS,level);eq(after.admitted(),7);eq(after.dispatch(),false);
            eq(after.ordered().get(7).route(),WeatherProposalPlan.Route.BORDER);
            calls.set(0);eq(RegionalWeatherSelections.prepare(before,0,CENTERS,level,3,0,seed,ex),null);eq(calls.get(),0);eq(disk.loads,loaded);

            eq(level.holdPregen(corner),true);level.settleBetweenTicks();TicketedStockReadinessTest.install(level,corner);
            eq(level.fullResidencyOrder(corner)>prior,true);eq(proposals.get(west,0,level),null);
            var next=RegionalWeatherSelections.prepare(before,0,CENTERS,level,3,0,seed,ex);
            eq(next.get(west,0,level)!=null,true);eq(disk.loads,loaded+1);eq(rng.snapshot(),seed);eq(disk.writes,writes);
        }
        for(var at:physical)eq(Arrays.equals(original.get(at),disk.read(at).bytes()),true);
        System.out.println(physical.size()+" cold Anvil columns unchanged; 9 ordered routes, 3 slots, admitted 8/7/8, replaced FULL rejected by old wave");
    }
    // Port both native CAL-2561 readiness witnesses through the real held
    // owner, including a physical withdrawal/re-FULL at the same position.
    private static void install(TicketedStockLevel level,calcite.world.ChunkPos at)throws IOException{
        eq(level.holdPregen(at),true);level.settleBetweenTicks();TicketedStockReadinessTest.install(level,at);
    }
    private static void withdraw(TicketedStockLevel level,calcite.world.ChunkPos at){
        eq(level.unholdPregen(at),true);level.settleBetweenTicks();eq(level.fullResidencyOrder(at),0L);
    }
    private static WeatherProposalPlan checkPlan(WeatherProposalPlan.Kept kept,RegionLayout.Snapshot cut,
            List<ChunkPos> columns,TicketedStockLevel level,int expectedChecked,int expectedReady){
        var actual=kept.capture(cut,0,columns,level);
        var full=WeatherProposalPlan.capture(cut,0,columns,level);
        eq(actual.ordered(),full.ordered());eq(actual.checked(),expectedChecked);eq(actual.admitted(),expectedReady);
        return actual;
    }
    private static void readinessReuse(Path dir)throws Exception{
        var disk=new Disk(dir);
        var west=new ArrayList<ChunkPos>();var east=new ArrayList<ChunkPos>();
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++){west.add(p(x,z));east.add(p(x+1,z));}
        var ring=new ArrayList<calcite.world.ChunkPos>();
        for(int x=-3;x<=4;x++)for(int z=-3;z<=3;z++){var at=w(x,z);ring.add(at);disk.seed(at,0);}
        var layout=new RegionLayout();var near=new RegionLayout.Player(1,0,0,0,6,0);
        var far=new RegionLayout.Player(2,0,256,0,2,1);
        layout.update(List.of(near,far),List.of());var cut=layout.snapshot();
        var kept=new WeatherProposalPlan.Kept();
        try(var level=TicketedStockReadinessTest.level(disk)){
            for(var at:ring)if(at.x()<4)eq(level.holdPregen(at),true);
            level.settleBetweenTicks();for(var at:ring)if(at.x()<4)TicketedStockReadinessTest.install(level,at);
            int initial=disk.loads;
            checkPlan(kept,cut,west,level,25,25);
            checkPlan(kept,cut,west,level,0,25);
            withdraw(level,w(3,3));checkPlan(kept,cut,west,level,1,24);
            withdraw(level,w(0,0));install(level,w(0,0));
            withdraw(level,w(-1,1));install(level,w(3,3));
            checkPlan(kept,cut,west,level,15,16);

            // Native flips overflow at the previous list length. Lower the
            // test's limit just as the native unit test does.
            eq(level.takeWeatherReadiness(kept,2).complete(),true);
            withdraw(level,w(-3,-3));install(level,w(-3,-3));install(level,w(-1,1));
            checkPlan(kept,cut,west,level,25,25);
            eq(disk.loads,initial+4);
            checkPlan(kept,cut,east,level,5,20);
            for(int z=-3;z<=3;z++)install(level,w(4,z));
            checkPlan(kept,cut,east,level,5,25);
            withdraw(level,w(-3,0));withdraw(level,w(-1,3));
            checkPlan(kept,cut,west,level,7,19);

            var moved=new RegionLayout.Player(2,0,512,0,2,1);
            layout.update(List.of(near,moved),List.of());
            checkPlan(kept,layout.snapshot(),west,level,0,19);
            var gone=new RegionLayout.Player(1,0,1024,0,6,0);
            layout.update(List.of(gone,moved),List.of());
            checkPlan(kept,layout.snapshot(),west,level,0,0);
            layout.update(List.of(near,moved),List.of());
            checkPlan(kept,layout.snapshot(),west,level,25,19);

            // Explicitly leave the regional path and ensure its next cut has
            // no leftover receipt, even on the same layout and column list.
            kept.clear(level);checkPlan(kept,layout.snapshot(),west,level,25,19);
            kept.clear(level);
        }
        System.out.println("CAL-2561: physical 56-column ring, checks 25/0/1/15/25 then 5/5/7/0/0/25, full re-scan receipts agree");
    }
    public static void main(String[] args)throws Exception{
        if(Runtime.getRuntime().availableProcessors()<2)throw new AssertionError("multi-worker test needs at least two processors");
        var dir=Files.createTempDirectory("weather-admission");
        try{run(dir);readinessReuse(Files.createDirectory(dir.resolve("reuse")));}finally{try(var entries=Files.walk(dir)){for(var at:entries.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(at);}}
    }
}
