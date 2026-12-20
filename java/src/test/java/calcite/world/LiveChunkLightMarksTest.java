package calcite.world;

import calcite.world.SavedChunkFeed.LoadedChunk;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Set;

public final class LiveChunkLightMarksTest {
    public static void main(String[] args) throws Exception {
        var chunks = new HashMap<ChunkPos,LoadedChunk>();
        var center = new ChunkPos(0, 0);
        var neighbor = new ChunkPos(1, 0);
        var changed = new BlockPos(15, 8, 8);
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            var pos = new ChunkPos(x, z);
            var body = new WorldChunk(0, 4, ChunkProperties.vanilla26_4_1());
            if (pos.equals(center)) body.setBlock(15, 8, 8, 1);
            chunks.put(pos, new LoadedChunk(pos, body, List.of(), Collections.nCopies(6, null), List.of(), Set.of(),
                    ChunkNbtDocument.createFull(pos, 0), null));
        }
        var same = LiveChunkEditor.replace(chunks, changed, 10, false).orElseThrow();
        require(same.changes().size() == 1 && same.changes().getFirst().position().equals(center), "ordinary edit still persists");
        require(same.lights().isEmpty(), "unchanged light is not broadcast");
        var lit = LiveChunkEditor.replace(chunks, changed, 9099, false).orElseThrow();
        require(lit.lights().stream().anyMatch(c -> c.position().equals(neighbor)), "edge light reaches a watched-neighbor candidate");
        require(lit.lights().stream().allMatch(c -> c.sky().isEmpty() && !c.block().isEmpty()),
                "only block light is marked in a skyless owner");
        var mark = lit.lights().stream().filter(c -> c.position().equals(center)).findFirst().orElseThrow();
        require(mark.block().contains(1) && !mark.block().contains(5), "light marks capture affected sections, not the vertical span");
        System.out.println("live chunk light marks: no redundant light, exact skyless marking and cross-chunk edits");
    }

    private static void require(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
