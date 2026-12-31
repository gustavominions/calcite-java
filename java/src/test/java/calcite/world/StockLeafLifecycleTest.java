package calcite.world;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Exact native local leaves flags, distance projection, shape queue and
 * scheduled distance/read cutoff matrix. */
public final class StockLeafLifecycleTest {
    public static int s(String n){return BlockStateSyntax.parse(VanillaWorldRegistries.v26_4_1(),n,false).state();}
    public static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    public static void main(String[] args)throws Exception{
        int[] reps=new int[9];reps[0]=s("oak_log");
        for(int d=1;d<=7;d++)reps[d]=s("oak_leaves[distance="+d+"]");
        reps[8]=s("air");
        int states=0,leaves=0,decays=0,supports=0,projections=0,shapes=0,scheduled=0,reads=0,changes=0;
        int current=-1,pattern=-1,nativeNext=-1,flags=0;
        var nativeReads=new ArrayList<Integer>();
        try(var input=args.length==0?new BufferedReader(new InputStreamReader(new GZIPInputStream(
                Objects.requireNonNull(StockLeafLifecycleTest.class.getResourceAsStream("stock-leaf-lifecycle-native.tsv.gz"))),java.nio.charset.StandardCharsets.UTF_8)):
                Files.newBufferedReader(Path.of(args[0]))){
            for(String line;(line=input.readLine())!=null;){
                String[] f=line.split("\t");
                switch(f[0]){
                    case "S"->{
                        int state=Integer.parseInt(f[1]),distance=Integer.parseInt(f[3]);
                        eq(states,state);eq(f[2].equals("1"),VanillaLeafStates.leaf(state));
                        eq(distance,VanillaLeafStates.distance(state));eq(f[4].equals("1"),VanillaLeafStates.decaying(state));
                        eq(f[5].equals("1"),VanillaLeafStates.wet(state));states++;
                        if(distance==0)supports++;if(VanillaLeafStates.leaf(state))leaves++;if(VanillaLeafStates.decaying(state))decays++;
                    }
                    case "P"->{eq(Integer.parseInt(f[3]),VanillaLeafStates.withDistance(Integer.parseInt(f[1]),Integer.parseInt(f[2])));projections++;}
                    case "H"->{
                        int state=Integer.parseInt(f[1]),neighbor=Integer.parseInt(f[2]);
                        eq(f[3].equals("1"),VanillaLeafStates.wet(state));
                        eq(f[4].equals("1"),VanillaLeafStates.schedulesDistance(state,neighbor));shapes++;
                    }
                    case "T"->{current=Integer.parseInt(f[1]);pattern=Integer.parseInt(f[2]);nativeReads.clear();nativeNext=current;flags=0;}
                    case "R"->nativeReads.add(Integer.parseInt(f[1]));
                    case "W"->{nativeNext=Integer.parseInt(f[1]);flags=Integer.parseInt(f[2]);}
                    case "Q"->{
                        final int scene=pattern;var actualReads=new ArrayList<Integer>();
                        int dist=VanillaLeafStates.scheduledDistance(d->{
                            actualReads.add(d);
                            int index=scene<6&&scene==d?0:scene==6?new int[]{5,7,4,2,6,7}[d]:8;
                            return reps[index];
                        });
                        int next=VanillaLeafStates.withDistance(current,dist);
                        eq(nativeReads,actualReads);eq(nativeNext,next);eq(flags,next==current?0:3);
                        scheduled++;reads+=actualReads.size();if(next!=current)changes++;
                    }
                    default->throw new AssertionError(line);
                }
            }
        }
        eq(37840,states);eq(392,leaves);eq(28,decays);eq(144,supports);
        System.out.println(states+" exact stock state classifications (leaf/support/decay/wet), "+projections+" distance projections, "+shapes+
                " shape decisions, "+scheduled+" scheduled distance ticks, "+reads+" ordered reads and "+changes+" changed states");
    }
}
