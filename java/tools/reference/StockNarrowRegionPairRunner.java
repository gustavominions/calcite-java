import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Locale;

/** Independent original/candidate stock classes in one paired JVM fork. */
public final class StockNarrowRegionPairRunner {
    static Object session(String cp,boolean candidate)throws Exception{
        var urls=new ArrayList<URL>();for(String path:cp.split(":",-1))urls.add(Path.of(path).toUri().toURL());
        var loader=new URLClassLoader(urls.toArray(URL[]::new),ClassLoader.getPlatformClassLoader());
        return Class.forName("calcite.world.StockNarrowRegionTest$PairSession",true,loader).getConstructor(boolean.class).newInstance(candidate);
    }
    static long[] sample(Object session)throws Exception{return (long[])session.getClass().getMethod("sample").invoke(session);}
    public static void main(String[] args)throws Exception{
        var old=session(args[0],false);var newer=session(args[1],true);
        for(int warm=0;warm<5;warm++){sample(old);sample(newer);}
        for(int i=0;i<5;i++){
            long[] a,b;if(i%2==0){a=sample(old);b=sample(newer);}else{b=sample(newer);a=sample(old);}
            if(a[3]!=b[3])throw new AssertionError("state/height/mark/tick/palette hash changed "+Long.toHexString(a[3])+" "+Long.toHexString(b[3]));
            System.out.printf(Locale.ROOT,"%.3f/%.3f\t%.3f/%.3f\t%d/%d\t%016x\t%d/%d\t%d/%d%n",a[0]/1e6,b[0]/1e6,a[1]/1e6,b[1]/1e6,a[2],b[2],a[3],a[4],b[4],a[5],b[5]);
        }
    }
}
