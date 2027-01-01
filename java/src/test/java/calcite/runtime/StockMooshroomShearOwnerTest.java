package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Physical held mooshroom conversion and exact constructor output against native Mob/ItemEntity. */
public final class StockMooshroomShearOwnerTest {
    private static final ChunkPos C=new ChunkPos(0,0);
    private static void eq(Object want,Object actual,String why){if(!Objects.equals(want,actual))throw new AssertionError(why+": "+want+" != "+actual);}
    private static CompoundTag read(String row)throws Exception{return (CompoundTag)NbtCodec.readNamed(HexFormat.of().parseHex(row),NbtCodec.DEFAULT_LIMITS).tag();}
    private static UUID id(CompoundTag row){return EntityUuids.read(row.children().get("UUID"));}
    private static LiveItemEntities boot(LiveItemPhysics physics,ItemEntityAnvil disk,long base)throws Exception{
        var owner=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);
        owner.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(base,0),0));
        owner.bindMooshroomSoundSeeds(()->17L);
        owner.activate(C);return owner;
    }
    private static void compare(CompoundTag expected,CompoundTag actual){
        var e=expected.children();var a=actual.children();
        for(String k:e.keySet())eq(e.get(k),a.get(k),k);
        eq(e.keySet(),a.keySet(),"saved fields");
    }
    public static void main(String[] args)throws Exception{
        var jar=Path.of(System.getenv("CALCITE_TEST_SERVER_JAR"));
        var reg=PinnedVanillaRegistrySnapshot.load(Path.of(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT")));
        var base=StockBlockLoot.load(jar,reg);
        var rows=Files.readAllLines(Path.of(args.length==0?"java/src/test/resources/calcite/runtime/stock-mooshroom-shear-native.tsv":args[0])).stream().map(line->line.split("\\|")).toList();
        eq(56,rows.size(),"native rows");
        Path tmp=Files.createTempDirectory("stock-mooshroom-shear");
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
            for(int i=0;i<8;i++){
                var initial=read(rows.get(i*7)[2]);var cow=read(rows.get(i*7+1)[2]);
                Path dir=tmp.resolve("scene-"+i);
                var disk=new ItemEntityAnvil(dir);
                disk.initializeIfAbsent(C,List.of(initial),1,()->{});
                var seq=SavedRandomSequences.load(123,Optional.empty());var loot=base.withSequences(()->seq);
                eq(true,loot.stockMooshroomShearingReady(),"actual authenticated native table");
                var owner=boot(physics,disk,i*991L+76543);
                var target=owner.mobTarget(1).orElseThrow();
                var feedback=owner.shearMooshroom(target,loot);
                if(feedback==null)throw new AssertionError("ordinary mooshroom conversion refused");
                eq(2,feedback.effects().size(),"shear feedback");
                eq(PlayParticlePackets.Type.EXPLOSION,PlayParticlePackets.decode(feedback.effects().get(1).packet()).particle().type(),"conversion burst");
                eq(1,owner.mobViews().size(),"exact cow ownership");
                eq(id(cow),owner.mobViews().getFirst().uuid(),"new cow constructor identity");
                eq(5,owner.views().size(),"five independent mushroom entities");
                var untouched=SavedRandomSequences.load(123,Optional.empty());
                untouched.withSequence(StockMooshroomShear.SEQUENCE,random->null);
                eq(untouched.packed(),seq.packed(),"one selected root, no random words consumed");
                eq(null,owner.shearMooshroom(target,loot),"old identity retired");
                owner.flush(2,()->{});
                var physical=disk.read(C).entities();eq(6,physical.size(),"physical roots");
                for(int j=1;j<7;j++){
                    var expected=read(rows.get(i*7+j)[2]);
                    var actual=physical.stream().filter(r->id(expected).equals(id(r))).findFirst().orElseThrow();
                    compare(expected,actual);
                }
                var cold=boot(physics,new ItemEntityAnvil(dir),0xabcdeL);
                eq(id(cow),cold.mobViews().getFirst().uuid(),"cold converted cow identity");
                eq(5,cold.views().size(),"cold separate mushrooms");
            }
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("StockMooshroomShearOwnerTest: 8 native conversions, 48 exact physical roots, 8 cold reopens");
    }
}
