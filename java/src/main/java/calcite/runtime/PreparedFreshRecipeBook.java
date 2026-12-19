package calcite.runtime;

import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.NbtCodec.Tag;
import calcite.wire.PinnedStockRecipeBook;
import calcite.wire.PinnedStockRecipeUpdate;
import calcite.wire.PlayRecipeBookPackets;
import calcite.wire.PlayerRecipeBook;
import calcite.wire.ProtocolException;
import calcite.world.SavedWorldStart.Prepared;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Detached initial packets and player tag fragment, for an explicitly absent prepared save. */
record PreparedFreshRecipeBook(PreparedJoinPresentation.Recipes packets, CompoundTag playerData) {
    static Optional<PreparedFreshRecipeBook> fromNoFiles(PinnedStockRecipeUpdate stock, PinnedStockRecipeBook catalog,
            Prepared saved, Result acknowledged, PlayerPlacement.Join placed) throws ProtocolException {
        Objects.requireNonNull(stock, "verified stock recipe update");
        Objects.requireNonNull(catalog, "verified stock recipe book");
        if (saved.playerSaveOrigin(acknowledged, placed) != Prepared.PlayerSaveOrigin.NO_FILES_AT_PREPARATION)
            return Optional.empty();

        var fields = new LinkedHashMap<String, Tag>();
        fields.put("recipes", new ListTag(0, List.of()));
        fields.put("toBeDisplayed", new ListTag(0, List.of()));
        var playerData = new CompoundTag(Map.of("recipeBook", new CompoundTag(fields)));
        var book = PlayerRecipeBook.fromSaved(catalog.catalog(), playerData).orElseThrow();
        var packets = new PreparedJoinPresentation.Recipes(
                stock.update(), book.settings(), PlayRecipeBookPackets.packAdd(book.snapshot()));
        return Optional.of(new PreparedFreshRecipeBook(packets, playerData));
    }
}
