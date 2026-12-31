package calcite.runtime;

import calcite.game.BlockPos;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.random.RandomGenerator;
import java.util.zip.GZIPInputStream;

/** Executed native local flower growth, mature/blocked refusal, ordered events and reads. */
public final class StockChorusFlowerNativeTest {
    static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    static final int PLANT=s("chorus_plant"),STONE=s("stone"),END=s("end_stone");
    static record Row(int scene,int age,int y,long seed,int flower,List<String> trace,long random){
        String outcome(){
            String event=trace.stream().filter(line->line.startsWith("E\t")).findFirst().orElse("");
            if(event.isEmpty())return "quiet";
            if(event.endsWith("\t1034\t0"))return "dead";
            return event.startsWith("E\t8\t"+(y+1)+"\t8\t")?"vertical":"branch";
        }
    }
    static int s(String n){return BlockStateSyntax.parse(R,n,false).state();}
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static int cell(Row r,int x,int y,int z){
        if(y<0||y>=16)return 0;
        if(x==8&&z==8){
            if(y==r.y)return r.flower;
            if(r.scene==1&&y==r.y+1)return STONE;
            if(r.scene==2&&y==r.y+2)return STONE;
            if(r.scene>=3&&r.scene<=6){
                int n=switch(r.scene){case 3->1;case 4->2;case 5->4;default->5;};
                if(y<r.y&&y>=r.y-n)return PLANT;
                if(y==r.y-n-1)return r.scene==6?STONE:END;
            }else if(r.scene!=7&&y==r.y-1)return END;
        }
        if(r.scene==4&&y==r.y+1&&z==7&&x==8)return STONE;
        if(r.scene==5&&y==r.y&&z==7&&x==8)return STONE;
        if(r.scene==7&&y==r.y-1&&z==7&&x==8)return STONE;
        return 0;
    }
    static List<Row> rows(String path)throws IOException{
        var out=new ArrayList<Row>();
        try(var in=path==null?new BufferedReader(new InputStreamReader(new GZIPInputStream(Objects.requireNonNull(
                StockChorusFlowerNativeTest.class.getResourceAsStream("stock-chorus-flower-native.tsv.gz"))),StandardCharsets.UTF_8))
                :Files.newBufferedReader(Path.of(path))){
            int scene=0,age=0,y=0,flower=0;long seed=0;List<String> trace=null;
            for(String line;(line=in.readLine())!=null;){
                String[] parts=line.split("\t");
                if(parts[0].equals("C")){
                    scene=Integer.parseInt(parts[1]);age=Integer.parseInt(parts[2]);y=Integer.parseInt(parts[3]);
                    seed=Long.parseLong(parts[4]);flower=Integer.parseInt(parts[5]);trace=new ArrayList<>();
                }else if(parts[0].equals("Q"))out.add(new Row(scene,age,y,seed,flower,List.copyOf(trace),Long.parseLong(parts[1])));
                else trace.add(line);
            }
        }return out;
    }
    static String at(String type,BlockPos p){return type+"\t"+p.x()+"\t"+p.y()+"\t"+p.z();}
    static BlockPos pos(String entry){
        String[] a=entry.split("\t");
        return new BlockPos(Integer.parseInt(a[1]),Integer.parseInt(a[2]),Integer.parseInt(a[3]));
    }
    public static void main(String[] args)throws Exception{
        var rows=rows(args.length==0?null:args[0]);
        int reads=0,draws=0,writes=0,events=0,branches=0,vertical=0,dead=0,quiet=0,sideEvents=0;
        for(var row:rows){
            var actual=new ArrayList<String>();var edited=new HashMap<BlockPos,Integer>();var nativeRandom=new WorldgenRandom.Legacy(row.seed);
            var random=new RandomGenerator(){
                public long nextLong(){throw new AssertionError("unexpected RNG");}
                public int nextInt(int bound){
                    int v=nativeRandom.nextInt(bound);actual.add("D\t"+bound+"\t"+v);return v;
                }
            };
            var plot=new LiveChorusGrowth.Plot(){
                public int state(BlockPos p){actual.add(at("R",p));return edited.getOrDefault(p,cell(row,p.x(),p.y(),p.z()));}
                public boolean inHeight(int y){return y>=0&&y<16;}
                public boolean ready(){return true;}
                public boolean writable(BlockPos p,int state){return true;}
                public boolean write(BlockPos p,int state){actual.add(at("W",p)+"\t"+state+"\t2");edited.put(p,state);return true;}
                public void event(BlockPos p,int id){actual.add(at("E",p)+"\t"+id+"\t0");}
            };
            eq(true,LiveChorusGrowth.tickSource(row.flower,new BlockPos(8,row.y,8),plot,random));
            if(!row.trace.equals(actual))throw new AssertionError(row+" -> "+actual);
            eq(row.random,nativeRandom.rawSeed());
            for(String line:actual)switch(line.charAt(0)){
                case 'R'->reads++;case 'D'->draws++;case 'W'->writes++;
                case 'E'->{events++;if(!line.startsWith("E\t8\t")||!pos(line).equals(new BlockPos(8,row.y+1,8))&&!pos(line).equals(new BlockPos(8,row.y,8)))sideEvents++;}
                default->throw new AssertionError(line);
            }
            switch(row.outcome()){
                case "vertical"->vertical++;case "branch"->branches++;case "dead"->dead++;case "quiet"->quiet++;
                default->throw new AssertionError(row);
            }
        }
        eq(true,vertical>0&&branches>0&&dead>0&&quiet>0&&sideEvents>=branches);
        System.out.println(rows.size()+" exact native chorus turns; "+reads+" ordered reads, "+draws+" exact draws, "+writes+
                " direct flags2 writes, "+events+" ordered events; "+vertical+" vertical, "+branches+" branch ("+sideEvents+" side events), "+dead+" dead, "+quiet+" quiet");
    }
}
