package calcite.world;

import java.util.ArrayList;

/** Native light_sources, section-major and ascending cell index (Y/Z/X).
 * Read only the current held palette; the light engine still owns the
 * admission, state re-read and queue/publication order. */
final class StockBlockLightSources {
    private StockBlockLightSources() {}

    static ArrayList<BlockPos> collect(ChunkPos pos, WorldChunk chunk, LightStates states) {
        var found=new ArrayList<BlockPos>();
        int baseX=pos.x()<<4,baseZ=pos.z()<<4;
        for(int section=0;section<chunk.sectionCount();section++){
            var palette=chunk.skySourcePalette(section);
            if(palette==null)continue;
            int bottom=chunk.minY()+16*section;
            palette.forEachGlowingBlock(states,i->found.add(
                    new BlockPos(baseX+(i&15),bottom+(i>>8),baseZ+((i>>4)&15))));
        }
        return found;
    }

    /** Original traversal for non-stock properties/light tables; also the
     * complete scalar reference for the controlled source-scan comparison. */
    static ArrayList<BlockPos> scalar(ChunkPos pos, WorldChunk chunk, LightStates states) {
        var found=new ArrayList<BlockPos>();
        for(int section=0;section<chunk.sectionCount();section++){
            if(chunk.counts(section).nonEmpty()==0)continue;
            int base=chunk.minY()+section*16;
            for(int y=base;y<base+16;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                if(states.emission(chunk.block(x,y,z))>0)
                    found.add(new BlockPos((pos.x()<<4)+x,y,(pos.z()<<4)+z));
            }
        }
        return found;
    }
}
