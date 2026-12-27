package calcite.runtime;

import calcite.world.WorldChunk;
import java.util.Optional;

/** One staged native MapData.update turn over existing dry or ceiling FULL terrain.
 * No realm/chunk acquisition, banner mutation or partial publication. */
final class StockDryMapRaster {
    @FunctionalInterface interface Read {
        Optional<WorldChunk.DryMapPixel> pixel(String dimension,int x,int z,int scale);
    }
    record Cut(byte[] colors,int minX,int minY,int maxX,int maxY){
        boolean changed(){return minX<=maxX;}
    }
    private StockDryMapRaster(){}
    static Cut draw(StockMapScaling.MapData map,byte[] before,StockLockedMapDelivery.Pose p,int step,Read read){
        if(!map.dryRasterSource()||!map.dimension().equals(p.dimension())||read==null||before.length!=16384)return null;
        int scale=map.scale(),size=1<<scale,radius=128/size;
        if(map.dimension().equals("minecraft:the_nether"))radius/=2; // proved stock ceiling realm
        long px=(int)Math.floor(p.x()-map.centerX())/size+64L,py=(int)Math.floor(p.z()-map.centerZ())/size+64L;
        // Only exact, nonoverflowing native i32 scan coordinates.
        if(px-radius<Integer.MIN_VALUE||px+radius>Integer.MAX_VALUE||
                py-radius-1<Integer.MIN_VALUE||py+radius>Integer.MAX_VALUE)return null;
        int first=(int)Math.max(0,px-radius+1),last=(int)Math.min(128,px+radius);
        int top=(int)Math.max(-1,py-radius-1),bottom=(int)Math.min(128,py+radius);
        byte[] next=before;
        int minX=128,minY=128,maxX=-1,maxY=-1;
        boolean consecutive=false;
        for(int imgX=first;imgX<last;imgX++){
            if((imgX&15)!=(step&15)&&!consecutive)continue;
            consecutive=false;double previous=0.0;
            long ax=((long)(map.centerX()/size)+imgX-64)*size;
            if(ax<Integer.MIN_VALUE||ax+size-1>Integer.MAX_VALUE)return null;
            for(int imgY=top;imgY<bottom;imgY++){
                long az=((long)(map.centerZ()/size)+imgY-64)*size;
                if(az<Integer.MIN_VALUE||az+size-1>Integer.MAX_VALUE)return null;
                // Native samples the full candidate column (including
                // preceding row -1), before its radius/dither write.
                var cell=read.pixel(map.dimension(),(int)ax,(int)az,scale).orElse(null);
                if(cell==null||cell.size()!=size)return null;
                byte value=cell.shaded(previous,imgX,imgY);
                previous=cell.height();
                int dx=(int)(imgX-px),dy=(int)(imgY-py),distance=dx*dx+dy*dy;
                boolean dither=distance>(radius-2)*(radius-2);
                if(imgY>=0&&distance<radius*radius&&(!dither||((imgX+imgY)&1)!=0)){
                    int index=imgX+imgY*128;
                    if(next[index]!=value){
                        if(next==before)next=before.clone();
                        next[index]=value;consecutive=true;
                        minX=Math.min(minX,imgX);maxX=Math.max(maxX,imgX);
                        minY=Math.min(minY,imgY);maxY=Math.max(maxY,imgY);
                    }
                }
            }
        }
        return new Cut(next,minX,minY,maxX,maxY);
    }
}
