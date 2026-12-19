package calcite.runtime;

import calcite.wire.ConfigurationPackets;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.LoginPackets.Profile;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.PinnedStockRecipeBook;
import calcite.wire.PinnedStockRecipeProperties;
import calcite.wire.PinnedStockRecipeUpdate;
import calcite.wire.PinnedStockStonecutter;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayJoinBootstrap;
import calcite.wire.PlayMovementPackets;
import calcite.wire.PlayRecipePackets;
import calcite.world.SavedWorldStart;
import calcite.world.SavedWorldStart.Prepared.PlayerSaveOrigin;
import calcite.world.SavedWorldStartTest;
import calcite.world.PreparedWorldLifecycleTest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

final class PreparedFreshRecipeContinuityFixture {
    private static final UUID ID = new UUID(931,1);
    private static final Result ADMITTED = new Result(new Profile(ID,"FreshBookFixture",List.of()),
            new ConfigurationPackets.ClientInformation("pt_br",(byte)2,ConfigurationPackets.ChatVisibility.FULL,
                    true,64,ConfigurationPackets.MainHand.RIGHT,false,false,ConfigurationPackets.ParticleStatus.ALL),
            Optional.empty(),true);
    private static final SavedPlayerPosition.Position SPAWN = new SavedPlayerPosition.Position(8.5,64,8.5);
    private static final SavedPlayerPosition.Rotation LOOK = new SavedPlayerPosition.Rotation(91,2);

    private enum Ending { FIRST_SAVE, WRITER_FAILURE, STALE_CURRENT, STALE_PREVIOUS, CANCELLED }

    static void exercise(PinnedVanillaRegistrySnapshot registry, PinnedStockRecipeProperties properties,
            PinnedStockStonecutter cuts, PinnedStockRecipeBook catalog, byte[] update, byte[] settings,
            byte[] book, byte[] nativeTag) throws Exception {
        var stock = PinnedStockRecipeUpdate.compose(properties,cuts);
        for (var ending : Ending.values()) {
            Path root=Files.createTempDirectory("calcite-fresh-recipe-continuity");
            try {
                SavedWorldStartTest.setUp(root);
                var level=root.resolve("level.dat");
                var region=root.resolve("dimensions/minecraft/overworld/region/r.0.0.mca");
                byte[] levelBefore=Files.readAllBytes(level), regionBefore=Files.readAllBytes(region);
                run(root,registry,stock,catalog,update,settings,book,nativeTag,ending);
                bytes(levelBefore,Files.readAllBytes(level));
                bytes(regionBefore,Files.readAllBytes(region));
            } finally {
                try (var files=Files.walk(root)) {
                    for (var file : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
                }
            }
        }
        System.out.println("Fresh recipe continuity: native book, first save/rejoin, cancelled and writer-failed absence, stale-file fencing");
    }

    private static void run(Path root, PinnedVanillaRegistrySnapshot registry, PinnedStockRecipeUpdate stock,
            PinnedStockRecipeBook catalog, byte[] update, byte[] settings, byte[] book, byte[] nativeTag, Ending ending)
            throws Exception {
        var dir=root.resolve("players/data");
        var current=dir.resolve(ID+".dat");var old=dir.resolve(ID+".dat_old");
        var peer=new Peer(ending);
        try(var world=SavedWorldStart.openWithPlayerPoseContinuity(root);
                var storage=Executors.newSingleThreadExecutor();
                var runner=Executors.newSingleThreadExecutor();
                var play=storage.submit(()->PreparedWorldPlay.prepareLocalFreshRecipeBook(world,ADMITTED,()->17,()->601,
                        (source,saved,joined,position)->PreparedWorldLifecycleTest.presentation(
                                world,source,saved,joined,position,registry,false),stock,catalog)).get(6,TimeUnit.SECONDS)) {
            absent(current,old);
            var running=runner.submit(()->{play.runLocal(peer);return null;});
            try {
                pump(play,()->peer.prepared.getCount()==0);
                if(ending==Ending.CANCELLED){
                    play.close();
                    peer.ack.countDown();
                    rejects(running,"configuration admission does not match");
                    equal(null,peer.bootstrap.get());
                    absent(current,old);
                    return;
                }
                peer.ack.countDown();
                pump(play,()->peer.bootstrap.get()!=null);
                var prefix=peer.bootstrap.get().encode();
                bytes(update,prefix.get(4));bytes(settings,prefix.get(7));bytes(book,prefix.get(8));
                peer.reading();
                play.tick(0);
                var pos=peer.bootstrap.get().position();
                peer.offer(new PlayMovementPackets.TeleportAccepted(pos.teleportId(),pos.x(),pos.y(),pos.z(),pos.yaw(),pos.pitch()));
                peer.offer(new PlayMovementPackets.PlayerLoaded());
                play.tick(50);
                if(!peer.writer.await(5,TimeUnit.SECONDS))throw new IOException("fixture writer did not start");
                play.close();
                rejects(storage.submit(()->{play.flush();return null;}),"did not finish draining");
                absent(current,old);
                if(ending==Ending.STALE_CURRENT || ending==Ending.STALE_PREVIOUS){
                    new PlayerSaveFiles(dir,Clock.systemUTC()).save(ID,PlayerSaveFiles.withPose(null,"minecraft:overworld",SPAWN,LOOK));
                    if(ending==Ending.STALE_PREVIOUS)Files.move(current,old);
                }
                peer.release.countDown();
                if(ending==Ending.WRITER_FAILURE){
                    rejects(running,"fixture writer failed");
                    rejects(storage.submit(()->{play.flush();return null;}),"did not finish draining");
                    absent(current,old);
                    return;
                }
                running.get(6,TimeUnit.SECONDS);
                if(ending==Ending.STALE_CURRENT || ending==Ending.STALE_PREVIOUS){
                    var changed=ending==Ending.STALE_CURRENT?current:old;
                    byte[] before=Files.readAllBytes(changed);
                    rejects(storage.submit(()->{play.flush();return null;}),"player data changed");
                    bytes(before,Files.readAllBytes(changed));
                    equal(false,Files.exists(ending==Ending.STALE_CURRENT?old:current));
                    return;
                }
                storage.submit(()->{play.flush();return null;}).get(6,TimeUnit.SECONDS);
            }finally{
                peer.ack.countDown();
                peer.release.countDown();
                play.close();
            }
        }
        equal(false,Files.exists(old));
        try(var reopened=SavedWorldStart.open(root)){
            var prepared=reopened.prepare(ADMITTED);
            var placement=prepared.begin(ADMITTED,()->17);
            equal(PlayerPlacement.State.READY,placement.tick());
            var joined=placement.commit(()->602);
            equal(PlayerSaveOrigin.CURRENT,prepared.playerSaveOrigin(ADMITTED,joined));
            equal(SPAWN,joined.position());
            equal(LOOK,joined.rotation());
            var fragment=new CompoundTag(Map.of("recipeBook",joined.savedData().children().get("recipeBook")));
            bytes(nativeTag,NbtCodec.writeNetwork(fragment));
            var restored=PreparedJoinPresentation.Recipes.fromPinnedSavedBook(stock,catalog,prepared,ADMITTED,joined).orElseThrow();
            bytes(update,PlayRecipePackets.writeUpdate(restored.update()));
            bytes(settings,PlayRecipePackets.writeBookSettings(restored.settings()));
            bytes(book,PlayRecipePackets.writeBookAdd(restored.book()));
        }
    }

    private static void pump(PreparedWorldPlay play, BooleanSupplier done) throws Exception {
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while (!done.getAsBoolean() && System.nanoTime()<until){play.tick(0);Thread.sleep(1);}
        equal(true,done.getAsBoolean());
    }
    private static void absent(Path current,Path old){
        equal(false,Files.exists(current));equal(false,Files.exists(old));
    }
    private static void rejects(java.util.concurrent.Future<?> future,String message)throws Exception{
        try{
            future.get(6,TimeUnit.SECONDS);
            throw new AssertionError("unexpected fixture success");
        }catch(ExecutionException failure){
            if(!(failure.getCause() instanceof IOException io)||!io.getMessage().contains(message))throw failure;
        }
    }
    private static void equal(Object expected,Object observed) {
        if(!Objects.equals(expected,observed))throw new AssertionError("expected "+expected+", got "+observed);
    }
    private static void bytes(byte[] expected,byte[] observed) {
        if(!Arrays.equals(expected,observed))throw new AssertionError("different native bytes");
    }

    private static final class Peer implements PreparedWorldPlay.LocalPeer {
        private static final byte[] EOF=new byte[0];
        private final Ending ending;
        final CountDownLatch prepared=new CountDownLatch(1),ack=new CountDownLatch(1);
        final CountDownLatch writer=new CountDownLatch(1),release=new CountDownLatch(1);
        final AtomicReference<PlayJoinBootstrap.Bootstrap> bootstrap=new AtomicReference<>();
        final ArrayBlockingQueue<byte[]> incoming=new ArrayBlockingQueue<>(8);
        final Semaphore reading=new Semaphore(0);
        Peer(Ending ending){this.ending=ending;}

        @Override public void acknowledgePreparedSpawn()throws IOException{
            prepared.countDown();await(ack);
        }
        @Override public void joined(PlayJoinBootstrap.Bootstrap value,List<byte[]> unused){bootstrap.set(value);}
        @Override public byte[] receive()throws IOException {
            reading.release();
            try{var next=incoming.take();return next==EOF?null:next;}
            catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
        }
        @Override public void send(byte[] unused)throws IOException{
            writer.countDown();await(release);
            if(ending==Ending.WRITER_FAILURE)throw new IOException("fixture writer failed");
        }
        @Override public void stopReading(){incoming.add(EOF);}
        void reading()throws InterruptedException{equal(true,reading.tryAcquire(5,TimeUnit.SECONDS));}
        void offer(PlayMovementPackets.Inbound packet)throws InterruptedException{
            incoming.add(PlayMovementPackets.write(packet));reading();
        }
        private static void await(CountDownLatch gate)throws IOException{
            try{if(!gate.await(5,TimeUnit.SECONDS))throw new IOException("fixture gate timed out");}
            catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
        }
    }
}
