package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.PlayMotionBinding;
import calcite.game.PlayerInventory;
import calcite.game.Vec3;
import calcite.wire.ConfigurationPackets;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.LoginPackets.Profile;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PacketReader;
import calcite.wire.PacketRegistry;
import calcite.wire.ProtocolException;
import calcite.world.AnvilCompression;
import calcite.world.AnvilRegionFile;
import calcite.world.ChunkPos;
import calcite.world.EntityChunkData;
import calcite.world.SavedWorldStart;
import calcite.world.SavedWorldStartTest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

public final class PreparedOrdinaryOrbContinuityTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos ORB=new ChunkPos(0,0), NEIGHBOR=new ChunkPos(1,0);
    private static final UUID PLAYER=new UUID(501,993);
    private static final Result VERIFIED=new Result(new Profile(PLAYER,"OrbOwner",List.of()),
            ConfigurationPackets.ClientInformation.defaults(),Optional.empty(),true);
    private static final int ORB_ID=301;

    public static void main(String[] args)throws Exception{
        var oracle=oracle();
        var root=Files.createTempDirectory("calcite-saved-orb-owner");
        try{
            var clean=Files.createDirectory(root.resolve("clean"));
            seed(clean,oracle[0]);
            var level=Files.readAllBytes(clean.resolve("level.dat"));
            var terrain=Files.readAllBytes(terrainRegion(clean));
            defaultRejects(clean);
            visit(clean,false,false);
            bytes(oracle[0],read(clean,ORB).orElseThrow()); // listed, but no eligible normal tick yet
            visit(clean,true,false);
            bytes(oracle[1],read(clean,ORB).orElseThrow()); // exact native refreshed sidecar, not just decoded values
            visit(clean,true,false);
            equal(Optional.empty(),read(clean,ORB)); // native clears the occupied Anvil slot after expiry
            try(var world=SavedWorldStart.openWithPlayerPoseContinuity(clean);var lease=world.reservePlayer(VERIFIED)){
                lease.prepare(); // the ordinary saved route is usable again once the section is empty
            }
            bytes(level,Files.readAllBytes(clean.resolve("level.dat")));
            bytes(terrain,Files.readAllBytes(terrainRegion(clean)));

            var tracking=Files.createDirectory(root.resolve("tracking"));
            seed(tracking,oracle[0]);
            nativeTracking(visit(tracking,true,false,true));
            equal(Optional.empty(),read(tracking,ORB));

            var wrong=Files.createDirectory(root.resolve("wrong"));
            seed(wrong,oracle[0]);
            var entity=EntityChunkData.readCurrent(ORB,decode(oracle[0])).entities().getFirst();
            write(wrong,NEIGHBOR,encode(EntityChunkData.writeCurrent(NEIGHBOR,List.of(entity))));
            try(var world=SavedWorldStart.openWithPlayerPoseContinuity(wrong);
                var lease=world.reserveOrdinaryOrbPlayer(VERIFIED,ORB)){
                refuses(lease::prepare,"invalid saved orb neighborhood");
            }
            bytes(oracle[0],read(wrong,ORB).orElseThrow());

            var crossing=Files.createDirectory(root.resolve("crossing"));
            var fields=new LinkedHashMap<>(entity.children());
            fields.put("Pos",new ListTag(6,List.of(new DoubleTag(15.7),new DoubleTag(80),new DoubleTag(2.25))));
            byte[] nearEdge=encode(EntityChunkData.writeCurrent(ORB,List.of(new CompoundTag(fields))));
            seed(crossing,nearEdge);
            refuses(()->{visit(crossing,true,false);return null;},"leaves its prepared neighborhood");
            bytes(nearEdge,read(crossing,ORB).orElseThrow());

            var stale=Files.createDirectory(root.resolve("stale"));
            seed(stale,oracle[0]);
            byte[] player=Files.readAllBytes(playerPath(stale));
            refuses(()->{visit(stale,true,true);return null;},"saved orb neighborhood changed");
            bytes(player,Files.readAllBytes(playerPath(stale)));
            bytes(oracle[0],read(stale,ORB).orElseThrow());
            System.out.println("Prepared ordinary orb: native Anvil, eligible pairing/removal, restore/expiry and refused neighborhoods.");
        }finally{
            try(var paths=Files.walk(root)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}
        }
    }

    private static void visit(Path root,boolean runOrb,boolean stale)throws Exception{
        visit(root,runOrb,stale,false);
    }

    private static List<byte[]> visit(Path root,boolean runOrb,boolean stale,boolean track)throws Exception{
        var ready=new CountDownLatch(1);
        var finished=new CountDownLatch(1);
        var packets=new ConcurrentLinkedQueue<byte[]>();
        try(var world=SavedWorldStart.openWithPlayerPoseContinuity(root);
            var storage=Executors.newSingleThreadExecutor();
            var transport=Executors.newSingleThreadExecutor();
            var lease=world.reserveOrdinaryOrbPlayer(VERIFIED,ORB)){
            var saved=storage.submit(lease::prepare).get(10,TimeUnit.SECONDS);
            var placement=saved.begin(VERIFIED,()->17);
            equal(PlayerPlacement.State.READY,placement.tick());
            var joined=placement.commit(()->300);
            var feet=new Vec3(joined.position().x(),joined.position().y(),joined.position().z());
            var motion=new AuthoritativeMovement(saved.collision(VERIFIED,joined),feet,new AuthoritativeMovement.Angles(90,0));
            motion.teleport(feet,motion.snapshot().facing());
            var distances=new SavedDistanceOwner(saved,joined,2,2,true);
            var initial=motion.snapshot();
            var admission=saved.realmAnchorWithOrdinaryOrb(VERIFIED,joined,distances,motion,ORB_ID);
            var chunks=new SavedChunkViewSource(distances.reader(),1);
            var view=new PlayerChunkView(chunks,PlayerChunkView.Rate.vanilla(),PlayerChunkView.DEFAULT_BYTES_PER_TICK);
            var play=new BoundedPlayTranscript(new BoundedPlayTranscript.Host(){
                @Override public BoundedPlayTranscript.Session open(Result auth)throws IOException{
                    var session=new BoundedPlayTranscript.Session(new PlayMotionBinding(motion,()->AuthoritativeMovement.Rules.DEFAULT,()->true),
                            view,chunks,2,1,initial,(ignored,reply)->{},null,null,null,null,admission.anchor(),distances.member());
                    if(!track)return session;
                    var forged=new PlaySavedRealmTransfer.Anchor(world,DIM,joined.entityId());
                    try{
                        session.withPreparedOrdinaryOrb(new SavedWorldStart.Prepared.OrbAdmission(forged,admission.owner()));
                        throw new AssertionError("forged orb tracking anchor");
                    }catch(ProtocolException refused){
                        if(!refused.getMessage().contains("fixed prepared saved owner"))throw refused;
                    }
                    session.withPreparedOrdinaryOrb(admission);
                    try{
                        var copy=new Result(auth.profile(),auth.clientInformation(),auth.clientBrand(),
                                auth.acceptedAllKnownPacks(),auth.forwardedAddress());
                        admission.owner().verifyTrackingPeer(copy);
                        throw new AssertionError("a copied result claimed the orb's tracker");
                    }catch(ProtocolException refused){
                        if(!refused.getMessage().contains("another prepared peer"))throw refused;
                    }
                    return session;
                }
                @Override public void closed(Result auth,BoundedPlayTranscript.CloseInfo close)throws IOException{
                    try{
                        lease.drainedStock(auth,close,new PlayerInventory<>(),null);
                        throw new AssertionError("legacy stock drain took the orb owner's save");
                    }catch(ProtocolException refused){
                        if(!refused.getMessage().contains("saved stock drain"))throw refused;
                    }
                    equal(false,lease.hasDetachedWrite());
                    lease.drained(auth,close);
                }
            },16,16,Duration.ofSeconds(5));
            var running=transport.submit(()->{play.run(VERIFIED,new BoundedPlayTranscript.PacketChannel(){
                @Override public byte[] receive()throws IOException{
                    ready.countDown();
                    try {
                        if(!finished.await(10,TimeUnit.SECONDS))throw new IOException("owner did not stop reading");
                        return null;
                    }catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
                }
                @Override public void send(byte[] packet){if(track)packets.add(packet);}
                @Override public void stopReading(){finished.countDown();}
            });return null;});
            try{
                if(!ready.await(5,TimeUnit.SECONDS))throw new AssertionError("reader did not start");
                play.tick(0);
                equal(false,distances.preparedEntityReady(saved,ORB));
                var ticks=new WholeLevelTicks(world.metadata().time());
                turn(ticks,admission.owner(),true); // unreadied holder must not run even though owner exists
                distances.settleBetweenTicks();
                equal(true,distances.preparedEntityReady(saved,ORB));
                turn(ticks,admission.owner(),true); // newly ready arrives after this pass
                if(track){
                    chunks.seedPrepared(saved.packet(ORB).orElseThrow());
                    view.readyAgain(ORB); // the detached ready center is published to the active request
                    play.tick(50); // readiness alone cannot pair ahead of this pending batch
                    equal(true,view.sent(ORB));
                }
                turn(ticks,admission.owner(),false); // listed but frozen
                if(track){
                    play.tick(100); // now the previously queued chunk is visible, no player ACK required
                    equal(false,motion.snapshot().loaded());
                    play.tick(150); // no second tracker phase, no repeat
                }
                if(runOrb)turn(ticks,admission.owner(),true);
                if(track){
                    play.tick(200);
                    turn(ticks,admission.owner(),true); // expiration removes the previously paired orb
                    play.tick(250);
                    play.tick(300); // no repeat despawn
                }
            }finally{play.shutdownOnCoordinator();}
            running.get(10,TimeUnit.SECONDS);
            if(stale)write(root,NEIGHBOR,encode(EntityChunkData.writeCurrent(NEIGHBOR,List.of())));
            storage.submit(()->{lease.flush();return null;}).get(10,TimeUnit.SECONDS);
        }
        return List.copyOf(packets);
    }

    private static void nativeTracking(List<byte[]> packets)throws IOException{
        var trace=new ArrayList<String>();
        boolean sentChunk=false,finishedBatch=false;
        for(var packet:packets){
            int id=new PacketReader(packet).varInt();
            if(id==packetId("level_chunk_with_light")&&calcite.world.ChunkPacket.decode(packet).position().equals(ORB))sentChunk=true;
            if(sentChunk&&id==packetId("chunk_batch_finished"))finishedBatch=true;
            if(id==packetId("bundle_delimiter")||id==packetId("add_entity")||id==packetId("set_entity_data")||
                    id==packetId("remove_entities")||id==packetId("move_entity_pos")||id==packetId("add_entity_motion")){
                equal(true,finishedBatch);
                trace.add(HexFormat.of().formatHex(packet));
            }
        }
        try(var nativeBodies=PreparedOrdinaryOrbContinuityTest.class.getResourceAsStream("/wire/prepared-orb-pair-779.hex")){
            if(nativeBodies==null)throw new IOException("missing native saved orb packet fixture");
            var expected=new String(nativeBodies.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
            equal(5,expected.size());
            equal(expected,trace);
        }
    }

    private static int packetId(String name){
        return PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,name);
    }

    private static void turn(WholeLevelTicks ticks,calcite.world.PreparedOrdinaryOrb orb,boolean runs)throws IOException{
        var failure=new IOException[1];
        ticks.tick(List.of(new WholeLevelTicks.Level(DIM,true)),runs,new WholeLevelTicks.Work(){
            @Override public void beforeTime(WholeLevelTicks.Turn ignored){}
            @Override public void timeAdvanced(long ignored){}
            @Override public void afterTime(WholeLevelTicks.Turn turn){try{orb.tick(turn);}catch(IOException e){failure[0]=e;}}
        });
        if(failure[0]!=null)throw failure[0];
    }

    private static void defaultRejects(Path root)throws Exception{
        try(var world=SavedWorldStart.openWithPlayerPoseContinuity(root);var lease=world.reservePlayer(VERIFIED)){
            refuses(lease::prepare,"unloaded or invalid entities");
        }
    }

    private static void seed(Path root,byte[] payload)throws Exception{
        SavedWorldStartTest.setUp(root);
        new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC()).save(PLAYER,PlayerSaveFiles.withPose(null,DIM,
                new SavedPlayerPosition.Position(8.5,64,8.5),new SavedPlayerPosition.Rotation(90,0)));
        write(root,ORB,payload);
    }
    private static byte[][] oracle()throws IOException{
        try(var in=PreparedOrdinaryOrbContinuityTest.class.getResourceAsStream("/calcite/game/prepared-orb-anvil-calcite.txt")){
            if(in==null)throw new IOException("missing pinned native ordinary orb oracle");
            var lines=new String(in.readAllBytes(),StandardCharsets.UTF_8).lines().toList();
            equal(3,lines.size());equal("clear",lines.getLast());
            return new byte[][]{HexFormat.of().parseHex(lines.getFirst().substring("initial ".length())),
                    HexFormat.of().parseHex(lines.get(1).substring("step ".length()))};
        }
    }
    private static Path entityDirectory(Path root){return root.resolve("dimensions/minecraft/overworld/entities");}
    private static Path terrainRegion(Path root){return root.resolve("dimensions/minecraft/overworld/region/r.0.0.mca");}
    private static Path playerPath(Path root){return root.resolve("players/data").resolve(PLAYER+".dat");}
    private static Optional<byte[]> read(Path root,ChunkPos p)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(entityDirectory(root),p.regionX(),p.regionZ())){return file.read(p);}
    }
    private static void write(Path root,ChunkPos p,byte[] payload)throws IOException{
        try(var file=AnvilRegionFile.open(entityDirectory(root),p.regionX(),p.regionZ(),true)){
            file.write(p,payload,AnvilCompression.DEFLATE,77);
        }
    }
    private static CompoundTag decode(byte[] raw)throws IOException{return (CompoundTag)NbtCodec.readNamed(raw,NbtCodec.DEFAULT_LIMITS).tag();}
    private static byte[] encode(CompoundTag tag)throws IOException{return NbtCodec.writeNamed(new Named("",tag));}
    private static void refuses(Callable<?> action,String text)throws Exception{
        try{action.call();}catch(Exception failure){
            var cause=failure instanceof ExecutionException?failure.getCause():failure;
            if(cause instanceof IOException io&&io.getMessage().contains(text))return;
            throw failure;
        }
        throw new AssertionError("accepted unsupported case: "+text);
    }
    private static void bytes(byte[] expected,byte[] actual)throws IOException{
        if(!Arrays.equals(expected,actual))throw new AssertionError("different native bytes: "+decode(expected)+" / "+decode(actual));
    }
    private static void equal(Object expected,Object actual){
        if(!Objects.equals(expected,actual))throw new AssertionError("expected "+expected+", got "+actual);
    }
}
