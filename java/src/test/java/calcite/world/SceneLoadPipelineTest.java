package calcite.world;

import calcite.wire.NbtCodec.*;
import calcite.world.SavedMapRenderer.*;
import calcite.world.SceneCamera.Camera;
import java.nio.file.*;
import java.util.*;
import java.io.ByteArrayOutputStream;
import java.security.MessageDigest;
import javax.imageio.ImageIO;
import static calcite.world.SavedMapRendererTest.*;

/** Native scene.found/trimmed and independent filled_in, real MCA files
 * across four regions. Witness mode also works against the prior renderer. */
public final class SceneLoadPipelineTest {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static final Area AREA=new Area(-31,-29,30,29);
    private static final HeightRange RANGE=new HeightRange(65,81);
    private static final int VERSION=ChunkNbtDocument.DATA_VERSION_26_4_1;
    private static void fixture(Path folder)throws Exception{
        var biomes=grid(List.of(id("plains"),id("forest")),1,1,(x,y,z)->x<8?0:1);
        var mixed=grid(List.of(id("air"),id("stone"),id("glass"),id("oak_slab")),4,1,(x,y,z)->
                y<2+(x+z)/6?1:y<8&&x==7?2:y==3&&z%5==0?3:0);
        for(int z=-2;z<2;z++)for(int x=-2;x<2;x++){
            var pos=new ChunkPos(x,z);if(x==1&&z==1)continue;
            if(x==1&&z==0){save(folder,doc(pos,List.of(layer(4,all("stone"),biomes)),"minecraft:full",VERSION+1));continue;}
            if(x==0&&z==1){save(folder,doc(pos,List.of(layer(4,all("stone"),biomes)),"minecraft:features",VERSION));continue;}
            var sections=new ArrayList<Tag>();
            for(int sy=-16;sy<48;sy++)sections.add(layer(sy,sy==4||sy==5?mixed:all("stone"),biomes));
            if(x==-2&&z==1){
                // Out-of-cut malformed palette must still be rejected as
                // native ground.chunk precedes trimming/bare.
                var first=(CompoundTag)sections.getFirst();
                var fields=new LinkedHashMap<>(first.children());
                fields.put("block_states",new CompoundTag(Map.of("palette",new ListTag(8,List.of()))));
                sections.set(0,new CompoundTag(fields));
            }
            save(folder,doc(pos,sections,"minecraft:full",VERSION));
        }
    }
    private static byte[] png(java.awt.image.BufferedImage image)throws Exception{
        var out=new ByteArrayOutputStream();ImageIO.write(image,"png",out);return out.toByteArray();
    }
    private static int compareRetained(Path folder)throws Exception{
        int nonnull=0;
        for(var view:View.values()){
            var input=SavedMapRenderer.sceneInput(folder,"minecraft:overworld",AREA,null,false,view,RANGE,4);
            check(input.chunks().size()==12&&input.newer()==1&&input.unreadable()==1,"native finished status before trim");
            for(var cells:input.chunks().values()){
                check(cells.bottom()==-16&&cells.layers().length==64,"native extent retained");
                for(int i=0;i<64;i++){
                    var layer=cells.layers()[i];
                    if(i==20||i==21){
                        check(layer!=null&&(layer.biomes()!=null)==(view==View.BIOMES),"view-specific retained layer");
                        nonnull++;
                    }else check(layer==null,"out-of-cut payload retained");
                }
            }
        }
        return nonnull;
    }
    private static String render(Path folder,boolean witness)throws Exception{
        var digest=MessageDigest.getInstance("SHA-256");
        var filters=Arrays.asList(null,RenderBlockFilter.parse(null,"glass",null));
        for(var view:View.values())for(var filter:filters)for(var range:List.of(RANGE,new HeightRange(73,85))){
            var scene=SavedSceneRenderer.read(folder,"minecraft:overworld",view,AREA,range,filter,true);
            check(scene.chunks()==12&&scene.newer()==1&&scene.unreadable()==1,"scene counts");
            var camera=new Camera(27,36,null,null);
            var lens=scene.lens(camera,79,63);var image=scene.draw(lens,79,63);
            byte[] bytes=png(image);
            if(!witness){
                var serial=SavedSceneRenderer.read(folder,"minecraft:overworld",view,AREA,range,filter,true,1);
                var parallel=SavedSceneRenderer.read(folder,"minecraft:overworld",view,AREA,range,filter,true,4);
                check(serial.visible().equals(parallel.visible())&&scene.visible().equals(serial.visible()),"native filled cut");
                check(serial.chunks()==parallel.chunks()&&serial.newer()==parallel.newer()&&serial.unreadable()==parallel.unreadable(),"native receipt count");
                check(Arrays.equals(bytes,png(serial.draw(serial.lens(camera,79,63),79,63,1)))&&
                        Arrays.equals(bytes,png(parallel.draw(parallel.lens(camera,79,63),79,63,4))),"native serial/parallel PNG");
            }
            digest.update(scene.visible().orElseThrow().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            digest.update(bytes);
        }
        return HexFormat.of().formatHex(digest.digest());
    }
    public static void main(String[] args)throws Exception{
        boolean witness=args.length!=0;
        var temp=Files.createTempDirectory("native-scene-load");
        try{
            var folder=temp.resolve("region");fixture(folder);var before=capture(temp);
            int retained=witness?0:compareRetained(folder);
            String digest=render(folder,witness);
            check(capture(temp).equals(before),"renderer changed MCA");
            System.out.println("native scene load witness "+digest+" pixels="+(12*79*63)+" retained layers="+retained);
        }finally{try(var files=Files.walk(temp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
