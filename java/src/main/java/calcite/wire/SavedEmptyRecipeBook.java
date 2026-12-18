package calcite.wire;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static calcite.wire.NbtCodec.*;
import static calcite.wire.PlayRecipePackets.*;

/** Initial recipe-book packets for a saved player with explicitly empty learned and highlight lists. */
public final class SavedEmptyRecipeBook {
    private static final List<String> KEYS = List.of(
            "isGuiOpen", "isFilteringCraftable",
            "isFurnaceGuiOpen", "isFurnaceFilteringCraftable",
            "isBlastingFurnaceGuiOpen", "isBlastingFurnaceFilteringCraftable",
            "isSmokerGuiOpen", "isSmokerFilteringCraftable");

    private final BookSettings settings;

    private SavedEmptyRecipeBook(BookSettings settings) { this.settings = settings; }

    public static Optional<SavedEmptyRecipeBook> fromPlayerData(CompoundTag player) {
        if (!(player.children().get("recipeBook") instanceof CompoundTag book)) return Optional.empty();
        var fields = book.children();
        if (!emptyList(fields.get("recipes")) || !emptyList(fields.get("toBeDisplayed"))) return Optional.empty();
        for (String name : fields.keySet())
            if (!name.equals("recipes") && !name.equals("toBeDisplayed") && !KEYS.contains(name)) return Optional.empty();

        var tabs = new ArrayList<BookTab>(4);
        for (int i = 0; i < KEYS.size(); i += 2) {
            var open = flag(fields.get(KEYS.get(i)));
            var filtering = flag(fields.get(KEYS.get(i + 1)));
            if (open.isEmpty() || filtering.isEmpty()) return Optional.empty();
            tabs.add(new BookTab(open.orElseThrow(), filtering.orElseThrow()));
        }
        return Optional.of(new SavedEmptyRecipeBook(new BookSettings(tabs.get(0), tabs.get(1), tabs.get(2), tabs.get(3))));
    }

    public BookSettings settings() { return settings; }
    public BookAdd book() { return new BookAdd(RegistryEntries.empty(), true); }

    private static boolean emptyList(Tag field) {
        return field instanceof ListTag list && list.elements().isEmpty();
    }

    private static Optional<Boolean> flag(Tag value) {
        return switch (value) {
            case null -> Optional.of(false); // Packed omits false.
            case ByteTag x -> Optional.of(x.value() != 0);
            case ShortTag x -> Optional.of(x.value() != 0);
            case IntTag x -> Optional.of(x.value() != 0);
            case LongTag x -> Optional.of(x.value() != 0);
            case FloatTag x -> Optional.of(x.value() != 0.0f);
            case DoubleTag x -> Optional.of(x.value() != 0.0);
            default -> Optional.empty();
        };
    }
}
