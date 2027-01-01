package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Predicate;

/** Actual committed shear publication through existing per-viewer entity trackers. */
public final class StockMooshroomTrackerOwnerTest {
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final Vec3 NEAR=new Vec3(8,64,8),FAR=new Vec3(800,64,8);
    private static final Predicate<ChunkPos> YES=c->true,NO=c->false;
    private static void eq(Object expected,Object actual,String why){if(!Objects.equals(expected,actual))throw new AssertionError(why+": "+expected+" != "+actual);}
    private static CompoundTag read(String row)throws Exception{return (CompoundTag)NbtCodec.readNamed(HexFormat.of().parseHex(row),NbtCodec.DEFAULT_LIMITS).tag();}
    private static final class Viewer {
        final LiveItemTracker items;
        final LiveResidentMobTracker mobs;
        final Vec3 position;
        final Predicate<ChunkPos> sent,listed;
        final List<String> output=new ArrayList<>();
        Viewer(PinnedVanillaRegistrySnapshot registry,Vec3 position,Predicate<ChunkPos> sent,Predicate<ChunkPos> listed){
            this.position=position;this.sent=sent;this.listed=listed;
            items=new LiveItemTracker(StatisticRegistry.VANILLA_26_4_1.entityTypeId("minecraft:item"),64);
            mobs=new LiveResidentMobTracker(registry);
        }
        void prime(LiveItemEntities owner)throws Exception{
            items.refresh(owner,position,sent,Map.of());mobs.refresh(owner,position,10,sent);
        }
        void phase(LiveItemEntities owner,LiveItemEntities.MooshroomPublication receipt,int phase)throws Exception{
            List<byte[]> packets=phase<receipt.drops().size()?items.pairMooshroomDrop(owner,receipt,phase,position,10,sent,listed):
                    phase==receipt.drops().size()?mobs.pairConvertedMooshroom(owner,receipt,position,10,sent,listed):
                            mobs.removeConvertedMooshroom(owner,receipt);
            packets.stream().map(HexFormat.of()::formatHex).forEach(output::add);
        }
    }
    public static void main(String[] args)throws Exception{
        Path jar=Path.of(System.getenv("CALCITE_TEST_SERVER_JAR"));var registry=PinnedVanillaRegistrySnapshot.load(Path.of(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT")));
        var stock=StockBlockLoot.load(jar,registry);
        var source=Files.readAllLines(Path.of(args.length>1?args[1]:"java/src/test/resources/calcite/runtime/stock-mooshroom-shear-native.tsv"));
        var nativePackets=Files.readAllLines(Path.of(args.length>0?args[0]:"java/src/test/resources/calcite/runtime/stock-mooshroom-tracker-native.tsv"));
        Path tmp=Files.createTempDirectory("stock-mooshroom-tracker");
        try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(C)){
            level.restoreTickets(List.of(new TicketSavedData.Restored(C,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))));
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
            level.promoteWaitingBodies();level.settleBetweenTicks();
            var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,event->{});
            var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                public void event(BlockPos p,int id,int n){throw new AssertionError();}
                public void sound(BlockPos p,String key){throw new AssertionError();}
                public void blockChanged(BlockPos p){throw new AssertionError();}
            },new Random(0),1,2,false,true,true);
            var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,()->true);
            physics.residentFluids(new LiveFluidCurrents(play,fluids));
            for(int scene=0;scene<8;scene++){
                var disk=new ItemEntityAnvil(tmp.resolve("scene-"+scene));
                disk.initializeIfAbsent(C,List.of(read(source.get(scene*7).split("\\|")[2])),1,()->{});
                var owner=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);
                owner.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(76543L+991L*scene,0),0));
                owner.bindMooshroomSoundSeeds(()->17L);owner.activate(C);
                var seq=SavedRandomSequences.load(123,Optional.empty());var loot=stock.withSequences(()->seq);
                var actor=new Viewer(registry,NEAR,YES,YES);var watcher=new Viewer(registry,new Vec3(16,64,8),YES,YES);
                var unsent=new Viewer(registry,NEAR,NO,YES);var unlisted=new Viewer(registry,NEAR,YES,NO);
                var far=new Viewer(registry,FAR,YES,YES);var fresh=new Viewer(registry,NEAR,YES,YES);
                for(var viewer:List.of(actor,watcher,unsent,far))viewer.prime(owner);
                eq(true,actor.mobs.knows(1),"actor old pairing");eq(true,watcher.mobs.knows(1),"watcher old pairing");
                eq(false,unsent.mobs.knows(1),"no sent chunk, no old pairing");eq(false,far.mobs.knows(1),"out of range");
                var feedback=Objects.requireNonNull(owner.shearMooshroom(owner.mobTarget(1).orElseThrow(),loot));
                var receipt=Objects.requireNonNull(feedback.mooshroom());
                eq(true,owner.currentMooshroomPublication(receipt),"actual current conversion receipt");
                for(int phase=0;phase<=6;phase++)for(var viewer:List.of(watcher,unsent,unlisted,far,fresh,actor))viewer.phase(owner,receipt,phase);
                String prefix=scene+"|";var expected=nativePackets.stream().filter(line->line.startsWith(prefix)).map(line->line.substring(prefix.length())).toList();
                eq(25,expected.size(),"native five bundles + cow bundle + old remove");
                eq(expected,actor.output,"actor exact native bodies, scene "+scene);eq(expected,watcher.output,"watcher exact native bodies");
                eq(expected.subList(0,24),fresh.output,"new viewer does not remove unpaired old body");
                eq(List.of(),unsent.output,"unsent viewer");eq(List.of(),unlisted.output,"unlisted viewer");eq(List.of(),far.output,"out of range viewer");
                for(var viewer:List.of(actor,watcher,fresh)){
                    eq(false,viewer.mobs.knows(1),"old tracker retired");eq(true,viewer.mobs.knows(2),"cow tracker paired");
                    int before=viewer.output.size();for(int phase=0;phase<=6;phase++)viewer.phase(owner,receipt,phase);
                    eq(before,viewer.output.size(),"repeated receipt produces no duplicate");
                    eq(List.of(),viewer.items.refresh(owner,viewer.position,viewer.sent,Map.of()),"next item turn no replay");
                    eq(List.of(),viewer.mobs.refresh(owner,viewer.position,10,viewer.sent),"next mob turn no replay");
                }
            }
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("StockMooshroomTrackerOwnerTest: 8 actual conversions, 200 native packet bodies per continuously tracked audience, 192 newly visible bodies, existing sent/listed/range gates, no duplicate refresh");
    }
}
