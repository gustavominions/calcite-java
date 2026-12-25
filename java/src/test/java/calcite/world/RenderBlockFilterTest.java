package calcite.world;

import calcite.ServerMain;
import calcite.world.SavedMapRenderer.*;
import calcite.world.SceneCamera.*;
import calcite.wire.NbtCodec.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.io.IOException;
import java.util.*;
import javax.imageio.ImageIO;
import static calcite.world.SavedMapRendererTest.*;

/** CAL-2498 native filter rules, actual tagged stock palette and all picture routes. */
public final class RenderBlockFilterTest {
    static final String OVERWORLD="minecraft:overworld";
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    @FunctionalInterface private interface Run{void run()throws IOException;}
    private static void bad(Run r,String text)throws IOException{try{r.run();throw new AssertionError("accepted "+text);}
        catch(IllegalArgumentException expected){check(expected.getMessage().contains(text),expected.getMessage());}}
    private static CompoundTag state(String name,String... pairs){
        Map<String,Tag> m=new LinkedHashMap<>(),props=new LinkedHashMap<>();
        m.put("id",new StringTag(name.contains(":")?name:"minecraft:"+name));
        for(int i=0;i<pairs.length;i+=2)props.put(pairs[i],new StringTag(pairs[i+1]));
        if(!props.isEmpty())m.put("properties",new CompoundTag(props));
        return new CompoundTag(m);
    }
    private static boolean solid(RenderBlockFilter f,String name){return ScenePalette.block(state(name),f).shape()!=0;}
    private static void nativePalette(Path facts)throws IOException{
        var a=RenderBlockFilter.parse("minecraft:stone, oak_log,birch_log","birch_log",null);
        check(solid(a,"stone")&&solid(a,"oak_log")&&!solid(a,"birch_log")&&!solid(a,"dirt"),"native only stone and oak logs");
        if(facts!=null){
            var tags=RenderBlockFilter.parse("minecraft:stone,#logs","birch_log",facts);
            check(solid(tags,"stone")&&solid(tags,"oak_log")&&!solid(tags,"birch_log")&&!solid(tags,"dirt"),"real stock #logs");
            check(!ScenePalette.block(state("oak_slab","waterlogged","true"),tags).wet(),"water not selected");
            bad(()->RenderBlockFilter.parse("#minecraft:nothing",null,facts),"there's no block tag #minecraft:nothing");
        }
        var b=RenderBlockFilter.parse(null,"minecraft:oak_slab,create:cogwheel",null);
        check(solid(b,"stone")&&!solid(b,"create:cogwheel")&&ScenePalette.block(state("create:shaft"),b).rgb()==SavedMapColors.named("create:shaft"),"custom names");
        var flooded=ScenePalette.block(state("oak_slab","waterlogged","true"),b);
        check(flooded.shape()==1&&flooded.rgb()==SavedMapColors.BLOCKS[12],"water hidden slab occupied");
        var c=RenderBlockFilter.parse(null,"minecraft:water",null);
        var dry=ScenePalette.block(state("oak_slab","waterlogged","true"),c);
        check(dry.rgb()==SavedMapColors.BLOCKS[13]&&!dry.wet()&&!solid(c,"water"),"water removed from slab");
        check(!solid(c,"kelp")&&!solid(c,"bubble_column")&&!solid(c,"seagrass"),"water plants removed");
        var d=RenderBlockFilter.parse(null,"minecraft:kelp",null);
        check(ScenePalette.block(state("kelp"),d).kind()==SavedMapRenderer.WATER,"hidden kelp keeps its water");
        var e=RenderBlockFilter.parse("minecraft:kelp,minecraft:glass",null,null);
        check(ScenePalette.block(state("kelp"),e).kind()==SavedMapRenderer.WATER&&!solid(e,"water"),"only kelp's water");
        check(ScenePalette.block(state("glass"),e).kind()==SavedMapRenderer.SOLID&&ScenePalette.block(state("torch"),e).kind()==0,"picked glass is visible in a map");
        bad(()->RenderBlockFilter.parse("minecraft:stoen",null,null),"there's no block minecraft:stoen");
        for(String invalid:List.of("","stone,","#","Stone","stone dirt"))bad(()->RenderBlockFilter.parse(invalid,null,null),invalid.isEmpty()||invalid.endsWith(",")||invalid.equals("#")?"empty":"invalid resource location");
        bad(()->RenderBlockFilter.parse("#logs",null,null),"block tags require --assets");
        System.out.println("native names, custom blocks, tag resolution/refusals, all water and clear-shape filter rules");
    }
    private static void samePicture(BufferedImage image,int[] want){
        for(int y=0;y<image.getHeight();y++)for(int x=0;x<image.getWidth();x++)check(pixel(image,x,y)==want[x],"filtered pixel "+x+","+y);
    }
    private static void actualSaved(Path root,Path facts)throws Exception{
        Path world=root.resolve("filtered"),folder=world.resolve("region");
        List<Tag> names=List.of(state("air"),state("stone"),state("glass"),state("oak_slab","type","bottom","waterlogged","true"),
                state("kelp"),state("oak_log"),state("birch_log"),state("create:cogwheel"));
        var blocks=grid(names,4,1,(x,y,z)->y==5&&x<14?x/2+1:0);
        save(folder,doc(new ChunkPos(0,0),List.of(layer(0,blocks,all("plains"))),"minecraft:full",ChunkNbtDocument.DATA_VERSION_26_4_1));
        var saved=capture(world);
        var area=new Area(0,0,15,15);var line=new Line(0,0,15,0);
        var y=new HeightRange(5,5);var only=RenderBlockFilter.parse("glass",null,null);
        int[] want=new int[16];want[2]=want[3]=0xffd9eef2;
        var map=SavedMapRenderer.draw(folder,OVERWORLD,View.BLOCKS,area,1,only);
        samePicture(map.image(),want);
        var slice=SavedMapRenderer.drawSlice(folder,OVERWORLD,View.BLOCKS,line,y,1,only);
        samePicture(slice.image(),want);
        var hidden=RenderBlockFilter.parse(null,"oak_slab",null);
        var wet=SavedMapRenderer.drawSlice(folder,OVERWORLD,View.BLOCKS,line,y,1,hidden).image();
        check(pixel(wet,4,0)==0xff3d6fd6&&pixel(wet,5,0)==0xff3d6fd6,"2D filtered wet slab");
        var dry=RenderBlockFilter.parse(null,"water",null);
        var noWater=SavedMapRenderer.drawSlice(folder,OVERWORLD,View.BLOCKS,line,y,1,dry).image();
        check(pixel(noWater,4,0)==0xff9a7b4b&&pixel(noWater,6,0)==0,"2D dry slab and no kelp");
        var logs=RenderBlockFilter.parse(facts==null?"oak_log,birch_log":"#logs","birch_log",facts);
        var scene=SavedSceneRenderer.read(folder,OVERWORLD,View.BLOCKS,area,null,logs);
        check(scene.visible().orElseThrow().equals(new SavedSceneRenderer.Cuboid(8,5,0,9,5,15)),"filtered 3D camera fit bounds");
        Path png=root.resolve("picked-glass.png");
        check(ServerMain.run(new String[]{"--render",world.toString(),"--only","glass","--out",png.toString()})==0,"saved name filter CLI");
        samePicture(ImageIO.read(png.toFile()),want);
        if(facts!=null){
            // Local exact export; no game download when resolving the saved-world tag.
            Path tags=Files.createDirectories(root.resolve("tags"));
            Files.copy(facts,tags.resolve("features.gz"));
            check(ServerMain.run(new String[]{"--render",world.toString(),"--assets",tags.toString(),"--only","#logs","--without","birch_log",
                    "--look","180,90","--size","32,32","--out",png.toString()})==0,"saved tag-filter scene CLI");
        }
        byte[] previous=Files.readAllBytes(png);
        for(String[] tail:new String[][]{{"--only","minecraft:stoen"},{"--only","#logs"},{"--without",""},{"--only","stone,"}}){
            var input=new ArrayList<>(List.of("--render",world.toString(),"--out",png.toString()));input.addAll(List.of(tail));
            check(ServerMain.run(input.toArray(String[]::new))!=0&&Arrays.equals(previous,Files.readAllBytes(png)),"invalid filter unchanged output");
        }
        check(capture(world).equals(saved)&&!Files.exists(world.resolve("session.lock")),"filtered source world unchanged");
        System.out.println("saved map/slice glass pixels, waterlogged filter palette, 3D log bounds, actual CLI and read-only source");
    }
    private static void generated(Path root,Path assets)throws Exception{
        var out=root.resolve("filtered-gen.png");var line=new String[]{"--render-generator","vanilla","--assets",assets.toString(),"--seed","42",
                "--look","45,30","--size","96,80","--area","-528,496,-513,511","--y","-16,95","--only","stone,#logs","--without","birch_log",
                "--out",out.toString()};
        check(ServerMain.run(line)==0,"actual generated filtered scene picture");
        var image=ImageIO.read(out.toFile());int visible=0;
        int[] actual=image.getRGB(0,0,96,80,null,0,96);for(int c:actual)if(c>>>24!=0)visible++;
        check(visible>0&&visible<actual.length,"filtered generator geometry");
        String nativeInput=System.getenv("CALCITE_TEST_NATIVE_FULL_GENERATION_WITNESS");
        if(nativeInput!=null){
            var region=root.resolve("filter-reference/region");
            StockGeneratorSceneTest.nativeFixture(Path.of(nativeInput),region);
            var filter=RenderBlockFilter.parse("stone,#logs","birch_log",assets.resolve("features.gz"));
            var expected=SavedSceneRenderer.draw(region,OVERWORLD,View.BLOCKS,new Area(-528,496,-513,511),new HeightRange(-16,95),new Camera(45,30,null,null),96,80,filter).image();
            check(Arrays.equals(actual,expected.getRGB(0,0,96,80,null,0,96)),"filtered generator native raw-derived image");
            System.out.println("7680/7680 filtered 3D pixels against independent native Calx raw center, "+visible+" visible");
        }
        var previous=Files.readAllBytes(out);
        check(ServerMain.run(new String[]{"--render-generator","vanilla","--view","density","--function","overworld/depth","--only","stone","--out",out.toString()})!=0
                &&Arrays.equals(previous,Files.readAllBytes(out)),"native density filter refusal");
    }
    public static void main(String[] args)throws Exception{
        String tagInput=System.getenv("CALCITE_TEST_FEATURE_FACTS");Path facts=tagInput==null?null:Path.of(tagInput);
        nativePalette(facts);
        Path root=Files.createTempDirectory("render-filter-test");
        try{actualSaved(root,facts);var assets=StockGeneratorSceneTest.assets(root);if(assets.isPresent())generated(root,assets.orElseThrow());
            else System.out.println("generated filter test skipped; explicit stock exports not supplied");
        }finally{try(var files=Files.walk(root)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
    }
}
