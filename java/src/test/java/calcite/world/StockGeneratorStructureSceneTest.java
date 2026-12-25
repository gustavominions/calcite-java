package calcite.world;

import calcite.ServerMain;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.SavedMapRenderer.*;
import calcite.world.SceneCamera.Camera;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import javax.imageio.ImageIO;
import static calcite.world.SavedMapRendererTest.*;

/** Actual stock normal structure owners: generate the referenced outside owner, or select
 * the generated start and make the missing chunks across its entire saved piece box. */
public final class StockGeneratorStructureSceneTest {
    private static final String WORLD="minecraft:overworld",SHIP="minecraft:shipwreck";
    private static final ChunkPos OWNER=new ChunkPos(-46,28),NEIGHBOR=new ChunkPos(-46,29);
    private static final Area SEARCH=new Area(-736,448,-721,463),EDGE=new Area(-736,464,-721,479);
    private static final Camera CAMERA=new Camera(45,32,null,null);
    private static final int W=80,H=72;
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static int[] pixels(BufferedImage image){return image.getRGB(0,0,image.getWidth(),image.getHeight(),null,0,image.getWidth());}
    private static int different(BufferedImage a,BufferedImage b){
        var x=pixels(a);var y=pixels(b);check(x.length==y.length,"picture size differs");
        int n=0;for(int i=0;i<x.length;i++)if(x[i]!=y[i])n++;return n;
    }
    private static void same(BufferedImage a,BufferedImage b,String why){check(different(a,b)==0,why);}
    private static void planning(){
        check(StockGeneratorRenderer.structureSearchPositions(new Area(0,0,1024,1023)).size()==4160,"separate generator search bound");
        try{StockGeneratorRenderer.scenePositions(new Area(0,0,1024,1023));throw new AssertionError("selected scene exceeds 4096");}
        catch(IllegalArgumentException expected){check(expected.getMessage().contains("4096"),"scene bound");}
        try{StockGeneratorRenderer.structureSearchPositions(new Area(0,0,8192,8191));throw new AssertionError("search exceeds 262144");}
        catch(IllegalArgumentException expected){check(expected.getMessage().contains("262144"),"generator search bound");}
    }
    private static void refusals(Path root){
        Path unchanged=root.resolve("preserve.png");
        try{Files.write(unchanged,new byte[]{42});}catch(IOException fail){throw new UncheckedIOException(fail);}
        for(String[] tail:new String[][]{{"--structures"},{"--structure","shipwreck"},{"--look","0,0","--structures","--view","density","--function","overworld/depth"},
                {"--look","0,0","--structures","--scale","2"},{"--look","0,0","--structure",""},{"--look","0,0","--structure","shipwreck","--slice","0,0,16,16"}}){
            var args=new ArrayList<>(List.of("--render-generator","vanilla","--assets",root.toString(),"--out",unchanged.toString()));
            args.addAll(List.of(tail));check(ServerMain.run(args.toArray(String[]::new))!=0,"invalid generator structure flag");
        }
        try{check(Arrays.equals(Files.readAllBytes(unchanged),new byte[]{42}),"invalid options replaced output");}catch(IOException fail){throw new UncheckedIOException(fail);}
    }
    private static Map<ChunkPos,SceneStructureIndex.Index> materialize(StockGeneratorRenderer.Inputs in,Path region)throws IOException{
        Files.createDirectories(region);
        var generator=StockWorldGeneration.open(StockWorldInitializer.settings(42,false,false),WORLD,
                SurfaceAssets.open(in.surfaces()),CarverAssets.open(in.carvers()),in.features(),new StockWorldGeneration.Structures(
                        StructureAssets.open(in.structures(),in.vanillaBundle()),JigsawPools.openStock(in.vanillaBundle()),StockStructureTemplates.open(in.vanillaBundle())));
        var result=new LinkedHashMap<ChunkPos,SceneStructureIndex.Index>();
        for(var pos:List.of(OWNER,NEIGHBOR)){
            var cohort=generator.begin(pos);while(cohort.advance()){}
            var full=FreshStockLighting.finishStorage(pos,cohort.take().orElseThrow(),generator.sky(),SavedChunkTicks.WORLDGEN,0,GeneratedBlockRegistry.stock());
            try(var file=AnvilRegionFile.open(region,pos.regionX(),pos.regionZ(),true)){
                full.document().writeTo(file,AnvilCompression.DEFLATE,0);
            }
            try(var read=SavedMapRegionReader.open(region,pos.regionX(),pos.regionZ())){
                result.put(pos,SceneStructureIndex.read(pos,read.read(pos).orElseThrow().tag().children().get("structures")));
            }
        }
        return result;
    }
    private static Tag blockTag(int state){
        Tag tag=VanillaWorldRegistries.v26_4_1().blockStates().encode(state);
        return tag instanceof CompoundTag?tag:new CompoundTag(Map.of("id",tag));
    }
    /** Rebuild exact native dense block/biome grids and raw structure metadata from separately
     * recorded Generator.full output. No Java structure starts are added to this reference. */
    private static SceneStructureIndex.Index nativeChunk(Path source,Path region,ChunkPos pos)throws Exception{
        String base=pos.x()+"_"+pos.z();
        var dense=source.resolve(base+".dense");var tags=source.resolve(base+".nbtlist");
        String expectedDense=pos.equals(OWNER)?"9d4c4d9f83f5829886535486800a78ceafcd0c870190010e145be9450e675a62"
                :"152fcf8aa0dfbdbaf69ef42270948201b1ab9a4a64db72c14aeb7c4c71ce8bf9";
        String expectedTags=pos.equals(OWNER)?"523287ffa8405b63120c456a63ea83bfa5e51930f6dc19d930206cf0238b9d14"
                :"76d4f69e0f139f901f11d4cc5af9b1de5d398f59bfc5bc084bc3dda045728046";
        var digest=MessageDigest.getInstance("SHA-256");
        check(HexFormat.of().formatHex(digest.digest(Files.readAllBytes(dense))).equals(expectedDense),"native dense receipt");
        check(HexFormat.of().formatHex(digest.digest(Files.readAllBytes(tags))).equals(expectedTags),"native metadata receipt");
        try(var in=new DataInputStream(new BufferedInputStream(Files.newInputStream(source.resolve(base+".dense"))));
            var nbt=new DataInputStream(new BufferedInputStream(Files.newInputStream(source.resolve(base+".nbtlist"))))){
            check(in.readInt()==0x43474631&&in.readInt()==pos.x()&&in.readInt()==pos.z(),"native dense header");
            int bottom=in.readInt(),height=in.readInt();check(bottom==-64&&height==384,"native bounds");
            int[] states=new int[height*256],biomes=new int[height*256];
            for(int i=0;i<states.length;i++)states[i]=in.readInt();for(int i=0;i<biomes.length;i++)biomes[i]=in.readInt();
            var sections=new ArrayList<Tag>();var reg=VanillaWorldRegistries.v26_4_1();
            for(int y=0;y<height/16;y++){
                final int at=y*4096;
                var blocks=new LinkedHashMap<Integer,Integer>();var climate=new LinkedHashMap<Integer,Integer>();
                for(int i=at;i<at+4096;i++){
                    blocks.computeIfAbsent(states[i],ignored->blocks.size());
                    climate.computeIfAbsent(biomes[i],ignored->climate.size());
                }
                var bp=blocks.keySet().stream().map(StockGeneratorStructureSceneTest::blockTag).toList();
                var cp=climate.keySet().stream().map(reg.biomes()::encode).toList();
                sections.add(layer((bottom>>4)+y,grid(bp,4,1,(x,dy,z)->blocks.get(states[at+dy*256+z*16+x])),
                        grid(cp,1,1,(x,dy,z)->climate.get(biomes[at+dy*256+z*16+x]))));
            }
            int length=nbt.readInt();check(length>0&&length<8*1024*1024,"native metadata length");
            byte[] bytes=nbt.readNBytes(length);check(bytes.length==length,"native metadata truncated");
            var structures=NbtCodec.readNetwork(bytes);
            var doc=doc(pos,sections,"minecraft:full",ChunkNbtDocument.DATA_VERSION_26_4_1);
            var fields=new LinkedHashMap<>(doc.tag().children());fields.put("structures",structures);
            save(region,doc.withTag(new CompoundTag(fields)));
            return SceneStructureIndex.read(pos,structures);
        }
    }
    private static SceneStructureIndex.Start ship(SceneStructureIndex.Index index){
        return index.starts().stream().filter(s->s.id().equals(SHIP)).findFirst().orElseThrow();
    }
    private static void actual(Path root,Path assets)throws Exception{
        var in=StockGeneratorRenderer.Inputs.in(assets);
        Path saved=root.resolve("manual/region");
        var indexes=materialize(in,saved);var start=ship(indexes.get(OWNER));
        var box=start.whole();
        check(start.pieces().size()==1&&box.equals(new SavedSceneRenderer.Cuboid(-736,47,451,-728,55,478)),"real post-placement shipwreck geometry "+box);
        check(indexes.get(NEIGHBOR).refs().contains(new SceneStructureIndex.Reference(SHIP,OWNER)),"real adjacent reference");
        check(indexes.get(NEIGHBOR).starts().stream().noneMatch(s->s.id().equals(SHIP)),"neighbor not shipwreck owner");
        System.out.println("real generated/reloaded shipwreck at "+OWNER+": "+box+" and named reference from "+NEIGHBOR);
        var range=new HeightRange(box.y1()-3,box.y2()+3);
        var expected=SavedSceneRenderer.draw(saved,WORLD,View.BLOCKS,EDGE,range,CAMERA,W,H,null,true);
        var plain=SavedSceneRenderer.draw(saved,WORLD,View.BLOCKS,EDGE,range,CAMERA,W,H,null,false);
        check(!Arrays.equals(pixels(expected.image()),pixels(plain.image())),"real named outside owner contributes stroke pixels");
        var route=StockGeneratorRenderer.renderScene(in,42,WORLD,View.BLOCKS,EDGE,range,CAMERA,W,H,null,true,null);
        check(route.selection()==null&&route.drawn().chunks()==1&&route.drawn().area().equals(EDGE),"outside owner must not expand drawn area");
        same(route.drawn().image(),expected.image(),"generated outside owner: 5760 exact saved-scene pixels");
        var chosen=SavedSceneRenderer.select(saved,WORLD,SEARCH,SHIP);
        check(chosen.box().equals(box)&&StockGeneratorRenderer.scenePositions(chosen.area()).size()==2,"actual selected box expands to two chunks");
        var selected=SavedSceneRenderer.draw(saved,WORLD,View.BLOCKS,chosen.area(),chosen.heights(),CAMERA,W,H,null,false);
        Path png=root.resolve("selection.png");
        String[] command={"--render-generator","vanilla","--assets",assets.toString(),"--seed","42","--look","45,32",
                "--size","80,72","--area","-736,448,-721,463","--structure","shipwreck","--out",png.toString()};
        check(ServerMain.run(command)==0,"real generated --structure CLI");
        same(ImageIO.read(png.toFile()),selected.image(),"generated selection: 5760 exact selected saved-scene pixels");
        check(SavedSceneRenderer.select(saved,WORLD,EDGE,SHIP).box()==null,"outside owner not an in-area selection");
        System.out.println("actual outside-owner generation and selected-bounds expansion: 11520/11520 pixels against independent ordinary generated saves, no drawn-area expansion from outside owner");
        String witness=System.getenv("CALCITE_TEST_NATIVE_STRUCTURE_SCENE_WITNESS");
        if(witness!=null){
            Path nativeRegion=root.resolve("native/region"),source=Path.of(witness);
            var nativeOwner=nativeChunk(source,nativeRegion,OWNER);var nativeNeighbor=nativeChunk(source,nativeRegion,NEIGHBOR);
            check(ship(nativeOwner).equals(start)&&nativeNeighbor.refs().contains(new SceneStructureIndex.Reference(SHIP,OWNER)),"native shipwreck exact geometry and reference");
            var nativeOverlay=SavedSceneRenderer.draw(nativeRegion,WORLD,View.BLOCKS,EDGE,range,CAMERA,W,H,null,true);
            var nativePicked=SavedSceneRenderer.draw(nativeRegion,WORLD,View.BLOCKS,chosen.area(),chosen.heights(),CAMERA,W,H,null,false);
            int overlayDiff=different(route.drawn().image(),nativeOverlay.image());
            int selectionDiff=different(ImageIO.read(png.toFile()),nativePicked.image());
            System.out.printf("native actual structure geometry/ref matched; projected pixel differences: overlay %d/%d, selection %d/%d%n",
                    overlayDiff,W*H,selectionDiff,W*H);
            check(overlayDiff==0&&selectionDiff==0,"native raw-generated structure scenes differ");
            System.out.println("11520/11520 exact pixels against independent native raw terrain and actual start/reference metadata in the same renderer");
        }
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("generator-structure-scene");
        try{planning();refusals(root);var assets=StockGeneratorSceneTest.assets(root);
            if(assets.isPresent())actual(root,assets.orElseThrow());else System.out.println("actual generator structure scene skipped; explicit pinned stock exports not supplied");
        }finally{try(var files=Files.walk(root)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
    }
}
