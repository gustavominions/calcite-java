import java.io.*;
import java.net.*;
import java.nio.file.*;
public class PhysicalPair {
    static String run(String cp)throws Exception {
        var entries=cp.split(":");
        var urls=new URL[entries.length];
        for(int i=0;i<entries.length;i++)urls[i]=Path.of(entries[i]).toUri().toURL();
        try(var loader=new URLClassLoader(urls,ClassLoader.getPlatformClassLoader())){
            var old=System.out;var buffer=new ByteArrayOutputStream();
            try(var capture=new PrintStream(buffer)){
                System.setOut(capture);
                Class.forName("calcite.world.StockEndSpikeSeedTest",true,loader).getMethod("main",String[].class).invoke(null,(Object)new String[0]);
            }finally{System.setOut(old);}
            return buffer.toString();
        }
    }
    public static void main(String[] args)throws Exception{
        String a=run(args[0]),b=run(args[1]);
        System.out.print(a);if(!a.equals(b)){System.out.print(b);throw new AssertionError("different physical trace");}
        System.out.println("physical old/new hashes identical within one JVM");
    }
}
