import java.lang.reflect.Method;
import java.net.*;
import java.nio.file.Path;
import java.util.*;

/** Dedicated isolated classloaders, all timed calls on this one OS/JVM thread. */
public final class SavedChunkDecodeAab {
    private record Slot(String id, URLClassLoader loader, Object impl, Method batch, String digest) {
        static Slot open(String id, boolean overlay, boolean global, String baseline, String candidate, String bench) throws Exception {
            var paths=new ArrayList<String>();
            if(overlay) paths.add(candidate);
            paths.add(bench);
            paths.add(baseline);
            var urls=new URL[paths.size()];
            for(int i=0;i<urls.length;i++) urls[i]=Path.of(paths.get(i)).toUri().toURL();
            var loader=new URLClassLoader(id,urls,ClassLoader.getPlatformClassLoader());
            Class<?> type=Class.forName("calcite.world.SavedChunkDecodeSlot",true,loader);
            Object impl=type.getConstructor(boolean.class).newInstance(global);
            String digest=(String)type.getMethod("digest").invoke(impl);
            return new Slot(id,loader,impl,type.getMethod("batch",int.class,int.class),digest);
        }
        long[][] run(int from,int count)throws Exception { return (long[][])batch.invoke(impl,from,count); }
    }
    public static void main(String[] args) throws Exception {
        if (args.length != 5 || (!args[4].equals("local") && !args[4].equals("global")))
            throw new IllegalArgumentException("BASE_CLASSES CANDIDATE_CLASSES BENCH_CLASSES FORK local|global");
        int fork=Integer.parseInt(args[3]);
        boolean global=args[4].equals("global");
        var slots=new ArrayList<Slot>();
        String[] names={"baseA","baseB","candidate"};
        // Rotate initialization and first warm call to separate order from the code.
        for(int i=0;i<3;i++){
            String mode=names[(fork+i)%3];
            slots.add(Slot.open(mode,mode.equals("candidate"),global,args[0],args[1],args[2]));
        }
        if(slots.stream().map(Slot::digest).distinct().count()!=1)throw new AssertionError("wire changed");
        int units=24;
        System.out.println("digest "+slots.getFirst().digest+" shape "+args[4]+" fork "+fork);
        var random=new Random(773421+fork);
        for(int round=0;round<120;round++){
            if((round%6)==0)Collections.shuffle(slots,random);
            // Cycle all six slot orders within every complete block, avoiding a fixed position bias.
            int[][] orders={{0,1,2},{1,2,0},{2,0,1},{2,1,0},{1,0,2},{0,2,1}};
            for(int at:orders[round%6]){
                var slot=slots.get(at);
                long[][] samples=slot.run(round*units,units);
                if(round>=72) for(int j=0;j<units;j++)System.out.printf(Locale.ROOT,
                        "%d %s %d %d %d %d%n",round,slot.id,j,samples[0][j],samples[1][j],samples[2][j]);
            }
        }
        for(var slot:slots)slot.loader.close();
    }
}
