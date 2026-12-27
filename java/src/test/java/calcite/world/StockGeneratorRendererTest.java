package calcite.world;

import calcite.ServerMain;
import calcite.world.SavedMapRenderer.*;
import calcite.wire.NbtCodec.StringTag;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;

/** CAL-2493 detached stock generator map, density and slice. Native generator is not a server here. */
public final class StockGeneratorRendererTest {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void bad(Runnable run,String expected){try{run.run();throw new AssertionError("accepted "+expected);}
        catch(IllegalArgumentException invalid){check(invalid.getMessage().contains(expected),invalid.getMessage());}}
    private static int between(int a,int b,int part,int whole){
        int c=0xff000000;
        for(int shift=0;shift<24;shift+=8){
            int lo=(a>>shift)&255,hi=(b>>shift)&255;c|=(lo+(hi-lo)*part/whole)<<shift;
        }
        return c;
    }
    private static void planning(){
        var a=new Area(0,0,31,16);
        var all=StockGeneratorRenderer.plan(View.HEIGHTS,a,null,16);
        var shaded=StockGeneratorRenderer.plan(View.BLOCKS,a,null,16);
        check(all.equals(List.of(new ChunkPos(0,0),new ChunkPos(1,0),new ChunkPos(0,1),new ChunkPos(1,1))),"map sample chunks");
        check(shaded.size()==6&&shaded.containsAll(all)&&shaded.contains(new ChunkPos(0,-1))&&shaded.contains(new ChunkPos(1,-1)),"north shading inputs");
        var cut=new Cut(new Line(-32,-32,31,31),new HeightRange(-64,319));
        check(StockGeneratorRenderer.plan(View.BLOCKS,null,cut,1).equals(List.of(new ChunkPos(-2,-2),new ChunkPos(-1,-1),new ChunkPos(0,0),new ChunkPos(1,1))),"only diagonal slice chunks");
        bad(()->StockGeneratorRenderer.plan(View.HEIGHTS,new Area(0,0,900000,900000),null,1024),"772641");
        bad(()->StockGeneratorRenderer.plan(View.BLOCKS,new Area(0,0,900000,900000),null,1),"pixels");
        check(StockGeneratorRenderer.densityColor(Float.NaN,1)==0&&StockGeneratorRenderer.densityColor(0,1)==0xfff7f7f7
                &&StockGeneratorRenderer.densityColor(Float.NEGATIVE_INFINITY,1)==0xff174a8c&&StockGeneratorRenderer.densityColor(Float.POSITIVE_INFINITY,1)==0xff7a3e0a,"native NaN/zero/inf color");
    }
    private static void density(Path root)throws Exception{
        var area=new Area(-900,-900,899,899);
        var picture=StockGeneratorRenderer.density(5,"minecraft:overworld","minecraft:overworld/ridges",area,null,null,60);
        check(picture.image().getWidth()==30&&picture.image().getHeight()==30,"native ridges 30x30");
        var source=new ClimateRouter.OverworldDensityPoints(5);
        float[] values=new float[900];float least=Float.POSITIVE_INFINITY,most=Float.NEGATIVE_INFINITY;
        for(int z=0;z<30;z++)for(int x=0;x<30;x++){float v=source.at("minecraft:overworld/ridges",x*60-900,64,z*60-900);values[z*30+x]=v;least=Math.min(least,v);most=Math.max(most,v);}
        float far=Math.max(most,-least);
        check(Float.floatToIntBits(picture.least())==Float.floatToIntBits(least)&&Float.floatToIntBits(picture.most())==Float.floatToIntBits(most),"density exact range");
        for(int z=0;z<30;z++)for(int x=0;x<30;x++){
            float v=values[z*30+x];int step=(int)(Math.min(Math.abs(v),far)/far*1000f+0.5f);
            check(picture.image().getRGB(x,z)==between(0xf7f7f7,v<0?0x174a8c:0x7a3e0a,step,1000),"density pixel");
        }
        // The native test's explicit density-slice root and signed seed parser.
        String word="Glacier";long seed=word.hashCode();
        var line=new Line(7,-4,-8,5);var y=new HeightRange(-12,9);
        var shot=StockGeneratorRenderer.density(seed,"minecraft:overworld","overworld/depth",null,line,y,3);
        Path png=root.resolve("density.png");
        check(ServerMain.run(new String[]{"--render-generator","vanilla","--seed",word,"--view","density","--function","overworld/depth",
                "--slice","7,-4,-8,5","--y","9,-12","--scale","3","--out",png.toString()})==0,"density slice command");
        var fromPng=ImageIO.read(png.toFile());compare(shot.image(),fromPng);
        var raw=Files.readAllBytes(png);
        for(String[] tail:new String[][]{{"--view","density"},{"--function","overworld/depth"},{"--view","density","--function","foo"},
                {"--view","density","--function","overworld/depth","--y","9,3"},{"--view","density","--function","overworld/depth","--slice","0,0,9,9","--area","0,0,9,9"},
                {"--dimension","minecraft:nowhere"},{"--view","heights","--slice","0,0,9,9"},{"--view","density","--function","overworld/depth","--dimension","the_end"}}){
            var command=new ArrayList<>(List.of("--render-generator","vanilla","--out",png.toString()));command.addAll(List.of(tail));
            check(ServerMain.run(command.toArray(String[]::new))!=0&&Arrays.equals(raw,Files.readAllBytes(png)),"invalid render must not change output");
        }
        check(seed==hash("Glacier"),"Java String hash");
        System.out.println("native ridges fixture: 900 exact colors/range; density slice, seed string, PNG output and refusal cases");
    }
    private static int hash(String s){int h=0;for(int i=0;i<s.length();i++)h=h*31+s.charAt(i);return h;}
    private static void compare(BufferedImage a,BufferedImage b){
        int w=a.getWidth(),h=a.getHeight();
        check(w==b.getWidth()&&h==b.getHeight()&&Arrays.equals(a.getRGB(0,0,w,h,null,0,w),b.getRGB(0,0,w,h,null,0,w)),"image changed");
    }
    private static StockGeneratorRenderer.Inputs inputs(){
        String surface=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),carver=System.getenv("CALCITE_TEST_CARVER_ASSETS"),features=System.getenv("CALCITE_TEST_FEATURE_FACTS"),
                structures=System.getenv("CALCITE_TEST_STRUCTURE_ASSETS"),bundle=System.getenv("CALCITE_TEST_VANILLA_BUNDLE");
        if(surface==null||carver==null||features==null||structures==null||bundle==null)return null;
        return new StockGeneratorRenderer.Inputs(Path.of(surface),Path.of(carver),Path.of(features),Path.of(structures),Path.of(bundle));
    }
    private static void actual(StockGeneratorRenderer.Inputs assets)throws Exception{
        // Literal native test/render_generator.calx heights fixture, normal settings and structures.
        var full=StockGeneratorRenderer.render(assets,5,"minecraft:overworld",View.HEIGHTS,new Area(0,0,31,15),null,null,1);
        check(full.chunks()==2&&full.requested()==2&&full.image().getWidth()==32&&full.image().getHeight()==16,"actual generated height map");
        for(int y=0;y<16;y++)for(int x=0;x<32;x++)check((full.image().getRGB(x,y)>>>24)==255,"generated heights alpha");
        System.out.println("native seed 5 normal heights fixture: 2 actual generated, lit and saved centers, 32x16 fully opaque");
        // Optional independent native full-center witness, sealed source and compiler as README documents.
        String file=System.getenv("CALCITE_TEST_NATIVE_FULL_GENERATION_WITNESS");
        if(file==null)return;
        try(var in=new DataInputStream(new BufferedInputStream(Files.newInputStream(Path.of(file))))){
            check(in.readInt()==0x43474631,"native witness magic");
            int cx=in.readInt(),cz=in.readInt(),low=in.readInt(),height=in.readInt();
            check(cx==-33&&cz==31&&low==-64&&height==384,"native structured seed42 center witness");
            int[] states=new int[height*256],biomes=new int[states.length];
            for(int i=0;i<states.length;i++)states[i]=in.readInt();for(int i=0;i<biomes.length;i++)biomes[i]=in.readInt();
            var line=new Line(cx*16,cz*16,cx*16+15,cz*16);
            var image=StockGeneratorRenderer.render(assets,42,"minecraft:overworld",View.BIOMES,null,line,null,1);
            check(image.chunks()==1&&image.requested()==1&&image.image().getWidth()==16&&image.image().getHeight()==384,"native slice geometry");
            var registry=VanillaWorldRegistries.v26_4_1();
            for(int x=0;x<16;x++)for(int y=0;y<height;y++){
                int at=y*256+x;int color=SavedMapColors.biome(((StringTag)registry.biomes().encode(biomes[at])).value());
                int expected=SavedMapColors.stateNumber(states[at])==0?between(color,0xffffff,60,100):0xff000000|color;
                check(image.image().getRGB(x,height-1-y)==expected,"native witness slice pixel "+x+","+y);
            }
            System.out.println("native actual Calx center seed42 with structures: 6144 exact raw-state/biome-derived slice pixels");
        }
    }
    public static void main(String[] args)throws Exception{
        planning();var root=Files.createTempDirectory("generator-render-test");
        try{
            density(root);
            var inputs=inputs();
            if(inputs==null){System.out.println("stock asset generation fixture skipped; exact pinned exports not supplied");System.out.println("ok");return;}
            var before=new HashMap<Path,Long>();
            for(var p:List.of(inputs.surfaces(),inputs.carvers(),inputs.features(),inputs.structures(),inputs.vanillaBundle()))before.put(p,Files.getLastModifiedTime(p).toMillis());
            actual(inputs);
            for(var e:before.entrySet())check(Files.getLastModifiedTime(e.getKey()).toMillis()==e.getValue(),"input changed");
        }finally{try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
