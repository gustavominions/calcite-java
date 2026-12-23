package calcite.world;

import java.util.*;
import java.security.*;
import java.lang.management.ManagementFactory;

public final class AquiferBandBench {
    static TerrainAquifer make(long seed,boolean legacy,int x,int z,int minY,int maxY,ClimateRouter.BlendAccess blend){
        return new TerrainAquifer(new TerrainDensity("overworld",seed,legacy),seed,63,0,2,3,1,
                x-32,minY,z-32,x+31,maxY,z+31,blend);
    }
    static long sample(TerrainAquifer a,int originX,int originZ,boolean shuffled,int count,MessageDigest digest){
        long acc=0xcbf29ce484222325L;
        for(int i=0;i<count;i++){
            int cell=(i/384)&4095;
            int x=originX+(shuffled?(i*131)&63:cell&63)-32;
            int z=originZ+(shuffled?(i*17/3)&63:(cell>>6)&63)-32;
            int y=319-(i%384);
            float density=i%17==0?.05f:-(i%11)*.03125f;
            int state=a.substance(x,y,z,density),mark=a.marksFluid()?1:0;
            acc=(acc^state)*0x100000001b3L;acc=(acc^mark)*0x100000001b3L;
            if(digest!=null){
                digest.update((byte)(state>>24));digest.update((byte)(state>>16));digest.update((byte)(state>>8));
                digest.update((byte)state);digest.update((byte)mark);
            }
        }
        return acc;
    }
    static void edges(TerrainAquifer a,int ox,int oz,MessageDigest d){
        for(int x:new int[]{-33,-32,-17,-5,-4,0,15,31,32})
            for(int z:new int[]{-33,-32,-5,0,31,32})
                for(int y=-63;y<=100;y++){
                    int state=a.substance(ox+x,y,oz+z,-0.03125f);
                    d.update((byte)(state>>8));d.update((byte)state);d.update((byte)(a.marksFluid()?1:0));
                }
    }
    static final class Trace implements ClimateRouter.BlendAccess {
        long trace=1,count;
        void v(int x,int y,int z){count++;trace=31*(31*(31*trace+x)+y)+z;}
        public float alpha(int x,int z){v(x,0,z);return .375f;}
        public float offset(int x,int z){v(x,0,z);return -.125f;}
        public float density(int x,int y,int z,float in){v(x,y,z);return in*.875f;}
    }
    static int[] coverage(TerrainAquifer a)throws Exception{
        try {
            var f=TerrainAquifer.class.getDeclaredField("bandState");f.setAccessible(true);
            int[] count=new int[3];for(byte v:(byte[])f.get(a))count[v]++;
            return count;
        }catch(NoSuchFieldException old){return null;}
    }
    public static void main(String[] args)throws Exception{
        var digest=MessageDigest.getInstance("SHA-256"); int[] hits=new int[3];
        for(long seed:new long[]{0,1,-1,7691288805808601729L})for(boolean legacy:new boolean[]{false,true}){
            var a=make(seed,legacy,0,0,-64,319,null);
            sample(a,0,0,false,98304,digest);sample(a,0,0,true,98304,digest);edges(a,0,0,digest);
            var c=coverage(a);if(c!=null)for(int i=0;i<3;i++)hits[i]+=c[i];
        }
        var far=make(-1,false,-29_999_900,29_999_900,-64,319,null);
        sample(far,-29_999_900,29_999_900,true,98304,digest);edges(far,-29_999_900,29_999_900,digest);
        var wide=make(3,false,0,0,-3000,4000,null);edges(wide,0,0,digest);
        if(coverage(wide)!=null&&!Arrays.equals(coverage(wide),new int[3]))throw new AssertionError("wide bound failed closed");
        var trace=new Trace();var blend=make(42,false,0,0,-64,319,trace);
        sample(blend,0,0,true,98304,digest);edges(blend,0,0,digest);
        if(coverage(blend)!=null&&!Arrays.equals(coverage(blend),new int[3]))throw new AssertionError("blender enabled early cache");
        System.out.println("exact="+HexFormat.of().formatHex(digest.digest())+" blend="+trace.count+":"+trace.trace+" bands="+Arrays.toString(hits));
        var a=make(7691288805808601729L,false,0,0,-64,319,null);long acc=0;
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        for(int j=0;j<3;j++)acc=(acc^sample(a,0,0,false,196608,null))*0x100000001b3L;
        long[] cpu=new long[9],alloc=new long[9],wall=new long[9];
        for(int j=0;j<cpu.length;j++){
            long t=System.nanoTime(),c=bean.getCurrentThreadCpuTime(),b=bean.getCurrentThreadAllocatedBytes();
            acc=(acc^sample(a,0,0,false,196608,null))*0x100000001b3L;
            cpu[j]=bean.getCurrentThreadCpuTime()-c;alloc[j]=bean.getCurrentThreadAllocatedBytes()-b;wall[j]=System.nanoTime()-t;
        }
        Arrays.sort(cpu);Arrays.sort(alloc);Arrays.sort(wall);
        System.out.println("cpu_ns="+cpu[4]+" allocated_bytes="+alloc[4]+" wall_ns="+wall[4]+" checksum="+Long.toUnsignedString(acc));
    }
}
