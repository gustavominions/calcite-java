package calcite.runtime;

import calcite.world.WorldChunk;
import java.util.Optional;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import calcite.wire.NbtCodec.Tag;

/** One staged native MapData.update turn over existing bounded stock FULL terrain.
 * No realm/chunk acquisition, terrain mutation or partial publication. */
final class StockDryMapRaster {
    @FunctionalInterface interface Read {
        Optional<WorldChunk.DryMapPixel> pixel(String dimension,int x,int z,int scale);
        default BannerMatch banner(String dimension,Banner banner){return BannerMatch.UNKNOWN;}
        /** Existing owner-local banner capability, never inferred from
         * a pixel-only reader. Required for an unlocked toggle partner. */
        default boolean bannerChecks(){return false;}
    }
    record Banner(String key,int x,int y,int z,int color,Tag name){}
    enum BannerMatch { SAME, GONE, UNKNOWN }
    record Cut(byte[] colors,int minX,int minY,int maxX,int maxY,List<String> removed){
        boolean changed(){return minX<=maxX;}
        boolean dirty(){return changed()||!removed.isEmpty();}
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
        var banners=map.rasterBanners();var removed=new LinkedHashSet<String>();
        var original=map.contents().bannerIndex();
        // A tree removal can move its root to the front or untreeify
        // before the *next* sampled column. Preserve its live receipt,
        // including that history, rather than filter a static chain.
        StockBannerIndex working=original!=null&&!original.listOnly()?original:null;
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
                // check_banners is reached even outside the drawable
                // radius/dither mask and for predecessor row -1. Only
                // existing saved row coordinates in this sampled pixel
                // can reach the actual held-column capability.
                if(working==null){
                    for(var banner:banners){
                        if(banner.x()<ax||banner.x()>=ax+size||banner.z()<az||banner.z()>=az+size||
                                removed.contains(banner.key()))continue;
                        var match=read.banner(map.dimension(),banner);
                        if(match==BannerMatch.UNKNOWN)return null;
                        if(match==BannerMatch.GONE)removed.add(banner.key());
                    }
                }else{
                    // The original sorted coordinates identify native
                    // dx/dz order. For each matching physical column
                    // iterate its *current* native table, collect all
                    // gone keys, then apply them in that order.
                    int lastX=0,lastZ=0;boolean seen=false;
                    for(var coordinate:banners){
                        int x=coordinate.x(),z=coordinate.z();
                        if(x<ax||x>=ax+size||z<az||z>=az+size||seen&&x==lastX&&z==lastZ)continue;
                        seen=true;lastX=x;lastZ=z;
                        var gone=new ArrayList<String>();
                        for(var row:working.rows()){
                            var banner=StockMapScaling.MapData.rasterBanner(row);
                            if(banner.x()!=x||banner.z()!=z)continue;
                            var match=read.banner(map.dimension(),banner);
                            if(match==BannerMatch.UNKNOWN)return null;
                            if(match==BannerMatch.GONE)gone.add(banner.key());
                        }
                        if(!gone.isEmpty()){
                            working=working.removeOrdered(gone);if(working==null)return null;
                            removed.addAll(gone);
                        }
                    }
                }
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
        return new Cut(next,minX,minY,maxX,maxY,List.copyOf(removed));
    }
}
