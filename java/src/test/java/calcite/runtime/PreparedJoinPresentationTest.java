package calcite.runtime;

import calcite.game.PlayerEffects;
import calcite.game.PlayerInventory;
import calcite.wire.ConfigurationPackets;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.LoginPackets;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.*;
import calcite.wire.PacketReader;
import calcite.wire.PacketRegistry;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayJoinBootstrap;
import calcite.wire.PlayJoinPackets;
import calcite.wire.PlayLevelInfoPackets;
import calcite.wire.PlayMobEffectPackets;
import calcite.wire.PlayRecipeBookPackets;
import calcite.wire.PlayRecipePackets;
import calcite.wire.PlayerEffectPresentation;
import calcite.wire.ProtocolException;
import calcite.wire.StatusIcon;
import calcite.wire.StockRecipeUpdate;
import calcite.wire.WireServer;
import calcite.world.PreparedOverworldEnvironment.Levels;
import calcite.world.SavedWorldStart;
import calcite.world.SavedWorldStartTest;
import calcite.world.StockItemData;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class PreparedJoinPresentationTest {
    private static final HexFormat HEX=HexFormat.of();
    private static final UUID ID=new UUID(501,827);
    private static final Levels RAIN=new Levels(.63f,.58f,.4f,.32f);
    private static final PlayLevelInfoPackets.Stack EMPTY=PlayLevelInfoPackets.Stack.empty();

    public static void main(String[] args)throws Exception {
        expect(lines("/wire/prepared-join-weather-779.txt"),List.of(weather("dry",new Levels(.15f,.1f,.7f,.4f)),
                weather("edge",new Levels(.2f,.1f,.7f,.4f)),weather("rain",RAIN)));
        var advertised=advertised();
        var tick=new TickRate();
        tick.setRate(37.5f);tick.setFrozen(true);tick.step(4);tick.tick();
        var recipes=recipes();
        var inventory=new PlayLevelInfoPackets.Content(0,1,Collections.nCopies(PlayerInventory.MENU_SLOTS,EMPTY),EMPTY);
        var effects=PlayerEffectPresentation.capture(PlayerEffects.read(savedPlayer()),List.of("minecraft:invert"),false,false);
        refuses(()->new PreparedJoinPresentation.OwnerView(advertised,1,6,37,tick.snapshot(),null,effects,RAIN,inventory),
                NullPointerException.class,"owner recipe snapshot");
        refuses(()->new PreparedJoinPresentation.OwnerView(advertised,1,6,37,tick.snapshot(),recipes,null,RAIN,inventory),
                NullPointerException.class,"owner effect snapshot");
        refuses(()->new PreparedJoinPresentation.Recipes(recipes.update(),recipes.settings(),
                new PlayRecipePackets.BookAdd(recipes.book().entries(),false)),IllegalArgumentException.class,"must replace");
        refuses(()->new PreparedJoinPresentation.OwnerView(advertised,1,6,37,tick.snapshot(),recipes,effects,RAIN,
                        new PlayLevelInfoPackets.Content(1,0,inventory.slots(),EMPTY)),
                IllegalArgumentException.class,"must describe container 0");
        String export=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(export==null) {
            System.out.println("Prepared join: weather bytes and missing-input refusals; set CALCITE_TEST_REGISTRY_SNAPSHOT for composition");
            System.out.println("ok");
            return;
        }
        Path root=Files.createTempDirectory("calcite-join-presentation");
        try {
            SavedWorldStartTest.setUp(root);
            compose(root,PinnedVanillaRegistrySnapshot.load(Path.of(export)),advertised,tick.snapshot(),recipes);
        }finally{
            try(var paths=Files.walk(root)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}
        }
        System.out.println("Prepared join: complete supplied presentation fixture, stock packets and weather matched; no transport");
    }

    private static void compose(Path root,PinnedVanillaRegistrySnapshot registry,WireServer.Status advertised,
                                TickRate.Snapshot ticking,PreparedJoinPresentation.Recipes recipes)throws Exception {
        var players=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        players.save(ID,PlayerSaveFiles.withPose(savedPlayer(),"minecraft:overworld",
                new SavedPlayerPosition.Position(8.5,64,8.5),new SavedPlayerPosition.Rotation(31,-9)));
        var result=new Result(new LoginPackets.Profile(ID,"PreparedPlayer",List.of(new LoginPackets.Property("textures","fixture","sample"))),
                new ConfigurationPackets.ClientInformation("pt_br",(byte)2,ConfigurationPackets.ChatVisibility.FULL,
                        true,64,ConfigurationPackets.MainHand.RIGHT,false,false,ConfigurationPackets.ParticleStatus.ALL),Optional.empty(),true);
        try(var world=SavedWorldStart.open(root)) {
            var saved=world.prepare(result);
            var placement=saved.begin(result,()->17);
            expect(PlayerPlacement.State.READY,placement.tick());
            var placed=placement.commit(()->717);
            var position=new PlayJoinBootstrap.PlayerPosition(1,8.5,64,8.5,0,0,0,31,-9,0);
            int[] captures={0};
            var compose=new PreparedJoinPresentation(registry,(ack,join)->{
                expect(true,ack==result&&join==placed);
                captures[0]++;
                var data=placed.savedData();
                var effects=PlayerEffectPresentation.capture(PlayerEffects.read(data),
                        PlayerEffectPresentation.readSavedPostIds(data.children().get("post_effects")),false,false);
                var stock=StockPlayerSlots.restore(data);
                var menu=new ArrayList<PlayLevelInfoPackets.Stack>();
                for(int slot=0;slot<PlayerInventory.MENU_SLOTS;slot++) {
                    var item=stock.menuSlot(slot);
                    menu.add(item==null?EMPTY:new PlayLevelInfoPackets.Stack(item.count(),item.item()));
                }
                return new PreparedJoinPresentation.OwnerView(advertised,1,6,37,ticking,recipes,effects,RAIN,
                        new PlayLevelInfoPackets.Content(0,1,menu,EMPTY));
            });
            var packets=compose.snapshot(result,saved,placed,position);
            expect(1,captures[0]);
            expect(1,packets.bootstrap().prefix().login().maxPlayers());
            expect(6,packets.bootstrap().prefix().login().simulationDistance());
            expect(3,packets.bootstrap().prefix().heldSlot());
            expect(new PlayJoinBootstrap.EntityEvent(717,(byte)25),packets.bootstrap().permissions());
            expect(world.worldSpawn(),packets.tail().spawn());
            expect(12345L,packets.tail().time().gameTime());
            expect(new PlayLevelInfoPackets.TickingState(37.5f,true),packets.tail().ticking());
            expect(3,packets.tail().steps());
            var bodies=new ArrayList<>(packets.bootstrap().encode());
            bodies.addAll(packets.tail().encode(result.profile(),placed.entityId()));
            expect(List.of("login","change_difficulty","player_abilities","set_held_slot","update_recipes",
                    "entity_event","commands","recipe_book_settings","recipe_book_add","player_position","server_data",
                    "player_info_update","player_info_update","initialize_border","set_time","set_default_spawn_position",
                    "game_event","game_event","game_event","game_event","ticking_state","ticking_step","set_chunk_cache_center",
                    "update_mob_effect","post_effects","container_set_content"),names(bodies));
            var display=lines("/wire/prepared-join-display-779.hex");
            expect(display.subList(0,3),bodies.subList(10,13).stream().map(HEX::formatHex).toList());
            expect(lines("/wire/stock-command-tree-779.hex").get(1),HEX.formatHex(bodies.get(6)));
            expect(recipeLine("a before_seen "),HEX.formatHex(bodies.get(8)));
            expect(PlayRecipePackets.writeUpdate(recipes.update()),bodies.get(4));
            expect(new PlayMobEffectPackets.Update(717,9,0,50,6),PlayMobEffectPackets.readUpdate(bodies.get(23)));
            expect(List.of("minecraft:invert"),PlayLevelInfoPackets.readPostEffects(bodies.get(24)));
            expect(new PlayLevelInfoPackets.Stack(3,StockItemData.id("minecraft:stone")),
                    PlayLevelInfoPackets.readContent(bodies.get(25)).slots().get(39));

            var wrong=new PlayJoinBootstrap.PlayerPosition(1,9.5,64,8.5,0,0,0,31,-9,0);
            refuses(()->compose.snapshot(result,saved,placed,wrong),ProtocolException.class,"position differs from placement");
            expect(1,captures[0]);
        }
    }

    private static WireServer.Status advertised()throws IOException {
        var prior=PlayJoinBootstrap.readServerData(HEX.parseHex(lines("/wire/prepared-join-display-779.hex").getFirst()));
        return new WireServer.Status(1,0,"Pátio \"Calx\"",List.of(),Optional.of(StatusIcon.fromPng(prior.icon().orElseThrow())),false,"");
    }

    public static PreparedJoinPresentation.Recipes recipes()throws IOException {
        var row=new StockRecipeUpdate.Cooking(StockRecipeUpdate.Heat.SMELTING,
                new PlayRecipeBookPackets.Items(List.of(StockItemData.id("minecraft:raw_iron"))));
        var update=StockRecipeUpdate.project(List.of(row),Map.of());
        var body=HEX.parseHex(recipeLine("a before_seen "));
        var book=PlayRecipeBookPackets.readAdd(body);
        expect(true,book.replace());
        var reader=new PacketReader(body);
        reader.varInt();int entries=reader.varInt();
        var payload=new PlayRecipePackets.RegistryEntries(entries,Arrays.copyOfRange(body,reader.position(),body.length-1));
        var settings=PlayRecipePackets.readBookSettings(HEX.parseHex(recipeLine("s before_seen ")));
        return new PreparedJoinPresentation.Recipes(update,settings,new PlayRecipePackets.BookAdd(payload,true));
    }

    private static CompoundTag savedPlayer() {
        var item=new CompoundTag(Map.of("Slot",new ByteTag((byte)3),"id",new StringTag("minecraft:stone"),"count",new IntTag(3)));
        var regen=new CompoundTag(Map.of("id",new StringTag("minecraft:regeneration"),"duration",new IntTag(50)));
        return new CompoundTag(Map.of("SelectedItemSlot",new IntTag(3),"Inventory",new ListTag(10,List.of(item)),
                "active_effects",new ListTag(10,List.of(regen)),"post_effects",new ListTag(8,List.of(new StringTag("minecraft:invert")))));
    }

    private static String weather(String name,Levels levels) {
        var out=new StringBuilder(name);
        for(var event:PreparedJoinPresentation.joiningWeather(levels))out.append(' ').append(HEX.formatHex(PlayLevelInfoPackets.writeGameEvent(event)));
        return out.toString();
    }

    private static List<String> names(List<byte[]> packets)throws ProtocolException {
        var names=new ArrayList<String>();
        for(var body:packets)names.add(PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,
                new PacketReader(body).varInt()));
        return names;
    }

    private static List<String> lines(String resource)throws IOException {
        try(var in=Objects.requireNonNull(PreparedJoinPresentationTest.class.getResourceAsStream(resource))) {
            return new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
    }

    private static String recipeLine(String prefix)throws IOException {
        return lines("/calcite/wire/recipe-book-wire-779.txt").stream().filter(line->line.startsWith(prefix))
                .findFirst().orElseThrow().substring(prefix.length());
    }

    @FunctionalInterface private interface Action { void run()throws IOException; }
    private static void refuses(Action action,Class<? extends Exception> type,String reason)throws Exception {
        try{action.run();throw new AssertionError("inconsistent join inputs accepted");}
        catch(Exception refused){if(!type.isInstance(refused)||!refused.getMessage().contains(reason))throw refused;}
    }

    private static void expect(Object expected,Object actual) {
        boolean same=expected instanceof byte[] first&&actual instanceof byte[] second?Arrays.equals(first,second):Objects.equals(expected,actual);
        if(!same)throw new AssertionError("expected "+expected+", got "+actual);
    }
}
