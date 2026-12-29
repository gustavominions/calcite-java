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
    private final Prepared.PlayerSaveOrigin origin;
    private final boolean ticketed;

    private PreparedSavedRecipeBook(Prepared saved, Result admitted, PlayerPlacement.Join placed, PlayerRecipeBook book) {
        this(saved,admitted,placed,book,Prepared.PlayerSaveOrigin.CURRENT,false);
    }

    private PreparedSavedRecipeBook(Prepared saved,Result admitted,PlayerPlacement.Join placed,PlayerRecipeBook book,
                                   Prepared.PlayerSaveOrigin origin,boolean ticketed){
        this.saved=saved;this.admitted=admitted;this.placed=placed;this.book=book;
        this.origin=origin;this.ticketed=ticketed;
    }

    static PreparedSavedRecipeBook restore(Prepared saved, Result admitted, PlayerPlacement.Join placed,
                                           PinnedStockRecipeBook catalog)throws ProtocolException {
        if (saved.playerSaveOrigin(admitted, placed) != Prepared.PlayerSaveOrigin.CURRENT || placed.savedData() == null)
            throw new ProtocolException("prepared recipe continuity requires a current player save");
        var book = PlayerRecipeBook.fromSaved(catalog.catalog(), placed.savedData())
                .orElseThrow(()->new ProtocolException("prepared recipe continuity requires a supported saved book"));
        return new PreparedSavedRecipeBook(saved, admitted, placed, book);
    }

    /** Stock online and detached replay both bind the exact admitted player's catalog-backed book. */
    static PreparedSavedRecipeBook restoreTicketed(Prepared saved,Result admitted,PlayerPlacement.Join placed,
                                                    PinnedStockRecipeBook catalog)throws ProtocolException{
        var origin=saved.playerSaveOrigin(admitted,placed);
        var data=placed.savedData()==null?new CompoundTag(Map.of()):placed.savedData();
        var restored=PlayerRecipeBook.fromSaved(catalog.catalog(),data);
        if(restored.isEmpty()&&data.children().containsKey("recipeBook"))
            throw new ProtocolException("unsupported saved recipe book");
        // A missing recipeBook starts empty, in both a fresh and a current player file.
        // The existing recovery-only player write fence remains in SavedWorldStart.
        var book=restored.orElseGet(()->new PlayerRecipeBook(catalog.catalog()));
        return new PreparedSavedRecipeBook(saved,admitted,placed,book,origin,true);
    }

    PreparedJoinPresentation.Recipes packets(PinnedStockRecipeUpdate update)throws ProtocolException {
        return packets(update.update());
    }

    PreparedJoinPresentation.Recipes packets(calcite.wire.PlayRecipePackets.Update update)throws ProtocolException{
        return new PreparedJoinPresentation.Recipes(update,book.settings(),PlayRecipeBookPackets.packAdd(book.snapshot()));
    }

    boolean ticketed(){return ticketed;}
    boolean usableForLimitedCrafting(String key){return book.usableForLimitedCrafting(key);}

    static boolean supports(int id) { return id == SETTINGS || id == SEEN; }
    boolean matches(Result result) { return admitted == result; }

    StockRecipeBookEdit.Result edit(boolean give,String key,java.util.function.Consumer<String> learned)throws java.io.IOException {
        return StockRecipeBookEdit.apply(book,give,key,learned);
    }
    StockRecipeBookEdit.Grant grantCooked(java.util.List<String> keys,java.util.function.Consumer<String> learned)throws java.io.IOException {
        return StockRecipeBookEdit.grantCooked(book,keys,learned);
    }

    void receive(int id, byte[] body)throws ProtocolException {
        if (id == SETTINGS) book.accept(PlayRecipeBookPackets.readChange(body));
        else if (id == SEEN) book.accept(PlayRecipeBookPackets.readSeen(body));
        else throw new ProtocolException("unsupported prepared recipe-book packet");
    }

    /** Same exact placement and owner lane; only the detached book fragment goes to storage. */
    public CompoundTag boundPlayerData(Prepared expected, Result owner)throws ProtocolException {
        if (saved != expected || admitted != owner ||
                saved.playerSaveOrigin(owner, placed) != origin)
            throw new ProtocolException("recipe book belongs to another prepared admission");
        return new CompoundTag(Map.of("recipeBook",book.pack()));
    }

    private static int id(String name) { return PacketRegistry.id(State.PLAY, PacketRegistry.Direction.SERVERBOUND, name); }
}
