package calcite.world;

import java.util.ArrayList;
import java.util.List;

/** Native poi.scan, for the existing decoded stock section owner. Only
 * actual occupied slots produce records in SectionPos.blocksInside order
 * (X fastest, then Y, then Z). A global empty section can still be may. */
final class StockPoiScan {
    record Scanned(boolean may,List<PoiChunkData.Record> points){}
    private static final Scanned NONE=new Scanned(false,List.of()),GLOBAL_EMPTY=new Scanned(true,List.of());
    private StockPoiScan(){}
    static Scanned scan(RuntimePalette palette,ChunkPos pos,int sectionY){
        if(palette==null)return NONE;
        var points=new ArrayList<PoiChunkData.Record>();
        int baseX=pos.x()<<4,baseY=sectionY<<4,baseZ=pos.z()<<4;
        palette.forEachStockPoi((index,type)->points.add(StockPoiStates.record(
                baseX+(index&15),baseY+(index>>8),baseZ+((index>>4)&15),type)));
        if(points.isEmpty())return palette.bits()>8?GLOBAL_EMPTY:NONE;
        return new Scanned(true,List.copyOf(points));
    }
}
