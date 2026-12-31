package calcite.runtime;

import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.random.RandomGenerator;
import java.util.zip.GZIPInputStream;

/** Executed stock bamboo growth source, including vertical scan and lower leaves. */
public final class StockBambooSourceNativeTest {
    static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    static final int DIRT=s("dirt"),STONE=s("stone");
    static final int Y=20;
    record Row(int index,int height,int scene,long seed,int top,int lower,int leaved,int sky,int light,List<String> trace,long random){
        boolean grew(){return trace.stream().anyMatch(line->line.startsWith("W\t8\t21\t8\t"));}
        int newTop(){
            for(String line:trace)if(line.startsWith("W\t8\t21\t8\t"))return Integer.parseInt(line.split("\t")[4]);
            return 0;
        }
    }
    static int s(String n){return BlockStateSyntax.parse(R,n,false).state();}
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static int initial(Row row,int y){
        if(y==Y)return row.top;
        if(y==Y+1&&row.scene==2)return STONE;
        if(y<Y&&y>Y-row.height)return row.scene==1&&y>=Y-2?row.leaved:row.lower;
        if(y==Y-row.height)return DIRT;
        return 0;
    }
    static List<Row> rows(String path)throws IOException{
        var out=new ArrayList<Row>();
        try(var in=path==null?new BufferedReader(new InputStreamReader(new GZIPInputStream(Objects.requireNonNull(
                StockBambooSourceNativeTest.class.getResourceAsStream("stock-bamboo-source-native.tsv.gz"))),StandardCharsets.UTF_8))
                :Files.newBufferedReader(Path.of(path))){
            int index=0,height=0,scene=0,top=0,lower=0,leaved=0,sky=0,light=0;long seed=0;List<String> trace=null;
            for(String line;(line=in.readLine())!=null;){
                String[] p=line.split("\t");
                if(p[0].equals("C")){
                    index=Integer.parseInt(p[1]);height=Integer.parseInt(p[2]);scene=Integer.parseInt(p[3]);seed=Long.parseLong(p[4]);
                    top=Integer.parseInt(p[5]);lower=Integer.parseInt(p[6]);leaved=Integer.parseInt(p[7]);sky=Integer.parseInt(p[8]);
                    light=Integer.parseInt(p[9]);trace=new ArrayList<>();
                }else if(p[0].equals("Q"))out.add(new Row(index,height,scene,seed,top,lower,leaved,sky,light,List.copyOf(trace),Long.parseLong(p[1])));
                else trace.add(line);
            }
        }return out;
    }
    public static void main(String[] args)throws Exception{
        var rows=rows(args.length==0?null:args[0]);var states=new HashSet<Integer>();
        int reads=0,localReads=0,integers=0,floats=0,lights=0,writes=0,lower=0,saplings=0,heads=0,cap=0,stopped=0,terminal=0;
        for(var row:rows){
            states.add(row.top);var trace=new ArrayList<String>();var edited=new HashMap<Integer,Integer>();
            var rng=new WorldgenRandom.Legacy(row.seed);
            var random=new RandomGenerator(){
                public long nextLong(){throw new AssertionError("unexpected RNG");}
                public int nextInt(int bound){int v=rng.nextInt(bound);trace.add("D\t"+bound+"\t"+v);return v;}
                public float nextFloat(){float v=rng.nextFloat();trace.add("F\t"+(int)(v*16777216F));return v;}
            };
            var admitted=new boolean[1];var local=new int[1];
            var plot=new LiveBambooGrowth.Plot(){
                public int state(int y){
                    trace.add("R\t8\t"+y+"\t8");if(admitted[0])local[0]++;
                    return edited.getOrDefault(y,initial(row,y));
                }
                public boolean bright(int y,boolean sapling){
                    trace.add("L\t1\t8\t"+y+"\t8\t"+row.sky);
                    if(sapling&&row.sky>=9)return true;
                    trace.add("L\t0\t8\t"+y+"\t8\t"+row.light);return Math.max(row.sky,row.light)>=9;
                }
                public boolean ready(){admitted[0]=true;return true;}
                public boolean writable(int y,int state){return true;}
                public void write(int y,int state){trace.add("W\t8\t"+y+"\t8\t"+state+"\t3");edited.put(y,state);}
            };
            eq(true,LiveBambooGrowth.tickSource(row.top,Y,plot,random));
            if(!row.trace.equals(trace))throw new AssertionError(row+" -> "+trace);
            eq(row.random,rng.rawSeed());localReads+=local[0];
            if(row.index<12&&(row.index&1)==1){eq(0,trace.size());terminal++;}
            if(admitted[0]&&row.height>=16){eq(false,row.grew());cap++;}
            if(row.grew()){
                if(row.index==12)saplings++;
                else{heads++;if(R.commandText(row.newTop()).contains("stage=1"))stopped++;}
            }
            for(String line:trace)switch(line.charAt(0)){
                case 'R'->reads++;case 'L'->lights++;case 'D'->integers++;case 'F'->floats++;
                case 'W'->{writes++;if(!line.startsWith("W\t8\t21\t8\t"))lower++;}
                default->throw new AssertionError(line);
            }
        }
        eq(13,states.size());eq(true,localReads>0&&lower>0&&saplings>0&&heads>0&&cap>0&&stopped>0&&terminal>0);
        System.out.println(rows.size()+" exact native stock bamboo turns across "+states.size()+" states; "+reads+" ordered state reads ("+
                localReads+" post-admission same-column reads), "+lights+" light reads, "+integers+" int and "+floats+
                " float draws, "+writes+" explicit flag3 writes incl "+lower+" lower leaves, "+saplings+" sapling and "+heads+
                " stalk heads ("+stopped+" stopped stage), "+cap+" height-cap, "+terminal+" terminal no-draw");
    }
}
