package calcite.world;

import calcite.wire.NbtCodec.CompoundTag;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** Resolve a template's block entity from its block, as the stock block factory does. */
final class StockTemplateBlockEntities {
    private StockTemplateBlockEntities() {}
    private static final Map<Integer,String> TYPES=load();
    private static Map<Integer,String> load() {
        try(var stream=StockTemplateBlockEntities.class.getResourceAsStream("block-entity-types-26.4.1.bin");
            var in=new DataInputStream(Objects.requireNonNull(stream,"stock block entity types"))) {
            if(in.readInt()!=0x42455431)throw new IOException("invalid block entity types");
            int count=in.readInt();
            if(count<0||count>10000)throw new IOException("invalid block entity type count");
            var types=new HashMap<Integer,String>();
            for(int i=0;i<count;i++) {
                int block=in.readInt();String type=in.readUTF();
                if(types.put(block,type)!=null)throw new IOException("duplicate block entity type");
            }
            if(in.read()!=-1)throw new IOException("trailing block entity types");
            return Map.copyOf(types);
        } catch(IOException error){throw new ExceptionInInitializerError(error);}
    }
    static String typeForStockBlock(int block) { return TYPES.get(block); }

    static String kind(int state,CompoundTag data) {
        String type=TYPES.get(FeatureFacts.blockId(state));
        if(type==null)throw new UnsupportedOperationException("unknown template block entity "+FeatureFacts.block(state));
        return type;
    }
}
