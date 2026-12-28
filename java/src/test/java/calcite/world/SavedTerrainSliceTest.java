package calcite.world;

import calcite.ServerMain;
import calcite.world.SavedMapRenderer.*;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import static calcite.world.SavedMapRendererTest.*;

/** Native CAL-2497 render_maps line/slice examples on real detached Anvil files. */
public final class SavedTerrainSliceTest {
    private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    private static void bad(Runnable r,String why){try{r.run();throw new AssertionError(why);}catch(IllegalArgumentException expected){}}
    private static int pixels;
    static void lineCases(){
        var lines=List.of(new Line(3,4,3,4),new Line(-5,7,20,7),new Line(2,9,2,-9),new Line(0,0,30,40),
                new Line(100,-100,-100,100),new Line(-7,3,90,-1),new Line(-30000000,-30000000,30000000,30000000));
        int[] lengths={1,26,19,51,284,98,84852815};
        for(int j=0;j<lines.size();j++){
            var line=lines.get(j);long len=line.blocks(),steps=Math.max(1,len-1);
            check(len==lengths[j],"native line length");
            check(line.at(0).equals(new Column(line.x1(),line.z1()))&&line.at(len-1).equals(new Column(line.x2(),line.z2())),"endpoints");
            var previous=line.at(0);
            for(long i=1;i<Math.min(5000,len);i++){
                var point=line.at(i);
                long away=Math.max(Math.abs(2L*(point.x()-line.x1())*steps-2*i*(line.x2()-line.x1())),
                        Math.abs(2L*(point.z()-line.z1())*steps-2*i*(line.z2()-line.z1())));
                check(away<=steps&&Math.abs(point.x()-previous.x())<=1&&Math.abs(point.z()-previous.z())<=1,"nearest adjacent line column");
                previous=point;
            }
        }
        var reversed=new Line(3,8,0,12);
        check(reversed.blocks()==6&&reversed.at(1).equals(new Column(2,9)),"reversed signed nearest");
        bad(()->new Line(30000001,0,0,0),"out of border endpoint");
        bad(()->new HeightRange(3,2),"unordered heights");
        check(new Cut(new Line(-9000000,0,9000000,0),new HeightRange(0,99)).leastScale()==6,"native oversized scale");
    }
    private static int pale(int a){int out=0;for(int i=0;i<24;i+=8){int channel=(a>>i)&255;out|=(channel+(255-channel)*60/100)<<i;}return out;}
    static void nativeSlices(Path folder)throws Exception{
        for(int z=-2;z<2;z++)for(int x=-2;x<2;x++)save(folder,hills(new ChunkPos(x,z)));
        var vertical=new HeightRange(61,84);
        var lines=List.of(new Line(-32,5,31,5),new Line(-3,31,-3,-32),new Line(31,-32,-32,20),new Line(7,-9,7,-9));
        for(var line:lines)for(int scale:new int[]{1,2,5,16}){
            var blocks=SavedMapRenderer.drawSlice(folder,View.BLOCKS,line,vertical,scale);
            var biomes=SavedMapRenderer.drawSlice(folder,View.BIOMES,line,vertical,scale);
            int width=(int)((line.blocks()-1)/scale+1),rows=23/scale+1;
            check(blocks.image().getWidth()==width&&blocks.image().getHeight()==rows&&biomes.image().getWidth()==width&&biomes.image().getHeight()==rows,"native slice dimensions");
            check(blocks.chunks()>0&&blocks.unreadable()==0&&blocks.newer()==0&&biomes.chunks()==blocks.chunks(),"native slice counts");
            var touched=new HashSet<ChunkPos>();
            for(int px=0;px<width;px++){
                long step=(long)px*scale;
                double f=(double)step/Math.max(1,line.blocks()-1);
                int x=(int)Math.round(line.x1()+(line.x2()-line.x1())*f),z=(int)Math.round(line.z1()+(line.z2()-line.z1())*f);
                var col=line.at(step);check(col.x()==x&&col.z()==z,"independent rounded coordinate");
                touched.add(new ChunkPos(x>>4,z>>4));
                for(int up=0;up<rows;up++){
                    int y=61+up*scale,top=land(x,z),biome=(x&15)<8?0x90B65A:0x2F7A35;
                    int expectedBlock=y<64||y>top?0:rgb(y==top?0x74A83C:0x93694A);
                    int expectedBiome=y<64||y>79?0:rgb(y>top?pale(biome):biome);
                    check(pixel(blocks.image(),px,rows-1-up)==expectedBlock,"block at "+x+","+y+","+z);
                    check(pixel(biomes.image(),px,rows-1-up)==expectedBiome,"biome at "+x+","+y+","+z);
                    pixels+=2;
                }
            }
            check(blocks.chunks()==touched.size(),"only the chunks along the sampled line");
        }
        var full=SavedMapRenderer.drawSlice(folder,View.BLOCKS,new Line(-32,-32,31,31),null,1);
        check(full.cut().heights().equals(new HeightRange(64,79))&&full.image().getWidth()==90&&full.image().getHeight()==16&&full.chunks()==4,"native auto heights and diagonal shape");
    }
    static void mixed(Path folder)throws Exception{
        int v=ChunkNbtDocument.DATA_VERSION_26_4_1;
        var plains=all("plains");
        save(folder,doc(new ChunkPos(2,0),List.of(layer(3,all("sand"),plains),layer(4,all("water"),plains)),"minecraft:full",v));
        // 3 absent; 4 unfinished; 5 newer; 6 malformed; 7 wrong position; 8 old.
        save(folder,doc(new ChunkPos(4,0),List.of(layer(4,all("stone"),plains)),"minecraft:features",v));
        save(folder,doc(new ChunkPos(5,0),List.of(layer(4,all("stone"),plains)),"minecraft:full",v+1));
        save(folder,malformed(new ChunkPos(6,0)));
        save(folder,historical(new ChunkPos(8,0),true));
        try(var region=AnvilRegionFile.open(folder,0,0,true)){
            region.write(new ChunkPos(7,0),hills(new ChunkPos(8,0)).bytes(),AnvilCompression.DEFLATE,0);
        }
        var line=new Line(143,8,32,8);var range=new HeightRange(48,84);
        var blocks=SavedMapRenderer.drawSlice(folder,View.BLOCKS,line,range,1);
        var biomes=SavedMapRenderer.drawSlice(folder,View.BIOMES,line,range,1);
        check(blocks.chunks()==2&&blocks.unreadable()==2&&blocks.newer()==1,"mixed exact chunk statuses "+blocks);
        check(biomes.chunks()==2&&biomes.unreadable()==2&&biomes.newer()==1,"mixed biome statuses");
        for(int x=48;x<128;x++)for(int y=48;y<=84;y++){
            check(pixel(blocks.image(),143-x,84-y)==0&&pixel(biomes.image(),143-x,84-y)==0,"absent or refused chunks clear");
            pixels+=2;
        }
        for(int x=32;x<48;x++)for(int y=48;y<=84;y++){
            check(pixel(blocks.image(),143-x,84-y)==(y<64?rgb(0xE3D79B):y<80?rgb(0x3D6FD6):0),"unshaded sand/water");
            check(pixel(biomes.image(),143-x,84-y)==(y<80?rgb(0x90B65A):0),"water biome");
            pixels+=2;
        }
        var outside=SavedMapRenderer.drawSlice(folder,View.BLOCKS,new Line(-32,0,31,0),new HeightRange(80,90),1);
        check(outside.chunks()==0&&outside.firstSavedHeights().orElseThrow().equals(new HeightRange(64,79)),"outside heights");
        var first=SavedMapRenderer.drawSlice(folder,View.BLOCKS,new Line(56,8,32,8),null,1);
        check(first.cut().heights().equals(new HeightRange(48,79))&&first.chunks()==1,"automatic height skips missing sample");
    }
    private static void sameWorkers(Path folder,Line line,HeightRange range,int scale,View view,RenderBlockFilter filter)throws Exception{
        var serial=SavedMapRenderer.drawSlice(folder,"minecraft:overworld",view,line,range,scale,filter,1);
        var parallel=SavedMapRenderer.drawSlice(folder,"minecraft:overworld",view,line,range,scale,filter,4);
        check(serial.cut().equals(parallel.cut())&&serial.chunks()==parallel.chunks()&&serial.newer()==parallel.newer()
                &&serial.unreadable()==parallel.unreadable()&&serial.firstSavedHeights().equals(parallel.firstSavedHeights()),"parallel strip owner counters and first height");
        int w=serial.image().getWidth(),h=serial.image().getHeight();
        check(Arrays.equals(serial.image().getRGB(0,0,w,h,null,0,w),parallel.image().getRGB(0,0,w,h,null,0,w)),"parallel raw pixels");
        var a=new java.io.ByteArrayOutputStream();var b=new java.io.ByteArrayOutputStream();
        ImageIO.write(serial.image(),"png",a);ImageIO.write(parallel.image(),"png",b);
        check(Arrays.equals(a.toByteArray(),b.toByteArray()),"parallel encoded PNG");
        pixels+=w*h;
    }
    private static void parallelRegions(Path folder)throws Exception{
        // A line traverses three MCA files, with variable saved height,
        // missing and malformed runs, newer data and a historical chunk.
        int version=ChunkNbtDocument.DATA_VERSION_26_4_1;
        for(int x=-8;x<=34;x++){
            var pos=new ChunkPos(x,0);
            if(x==3||x==17||x==32)continue;
            if(x==4)save(folder,malformed(pos));
            else if(x==6)save(folder,doc(pos,List.of(layer(4,all("stone"),all("plains"))),"minecraft:full",version+1));
            else if(x==8)save(folder,historical(pos,true));
            else if(x==34)save(folder,doc(pos,List.of(layer(3,all("sand"),all("plains")),layer(4,all("water"),all("plains"))),"minecraft:full",version));
            else save(folder,hills(pos));
        }
        for(var line:List.of(new Line(-128,5,559,5),new Line(559,5,-128,5))){
            for(var view:List.of(View.BLOCKS,View.BIOMES)){
                sameWorkers(folder,line,null,1,view,null);
                sameWorkers(folder,line,new HeightRange(41,87),3,view,null);
                sameWorkers(folder,line,new HeightRange(61,90),1,view,RenderBlockFilter.parse("grass_block,sand,water",null,null));
            }
        }
    }
    public static void main(String[] args)throws Exception{
        lineCases();Path root=Files.createTempDirectory("terrain-slices");Path world=root.resolve("world"),folder=world.resolve("region");
        try{
            nativeSlices(folder);mixed(folder);
            var other=root.resolve("parallel");parallelRegions(other);
            var before=capture(world);
            Path png=root.resolve("slice.png");
            check(ServerMain.run(new String[]{"--render",world.toString(),"--slice","-32,-32,31,31","--out",png.toString()})==0,"native slice CLI");
            var whole=ImageIO.read(png.toFile());
            check(whole.getWidth()==90&&whole.getHeight()==16,"native saved png dimension");
            check(ServerMain.run(new String[]{"--render",world.toString(),"--slice","31,0,-32,0","--y","90,60","--scale","4","--view","biomes","--out",png.toString()})==0,"native reversed slice CLI");
            var part=ImageIO.read(png.toFile());
            var expected=SavedMapRenderer.drawSlice(folder,View.BIOMES,new Line(31,0,-32,0),new HeightRange(60,90),4).image();
            check(part.getWidth()==16&&part.getHeight()==8&&Arrays.equals(part.getRGB(0,0,16,8,null,0,16),expected.getRGB(0,0,16,8,null,0,16)),"PNG exact pixels");
            byte[] previous=Files.readAllBytes(png);
            String[] base={"--render",world.toString(),"--out",png.toString()};
            for(String[] tail:new String[][]{{"--slice","1,2,3"},{"--y","low"},{"--y","-64,319"},{"--slice","0,0,9,9","--area","0,0,9,9"},{"--slice","0,0,9,9","--view","heights"},
                    {"--slice","-32,0,31,0","--y","80,90"},{"--slice","-9000000,0,9000000,0","--y","0,99"},{"--slice","64,8,95,8"}}){
                var command=new ArrayList<>(List.of(base));command.addAll(List.of(tail));
                check(ServerMain.run(command.toArray(String[]::new))!=0&&Arrays.equals(previous,Files.readAllBytes(png)),"refused CLI wrote result "+Arrays.toString(tail));
            }
            check(capture(world).equals(before)&&!Files.exists(world.resolve("session.lock")),"slice modified world");
            System.out.println("CAL-2497: 7 line lengths/endpoints, 32 native slice scenarios, "+pixels+" independently checked pixels, mixed Anvil statuses, exact PNG and CLI refusal/read-only source");
        }finally{try(var files=Files.walk(root)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.delete(file);}}
    }
}
