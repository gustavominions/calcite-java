package calcite.world;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Native local cactus/cane growth and exact support read order. */
public final class StockColumnPlantNativeTest {
    public static final BlockPos AT=new BlockPos(8,8,8);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    public record Row(int kind,int age,int height,int scene,long seed,int before,
                      List<BlockPos> reads,List<VanillaColumnTick.Edit> writes,long random){}
    public static int s(String n){return BlockStateSyntax.parse(R,n,false).state();}
    public static String name(Row row){return row.kind==0?"cactus":"sugar_cane";}
    public static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    public static int state(Row r,BlockPos p){
        int x=p.x(),y=p.y(),z=p.z();
        if(x==8&&z==8){
            if(y==8)return r.before;
            if(y<8&&y>8-r.height)return s(name(r)+"[age=0]");
            if(y==8-r.height)return s(r.kind==0?"sand":"dirt");
            if(y==9&&r.scene==1)return s("stone");
            if(y==10&&r.scene==3)return s("water");
        }
        if(y==9){
            if(r.scene==2&&x==7&&z==8)return s("stone");
            if(r.scene==4&&(x==8&&z==7||x==7&&z==8))return s("stone");
            if(r.scene==5&&x==9&&z==8)return s("lava");
            if(r.scene==6&&x==8&&z==9)return s("stone_slab");
        }
        return 0;
    }
    public static List<Row> rows(String path)throws IOException{
        var out=new ArrayList<Row>();int kind=0,age=0,height=0,scene=0,before=0;long seed=0;
        List<BlockPos> reads=null;List<VanillaColumnTick.Edit> writes=null;
        try(var in=path==null?new BufferedReader(new InputStreamReader(new GZIPInputStream(
                Objects.requireNonNull(StockColumnPlantNativeTest.class.getResourceAsStream("stock-column-plant-native.tsv.gz"))),java.nio.charset.StandardCharsets.UTF_8)):Files.newBufferedReader(Path.of(path))){
            for(String line;(line=in.readLine())!=null;){
                String[] f=line.split("\t");
                switch(f[0]){
                    case "S"->{kind=Integer.parseInt(f[1]);age=Integer.parseInt(f[2]);height=Integer.parseInt(f[3]);scene=Integer.parseInt(f[4]);seed=Long.parseLong(f[5]);before=Integer.parseInt(f[6]);reads=new ArrayList<>();writes=new ArrayList<>();}
                    case "R"->reads.add(pos(f));
                    case "W"->writes.add(new VanillaColumnTick.Edit(pos(f),Integer.parseInt(f[4]),Integer.parseInt(f[5])));
                    case "Q"->out.add(new Row(kind,age,height,scene,seed,before,List.copyOf(reads),List.copyOf(writes),Long.parseLong(f[1])));
                    default->throw new AssertionError(line);
                }
            }
        }return out;
    }
    private static BlockPos pos(String[] f){return new BlockPos(Integer.parseInt(f[1]),Integer.parseInt(f[2]),Integer.parseInt(f[3]));}
    public static void main(String[] args)throws Exception{
        var facts=StockFluidFacts.open(Path.of(args[0]));var rows=rows(args.length>1?args[1]:null);
        int reads=0,writes=0,hidden=0,flowers=0,upper=0;
        int flower=s("cactus_flower");
        for(var row:rows){
            var observed=new ArrayList<BlockPos>();var random=new WorldgenRandom.Legacy(row.seed());
            var actual=VanillaColumnTick.tick(row.before(),AT,p->{observed.add(p);return state(row,p);},
                    id->facts.solid(id)||facts.fluid(id)==2,
                    id->Set.of("minecraft:water","minecraft:lava").contains(R.blockName(R.blockType(id))),random);
            if(!row.reads.equals(observed)||!row.writes.equals(actual)||row.random!=random.rawSeed())
                throw new AssertionError(row+" -> "+observed+" "+actual+" rng="+random.rawSeed());
            reads+=observed.size();writes+=actual.size();
            for(var edit:actual){
                if(edit.flags()==260){eq(AT,edit.pos());eq(true,VanillaColumnTick.hiddenAgeTransition(row.before,edit.state()));hidden++;}
                if(edit.state()==flower)flowers++;
                else if(edit.flags()==3)upper++;
            }
        }
        // Complete same-state age authorization matrix, not a generic flags gate.
        int[] candidates=new int[34];for(int i=0;i<16;i++){
            candidates[i]=s("cactus[age="+i+"]");candidates[16+i]=s("sugar_cane[age="+i+"]");
        }candidates[32]=flower;candidates[33]=0;
        for(int i=0;i<candidates.length;i++)for(int j=0;j<candidates.length;j++)
            eq(i<32&&j==((i/16)*16+(i+1)%16),VanillaColumnTick.hiddenAgeTransition(candidates[i],candidates[j]));
        System.out.println(rows.size()+" exact native column plant decisions, "+reads+" ordered reads, "+writes+" writes including "+hidden+
                " hidden flags260 ages, "+flowers+" flowers, "+upper+" new heads; "+(candidates.length*candidates.length)+" exact age-transition gates");
    }
}
