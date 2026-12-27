package calcite.runtime;
import calcite.wire.NbtCodec.*;
import java.util.*;
import java.lang.management.ManagementFactory;
public final class StockStoragePrimitiveAllocationProbe {
  static volatile Object sink;
  public static void main(String[] args){
    var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
    if(!bean.isThreadAllocatedMemorySupported())throw new IllegalStateException();
    bean.setThreadAllocatedMemoryEnabled(true);long tid=Thread.currentThread().threadId();
    int[] a=new int[65536];for(int i=0;i<a.length;i++)a[i]=i;
    var root=new CompoundTag(Map.of("array",new IntArrayTag(a)));
    for(int i=0;i<40;i++){
      sink=StockStoragePath.find(root,"array[40000]");
      sink=StockStoragePath.edit(root,"array[40000]","set",List.of(new IntTag(i)),0);
    }
    long b=bean.getThreadAllocatedBytes(tid);
    for(int i=0;i<80;i++){
      sink=StockStoragePath.find(root,"array[40000]");
      sink=StockStoragePath.edit(root,"array[40000]","set",List.of(new IntTag(i)),0);
    }
    System.out.println(bean.getThreadAllocatedBytes(tid)-b);
  }
}
