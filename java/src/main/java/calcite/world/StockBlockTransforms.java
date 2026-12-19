package calcite.world;

import java.io.DataInputStream;
import java.io.IOException;
import java.util.Objects;

/** Exact stock state transforms, including block-specific rotation and mirror behavior. */
final class StockBlockTransforms {
    private StockBlockTransforms() {}
    private static final short[][] DELTAS=load();
    private static short[][] load() {
        try(var stream=StockBlockTransforms.class.getResourceAsStream("block-transforms-26.4.1.bin");
            var in=new DataInputStream(Objects.requireNonNull(stream,"stock block transforms"))) {
            if(in.readInt()!=0x42544631||in.readInt()!=37840)throw new IOException("invalid transform header");
            var tables=new short[3][37840];
            for(var table:tables)for(int i=0;i<table.length;i++)table[i]=in.readShort();
            if(in.read()!=-1)throw new IOException("invalid transform table");
            return tables;
        } catch(IOException error){throw new ExceptionInInitializerError(error);}
    }
    static int rotate(int state,int turns) {
        for(int i=0;i<(turns&3);i++)state+=DELTAS[0][state];
        return state;
    }
    static int mirror(int state,int mirror) {
        return mirror==0?state:state+DELTAS[mirror][state];
    }
}
