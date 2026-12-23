package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec;
import calcite.world.ChunkPos;
import java.util.*;
import java.io.*;
import java.security.MessageDigest;
import java.lang.management.ManagementFactory;

public final class OrbMergeIndexBenchmark {
    static final int N=2000;
    static final class World implements LiveItemEntities.World,ExperienceOrb.World {
        public boolean available(ChunkPos p){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,v,false);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb a){return List.of();}
    }
    static String run(OutputStream sink)throws Exception{
        var dirty=new HashSet<ChunkPos>();var n=new java.util.concurrent.atomic.AtomicInteger();
        var o=new LiveExperienceOrbs(new World(),n::incrementAndGet,()->new UUID(15,n.get()),dirty);
        var active=new ArrayList<ChunkPos>();
        for(int i=0;i<N;i++){
            var c=new ChunkPos(i%50*2,i/50*2);active.add(c);o.prepareAward(new Vec3(c.x()*16+8,64,c.z()*16+8),3).run();
        }
        var mx=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();long id=Thread.currentThread().threadId();
        long start=mx.getThreadCpuTime(id),alloc=mx.getThreadAllocatedBytes(id);
        o.tick(active,List.of(),1,pos->{});
        System.err.printf(Locale.ROOT,"cpu_ms=%.3f alloc_bytes=%d%n",(mx.getThreadCpuTime(id)-start)/1e6,mx.getThreadAllocatedBytes(id)-alloc);
        if(o.views().size()!=N)throw new AssertionError("orb count");
        var md=MessageDigest.getInstance("SHA-256");
        try(var out=new DataOutputStream(new java.security.DigestOutputStream(sink,md))){
            for(var v:o.views()){
                out.writeInt(v.entity());out.writeLong(v.uuid().getMostSignificantBits());out.writeLong(v.uuid().getLeastSignificantBits());
                out.writeDouble(v.position().x());out.writeDouble(v.position().y());out.writeDouble(v.position().z());
                out.writeDouble(v.velocity().x());out.writeDouble(v.velocity().y());out.writeDouble(v.velocity().z());out.writeFloat(v.yaw());
            }
            for(var c:active)for(var row:o.save(c)){var bytes=NbtCodec.writeNetwork(row);out.writeInt(bytes.length);out.write(bytes);}
        }
        return HexFormat.of().formatHex(md.digest());
    }
    public static void main(String[] args)throws Exception{
        for(int i=0;i<3;i++)System.out.println(run(OutputStream.nullOutputStream()));
        try(var out=new FileOutputStream(args[0])){System.out.println(run(out));}
    }
}
