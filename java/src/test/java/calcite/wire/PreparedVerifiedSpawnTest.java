package calcite.wire;

import calcite.game.Vec3;
import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.PreparedWorldPlay;
import calcite.runtime.SavedPlayerPosition;
import calcite.runtime.SavedPlayerPosition.Position;
import calcite.runtime.SavedPlayerPosition.Rotation;
import calcite.wire.ConfigurationPackets.ClientInformation;
import calcite.wire.LoginConfigurationSession.PreparedScope;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.LoginConfigurationSession.VerifiedFinish;
import calcite.wire.LoginConfigurationSession.VerifiedPlay;
import calcite.wire.LoginConfigurationSession.VerifiedPreparation;
import calcite.wire.LoginConfigurationSession.VerifiedPreparedSpawn;
import calcite.wire.LoginConfigurationSession.VerifiedSpawnPreparation;
import calcite.world.PreparedWorldLifecycleTest;
import calcite.world.SavedWorldStart;
import calcite.world.SavedWorldStartTest;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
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
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Drives the internal post-verifier scope with in-memory framing, not authentication. */
public final class PreparedVerifiedSpawnTest {
    private static final UUID ID = new UUID(501, 827);
    private static final LoginPackets.Profile PROFILE = new LoginPackets.Profile(ID,"PreparedVerified",List.of());
    private static final Result BEFORE = new Result(PROFILE,ClientInformation.defaults(),Optional.empty(),true);
    private static final Result AFTER = new Result(PROFILE,new ClientInformation("pt_br",(byte) 4,
            ConfigurationPackets.ChatVisibility.FULL,true,64,ConfigurationPackets.MainHand.RIGHT,
            true,true,ConfigurationPackets.ParticleStatus.ALL),Optional.of("prepared-fixture"),true);
    private static final Position MOVED = new Position(8.375,64,8.625);
    private static final Rotation LOOK = new Rotation(31,-9);
    private static final TcpFrameCodec FRAMES = TcpFrameCodec.uncompressed();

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
            exercisePlay(world,registries,true);
            expect(before,HexFormat.of().formatHex(Files.readAllBytes(save)));
            exercisePlay(world,registries,false);
            expect(before,HexFormat.of().formatHex(Files.readAllBytes(save.resolveSibling(ID + ".dat_old"))));
            var saved = SavedPlayerPosition.read(players.load(ID).orElseThrow().data());
            expect(Optional.of(MOVED),saved.position());
            expect(Optional.of(LOOK),saved.rotation());
            verifyClientOptions(world,registries);
            System.out.println("Prepared verified scope: 22-body prelude, one writer, owner cancellation, clean drain and reopen");
        } finally {
            try(var paths = Files.walk(world)) {
                for(var p:paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
    }

    private static void exercisePlay(Path path,PinnedVanillaRegistrySnapshot registry,boolean outputFails)throws Exception {
        var active = new AtomicReference<PreparedWorldPlay>();
        var allocated = new AtomicInteger();
        var pipe = new FramedPeer(outputFails);
        try(var world = SavedWorldStart.openWithPlayerPoseContinuity(path);
                var storage = Executors.newSingleThreadExecutor();var reader = Executors.newSingleThreadExecutor()) {
            var setup = PreparedWorldPlay.verifiedPreparation(receipt -> storageResult(storage.submit(() ->
                    PreparedWorldPlay.prepare(world,receipt.result(),()->17,()->700+allocated.incrementAndGet(),
                            (result,saved,joined,pos)->PreparedWorldLifecycleTest.presentation(world,result,saved,joined,pos,registry,false)))),
                    active::set);
            var running = reader.submit(()->{
                try(var scope = new PreparedScope(checkSingleUse(setup))) {
                    scope.prepare(BEFORE);
                    completePlay(scope,pipe,registry!=null);
                    return null;
                }
            });
            try {
                long deadline = System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
                while(pipe.waiting.availablePermits()==0&&!running.isDone()&&System.nanoTime()<deadline) {
                    var owner=active.get();
                    if(owner!=null) owner.tick(0);
                    Thread.sleep(1);
                }
                if(running.isDone()) running.get();
                pipe.reading();
                var owner=Objects.requireNonNull(active.get());
                expect(1,allocated.get());
                var prelude=List.copyOf(pipe.bodies.subList(0,22));
                checkJoin(prelude);
                var warp=PlayJoinBootstrap.readPosition(prelude.get(9));
                pipe.send(new PlayMovementPackets.TeleportAccepted(warp.teleportId(),warp.x(),warp.y(),warp.z(),warp.yaw(),warp.pitch()));
                pipe.send(new PlayMovementPackets.PlayerLoaded());
                owner.tick(50);
                await(pipe.writerWaiting);
                pipe.send(new PlayMovementPackets.PositionRotation(MOVED.x(),MOVED.y(),MOVED.z(),LOOK.yaw(),LOOK.pitch(),1));
                pipe.send(new PlayMovementPackets.TickEnd());
                owner.tick(100);
                expect(new Vec3(MOVED.x(),MOVED.y(),MOVED.z()),owner.snapshot().orElseThrow().position());
                owner.close();
                expect(false,running.isDone());
                refuses(owner::flush,"did not finish draining");
            } finally {
                if(active.get()!=null) active.get().close();
                pipe.releaseWriter.countDown();
            }
            if(outputFails) {
                try { running.get(5,TimeUnit.SECONDS);throw new AssertionError("writer failure was lost"); }
                catch(ExecutionException failure) { expect("fixture output failed",failure.getCause().getMessage()); }
                refuses(active.get()::flush,"did not finish draining");
                expect(24,pipe.bodies.size());
            } else {
                running.get(5,TimeUnit.SECONDS);
                expect(25,pipe.bodies.size());
                expect(1,PlayWorldPackets.readBatchFinish(pipe.bodies.get(24)));
                storageResult(storage.submit(()->{active.get().flush();return null;}));
            }
            expect(1,pipe.stops.get());
            PlayWorldPackets.readBatchStart(pipe.bodies.get(22));
            expect("level_chunk_with_light",name(pipe.bodies.get(23)));
            Thread initial=pipe.writers.getFirst(),writer=pipe.writers.get(22);
            expect(false,initial==writer);
            expect(true,writer.isVirtual());
            expect(true,pipe.writers.subList(0,22).stream().allMatch(t->t==initial));
            expect(true,pipe.writers.subList(22,pipe.writers.size()).stream().allMatch(t->t==writer));
        }
    }

    private static void verifyClientOptions(Path path,PinnedVanillaRegistrySnapshot registry)throws Exception {
        var id=UUID.fromString("01234567-89ab-cdef-fedc-ba9876543210");
        var profile=new LoginPackets.Profile(id,"OptionsFixture",List.of());
        var before=new Result(profile,ClientInformation.defaults(),Optional.empty(),true);
        var after=new Result(profile,ConfigurationPackets.readClientInformation(clientOptionsBody("c initial")),
                Optional.empty(),true);
        var save=new PlayerSaveFiles(path.resolve("players/data"),Clock.systemUTC());
        save.save(id,PlayerSaveFiles.withPose(null,"minecraft:overworld",new Position(8.5,64,8.5),new Rotation(90,0)));
        byte[] options=clientOptionsBody("r near");
        for(boolean enabled:new boolean[]{false,true}) {
            var active=new AtomicReference<PreparedWorldPlay>();
            var pipe=new FramedPeer(false);
            pipe.releaseWriter.countDown();
            try(var world=SavedWorldStart.openWithPlayerPoseContinuity(path);
                    var reader=Executors.newSingleThreadExecutor()) {
                PreparedWorldPlay.VerifiedOwner factory=receipt->{
                    expect(true,receipt.result()==before);
                    return PreparedWorldPlay.prepare(world,receipt.result(),()->17,()->301,
                            (result,saved,joined,pos)->{
                                expect(true,result==after);
                                return PreparedWorldLifecycleTest.presentation(world,result,saved,joined,pos,registry,false);
                            });
                };
                var setup=enabled?PreparedWorldPlay.verifiedPreparationWithClientOptions(factory,active::set)
                        :PreparedWorldPlay.verifiedPreparation(factory,active::set);
                refuses(()->setup.prepare(before),"verifier-bound");
                var running=reader.submit(()->{
                    runPostVerifierFixture(setup,before,after,pipe.input,pipe.output,pipe::stopReading,registry!=null);
                    return null;
                });
                try {
                    long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
                    while(pipe.waiting.availablePermits()==0&&!running.isDone()&&System.nanoTime()<deadline) {
                        var owner=active.get();
                        if(owner!=null)owner.tick(0);
                        Thread.sleep(1);
                    }
                    if(running.isDone())running.get();
                    pipe.reading();
                    var owner=Objects.requireNonNull(active.get());
                    var warp=PlayJoinBootstrap.readPosition(pipe.bodies.get(9));
                    pipe.send(new PlayMovementPackets.TeleportAccepted(warp.teleportId(),
                            warp.x(),warp.y(),warp.z(),warp.yaw(),warp.pitch()));
                    pipe.send(new PlayMovementPackets.PlayerLoaded());
                    owner.tick(50);
                    await(pipe.writerWaiting);
                    pipe.send(options);
                    owner.tick(100);
                    if(enabled) {
                        pipe.send(options);
                        pipe.send(new PlayMovementPackets.TickEnd());
                        owner.tick(150);
                        expect(true,owner.snapshot().orElseThrow().loaded());
                    }
                }finally{
                    if(active.get()!=null)active.get().close();
                }
                if(!enabled) {
                    try{running.get(5,TimeUnit.SECONDS);throw new AssertionError("default settings route was enabled");}
                    catch(ExecutionException failed){
                        if(!(failed.getCause() instanceof ProtocolException packet)||
                                !packet.getMessage().equals("unsupported Play transcript packet 14"))throw failed;
                    }
                    expect(25,pipe.bodies.size());
                    continue;
                }
                running.get(5,TimeUnit.SECONDS);
                var hex=HexFormat.of();
                expect(List.of(hex.formatHex(clientOptionsBody("h near")),hex.formatHex(clientOptionsBody("m near"))),
                        pipe.bodies.subList(25,pipe.bodies.size()).stream().map(hex::formatHex).toList());
                expect(true,pipe.writers.subList(22,pipe.writers.size()).stream().allMatch(t->t==pipe.writers.get(22)));
            }
        }
    }

    private static byte[] clientOptionsBody(String label)throws IOException {
        try(var source=Objects.requireNonNull(PreparedVerifiedSpawnTest.class.getResourceAsStream(
                "/calcite/wire/client-information-779.txt"))){
            String line=new String(source.readAllBytes(),StandardCharsets.UTF_8).lines()
                    .filter(row->row.startsWith(label+" ")).findFirst().orElseThrow();
            return HexFormat.of().parseHex(line.substring(label.length()+1));
        }
    }

    private static VerifiedSpawnPreparation checkSingleUse(VerifiedSpawnPreparation setup) {
        return new VerifiedSpawnPreparation() {
            @Override protected VerifiedPreparedSpawn prepareVerified(VerifiedPreparation receipt)throws IOException {
                var owner=setup.prepareVerified(receipt);
                return new VerifiedPreparedSpawn() {
                    @Override public PlayJoinBootstrap.Bootstrap admit(VerifiedFinish finish)throws IOException {
                        return owner.admit(finish);
                    }
                    @Override public Optional<PlayPreChunkJoin> preChunkTail(VerifiedFinish finish)throws IOException {
                        return owner.preChunkTail(finish);
                    }
                    @Override public void runPlay(VerifiedPlay peer)throws IOException {
                        try { owner.runPlay(peer); }
                        finally { refuses(()->owner.runPlay(peer),"verified Play already used"); }
                    }
                    @Override public void close()throws IOException { owner.close(); }
                };
            }
        };
    }

    private static void completePlay(PreparedScope scope,FramedPeer pipe,boolean pinned)throws IOException {
        completePlay(scope,pipe.input,pipe.output,AFTER,pipe::stopReading,pinned);
    }

    /** Test-only access to the ordinary post-verifier phase; this never runs login. */
    public static void runPostVerifierFixture(VerifiedSpawnPreparation setup,Result before,Result after,
            InputStream input,OutputStream output,LoginConfigurationSession.StopPlayRead stop,boolean pinned)throws IOException {
        try(var scope=new PreparedScope(setup)) {
            scope.prepare(before);
            completePlay(scope,input,output,after,stop,pinned);
        }
    }

    private static void completePlay(PreparedScope scope,InputStream input,OutputStream output,Result after,
            LoginConfigurationSession.StopPlayRead stop,boolean pinned)throws IOException {
        try {
            var session=LoginConfigurationSession.class;
            var channel=Class.forName(session.getName()+"$Channel");
            var constructor=channel.getDeclaredConstructor(InputStream.class,OutputStream.class);
            var method=PreparedScope.class.getDeclaredMethod("completePlay",channel,Result.class,
                    LoginConfigurationSession.PlayPrefixSource.class,LoginConfigurationSession.PlayConversation.class,
                    LoginConfigurationSession.StopPlayRead.class,boolean.class,boolean.class);
            expect(true,Modifier.isPrivate(method.getModifiers()));
            expect(true,Modifier.isPrivate(channel.getModifiers()));
            constructor.setAccessible(true);
            method.setAccessible(true);
            method.invoke(scope,constructor.newInstance(input,output),after,null,null,stop,true,pinned);
        }catch(InvocationTargetException failed) {
            if(failed.getCause() instanceof IOException io)throw io;
            throw new AssertionError(failed.getCause());
        }catch(ReflectiveOperationException failed) {
            throw new AssertionError(failed);
        }
    }

    private static final class FramedPeer {
        private static final byte[] END = {};
        final Semaphore waiting = new Semaphore(0);
        final CountDownLatch writerWaiting=new CountDownLatch(1),releaseWriter=new CountDownLatch(1);
        final AtomicInteger stops=new AtomicInteger();
        final List<byte[]> bodies=new CopyOnWriteArrayList<>();
        final List<Thread> writers=new CopyOnWriteArrayList<>();
        final LinkedBlockingQueue<byte[]> inbound=new LinkedBlockingQueue<>();
        final InputStream input=new InputStream() {
            private ByteArrayInputStream frame=new ByteArrayInputStream(END);
            private boolean ended;
            @Override public int read()throws IOException {
                if(ended)return -1;
                if(frame.available()==0) {
                    if(bodies.size()<22)throw new IOException("Play read before the completed prelude");
                    waiting.release();
                    try {
                        byte[] next=inbound.take();
                        if(next==END){ended=true;return -1;}
                        frame=new ByteArrayInputStream(next);
                    }catch(InterruptedException stop) {
                        Thread.currentThread().interrupt();throw new IOException("fixture reader interrupted",stop);
                    }
                }
                return frame.read();
            }
        };
        final OutputStream output;

        FramedPeer(boolean outputFails) {
            output=new OutputStream() {
                private final ByteArrayOutputStream frame=new ByteArrayOutputStream();
                @Override public void write(int value){frame.write(value);}
                @Override public void write(byte[] data,int from,int length){frame.write(data,from,length);}
                @Override public void flush()throws IOException {
                    if(bodies.size()==24) {
                        writerWaiting.countDown();
                        await(releaseWriter);
                        if(outputFails)throw new IOException("fixture output failed");
                    }
                    writers.add(Thread.currentThread());
                    bodies.add(FRAMES.read(new ByteArrayInputStream(frame.toByteArray())));
                    frame.reset();
                }
            };
        }

        void stopReading(){stops.incrementAndGet();inbound.add(END);}
        void reading()throws InterruptedException{expect(true,waiting.tryAcquire(5,TimeUnit.SECONDS));}
        void send(PlayMovementPackets.Inbound body)throws IOException,InterruptedException {
            send(PlayMovementPackets.write(body));
        }
        void send(byte[] body)throws IOException,InterruptedException {
            var bytes=new ByteArrayOutputStream();
            FRAMES.write(bytes,body);
            inbound.add(bytes.toByteArray());
            reading();
        }
    }

    private static void await(CountDownLatch gate)throws IOException {
        try {
            if(!gate.await(5,TimeUnit.SECONDS))throw new IOException("fixture gate timed out");
        }catch(InterruptedException stop) {
            Thread.currentThread().interrupt();throw new IOException("fixture interrupted",stop);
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
            try(var scope = new PreparedScope(setup)) {
                var prep = reader.submit(()->{scope.prepare(BEFORE);return null;});
                stepUntil(active,prep);
                prep.get(5,TimeUnit.SECONDS);
                expect(1,reserved.get());
                expect(0,allocated.get());
                refuses(()->world.reservePlayer(BEFORE),"still in progress");
                var spawn = scope.handle();
                refuses(()->spawn.preChunkTail(BEFORE),"acknowledged options");
                if(ack) {
                    var other = new LoginPackets.Profile(new UUID(501,828),PROFILE.name(),List.of());
                    var stale = new Result(other,AFTER.clientInformation(),AFTER.clientBrand(),true);
                    refuses(()->spawn.admit(stale),"different verified preparation");
                    var finish = reader.submit(()->spawn.admit(AFTER));
                    stepUntil(active,finish);
                    var bootstrap = finish.get(5,TimeUnit.SECONDS);
                    expect(1,allocated.get());
                    expect(701,bootstrap.prefix().login().entityId());
                    refuses(()->spawn.admit(AFTER),"different verified preparation");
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
        for(var packet:bodies) names.add(name(packet));
        expect(List.of("login","change_difficulty","player_abilities","set_held_slot","update_recipes",
                "entity_event","commands","recipe_book_settings","recipe_book_add","player_position","server_data",
                "player_info_update","player_info_update","initialize_border","set_time","set_default_spawn_position",
                "game_event","ticking_state","ticking_step","set_chunk_cache_center","post_effects","container_set_content"),names);
        try(var fixture=Objects.requireNonNull(PreparedVerifiedSpawnTest.class.getResourceAsStream("/wire/prepared-join-level-info-779.hex"))){
            var pinned=new String(fixture.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
            expect(pinned,List.of(14,15,19).stream().map(i->HexFormat.of().formatHex(bodies.get(i))).toList());
        }
    }

    private static String name(byte[] packet)throws IOException {
        return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,
                new PacketReader(packet).varInt());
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
