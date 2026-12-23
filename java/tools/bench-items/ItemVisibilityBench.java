package calcite.runtime;

import calcite.game.Vec3;
import calcite.game.Aabb;
import calcite.game.BodyKinematics;
import calcite.game.ExperienceOrb;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.StockItemData;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.CRC32C;

public final class ItemVisibilityBench {
    public static void main(String[] args)throws Exception{
        boolean indexed=args.length>0&&args[0].equals("indexed");
        var root=Files.createTempDirectory("calcite-item-visibility-bench");
        try{
            var ids=new AtomicInteger();
            var items=new LiveItemEntities(new Level(),new ItemEntityAnvil(root),ids::incrementAndGet,()->new UUID(11,ids.get()));
            var stone=new Stack(StockItemData.id("minecraft:stone"),1,List.of());
            var zero=new Vec3(0,0,0);
            for(int g=0;g<64;g++)for(int i=0;i<32;i++){
                var pos=new Vec3(g*512+(i%8)*2,64,(i/8)*2);
                items.drop(null,stone,pos,zero,10).orElseThrow();
            }
            var viewers=new LiveItemTracker[32];
            for(int i=0;i<viewers.length;i++)viewers[i]=new LiveItemTracker(1,64);
            var mx=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
            long thread=Thread.currentThread().threadId();
            var cpu=new double[5];var alloc=new double[5];
            long checksum=0,packets=0;
            for(int round=-3;round<cpu.length;round++){
                var crc=new CRC32C();
                long count=0;
                long c=mx.getCurrentThreadCpuTime(),a=mx.getThreadAllocatedBytes(thread);
                for(int i=0;i<10;i++)for(int v=0;v<viewers.length;v++){
                    var position=new Vec3((v+((i%3)==0?32:0))*512,64,0);
                    List<byte[]> output=indexed?viewers[v].refresh(items,position,p->true,Map.of()):
                            viewers[v].refresh(items.views(),items.pickups(),position,p->true,Map.of());
                    for(var packet:output){crc.update(packet);count++;}
                }
                if(round>=0){
                    cpu[round]=(mx.getCurrentThreadCpuTime()-c)/1e6;
                    alloc[round]=(mx.getThreadAllocatedBytes(thread)-a)/320.0;
                    if(round>0&&(checksum!=crc.getValue()||packets!=count))throw new AssertionError("unstable output");
                    checksum=crc.getValue();packets=count;
                }
                // The last sample ends in the far half; the next starts from the same known state.
            }
            Arrays.sort(cpu);Arrays.sort(alloc);
            System.out.printf(Locale.ROOT,"cpu_ms %.3f alloc_B_per_viewer %.1f packets %d crc %08x%n",cpu[2],alloc[2],packets,checksum);
        }finally{
            try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }
    private static final class Level implements LiveItemEntities.World,ExperienceOrb.World {
        public boolean available(ChunkPos pos){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,v,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb a){return List.of();}
    }
}
