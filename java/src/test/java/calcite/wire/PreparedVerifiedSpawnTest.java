package calcite.wire;

import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.PreparedWorldPlay;
import calcite.runtime.SavedPlayerPosition.Position;
import calcite.runtime.SavedPlayerPosition.Rotation;
import calcite.wire.ConfigurationPackets.ClientInformation;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.world.PreparedWorldLifecycleTest;
import calcite.world.SavedWorldStart;
import calcite.world.SavedWorldStartTest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Drives the internal post-verifier scope in memory, not the authentication or transport. */
public final class PreparedVerifiedSpawnTest {
    private static final UUID ID = new UUID(501, 827);
    private static final LoginPackets.Profile PROFILE = new LoginPackets.Profile(ID,"PreparedVerified",List.of());
    private static final Result BEFORE = new Result(PROFILE,ClientInformation.defaults(),Optional.empty(),true);
    private static final Result AFTER = new Result(PROFILE,new ClientInformation("pt_br",(byte) 4,
            ConfigurationPackets.ChatVisibility.FULL,true,64,ConfigurationPackets.MainHand.RIGHT,
            true,true,ConfigurationPackets.ParticleStatus.ALL),Optional.of("prepared-fixture"),true);

    public static void main(String[] args)throws Exception {
        Path world = Files.createTempDirectory("calcite-verified-preparation");
        try {
            SavedWorldStartTest.setUp(world);
            var players = new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC());
            players.save(ID,PlayerSaveFiles.withPose(null,"minecraft:overworld",new Position(8.5,64,8.5),new Rotation(90,0)));
            Path save = world.resolve("players/data/" + ID + ".dat");
            String before = HexFormat.of().formatHex(Files.readAllBytes(save));
            String asset = System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
            var registries = asset == null ? null : PinnedVanillaRegistrySnapshot.load(Path.of(asset));
            try(var opened = SavedWorldStart.openWithPlayerPoseContinuity(world)) {
                exercise(opened,registries,false);
                exercise(opened,registries,true);
            }
            expect(before,HexFormat.of().formatHex(Files.readAllBytes(save)));
            System.out.println("Prepared verified scope: direct Result refused, one reservation, final options and exact join order; no authentication or transport");
        } finally {
            try(var paths = Files.walk(world)) {
                for(var p:paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
    }

    private static void exercise(SavedWorldStart world,PinnedVanillaRegistrySnapshot registry,boolean ack)throws Exception {
        var active = new AtomicReference<PreparedWorldPlay>();
        var reserved = new AtomicInteger();
        var allocated = new AtomicInteger();
        try(var storage = Executors.newSingleThreadExecutor();var reader = Executors.newSingleThreadExecutor()) {
            var setup = PreparedWorldPlay.verifiedPreparation(verified -> {
                expect(true,verified.result()==BEFORE);
                reserved.incrementAndGet();
                return storageResult(storage.submit(() -> PreparedWorldPlay.prepare(world,verified.result(),()->17,
                        ()->700+allocated.incrementAndGet(),(connection,saved,joined,pos)->{
                            expect(true,connection==AFTER);
                            expect("pt_br",connection.clientInformation().language());
                            expect(64,connection.clientInformation().modelCustomisation());
                            expect(Optional.of("prepared-fixture"),connection.clientBrand());
                            return PreparedWorldLifecycleTest.presentation(world,connection,saved,joined,pos,registry,false);
                        })));
            },active::set);
            refuses(()->setup.prepare(BEFORE),"verifier-bound");
            expect(0,reserved.get());
            try(var scope = new LoginConfigurationSession.PreparedScope(setup)) {
                var prep = reader.submit(()->{scope.prepare(BEFORE);return null;});
                stepUntil(active,prep);
                prep.get(5,TimeUnit.SECONDS);
                expect(1,reserved.get());
                expect(0,allocated.get());
                refuses(()->world.reservePlayer(BEFORE),"still in progress");
                var spawn = scope.handle();
                refuses(()->spawn.preChunkTail(BEFORE),"acknowledged options");
                if(ack) {
                    var finish = reader.submit(()->spawn.admit(AFTER));
                    stepUntil(active,finish);
                    var bootstrap = finish.get(5,TimeUnit.SECONDS);
                    expect(1,allocated.get());
                    expect(701,bootstrap.prefix().login().entityId());
                    refuses(()->spawn.preChunkTail(BEFORE),"acknowledged options");
                    var bodies = new ArrayList<>(bootstrap.encode());
                    bodies.addAll(spawn.preChunkTail(AFTER).orElseThrow().encode(AFTER.profile(),701));
                    expect(Optional.empty(),spawn.preChunkStockInventory(AFTER));
                    checkJoin(bodies);
                }
                expect(false,active.get().playing());
            } finally {
                if(active.get()!=null) active.get().close();
            }
            try(var unused=world.reservePlayer(BEFORE)){ /* closing either handle released its only reservation */ }
        }
    }

    private static void checkJoin(List<byte[]> bodies)throws IOException{
        var names=new ArrayList<String>();
        for(var packet:bodies) names.add(PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,
                new PacketReader(packet).varInt()));
        expect(List.of("login","change_difficulty","player_abilities","set_held_slot","update_recipes",
                "entity_event","commands","recipe_book_settings","recipe_book_add","player_position","server_data",
                "player_info_update","player_info_update","initialize_border","set_time","set_default_spawn_position",
                "game_event","ticking_state","ticking_step","set_chunk_cache_center","post_effects","container_set_content"),names);
        try(var fixture=Objects.requireNonNull(PreparedVerifiedSpawnTest.class.getResourceAsStream("/wire/prepared-join-level-info-779.hex"))){
            var pinned=new String(fixture.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
            expect(pinned,List.of(14,15,19).stream().map(i->HexFormat.of().formatHex(bodies.get(i))).toList());
        }
    }

    private static void stepUntil(AtomicReference<PreparedWorldPlay> active,Future<?> waiting)throws InterruptedException{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while(!waiting.isDone()&&System.nanoTime()<deadline){
            var owner=active.get();
            if(owner!=null)owner.tick(0);
            if(!waiting.isDone())Thread.sleep(1);
        }
    }

    private static <T> T storageResult(Future<T> task)throws IOException{
        try{return task.get(5,TimeUnit.SECONDS);}
        catch(InterruptedException stop){
            Thread.currentThread().interrupt();task.cancel(true);
            throw new IOException("fixture storage interrupted",stop);
        }catch(ExecutionException|TimeoutException failed){
            task.cancel(true);throw new IOException("fixture storage failed",failed);
        }
    }

    @FunctionalInterface private interface IO { void run()throws IOException; }
    private static void refuses(IO action,String message)throws IOException{
        try{ action.run(); throw new AssertionError("unscoped action accepted"); }
        catch(IOException error){ if(!error.getMessage().contains(message))throw error; }
    }
    private static void expect(Object expected,Object actual){
        if(!Objects.equals(expected,actual))throw new AssertionError("expected "+expected+", got "+actual);
    }
}
