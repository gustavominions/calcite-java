package calcite.runtime;

import calcite.test.StandaloneSkip;
import calcite.game.PlayerEffects;
import calcite.game.PlayerInventory;
import calcite.wire.*;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.NbtCodec.*;
import calcite.world.PreparedOverworldEnvironment;
import calcite.world.SavedWorldStart;
import calcite.world.SavedWorldStartTest;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class PreparedLearnedJoinRecipesTest {
    private static final List<String> ORDER = List.of("login","change_difficulty","player_abilities","set_held_slot",
            "update_recipes","entity_event","commands","recipe_book_settings","recipe_book_add","player_position","server_data");

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            StandaloneSkip.missing("local registry, recipe property, stonecutter, update, catalog and saved-book exports");
            return;
        }
        if (args.length != 6) throw new IllegalArgumentException("need registry, properties, cuts, update, catalog and saved witness");
        var registry = PinnedVanillaRegistrySnapshot.load(Path.of(args[0]));
        var properties = PinnedStockRecipeProperties.load(Path.of(args[1]),registry);
        var cuts = PinnedStockStonecutter.load(Path.of(args[2]));
        var stock = PinnedStockRecipeUpdate.compose(properties,cuts);
        var catalog = PinnedStockRecipeBook.load(Path.of(args[4]));
        var update = Files.readAllBytes(Path.of(args[3]));
        var nativeBook = new HashMap<String,byte[]>();
        try (var fresh = Objects.requireNonNull(PreparedLearnedJoinRecipesTest.class.getResourceAsStream(
                "/calcite/wire/saved-empty-recipe-book-779.tsv"))) {
            fixture(nativeBook,fresh.readAllBytes());
        }
        byte[] savedFixture = Files.readAllBytes(Path.of(args[5]));
        equal("87cd745607be1acad8ee458212a8850b0255a2d1ae543f6a6af00c036b75c698",
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(savedFixture)));
        fixture(nativeBook,savedFixture);

        var cases = new LinkedHashMap<String,CompoundTag>();
        for (String label : List.of("fresh","tabs","special-only","mixed"))
            cases.put(label,(CompoundTag) NbtCodec.readNetwork(nativeBook.get(label+"-saved")));
        var empty = new ListTag(0,List.of());
        var known = new ListTag(8,List.of(new StringTag("minecraft:stick")));
        var unknown = new ListTag(8,List.of(new StringTag("minecraft:stick"),new StringTag("minecraft:no_such_recipe")));
        cases.put("unknown-known",player(Map.of("recipes",unknown,"toBeDisplayed",empty)));
        cases.put("unknown-highlight",player(Map.of("recipes",known,"toBeDisplayed",unknown)));
        cases.put("missing-list",player(Map.of("recipes",known)));
        cases.put("invalid-flag",player(Map.of("recipes",known,"toBeDisplayed",empty,"isGuiOpen",new StringTag("true"))));
        cases.put("absent-book",new CompoundTag(Map.of()));
        cases.put("previous-absent-book",new CompoundTag(Map.of()));
        cases.put("unsaved",null);

        var root = Files.createTempDirectory("calcite-saved-recipe-join");
        try {
            SavedWorldStartTest.setUp(root);
            var store = new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            var pose = new SavedPlayerPosition.Position(8.5,64,8.5);
            var rotation = new SavedPlayerPosition.Rotation(31,-9);
            int index = 0;
            for (var entry : cases.entrySet()) {
                var data = entry.getValue();
                var id = new UUID(91,++index);
                if (data != null) store.save(id,PlayerSaveFiles.withPose(data,"minecraft:overworld",pose,rotation));
                if (entry.getKey().equals("previous-absent-book")) {
                    var folder = root.resolve("players/data");
                    Files.move(folder.resolve(id+".dat"),folder.resolve(id+".dat_old"));
                }
            }
            try (var world = SavedWorldStart.open(root)) {
                index = 0;
                for (String label : cases.keySet()) {
                    var result = admission(new UUID(91,++index));
                    var saved = world.prepare(result);
                    var placement = saved.begin(result,()->17);
                    equal(PlayerPlacement.State.READY,placement.tick());
                    var placed = placement.commit(()->701);
                    var fresh = PreparedFreshRecipeBook.fromNoFiles(stock,catalog,saved,result,placed);
                    if (label.equals("unsaved")) {
                        var detached = fresh.orElseThrow();
                        bytes(nativeBook.get("fresh-saved"),NbtCodec.writeNetwork(detached.playerData()),label+" saved tag");
                        bytes(update,PlayRecipePackets.writeUpdate(detached.packets().update()),label+" detached update");
                        bytes(nativeBook.get("fresh-settings"),PlayRecipePackets.writeBookSettings(detached.packets().settings()),
                                label+" detached settings");
                        bytes(nativeBook.get("fresh-add"),PlayRecipePackets.writeBookAdd(detached.packets().book()),
                                label+" detached book");
                        rejects(()->PreparedFreshRecipeBook.fromNoFiles(stock,catalog,saved,
                                admission(new UUID(92,1)),placed),"belongs to another profile");
                        var forged = new PlayerPlacement.Join(placed.player(),placed.entityId(),placed.dimension(),placed.position(),
                                placed.rotation(),placed.mode(),placed.previousMode(),placed.selectedSlot(),
                                placed.abilities(),placed.mayBuild(),placed.savedData());
                        rejects(()->PreparedFreshRecipeBook.fromNoFiles(stock,catalog,saved,result,forged),"committed placement");
                    } else {
                        equal(Optional.empty(),fresh);
                    }
                    var pos = placed.position();
                    var face = placed.rotation();
                    var position = new PlayJoinBootstrap.PlayerPosition(1,pos.x(),pos.y(),pos.z(),0,0,0,face.yaw(),face.pitch(),0);
                    var presentation = new PreparedJoinPresentation(registry,(bound,join)->{
                        var recipes = PreparedJoinPresentation.Recipes.fromPinnedSavedBook(stock,catalog,saved,bound,join)
                                .orElseThrow(()->new ProtocolException("saved recipe book is unavailable"));
                        var noItem = PlayLevelInfoPackets.Stack.empty();
                        var content = new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(PlayerInventory.MENU_SLOTS,noItem),noItem);
                        var effects = PlayerEffectPresentation.capture(PlayerEffects.read(join.savedData()),List.of(),false,false);
                        return new PreparedJoinPresentation.OwnerView(new WireServer.Status(1,0,"Recipe fixture"),0,6,0,
                                new TickRate().snapshot(),recipes,effects,new PreparedOverworldEnvironment.Levels(0,0,0,0),content);
                    });
                    if (!nativeBook.containsKey(label+"-add")) {
                        rejects(()->presentation.snapshot(result,saved,placed,position),"saved recipe book is unavailable");
                        continue;
                    }
                    var bodies = presentation.snapshot(result,saved,placed,position).bootstrap().encode();
                    var names = new ArrayList<String>();
                    for (byte[] body : bodies)
                        names.add(PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,
                                new PacketReader(body).varInt()));
                    equal(ORDER,names);
                    bytes(update,bodies.get(4),label+" update");
                    bytes(nativeBook.get(label+"-settings"),bodies.get(7),label+" settings");
                    bytes(nativeBook.get(label+"-add"),bodies.get(8),label+" book");
                    if (label.equals("mixed")) {
                        rejects(()->PreparedJoinPresentation.Recipes.fromPinnedSavedBook(stock,catalog,saved,
                                admission(new UUID(92,1)),placed),"belongs to another profile");
                        var forged = new PlayerPlacement.Join(placed.player(),placed.entityId(),placed.dimension(),placed.position(),
                                placed.rotation(),placed.mode(),placed.previousMode(),placed.selectedSlot(),
                                placed.abilities(),placed.mayBuild(),cases.get("fresh"));
                        rejects(()->PreparedJoinPresentation.Recipes.fromPinnedSavedBook(stock,catalog,saved,result,forged),
                                "committed placement");
                    }
                }
            }
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        PreparedFreshRecipeContinuityFixture.exercise(registry,properties,cuts,catalog,update,nativeBook.get("fresh-settings"),
                nativeBook.get("fresh-add"),nativeBook.get("fresh-saved"));
        System.out.println("Prepared saved recipe join: four native saved sequences and detached fresh native NBT/packets matched; seven invalid saves and wrong bindings refused");
    }

    private static Result admission(UUID player) {
        var profile = new LoginPackets.Profile(player,"RecipeFixture",List.of());
        var options = new ConfigurationPackets.ClientInformation("pt_br",(byte)2,ConfigurationPackets.ChatVisibility.FULL,
                true,64,ConfigurationPackets.MainHand.RIGHT,false,false,ConfigurationPackets.ParticleStatus.ALL);
        return new Result(profile,options,Optional.empty(),true);
    }

    private static void fixture(Map<String,byte[]> expected,byte[] input) {
        for (String line : new String(input,StandardCharsets.US_ASCII).lines().toList()) {
            var fields = line.split("\t");
            expected.put(fields[0],HexFormat.of().parseHex(fields[1]));
        }
    }

    private static CompoundTag player(Map<String,Tag> book) {
        return new CompoundTag(Map.of("recipeBook",new CompoundTag(book)));
    }

    @FunctionalInterface private interface Action { void run() throws IOException; }
    private static void rejects(Action action,String reason) throws IOException {
        try {
            action.run();
            throw new AssertionError("unexpected prepared recipe acceptance");
        } catch (ProtocolException refused) {
            if (!refused.getMessage().contains(reason)) throw refused;
        }
    }

    private static void equal(Object expected,Object observed) {
        if (!Objects.equals(expected,observed)) throw new AssertionError("expected " + expected + ", got " + observed);
    }

    private static void bytes(byte[] expected,byte[] observed,String label) {
        if (!Arrays.equals(expected,observed)) throw new AssertionError(label + " differs from original");
    }
}
