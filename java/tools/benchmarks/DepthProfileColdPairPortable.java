import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.lang.reflect.Method;
import java.lang.management.ManagementFactory;
import java.util.Locale;
import java.util.ArrayList;

/** Same-process cold-owner control. Pass two isolated classpaths containing
 * DepthProfileReuseBench and the corresponding production classes/resources. */
public final class DepthProfileColdPairPortable {
    static final com.sun.management.ThreadMXBean TIMER=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
    record Side(Method method,URLClassLoader loader) {
        static Side open(String classpath)throws Exception{
            var urls=new ArrayList<URL>();
            for(String entry:classpath.split(java.util.regex.Pattern.quote(java.io.File.pathSeparator)))
                urls.add(Path.of(entry).toUri().toURL());
            var loader=new URLClassLoader(urls.toArray(URL[]::new),ClassLoader.getPlatformClassLoader());
            var m=Class.forName("calcite.world.DepthProfileReuseBench",true,loader).getDeclaredMethod("sparse",int.class,long.class);
            m.setAccessible(true);
            return new Side(m,loader);
        }
        Result time(int n,long seed)throws Exception{
            long c=TIMER.getCurrentThreadCpuTime(),w=System.nanoTime(),a=TIMER.getCurrentThreadAllocatedBytes();
            long value=(Long)method.invoke(null,n,seed);
            return new Result((TIMER.getCurrentThreadCpuTime()-c)/1e6,(System.nanoTime()-w)/1e6,TIMER.getCurrentThreadAllocatedBytes()-a,value);
        }
    }
    record Result(double cpu,double wall,long allocated,long witness) {}
    public static void main(String[] args)throws Exception {
        TIMER.setThreadCpuTimeEnabled(true);TIMER.setThreadAllocatedMemoryEnabled(true);
        var a=Side.open(args[0]);var b=Side.open(args[1]);
        for(int i=-8;i<12;i++){
            boolean rev=(i&3)==1||(i&3)==2;
            long seed=42L+i;
            var x=(rev?b:a).time(20_000,seed);var y=(rev?a:b).time(20_000,seed);
            var ref=rev?y:x;var can=rev?x:y;
            if(ref.witness!=can.witness)throw new AssertionError("different sparse result");
            if(i>=0)System.out.printf(Locale.ROOT,"%d,%.6f,%.6f,%.6f,%.6f,%d,%d,%016x%n",
                    i,ref.cpu,can.cpu,ref.wall,can.wall,ref.allocated,can.allocated,ref.witness);
        }
    }
}
