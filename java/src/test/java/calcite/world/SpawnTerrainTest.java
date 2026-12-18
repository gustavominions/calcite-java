package calcite.world;

import calcite.game.Aabb;
import java.util.List;

public final class SpawnTerrainTest {
    private SpawnTerrainTest() {}

    public static void main(String[] args) {
        var registry = VanillaWorldRegistries.v26_4_1();
        int stone = BlockStateSyntax.parse(registry, "stone", false).state();
        int water = BlockStateSyntax.parse(registry, "water", false).state();
        int bottom = BlockStateSyntax.parse(registry, "stone_slab[type=bottom]", false).state();
        int top = BlockStateSyntax.parse(registry, "stone_slab[type=top]", false).state();
        var chunk = new WorldChunk(-64, 24, ChunkProperties.vanilla26_4_1());
        SpawnTerrain.FullChunks chunks = (cx, cz) -> cx == 0 && cz == 0 ? chunk : null;
        var terrain = new SpawnTerrain(chunks);

        chunk.setBlock(0, 64, 0, stone);
        check(terrain.safeColumnY(0, 0).orElseThrow() == 65, "heightmap floor");
        chunk.setBlock(2, 64, 0, stone);
        chunk.setBlock(2, 65, 0, water);
        check(!terrain.fits(2, 65, 0) && terrain.safeColumnY(2, 0).isEmpty(), "water is not a spawn floor");
        chunk.setBlock(4, 64, 0, bottom);
        chunk.setBlock(6, 64, 0, top);
        check(terrain.respawnPosition(4, 0).isEmpty(), "partial bottom slab does not have a full top face");
        check(terrain.safeColumnY(6, 0).orElseThrow() == 65, "top slab provides a full top face");

        var entityOccupied = new SpawnTerrain(chunks, box -> List.of(new Aabb(.35,65,.35,.65,66,.65)));
        check(entityOccupied.respawnPosition(0, 0).isPresent() && entityOccupied.safeColumnY(0, 0).isEmpty(),
                "collidable entity can deny an otherwise solid column");
        check(terrain.safeColumnY(18, 0).isEmpty(), "a missing full chunk is not a terrain result");
        chunk.setBlock(0, 65, 0, stone);
        check(terrain.fixupHeight(0, 64, 0, -64, 319) == 66, "fallback rises then settles");
        System.out.println("Spawn terrain: live heightmaps, water, partial slabs, collision entities and fallback verified");
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
