package calcite.runtime;

import calcite.game.BlockPos;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.random.RandomGenerator;
import java.util.zip.GZIPInputStream;

/** Native grass/mycelium flat layer shortcut versus scalar spread, exact RNG and reads. */
public final class StockFlatGrassNativeTest {
    static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    static final int DIRT=s("dirt"),STONE=s("stone"),SNOW=s("snow[layers=1]");
    record Row(int kind,int scene,int x,long seed,int state,List<String> trace,long random){
        boolean wrote(){return trace.stream().anyMatch(v->v.startsWith("W\t"));}
        boolean fast(){return trace.stream().filter(v->v.startsWith("R\t")).count()==1
                &&trace.stream().filter(v->v.startsWith("D\t")).count()==12;}
    }
    static int s(String n){return BlockStateSyntax.parse(R,n,false).state();}
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static int layer(Row row,int y){
        if(y==8)return row.state;
        if(row.scene==1&&y>=5&&y<=7||row.scene==2&&y==6)return DIRT;
        if(row.scene==3&&y==9)return STONE;
        if(row.scene==6&&y==9)return SNOW;
        return 0;
    }
    static int cell(Row row,BlockPos p){
        if(row.scene==5&&p.x()==9&&p.y()==8&&p.z()==8)return DIRT;
        return layer(row,p.y());
    }
    static List<Row> rows(String path)throws IOException{
        var out=new ArrayList<Row>();
        try(var in=path==null?new BufferedReader(new InputStreamReader(new GZIPInputStream(Objects.requireNonNull(
                StockFlatGrassNativeTest.class.getResourceAsStream("stock-flat-grass-native.tsv.gz"))),StandardCharsets.UTF_8))
                :Files.newBufferedReader(Path.of(path))){
            int kind=0,scene=0,x=0,state=0;long seed=0;List<String> trace=null;
            for(String line;(line=in.readLine())!=null;){
                String[] p=line.split("\t");
                if(p[0].equals("C")){
                    kind=Integer.parseInt(p[1]);scene=Integer.parseInt(p[2]);x=Integer.parseInt(p[3]);seed=Long.parseLong(p[4]);
                    state=Integer.parseInt(p[5]);trace=new ArrayList<>();
                }else if(p[0].equals("Q"))out.add(new Row(kind,scene,x,seed,state,List.copyOf(trace),Long.parseLong(p[1])));
                else trace.add(line);
            }
        }return out;
    }
    static String at(String type,BlockPos p){return type+"\t"+p.x()+"\t"+p.y()+"\t"+p.z();}
    public static void main(String[] args)throws Exception{
        var rows=rows(args.length==0?null:args[0]);
        int flat=0,layerReads=0,reads=0,draws=0,writes=0,flatFallback=0,cross=0,decayed=0;
        for(var row:rows){
            var trace=new ArrayList<String>();var changed=new HashMap<BlockPos,Integer>();
            var rng=new WorldgenRandom.Legacy(row.seed);
            var random=new RandomGenerator(){
                public long nextLong(){throw new AssertionError("unexpected RNG");}
                public int nextInt(int bound){int v=rng.nextInt(bound);trace.add("D\t"+bound+"\t"+v);return v;}
            };
            var plot=new LiveTerrainSpread.Plot(){
                public int state(BlockPos p){trace.add(at("R",p));return changed.getOrDefault(p,cell(row,p));}
                public boolean inHeight(int y){return y>=0&&y<16;}
                public boolean bright(BlockPos p){trace.add(at("B",p));return row.scene!=4;}
                public boolean flatAround(){trace.add("F\t"+row.x+"\t8");return row.scene!=5;}
                public int flatRow(int y){trace.add("L\t"+y);return layer(row,y);}
                public int fluidAmount(int state){return 0;}
                public boolean water(int state){return false;}
                public void write(BlockPos p,int state){trace.add(at("W",p)+"\t"+state+"\t3");changed.put(p,state);}
            };
            eq(true,LiveTerrainSpread.tickSource(row.state,new BlockPos(row.x,8,8),plot,random));
            if(!row.trace.equals(trace))throw new AssertionError(row+" -> "+trace);
            eq(row.random,rng.rawSeed());
            for(String line:trace)switch(line.charAt(0)){
                case 'R'->reads++;case 'L'->layerReads++;case 'D'->draws++;case 'W'->{writes++;if(row.scene==3)decayed++;}
                case 'F','B'->{}default->throw new AssertionError(line);
            }
            if(row.fast())flat++;
            if(row.scene==2)flatFallback++;
            if(row.scene==7)cross++;
        }
        eq(true,flat>0&&flatFallback>0&&cross>0&&decayed>0);
        System.out.println(rows.size()+" native grass/mycelium turns, "+flat+" flat no-target cuts, "+flatFallback+" flat possible-target fallback, "+
                cross+" edge scalar, "+reads+" state reads, "+layerReads+" exact layer reads, "+draws+" RNG draws, "+writes+" direct flag3 writes, "+decayed+" opaque decay");
    }
}
