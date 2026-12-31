package calcite.world;

import java.io.DataInputStream;
import java.io.IOException;
import java.util.Objects;

/** Stock POI types associated with each block state. */
final class StockPoiStates {
    private StockPoiStates() {}
    private static final String[] NAMES={"armorer","butcher","cartographer","cleric","farmer","fisherman",
            "fletcher","leatherworker","librarian","mason","shepherd","toolsmith","weaponsmith","home",
            "meeting","beehive","bee_nest","nether_portal","lodestone","lightning_rod","test_instance"};
    private static final byte[] TYPES=load();
    private static byte[] load() {
        try(var stream=StockPoiStates.class.getResourceAsStream("poi-states-26.4.1.bin");
            var in=new DataInputStream(Objects.requireNonNull(stream,"stock POI states"))) {
            if(in.readInt()!=0x504f4931||in.readInt()!=37840)throw new IOException("invalid POI state header");
            byte[] data=in.readNBytes(37840);
            if(data.length!=37840||in.read()!=-1)throw new IOException("invalid POI state table");
            return data;
        } catch(IOException error){throw new ExceptionInInitializerError(error);}
    }
    static int type(int state){return TYPES[Objects.checkIndex(state,TYPES.length)];}
    static String name(int type){return "minecraft:"+NAMES[Objects.checkIndex(type,NAMES.length)];}
    // The finite dry ordinary non-block-entity workstation insertion
    // family. Stateful fluid/compost, beds, bells and other POIs keep
    // their original independent save path.
    static boolean dryWorkstation(int type){
        return type==2||type==6||type==9||type==10||type==11||type==12;
    }
    static int tickets(int type){return type<14?1:type==14?32:0;}
    static int tickets(String name){
        for(int type=0;type<NAMES.length;type++)if(name(type).equals(name))return tickets(type);
        return -1;
    }
    static PoiChunkData.Record record(int x,int y,int z,int type){
        return new PoiChunkData.Record(x,y,z,name(type),tickets(type));
    }
}
