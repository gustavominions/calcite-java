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
        cache.clearSlots();cache.peekFull(key(99),current);cache.peekFull(key(99),current);
        check(cache.readSlots().equals(List.of(key(99))),"absent no-load cache hit");
        drained.clear();cache.drain(current,drained::add);check(drained.isEmpty(),"absent no-load issued ticket");
        stamps.put(key(99),1L);cache.peekFull(key(99),current);
        check(cache.readSlots().equals(List.of(key(99))),"no-load none survives admission until clear");
        plan=new NativeResidentChunkReads.Plan(current);plan.load(at(99));check(cache.accept(plan,current),"new held load receipt");
        check(cache.readSlots().equals(List.of(key(99),key(99))),"native load miss inserts newer duplicate");
        drained.clear();cache.drain(current,drained::add);check(drained.equals(List.of(key(99))),"new held load miss must request UNKNOWN");
        cache.clearSlots();drained.clear();plan=new NativeResidentChunkReads.Plan(current);plan.air(0,5,0,79,9,15);plan.load(at(4));plan.load(at(0));
        check(cache.accept(plan,current),"native all-air logical read");cache.drain(current,drained::add);
        check(drained.equals(List.of(key(0))),"logical sweep did not preserve native four-slot order "+drained);
    }
    private static void rainStatus()throws Exception{
        var cache=new NativeResidentChunkReads();
        java.util.function.LongUnaryOperator current=k->1L;
        var all=new NativeResidentChunkReads.Plan(current);
        for(int x=0;x<4;x++)all.peek(at(x));
        check(cache.accept(all,current),"held native FULL seed");
        var expected=new String[6];
        try(var in=Objects.requireNonNull(NativeResidentChunkReadsTest.class.getResourceAsStream("stock-slime-rain-cache-source.tsv"))){
            int n=0;for(var row:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList())
                expected[n++]=row.substring(row.indexOf(' ',row.indexOf(' ')+1)+1);
            check(n==6,"native rain fixture rows");
        }
        var probes=new java.util.concurrent.atomic.AtomicInteger();
        for(int step=0;step<6;step++){
            if(step>0&&step<5){
                int x=step==4?1:0;
                check(cache.acceptRain(key(x),true,()->{
                    probes.incrementAndGet();var rain=new NativeResidentChunkReads.Plan(current);
                    rain.load(at(x));rain.biome(at(x));return rain;
                },current),"native rain receipt");
            }
            var slots=String.join(" ",cache.statusSlots().stream().map(r->r.key()+":"+(r.biome()?1:0)).toList());
            check(slots.equals(expected[step]),"native FULL/BIOMES status order "+step+": "+slots);
        }
        check(probes.get()==3,"all cached native rain avoids climate queries");
        var drained=new ArrayList<Long>();cache.drain(current,drained::add);
        check(drained.equals(List.of(key(0),key(1))),"BIOMES does not load; evicted FULL miss retains exact order "+drained);
    }
    private static void physical(boolean admitted,boolean alive,boolean noAi)throws Exception{
        var root=Files.createTempDirectory("resident-native-reads");
        try{
            var disk=new ItemEntityAnvil(root);
            var row=new CompoundTag(Map.of("id",new StringTag("minecraft:cow"),"UUID",LiveItemEntities.uuidTag(new UUID(0,3242)),
                    "Pos",vector(admitted?8.5:1.1,72,8.5),"Motion",vector(noAi?0:.125,noAi?0:-.125,0),"NoAI",new ByteTag((byte)(noAi?1:0)),
                    "NoGravity",new ByteTag((byte)1),"fall_distance",new FloatTag(2F),"Health",new FloatTag(alive?10:0),"DeathTime",new ShortTag((short)0)));
            disk.initializeIfAbsent(CENTER,List.of(row),0,()->{});
            try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(CENTER)){
                level.settleBetweenTicks();level.startWork(CENTER,true);level.startWork(CENTER,false);
                check(level.fullResident(CENTER),"physical held owner");
                var owner=ResidentWaterFallTest.residents(level,disk,true);
                owner.tick(List.of(CENTER),1,2);owner.flush(1,()->{});
                // An accepted complete body phase first performed the native
                // fluid peek, then (living only) eyes/inside reads and the
                // fall effect read. A subsequent actual owner FULL load read
                // of that same held key hits. The refused shell never primed
                // it, so the independent later read exercises real UNKNOWN.
                var plan=new NativeResidentChunkReads.Plan(k->level.fullResidencyOrder(ChunkPos.unpack(k)));
                plan.load(at(0));check(level.acceptResidentReads(plan),"independent held follow-up read");
                hold.close();level.settleBetweenTicks();
                check(level.fullDemand().contains(CENTER)!=admitted,"body phase native peek/fall cache "+admitted+":"+alive+":"+noAi);
                level.ageTickets(true);level.ageTickets(true);
                check(!level.fullDemand().contains(CENTER),"native UNKNOWN did not expire");
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    public static void main(String[] args)throws Exception{
        ordered();rainStatus();physical(true,true,true);physical(false,true,true);
        physical(true,false,true);physical(true,false,false);
        System.out.println("native resident FULL ordered requests, stale refusal, dry fluid-peek/living-inside/dead fall cache on three actual resident turns; independent miss retains real UNKNOWN then expires");
    }
}
