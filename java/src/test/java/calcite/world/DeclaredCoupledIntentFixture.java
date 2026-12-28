package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.runtime.PlayerSaveFiles;
import java.io.ByteArrayInputStream;
import java.nio.file.Path;
import java.util.*;

/** Inspect the actual durable candidate images, not synthetic JSON or a mocked writer. */
public final class DeclaredCoupledIntentFixture {
    private DeclaredCoupledIntentFixture(){}
    public static void assertCandidate(Path root,GeneratedBlockRegistry registry,UUID player,
            CompoundTag expectedPlayer,ChunkPos center,int x,int y,int z,int expectedState)throws Exception{
        var receipt=DeclaredCoupledIntent.inspect(root);
        if(!receipt.player().player().equals(player))throw new AssertionError("coupled UUID differs");
        var candidate=NbtCodec.readCompressedNamed(new ByteArrayInputStream(receipt.player().next()),NbtCodec.DEFAULT_LIMITS);
        if(!candidate.tag().equals(expectedPlayer))throw new AssertionError("ordinary inventory consumption candidate differs");
        var row=receipt.terrain().stream().filter(r->r.at().equals(center)).findFirst().orElseThrow();
        var doc=ChunkNbtDocument.read(AnvilCompression.fromId(row.codec()).decompress(row.after()));
        var section=doc.section(y>>4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,registry.names()).orElseThrow();
        if(section.get(x&15,y&15,z&15)!=expectedState)throw new AssertionError("coupled actual typed terrain target differs");
        var vanilla=VanillaWorldRegistries.v26_4_1().blockStates().size();
        var retained=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,registry.names()).orElseThrow();
        if(retained.get(1,0,1)<vanilla)throw new AssertionError("coupled named state erased");
    }
}
