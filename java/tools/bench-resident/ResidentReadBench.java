package calcite.runtime;
import calcite.game.*;import calcite.wire.NbtCodec.*;import calcite.world.*;
import java.nio.file.*;import java.util.*;import java.util.concurrent.atomic.AtomicInteger;
public final class ResidentReadBench {
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private static final class World implements LiveItemEntities.World,ExperienceOrb.World{
        public boolean available(ChunkPos at){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,ZERO,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;} public int minY(){return -64;}
        public List<BodyKinematics.Contact>blocks(Aabb box){return List.of();}
    }
    static long batch(LiveItemEntities e,int state,int n){
        long digest=1;
        for(int i=0;i<n;i++){
            state=(state*1664525+1013904223);int target=1+((state>>>8)&63);
            var s=e.entityState(target).orElseThrow();
            digest=digest*31+s.entity();digest=digest*31+s.flags();digest=digest*31+s.type().hashCode();
            digest=digest*31+s.uuid().getLeastSignificantBits();digest=digest*31+Double.doubleToLongBits(s.position().x());
            digest=digest*31+Float.floatToIntBits(s.health());
        }return digest;
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("live-read-bench-");
        try{
            var store=new ItemEntityAnvil(root);var ids=new AtomicInteger();var ch=new ChunkPos(0,0);
            var list=new ArrayList<CompoundTag>();
            for(int i=0;i<64;i++){
                var m=new LinkedHashMap<String,Tag>();m.put("id",new StringTag(i%2==0?"minecraft:pig":"minecraft:item"));
                m.put("UUID",LiveItemEntities.uuidTag(new UUID(1,i+1)));m.put("Pos",new ListTag(6,List.of(new DoubleTag(i%16+.5),
                        new DoubleTag(65),new DoubleTag((i/16)+.5))));
                if(i%2==0){m.put("NoAI",new ByteTag((byte)1));m.put("Health",new FloatTag(10));}
                else m.put("Item",new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),"count",new IntTag(2))));
                list.add(new CompoundTag(m));
            }
            store.initializeIfAbsent(ch,list,0,()->{});var live=new LiveItemEntities(new World(),store,ids::incrementAndGet,UUID::randomUUID);live.activate(ch);
            var bean=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();
            bean.setThreadAllocatedMemoryEnabled(true);long thread=Thread.currentThread().threadId();
            for(int i=0;i<6;i++)batch(live,100+i,4096);
            int n=16384;long alloc=bean.getThreadAllocatedBytes(thread),cpu=bean.getCurrentThreadCpuTime(),start=System.nanoTime();
            long checksum=batch(live,42,n);long wall=System.nanoTime()-start;cpu=bean.getCurrentThreadCpuTime()-cpu;alloc=bean.getThreadAllocatedBytes(thread)-alloc;
            System.out.printf(Locale.ROOT,"%d,%d,%d,%d,%016x%n",n,wall,cpu,alloc,checksum);
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
