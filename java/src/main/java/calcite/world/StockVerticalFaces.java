package calcite.world;

import calcite.world.FeatureRegion.Pos;
import java.io.IOException;
import java.util.List;
import java.util.zip.GZIPInputStream;

/** Stock shape coverage on the top and bottom faces. */
final class StockVerticalFaces {
    private StockVerticalFaces() {}

    static int wallMask(FeatureFacts facts,int state,Pos pos) {
        String block=FeatureFacts.block(state);
        if(block.equals("minecraft:honey_block")) return 31; // full outline, inset collision
        if(StockCollisionFaces.hasOffsetCollision(state))
            return StockCollisionFaces.wallCover(List.of(StockCollisionFaces.offsetState(state,pos.x(),pos.z())));
        int override=Byte.toUnsignedInt(Table.DATA[state]);
        return override==255?(facts.collisionFace(state,0)?31:0):override;
    }

    static boolean center(FeatureFacts facts,int state,Pos pos,int face) {
        if(face!=0&&face!=1) throw new IllegalArgumentException("not a vertical face");
        return StockCollisionFaces.sturdyAt(facts,state,pos,face,StockCollisionFaces.CENTER);
    }

    private static final class Table {
        static final byte[] DATA=load();
        private static byte[] load() {
            int count=VanillaWorldRegistries.v26_4_1().blockStates().size();
            try(var file=StockVerticalFaces.class.getResourceAsStream("wall-cover-26.4.1.bin.gz")) {
                if(file==null) throw new IOException("missing stock wall coverage");
                try(var gzip=new GZIPInputStream(file)) {
                    byte[] bytes=gzip.readNBytes(count+1);
                    if(bytes.length!=count) throw new IOException("wrong stock wall coverage size");
                    for(byte mask:bytes) if(mask!=-1&&(mask<0||mask>31)) throw new IOException("invalid wall coverage mask");
                    return bytes;
                }
            } catch(IOException error) { throw new ExceptionInInitializerError(error); }
        }
    }

}
