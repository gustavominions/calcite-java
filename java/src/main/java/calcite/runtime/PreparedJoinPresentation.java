package calcite.runtime;

import calcite.command.StockCommandTree;
import calcite.game.PlayerInventory;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.PinnedStockRecipeBook;
import calcite.wire.PinnedStockRecipeUpdate;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayJoinBootstrap;
import calcite.wire.PlayLevelInfoPackets;
import calcite.wire.PlayPreChunkJoin;
import calcite.wire.PlayRecipeBookPackets;
import calcite.wire.PlayRecipePackets;
import calcite.wire.PlayWorldPackets;
import calcite.wire.PlayerEffectPresentation;
import calcite.wire.PlayerRecipeBook;
import calcite.wire.ProtocolException;
import calcite.wire.SavedEmptyRecipeBook;
import calcite.wire.WireServer;
import calcite.world.PreparedOverworldEnvironment;
import calcite.world.SavedWorldStart;
import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Composes a bounded fresh join from this saved world and its owner's explicit presentation state. */
public final class PreparedJoinPresentation implements PreparedWorldPlay.JoinPackets {
    public record Recipes(PlayRecipePackets.Update update,PlayRecipePackets.BookSettings settings,
                          PlayRecipePackets.BookAdd book,PinnedStockRecipeBook liveCatalog) {
        public Recipes(PlayRecipePackets.Update update,PlayRecipePackets.BookSettings settings,PlayRecipePackets.BookAdd book){
            this(update,settings,book,null);
        }
        public Recipes {
            Objects.requireNonNull(update);Objects.requireNonNull(settings);Objects.requireNonNull(book);
            if(!book.replace())throw new IllegalArgumentException("initial recipe book must replace the previous book");
        }

        /** Requires a verified stock update and an explicitly empty, supported saved recipe book. */
        public static Optional<Recipes> fromPinnedStock(PinnedStockRecipeUpdate stock,CompoundTag savedPlayer) {
            Objects.requireNonNull(stock,"verified stock recipe update");
            return SavedEmptyRecipeBook.fromPlayerData(savedPlayer)
                    .map(saved->new Recipes(stock.update(),saved.settings(),saved.book()));
        }

        /** Opt-in saved-book presentation for the already committed placement, with no fallback. */
        static Optional<Recipes> fromPinnedSavedBook(PinnedStockRecipeUpdate stock,PinnedStockRecipeBook catalog,
                SavedWorldStart.Prepared saved,Result acknowledged,PlayerPlacement.Join placed)throws ProtocolException {
            Objects.requireNonNull(stock,"verified stock recipe update");
            Objects.requireNonNull(catalog,"verified stock recipe book");
            saved.border(acknowledged,placed);
            var data=placed.savedData();
            if(data==null)return Optional.empty();
            var book=PlayerRecipeBook.fromSaved(catalog.catalog(),data);
            if(book.isEmpty())return Optional.empty();
            var restored=book.orElseThrow();
            return Optional.of(new Recipes(stock.update(),restored.settings(),PlayRecipeBookPackets.packAdd(restored.snapshot())));
        }
    }

    public record OwnerView(WireServer.Status advertised,int permissionLevel,int simulationDistance,int latencyMillis,
                            TickRate.Snapshot ticking,Recipes recipes,PlayerEffectPresentation.Snapshot effects,
                            PreparedOverworldEnvironment.Levels weather,PlayLevelInfoPackets.Content inventory,
                            List<byte[]> initialState) {
        public OwnerView(WireServer.Status advertised,int permissionLevel,int simulationDistance,int latencyMillis,
                TickRate.Snapshot ticking,Recipes recipes,PlayerEffectPresentation.Snapshot effects,
                PreparedOverworldEnvironment.Levels weather,PlayLevelInfoPackets.Content inventory) {
            this(advertised,permissionLevel,simulationDistance,latencyMillis,ticking,recipes,effects,weather,inventory,List.of());
        }
        public OwnerView {
            initialState=List.copyOf(initialState);
            Objects.requireNonNull(advertised,"advertised status");Objects.requireNonNull(ticking,"owner tick snapshot");
            Objects.requireNonNull(recipes,"owner recipe snapshot");Objects.requireNonNull(effects,"owner effect snapshot");
            Objects.requireNonNull(weather,"owner weather levels");Objects.requireNonNull(inventory,"owner inventory");
            if(inventory.container()!=0||inventory.slots().size()!=PlayerInventory.MENU_SLOTS||inventory.state()<0)
                throw new IllegalArgumentException("initial inventory must describe container 0 with 46 slots");
        }
    }

    @FunctionalInterface public interface OwnerSource {
        /** Capture the supplied services on the same owner turn; no recipe, effect or weather fallback. */
        OwnerView capture(Result acknowledged,PlayerPlacement.Join placed)throws IOException;
    }

    private final PinnedVanillaRegistrySnapshot registries;
    private final OwnerSource source;
    private final boolean signedChat;

    public PreparedJoinPresentation(PinnedVanillaRegistrySnapshot registries,OwnerSource source) {
        this(registries,source,false);
    }

    /** Enable secure chat only when the same cohort installs a verified chat owner. */
    public PreparedJoinPresentation(PinnedVanillaRegistrySnapshot registries,OwnerSource source,boolean signedChat) {
        this.registries=Objects.requireNonNull(registries);
        this.source=Objects.requireNonNull(source);
        this.signedChat=signedChat;
    }

    @Override public PreparedWorldPlay.Presentation snapshot(Result acknowledged,SavedWorldStart.Prepared saved,
            PlayerPlacement.Join placed,PlayJoinBootstrap.PlayerPosition position)throws IOException {
        var p=placed.position();
        var facing=placed.rotation();
        if(position.x()!=p.x()||position.y()!=p.y()||position.z()!=p.z()||position.yaw()!=facing.yaw()||
                position.pitch()!=facing.pitch()||position.relativeFlags()!=0)
            throw new ProtocolException("prepared join position differs from placement");
        var level=saved.joinLevelInfo(registries,acknowledged,placed);
        var owner=Objects.requireNonNull(source.capture(acknowledged,placed));
        if(owner.advertised().enforcesSecureChat()!=signedChat)
            throw new ProtocolException("prepared presentation and signed-chat owner disagree");
        var prefix=saved.prefix(registries,acknowledged,placed,owner.advertised().maxPlayers(),
                PreparedWorldPlay.VIEW_RADIUS,owner.simulationDistance(),signedChat);
        var display=PreparedJoinDisplay.freshSolo(owner.advertised(),acknowledged,placed,owner.latencyMillis());
        var commands=StockCommandTree.player(owner.permissionLevel());
        var permission=new PlayJoinBootstrap.EntityEvent(placed.entityId(),(byte)(24+owner.permissionLevel()));
        var recipes=owner.recipes();
        // The initial packet and all later mutations must come from the same book.
        // Legacy bounded presentations do not supply a full authenticated stock catalog.
        var liveBook=recipes.liveCatalog()==null?null:
                PreparedSavedRecipeBook.restoreTicketed(saved,acknowledged,placed,recipes.liveCatalog());
        if(liveBook!=null)recipes=liveBook.packets(recipes.update());
        var bootstrap=new PlayJoinBootstrap.Bootstrap(prefix,recipes.update(),permission,commands,
                recipes.settings(),recipes.book(),position,display.serverData());
        var tick=owner.ticking();
        var center=placed.chunk();
        var tail=new PlayPreChunkJoin(display.others(),display.self(),level.border(),level.time(),
                level.defaultSpawn(),joiningWeather(owner.weather()),new PlayLevelInfoPackets.TickingState(tick.rate(),tick.frozen()),
                tick.stepsRemaining(),new PlayWorldPackets.ChunkCenter(center.x(),center.z()),owner.effects().active(),
                owner.effects().post(),owner.inventory());
        return new PreparedWorldPlay.Presentation(bootstrap,tail,owner.initialState(),liveBook);
    }

    static List<PlayLevelInfoPackets.GameEvent> joiningWeather(PreparedOverworldEnvironment.Levels weather) {
        if(!weather.raining())return List.of();
        return List.of(new PlayLevelInfoPackets.GameEvent(1,0),new PlayLevelInfoPackets.GameEvent(7,weather.rainLevel()),
                new PlayLevelInfoPackets.GameEvent(8,weather.thunderLevel()));
    }
}
