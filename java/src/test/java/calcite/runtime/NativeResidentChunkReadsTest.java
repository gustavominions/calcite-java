package calcite.runtime;

import calcite.game.BlockPos;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;

/** Existing live stock resident, no packet/guest/chunk request source. */
public final class NativeResidentChunkReadsTest {
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static ListTag vector(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static BlockPos at(int x){return new BlockPos(x*16+8,72,8);}
    private static long key(int x){return new ChunkPos(x,0).pack();}
    private static void check(boolean yes,String text){if(!yes)throw new AssertionError(text);}
    private static void ordered(){
        var stamps=new HashMap<Long,Long>();for(int x=0;x<9;x++)stamps.put(key(x),1L);
        java.util.function.LongUnaryOperator current=k->stamps.getOrDefault(k,0L);
        var cache=new NativeResidentChunkReads();var plan=new NativeResidentChunkReads.Plan(current);
        plan.peek(at(0));plan.load(at(0)); // native held non-loading hit suppresses UNKNOWN
        plan.load(at(1));plan.load(at(2));plan.load(at(3));plan.load(at(4)); // evict 0
        plan.load(at(0));plan.load(at(1)); // pending key 1 deduplicates
        check(cache.accept(plan,current),"accepted held read order");
        var drained=new ArrayList<Long>();cache.drain(current,drained::add);
        check(drained.equals(List.of(key(1),key(2),key(3),key(4),key(0))),"native ordered UNKNOWN source "+drained);
        cache.clearSlots();plan=new NativeResidentChunkReads.Plan(current);plan.load(at(5));plan.load(at(6));
        check(cache.accept(plan,current),"pending generations");stamps.put(key(5),2L);
        drained.clear();cache.drain(current,drained::add);check(drained.equals(List.of(key(6))),"withdrawn generation issued ticket");
        plan=new NativeResidentChunkReads.Plan(current);plan.peek(at(7));stamps.put(key(7),2L);
        check(!cache.accept(plan,current),"stale geometry receipt admitted");
        plan=new NativeResidentChunkReads.Plan(current);plan.load(at(8));plan.load(at(99));
        check(!cache.accept(plan,current),"missing owner admitted");drained.clear();cache.drain(current,drained::add);check(drained.isEmpty(),"partial refused ticket");
        cache.clearSlots();plan=new NativeResidentChunkReads.Plan(current);plan.air(0,5,0,79,9,15);plan.load(at(4));plan.load(at(0));
        check(cache.accept(plan,current),"native all-air logical read");cache.drain(current,drained::add);
        check(drained.equals(List.of(key(0))),"logical sweep did not preserve native four-slot order "+drained);
    }
    private static void physical(boolean admitted)throws Exception{
        var root=Files.createTempDirectory("resident-native-reads");
        try{
            var disk=new ItemEntityAnvil(root);
            var row=new CompoundTag(Map.of("id",new StringTag("minecraft:cow"),"UUID",LiveItemEntities.uuidTag(new UUID(0,3242)),
                    "Pos",vector(admitted?8.5:1.1,72,8.5),"Motion",vector(0,0,0),"NoAI",new ByteTag((byte)1),
                    "NoGravity",new ByteTag((byte)1),"fall_distance",new FloatTag(2F)));
            disk.initializeIfAbsent(CENTER,List.of(row),0,()->{});
            try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(CENTER)){
                level.settleBetweenTicks();level.startWork(CENTER,true);level.startWork(CENTER,false);
                check(level.fullResident(CENTER),"physical held owner");
                var owner=ResidentWaterFallTest.residents(level,disk,true);
                owner.tick(List.of(CENTER),1,2);owner.flush(1,()->{});
                hold.close();level.settleBetweenTicks();
                check(level.fullDemand().contains(CENTER)==admitted,"actual accepted resident UNKNOWN retention "+admitted);
                level.ageTickets(true);level.ageTickets(true);
                check(!level.fullDemand().contains(CENTER),"native UNKNOWN did not expire");
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    public static void main(String[] args)throws Exception{
        ordered();physical(true);physical(false);
        System.out.println("native resident FULL read order, pending de-duplication and stale cut refusal; accepted stationary resident retains real UNKNOWN after hold exit, then expires; refused geometry emits none");
    }
}
