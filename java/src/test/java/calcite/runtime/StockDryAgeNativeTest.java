package calcite.runtime;

import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.random.RandomGenerator;
import java.util.zip.GZIPInputStream;

/** Executed native dry age branches: every stock state, exact draws, light and state/event projection. */
public final class StockDryAgeNativeTest {
    static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    static record Row(int kind,int age,int side,int sky,int light,long seed,int state,List<String> trace,long random){
        int grown(){
            for(String line:trace)if(line.startsWith("W\t"))return Integer.parseInt(line.split("\t")[4]);
            return state;
        }
    }
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static int s(String name){return BlockStateSyntax.parse(R,name,false).state();}
    static List<Row> rows(String path)throws IOException{
        var out=new ArrayList<Row>();
        try(var in=path==null?new BufferedReader(new InputStreamReader(new GZIPInputStream(Objects.requireNonNull(
                StockDryAgeNativeTest.class.getResourceAsStream("stock-dry-age-native.tsv.gz"))),StandardCharsets.UTF_8))
                :Files.newBufferedReader(Path.of(path))){
            int kind=0,age=0,side=0,sky=0,light=0,state=0;long seed=0;List<String> trace=null;
            for(String line;(line=in.readLine())!=null;){
                String[] p=line.split("\t");
                if(p[0].equals("C")){
                    kind=Integer.parseInt(p[1]);age=Integer.parseInt(p[2]);side=Integer.parseInt(p[3]);
                    sky=Integer.parseInt(p[4]);light=Integer.parseInt(p[5]);seed=Long.parseLong(p[6]);state=Integer.parseInt(p[7]);trace=new ArrayList<>();
                }else if(p[0].equals("Q"))out.add(new Row(kind,age,side,sky,light,seed,state,List.copyOf(trace),Long.parseLong(p[1])));
                else trace.add(line);
            }
        }return out;
    }
    public static void main(String[] args)throws Exception{
        var rows=rows(args.length==0?null:args[0]);
        var known=new HashSet<Integer>();var identities=new HashMap<String,VanillaAgeTick.Result>();
        int draws=0,lights=0,grown=0,events=0,ripe=0,matureCocoa=0,skyFirst=0,blockFallback=0;
        int[] writes=new int[3];
        for(var row:rows){
            known.add(row.state);
            var trace=new ArrayList<String>();var rng=new WorldgenRandom.Legacy(row.seed);
            var random=new RandomGenerator(){
                public long nextLong(){throw new AssertionError("unexpected RNG");}
                public int nextInt(int bound){int v=rng.nextInt(bound);trace.add("D\t"+bound+"\t"+v);return v;}
            };
            var result=StockDryAgeTick.tick(row.state,()->{
                trace.add("L\t1\t8\t9\t8\t"+row.sky);
                if(row.sky>=9)return true;
                trace.add("L\t0\t8\t9\t8\t"+row.light);return row.light>=9;
            },random);
            if(result.state()!=row.state){
                trace.add("W\t8\t8\t8\t"+result.state()+"\t2");
                if(result.blockChangeEvent())trace.add("E\t8\t8\t8\tblock_change\t"+result.state());
                grown++;writes[row.kind]++;
            }
            if(!row.trace.equals(trace))throw new AssertionError(row+" -> "+trace);
            eq(row.random,rng.rawSeed());
            // Compare the existing dry-state results as well. All checked
            // outcomes should match; the change is the typed source dispatch.
            var legacyRandom=new WorldgenRandom.Legacy(row.seed);
            eq(result,VanillaAgeTick.tick(row.state,()->Math.max(row.sky,row.light),legacyRandom));
            eq(row.random,legacyRandom.rawSeed());
            var old=identities.putIfAbsent(row.state+"/"+result.state(),result);
            if(old!=null&&old!=result)throw new AssertionError("reconstructed dry age result");
            if(row.kind!=2&&row.age==3){eq(0,trace.size());ripe++;}
            if(row.kind==2&&row.age==2){eq(1,trace.size());matureCocoa++;}
            for(String line:trace)switch(line.charAt(0)){
                case 'D'->draws++;
                case 'L'->{lights++;if(line.startsWith("L\t1\t")&&row.sky>=9)skyFirst++;if(line.startsWith("L\t0\t"))blockFallback++;}
                case 'W'->{}
                case 'E'->events++;
                default->throw new AssertionError(line);
            }
        }
        eq(20,known.size());
        var refused=new RandomGenerator(){public long nextLong(){throw new AssertionError("unowned RNG");}};
        int outside=0;
        for(int state=0;state<R.blockStates().size();state++)if(!known.contains(state)){
            eq(null,StockDryAgeTick.tick(state,()->{throw new AssertionError("unowned brightness");},refused));outside++;
        }
        eq(true,Arrays.stream(writes).allMatch(n->n>0)&&events==writes[0]&&skyFirst>0&&blockFallback>0);
        System.out.println(rows.size()+" exact native dry age decisions across "+known.size()+" states; "+draws+" draws, "+lights+
                " ordered light reads, "+grown+" flag2 writes "+Arrays.toString(writes)+", "+events+" berry events, "+
                ripe+" mature no-draw berry/wart, "+matureCocoa+" mature cocoa draws, "+skyFirst+" bright sky short-circuits, "+
                blockFallback+" block-light fallbacks, "+outside+" non-owner states untouched; "+identities.size()+" immutable result projections");
    }
}
