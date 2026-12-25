package calcite.world;

import calcite.ServerMain;
import calcite.world.SavedMapRenderer.*;
import calcite.world.SceneCamera.*;
import calcite.wire.NbtCodec.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import javax.imageio.ImageIO;
import static calcite.world.SavedMapRendererTest.*;

/** CAL-2498 generator scene routing: real stock generation and an independent native raw center. */
public final class StockGeneratorSceneTest {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void bad(Runnable r,String why){try{r.run();throw new AssertionError("accepted "+why);}
        catch(IllegalArgumentException expected){check(expected.getMessage().contains(why),expected.getMessage());}}
    private static final String OVERWORLD="minecraft:overworld";
    private static void planning(){
        var list=StockGeneratorRenderer.scenePositions(new Area(0,0,47,47));
        check(list.size()==9&&list.getFirst().equals(new ChunkPos(0,0))&&list.getLast().equals(new ChunkPos(2,2)),"native 9 center plan");
        list=StockGeneratorRenderer.scenePositions(new Area(-16,-16,16,16));
        check(list.size()==9&&list.contains(new ChunkPos(-1,-1))&&list.contains(new ChunkPos(1,1)),"negative region plan");
        bad(()->StockGeneratorRenderer.scenePositions(new Area(0,0,1024,1023)),"4160");
    }
    private static void refusals(Path base){
        String[] prefix={"--render-generator","vanilla","--assets",base.resolve("not-here").toString(),"--out",base.resolve("not-written.png").toString()};
        for(String[] tail:new String[][]{{"--size","9,9"},{"--look","0,0","--view","density","--function","overworld/depth"},
                {"--look","0,0","--slice","0,0,9,9"},{"--look","0,0","--scale","2"},{"--look","0,91"},{"--look","0,0","--fov","171"},
                {"--look","0,0","--size","9000,9000"},{"--look","0,0","--area","0,0,1024,1023"},
                {"--look","0,0","--y","320,400"}}){
            var command=new ArrayList<>(List.of(prefix));command.addAll(List.of(tail));
            check(ServerMain.run(command.toArray(String[]::new))!=0&&!Files.exists(base.resolve("not-written.png")),"invalid 3D generator options");
        }
    }
    private static Optional<Path> assets(Path root)throws IOException{
        String[] env={"CALCITE_TEST_SURFACE_ASSETS","CALCITE_TEST_CARVER_ASSETS","CALCITE_TEST_FEATURE_FACTS","CALCITE_TEST_STRUCTURE_ASSETS","CALCITE_TEST_VANILLA_BUNDLE"};
        String[] names={"surface.json.gz","carvers.json.gz","features.gz","structures.json.gz","server-26.4.1.jar"};
        for(String key:env)if(System.getenv(key)==null)return Optional.empty();
        Path out=Files.createDirectories(root.resolve("assets"));
        for(int i=0;i<env.length;i++){
            Path source=Path.of(System.getenv(env[i])),dest=out.resolve(names[i]);
            try{Files.createLink(dest,source);}catch(IOException|UnsupportedOperationException noLink){Files.copy(source,dest);}
        }
        return Optional.of(out);
    }
    private static Tag blockTag(int state){
        Tag tag=VanillaWorldRegistries.v26_4_1().blockStates().encode(state);
        return tag instanceof CompoundTag?tag:new CompoundTag(Map.of("id",tag));
    }
    /** Recreate the exact native raw-state and upscaled-biome palettes, not Java-generated data. */
    private static void nativeFixture(Path file,Path region)throws Exception{
        byte[] witness=Files.readAllBytes(file);
        check(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(witness)).equals(
                "774f63cc2041445f928450e9ebd851346391830db41a5064e1ee077df1ca788c"),"native witness digest");
        try(var in=new DataInputStream(new ByteArrayInputStream(witness))){
            check(in.readInt()==0x43474631,"native center magic");int cx=in.readInt(),cz=in.readInt(),bottom=in.readInt(),height=in.readInt();
            check(cx==-33&&cz==31&&bottom==-64&&height==384,"native center coords/height");
            int[] states=new int[height*256],biomes=new int[height*256];
            for(int i=0;i<states.length;i++)states[i]=in.readInt();for(int i=0;i<biomes.length;i++)biomes[i]=in.readInt();
            var sections=new ArrayList<Tag>();
            var reg=VanillaWorldRegistries.v26_4_1();
            for(int y=0;y<height/16;y++){
                int at=y*4096;
                var blocks=new LinkedHashMap<Integer,Integer>();var climate=new LinkedHashMap<Integer,Integer>();
                for(int i=at;i<at+4096;i++){blocks.computeIfAbsent(states[i],ignored->blocks.size());climate.computeIfAbsent(biomes[i],ignored->climate.size());}
                var bp=blocks.keySet().stream().map(StockGeneratorSceneTest::blockTag).toList();
                var cp=climate.keySet().stream().map(reg.biomes()::encode).toList();
                var b=grid(bp,4,1,(x,dy,z)->blocks.get(states[at+dy*256+z*16+x]));
                var c=grid(cp,1,1,(x,dy,z)->climate.get(biomes[at+dy*256+z*16+x]));
                sections.add(layer((bottom>>4)+y,b,c));
            }
            save(region,doc(new ChunkPos(cx,cz),sections,"minecraft:full",ChunkNbtDocument.DATA_VERSION_26_4_1));
        }
    }
    private static void actual(Path root,Path assets)throws Exception{
        Path png=root.resolve("generated.png");
        // The generated center is the same stock normal structure-enabled fixture as
        // the previously independently sealed Calx raw block / biome witness.
        var area=new Area(-528,496,-513,511);var range=new HeightRange(-16,95);var camera=new Camera(45,30,null,null);
        int w=96,h=80;
        String[] args={"--render-generator","vanilla","--assets",assets.toString(),"--seed","42","--look","45,30","--view","biomes",
                "--size","96,80","--area","-528,496,-513,511","--y","-16,95","--out",png.toString()};
        check(ServerMain.run(args)==0,"actual 3D generator CLI");
        BufferedImage actual=ImageIO.read(png.toFile());
        check(actual.getWidth()==w&&actual.getHeight()==h,"actual 3D size");
        int visible=0;int[] pixels=actual.getRGB(0,0,w,h,null,0,w);for(int color:pixels)if((color>>>24)!=0)visible++;
        check(visible>0&&visible<w*h,"actual rendered terrain silhouette");
        System.out.println("one real normal stock center, generated/lit/private-Anvil/camera PNG, "+visible+" visible pixels");
        String source=System.getenv("CALCITE_TEST_NATIVE_FULL_GENERATION_WITNESS");
        if(source!=null){
            Path reference=root.resolve("native/region");nativeFixture(Path.of(source),reference);
            var expected=SavedSceneRenderer.draw(reference,OVERWORLD,View.BIOMES,area,range,camera,w,h).image();
            check(Arrays.equals(pixels,expected.getRGB(0,0,w,h,null,0,w)),"native raw source reconstructed 3D pixels must match");
            System.out.println("7680/7680 exact 3D pixels from independent Calx raw generated center in the same proven scene renderer");
        }
    }
    public static void main(String[] args)throws Exception{
        planning();Path root=Files.createTempDirectory("generator-scene-test");
        try{refusals(root);var input=assets(root);if(input.isPresent())actual(root,input.orElseThrow());
            else System.out.println("generation test skipped; explicit pinned stock exports not supplied");
        }finally{try(var files=Files.walk(root)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
    }
}
