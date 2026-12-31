import java.io.*;
import java.net.*;
import java.nio.file.*;
public class PhysicalPair {
    static String run(String cp,String entry,String[] targetArgs)throws Exception {
        var entries=cp.split(":");
        var urls=new URL[entries.length];
        for(int i=0;i<entries.length;i++)urls[i]=Path.of(entries[i]).toUri().toURL();
        try(var loader=new URLClassLoader(urls,ClassLoader.getPlatformClassLoader())){
            var old=System.out;var buffer=new ByteArrayOutputStream();
            try(var capture=new PrintStream(buffer)){
                System.setOut(capture);
                Class.forName(entry,true,loader).getMethod("main",String[].class).invoke(null,(Object)targetArgs);
            }finally{System.setOut(old);}
            return buffer.toString();
        }
    }
    public static void main(String[] args)throws Exception{
        String entry=args.length>=3?args[2]:"calcite.world.StockEndSpikeSeedTest";
        String[] targetArgs=args.length>3?java.util.Arrays.copyOfRange(args,3,args.length):new String[0];
        String a=run(args[0],entry,targetArgs),b=run(args[1],entry,targetArgs);
        System.out.print(a);if(!a.equals(b)){System.out.print(b);throw new AssertionError("different physical trace");}
        System.out.println("physical old/new hashes identical within one JVM");
    }
}
