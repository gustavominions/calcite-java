package calcite.wire;

import java.util.Optional;

import static calcite.wire.NbtCodec.*;
import static calcite.wire.PlayRecipePackets.*;

/** Initial recipe-book packets for a saved player with explicitly empty learned and highlight lists. */
public final class SavedEmptyRecipeBook {
    private final BookSettings settings;

    private SavedEmptyRecipeBook(BookSettings settings) { this.settings = settings; }

    public static Optional<SavedEmptyRecipeBook> fromPlayerData(CompoundTag player) {
        if (!(player.children().get("recipeBook") instanceof CompoundTag book)) return Optional.empty();
        var fields = book.children();
        if (!emptyList(fields.get("recipes")) || !emptyList(fields.get("toBeDisplayed"))) return Optional.empty();
        return PlayerRecipeBook.savedSettings(book).map(SavedEmptyRecipeBook::new);
    }

    public BookSettings settings() { return settings; }
    public BookAdd book() { return new BookAdd(RegistryEntries.empty(), true); }

    private static boolean emptyList(Tag field) {
        return field instanceof ListTag list && list.elements().isEmpty();
    }
}
