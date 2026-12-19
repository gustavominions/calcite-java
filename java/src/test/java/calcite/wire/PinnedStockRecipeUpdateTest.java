package calcite.wire;

import calcite.test.StandaloneSkip;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Objects;

public final class PinnedStockRecipeUpdateTest {
    public static void main(String[] args) throws IOException {
        if (args.length == 0) {
            StandaloneSkip.missing("local registry, recipe property and stonecutter exports");
            return;
        }
        if (args.length != 3 && args.length != 4) throw new IllegalArgumentException("need the three local exports");
        var registry = PinnedVanillaRegistrySnapshot.load(Path.of(args[0]));
        var properties = PinnedStockRecipeProperties.load(Path.of(args[1]), registry);
        var cuts = PinnedStockStonecutter.load(Path.of(args[2]));
        var stock = PinnedStockRecipeUpdate.compose(properties, cuts);
        equal(9, stock.update().itemSets().size());
        equal(382, stock.update().stonecutter().count());
        byte[] body = stock.body();
        equal(4040, body.length);
        equal(PacketRegistry.id(MinecraftProtocol.State.PLAY, PacketRegistry.Direction.CLIENTBOUND, "update_recipes"),
                new PacketReader(body).varInt());
        bytes(body, PlayRecipePackets.writeUpdate(stock.update()));
        if (args.length == 4) bytes(Files.readAllBytes(Path.of(args[3])), body);
        body[0] ^= 1;
        bytes(PlayRecipePackets.writeUpdate(stock.update()), stock.body());
        System.out.println("Pinned stock UpdateRecipes: all 4,040 original packet bytes");
    }

    private static void bytes(byte[] left, byte[] right) {
        if (!Arrays.equals(left, right)) throw new AssertionError("stock UpdateRecipes bytes differ");
    }

    private static void equal(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("expected " + expected + ", got " + actual);
    }
}
