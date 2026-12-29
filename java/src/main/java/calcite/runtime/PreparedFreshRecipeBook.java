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
public final class PreparedFreshRecipeBook {
    private final Prepared saved;
    private final Result acknowledged;
    private final PlayerPlacement.Join placed;
    private final PreparedJoinPresentation.Recipes packets;
    private final CompoundTag playerData;
    private final PlayerRecipeBook book;

    private PreparedFreshRecipeBook(Prepared saved, Result acknowledged, PlayerPlacement.Join placed,
            PreparedJoinPresentation.Recipes packets, CompoundTag playerData,PlayerRecipeBook book) {
        this.saved = saved;
        this.acknowledged = acknowledged;
        this.placed = placed;
        this.packets = packets;
        this.playerData = playerData;
        this.book = book;
    }

    PreparedJoinPresentation.Recipes packets() { return packets; }
    CompoundTag playerData() { return playerData; }

    /** Recheck this exact placement on its owner lane before offering the fragment to storage. */
    public CompoundTag boundPlayerData(Prepared prepared, Result owner) throws ProtocolException {
        if (prepared != saved || owner != acknowledged ||
                prepared.playerSaveOrigin(owner, placed) != Prepared.PlayerSaveOrigin.NO_FILES_AT_PREPARATION)
            throw new ProtocolException("fresh recipe book belongs to another prepared admission");
        return new CompoundTag(Map.of("recipeBook",book.pack()));
    }

    StockRecipeBookEdit.Result edit(boolean give,String key,java.util.function.Consumer<String> learned)throws java.io.IOException {
        return StockRecipeBookEdit.apply(book,give,key,learned);
    }
    StockRecipeBookEdit.Grant grantCooked(java.util.List<String> keys,java.util.function.Consumer<String> learned)throws java.io.IOException {
        return StockRecipeBookEdit.grantCooked(book,keys,learned);
    }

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
        return Optional.of(new PreparedFreshRecipeBook(saved, acknowledged, placed, packets, playerData,book));
    }
}
