package calcite.world;

import calcite.ServerMain;
import calcite.world.SavedMapRenderer.*;
import calcite.world.SavedSceneRenderer.*;
import calcite.world.SceneCamera.*;
import calcite.wire.NbtCodec.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import static calcite.world.SavedMapRendererTest.*;

/** Native CAL-2498 actual saved start/reference selection and depth-tested scene marks. */
public final class SavedStructureSceneTest {
    static final String OVERWORLD="minecraft:overworld";
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static int VERSION=ChunkNbtDocument.DATA_VERSION_26_4_1;
    private static Camera flat(double yaw,double pitch){return new Camera(yaw,pitch,null,null);}
    private static Cuboid b(int x,int y,int z,int x2,int y2,int z2){return new Cuboid(x,y,z,x2,y2,z2);}
    private static Tag piece(Tag bb){return new CompoundTag(Map.of("id",id("jigsaw"),"BB",bb));}
    private static Tag start(String id,Cuboid... boxes){
        List<Tag> pieces=new ArrayList<>();
        for(var b:boxes)pieces.add(piece(new IntArrayTag(new int[]{b.x1(),b.y1(),b.z1(),b.x2(),b.y2(),b.z2()})));
        return new CompoundTag(Map.of("id",new StringTag(id),"Children",new ListTag(pieces.isEmpty()?0:10,pieces)));
    }
    private static Tag structures(Map<String,Tag> starts,Map<String,Tag> refs){
        return new CompoundTag(Map.of("starts",new CompoundTag(starts),"References",new CompoundTag(refs)));
    }
    private static void rawIndex(){
        var pieces=List.of(piece(new IntArrayTag(new int[]{9,8,7,1,2,3,4})),
                piece(new LongArrayTag(new long[]{-2,-3,-4,0,0,0})),
                piece(new ByteArrayTag(new byte[]{2,4,6,3,5,7})),
                piece(new ListTag(6,List.of(new DoubleTag(-1.9),new DoubleTag(-2.1),new DoubleTag(3.9),new DoubleTag(4.1),new DoubleTag(5.9),new DoubleTag(6.3)))),
                piece(new IntArrayTag(new int[]{1,2,3,4,5})),piece(new StringTag("malformed")));
        var starts=new LinkedHashMap<String,Tag>();
        starts.put("probe:shape",new CompoundTag(Map.of("id",id("unrelated"),"Children",new ListTag(10,pieces))));
        starts.put("probe:none",start("probe:none"));
        var pos=new ChunkPos(-1,0);
        var keys=new long[]{pos.pack(),new ChunkPos(7,8).pack(),new ChunkPos(8,0).pack(),new ChunkPos(-1,9).pack(),new ChunkPos(Integer.MAX_VALUE,Integer.MIN_VALUE).pack()};
        var idx=SceneStructureIndex.read(pos,structures(starts,Map.of("probe:shape",new LongArrayTag(keys))));
        check(idx.starts().size()==1&&idx.starts().getFirst().id().equals("probe:shape"),"raw start key not internal id; absent piece boxes discarded");
        var held=idx.starts().getFirst();
        check(held.pieces().equals(List.of(b(1,2,3,9,8,7),b(-2,-3,-4,0,0,0),b(2,4,6,3,5,7),b(-1,-2,3,4,5,6)))&&held.whole().equals(b(-2,-3,-4,9,8,7)),"literal native piece box rules");
        check(idx.refs().equals(List.of(new SceneStructureIndex.Reference("probe:shape",new ChunkPos(7,8)))),"native range 8 and self exclusion");
    }
    private static ChunkNbtDocument saved(ChunkPos pos,Map<String,Tag> starts,Map<String,Tag> refs,String status,int version){
        var blocks=grid(List.of(id("stone"),id("glass"),id("air")),4,1,(x,y,z)->y<=6?0:y==7?1:2);
        var doc=doc(pos,List.of(layer(0,blocks,all("plains"))),"minecraft:"+status,version);
        var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("structures",structures(starts,refs));
        return doc.withTag(new CompoundTag(fields));
    }
    private static void world(Path region)throws Exception{
        var far=new ChunkPos(2,0);var begun=new ChunkPos(3,1);
        for(int z=-1;z<3;z++)for(int x=-1;x<3;x++){
            var pos=new ChunkPos(x,z);var starts=new LinkedHashMap<String,Tag>();var refs=new LinkedHashMap<String,Tag>();
            if(x==0&&z==0){
                starts.put("test:hut",start("test:hut",b(2,6,2,6,9,6),b(6,6,2,9,7,4)));
                starts.put("test:nothing",start("test:nothing"));
            }
            if(x==-1&&z==-1)starts.put("test:hut",start("test:hut",b(-14,0,-14,-12,3,-12)));
            if(pos.equals(far))starts.put("test:tower",start("test:tower",b(28,5,1,33,30,6)));
            if(x==1&&z==0)refs.put("test:tower",new LongArrayTag(new long[]{far.pack()}));
            if(x==2&&z==1)refs.put("test:mine",new LongArrayTag(new long[]{begun.pack()}));
            save(region,saved(pos,starts,refs,"full",VERSION));
        }
        save(region,saved(begun,Map.of("test:mine",start("test:mine",b(40,2,18,55,9,29)),
                "test:well",start("test:well",b(50,2,18,55,9,29))),Map.of(),"structure_starts",VERSION));
    }
    private static int count(BufferedImage image,int rgb){
        int n=0;for(int y=0;y<image.getHeight();y++)for(int x=0;x<image.getWidth();x++)if(image.getRGB(x,y)==(0xff000000|rgb))n++;return n;
    }
    private static int dimmed(int color,int block){
        int out=0;for(int shift=0;shift<24;shift+=8)out|=(int)(((color>>shift)&255)*.3+((block>>shift)&255)*.7+.5)<<shift;
        return out;
    }
    private static SavedSceneRenderer.Drawn draw(Path region,Area area,Camera camera,int width,int height,RenderBlockFilter filter,boolean boxes)throws IOException{
        return SavedSceneRenderer.draw(region,OVERWORLD,View.BLOCKS,area,null,camera,width,height,filter,boxes);
    }
    private static void sourceGeometry(Path region)throws Exception{
        var all=SavedSceneRenderer.read(region,OVERWORLD,View.BLOCKS,null,null,null,true);
        var names=all.structureBoxes().stream().map(SceneStructureIndex.Start::id).sorted().toList();
        check(all.chunks()==16&&names.equals(List.of("test:hut","test:hut","test:mine","test:tower")),"native visible structure starts "+names);
        var hut=SavedSceneRenderer.select(region,OVERWORLD,new Area(-16,-16,31,31),"test:hut");
        check(hut.box().equals(b(2,6,2,9,9,6)),"union of two actual saved pieces, nearest hut");
        var other=SavedSceneRenderer.select(region,OVERWORLD,new Area(-16,-16,-1,-1),"test:hut");
        check(other.box().equals(b(-14,0,-14,-12,3,-12)),"nearest other hut");
        var begun=SavedSceneRenderer.select(region,OVERWORLD,null,"test:mine");
        check(begun.box().equals(b(40,2,18,55,9,29)),"referenced unfinished mine");
        var missing=SavedSceneRenderer.select(region,OVERWORLD,null,"test:well");
        check(missing.box()==null&&missing.available().equals(List.of("test:hut","test:mine","test:tower")),"unreferenced well not listed");
        var onlyNear=new Area(16,0,31,15);
        var scene=SavedSceneRenderer.read(region,OVERWORLD,View.BLOCKS,onlyNear,null,null,true);
        check(scene.structureBoxes().size()==1&&scene.structureBoxes().getFirst().id().equals("test:tower"),"external completed start by reference");
        check(SavedSceneRenderer.select(region,OVERWORLD,onlyNear,"test:tower").box()==null,"selection does not search outside area");
        for(Area area:List.of(new Area(32,16,63,31),new Area(32,16,47,31))){
            var actual=SavedSceneRenderer.read(region,OVERWORLD,View.BLOCKS,area,null,null,true).structureBoxes();
            check(actual.size()==1&&actual.getFirst().id().equals("test:mine"),"unfinished mine via finished reference inside and outside area");
        }
        System.out.println("native structure collection: actual custom IDs, piece union, bounded refs, nearest selection, unfinished/external owner rules");
    }
    private static void marks(Path region)throws Exception{
        int structure=SceneStrokes.STRUCTURE,piece=SceneStrokes.PIECE;
        var plain=draw(region,null,flat(180,90),640,640,null,false).image();
        var boxes=draw(region,null,flat(180,90),640,640,null,true).image();
        check(count(plain,structure)==0,"no overlay without option");
        check(count(boxes,structure)>300&&count(boxes,piece)>20,"native whole and piece pixel counts "+count(boxes,structure)+","+count(boxes,piece));
        var near=draw(region,new Area(16,0,31,15),flat(180,90),640,640,null,true).image();
        check(count(near,structure)>100&&count(near,piece)==0,"external tower whole edge");
        for(Area area:List.of(new Area(32,16,63,31),new Area(32,16,47,31))){
            var mine=draw(region,area,flat(180,90),640,640,null,true).image();
            check(count(mine,structure)>100,"mine overlay "+count(mine,structure));
        }
        var without=RenderBlockFilter.parse(null,"glass",null);
        for(var camera:List.of(new Camera(0,60,null,new Point(-4,30,-24)),flat(0,60))){
            var hidden=draw(region,new Area(-16,-16,15,15),camera,640,640,without,true).image();
            int bright=count(hidden,structure),dim=count(hidden,dimmed(structure,0x7c7e80));
            check(bright>50&&dim>50,"native visible and occluded line pixels "+bright+","+dim);
            System.out.println("native visible/occluded whole overlay pixels: "+bright+" / "+dim);
        }
    }
    private static void cli(Path world,Path root)throws Exception{
        var saved=capture(world);var out=root.resolve("scene.png");
        String[] overlay={"--render",world.toString(),"--look","20,35","--fov","50","--structures","--size","160,120","--out",out.toString()};
        check(ServerMain.run(overlay)==0,"saved structure overlay CLI");
        byte[] first=Files.readAllBytes(out);
        check(ServerMain.run(overlay)==0&&Arrays.equals(first,Files.readAllBytes(out)),"overlay PNG deterministic bytes");
        String[] selection={"--render",world.toString(),"--look","180,90","--structure","test:hut","--without","glass",
                "--area","-16,-16,31,31","--size","80,80","--out",out.toString()};
        check(ServerMain.run(selection)==0,"saved nearest structure CLI");
        var image=ImageIO.read(out.toFile());
        check(image.getWidth()==80&&image.getHeight()==80&&image.getRGB(40,40)==0xff7c7e80,"selected actual terrain truncation");
        check(ServerMain.run(new String[]{"--render",world.toString(),"--look","0,90","--structure","test:mine","--size","80,80","--out",out.toString()})==0,
                "referenced unfinished selection CLI");
        byte[] prev=Files.readAllBytes(out);
        for(String[] tail:new String[][]{{"--structures"},{"--structure","test:hut"},{"--look","0,0","--structure","A B"},
                {"--look","0,0","--structure","test:well"},{"--look","0,0","--structure","test:tower","--area","16,0,31,15"}}){
            var cmd=new ArrayList<>(List.of("--render",world.toString(),"--out",out.toString()));cmd.addAll(List.of(tail));
            check(ServerMain.run(cmd.toArray(String[]::new))!=0&&Arrays.equals(prev,Files.readAllBytes(out)),"invalid selection not written");
        }
        check(capture(world).equals(saved)&&!Files.exists(world.resolve("session.lock")),"source world unchanged");
        System.out.println("real Anvil: deterministic overlay PNG, nearest/unfinished structure CLI, output and terrain preserved on refusals");
    }
    private static Tag refer(ChunkPos pos){return new LongArrayTag(new long[]{pos.pack()});}
    private static void orderedOutside(Path region)throws Exception{
        var northWest=new ChunkPos(31,31);var northEast=new ChunkPos(32,31);
        var southWest=new ChunkPos(31,32);var southEast=new ChunkPos(32,32);
        var a=new ChunkPos(30,31);var b=new ChunkPos(33,31);var c=new ChunkPos(30,32);
        var d=new ChunkPos(33,32);var e=new ChunkPos(30,30);var f=new ChunkPos(34,31);
        var drawn=List.of(northWest,northEast,southWest,southEast);
        var encounter=List.of(a,b,c,e,d,f);
        var expected=List.of(f,b,d,e,a,c);
        check(SceneStructureIndex.outsideOrder(encounter).equals(expected),"native elsewhere.pop group order");
        var refs=new LinkedHashMap<ChunkPos,List<SceneStructureIndex.Reference>>();
        var sources=List.of(List.of(a,b),List.of(c,a),List.of(e,d),List.of(f,b));
        for(int i=0;i<drawn.size();i++){
            var from=drawn.get(i);String inside="test:inside"+i;
            var own=new LinkedHashMap<String,Tag>();own.put(inside,start(inside,b(498+i,5,500,508+i,9,510)));
            var each=new LinkedHashMap<String,Tag>();var observed=new ArrayList<SceneStructureIndex.Reference>();
            for(var owner:sources.get(i)){
                String id="test:outside"+encounter.indexOf(owner);
                each.put(id,refer(owner));observed.add(new SceneStructureIndex.Reference(id,owner));
            }
            refs.put(from,observed);save(region,saved(from,own,each,"full",VERSION));
        }
        check(SceneStructureIndex.referencedOutside(drawn,refs).equals(expected),"real generated outside request order");
        for(int i=0;i<encounter.size();i++){
            var owner=encounter.get(i);String id="test:outside"+i;
            var own=new LinkedHashMap<String,Tag>();
            own.put(id,start(id,b(500+i,3,504,514+i,12,517)));
            // A finished outside chunk contributes every actual start;
            // an unfinished one contributes only the exact referring ID.
            if(i==1||i==2)own.put("test:extra"+i,start("test:extra"+i,b(516,4+i,508,520,11+i,520)));
            save(region,saved(owner,own,Map.of(),i==2?"structure_starts":"full",VERSION));
        }
        var area=new Area(496,496,527,527);
        var scene=SavedSceneRenderer.read(region,OVERWORLD,View.BLOCKS,area,null,null,true);
        var ordered=scene.structureBoxes().stream().map(SceneStructureIndex.Start::id).toList();
        check(ordered.equals(List.of("test:inside3","test:inside2","test:inside1","test:inside0",
                "test:outside5","test:outside1","test:extra1","test:outside4","test:outside3","test:outside0","test:outside2")),
                "native kept.pop + outside group source geometry "+ordered);
        var lens=scene.lens(flat(180,90),128,128);
        var actual=scene.draw(lens,128,128);
        var independent=SceneStrokes.draw(scene,lens,128,128,scene.structureBoxes(),1);
        check(Arrays.equals(actual.getRGB(0,0,128,128,null,0,128),independent.getRGB(0,0,128,128,null,0,128)),"ordered native scene pixels");
        var left=new java.io.ByteArrayOutputStream();var right=new java.io.ByteArrayOutputStream();
        ImageIO.write(actual,"png",left);ImageIO.write(independent,"png",right);
        check(Arrays.equals(left.toByteArray(),right.toByteArray()),"ordered scene PNG bytes");
        System.out.println("native four-region draw order, six outside requests grouped LIFO and finished/unfinished geometry, 16384 exact PNG pixels");
    }
    private static void materialAliases(Path region)throws Exception{
        var pos=new ChunkPos(0,0);
        var slab=new CompoundTag(Map.of("id",new StringTag(":oak_slab"),"properties",new CompoundTag(Map.of("type",new StringTag("bottom")))));
        var packed=new BitStorage(4,4096);
        for(int i=0;i<4096;i++)packed.set(i,i&3);
        var blocks=new CompoundTag(Map.of("palette",ChunkSidecarNbt.mixedList(List.of(new StringTag(":stone"),slab,
                new StringTag(":unknown"),new StringTag("DUMMY"))),"data",new LongArrayTag(packed.words())));
        var biomes=grid(List.of(new StringTag(":plains"),new StringTag("DUMMY"),new StringTag("probe:custom"),new StringTag(":unknown")),1,1,
                (x,y,z)->x&3);
        save(region,doc(pos,List.of(layer(0,blocks,biomes)),"minecraft:full",VERSION));
        var line=new Line(0,0,3,0);var range=new HeightRange(0,0);
        var blockSlice=SavedMapRenderer.drawSlice(region,View.BLOCKS,line,range,1).image();
        var biomeSlice=SavedMapRenderer.drawSlice(region,View.BIOMES,line,range,1).image();
        int[] blockColors={0x7c7e80,0x9a7b4b,0xd3983f,0x74f46e};
        int[] biomeColors={0x90b65a,0x74f46e,0x3fd355,0x1a66b2};
        for(int i=0;i<4;i++){
            check(blockSlice.getRGB(i,0)==(0xff000000|blockColors[i]),"native block alias/raw fallback "+i);
            check(biomeSlice.getRGB(i,0)==(0xff000000|biomeColors[i]),"native biome alias/namespaced fallback "+i);
        }
        var alias=ScenePalette.block(slab);
        var canonical=ScenePalette.block(new CompoundTag(Map.of("id",id("oak_slab"),"properties",new CompoundTag(Map.of("type",new StringTag("bottom"))))));
        check(alias.equals(canonical)&&alias.shape()!=SceneOutline.WHOLE,"aliased native outline shape");
        var scene=SavedSceneRenderer.read(region,OVERWORLD,View.BLOCKS,new Area(0,0,3,0),range,null,false);
        for(int x=0;x<4;x++){
            var ray=new Ray(new Point(x+.5,2,.5),new Point(0,-1,0));
            check(scene.look(ray).color()==(0xff000000|blockColors[x]),"native scene alias top color "+x);
        }
        System.out.println("native material aliases and raw custom/DUMMY FNV colors, actual slice and outline scene samples");
    }
    public static void main(String[] args)throws Exception{
        rawIndex();
        var root=Files.createTempDirectory("structure-scene");Path world=root.resolve("world"),region=world.resolve("region");
        try{world(region);sourceGeometry(region);marks(region);cli(world,root);
            orderedOutside(root.resolve("ordered"));
            materialAliases(root.resolve("aliases"));
        }
        finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
