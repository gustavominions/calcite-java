package calcite.world;

import java.io.*;
import java.lang.reflect.Method;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.Supplier;

/** Compare the complete ordinary authored placed-feature graph. Compiles
 * against either catalog API; both use one catalog and the same 299 names. */
public final class Prepare {
    private static volatile Object sink;
    private static final Supplier<StockStructureTemplates> NONE=()->null;
    private static final CarverProviders.Bounds BOUNDS=new CarverProviders.Bounds(-64,384,63);

    private static List<String> names()throws IOException{
        try(var in=new BufferedReader(new InputStreamReader(Objects.requireNonNull(Prepare.class.getResourceAsStream(
                "/calcite/world/native-stock-feature-catalog-graph.tsv")),StandardCharsets.UTF_8))){
            var names=new ArrayList<String>();
            for(String line;(line=in.readLine())!=null;)if(line.startsWith("placed|"))names.add(line.split("\\|")[1]);
            if(names.size()!=299)throw new AssertionError("missing authored names");
            return List.copyOf(names);
        }
    }
    private static long[] run(FeatureFacts facts,List<String> names,Method read,boolean old,
                              com.sun.management.ThreadMXBean bean)throws Exception{
        long a=bean.getCurrentThreadAllocatedBytes(),c=bean.getCurrentThreadCpuTime(),t=System.nanoTime();
        for(int i=0;i<8;i++){
            var catalog=new StockFeatureCatalog(facts,BOUNDS);
            var plans=new Object[names.size()];
            for(int n=0;n<plans.length;n++){
                String name="minecraft:"+names.get(n);
                plans[n]=old?read.invoke(null,name,catalog,NONE):read.invoke(null,name,catalog);
            }
            sink=plans;
        }
        return new long[]{System.nanoTime()-t,bean.getCurrentThreadCpuTime()-c,bean.getCurrentThreadAllocatedBytes()-a};
    }
    public static void main(String[] ignored)throws Exception{
        var facts=FeatureFacts.open(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_FEATURE_FACTS"))));
        var names=names();
        Method read;boolean old;
        try{read=PlacedBlockFeature.class.getDeclaredMethod("withStockCatalog",Object.class,StockFeatureCatalog.class);old=false;}
        catch(NoSuchMethodException before){read=PlacedBlockFeature.class.getDeclaredMethod(
                "withStockCatalog",Object.class,StockFeatureCatalog.class,Supplier.class);old=true;}
        var bean=ManagementFactory.getPlatformMXBean(com.sun.management.ThreadMXBean.class);
        for(int i=0;i<3;i++)run(facts,names,read,old,bean);
        var data=run(facts,names,read,old,bean);
        System.out.printf(Locale.ROOT,"%s 8x299 actual authored roots wall_ms=%.3f cpu_ms=%.3f alloc=%d%n",
                old?"before":"after",data[0]/1e6,data[1]/1e6,data[2]);
    }
}
