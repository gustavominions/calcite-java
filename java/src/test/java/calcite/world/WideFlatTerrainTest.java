package calcite.world;

import java.util.Arrays;

public final class WideFlatTerrainTest {
    public static void main(String[] args) {
        for (int top : new int[] {0, 65_535, 65_536}) {
            int[] layers = new int[17];
            layers[0] = 1;
            layers[15] = 65_535;
            layers[16] = top;
            var terrain = new FlatTerrain(-64, 32, layers, id -> true, id -> true);
            int expectedHeight = top == 0 ? -48 : -47;
            if (terrain.worldSurface() != expectedHeight || terrain.oceanFloor() != expectedHeight)
                throw new AssertionError("wrong height for top layer " + top);
            for (int sy = -4; sy <= -3; sy++) {
                var section = terrain.section(sy);
                var data = new RuntimePalette.DiskData(section.palette(), section.words());
                var reopened = RuntimePalette.unpack(RuntimePalette.Kind.BLOCK_STATES, 65_537, data);
                var repacked = RuntimePalette.unpack(RuntimePalette.Kind.BLOCK_STATES, 65_537, reopened.pack());
                for (int offset = 0; offset < 4096; offset++) {
                    int y = ((sy + 4) << 4) + (offset >> 8);
                    int expected = y < layers.length ? layers[y] : 0;
                    int direct = terrain.state(offset & 15, y - 64, (offset >> 4) & 15);
                    if (direct != expected || section.get(offset) != expected || repacked.get(offset) != expected)
                        throw new AssertionError("lost state " + expected + " in section " + sy + " at " + offset);
                }
                if (top == 65_536 && sy == -3 && !Arrays.equals(section.palette(), new int[] {65_536, 0}))
                    throw new AssertionError("wide first palette entry lost");
            }
            var bottom = terrain.section(-4);
            var upper = terrain.section(-3);
            System.out.printf("%d %d %d %d %d %d %d %d %d %d%n", top, bottom.get(0), bottom.get(4095),
                    upper.get(0), upper.get(255), upper.get(4095), terrain.worldSurface(), terrain.worldSurface(),
                    terrain.oceanFloor(), terrain.oceanFloor());
        }
    }
}
