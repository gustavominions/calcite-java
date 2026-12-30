package calcite.world;
import calcite.data.JsonReader;
import java.nio.file.*;
import java.lang.management.ManagementFactory;
import com.sun.management.ThreadMXBean;
import java.util.*;
import java.security.*;
public final class BenchmarkStockTerrainAllocation {
 static List<?> rows;
 static MessageDigest digest;
 static ThreadMXBean mx;
 static long thread;
 static long sweep()throws Exception{
  var result=new TerrainOracle.Result[rows.size()];
  long start=mx.getThreadAllocatedBytes(thread);
  for(int i=0;i<rows.size();i++)
   result[i]=TerrainOracle.run(SurfaceAssets.map(SurfaceAssets.map(rows.get(i)).get("input")),List.of());
  long bytes=mx.getThreadAllocatedBytes(thread)-start;
  for(int i=0;i<rows.size();i++){
   var row=SurfaceAssets.map(rows.get(i));
   if(!result[i].output().isEmpty()||result[i].blobs().size()!=1)throw new AssertionError("native output");
   byte[] body=result[i].blobs().getFirst();
   if(body.length!=SurfaceAssets.i(row.get("bytes"))||!HexFormat.of().formatHex(digest.digest(body)).equals(row.get("sha")))
    throw new AssertionError("native body bytes changed "+i);
  }
  return bytes;
 }
 public static void main(String[]a)throws Exception{
  rows=ClimateRouter.list(JsonReader.parseFrame(Files.readString(Path.of(a[0]))));
  digest=MessageDigest.getInstance("SHA-256");mx=(ThreadMXBean)ManagementFactory.getThreadMXBean();
  if(!mx.isThreadAllocatedMemorySupported())throw new AssertionError("alloc counter absent");
  mx.setThreadAllocatedMemoryEnabled(true);thread=Thread.currentThread().threadId();
  int warm=Integer.parseInt(a[1]),n=Integer.parseInt(a[2]);
  for(int i=0;i<warm;i++)sweep();
  long[] values=new long[n];
  for(int i=0;i<n;i++)values[i]=sweep();
  Arrays.sort(values);
  System.out.printf("median alloc bytes %d p95 %d samples %d exact native frames %d%n",values[n/2],values[(int)Math.ceil(.95*n)-1],n,(warm+n)*rows.size());
 }
}
