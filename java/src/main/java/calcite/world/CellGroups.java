package calcite.world;

import java.io.IOException;
import java.util.Objects;
import java.util.zip.GZIPInputStream;

/** Stock cell hints; four horizontal rows per group. */
final class CellGroups {
    private static final int CONDUCTS=1,MAY_TICK=2,NEVER_CONDUCTS=4;
    private static final byte[] FLAGS=load();
    long conduct,clear,ticking;

    private CellGroups(long conduct,long clear,long ticking){
        this.conduct=conduct;this.clear=clear;this.ticking=ticking;
    }

    private static byte[] load(){
        var properties=ChunkProperties.vanilla26_4_1();
        int count=properties.stateCount();
        try(var raw=CellGroups.class.getResourceAsStream("resident-conductors-26.4.1.bin.gz");
                var in=new GZIPInputStream(Objects.requireNonNull(raw))){
            var conductors=in.readNBytes((count+7)/8+1);
            if(conductors.length!=(count+7)/8)throw new IOException("invalid stock conductor data");
            var flags=new byte[count];
            for(int state=0;state<count;state++){
                int row=BlockEntityStates.hasBlockEntity(state)?0:
                        (conductors[state>>>3]&(1<<(state&7)))!=0?CONDUCTS:NEVER_CONDUCTS;
                if(properties.ticking(state)||properties.tickingFluid(state))row|=MAY_TICK;
                flags[state]=(byte)row;
            }
            return flags;
        }catch(IOException failure){throw new IllegalStateException("cannot read stock cell hints",failure);}
    }

    private static int flags(int state){return state<FLAGS.length?FLAGS[state]:MAY_TICK;}
    static long group(int y,int z){return 1L<<(((y&15)<<2)|(z>>2));}

    static CellGroups read(RuntimePalette blocks,boolean onlyAir){
        if(onlyAir)return new CellGroups(0,~0L,0);
        if(blocks.bits()==0){
            int flags=flags(blocks.get(0));
            return new CellGroups((flags&CONDUCTS)!=0?~0L:0,(flags&NEVER_CONDUCTS)!=0?~0L:0,(flags&MAY_TICK)!=0?~0L:0);
        }
        long conduct=0,clear=0,ticking=0;
        for(int g=0;g<64;g++){
            int all=CONDUCTS|NEVER_CONDUCTS,any=0;
            for(int i=g<<6;i<((g+1)<<6);i++){
                int flags=flags(blocks.get(i));
                all&=flags;any|=flags;
            }
            long bit=1L<<g;
            if((all&CONDUCTS)!=0)conduct|=bit;
            if((all&NEVER_CONDUCTS)!=0)clear|=bit;
            if((any&MAY_TICK)!=0)ticking|=bit;
        }
        return new CellGroups(conduct,clear,ticking);
    }

    void put(int y,int z,int state){
        int flags=flags(state);
        long bit=group(y,z);
        if((flags&CONDUCTS)==0)conduct&=~bit;
        if((flags&NEVER_CONDUCTS)==0)clear&=~bit;
        if((flags&MAY_TICK)!=0)ticking|=bit;
    }
}
