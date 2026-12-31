package calcite.world;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Native source-extracted local growth decisions, exact coordinate read
 * order, f32 speed/bound and ordered crop/stem/pitcher writes. */
public final class StockCropGrowthTest {
    public static final BlockPos AT=new BlockPos(8,4,8);
    public static final String[] NAMES={"wheat","carrots","potatoes","beetroots","torchflower_crop","pumpkin_stem","melon_stem","pitcher_crop"};
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int[][] SIDES={{7,8},{9,8},{8,7},{8,9},{7,7},{9,7},{9,9},{7,9}};
    public record Tick(int kind,int age,int scene,long seed,int before,List<VanillaColumnTick.Edit> writes,long random){}
    private record Speed(int kind,int soil,int mask,List<BlockPos> reads,int bits,int bound){}
    private record Fixture(List<Speed> speeds,List<Tick> ticks){}
    public static int s(String n){return BlockStateSyntax.parse(R,n,false).state();}
    public static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    public static int light(Tick row){return row.scene==1?7:15;}
    private static int soil(Tick row){return row.scene==2?1:2;}
    private static int mask(Tick row){return row.scene==3?9:row.scene==4?16:0;}
    public static Map<BlockPos,Integer> grid(Tick row){return grid(row.kind,row.age,soil(row),mask(row),row.scene==5);}
    private static Map<BlockPos,Integer> grid(int kind,int age,int soil,int mask,boolean blocked){
        var values=new LinkedHashMap<BlockPos,Integer>();
        int center=s(NAMES[kind]+"[age="+age+"]"),same=s(NAMES[kind]+"[age=1]");
        int other=s((kind==1?"wheat":"carrots")+"[age=1]"),air=s("air"),stone=s("stone");
        for(int x=7,index=0;x<=9;x++)for(int z=7;z<=9;z++,index++){
            int wet=switch(soil){case 0->-1;case 1->0;case 2->7;case 3->index%3==0?-1:index%3==1?0:7;
                case 4->index==4?7:-1;default->index%8;};
            values.put(new BlockPos(x,3,z),wet<0?stone:s("farmland[moisture="+wet+"]"));
            int bit=-1;for(int i=0;i<SIDES.length;i++)if(SIDES[i][0]==x&&SIDES[i][1]==z)bit=i;
            int value=x==8&&z==8?center:bit>=0&&(mask&(1<<bit))!=0?same:index%2==0?other:air;
            values.put(new BlockPos(x,4,z),value);
        }
        int above=blocked?stone:kind==7&&age>=3?s("pitcher_crop[age="+age+",half=upper]"):air;
        values.put(new BlockPos(8,5,8),above);
        return values;
    }
    private static Fixture read(String path)throws IOException{
        var speeds=new ArrayList<Speed>();var ticks=new ArrayList<Tick>();
        List<BlockPos> reads=null;List<VanillaColumnTick.Edit> writes=null;int k=0,a=0,b=0,state=0;long seed=0;
        try(var in=path==null?new BufferedReader(new InputStreamReader(new GZIPInputStream(
                Objects.requireNonNull(StockCropGrowthTest.class.getResourceAsStream("stock-crop-growth-native.tsv.gz"))),java.nio.charset.StandardCharsets.UTF_8)):Files.newBufferedReader(Path.of(path))){
            for(String line;(line=in.readLine())!=null;){
                String[] f=line.split("\t");
                switch(f[0]){
                    case "S"->{k=Integer.parseInt(f[1]);a=Integer.parseInt(f[2]);b=Integer.parseInt(f[3]);reads=new ArrayList<>();}
                    case "R"->reads.add(pos(f,1));
                    case "V"->speeds.add(new Speed(k,a,b,List.copyOf(reads),Integer.parseUnsignedInt(f[1]),Integer.parseInt(f[2])));
                    case "T"->{k=Integer.parseInt(f[1]);a=Integer.parseInt(f[2]);b=Integer.parseInt(f[3]);seed=Long.parseLong(f[4]);state=Integer.parseInt(f[5]);writes=new ArrayList<>();}
                    case "W"->writes.add(new VanillaColumnTick.Edit(pos(f,1),Integer.parseInt(f[4]),Integer.parseInt(f[5])));
                    case "Q"->ticks.add(new Tick(k,a,b,seed,state,List.copyOf(writes),Long.parseLong(f[1])));
                    default->throw new AssertionError(line);
                }
            }
        }
        return new Fixture(speeds,ticks);
    }
    private static BlockPos pos(String[] f,int off){return new BlockPos(Integer.parseInt(f[off]),Integer.parseInt(f[off+1]),Integer.parseInt(f[off+2]));}
    public static List<Tick> ticks(String path)throws IOException{return read(path).ticks;}
    public static void main(String[] args)throws Exception{
        var fixture=read(args.length==0?null:args[0]);int count=0,reads=0,changed=0,writes=0,fruit=0,pitcher=0;
        for(var row:fixture.speeds){
            var grid=grid(row.kind,0,row.soil,row.mask,false);var trace=new ArrayList<BlockPos>();
            float speed=VanillaCropGrowth.speed(R.blockTypeId("minecraft:"+NAMES[row.kind]),AT,p->{trace.add(p);return grid.get(p);});
            if(!row.reads.equals(trace))throw new AssertionError(row.kind+" "+row.soil+" "+row.mask+": "+row.reads+" != "+trace);
            eq(row.bits,Float.floatToRawIntBits(speed));eq(row.bound,VanillaCropGrowth.bound(speed));
            count++;reads+=trace.size();
        }
        for(var row:fixture.ticks){
            var grid=grid(row);var random=new WorldgenRandom.Legacy(row.seed);eq(row.before,grid.get(AT));
            var block=(java.util.function.ToIntFunction<BlockPos>)p->grid.getOrDefault(p,0);
            List<VanillaColumnTick.Edit> actual;
            if(row.kind<=4){
                int next=VanillaCropTick.nextState(row.before,AT,block,()->light(row),random);
                actual=next==row.before?List.of():List.of(new VanillaColumnTick.Edit(AT,next,2));
            }else if(row.kind<7)actual=VanillaStemTick.tick(row.before,AT,block,()->light(row),random);
            else actual=VanillaPitcherTick.tick(row.before,AT,block,()->light(row),()->true,random);
            if(!row.writes.equals(actual)||row.random!=random.rawSeed())throw new AssertionError(row+" -> "+actual+" rng="+random.rawSeed());
            if(!actual.isEmpty())changed++;writes+=actual.size();
            if(actual.size()==2){if(row.kind<7)fruit++;else pitcher++;}
        }
        System.out.println(count+" exact native growth speeds/bounds, "+reads+" reads in native order; "+fixture.ticks.size()+" native tick decisions, "+changed+" changed, "+writes+" writes, "+fruit+" fruit pairs, "+pitcher+" pitcher pairs");
    }
}
