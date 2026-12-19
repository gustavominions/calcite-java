package calcite.wire;

import calcite.world.StockItemData;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

import static calcite.wire.NbtCodec.*;
import static calcite.wire.PlayRecipeBookPackets.*;

public final class SavedLearnedRecipeBookTest {
    private static final String STICK = "minecraft:stick";

    public static void main(String[] args) throws IOException {
        var fixture = new HashMap<String, byte[]>();
        try (var in = Objects.requireNonNull(SavedLearnedRecipeBookTest.class.getResourceAsStream(
                "/calcite/wire/saved-learned-recipe-book-779.tsv"))) {
            var lines = new String(in.readAllBytes(), StandardCharsets.US_ASCII).lines().toList();
            equal("catalog\t2107\t1798\t1473", lines.getFirst());
            for (String line : lines.subList(1, lines.size())) {
                var fields = line.split("\t");
                fixture.put(fields[0], HexFormat.of().parseHex(fields[1]));
            }
        }

        // The global ID and group come from the full original stock book, not this one-row catalog.
        var planks = new NamedTag("minecraft:planks");
        var planksSlot = new IngredientSlot(planks);
        var shape = new Shaped(1, 2, List.of(planksSlot, planksSlot), new Stack(StockItemData.id(STICK), 4),
                new Item(StockItemData.id("minecraft:crafting_table")));
        var entry = new Entry(1473, shape, OptionalInt.of(73), Category.CRAFTING_MISC,
                Optional.of(List.of(planks, planks)), false, false);
        var catalog = new PlayerRecipeBook.Catalog(List.of(
                new PlayerRecipeBook.Recipe(STICK, false, true, List.of(entry))));
        for (String state : List.of("learned", "seen")) {
            var saved = (CompoundTag) NbtCodec.readNetwork(fixture.get(state + "-saved"));
            var book = PlayerRecipeBook.fromSaved(catalog, saved).orElseThrow();
            equal(List.of(entry.flags(false, state.equals("learned"))), book.snapshot().entries());
            var packets = book.initialPackets();
            bytes(fixture.get(state + "-settings"), packets.getFirst());
            bytes(fixture.get(state + "-add"), packets.getLast());
            bytes(fixture.get(state + "-saved"),NbtCodec.writeNetwork(player(book.pack().children())));
        }

        var book = PlayerRecipeBook.fromSaved(catalog,(CompoundTag)NbtCodec.readNetwork(fixture.get("learned-saved")))
                .orElseThrow();
        book.accept(readSeen(writeSeen(new Seen(Integer.MAX_VALUE))));
        bytes(fixture.get("learned-saved"),NbtCodec.writeNetwork(player(book.pack().children())));
        book.accept(readChange(writeChange(new ChangeSettings(Tab.SMOKER,new PlayRecipePackets.BookTab(false,true)))));
        book.accept(readSeen(writeSeen(new Seen(entry.displayId()))));
        book.accept(readSeen(writeSeen(new Seen(entry.displayId()))));
        equal(true,book.knows(STICK));
        equal(false,book.highlighted(STICK));
        bytes(fixture.get("seen-saved"),NbtCodec.writeNetwork(player(book.pack().children())));
        bytes(fixture.get("seen-settings"),book.initialPackets().getFirst());
        bytes(fixture.get("seen-add"),book.initialPackets().getLast());
        book.accept(readChange(writeChange(new ChangeSettings(Tab.SMOKER,new PlayRecipePackets.BookTab(false,false)))));
        equal(false,book.pack().children().containsKey("isSmokerFilteringCraftable"));

        // Original recipe_book() tests the temporary loss and return of a recipe by its stable key.
        var learned = PlayerRecipeBook.fromSaved(catalog,(CompoundTag)NbtCodec.readNetwork(fixture.get("learned-saved")))
                .orElseThrow();
        var noRecipes = new PlayerRecipeBook.Catalog(List.of());
        var gone = learned.reloaded(noRecipes);
        equal(true,gone.knows(STICK));
        bytes(fixture.get("learned-saved"),NbtCodec.writeNetwork(player(gone.pack().children())));
        bytes(fixture.get("learned-settings"),gone.initialPackets().getFirst());
        bytes(HexFormat.of().parseHex("4c0001"),gone.initialPackets().getLast());
        gone.accept(readSeen(writeSeen(new Seen(entry.displayId()))));
        bytes(fixture.get("learned-saved"),NbtCodec.writeNetwork(player(gone.pack().children())));
        var recovered=gone.reloaded(catalog);
        bytes(fixture.get("learned-add"),recovered.initialPackets().getLast());
        bytes(fixture.get("learned-saved"),NbtCodec.writeNetwork(player(recovered.pack().children())));
        equal(true,recovered.highlighted(STICK));
        var renumbered = new Entry(8,entry.display(),entry.group(),entry.category(),entry.placement(),false,false);
        var rotated = new PlayerRecipeBook.Catalog(List.of(new PlayerRecipeBook.Recipe(STICK,false,true,List.of(renumbered))));
        var remapped = gone.reloaded(rotated);
        equal(List.of(renumbered.flags(false,true)),remapped.snapshot().entries());
        remapped.accept(readSeen(writeSeen(new Seen(entry.displayId()))));
        equal(true,remapped.highlighted(STICK));
        remapped.accept(readSeen(writeSeen(new Seen(renumbered.displayId()))));
        equal(true,remapped.knows(STICK));
        equal(false,remapped.highlighted(STICK));
        equal(Optional.empty(),PlayerRecipeBook.fromSaved(noRecipes,player(gone.pack().children())));
        bytes(fixture.get("learned-add"),learned.initialPackets().getLast());

        var empty = new ListTag(0, List.of());
        var stick = new StringTag(STICK);
        var unknown = new StringTag("minecraft:crafting_table");
        refuses(catalog, new CompoundTag(Map.of()));
        refuses(catalog, player(Map.of("recipes", new ListTag(8, List.of(stick)))));
        refuses(catalog, player(Map.of("recipes", new ListTag(8, List.of(stick, unknown)), "toBeDisplayed", empty)));
        refuses(catalog, player(Map.of("recipes", new ListTag(8, List.of(stick)), "toBeDisplayed", new ListTag(8, List.of(unknown)))));
        refuses(catalog, player(Map.of("recipes", new ListTag(3, List.of(new IntTag(1))), "toBeDisplayed", empty)));
        refuses(catalog, player(Map.of("recipes", new ListTag(8, List.of(new StringTag("not valid"))), "toBeDisplayed", empty)));
        var unresolved = new PlayerRecipeBook.Catalog(List.of(new PlayerRecipeBook.Recipe(STICK, false, true, List.of())));
        refuses(unresolved, player(Map.of("recipes", new ListTag(8, List.of(stick)), "toBeDisplayed", empty)));
        System.out.println("Saved stock stick: original display 1473, group 73, typed tab, seen and detached reload matched native packets and saved tags");
    }

    private static CompoundTag player(Map<String, Tag> book) {
        return new CompoundTag(Map.of("recipeBook", new CompoundTag(book)));
    }

    private static void refuses(PlayerRecipeBook.Catalog catalog, CompoundTag saved) {
        if (PlayerRecipeBook.fromSaved(catalog, saved).isPresent())
            throw new AssertionError("unsupported saved recipe book was accepted");
    }

    private static void bytes(byte[] expected, byte[] observed) {
        if (!Arrays.equals(expected, observed)) throw new AssertionError(HexFormat.of().formatHex(observed));
    }

    private static void equal(Object expected, Object observed) {
        if (!Objects.equals(expected, observed)) throw new AssertionError("expected " + expected + ", got " + observed);
    }
}
