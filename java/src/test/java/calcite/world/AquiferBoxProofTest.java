package calcite.world;

import java.lang.reflect.Field;
import java.security.MessageDigest;
import java.util.*;

/** All voxels in actual bounded stock aquifer boxes; scalar block and mark are the reference. */
public final class AquiferBoxProofTest {
    private static final int AIR=0,SOLID=1,WATER=2,LAVA=3;
    private static final float[] DENSITIES={0f,-0f,-Float.MIN_VALUE,-.0001f,-.03125f,-.12f,-.5f,-1f,-10f,.05f,.3f};
    private static final long[] SEEDS={0L,1L,-1L,7691288805808601729L};
    private static final String[] SETTINGS={"overworld","amplified"};
    private static final int[][] ORIGINS={{0,0},{-117,245},{29_999_900,-29_999_900}};
    private static final int MIN_Y=-64,MAX_Y=319;
    private static final Field UNIFORM=field(TerrainAquifer.BoxProof.class,"uniform");
    private static final Field LEVEL=field(TerrainAquifer.BoxProof.class,"level");
    private static final Field FLUID=field(TerrainAquifer.BoxProof.class,"fluid");
    private static final Field BAND_STATE=field(TerrainAquifer.class,"bandState");
    private static final Field BAND_LEVEL=field(TerrainAquifer.class,"bandLevel");
    private static final Field BAND_FLUID=field(TerrainAquifer.class,"bandFluid");
    private static final Field BAND_X=field(TerrainAquifer.class,"bandX"),BAND_Y=field(TerrainAquifer.class,"bandY"),BAND_Z=field(TerrainAquifer.class,"bandZ");
    private static final Field BAND_WIDTH=field(TerrainAquifer.class,"bandWidth"),BAND_DEPTH=field(TerrainAquifer.class,"bandDepth");
    private static final Field SKIP_ABOVE=field(TerrainAquifer.class,"skipAbove");
    private static final class Counts {
        long boxes,voxels,resolved,fallback,uniform,dry,boundary,marks,geometric,markedBoundary;
        final long[] blocks=new long[4];
    }
    private record Box(int x,int y,int z,int w,int h,int d) {}
    private static Field field(Class<?> cls,String name){
        try{var f=cls.getDeclaredField(name);f.setAccessible(true);return f;}
        catch(ReflectiveOperationException failure){throw new AssertionError(failure);}
    }
    private static TerrainAquifer make(String name,long seed,int x,int z,ClimateRouter.BlendAccess blend,boolean override){
        var density=override?new TerrainDensity(name,seed,false):new TerrainDensity(name,seed);
        return new TerrainAquifer(density,seed,63,AIR,WATER,LAVA,SOLID,x-16,MIN_Y,z-16,x+31,MAX_Y,z+31,blend);
    }
    private static List<Box> boxes(int x,int z,long seed,boolean random){
        var out=new ArrayList<Box>();
        for(int bx=x;bx<x+16;bx+=4)for(int bz=z;bz<z+16;bz+=4)
            for(int y=MIN_Y;y<=MAX_Y;y+=8)out.add(new Box(bx,y,bz,4,8,4));
        if(random){
            var rng=new SplittableRandom(seed^0x22447711);
            for(int i=0;i<384;i++){
                int w=rng.nextInt(1,5),h=rng.nextInt(1,9),d=rng.nextInt(1,5);
                int bx=x-12+rng.nextInt(40-w),bz=z-12+rng.nextInt(40-d);
                int y=i%4==0?-58+rng.nextInt(8):MIN_Y+rng.nextInt(384-h+1);
                out.add(new Box(bx,y,bz,w,h,d));
            }
            Collections.shuffle(out,new Random(seed^0x32323232));
        }
        return out;
    }
    private static TerrainAquifer.BoxProof proof(TerrainAquifer a,Box b) {
        return a.proveBox(b.x,b.y,b.z,b.x+b.w-1,b.y+b.h-1,b.z+b.d-1);
    }
    private static float density(int x,int y,int z,int repeat){
        return DENSITIES[Math.floorMod(x*17+y*31+z*13+repeat,DENSITIES.length)];
    }
    private static void compare(TerrainAquifer scalar,TerrainAquifer boxed,Box b,Counts c,MessageDigest digest)throws Exception{
        var p=proof(boxed,b);c.boxes++;
        boolean uniform=p!=null&&UNIFORM.getBoolean(p);
        if(uniform&&!allBandsEqual(boxed,b,p))c.geometric++;
        int skip=SKIP_ABOVE.getInt(boxed);
        for(int dx=0;dx<b.w;dx++)for(int dz=0;dz<b.d;dz++)for(int dy=b.h-1;dy>=0;dy--){
            int x=b.x+dx,y=b.y+dy,z=b.z+dz;float d=density(x,y,z,(int)c.boxes);
            int expected=scalar.substance(x,y,z,d);
            boolean expectedMark=scalar.marksFluid();
            if(expected==WATER&&y==-54&&expectedMark)c.markedBoundary++;
            int got;boolean mark;
            if(d>0f){got=SOLID;mark=false;}
            else{
                got=boxed.resolveNonPositive(p,y);
                if(got<0){
                    c.fallback++;
                    if(uniform&&FLUID.getInt(p)==WATER&&y==-54&&y<LEVEL.getInt(p))c.boundary++;
                    got=boxed.substance(x,y,z,d);mark=boxed.marksFluid();
                }else{
                    c.resolved++;mark=boxed.marksFluid();
                    if(uniform)c.uniform++;
                    else if(y>=-54&&y<=skip&&got==AIR)c.dry++;
                }
            }
            if(got!=expected||mark!=expectedMark)
                throw new AssertionError("box "+b+" voxel "+x+","+y+","+z+" density "+d+": "+got+"/"+mark+" != "+expected+"/"+expectedMark);
            c.voxels++;c.blocks[got]++;if(mark)c.marks++;
            digest.update((byte)got);digest.update((byte)(mark?1:0));
        }
    }
    private static boolean allBandsEqual(TerrainAquifer a,Box box,TerrainAquifer.BoxProof proof)throws Exception {
        byte[] kinds=(byte[])BAND_STATE.get(a);
        int[] levels=(int[])BAND_LEVEL.get(a), fluids=(int[])BAND_FLUID.get(a);
        int level=LEVEL.getInt(proof),fluid=FLUID.getInt(proof);
        int bx=BAND_X.getInt(a),by=BAND_Y.getInt(a),bz=BAND_Z.getInt(a);
        int width=BAND_WIDTH.getInt(a),depth=BAND_DEPTH.getInt(a);
        for(int x=(box.x-5)>>4;x<=((box.x+box.w-1-5)>>4);x++)
            for(int y=Math.floorDiv(box.y+1,12);y<=Math.floorDiv(box.y+box.h,12);y++)
                for(int z=(box.z-5)>>4;z<=((box.z+box.d-1-5)>>4);z++){
                    int i=((y-by)*depth+z-bz)*width+x-bx;
                    if(kinds[i]!=2||levels[i]!=level||fluids[i]!=fluid)return false;
                }
        return true;
    }
    private static final class Trace implements ClimateRouter.BlendAccess {
        long count;
        public float alpha(int x,int z){count++;return .375f;}
        public float offset(int x,int z){count++;return -.125f;}
        public float density(int x,int y,int z,float input){count++;return input*.875f;}
    }
    private static void direct()throws Exception{
        var c=new Counts();var digest=MessageDigest.getInstance("SHA-256");
        for(String setting:SETTINGS)for(long seed:SEEDS)for(int[] at:ORIGINS){
            var scalar=make(setting,seed,at[0],at[1],null,false);
            var boxed=make(setting,seed,at[0],at[1],null,false);
            for(var b:boxes(at[0],at[1],seed,true))compare(scalar,boxed,b,c,digest);
        }
        var a=make("overworld",42,0,0,null,false);
        if(a.proveBox(0,-64,0,4,-57,3)!=null||a.proveBox(0,0,0,3,8,3)!=null
                ||a.proveBox(128,0,128,131,7,131)!=null||a.proveBox(0,-2000,0,3,-1993,3)!=null)
            throw new AssertionError("overlarge/outside box admitted");
        if(a.resolveNonPositive(null,0)!=-1)throw new AssertionError("null proof resolved");
        if(make("overworld",42,0,0,null,true).proveBox(0,0,0,3,7,3)!=null)
            throw new AssertionError("explicit legacy override admitted");
        var trace=new Trace();
        var b=make("overworld",42,0,0,trace,false);long before=trace.count;
        if(b.proveBox(0,0,0,3,7,3)!=null||trace.count!=before)throw new AssertionError("blended proof learned early");
        if(make("large_biomes",42,0,0,null,false).proveBox(0,0,0,3,7,3)!=null)
            throw new AssertionError("nonadmitted settings");
        // Independently exercise the conservative row rule even if no sampled
        // stock box happens to have a uniform water status across the boundary.
        var constructor=TerrainAquifer.BoxProof.class.getDeclaredConstructor(int.class,int.class,int.class,int.class,boolean.class);
        constructor.setAccessible(true);
        var water=constructor.newInstance(-55,-53,63,WATER,true);
        if(a.resolveNonPositive(water,-55)!=LAVA||a.resolveNonPositive(water,-54)!=-1
                ||a.resolveNonPositive(water,-53)!=WATER||a.resolveNonPositive(water,-52)!=-1)
            throw new AssertionError("water-over-lava or proof extent not retained");
        if(c.resolved==0||c.fallback==0||c.uniform==0||c.dry==0||c.marks==0||c.geometric==0
                ||c.markedBoundary==0||c.blocks[WATER]==0||c.blocks[LAVA]==0)
            throw new AssertionError("proof coverage insufficient");
        String hash=HexFormat.of().formatHex(digest.digest());
        if(!hash.equals("af311bfac45387069273d423cc56e961c920d907e0230b613dfe997e2e944108"))
            throw new AssertionError("pinned scalar material/mark order: "+hash);
        System.out.printf(Locale.ROOT,"boxes=%d voxels=%d resolved=%d fallback=%d uniform=%d dry=%d geometric=%d uniformBoundaryFallback=%d markedBoundary=%d marks=%d blocks=%s sha256=%s%n",
                c.boxes,c.voxels,c.resolved,c.fallback,c.uniform,c.dry,c.geometric,c.boundary,c.markedBoundary,c.marks,Arrays.toString(c.blocks),hash);
    }
    private static TerrainAquifer forBench(TerrainDensity density){
        return new TerrainAquifer(density,42,63,AIR,WATER,LAVA,SOLID,-117,MIN_Y,245,-102,MAX_Y,260);
    }
    private static long sweep(TerrainAquifer a,List<Box> boxes,boolean use){
        long hash=0xcbf29ce484222325L;
        for(var b:boxes){
            var p=use?proof(a,b):null;
            var rows=use?new int[b.h]:null;
            if(use)for(int dy=0;dy<b.h;dy++)rows[dy]=a.resolveNonPositive(p,b.y+dy);
            for(int x=b.x;x<b.x+b.w;x++)for(int z=b.z;z<b.z+b.d;z++)for(int dy=b.h-1;dy>=0;dy--){
                int y=b.y+dy;float d=density(x,y,z,0);int got;boolean mark=false;
                if(d>0f)got=SOLID;
                else if(use&&rows[dy]>=0)got=rows[dy];
                else{got=a.substance(x,y,z,d);mark=a.marksFluid();}
                hash=(hash^got)*0x100000001b3L;hash=(hash^(mark?1:0))*0x100000001b3L;
            }
        }
        return hash;
    }
    private static void bench(String[] args){
        boolean use=args[1].equals("proof");int warm=Integer.parseInt(args[2]),count=Integer.parseInt(args[3]);
        var boxes=boxes(-117,245,42,false);
        var density=new TerrainDensity("overworld",42);
        long expected=0,aggregate=0;
        for(int i=0;i<warm;i++)expected=sweep(forBench(density),boxes,use);
        var mx=java.lang.management.ManagementFactory.getThreadMXBean();
        if(!mx.isThreadCpuTimeEnabled())mx.setThreadCpuTimeEnabled(true);
        long cpu0=mx.getCurrentThreadCpuTime(),start=System.nanoTime();
        for(int i=0;i<count;i++){
            long hash=sweep(forBench(density),boxes,use);
            if(hash!=expected)throw new AssertionError("unstable output");
            aggregate+=hash;
        }
        System.out.printf(Locale.ROOT,"mode=%s count=%d wall_ms=%.3f cpu_ms=%.3f hash=%016x%n",args[1],count,
                (System.nanoTime()-start)/1e6,(mx.getCurrentThreadCpuTime()-cpu0)/1e6,aggregate);
    }
    public static void main(String[] args)throws Exception {
        if(args.length==4&&args[0].equals("--bench"))bench(args);else direct();
    }
}
