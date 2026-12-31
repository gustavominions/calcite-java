package calcite.runtime;

import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.random.RandomGenerator;
import java.util.zip.GZIPInputStream;

/** Executed native ordinary mushroom decisions, including reads after the density cap. */
public final class StockMushroomWalkNativeTest {
    static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    static final int BROWN=s("brown_mushroom"),RED=s("red_mushroom"),DIRT=s("dirt"),
            PODZOL=s("podzol"),FENCE=s("oak_fence"),SLAB=s("stone_slab"),STONE=s("stone");
    static record Row(int kind,int scene,long seed,int plant,List<String> trace,long random){
        boolean grew(){return trace.stream().anyMatch(line->line.startsWith("W\t"));}
        boolean missed(){return trace.size()==1;}
    }
    static int s(String n){return BlockStateSyntax.parse(R,n,false).state();}
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static int cell(Row row,int x,int y,int z){
        if(y==8){
            if(x==8&&z==8)return row.plant;
            if(z==7&&x>=5&&x<=8){
                if(row.scene==1)return row.plant;
                if(row.scene==2)return row.kind==0?RED:BROWN;
            }
            if(row.scene==7&&z==8&&(x==7||x==9))return STONE;
        }
        if(y==7)return switch(row.scene){case 4->PODZOL;case 5->FENCE;case 6->SLAB;default->DIRT;};
        return 0;
    }
    static int brightness(Row row){return row.scene==3||row.scene==4?13:0;}
    static List<Row> rows(String path)throws IOException {
        var out=new ArrayList<Row>();
        try(var in=path==null?new BufferedReader(new InputStreamReader(new GZIPInputStream(Objects.requireNonNull(
                StockMushroomWalkNativeTest.class.getResourceAsStream("stock-mushroom-walk-native.tsv.gz"))),StandardCharsets.UTF_8))
                :Files.newBufferedReader(Path.of(path))){
            int kind=0,scene=0,plant=0;long seed=0;
            List<String> trace=null;
            for(String line;(line=in.readLine())!=null;){
                String[] parts=line.split("\t");
                if(parts[0].equals("C")){
                    kind=Integer.parseInt(parts[1]);scene=Integer.parseInt(parts[2]);seed=Long.parseLong(parts[3]);plant=Integer.parseInt(parts[4]);trace=new ArrayList<>();
                }else if(parts[0].equals("Q"))out.add(new Row(kind,scene,seed,plant,List.copyOf(trace),Long.parseLong(parts[1])));
                else trace.add(line);
            }
        }return out;
    }
    static String read(String name,int x,int y,int z){return name+"\t"+x+"\t"+y+"\t"+z;}
    public static void main(String[] args)throws Exception{
        var facts=StockFluidFacts.open(Path.of(args[0]));var rows=rows(args.length>1?args[1]:null);
        int reads=0,writes=0,draws=0,cap=0,bright=0,overrides=0,fence=0,opposite=0,misses=0;
        for(var row:rows){
            var actual=new ArrayList<String>();var nativeRandom=new WorldgenRandom.Legacy(row.seed);
            var random=new RandomGenerator(){
                public long nextLong(){throw new AssertionError("unexpected RNG");}
                public int nextInt(int bound){
                    int v=nativeRandom.nextInt(bound);actual.add("D\t"+bound+"\t"+v);return v;
                }
            };
            var plot=new StockMushroomWalk.Plot(){
                public boolean begin(){return true;}
                public boolean inHeight(int y){return y>=0&&y<16;}
                public int spawnState(int x,int y,int z){actual.add(read("R",x,y,z));return cell(row,x,y,z);}
                public int state(int x,int y,int z){actual.add(read("S",x,y,z));return cell(row,x,y,z);}
                public int rawBrightness(int x,int y,int z){actual.add(read("L",x,y,z));return brightness(row);}
                public int centerSupport(int x,int y,int z,int state){return facts.centerSupport(state,1)?1:0;}
                public void grow(int x,int y,int z,int s){actual.add(read("W",x,y,z)+"\t"+s+"\t2");}
            };
            eq(true,StockMushroomWalk.tick(row.plant,8,8,8,plot,random));
            if(!row.trace.equals(actual))throw new AssertionError("mushroom "+row.kind+"/"+row.scene+"/"+row.seed+"\n"+row.trace+"\n"+actual);
            eq(row.random,nativeRandom.rawSeed());
            int count=0;
            for(String line:actual){
                switch(line.charAt(0)){
                    case 'R'->{count++;reads++;}
                    case 'S','L'->reads++;
                    case 'D'->draws++;
                    case 'W'->{writes++;if(row.scene==4)overrides++;if(row.scene==5)fence++;if(row.scene==2)opposite++;}
                    default->throw new AssertionError(line);
                }
            }
            if(row.missed())misses++;
            else if(row.scene==1){eq(243,count);eq(244,actual.size());cap++;}
            if(row.scene==3&&!row.missed()){eq(false,row.grew());bright++;}
        }
        eq(true,writes>0&&cap>0&&bright>0&&overrides>0&&fence>0&&opposite>0);
        System.out.println(rows.size()+" exact native mushroom decisions, "+reads+" ordered state/light reads, "+draws+" draws, "+writes+
                " flag2 growth writes; "+cap+" full-density cap, "+bright+" bright refusals, "+overrides+" bright override writes, "+fence+
                " center-only fence writes, "+opposite+" opposite-species writes, "+misses+" missed initial draws");
    }
}
