package calcite.wire;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static calcite.wire.NbtCodec.*;

public final class PinnedStockShapedRecipeBookTest {
    public static void main(String[] args) throws IOException {
        if (args.length == 0) return; // The approved local catalog export is not bundled.
        if (args.length != 2) throw new IllegalArgumentException("need the shaped export and full native census");
        var path = Path.of(args[0]);
        var shaped = PinnedStockShapedRecipeBook.load(path);
        var entries = shaped.recipes().iterator();
        int recipes = 0;
        int displays = 0;
        int projected = 0;
        var gaps = new HashMap<String, Integer>();
        for (String line : Files.readAllLines(Path.of(args[1]))) {
            var fields = line.split("\t");
            byte[] nativeBody = HexFormat.of().parseHex(fields[2]);
            recipes++;
            var reader = new PacketReader(nativeBody);
            equal(0x4c, reader.varInt());
            displays += reader.varInt();
            PlayRecipeBookPackets.Add add;
            try {
                add = PlayRecipeBookPackets.readAdd(nativeBody);
            } catch (ProtocolException unsupported) {
                gaps.merge(unsupported.getMessage(), 1, Integer::sum);
                continue;
            }
            projected += add.entries().size();
            bytes(nativeBody, PlayRecipeBookPackets.writeAdd(add));
            if (!fields[1].equals("minecraft:crafting_shaped")) continue;
            var recipe = entries.next();
            var entry = recipe.displays().getFirst().flags(recipe.notifyOnGrant(), false);
            equal(fields[0], recipe.key());
            bytes(nativeBody, PlayRecipeBookPackets.writeAdd(new PlayRecipeBookPackets.Add(List.of(entry), false)));
        }
        equal(false, entries.hasNext());
        equal(848, shaped.recipes().size());
        equal(2107, recipes);
        equal(1798, displays);
        equal(1744, projected);
        equal(Map.of("Unsupported recipe display kind", 30,
                "Patched recipe template requires a component codec", 17,
                "Unsupported stock recipe slot display kind", 7), gaps);

        var book = PlayerRecipeBook.fromSaved(shaped.catalog(), player("minecraft:stick")).orElseThrow();
        var stick = book.snapshot().entries().getFirst();
        equal(1473, stick.displayId());
        equal(73, stick.group().orElseThrow());
        equal(false, PlayerRecipeBook.fromSaved(shaped.catalog(), player("minecraft:stone")).isPresent());

        byte[] tampered = Files.readAllBytes(path);
        tampered[0] ^= 1;
        try {
            PinnedStockShapedRecipeBook.load(new ByteArrayInputStream(tampered));
            throw new AssertionError("modified shaped catalog accepted");
        } catch (ProtocolException refused) {
            if (!refused.getMessage().contains("SHA-256")) throw refused;
        }
        System.out.println("Stock recipe-book: 848 original shaped rows; 1,744 typed displays and 54 unsupported");
    }

    private static CompoundTag player(String recipe) {
        return new CompoundTag(Map.of("recipeBook", new CompoundTag(Map.of(
                "recipes", new ListTag(8, List.of(new StringTag(recipe))),
                "toBeDisplayed", new ListTag(0, List.of())))));
    }

    private static void bytes(byte[] expected, byte[] observed) {
        if (!Arrays.equals(expected, observed)) throw new AssertionError("native catalog body differs");
    }

    private static void equal(Object expected, Object observed) {
        if (!Objects.equals(expected, observed)) throw new AssertionError("expected " + expected + ", got " + observed);
    }
}
