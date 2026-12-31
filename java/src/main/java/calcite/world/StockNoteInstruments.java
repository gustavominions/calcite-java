package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.io.DataInputStream;
import java.io.IOException;

/** The stock instrument selected by note-block neighbor updates. */
public final class StockNoteInstruments {
    private StockNoteInstruments() {}

    static int update(FeatureRegion world,Pos pos,int state,int direction) {
        if(direction>=2)return state;
        var data=Table.DATA;
        int above=data.instrument(world.state(pos.move(0,1,0)));
        if(data.playsAbove(above))return FeatureFacts.property(state,"instrument",data.names[above]);
        return updateBelow(state,data,world.state(pos.move(0,-1,0)));
    }

    /** Same pinned instrument table for both feature regions and a live level. */
    public static int update(int state,int aboveState,int belowState) {
        var data=Table.DATA;
        int above=data.instrument(aboveState);
        if(data.playsAbove(above))return FeatureFacts.property(state,"instrument",data.names[above]);
        return updateBelow(state,data,belowState);
    }

    /** Healthy saved dry UpgradeData only: both material reads must be
     * held ordinary stock, and above-playing heads have an unadmitted BE
     * source. The normal live/detached instrument routes stay unchanged. */
    static int upgradeOrdinary(int state,java.util.function.IntSupplier above,java.util.function.IntSupplier below){
        var data=Table.DATA;
        int top=above.getAsInt();
        if(top<0||BlockEntityStates.hasBlockEntity(top)||data.playsAbove(data.instrument(top)))return -1;
        int base=below.getAsInt();
        if(base<0||BlockEntityStates.hasBlockEntity(base))return -1;
        return updateBelow(state,data,base);
    }
    private static int updateBelow(int state,Instruments data,int belowState){
        int below=data.instrument(belowState);
        return FeatureFacts.property(state,"instrument",data.names[data.playsAbove(below)?0:below]);
    }

    private record Instruments(String[] names,byte[] blocks,long above) {
        int instrument(int state) { return Byte.toUnsignedInt(blocks[FeatureFacts.blockId(state)]); }
        boolean playsAbove(int instrument) { return (above&(1L<<instrument))!=0; }
    }
    private static final class Table {
        static final Instruments DATA=load();

        private static Instruments load() {
            int blockCount=VanillaWorldRegistries.v26_4_1().blockTypeCount();
            try(var file=StockNoteInstruments.class.getResourceAsStream("note-instruments-26.4.1.bin")) {
                if(file==null)throw new IOException("missing stock note instruments");
                var in=new DataInputStream(file);
                if(in.readInt()!=0x4e494631||in.readInt()!=blockCount)throw new IOException("invalid note instrument table");
                long above=in.readLong();
                int count=in.readUnsignedShort();
                if(count<=0||count>64||(count<64&&above>>>count!=0))throw new IOException("invalid stock instrument count");
                var names=new String[count];
                int note=SurfaceAssets.state("minecraft:note_block");
                for(int i=0;i<count;i++) {
                    names[i]=in.readUTF();
                    if(FeatureFacts.property(note,"instrument",names[i])<0)throw new IOException("unknown stock instrument");
                }
                if(!names[0].equals("harp"))throw new IOException("missing default note instrument");
                byte[] blocks=in.readNBytes(blockCount);
                if(blocks.length!=blockCount||in.read()!=-1)throw new IOException("wrong stock instrument table length");
                for(byte id:blocks)if(Byte.toUnsignedInt(id)>=count)throw new IOException("invalid stock instrument id");
                return new Instruments(names,blocks,above);
            } catch(IOException error) { throw new ExceptionInInitializerError(error); }
        }
    }
}
