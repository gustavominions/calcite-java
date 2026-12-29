package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import static calcite.runtime.StockOrbLavaOwnerTest.*;

/** Actual native Hanging.tick/Entities.in_chunk/tick_again/hanging_in and
 * existing private stock frame+painting survival owner on held Anvil roots.
 * A relist is not a save-row reorder, new constructor, elapsed own tick or
 * new authority for a moved/overlapping hanging. */
public final class StockHangingRelistOwnerTest {
    private static UUID id(int n){return new UUID(184,n);}
    private static StockHeadlessFrame.Body frame(int id,int y){return new StockHeadlessFrame.Body(id(id),new BlockPos(8,y,8),2,false,true);}
    private static StockHeadlessPainting.Body painting(int y){
        return new StockHeadlessPainting.Body(id(2),new BlockPos(8,y-2,8),2,"minecraft:pointer",4,4,true);
    }
    private static List<CompoundTag> original(int y,int mode,boolean moved){
        return List.of(StockProductionHeadlessFrameFixture.row(frame(1,moved?y-1:y)),
                mode<2?StockHeadlessPaintingBodyTest.row(painting(y)):StockProductionHeadlessFrameFixture.row(frame(2,y-1)));
    }
    private record Scene(int y,int mode){}
    private record NativeCheck(int turn,int id,boolean retired){}
    private static void terrain(StockOrbLavaOwnerTest.Columns store,int y)throws IOException{
        var doc=ChunkNbtDocument.createFull(COL,-4);var palettes=new TreeMap<Integer,RuntimePalette>();
        for(int fy=y-4;fy<=y+4;fy++)for(int x=0;x<16;x++){
            var palette=palettes.computeIfAbsent(fy>>4,k->new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0));
            palette.set(x,fy&15,9,STONE);
        }
        for(var e:palettes.entrySet())doc=doc.withSection(ChunkSectionNbt.create(e.getKey()).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),e.getValue()));
        var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));f.put("block_entities",new ListTag(0,List.of()));
        store.write(doc.withTag(new CompoundTag(f)));
    }
    private static void run(Scene scene,List<NativeCheck> checks,int expectedId)throws Exception{
        int y=scene.y,mode=scene.mode;boolean moved=mode>=2,relist=mode==1||mode==2;
        var dir=Files.createTempDirectory("stock-hanging-relist");var time=new AtomicLong();
        try{
            var store=new StockOrbLavaOwnerTest.Columns(dir.resolve("region"),null);terrain(store,y);
            var disk=new ItemEntityAnvil(dir.resolve("entity"));disk.initializeIfAbsent(COL,original(y,mode,false),0,()->{});
            List<CompoundTag> survivor=List.of(original(y,mode,moved).get(expectedId-1));
            int due=checks.getFirst().turn;eq(due,relist?102:101);eq(checks.size(),2);eq(checks.stream().filter(NativeCheck::retired).count(),1L);
            for(int pass=0;pass<2;pass++){
                var bref=new LiveBlockUpdates[1];var wref=new LivePlayWorld[1];
                try(var level=new TicketedStockLevel(2,1,store,p->{throw new AssertionError("generation");},new StockOrbLavaOwnerTest.Immediate(),false,TICKS,time::get,BOUNDS);
                    var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                        new TicketedStockSimulation.Hooks(){
                            public void block(ScheduledBlockTicks.Owned t){bref[0].tick(t.tick().kind(),t.tick().position());}
                            public void fluid(ScheduledBlockTicks.Owned t){throw new AssertionError("fluid");}
                            public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long t)throws IOException{wref[0].saveTicks(p,q,t,TICKS);}
                        },time::get)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COL,new ChunkTickets.Ticket(ChunkTickets.Type.FORCED,31))));
                    for(var pos:level.fullDemand())TicketedStockReadinessTest.install(level,pos);level.promoteWaitingBodies();level.settleBetweenTicks();
                    var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,false,e->{throw new AssertionError("no ordinary block change");});wref[0]=play;play.bind(sim);
                    var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drops");}
                        public void event(BlockPos p,int id,int n){throw new AssertionError("event");}
                        public void sound(BlockPos p,String sound){throw new AssertionError("sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid");}
                    },new Random(0),1,2,false,false,false);
                    bref[0]=new LiveBlockUpdates(play,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                    var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,true);physics.residentFluids(new LiveFluidCurrents(play,fluids));
                    var items=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);
                    var seeds=new RegionCounters.Seeds(184L,0);
                    items.bindNativeSavedConstructorReservations(new StockConstructorReservations(seeds,0));
                    items.bindHeadlessCushionSupport(()->false,()->{throw new AssertionError("silent body drew sound");});
                    items.bindHeadlessPaintings(Map.of("minecraft:pointer",new EnvironmentOracle.StockPaintingSize(4,4)));
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)items.activate(new ChunkPos(x,z));
                    var reserved=seeds.snapshot();
                    sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,time.get(),0);
                    eq(items.headlessFrameIndexRows(COL),pass==0?mode<2?1:2:expectedId==1||mode>=2?1:0);
                    eq(items.headlessPaintingIndexRows(COL),pass==0?mode<2?1:0:expectedId==2&&mode<2?1:0);
                    if(pass==0){
                        for(int now=1;now<=due;now++){
                            time.set(now);sim.tickAt(false,now,0);
                            if(now==51&&moved){
                                check(items.moveHeldStockHanging(id(1),new BlockPos(8,y-1,8)),"actual within-column reindex");
                                items.flush(50,()->{});eq(disk.read(COL).entities(),original(y,mode,true));eq(seeds.snapshot(),reserved);
                            }
                            if(relist&&now>=51){
                                // First relist is intentionally non-ticking. The
                                // due check must follow the same object's clock.
                                items.tick(now==51?List.of():List.of(COL),Map.of(COL,1L),now,2);
                            }else items.tick(List.of(COL),now,2);
                            if(now<due){
                                eq(items.headlessFrameOverlapQueries()+items.headlessPaintingOverlapQueries(),0L);
                                eq(disk.read(COL).entities(),original(y,mode,moved&&now>=51));
                            }
                        }
                        eq(items.headlessFrameOverlapQueries()+items.headlessPaintingOverlapQueries(),2L);
                        items.flush(due,()->{});
                        if(!disk.read(COL).entities().equals(survivor))
                            throw new AssertionError(scene+" native surviving root "+expectedId+" actual "+disk.read(COL).entities());
                        eq(items.views(),List.of());eq(seeds.snapshot(),reserved);
                    }else{
                        // True cold admission of the surviving physical row,
                        // independent of the old schedule and cadence.
                        time.incrementAndGet();sim.tickAt(false,time.get(),0);items.tick(List.of(COL),time.get(),2);
                        items.flush(Math.toIntExact(time.get()),()->{});
                        eq(disk.read(COL).entities(),survivor);eq(seeds.snapshot(),reserved);
                        eq(items.headlessFrameOverlapQueries()+items.headlessPaintingOverlapQueries(),0L);
                    }
                }
                disk=new ItemEntityAnvil(dir.resolve("entity"));
            }
        }finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String...args)throws Exception{
        var checks=new LinkedHashMap<Scene,List<NativeCheck>>();var survivors=new LinkedHashMap<Scene,Integer>();
        try(var in=Objects.requireNonNull(StockHangingRelistOwnerTest.class.getResourceAsStream("stock-hanging-relist-source.tsv"))){
            for(var line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                var a=line.split(" ");var scene=new Scene(Integer.parseInt(a[1]),Integer.parseInt(a[2]));
                if(a[0].equals("check"))checks.computeIfAbsent(scene,k->new ArrayList<>()).add(new NativeCheck(Integer.parseInt(a[3]),Integer.parseInt(a[4]),Boolean.parseBoolean(a[5])));
                else if(a[0].equals("survive")){eq(a.length,4);survivors.put(scene,Integer.parseInt(a[3]));}
            }
        }
        eq(survivors.size(),8);eq(checks.values().stream().mapToInt(List::size).sum(),16);
        for(var scene:survivors.keySet())run(scene,checks.get(scene),survivors.get(scene));
        System.out.println("eight direct native hanging lifecycle scenes, sixteen due checks, physical mixed frame/painting and section-move retirement, relist during paused tick, signed Y order, eight cold MCA reopens; saved root order and constructor/RNG unchanged");
    }
}
