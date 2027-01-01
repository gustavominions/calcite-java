package calcite.world;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** Native terrain_fast.fill_tile_y_outer's ordinary selected stock
 * material writer. Prewrite known rows, retire heightmap needs, and
 * queue only true unresolved nonpositive points for the same aquifer. */
final class StockTileWriter {
    private static final boolean ENABLED=Boolean.parseBoolean(System.getProperty("calcite.referenceNativeTileWriter","true"));
    static boolean enabled(){return ENABLED;}
    private static final int PART=192,MAX_HEIGHT=384;
    private static final Comparator<Integer> MARK_ORDER=Comparator.comparingInt(StockTileWriter::markKey);
    private static int markKey(int mark){return ((mark&15)<<8)|((mark>>8&15)<<4)|(15-(mark>>4&15));}

    /** Owned by a single material fill/cohort; fixed-stride per-column
     * ordered candidates are equivalent to the native stable scatter. */
    static final class Scratch {
        final int[] counts=new int[16],columns=new int[16],densityColumns=new int[16];
        short[] pending=new short[0];
        void prepare(int h){if(pending.length<16*h)pending=new short[16*h];}
    }
    private static void row(int[] states,int base,int id){
        states[base]=states[base+1]=states[base+2]=states[base+3]=id;
        states[base+16]=states[base+17]=states[base+18]=states[base+19]=id;
        states[base+32]=states[base+33]=states[base+34]=states[base+35]=id;
        states[base+48]=states[base+49]=states[base+50]=states[base+51]=id;
    }
    private static void heights(int[] heights,int[] columns,int need,int height){
        while(need!=0){int c=Integer.numberOfTrailingZeros(need);heights[columns[c]]=height;need&=need-1;}
    }

    /** Only an existing admitted early fill supplies these rows. The
     * destination is already air and the heightmaps start at levelMin.
     * Do not read a proved density word, or invoke an aquifer for an
     * already-proved row/positive point. Unknown density is unchanged. */
    static void fill(float[][] samples,int[] rows,int h,int bx,int low,int bz,int levelMin,int solid,int air,
                     int[] blocks,int[] floor,int[] surface,TerrainDensity owner,TerrainAquifer aquifer,List<List<Integer>> marks,Scratch s){
        fill(samples,rows,h,bx,low,bz,levelMin,solid,air,blocks,floor,surface,owner,aquifer,marks,s,null);
    }

    static void fill(float[][] samples,int[] rows,int h,int bx,int low,int bz,int levelMin,int solid,int air,
                     int[] blocks,int[] floor,int[] surface,TerrainDensity owner,TerrainAquifer aquifer,List<List<Integer>> marks,Scratch s,StockEarlyDensity compact){
        if(h<=0||h>MAX_HEIGHT||(h&7)!=0||rows.length!=16*h||floor.length!=256||surface.length!=256
                ||aquifer==null||!aquifer.ownsEarlyCut(owner,bx,low,bz,h)||low<levelMin
                ||((long)low+h-levelMin)*256>blocks.length||(blocks.length&4095)!=0||marks.size()!=blocks.length/4096)
            throw new IllegalArgumentException("outside ordinary stock tile writer");
        int parts=(h+PART-1)/PART;
        if(compact==null){
            if(samples.length<parts)throw new IllegalArgumentException("missing stock density parts");
            for(int p=0;p<parts;p++)if(samples[p]==null||samples[p].length<256*Math.min(PART,h-p*PART))
                throw new IllegalArgumentException("invalid stock density part");
        }else if(!compact.readyFor(h))throw new IllegalArgumentException("unprepared compact density cut");
        s.prepare(h);
        boolean finalQuery=false;
        for(int tz=0;tz<4;tz++)for(int tx=0;tx<4;tx++){
            int tileId=tz*4+tx,tile=tileId*h,x0=tx*4,z0=tz*4;
            float[] tileData=compact==null?null:compact.tile(tileId);
            int highest=h-1;
            while(highest>=0&&rows[tile+highest]==(TerrainAquifer.EARLY_FLUID_ROW|air))highest--;
            Arrays.fill(s.counts,0);
            for(int c=0;c<16;c++){
                int x=x0+(c&3),z=z0+(c>>2);
                s.columns[c]=(z<<4)|x;
                // Dense density order is X/Z/Y; compact cell order is local Z/X/Y.
                // Physical block order stays Y/Z/X.
                s.densityColumns[c]=compact==null?x*16+z:c;
            }
            // In descending Y, a first nonair/solid sets the final
            // prewritten height of that kind. Unresolved aquifer
            // points can still raise it in the second phase.
            int needFloor=0xffff,needSurface=0xffff;
            for(int ry=highest;ry>=0;ry--){
                int y=low+ry,kind=rows[tile+ry],base=(y-levelMin)<<8;
                if(TerrainAquifer.earlyRow(kind)){
                    int id=kind==TerrainAquifer.SOLID_ROW?solid:kind&~TerrainAquifer.EARLY_FLUID_ROW;
                    if(id!=air){
                        row(blocks,base+s.columns[0],id);
                        if(needSurface!=0){heights(surface,s.columns,needSurface,y+1);needSurface=0;}
                        if(id==solid&&needFloor!=0){heights(floor,s.columns,needFloor,y+1);needFloor=0;}
                    }
                    continue;
                }
                // Native filled_uniform rows retain the sign read;
                // unknown positive points still select the stock solid.
                int part=ry/PART,local=ry-part*PART,n=compact==null?Math.min(PART,h-part*PART):8;
                int sampleOffset=compact==null?local:compact.cellOffset(tileId,ry)+(ry&7);
                float[] density=compact==null?samples[part]:tileData;
                // Native second phase: after the last heightmap need
                // dies, underground rows have no heightmap checks.
                if((needFloor|needSurface)==0){
                    for(int c=0;c<16;c++){
                        float d=density[s.densityColumns[c]*n+sampleOffset];
                        int id=d>0f?solid:kind;
                        if(id==TerrainAquifer.UNKNOWN_ROW)s.pending[c*h+s.counts[c]++]=(short)ry;
                        else if(id!=air)blocks[base+s.columns[c]]=id;
                    }
                    continue;
                }
                for(int c=0;c<16;c++){
                    float d=density[s.densityColumns[c]*n+sampleOffset];
                    int id=d>0f?solid:kind;
                    if(id==TerrainAquifer.UNKNOWN_ROW){
                        s.pending[c*h+s.counts[c]++]=(short)ry;
                    }else if(id!=air){
                        int column=s.columns[c],bit=1<<c;
                        blocks[base+column]=id;
                        if((needSurface&bit)!=0){surface[column]=y+1;needSurface&=~bit;}
                        if(id==solid&&(needFloor&bit)!=0){floor[column]=y+1;needFloor&=~bit;}
                    }
                }
            }
            // Native stable scatter/ordered aquifer: Z then X within
            // the tile, each column's deferred Y offsets descending.
            for(int c=0;c<16;c++){
                int column=s.columns[c],x=x0+(c&3),z=z0+(c>>2);
                for(int k=0;k<s.counts[c];k++){
                    int ry=s.pending[c*h+k]&0xffff,y=low+ry;
                    int part=ry/PART,local=ry-part*PART,n=compact==null?Math.min(PART,h-part*PART):8;
                    int sampleOffset=compact==null?local:compact.cellOffset(tileId,ry)+(ry&7);
                    float[] density=compact==null?samples[part]:tileData;
                    float d=density[s.densityColumns[c]*n+sampleOffset];
                    int id=aquifer.substance(bx+x,y,bz+z,d);
                    if(id!=air){
                        blocks[((y-levelMin)<<8)+column]=id;
                        if(y+1>surface[column])surface[column]=y+1;
                        if(id==solid&&y+1>floor[column])floor[column]=y+1;
                    }
                    if(aquifer.marksFluid())marks.get((y-levelMin)>>4).add(x|((y&15)<<4)|(z<<8));
                    if(x==15&&z==15&&ry==0)finalQuery=true;
                }
            }
        }
        if(!finalQuery)aquifer.clearMark();
        // Native sorts packed mark keys to X outer, then Z, then Y
        // descending. Per-section sort is the same restricted order.
        for(var section:marks)if(section.size()>1)section.sort(MARK_ORDER);
    }
    private StockTileWriter(){}
}
