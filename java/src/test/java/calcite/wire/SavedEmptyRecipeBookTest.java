package calcite.wire;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static calcite.wire.NbtCodec.*;
import static calcite.wire.PlayRecipePackets.*;

public final class SavedEmptyRecipeBookTest {
    private static final ListTag EMPTY = new ListTag(0, List.of());
    private static final ListTag LEARNED = new ListTag(8, List.of(new StringTag("minecraft:crafting_table")));

    public static void main(String[] args) throws IOException {
        var fixture = new HashMap<String, byte[]>();
        try (var in = Objects.requireNonNull(SavedEmptyRecipeBookTest.class.getResourceAsStream(
                "/calcite/wire/saved-empty-recipe-book-779.tsv"))) {
            for (String line : new String(in.readAllBytes(), StandardCharsets.US_ASCII).lines().toList()) {
                var fields = line.split("\t");
                fixture.put(fields[0], HexFormat.of().parseHex(fields[1]));
            }
        }
        equal(9, fixture.size());
        var closed = new BookTab(false, false);
        var open = new BookTab(true, false);
        var filter = new BookTab(false, true);
        var both = new BookTab(true, true);
        verify(fixture, "fresh", new BookSettings(closed, closed, closed, closed));
        verify(fixture, "tabs", new BookSettings(open, filter, both, closed));
        verify(fixture, "other-tabs", new BookSettings(filter, open, closed, both));

        var numeric = player(Map.of("recipes", EMPTY, "toBeDisplayed", new ListTag(8, List.of()),
                "isGuiOpen", new IntTag(1), "isFurnaceFilteringCraftable", new FloatTag(.5f),
                "isBlastingFurnaceGuiOpen", new ShortTag((short)-1), "isBlastingFurnaceFilteringCraftable", new DoubleTag(.25),
                "isSmokerGuiOpen", new DoubleTag(-0.0), "isFilteringCraftable", new LongTag(0)));
        var saved = SavedEmptyRecipeBook.fromPlayerData(numeric).orElseThrow();
        bytes(fixture.get("tabs-settings"), writeBookSettings(saved.settings()));

        unsupported(new CompoundTag(Map.of()));
        unsupported(new CompoundTag(Map.of("recipeBook", new StringTag("invalid"))));
        unsupported(player(Map.of("recipes", EMPTY)));
        unsupported(player(Map.of("toBeDisplayed", EMPTY)));
        unsupported(player(Map.of("recipes", new IntTag(0), "toBeDisplayed", EMPTY)));
        unsupported(player(Map.of("recipes", LEARNED, "toBeDisplayed", EMPTY)));
        unsupported(player(Map.of("recipes", EMPTY, "toBeDisplayed", LEARNED)));
        unsupported(player(Map.of("recipes", EMPTY, "toBeDisplayed", EMPTY, "isGuiOpen", new StringTag("true"))));
        unsupported(player(Map.of("recipes", EMPTY, "toBeDisplayed", EMPTY, "unknown", new IntTag(1))));
    }

    private static void verify(Map<String, byte[]> fixture, String label, BookSettings settings) throws IOException {
        var data = (CompoundTag) NbtCodec.readNetwork(fixture.get(label + "-saved"));
        var saved = SavedEmptyRecipeBook.fromPlayerData(data).orElseThrow();
        equal(settings, saved.settings());
        equal(true, saved.book().replace());
        equal(0, saved.book().entries().count());
        bytes(fixture.get(label + "-settings"), writeBookSettings(saved.settings()));
        bytes(fixture.get(label + "-add"), writeBookAdd(saved.book()));
    }

    private static CompoundTag player(Map<String, Tag> book) {
        return new CompoundTag(Map.of("recipeBook", new CompoundTag(book)));
    }

    private static void unsupported(CompoundTag data) {
        if (SavedEmptyRecipeBook.fromPlayerData(data).isPresent())
            throw new AssertionError("unhandled saved recipe book produced an empty update");
    }

    private static void bytes(byte[] expected, byte[] observed) {
        if (!Arrays.equals(expected, observed)) throw new AssertionError("recipe-book packet differs from original");
    }

    private static void equal(Object expected, Object observed) {
        if (!Objects.equals(expected, observed)) throw new AssertionError("expected " + expected + ", got " + observed);
    }
}
