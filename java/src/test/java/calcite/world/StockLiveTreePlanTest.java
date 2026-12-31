package calcite.world;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Compare ordered live native tree journal and deferred edge faces (not a detached vegetation hash). */
public final class StockLiveTreePlanTest {
    private static final BlockPos AT=new BlockPos(8,5,8);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int SHELF=R.blockTypeId("minecraft:shelf_mushroom"),PODZOL=s("podzol[snowy=false]");
    private static final String[] NAMES={"oak_sapling","birch_sapling","spruce_sapling","jungle_sapling","acacia_sapling","cherry_sapling","dark_oak_sapling","pale_oak_sapling","poplar_sapling","spruce_sapling"};
    private record Row(int kind,int seed,int scene,String feature,boolean success,long random,List<String> writes,List<StockLiveTreePlan.Face> edges){}
    private static int s(String n){return BlockStateSyntax.parse(R,n,false).state();}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static List<Row> rows(BufferedReader input)throws IOException{
        var out=new ArrayList<Row>();Row row=null;
        for(String line;(line=input.readLine())!=null;){
            String[] f=line.split("\t");switch(f[0]){
                case "S"->{ row=new Row(Integer.parseInt(f[1]),Integer.parseInt(f[2]),Integer.parseInt(f[3]),f[4].substring(10),f[5].equals("1"),Long.parseLong(f[6]),new ArrayList<>(),new ArrayList<>());out.add(row);}
                case "W"->row.writes.add(line.substring(2));
                case "E"->{int x=Integer.parseInt(f[1]),y=Integer.parseInt(f[2]),z=Integer.parseInt(f[3]),xs=Integer.parseInt(f[4]),ys=Integer.parseInt(f[5]),zs=Integer.parseInt(f[6]);eq("3",f[7]);var shape=new TreeVoxelShape(x,y,z,xs,ys,zs);String bits=f[8];eq(xs*ys*zs,bits.length());
                    for(int a=0;a<xs;a++)for(int b=0;b<ys;b++)for(int c=0;c<zs;c++)if(bits.charAt((a*ys+b)*zs+c)=='1')shape.fill(x+a,y+b,z+c);
                    var destination=row.edges;shape.faces((p,d)->destination.add(new StockLiveTreePlan.Face(new BlockPos(p.x(),p.y(),p.z()),d)));
                }
                case "T" -> {} // actual edge tick persistence is tested by the runtime owner
                default->throw new AssertionError(line);
            }
        }
        return out;
    }
    public static void main(String[] a)throws Exception{
        Path facts=Path.of(a[0]);var planner=StockLiveTreePlan.open(facts);int scenes=0,success=0,writes=0,edges=0,shelves=0,podzols=0;
        var shelfTrees=new HashSet<String>();var giantTrees=new HashSet<String>();
        List<Row> rows;
        try(var f=a.length>1?Files.newBufferedReader(Path.of(a[1])):new BufferedReader(new InputStreamReader(new java.util.zip.GZIPInputStream(
                Objects.requireNonNull(StockLiveTreePlanTest.class.getResourceAsStream("stock-live-tree-native.tsv.gz"))),java.nio.charset.StandardCharsets.UTF_8))){rows=rows(f);}
        for(var row:rows){
            boolean giant=row.kind==9;var at=giant?new BlockPos(row.scene==3?15:8,8,row.scene==3?15:8):AT;
            var chunks=new ArrayList<WorldChunk>();for(int i=0;i<9;i++){
                var w=new WorldChunk(0,giant?4:2,ChunkProperties.vanilla26_4_1());
                int ox=(i%3-1)*16,oz=(i/3-1)*16;
                for(int z=0;z<16;z++)for(int x=0;x<16;x++)w.setBlock(x,StockLiveTreeTestTerrain.groundY(at.y(),giant,row.scene,x+ox,z+oz),z,
                        StockLiveTreeTestTerrain.ground(giant,row.scene,x+ox,z+oz));chunks.add(w);
            }
            var sources=new ArrayList<BlockPos>();int width=row.kind>=6&&row.kind!=8?2:1;
            for(int z=0;z<width;z++)for(int x=0;x<width;x++){
                var p=new BlockPos(at.x()+x,at.y(),at.z()+z);sources.add(p);chunks.get(((p.z()>>4)+1)*3+((p.x()>>4)+1)).setBlock(p.x()&15,p.y(),p.z()&15,s(NAMES[row.kind]+"[stage=1]"));
            }
            if(row.scene==1)chunks.get(4).setBlock(8,at.y()+1,8,s("stone"));
            var r=new WorldgenRandom.Legacy(row.seed);eq(0,r.nextInt(7));
            if(row.kind==2)r.nextInt(2);
            if(row.kind==3)r.nextInt(1);
            if(row.kind==0)eq(row.feature,r.nextInt(10)<9?"oak":"fancy_oak");
            else if(row.kind==8)eq(row.feature,List.of("red_poplar","orange_poplar","yellow_poplar").get(r.nextInt(3)));
            else if(giant)eq(row.feature,r.nextInt(2)==0?"mega_spruce":"mega_pine");
            else r.nextInt(1);
            var plan=planner.prepare(row.feature,at,sources,chunks,r.snapshot()).orElseThrow(()->new AssertionError("planner refused "+row.feature+" "+row.seed+" "+row.scene));
            try{
                eq(row.success,plan.success());eq(row.random,plan.random().seed());
                var actual=plan.journal().stream().map(w->w.pos().x()+"\t"+w.pos().y()+"\t"+w.pos().z()+"\t"+w.after()+"\t"+w.flags()).toList();
                int mismatch=0;while(mismatch<actual.size()&&mismatch<row.writes.size()&&actual.get(mismatch).equals(row.writes.get(mismatch)))mismatch++;
                if(mismatch!=actual.size()||mismatch!=row.writes.size())throw new AssertionError("native writes @"+mismatch+" expected "+(mismatch<row.writes.size()?row.writes.get(mismatch):"END")+" got "+(mismatch<actual.size()?actual.get(mismatch):"END"));
                eq(row.edges,plan.edges());
                for(var w:plan.edits()){
                    eq(true,StockLiveTreePlan.validWrite(w));
                    if(R.blockType(w.after())==SHELF){shelves++;shelfTrees.add(row.feature);}
                    if(w.after()==PODZOL){podzols++;giantTrees.add(row.feature);}
                }
            }catch(AssertionError e){throw new AssertionError(row.feature+" seed="+row.seed+" scene="+row.scene,e);}
            scenes++;if(row.success)success++;writes+=row.writes.size();edges+=row.edges.size();
        }
        if(rows.stream().anyMatch(r->r.kind==8))eq(Set.of("red_poplar","orange_poplar","yellow_poplar"),shelfTrees);
        if(rows.stream().anyMatch(r->r.kind==9))eq(Set.of("mega_spruce","mega_pine"),giantTrees);
        System.out.println(scenes+" native live tree journals "+success+" placed, "+writes+" exact ordered writes and "+edges+" edge faces, "+shelves+" attached shelves, "+podzols+" ordered podzol writes");
    }
}
