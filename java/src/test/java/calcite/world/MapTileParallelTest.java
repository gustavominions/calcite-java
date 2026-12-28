package calcite.world;

import calcite.world.SavedMapRenderer.*;
import java.nio.file.*;
import java.util.*;
import java.security.MessageDigest;
import java.io.ByteArrayOutputStream;
import javax.imageio.ImageIO;
import static calcite.world.SavedMapRendererTest.*;

/** Parallel native tile receipts through actual saved-region PNG owner.
 * Witness mode also runs unchanged against the prior public renderer. */
public final class MapTileParallelTest {
    private static void check(boolean okay,String why){if(!okay)throw new AssertionError(why);}
    private static byte[] png(Drawn d)throws Exception{
        var out=new ByteArrayOutputStream();ImageIO.write(d.image(),"png",out);return out.toByteArray();
    }
    private static void same(Drawn a,Drawn b)throws Exception{
        check(a.area().equals(b.area())&&a.chunks()==b.chunks()&&a.unreadable()==b.unreadable()&&a.newer()==b.newer(),"map receipt");
        int w=a.image().getWidth(),h=a.image().getHeight();
        check(Arrays.equals(a.image().getRGB(0,0,w,h,null,0,w),b.image().getRGB(0,0,w,h,null,0,w)),"map pixels");
        check(Arrays.equals(png(a),png(b)),"PNG bytes");
    }
    private static void fixture(Path folder)throws Exception{
        int version=ChunkNbtDocument.DATA_VERSION_26_4_1;
        for(int z:new int[]{-1,0,1,30,31,32,33,34})for(int x=-3;x<=3;x++){
            var pos=new ChunkPos(x,z);
            if(x==2&&z==31||x==-2&&z==0)continue;
            if(x==3&&z==32)save(folder,malformed(pos));
            else if(x==3&&z==30)save(folder,doc(pos,List.of(layer(4,all("stone"),all("plains"))),"minecraft:full",version+1));
            else if(x==3&&z==31)save(folder,historical(pos,true));
            else if(x==2&&z==32)save(folder,doc(pos,List.of(layer(3,all("water"),all("plains")),layer(4,all("water"),all("plains"))),"minecraft:full",version));
            else if(x==3&&z==33)save(folder,doc(pos,List.of(layer(4,all("stone"),all("plains"))),"minecraft:features",version));
            else save(folder,hills(pos));
        }
    }
    private static int pixels;
    private static String run(Path temp,boolean witness)throws Exception{
        var folder=temp.resolve("region");fixture(folder);var before=capture(temp);
        var digest=MessageDigest.getInstance("SHA-256");
        var areas=List.of(new Area(-43,-15,54,555),new Area(-48,512,63,543),new Area(-48,479,63,545));
        var filters=Arrays.asList(null,RenderBlockFilter.parse(null,"grass_block",null));
        for(var area:areas)for(var view:View.values())for(int scale:new int[]{1,3,7,16,17,31})for(var filter:filters){
            var publicDraw=SavedMapRenderer.draw(folder,"minecraft:overworld",view,area,scale,filter);
            if(!witness){
                var serial=SavedMapRenderer.draw(folder,"minecraft:overworld",view,area,scale,filter,1);
                var parallel=SavedMapRenderer.draw(folder,"minecraft:overworld",view,area,scale,filter,4);
                same(serial,parallel);same(serial,publicDraw);
            }
            digest.update(java.nio.ByteBuffer.allocate(12).putInt(publicDraw.chunks()).putInt(publicDraw.unreadable()).putInt(publicDraw.newer()).array());
            digest.update(png(publicDraw));pixels+=publicDraw.image().getWidth()*publicDraw.image().getHeight();
        }
        // Native north-only tile from the prior MCA shades the first drawn row
        // without being counted. One malformed/newer/missing nor other realm
        // may contribute a stale boundary height.
        var north=SavedMapRenderer.draw(folder,View.BLOCKS,new Area(0,512,31,512),1);
        check(north.chunks()==2&&north.unreadable()==0&&north.newer()==0,"north-only tile counted");
        for(int x=0;x<32;x++)
            check(pixel(north.image(),x,0)==rgb(SavedMapColors.slope(0x74A83C,land(x,512)-land(x,511))),"native north MCA slope "+x);
        check(capture(temp).equals(before),"renderer modified source MCA");
        return HexFormat.of().formatHex(digest.digest());
    }
    public static void main(String[] args)throws Exception{
        var temp=Files.createTempDirectory("native-map-tiles");
        try{System.out.println("map-tile witness "+run(temp,args.length>0)+" pixels="+pixels);}
        finally{try(var files=Files.walk(temp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
