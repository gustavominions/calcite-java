package calcite.world;

public final class ChunkHotReadsTest {
    public static void main(String[] args) {
        var properties = ChunkProperties.vanilla26_4_1();
        var chunk = new WorldChunk(-64, 65, properties);
        for (int section : new int[]{0, 63, 64}) {
            int y = 16 * section - 64;
            assert chunk.block(2, y, 3) == 0;
            chunk.setBlock(2, y, 3, 1);
            assert chunk.block(2, y, 3) == 1;
            chunk.recount();
            assert chunk.highestSectionBase() == y;
            chunk.setBlock(2, y, 3, 0);
            assert chunk.block(2, y, 3) == 0;
            var loaded = new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES, properties.stateCount(), 1);
            chunk.restoreSection(y, loaded, null);
            assert chunk.block(2, y, 3) == 1;
            chunk.restoreSection(y, new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES, properties.stateCount(), 0), null);
            assert chunk.block(2, y, 3) == 0;
        }
        int[] ids = {3, 7, 9, 4, 0, 1, 6, 8, 2, 10, 5};
        var bits = new BitStorage(4, 4096);
        for (int i = 0; i < 4096; i++) bits.set(i, i % ids.length);
        var packed = PackedPalette.read(4096, 4, ids, bits.words());
        var live = RuntimePalette.unpack(RuntimePalette.Kind.BLOCK_STATES, 256,
                new RuntimePalette.DiskData(ids, bits.words()));
        for (int i = 0; i < 4096; i++) {
            assert packed.get(i) == ids[i % ids.length];
            assert live.get(i) == packed.get(i);
        }
        for (int i = 0; i < 6; i++) {
            assert live.getAndSet(i, 100 + i) == ids[i];
            assert live.get(i) == 100 + i;
        }
        assert live.bits() == 5;
        for (int i = 0; i < 4096; i++) assert live.get(i) == (i < 6 ? 100 + i : ids[i % ids.length]);
        System.out.println("ChunkHotReadsTest: section mask, restore, recount and palette promotion");
    }
}
