package calcite.world;

import calcite.wire.NbtCodec.StringTag;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Actual native rig.terrain.write_filled bytes plus dense/trimmed rows. */
public final class NativeRawTerrainRunPairsTest {
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final String NATIVE_SHA="d29f547e69e328309f30d1cf7e9956e63cf605f3af948c0e9195b1141bd42628";
    private static int state(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static final int STONE=state("stone"),CAVE=state("cave_air"),VOID=state("void_air");
    record Fixture(int mode,NoiseTerrain.Chunk dense,NoiseTerrain.Chunk narrow){}
    static List<Fixture> fixtures(){
        var result=new ArrayList<Fixture>();
        for(int mode=0;mode<8;mode++){
            int height=mode==4||mode==7?16:mode==6?512:384,bottom=mode==7?0:mode==4?-16:-height/2;
            var level=new NoiseTerrain.Level(bottom,height);
            int[] states=new int[height*256],floor=new int[256],surface=new int[256];
            for(int i=0;i<states.length;i++)states[i]=switch(mode){
                case 0->0;
                case 1->STONE;
                case 2->i<317?STONE:i<4095?CAVE:0;
                case 3->i%16384<8193?VOID:i%16384<12289?STONE:0;
                case 4->(i&1)==0?STONE:CAVE;
                case 5->i<4096+3?STONE:i<12288-1?CAVE:i<12288+7?VOID:0;
                case 6->i%71==0?37700:i%8192<43?CAVE:0;
                default->i%3==0?0:i%3==1?65536:100001;
            };
            for(int i=0;i<256;i++){
                floor[i]=bottom+i%(height+1);surface[i]=bottom+(i*3+17)%(height+1);
            }
            var marks=new ArrayList<List<Integer>>();
            for(int s=0;s<height/16;s++)marks.add(s%2==0?List.of(0,15,4095,(s*137)&4095):List.of());
            var dense=new NoiseTerrain.Chunk(level,states,floor,surface,List.copyOf(marks),ChunkProperties.vanilla26_4_1(),mode==7);
            var narrow=mode==7?null:new NoiseTerrain.Chunk(level,NarrowRegionBlocks.copy(states,new int[height/16]),floor,surface,List.copyOf(marks));
            result.add(new Fixture(mode,dense,narrow));
        }
        return result;
    }
    static byte[] encode(NoiseTerrain.Chunk chunk,boolean direct)throws IOException{
        var bytes=new ByteArrayOutputStream();try(var out=new DataOutputStream(bytes)){TerrainOracle.writeChunk(chunk,out,direct);}
        return bytes.toByteArray();
    }
    /** The actual six full generated rows in the pinned two-case adapter
     * benchmark. Construction and all density work are outside encode timing. */
    private static List<NoiseTerrain.Chunk> pinnedFills(){
        var level=new NoiseTerrain.Level(-64,384);var rows=new ArrayList<NoiseTerrain.Chunk>();
        var amplified=new NoiseTerrain("minecraft:amplified",2955148926496686386L);
        for(int[] at:new int[][]{{0,0},{-1,-1},{-51,62}})rows.add(amplified.stoneChunk(at[0],at[1],level,null));
        var overworld=new NoiseTerrain("minecraft:overworld",-7365753926806909212L);
        for(int[] at:new int[][]{{0,0},{-1,-1},{-25,48}})rows.add(overworld.stoneChunk(at[0],at[1],level,null));
        return rows;
    }
    private static void benchmark(boolean direct,int warmup,int rounds)throws Exception{
        if(warmup<1||rounds<1)throw new IllegalArgumentException("positive warmup and rounds");
        var fills=pinnedFills();var expected=new ArrayList<byte[]>();var digest=java.security.MessageDigest.getInstance("SHA-256");
        for(var fill:fills){byte[] b=encode(fill,false);check(Arrays.equals(b,encode(fill,true)),"real pinned fill encoding differs");
            expected.add(b);digest.update(b);}
        String sha=HexFormat.of().formatHex(digest.digest());
        var thread=java.lang.management.ManagementFactory.getThreadMXBean();
        var alloc=thread instanceof com.sun.management.ThreadMXBean a&&a.isThreadAllocatedMemorySupported()?a:null;
        if(alloc!=null&&!alloc.isThreadAllocatedMemoryEnabled())alloc.setThreadAllocatedMemoryEnabled(true);
        var os=java.lang.management.ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean o?o:null;
        long id=Thread.currentThread().threadId();
        for(int turn=0;turn<warmup+rounds;turn++){
            // Twelve complete six-fill encodes per measured batch;
            // every immutable output is compared after the timer.
            byte[][] results=new byte[12*fills.size()][];
            int at=0;long a0=alloc==null?0:alloc.getThreadAllocatedBytes(id),p0=os==null?-1:os.getProcessCpuTime(),c0=thread.getCurrentThreadCpuTime(),t0=System.nanoTime();
            for(int repeat=0;repeat<12;repeat++)for(var fill:fills)results[at++]=encode(fill,direct);
            long elapsed=System.nanoTime()-t0,cpu=thread.getCurrentThreadCpuTime()-c0,p1=os==null?-1:os.getProcessCpuTime(),
                    allocated=alloc==null?0:alloc.getThreadAllocatedBytes(id)-a0;
            for(int i=0;i<results.length;i++)check(Arrays.equals(results[i],expected.get(i%fills.size())),"timed filled output differs");
            if(turn>=warmup)System.out.printf(java.util.Locale.ROOT,"%s\t%d\t%d\t%d\t%d\t%d\t%s%n",
                    direct?"direct":"scalar",turn-warmup,elapsed,cpu,p0<0||p1<p0?-1:p1-p0,allocated,sha);
        }
    }
    private static void check(boolean yes,String what){if(!yes)throw new AssertionError(what);}
    public static void main(String[] args)throws Exception{
        if(args.length==4&&args[0].equals("--bench")){
            if(!Set.of("scalar","direct").contains(args[1]))throw new IllegalArgumentException("unknown filled encoding");
            benchmark(args[1].equals("direct"),Integer.parseInt(args[2]),Integer.parseInt(args[3]));return;
        }
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
        var cases=fixtures();out.writeInt(cases.size());
        for(var f:cases){
            var dense=f.dense;byte[] expected=encode(dense,false),actual=encode(dense,true);
            check(Arrays.equals(expected,actual),"direct dense raw bytes differ at "+f.mode);
            if(f.narrow!=null){
                check(Arrays.equals(expected,encode(f.narrow,false)),"scalar narrow raw bytes differ");
                check(Arrays.equals(expected,encode(f.narrow,true)),"direct narrow raw bytes differ");
            }else check(dense.terrainRunPairs()==null,"wide stock fallback must not select direct layout");
            out.writeInt(f.mode);out.writeInt(dense.level().minY());out.writeInt(dense.level().height());
            out.writeInt(actual.length);out.write(actual);
        }
        byte[] result=bytes.toByteArray();
        if(args.length==2&&args[0].equals("--native")){
            byte[] nativeBytes=Files.readAllBytes(Path.of(args[1]));
            check(Arrays.equals(result,nativeBytes),"actual native write_filled differs at "+Arrays.mismatch(result,nativeBytes)+" lengths "+result.length+"/"+nativeBytes.length);
        }
        if(args.length==2&&args[0].equals("--emit"))Files.write(Path.of(args[1]),result);
        check(result.length==113964&&SavedWorldWritePlan.digest(result).equals(NATIVE_SHA),"pinned native filled writer witness changed");
        System.out.println("native raw terrain runs: 8 filled profiles, "+result.length+" exact bytes, SHA-256 "+SavedWorldWritePlan.digest(result));
    }
}
