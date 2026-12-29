import java.net.*;import java.nio.file.*;import java.util.*;
public class PairRunner {
 static Object open(String cp)throws Exception{
  var u=new ArrayList<URL>();for(var p:cp.split(":"))u.add(Path.of(p).toUri().toURL());
  var l=new URLClassLoader(u.toArray(URL[]::new),ClassLoader.getPlatformClassLoader());
  return Class.forName("calcite.world.NearestPairSession",true,l).getConstructor().newInstance();
 }
 static long[] run(Object x,String m)throws Exception{return (long[])x.getClass().getMethod(m).invoke(x);}
 public static void main(String[] args)throws Exception{
  var a=open(args[0]);var b=open(args[1]);
  for(int i=0;i<6;i++)for(String m:List.of("aquifer","terrain")){run(a,m);run(b,m);}
  for(int i=0;i<7;i++){
   for(String m:List.of("aquifer","terrain")){
    long[] x,y;if(i%2==0){x=run(a,m);y=run(b,m);}else{y=run(b,m);x=run(a,m);}
    if(x[2]!=y[2])throw new AssertionError(m);
    System.out.printf(Locale.ROOT,"%s|%.3f|%.3f|%.3f|%.3f|%d%n",m,x[0]/1e6,y[0]/1e6,x[1]/1e6,y[1]/1e6,x[2]);
   }
  }
 }
}
