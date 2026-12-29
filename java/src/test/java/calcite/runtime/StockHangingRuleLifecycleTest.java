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

/** Native BlockAttachedEntity own clock is independent of entity_drops.
 * A no-drop production receipt can observe a supported due check during
 * a rule change, but never gains an unauthorized fresh drop constructor. */
public final class StockHangingRuleLifecycleTest {
    private record Scene(int kind,int mode){}
    private record Due(int turn,boolean supported,boolean drops){}
    private static UUID uuid(int kind){return new UUID(469,kind+1);}
    private static CompoundTag row(int kind){
        if(kind==0)return StockProductionHeadlessFrameFixture.row(new StockHeadlessFrame.Body(uuid(kind),new BlockPos(8,64,8),2,false,true));
        if(kind==1)return StockHeadlessPaintingBodyTest.row(new StockHeadlessPainting.Body(uuid(kind),new BlockPos(8,64,8),2,"minecraft:pointer",4,4,true));
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:cushion"));f.put("UUID",LiveItemEntities.uuidTag(uuid(kind)));
        f.put("Pos",vec(new Vec3(8.5,64,8.5)));f.put("Motion",vec(new Vec3(0,0,0)));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(45),new FloatTag(0))));
        f.put("block_pos",new IntArrayTag(new int[]{8,64,8}));f.put("color",new StringTag("white"));
        f.put("Fire",new ShortTag((short)0));f.put("Silent",new ByteTag((byte)1));return new CompoundTag(f);
    }
    private static BlockPos support(int kind){return kind==2?new BlockPos(8,63,8):new BlockPos(8,64,9);}
    private static void terrain(StockOrbLavaOwnerTest.Columns store,int kind)throws IOException{
        var doc=ChunkNbtDocument.createFull(COL,-4);var palettes=new TreeMap<Integer,RuntimePalette>();
        if(kind==2){var p=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);p.set(8,15,8,STONE);palettes.put(3,p);}
        else for(int y=60;y<=68;y++)for(int x=0;x<16;x++){
            var palette=palettes.computeIfAbsent(y>>4,k->new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0));
            palette.set(x,y&15,9,STONE);
        }
        for(var e:palettes.entrySet())doc=doc.withSection(ChunkSectionNbt.create(e.getKey()).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),e.getValue()));
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));fields.put("block_entities",new ListTag(0,List.of()));
        store.write(doc.withTag(new CompoundTag(fields)));
    }
    private static void run(Scene scene,List<Due> nativeDue)throws Exception{
        int kind=scene.kind,mode=scene.mode;
        eq(nativeDue,mode==0?List.of(new Due(101,true,true),new Due(202,false,false)):List.of(new Due(101,false,true)));
        var dir=Files.createTempDirectory("stock-hanging-rule");var time=new AtomicLong();
        try{
            var store=new StockOrbLavaOwnerTest.Columns(dir.resolve("region"),null);terrain(store,kind);
            var disk=new ItemEntityAnvil(dir.resolve("entity"));var root=row(kind);disk.initializeIfAbsent(COL,List.of(root),0,()->{});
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
                    for(var p:level.fullDemand())TicketedStockReadinessTest.install(level,p);level.promoteWaitingBodies();level.settleBetweenTicks();
                    var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,false,e->{if(e.block()!=null)bref[0].changed(e,wref[0].updateFlags());});wref[0]=play;play.bind(sim);
                    var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                        public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("drop");}
                        public void event(BlockPos p,int id,int n){throw new AssertionError("event");}
                        public void sound(BlockPos p,String sound){throw new AssertionError("sound");}
                        public void blockChanged(BlockPos p){throw new AssertionError("fluid");}
                    },new Random(0),1,2,false,false,false);
                    bref[0]=new LiveBlockUpdates(play,n->R.blockStates().decode(new StringTag(n)),fluids,512);
                    var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,true);physics.residentFluids(new LiveFluidCurrents(play,fluids));
                    var rules=new StockGameRules(new CompoundTag(Map.of()),false);rules.set("entity_drops",0);
                    var items=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);
                    var seeds=new RegionCounters.Seeds(469L,0);
                    items.bindNativeSavedConstructorReservations(new StockConstructorReservations(seeds,0));
                    items.bindHeadlessCushionSupport(()->rules.flag("entity_drops"),()->{throw new AssertionError("silent body sound draw");});
                    items.bindHeadlessPaintings(Map.of("minecraft:pointer",new EnvironmentOracle.StockPaintingSize(4,4)));
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)items.activate(new ChunkPos(x,z));
                    var reserved=seeds.snapshot();sim.bindRandomTicks(()->0,new Random(0));sim.tickAt(false,time.get(),0);
                    if(pass==0){
                        eq(level.block(support(kind)).orElseThrow(),STONE);
                        if(kind==0)eq(items.headlessFrameIndexRows(COL),1);
                        if(kind==1)eq(items.headlessPaintingIndexRows(COL),1);
                        for(int now=1;now<=203;now++){
                            time.set(now);sim.tickAt(false,now,0);
                            rules.set("entity_drops",now>=20&&now<(mode==0?152:102)?1:0);
                            if(now==(mode==0?152:50)){
                                // Real local held inert-block replacement and
                                // physical publication, not a detached support flag.
                                check(play.directStockReplace(support(kind),STONE,0,null,true),"actual support removal");play.flush();
                                eq(level.block(support(kind)).orElseThrow(),0);
                            }
                            items.tick(List.of(COL),now,2);
                            if(now==101||now==202){
                                items.flush(now,()->{});
                                if(kind!=2)eq(items.headlessFrameOverlapQueries()+items.headlessPaintingOverlapQueries(),(long)(mode==0&&now==202?2:1));
                            }
                            if(now<202||mode==1)eq(disk.read(COL).entities(),List.of(root));
                        }
                        items.flush(203,()->{});
                        // Mode 0 is native no-drop parity. Mode 1 must not
                        // invent a drop-enabled retirement after the actual
                        // failed due check; its physical row stays opaque.
                        eq(disk.read(COL).entities(),mode==0?List.of():List.of(root));eq(items.views(),List.of());
                        eq(seeds.snapshot(),reserved);
                    }else{
                        eq(level.block(support(kind)).orElseThrow(),0); // actual cold terrain
                        time.incrementAndGet();sim.tickAt(false,time.get(),0);items.tick(List.of(COL),time.get(),2);items.flush(Math.toIntExact(time.get()),()->{});
                        eq(disk.read(COL).entities(),mode==0?List.of():List.of(root));
                        eq(items.views(),List.of());eq(seeds.snapshot(),reserved);
                    }
                }
                disk=new ItemEntityAnvil(dir.resolve("entity"));
            }
        }finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
    public static void main(String...args)throws Exception{
        var expected=new LinkedHashMap<Scene,List<Due>>();
        try(var in=Objects.requireNonNull(StockHangingRuleLifecycleTest.class.getResourceAsStream("stock-hanging-rule-lifecycle-source.tsv"))){
            for(var line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                var a=line.split(" ");var scene=new Scene(Integer.parseInt(a[1]),Integer.parseInt(a[2]));
                if(a[0].equals("retired"))eq(a[3],"true");
                else{eq(a[6],"0");expected.computeIfAbsent(scene,k->new ArrayList<>()).add(new Due(Integer.parseInt(a[3]),Boolean.parseBoolean(a[4]),Boolean.parseBoolean(a[5])));}
            }
        }
        eq(expected.size(),6);eq(expected.values().stream().mapToInt(List::size).sum(),9);
        for(var e:expected.entrySet())run(e.getKey(),e.getValue());
        System.out.println("three actual supported rule-enabled native checks retain own interval; three later no-drop breaks at202, three actual drop-enabled refusals, six cold MCA entity/terrain reopens and no new seed/actor/sound");
    }
}
