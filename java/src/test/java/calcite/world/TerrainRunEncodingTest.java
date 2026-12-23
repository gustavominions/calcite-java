package calcite.world;
import java.io.*;
import java.util.*;
public final class TerrainRunEncodingTest {
 public static void main(String[] args)throws IOException {
  Random random=new Random(34);long cells=0;
  for(int h:new int[]{16,64,384,1024})for(int mode=0;mode<4;mode++){
   int[] states=new int[h*256],floor=new int[256],surface=new int[256];
   for(int i=0;i<states.length;i++) states[i]=switch(mode){case 0->2;case 1->i&1;case 2->random.nextInt(70001);default->i/33%16;};
   for(int i=0;i<256;i++){floor[i]=random.nextInt(h);surface[i]=random.nextInt(h);}
   var marks=new ArrayList<List<Integer>>();for(int i=0;i<h/16;i++)marks.add(List.of(i,4095-i));
   var chunk=new NoiseTerrain.Chunk(new NoiseTerrain.Level(-64,h),states,floor,surface,marks);
   var expected=new ByteArrayOutputStream();var out=new DataOutputStream(expected);
   var runs=new ArrayList<int[]>();
   for(int y=-64;y<-64+h;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
    int id=chunk.state(x,y,z);
    if(!runs.isEmpty()&&runs.getLast()[0]==id)runs.getLast()[1]++;
    else runs.add(new int[]{id,1});
   }
   out.writeInt(runs.size());for(int[] pair:runs){out.writeInt(pair[0]);out.writeInt(pair[1]);}
   for(int n:floor)out.writeInt(n);for(int n:surface)out.writeInt(n);
   for(var section:marks){out.writeInt(section.size());for(int n:section)out.writeInt(n);}
   var actual=new ByteArrayOutputStream();TerrainOracle.writeChunk(chunk,new DataOutputStream(actual));
   if(!Arrays.equals(expected.toByteArray(),actual.toByteArray()))throw new AssertionError(h+" "+mode);
   cells+=states.length;
  }
  System.out.println(cells+" exact encoded cells including worst-case alternating runs");
 }
}
