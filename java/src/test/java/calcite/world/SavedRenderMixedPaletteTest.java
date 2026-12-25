package calcite.world;

import calcite.wire.NbtCodec.*;
import calcite.world.SavedMapRenderer.*;
import calcite.world.SceneCamera.Camera;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.*;
import static calcite.world.SavedMapRendererTest.*;

/** Real mixed binary NBT palette must be read as the same logical blocks as
 * an equivalent uniform-compound palette, including actual property shapes. */
public final class SavedRenderMixedPaletteTest {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static int[] pixels(BufferedImage b){return b.getRGB(0,0,b.getWidth(),b.getHeight(),null,0,b.getWidth());}
    private static void same(BufferedImage a,BufferedImage b,String why){
        check(a.getWidth()==b.getWidth()&&a.getHeight()==b.getHeight()&&Arrays.equals(pixels(a),pixels(b)),why);
    }
    private static final String WORLD="minecraft:overworld";
    private static Tag compound(Tag t){return t instanceof CompoundTag?t:new CompoundTag(Map.of("id",t));}
    private static void fixture(Path root)throws Exception{
        var reg=VanillaWorldRegistries.v26_4_1();
        var stone=reg.blockStates().decode(id("stone"));
        var air=reg.blockStates().decode(id("air"));
        var stairs=reg.blockStates().decode(new CompoundTag(Map.of("id",id("oak_stairs"),
                "properties",new CompoundTag(Map.of("facing",new StringTag("east"),"half",new StringTag("top"))))));
        check(reg.blockStates().encode(stone) instanceof StringTag&&reg.blockStates().encode(stairs) instanceof CompoundTag,
                "must exercise an actual mixed simple/full state palette");
        var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,reg.blockStates().size(),air);
        var biomes=new RuntimePalette(RuntimePalette.Kind.BIOMES,reg.biomes().size(),reg.biomes().decode(id("plains")));
        for(int y=0;y<16;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
            blocks.set(x,y,z,y<3?stone:y==3&&x>=8?stairs:air);
        var physical=ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,reg.blockStates(),blocks)
                .withPalette(RuntimePalette.Kind.BIOMES,reg.biomes(),biomes);
        var pos=new ChunkPos(0,0);
        Path wrapped=root.resolve("wrapped/region"),plain=root.resolve("plain/region");
        save(wrapped,doc(pos,List.of(physical.tag()),"minecraft:full",ChunkNbtDocument.DATA_VERSION_26_4_1));
        // The standard Anvil read, not a synthetic wrapper injected into the
        // renderer, must produce the expected physically anonymous members.
        ChunkNbtDocument reread;
        try(var reader=SavedMapRegionReader.open(wrapped,0,0)){reread=reader.read(pos).orElseThrow();}
        var reloaded=reread.sections().getFirst();
        var container=(CompoundTag)reloaded.tag().children().get("block_states");
        var list=(ListTag)container.children().get("palette");
        check(list.elementType()==10,"mixed binary NBT palette is a compound list");
        int anonymous=0,property=0;
        for(Tag t:list.elements())if(t instanceof CompoundTag c){
            if(c.children().keySet().equals(Set.of("")))anonymous++;
            else if(c.children().get("properties") instanceof CompoundTag)property++;
        }
        check(anonymous==2&&property==1,"two physical anonymous simple names plus full stair state");
        var decoded=reloaded.palette(RuntimePalette.Kind.BLOCK_STATES,reg.blockStates()).orElseThrow();
        for(int i=0;i<4096;i++)check(decoded.get(i)==blocks.get(i),"ordinary loader state identity");
        var expectedEntries=new ArrayList<Tag>();
        for(int i=0;i<list.elements().size();i++)expectedEntries.add(compound(ChunkSidecarNbt.item(list,i)));
        var sameContainer=new LinkedHashMap<>(container.children());
        sameContainer.put("palette",new ListTag(10,expectedEntries));
        var sameLayer=new LinkedHashMap<>(reloaded.tag().children());
        sameLayer.put("block_states",new CompoundTag(sameContainer));
        save(plain,doc(pos,List.of(new CompoundTag(sameLayer)),"minecraft:full",ChunkNbtDocument.DATA_VERSION_26_4_1));
        var area=new Area(0,0,15,15);var line=new Line(0,4,15,4);var range=new HeightRange(64,79);
        var camera=new Camera(45,32,null,null);
        for(var view:View.values()){
            same(SavedMapRenderer.draw(wrapped,WORLD,view,area,1).image(),
                    SavedMapRenderer.draw(plain,WORLD,view,area,1).image(),"binary mixed map "+view);
            if(view!=View.HEIGHTS)same(SavedMapRenderer.drawSlice(wrapped,WORLD,view,line,range,1).image(),
                    SavedMapRenderer.drawSlice(plain,WORLD,view,line,range,1).image(),"binary mixed slice "+view);
            same(SavedSceneRenderer.draw(wrapped,WORLD,view,area,range,camera,48,40).image(),
                    SavedSceneRenderer.draw(plain,WORLD,view,area,range,camera,48,40).image(),"binary mixed scene "+view);
        }
        var filter=RenderBlockFilter.parse("stone",null,null);
        same(SavedMapRenderer.draw(wrapped,WORLD,View.BLOCKS,area,1,filter).image(),
                SavedMapRenderer.draw(plain,WORLD,View.BLOCKS,area,1,filter).image(),"mixed filtered map");
        same(SavedMapRenderer.drawSlice(wrapped,WORLD,View.BLOCKS,line,range,1,filter).image(),
                SavedMapRenderer.drawSlice(plain,WORLD,View.BLOCKS,line,range,1,filter).image(),"mixed filtered slice");
        same(SavedSceneRenderer.draw(wrapped,WORLD,View.BLOCKS,area,range,camera,48,40,filter).image(),
                SavedSceneRenderer.draw(plain,WORLD,View.BLOCKS,area,range,camera,48,40,filter).image(),"mixed filtered scene");
        // Nonanonymous or ambiguous wrapper must not be interpreted as a simple name.
        var malformed=new CompoundTag(Map.of("",id("stone"),"unrelated",id("dirt")));
        var bad=SavedMapRenderer.Grid.read(grid(List.of(malformed),4,1,(x,y,z)->0),4,1,ScenePalette::block);
        check(bad.values().getFirst().nothing(),"malformed multiple-key wrapper is not unwrapped");
        System.out.println("physical mixed NBT: 4096/4096 ordinary raw states; 11 picture variants identical, malformed ambiguous wrapper not unwrapped");
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("render-mixed-palette");
        try{fixture(root);}finally{try(var files=Files.walk(root)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
    }
}
