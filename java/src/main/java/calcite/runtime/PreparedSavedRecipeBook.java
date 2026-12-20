package calcite.runtime;

import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.MinecraftProtocol.State;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.PacketRegistry;
import calcite.wire.PinnedStockRecipeBook;
import calcite.wire.PinnedStockRecipeUpdate;
import calcite.wire.PlayRecipeBookPackets;
import calcite.wire.PlayerRecipeBook;
import calcite.wire.ProtocolException;
import calcite.world.SavedWorldStart.Prepared;
import java.util.Map;

/** One prepared player's restored book. Clients can change presentation, not unlock recipes. */
public final class PreparedSavedRecipeBook {
    private static final int SETTINGS = id("recipe_book_change_settings"), SEEN = id("recipe_book_seen_recipe");
    private final Prepared saved;
    private final Result admitted;
    private final PlayerPlacement.Join placed;
    private final PlayerRecipeBook book;

    private PreparedSavedRecipeBook(Prepared saved, Result admitted, PlayerPlacement.Join placed, PlayerRecipeBook book) {
        this.saved = saved;
        this.admitted = admitted;
        this.placed = placed;
        this.book = book;
    }

    static PreparedSavedRecipeBook restore(Prepared saved, Result admitted, PlayerPlacement.Join placed,
                                           PinnedStockRecipeBook catalog)throws ProtocolException {
        if (saved.playerSaveOrigin(admitted, placed) != Prepared.PlayerSaveOrigin.CURRENT || placed.savedData() == null)
            throw new ProtocolException("prepared recipe continuity requires a current player save");
        var book = PlayerRecipeBook.fromSaved(catalog.catalog(), placed.savedData())
                .orElseThrow(()->new ProtocolException("prepared recipe continuity requires a supported saved book"));
        return new PreparedSavedRecipeBook(saved, admitted, placed, book);
    }

    PreparedJoinPresentation.Recipes packets(PinnedStockRecipeUpdate update)throws ProtocolException {
        return new PreparedJoinPresentation.Recipes(update.update(), book.settings(),
                PlayRecipeBookPackets.packAdd(book.snapshot()));
    }

    static boolean supports(int id) { return id == SETTINGS || id == SEEN; }
    boolean matches(Result result) { return admitted == result; }

    StockRecipeBookEdit.Result edit(boolean give,String key)throws java.io.IOException {
        return StockRecipeBookEdit.apply(book,give,key);
    }

    void receive(int id, byte[] body)throws ProtocolException {
        if (id == SETTINGS) book.accept(PlayRecipeBookPackets.readChange(body));
        else if (id == SEEN) book.accept(PlayRecipeBookPackets.readSeen(body));
        else throw new ProtocolException("unsupported prepared recipe-book packet");
    }

    /** Same exact placement and owner lane; only the detached book fragment goes to storage. */
    public CompoundTag boundPlayerData(Prepared expected, Result owner)throws ProtocolException {
        if (saved != expected || admitted != owner ||
                saved.playerSaveOrigin(owner, placed) != Prepared.PlayerSaveOrigin.CURRENT)
            throw new ProtocolException("recipe book belongs to another prepared admission");
        return new CompoundTag(Map.of("recipeBook",book.pack()));
    }

    private static int id(String name) { return PacketRegistry.id(State.PLAY, PacketRegistry.Direction.SERVERBOUND, name); }
}
