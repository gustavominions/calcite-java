package calcite.world;

import java.io.IOException;
import java.util.Objects;
import java.util.zip.GZIPInputStream;

/** Exact static stock connection and cover facts shared with live fluid
 * and wall geometry. Position-dependent/dynamic shapes remain unproved. */
final class SavedPostJoinFacts {
    private static final int COUNT=ChunkProperties.vanilla26_4_1().stateCount();
    private static final int EXCEPTION=1,WALL=2,POST=4,DYNAMIC=8;
    private SavedPostJoinFacts(){}
    private static final class Table {
        static final byte[] DATA=load();
        private static byte[] load(){
            try(var file=Objects.requireNonNull(SavedPostJoinFacts.class.getResourceAsStream("post-joins-26.4.1.bin.gz"));
                var gzip=new GZIPInputStream(file)){
                var bytes=gzip.readNBytes(COUNT*2+1);
                if(bytes.length!=COUNT*2)throw new IOException("wrong stock saved join facts size");
                for(int i=0;i<COUNT;i++)if((bytes[i]&~15)!=0||
                        Byte.toUnsignedInt(bytes[COUNT+i])>31&&bytes[COUNT+i]!=(byte)255)
                    throw new IOException("invalid stock saved join facts");
                return bytes;
            }catch(IOException e){throw new ExceptionInInitializerError(e);}
        }
    }
    static boolean exception(int state){return (Table.DATA[state]&EXCEPTION)!=0;}
    static boolean wall(int state){return (Table.DATA[state]&WALL)!=0;}
    static boolean post(int state){return (Table.DATA[state]&POST)!=0;}
    static boolean dynamic(int state){return (Table.DATA[state]&DYNAMIC)!=0;}
    static int cover(int state){return Table.DATA[COUNT+state];}
    static byte[] snapshot(){return Table.DATA.clone();}

    /** Reproducible static table from the same authenticated state facts
     * and native-derived collision cover that the existing live owner uses. */
    static byte[] generate(StockFluidFacts facts){
        var out=new byte[COUNT*2];
        for(int state=0;state<COUNT;state++){
            boolean dynamic=SavedPostProcessing.supportMask(state)<0||StockCollisionFaces.hasOffsetCollision(state);
            out[state]=(byte)((facts.connectionException(state)?EXCEPTION:0)|(facts.wallJoin(state)?WALL:0)
                    |(facts.wallPostOverride(state)?POST:0)|(dynamic?DYNAMIC:0));
            out[COUNT+state]=(byte)(dynamic?-1:facts.wallCover(state,0,0,0));
        }
        return out;
    }
}
