package calcite.world;
import java.io.*;import java.lang.management.*;import java.security.*;import java.util.*;
public final class TerrainRunBench {
 static byte[] encode(NoiseTerrain.Chunk c)throws IOException{var out=new ByteArrayOutputStream();TerrainOracle.writeChunk(c,new DataOutputStream(out));return out.toByteArray();}
 public static void main(String[] args)throws Exception{
  var chunks=new ArrayList<NoiseTerrain.Chunk>();var level=new NoiseTerrain.Level(-64,384);
  for(String k:new String[]{"overworld","amplified"}){
   var t=new NoiseTerrain(k,73);
   for(int i=0;i<3;i++)chunks.add(t.stoneChunk(i-1,2*i-1,level,null));
  }
  for(int i=0;i<120;i++)for(var c:chunks)encode(c);
  var mx=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
  if(!mx.isThreadCpuTimeEnabled())mx.setThreadCpuTimeEnabled(true);
  if(!mx.isThreadAllocatedMemoryEnabled())mx.setThreadAllocatedMemoryEnabled(true);
  var digest=MessageDigest.getInstance("SHA-256");long cpu=mx.getCurrentThreadCpuTime(),alloc=mx.getThreadAllocatedBytes(Thread.currentThread().threadId()),wall=System.nanoTime();
  for(int i=0;i<300;i++)for(var c:chunks)digest.update(encode(c));
  System.out.printf(Locale.ROOT,"cpu_ms %.3f wall_ms %.3f bytes %d digest %s%n",(mx.getCurrentThreadCpuTime()-cpu)/1e6,(System.nanoTime()-wall)/1e6,mx.getThreadAllocatedBytes(Thread.currentThread().threadId())-alloc,HexFormat.of().formatHex(digest.digest()));
 }
}
