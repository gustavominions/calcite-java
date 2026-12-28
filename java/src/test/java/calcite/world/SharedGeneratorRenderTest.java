package calcite.world;

import calcite.world.SavedMapRenderer.*;
import calcite.world.SceneCamera.Camera;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;

/** Actual map, reversed cut and 3D outside-reference owners: shared vs original private renderer. */
public final class SharedGeneratorRenderTest {
    private static void check(boolean yes,String name){if(!yes)throw new AssertionError(name);}
    private static byte[] png(BufferedImage image)throws IOException{
        var bytes=new ByteArrayOutputStream();
        if(!ImageIO.write(image,"png",bytes))throw new IOException("PNG writer unavailable");
        return bytes.toByteArray();
    }
    private static int exactBytes,pixels;
    private static void compare(BufferedImage a,BufferedImage b,String what)throws IOException{
        check(a.getWidth()==b.getWidth()&&a.getHeight()==b.getHeight(),what+" geometry");
        byte[] expected=png(b);
        check(Arrays.equals(png(a),expected),what+" PNG changed");
        exactBytes+=expected.length;pixels+=a.getWidth()*a.getHeight();
    }
    private static void order(List<ChunkPos> a,List<ChunkPos> b,StockGeneratorRenderer.GenerationReceipt shared,
                              StockGeneratorRenderer.GenerationReceipt independent){
        check(a.equals(b)&&Set.copyOf(a).size()==a.size(),"private Anvil publication order");
        check(shared.centers()==a.size()&&independent.centers()==a.size(),"actual generated centers");
        check(independent.sharedFeaturePairs()==0&&independent.sharedTerrainPairs()==0
                &&independent.sharedFeatureSquares()==0&&independent.sharedTerrainSquares()==0,
                "independent control was shared");
    }
    private static void map(StockGeneratorRenderer.Inputs in)throws Exception{
        var a=new ChunkPos(30,31);var b=new ChunkPos(31,31);
        var area=new Area(a.x()<<4,a.z()<<4,(b.x()<<4)+15,(b.z()<<4)+15);
        var first=new ArrayList<ChunkPos>();var old=new ArrayList<ChunkPos>();
        var generated=StockGeneratorRenderer.render(in,42,"minecraft:the_end",View.BLOCKS,area,null,null,1,null,true,first::add);
        var original=StockGeneratorRenderer.render(in,42,"minecraft:the_end",View.BLOCKS,area,null,null,1,null,false,old::add);
        compare(generated.image(),original.image(),"End shaded block map");
        order(first,old,generated.generation(),original.generation());
        var northA=new ChunkPos(a.x(),a.z()-1);var northB=new ChunkPos(b.x(),b.z()-1);
        int terrain=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(List.of(northA,northB,a,b),1)).size();
        check(first.equals(List.of(northA,northB,a,b))&&generated.chunks()==original.chunks()&&generated.requested()==4
                &&generated.generation().sharedFeatureSquares()==1&&generated.generation().sharedFeaturePairs()==0
                &&generated.generation().sharedGeneratedTerrain()==terrain,
                "actual shared shading/north-row map owner "+generated.generation());
        // The public route is the same admitted private owner, not just a test helper.
        var direct=StockGeneratorRenderer.render(in,42,"minecraft:the_end",View.BLOCKS,area,null,null,1);
        compare(direct.image(),original.image(),"public map");
        check(direct.generation().sharedFeatureSquares()==1,"public map did not use shared owner");
    }
    private static void slice(StockGeneratorRenderer.Inputs in)throws Exception{
        var line=new Line(63,0,32,0);var heights=new HeightRange(35,100);
        var first=new ArrayList<ChunkPos>();var old=new ArrayList<ChunkPos>();
        var filter=RenderBlockFilter.parse("end_stone,obsidian",null,null);
        var generated=StockGeneratorRenderer.render(in,42,"minecraft:the_end",View.BLOCKS,null,line,heights,1,filter,true,first::add);
        var original=StockGeneratorRenderer.render(in,42,"minecraft:the_end",View.BLOCKS,null,line,heights,1,filter,false,old::add);
        compare(generated.image(),original.image(),"reversed End spike cut");
        order(first,old,generated.generation(),original.generation());
        check(first.equals(List.of(new ChunkPos(3,0),new ChunkPos(2,0)))&&generated.cut().equals(original.cut())
                &&generated.generation().sharedFeaturePairs()==0&&generated.generation().sharedTerrainPairs()==1
                &&generated.generation().sharedGeneratedTerrain()==225,"actual writable reversed slice owner "+generated.generation());
    }
    private static void nonadjacent(StockGeneratorRenderer.Inputs in)throws Exception{
        var area=new Area(30<<4,31<<4,34<<4,35<<4);
        var first=new ArrayList<ChunkPos>();var old=new ArrayList<ChunkPos>();
        var generated=StockGeneratorRenderer.render(in,42,"minecraft:the_end",View.HEIGHTS,area,null,null,64,null,true,first::add,2);
        var original=StockGeneratorRenderer.render(in,42,"minecraft:the_end",View.HEIGHTS,area,null,null,64,null,false,old::add,1);
        compare(generated.image(),original.image(),"nonadjacent sampled height map");
        order(first,old,generated.generation(),original.generation());
        check(generated.generation().peakActive()==2&&original.generation().peakActive()==1,"actual detached generation workers");
        check(first.equals(StockGeneratorRenderer.plan(View.HEIGHTS,area,null,64))
                &&first.containsAll(List.of(new ChunkPos(30,31),new ChunkPos(34,31),new ChunkPos(30,35),new ChunkPos(34,35)))
                &&generated.requested()==4&&generated.generation().sharedFeaturePairs()==0
                &&generated.generation().sharedTerrainPairs()==0&&generated.generation().sharedFeatureSquares()==0
                &&generated.generation().sharedTerrainSquares()==0,"sampling holes were filled by a shared group");
    }
    private static void positiveSquare(StockGeneratorRenderer.Inputs in)throws Exception{
        var area=new Area(2<<4,0,(3<<4)+15,31);
        var first=new ArrayList<ChunkPos>();var old=new ArrayList<ChunkPos>();
        var generated=StockGeneratorRenderer.render(in,42,"minecraft:the_end",View.HEIGHTS,area,null,null,1,null,true,first::add);
        var original=StockGeneratorRenderer.render(in,42,"minecraft:the_end",View.HEIGHTS,area,null,null,1,null,false,old::add);
        compare(generated.image(),original.image(),"positive End feature square height map");
        order(first,old,generated.generation(),original.generation());
        check(first.equals(List.of(new ChunkPos(2,0),new ChunkPos(3,0),new ChunkPos(2,1),new ChunkPos(3,1)))
                &&generated.requested()==4&&generated.chunks()==original.chunks()
                &&generated.generation().sharedFeatureSquares()==0&&generated.generation().sharedTerrainSquares()==1
                &&generated.generation().sharedGeneratedTerrain()==225,
                "positive four-center End cut did not retain independent forks "+generated.generation());
        System.out.println("positive End square publication "+first+"; "+generated.generation());
    }
    private static void structuredSquare(StockGeneratorRenderer.Inputs in)throws Exception{
        var area=new Area(-12<<4,0,(-11<<4)+15,31);
        var first=new ArrayList<ChunkPos>();var old=new ArrayList<ChunkPos>();
        var generated=StockGeneratorRenderer.renderScene(in,42,"minecraft:the_nether",View.BLOCKS,area,new HeightRange(48,64),
                CAMERA,80,60,null,true,null,true,first::add);
        var original=StockGeneratorRenderer.renderScene(in,42,"minecraft:the_nether",View.BLOCKS,area,new HeightRange(48,64),
                CAMERA,80,60,null,true,null,false,old::add);
        compare(generated.drawn().image(),original.drawn().image(),"positive four-center fossil scene");
        order(first,old,generated.generation(),original.generation());
        var centers=List.of(new ChunkPos(-12,0),new ChunkPos(-11,0),new ChunkPos(-12,1),new ChunkPos(-11,1));
        check(first.size()>=4&&first.subList(0,4).equals(centers)
                &&generated.drawn().chunks()==4&&generated.drawn().area().equals(original.drawn().area())
                &&generated.drawn().visible().equals(original.drawn().visible())
                &&generated.selection()==null&&original.selection()==null,"scene square geometry, outside owner or selection changed");
        check(generated.generation().sharedTerrainSquares()==1&&generated.generation().structureProofs()>=270
                &&generated.generation().adaptedBases()>=4&&generated.generation().verifiedStructureProofs()>=900,
                "actual scene did not prove positive four-center structure ownership "+generated.generation());
        System.out.println("positive fossil square publication "+first+"; "+generated.generation());
    }
    private static final Camera CAMERA=new Camera(40,28,null,null);
    private static void scene(StockGeneratorRenderer.Inputs in,boolean selected)throws Exception{
        // The fossil's bounding box straddles z=-1 and 0. An ordinary scene
        // just north of it must resolve the outside owner at (-12,0), while
        // selecting the fossil from the south requests its full bounding box.
        var left=new ChunkPos(-12,selected?0:-1);var right=new ChunkPos(-11,left.z());
        var area=new Area(left.x()<<4,left.z()<<4,(right.x()<<4)+15,(right.z()<<4)+15);
        String structure=selected?"minecraft:nether_fossil":null;
        HeightRange heights=selected?null:new HeightRange(48,64);
        var first=new ArrayList<ChunkPos>();var old=new ArrayList<ChunkPos>();
        var generated=StockGeneratorRenderer.renderScene(in,42,"minecraft:the_nether",View.BLOCKS,area,heights,CAMERA,80,60,null,true,structure,true,first::add);
        var original=StockGeneratorRenderer.renderScene(in,42,"minecraft:the_nether",View.BLOCKS,area,heights,CAMERA,80,60,null,true,structure,false,old::add);
        compare(generated.drawn().image(),original.drawn().image(),selected?"selected fossil scene":"outside-owner fossil scene");
        order(first,old,generated.generation(),original.generation());
        check(first.size()>2&&first.subList(0,2).equals(List.of(left,right)),"scene did not resolve separately requested outside geometry "+first);
        check(generated.drawn().area().equals(original.drawn().area())&&generated.drawn().visible().equals(original.drawn().visible())
                &&generated.drawn().chunks()==original.drawn().chunks()&&Objects.equals(generated.selection(),original.selection()),"scene geometry or selection changed");
        check(generated.generation().sharedTerrainPairs()>=1&&generated.generation().structureProofs()>0
                &&generated.generation().adaptedBases()>0&&generated.generation().verifiedStructureProofs()>0,
                "actual scene did not use positive structure proof "+generated.generation());
        if(selected)check(generated.selection()!=null&&generated.selection().id().equals(structure)
                &&first.contains(new ChunkPos(-12,-1)),"selected complete fossil box");
        else check(generated.selection()==null&&first.contains(new ChunkPos(-12,0)),"outside referenced fossil owner");
        System.out.println((selected?"selected":"outside")+" scene actual publication order "+first+"; "+generated.generation());
    }
    public static void main(String[] args)throws Exception{
        String[] env={"CALCITE_TEST_SURFACE_ASSETS","CALCITE_TEST_CARVER_ASSETS","CALCITE_TEST_FEATURE_FACTS",
                "CALCITE_TEST_STRUCTURE_ASSETS","CALCITE_TEST_VANILLA_BUNDLE"};
        for(var key:env)if(System.getenv(key)==null){System.out.println("needs pinned stock assets");System.exit(77);}
        var in=new StockGeneratorRenderer.Inputs(Path.of(System.getenv(env[0])),Path.of(System.getenv(env[1])),
                Path.of(System.getenv(env[2])),Path.of(System.getenv(env[3])),Path.of(System.getenv(env[4])));
        if(args.length==1&&args[0].equals("parallel")){
            nonadjacent(in);slice(in);
            System.out.printf("offline renderer: actual two-worker owner against serial, %d exact pixels / %d encoded PNG bytes%n",pixels,exactBytes);
            return;
        }
        map(in);slice(in);nonadjacent(in);positiveSquare(in);scene(in,false);scene(in,true);structuredSquare(in);
        System.out.printf("shared renderer: 8 PNGs, %d exact pixels / %d encoded bytes, native map/reversed slice/structure outside and selected orders unchanged%n",pixels,exactBytes);
    }
}
