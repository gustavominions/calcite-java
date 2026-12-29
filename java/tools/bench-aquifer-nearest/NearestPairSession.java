package calcite.world;
import java.util.*;
import java.lang.management.ManagementFactory;
public final class NearestPairSession {
 private static final int AIR=SurfaceAssets.state("minecraft:air"),WATER=SurfaceAssets.state("minecraft:water"),LAVA=SurfaceAssets.state("minecraft:lava"),SOLID=SurfaceAssets.state("minecraft:stone");
 private final TerrainAquifer[] owners={aquifer(0,-3,5),aquifer(42,-3,5),aquifer(7691288805808601729L,1256,1257)};
 private final NoiseTerrain n=new NoiseTerrain("minecraft:overworld",42);
 private final NoiseTerrain.Level level=new NoiseTerrain.Level(-64,384);
 private static TerrainAquifer aquifer(long seed,int cx,int cz){return new TerrainAquifer(new TerrainDensity("overworld",seed,false),seed,63,AIR,WATER,LAVA,SOLID,cx*16,-64,cz*16,cx*16+15,319,cz*16+15);}
 private static long run(TerrainAquifer a,int cx,int cz,int rounds){
  long h=0;
  for(int r=0;r<rounds;r++)for(int x=0;x<16;x++)for(int z=0;z<16;z++)for(int y=319;y>=-64;y--){
   int state=a.substance(cx*16+x,y,cz*16+z,(x+z+y)%13==0?.125f:-Math.floorMod(x^z^y,11)*.03125f);
   h=h*31+(state<<1)+(a.marksFluid()?1:0);
  }
  return h;
 }
 public long[] aquifer(){
  var bean=ManagementFactory.getThreadMXBean();
  long c=bean.getCurrentThreadCpuTime(),t=System.nanoTime();
  long h=run(owners[0],-3,5,12)^run(owners[1],-3,5,12)^run(owners[2],1256,1257,12);
  return new long[]{System.nanoTime()-t,bean.getCurrentThreadCpuTime()-c,h};
 }
 public long[] terrain(){
  var bean=ManagementFactory.getThreadMXBean();
  ArrayList<NoiseTerrain.Chunk> chunks=new ArrayList<>(12);
  long c=bean.getCurrentThreadCpuTime(),t=System.nanoTime();
  for(int i=0;i<12;i++)chunks.add(n.chunk(i%3-3,i/3+4,level));
  long w=System.nanoTime()-t,cpu=bean.getCurrentThreadCpuTime()-c,h=0;
  for(var chunk:chunks)for(int y=-64;y<320;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)h=h*31+chunk.state(x,y,z);
  return new long[]{w,cpu,h};
 }
}
