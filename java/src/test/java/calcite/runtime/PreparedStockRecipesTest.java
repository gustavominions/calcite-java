package calcite.runtime;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedStockRecipeProperties;
import calcite.wire.PinnedStockRecipeUpdate;
import calcite.wire.PinnedStockStonecutter;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayRecipePackets;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class PreparedStockRecipesTest {
    public static void main(String[] args) throws IOException {
        if (args.length == 0) {
            StandaloneSkip.missing("local registry, recipe property, stonecutter and native update exports");
            return;
        }
        if (args.length != 4) throw new IllegalArgumentException("need the registry, properties, cuts and native update");
        var registry = PinnedVanillaRegistrySnapshot.load(Path.of(args[0]));
        var properties = PinnedStockRecipeProperties.load(Path.of(args[1]), registry);
        var cuts = PinnedStockStonecutter.load(Path.of(args[2]));
        var stock = PinnedStockRecipeUpdate.compose(properties, cuts);
        var update = Files.readAllBytes(Path.of(args[3]));
        var output = nativeBookFixtures();

        for (String label : List.of("fresh", "tabs", "other-tabs")) {
            var data = (CompoundTag) NbtCodec.readNetwork(output.get(label + "-saved"));
            var recipes = PreparedJoinPresentation.Recipes.fromPinnedStock(stock, data).orElseThrow();
            bytes(update, PlayRecipePackets.writeUpdate(recipes.update()), "update");
            bytes(output.get(label + "-settings"), PlayRecipePackets.writeBookSettings(recipes.settings()), label);
            bytes(output.get(label + "-add"), PlayRecipePackets.writeBookAdd(recipes.book()), label);
        }

        var empty = new ListTag(0, List.of());
        var learned = new ListTag(8, List.of(new StringTag("minecraft:crafting_table")));
        refuses(stock, new CompoundTag(Map.of()));
        refuses(stock, player(Map.of("recipes", empty)));
        refuses(stock, player(Map.of("recipes", learned, "toBeDisplayed", empty)));
        refuses(stock, player(Map.of("recipes", empty, "toBeDisplayed", learned)));
        refuses(stock, player(Map.of("recipes", empty, "toBeDisplayed", empty, "isGuiOpen", new StringTag("true"))));
        System.out.println("Prepared stock recipe inputs: original update and three saved books; unsupported books refused");
    }

    private static Map<String, byte[]> nativeBookFixtures() throws IOException {
        var fixture = new HashMap<String, byte[]>();
        try (var in = Objects.requireNonNull(PreparedStockRecipesTest.class.getResourceAsStream(
                "/calcite/wire/saved-empty-recipe-book-779.tsv"))) {
            for (String line : new String(in.readAllBytes(), StandardCharsets.US_ASCII).lines().toList()) {
                var fields = line.split("\t");
                fixture.put(fields[0], HexFormat.of().parseHex(fields[1]));
            }
        }
        return fixture;
    }

    private static CompoundTag player(Map<String, Tag> book) {
        return new CompoundTag(Map.of("recipeBook", new CompoundTag(book)));
    }

    private static void refuses(PinnedStockRecipeUpdate stock, CompoundTag data) {
        if (PreparedJoinPresentation.Recipes.fromPinnedStock(stock, data).isPresent())
            throw new AssertionError("unsupported recipe book produced join inputs");
    }

    private static void bytes(byte[] expected, byte[] observed, String label) {
        if (!Arrays.equals(expected, observed)) throw new AssertionError(label + " differs from original");
    }
}
