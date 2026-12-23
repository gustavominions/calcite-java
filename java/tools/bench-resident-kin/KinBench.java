package calcite.runtime;
import calcite.game.*;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import java.lang.management.ManagementFactory;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public class KinBench{
    static final int BABIES=128, ADULTS=6144;
    static final Vec3 ZERO=new Vec3(0,0,0);
    static final class World implements LiveItemEntities.World,ExperienceOrb.World{
        public boolean available(ChunkPos c){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,ZERO,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public boolean mobDrops(){return false;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb b){return List.of();}
    }
    static CompoundTag row(Vec3 p,int id,boolean baby){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:cow"),"UUID",LiveItemEntities.uuidTag(new UUID(91,id)),
            "Pos",new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z()))),
            "NoAI",new ByteTag((byte)(baby?0:1)),"Age",new IntTag(baby?-20000:0),"NoGravity",new ByteTag((byte)1),
            "OnGround",new ByteTag((byte)1),"PersistenceRequired",new ByteTag((byte)1)));
    }
    public static void main(String[]args)throws Exception{
        var world=new World();var ids=new AtomicInteger();
        var mob=new LiveResidentMobs(world,ids::incrementAndGet,()->new UUID(98,ids.get()),new HashSet<>());
        var active=new LinkedHashSet<ChunkPos>();
        var dir=Files.createTempDirectory("kin-bench");var owner=new LiveItemEntities(world,new ItemEntityAnvil(dir),ids::incrementAndGet,()->new UUID(98,ids.get()));
        for(int i=0;i<BABIES+ADULTS;i++){
            boolean baby=i<BABIES;int n=baby?i:i-BABIES;
            var p=new Vec3(baby?(n%16)*48+8.5:2000+(n%64)*16+8.5,64,baby?(n/16)*48+8.5:2000+(n/64)*16+8.5);
            var c=ChunkPos.containing(p.x(),p.z());if(baby)active.add(c);
            if(!mob.load(row(p,i+1,baby),c))throw new AssertionError("resident not loaded");
        }
        for(int t=0;t<24;t++)mob.tick(active,List.of(),ignored->{},2,owner);
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();long id=Thread.currentThread().threadId();
        long cpu=bean.getCurrentThreadCpuTime(),alloc=bean.getThreadAllocatedBytes(id),wall=System.nanoTime();
        for(int t=0;t<64;t++)mob.tick(active,List.of(),ignored->{},2,owner);
        double elapsed=(System.nanoTime()-wall)/1e6,used=(bean.getCurrentThreadCpuTime()-cpu)/1e6;long bytes=bean.getThreadAllocatedBytes(id)-alloc;
        var out=new DataOutputStream(Files.newOutputStream(Path.of(args[0])));
        for(var m:mob.views()){out.writeLong(m.uuid().getLeastSignificantBits());out.writeDouble(m.position().x());out.writeDouble(m.position().y());out.writeDouble(m.position().z());out.writeDouble(m.velocity().x());out.writeDouble(m.velocity().y());out.writeDouble(m.velocity().z());out.writeFloat(m.yaw());out.writeFloat(m.health());}
        // Physical save-state fields on active owners must also remain identical.
        for(var c:active)for(var row:mob.save(c)){
            out.writeInt(((IntTag)row.children().get("Age")).value());out.writeInt(((IntTag)row.children().get("InLove")).value());
        }
        out.close();Files.delete(dir);
        System.out.printf(Locale.ROOT,"cpu %.3f ms wall %.3f ms alloc %d bytes\n",used,elapsed,bytes);
    }
}
