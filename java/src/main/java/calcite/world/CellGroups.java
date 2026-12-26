package calcite.world;

import java.io.IOException;
import java.util.Objects;
import java.util.Arrays;
import java.util.zip.GZIPInputStream;

/** Stock cell hints; four horizontal rows per group. */
final class CellGroups {
    private static final int CONDUCTS=1,MAY_TICK=2,NEVER_CONDUCTS=4;
    private static final byte[] FLAGS=load();
    private static final long[] NO_WORDS=new long[0];
    long conduct,clear,ticking,told;
    // Native mixed marks the packed word ranks for this original section.
    // These words are immutable; only told loses certainty when cells change.
    final long mixed;
    private final long[] words;

    private CellGroups(long conduct,long clear,long ticking,long mixed,long[] words){
        this.conduct=conduct;this.clear=clear;this.ticking=ticking;
        this.mixed=mixed;this.told=mixed;this.words=words;
    }
    // Immutable original bits can be retained by a detached owner snapshot.
    long[] words(){return words;}
    static int known(long conduct,long clear,long mixed,long told,long[] words,int x,int y,int z){
        long bit=group(y,z);
        if((conduct&bit)!=0)return 1;
        if((clear&bit)!=0)return 0;
        if((told&bit)==0)return -1;
        return wordConducts(mixed,words,bit,x,z)?1:0;
    }
    int known(int x,int y,int z){return known(conduct,clear,mixed,told,words,x,y,z);}
    private static boolean wordConducts(long mixed,long[] words,long group,int x,int z){
        int rank=Long.bitCount(mixed&(group-1));
        return (words[rank]&(1L<<(((z&3)<<4)|(x&15))))!=0;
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
        if(onlyAir)return new CellGroups(0,~0L,0,0,NO_WORDS);
        if(blocks.bits()==0){
            int flags=flags(blocks.get(0));
            return new CellGroups((flags&CONDUCTS)!=0?~0L:0,(flags&NEVER_CONDUCTS)!=0?~0L:0,(flags&MAY_TICK)!=0?~0L:0,0,NO_WORDS);
        }
        long conduct=0,clear=0,ticking=0,mixed=0;
        long[] words=null;int count=0;
        for(int g=0;g<64;g++){
            int all=CONDUCTS|NEVER_CONDUCTS,any=0;
            boolean told=true;long word=0;
            for(int i=0;i<64;i++){
                int flags=flags(blocks.get((g<<6)+i));
                all&=flags;any|=flags;
                told&=(flags&(CONDUCTS|NEVER_CONDUCTS))!=0;
                if((flags&CONDUCTS)!=0)word|=1L<<i;
            }
            long bit=1L<<g;
            if(told&&(all&(CONDUCTS|NEVER_CONDUCTS))==0){
                mixed|=bit;
                if(words==null)words=new long[64];
                words[count++]=word;
            }
            if((all&CONDUCTS)!=0)conduct|=bit;
            if((all&NEVER_CONDUCTS)!=0)clear|=bit;
            if((any&MAY_TICK)!=0)ticking|=bit;
        }
        return new CellGroups(conduct,clear,ticking,mixed,words==null?NO_WORDS:count==64?words:Arrays.copyOf(words,count));
    }

    void put(int x,int y,int z,int state){
        int flags=flags(state);
        long bit=group(y,z);
        if((flags&CONDUCTS)==0)conduct&=~bit;
        if((flags&NEVER_CONDUCTS)==0)clear&=~bit;
        if((flags&MAY_TICK)!=0)ticking|=bit;
        if((told&bit)!=0&&(flags&(wordConducts(mixed,words,bit,x,z)?CONDUCTS:NEVER_CONDUCTS))==0)
            told&=~bit;
    }
}
