package calcite.world;

import calcite.ServerMain;
import calcite.world.SceneCamera.*;
import calcite.world.SavedMapRenderer.*;
import calcite.wire.NbtCodec.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import static calcite.world.SavedMapRendererTest.*;

/** Native CAL-2498 cameras, sides, transparent outlines, cuts and independent ray search. */
public final class SavedSceneRendererTest {
    static final String OVERWORLD="minecraft:overworld";
    private static int pixels;
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void close(double actual,double expected,double epsilon,String why){check(Math.abs(actual-expected)<=epsilon,why+" "+actual+" != "+expected);}
    private static void same(int got,int want,String why){
        for(int shift:new int[]{0,8,16,24})check(Math.abs(((got>>>shift)&255)-((want>>>shift)&255))<=1,why+" "+Integer.toHexString(got)+" != "+Integer.toHexString(want));
    }
    private static int lit(int color,double light){return mixed(new int[]{color},new double[]{light});}
    private static int mixed(int[] colors,double[] lights){
        double[] parts=new double[3];double left=1;
        for(int i=0;i<colors.length;i++){
            double share=i+1==colors.length?left:left*.6;
            for(int k=0;k<3;k++)parts[k]+=share*lights[i]*((colors[i]>>(16-8*k))&255);
            left-=share;
        }
        return 0xff000000|((int)(parts[0]+.5)<<16)|((int)(parts[1]+.5)<<8)|(int)(parts[2]+.5);
    }
    private static Camera flat(double yaw,double pitch){return new Camera(yaw,pitch,null,null);}
    private static Point p(double x,double y,double z){return new Point(x,y,z);}
    private static void cameras(){
        var low=p(-40,3,100);var high=p(12,90,131);int cases=0;
        for(double[] direction:new double[][]{{0,0},{45,30},{-130,-20},{180,90},{77,-90},{359,89}})
            for(Double fov:new Double[]{null,30.,70.,150.})for(double aspect:new double[]{.25,1,1.7777777777777777,6}){
                var lens=Lens.of(new Camera(direction[0],direction[1],fov,null),aspect,low,high);
                double most=0,near=Double.POSITIVE_INFINITY,far=0;
                for(int i=0;i<8;i++){
                    var c=p((i&1)==0?low.x():high.x(),(i&2)==0?low.y():high.y(),(i&4)==0?low.z():high.z());
                    var ends=lens.line(c,c);check(ends!=null,"corner behind camera");
                    var at=ends.from();most=Math.max(Math.max(most,Math.abs(at.right())),Math.abs(at.up()));near=Math.min(near,at.away());far=Math.max(far,at.away());
                    var ray=lens.ray(at.right(),at.up());var off=ray.from().plus(ray.way().times(at.away())).minus(c);
                    check(Math.abs(off.x())<1e-6&&Math.abs(off.y())<1e-6&&Math.abs(off.z())<1e-6,"ray misses corner");
                }
                boolean least=Math.abs(near-(far-near)*.1)<1e-6;
                check((Math.abs(most-.96)<1e-6||least&&most<.96)&&near>0,"native fit bounds");cases++;
            }
        for(double[] a:new double[][]{{0,0,0,0,1},{90,0,-1,0,0},{-90,0,1,0,0},{-180,0,0,0,-1},{270,0,1,0,0},{360,0,0,0,1},{180,90,0,-1,0},{90,-90,0,1,0}}){
            var way=Lens.of(flat(a[0],a[1]),1,low,high).ray(.3,-.7).way();
            check(way.x()==a[2]&&way.y()==a[3]&&way.z()==a[4],"exact quarter turn");
        }
        check(cases==96,"camera fixture count");
        System.out.println("96 native camera fits, 768 corner rays, 8 exact axis directions");
    }
    private static CompoundTag state(String name,String... pairs){
        Map<String,Tag> fields=new LinkedHashMap<>(),properties=new LinkedHashMap<>();fields.put("id",id(name));
        for(int i=0;i<pairs.length;i+=2)properties.put(pairs[i],new StringTag(pairs[i+1]));
        if(!properties.isEmpty())fields.put("properties",new CompoundTag(properties));
        return new CompoundTag(fields);
    }
    private static void shapeTable(){
        var registry=VanillaWorldRegistries.v26_4_1();var outline=SceneOutline.stock();check(outline.boxCount()==2434,"exact shape table count");
        List<String> unseen=new ArrayList<>();
        for(int i=0;i<registry.blockTypeCount();i++){
            var b=registry.definitionAt(i);int state=b.first()+b.defaultOffset();
            var look=ScenePalette.block(new StringTag(b.name()));
            if(look.nothing()&&outline.ofState(state)!=0)unseen.add(b.name());
            check((look.kind()==0)==(SavedMapColors.stateNumber(state)==0),"stock map visibility changed "+b.name());
        }
        Collections.sort(unseen);
        check(unseen.equals(List.of("minecraft:barrier","minecraft:structure_void","minecraft:tripwire")),"native unseen "+unseen);
        check(ScenePalette.block(state("lava")).shape()==1&&ScenePalette.block(state("water")).shape()==1
                &&ScenePalette.block(state("light")).nothing(),"native fluid/light outline");
        check(ScenePalette.block(state("tall_grass")).shape()==SceneOutline.WHOLE+SceneOutline.THIN,"thin grass");
        check(ScenePalette.block(state("glass")).rgb()==0xd9eef2&&ScenePalette.block(state("glass")).through(),"glass color");
        System.out.println("all "+registry.blockTypeCount()+" default stock blocks checked against map visibility; 37840 exact outline state entries");
    }
    private static void fixture(Path folder,List<Tag> names,Values values,int bottom,int minChunk,int maxChunk)throws Exception{
        for(int z=minChunk;z<=maxChunk;z++)for(int x=minChunk;x<=maxChunk;x++){
            int cx=x,cz=z;
            var cells=grid(names,4,1,(bx,y,bz)->values.at(cx*16+bx,bottom*16+y,cz*16+bz));
            var biome=grid(List.of(id(x<0?"plains":"forest")),1,1,(a,b,c)->0);
            save(folder,doc(new ChunkPos(x,z),List.of(layer(bottom,cells,biome)),"minecraft:full",ChunkNbtDocument.DATA_VERSION_26_4_1));
        }
    }
    private static BufferedImage picture(SavedSceneRenderer.Scene scene,Camera camera,int w,int h){return scene.draw(scene.lens(camera,w,h),w,h);}
    private static void sides(Path folder)throws Exception{
        fixture(folder,List.of(state("air"),state("stone")),(x,y,z)->x==3&&y==4&&z==5?1:0,0,-1,1);
        var scene=SavedSceneRenderer.read(folder,OVERWORLD,View.BLOCKS,new Area(-16,-16,31,31),null);
        check(scene.chunks()==9&&scene.visible().orElseThrow().equals(new SavedSceneRenderer.Cuboid(3,4,5,3,4,5)),"native single block bounding box");
        for(double[] a:new double[][]{{0,90,1},{0,-90,.5},{0,0,.8},{180,0,.8},{90,0,.6},{-90,0,.6}}){
            var image=picture(scene,flat(a[0],a[1]),100,100);
            for(int y=0;y<100;y++)for(int x=0;x<100;x++){
                int want=x>=2&&x<98&&y>=2&&y<98?lit(0x7c7e80,a[2]):0;
                check(pixel(image,x,y)==want,"native orthographic face pixel "+x+","+y);pixels++;
            }
        }
        var far=picture(scene,new Camera(0,0,90.,p(3.5,4.5,-5)),200,200);
        for(int y=0;y<200;y++)for(int x=0;x<200;x++){
            check((pixel(far,x,y)!=0)==(x>=95&&x<105&&y>=95&&y<105),"native perspective silhouette");pixels++;
        }
        check(pixel(picture(scene,new Camera(180,0,90.,p(3.5,4.5,-5)),20,20),10,10)==0,"behind camera");
        System.out.println("100000 orthographic face and perspective silhouette pixels");
    }
    private static SavedSceneRenderer.Sample down(SavedSceneRenderer.Scene scene,double z){return scene.look(new Ray(p(3.5,40,z),p(0,-1,0)));}
    private static void transparency(Path folder)throws Exception{
        var names=List.<Tag>of(state("air"),state("stone"),state("water"),state("glass"),
                state("oak_slab","type","top","waterlogged","true"),state("oak_slab","type","bottom","waterlogged","true"),
                state("oak_slab","type","bottom"));
        fixture(folder,names,(x,y,z)->switch(z){
            case 0->y==0?1:y>=1&&y<=3?2:0;case 1->y==1||y==2?2:0;
            case 2->y==0?1:y==1||y==3?3:0;case 3->y==0?1:y==1?4:y==2?2:0;
            case 4->y==0?1:y==1||y==3?2:y==2?3:0;case 5->y==1?4:0;case 6->y==1?5:0;case 7->y==1?6:0;default->0;},0,0,0);
        var scene=SavedSceneRenderer.read(folder,OVERWORLD,View.BLOCKS,new Area(0,0,7,7),null);
        int water=0x3d6fd6,stone=0x7c7e80,pane=0xd9eef2,oak=0x9a7b4b;
        same(down(scene,.5).color(),mixed(new int[]{water,stone},new double[]{1,1}),"water over stone");
        int alone=down(scene,1.5).color();check((alone>>>24)==153&&(alone&255)==(int)((water&255)*.6+.5),"water alone");
        same(down(scene,2.5).color(),mixed(new int[]{pane,pane,stone},new double[]{1,1,1}),"two glass panes separated by air");
        same(down(scene,3.5).color(),mixed(new int[]{water,oak},new double[]{1,1}),"slab under water");
        same(down(scene,4.5).color(),mixed(new int[]{water,pane,water,stone},new double[]{1,1,1,1}),"glass among water");
        same(down(scene,5.5).color(),lit(oak,1),"waterlogged top slab");
        same(down(scene,6.5).color(),mixed(new int[]{water,oak},new double[]{1,1}),"waterlogged bottom slab");
        var dry=down(scene,7.5);same(dry.color(),lit(oak,1),"dry bottom slab");close(dry.away(),38.5,0,"slab shape distance");
        var up=scene.look(new Ray(p(3.5,-40,3.5),p(0,1,0)));same(up.color(),lit(stone,.5),"under stone");close(up.away(),40,0,"stone bottom");
        same(scene.look(new Ray(p(3.5,2.5,.5),p(0,-1,0))).color(),mixed(new int[]{water,stone},new double[]{1,1}),"camera in water");
        close(scene.look(new Ray(p(3.5,.5,.5),p(0,0,1))).away(),1.5,0,"camera inside stone");
        System.out.println("native transparent water/glass, partial/waterlogged slabs, camera-inside and exact ray depths");
    }
    private record Voxel(int x,int y,int z,Look look){}
    private static void walks(Path folder)throws Exception{
        List<Tag> names=List.of(state("air"),state("stone"),state("oak_slab","type","bottom"),state("oak_stairs","facing","east","half","top"),
                state("oak_fence","north","true","east","true"),state("lectern"),state("snow","layers","3"),state("tall_grass"));
        var random=new Random(2498);int[] values=new int[48*48*16];
        for(int i=0;i<values.length;i++){int x=i%48;values[i]=x<32&&random.nextDouble()<(x<16?.05:.005)?random.nextInt(1,8):0;}
        Values at=(x,y,z)->values[(y*48+z+16)*48+x+16];
        fixture(folder,names,at,0,-1,1);
        var area=new Area(-13,-9,25,30);
        var scene=SavedSceneRenderer.read(folder,OVERWORLD,View.BLOCKS,area,new HeightRange(1,13));
        var looks=names.stream().map(ScenePalette::block).toList();var voxels=new ArrayList<Voxel>();
        for(int y=1;y<=13;y++)for(int z=-9;z<=30;z++)for(int x=-13;x<=25;x++){
            var look=looks.get(at.at(x,y,z));if(look.shape()!=0)voxels.add(new Voxel(x,y,z,look));
        }
        int hits=0,rays=0;
        for(int i=0;i<3000;i++){
            var from=p(random.nextDouble(-30,45),random.nextDouble(-15,31),random.nextDouble(-30,45));
            var to=p(random.nextDouble(-13,26),random.nextDouble(1,14),random.nextDouble(-9,31));var way=to.minus(from);
            if(random.nextDouble()<.2)way=p(0,way.y(),way.z());
            if(random.nextDouble()<.2)way=p(way.x(),0,way.z());
            var ray=new Ray(from,way);double nearest=Double.POSITIVE_INFINITY;int color=0;
            for(var v:voxels){
                var low=p(v.x,v.y,v.z);var hit=v.look.shape()==1?SceneOutline.enters(ray,low,low.plus(p(1,1,1))):SceneOutline.stock().hit(v.look.shape(),v.x,v.y,v.z,ray);
                if(hit!=null&&hit.at()>0&&hit.at()<nearest){nearest=hit.at();color=lit(v.look.rgb(),hit.side()==0?.6:hit.side()==2?.8:way.y()<0?1:.5);}
            }
            var got=scene.look(ray);rays++;
            if(!Double.isFinite(nearest)){check(got.color()==0,"ray must miss");continue;}
            hits++;close(got.away(),nearest,1e-4,"brute depth");same(got.color(),color,"brute nearest face");
        }
        check(hits>500,"too few ray intersections "+hits);
        System.out.println(rays+" independent brute-force ray walks, "+hits+" outline hits incl partial blocks, 0 mismatches");
    }
    private static void cuts(Path folder)throws Exception{
        fixture(folder,List.of(state("stone")),(x,y,z)->0,2,-1,1);
        var area=new Area(-5,3,19,20);
        var all=SavedSceneRenderer.read(folder,OVERWORLD,View.BLOCKS,area,null);
        check(all.chunks()==6&&all.visible().orElseThrow().equals(new SavedSceneRenderer.Cuboid(-5,32,3,19,47,20)),"area cut");
        var part=SavedSceneRenderer.read(folder,OVERWORLD,View.HEIGHTS,area,new HeightRange(35,36));
        check(part.visible().orElseThrow().y1()==35&&part.visible().orElseThrow().y2()==36,"vertical cut");
        same(pixel(picture(part,flat(0,90),40,40),20,20),lit(SavedMapColors.height(36),1),"height color");
        check(SavedSceneRenderer.read(folder,OVERWORLD,View.BLOCKS,area,new HeightRange(48,90)).visible().isEmpty(),"no visible heights");
        var biomes=SavedSceneRenderer.read(folder,OVERWORLD,View.BIOMES,area,null);
        var image=picture(biomes,flat(180,90),100,72);
        same(pixel(image,12,36),0xff90b65a,"west biome");same(pixel(image,90,36),0xff2f7a35,"east biome");
    }
    private static void cli(Path world,Path root)throws Exception{
        var before=capture(world);Path png=root.resolve("scene.png");
        String[] args={"--render",world.toString(),"--look","20,35","--fov","50","--size","80,60","--out",png.toString()};
        check(ServerMain.run(args)==0,"3D CLI");
        byte[] first=Files.readAllBytes(png);var image=ImageIO.read(png.toFile());check(image.getWidth()==80&&image.getHeight()==60,"PNG dimensions");
        check(ServerMain.run(args)==0&&Arrays.equals(first,Files.readAllBytes(png)),"deterministic PNG bytes");
        for(String[] tail:new String[][]{{"--look","45,91"},{"--look","0,0","--fov","0"},{"--size","80,60"},{"--look","0,0","--size","16384,16384"},
                {"--look","0,0","--scale","2"},{"--look","0,0","--slice","0,0,9,9"},{"--look","0,0","--y","80,90"}}){
            var args2=new ArrayList<>(List.of("--render",world.toString(),"--out",png.toString()));args2.addAll(List.of(tail));
            check(ServerMain.run(args2.toArray(String[]::new))!=0&&Arrays.equals(first,Files.readAllBytes(png)),"invalid scene must not change output");
        }
        check(capture(world).equals(before)&&!Files.exists(world.resolve("session.lock")),"3D changed world");
        System.out.println("saved 3D perspective PNG exact repeated bytes, rejected camera/height/cap combinations, read-only Anvil");
    }
    public static void main(String[] args)throws Exception{
        cameras();shapeTable();Path root=Files.createTempDirectory("scene-fixtures");
        try{
            Path one=root.resolve("one/region");sides(one);
            transparency(root.resolve("tank/region"));walks(root.resolve("walks/region"));cuts(root.resolve("cut/region"));
            cli(root.resolve("one"),root);
        }finally{try(var files=Files.walk(root)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
    }
}
