package calcite.world;

import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.LoginConfigurationSession.*;
import java.io.*;
import java.net.Socket;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Independent managed current-player pose prerequisite. Actual accepted
 * encrypted loopback sessions cross the existing verifier and CONFIG ACK;
 * none can enter PLAY until managed realm publication is implemented. */
public final class ManagedVerifiedPoseSourceTest {
    private static final String TYPE="minecraft:overworld",NAME="local:verified_pose";
    private static final long SEED=0;
    private static final ChunkPos AT=new ChunkPos(2,2);
    private static final CompoundTag DESC=new CompoundTag(Map.of("seed",new LongTag(SEED),"dimension_type",new StringTag(TYPE),"generator",new StringTag(TYPE)));
    private static final UUID APPROVED=new UUID(31,72),FOREIGN=new UUID(31,73),SESSION=new UUID(31,74);
    private static final LoginPackets.Profile PROFILE=new LoginPackets.Profile(APPROVED,"Alex",List.of()),OTHER=new LoginPackets.Profile(FOREIGN,"Steve",List.of());
    private static final SavedPlayerPosition.Position POS=new SavedPlayerPosition.Position(40.5,81,40.5);
    private static final SavedPlayerPosition.Rotation LOOK=new SavedPlayerPosition.Rotation(30,12);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final Set<ChunkPos> HALO=new LinkedHashSet<>();
    static{for(int z=0;z<=4;z++)for(int x=0;x<=4;x++)HALO.add(new ChunkPos(x,z));}
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    @FunctionalInterface interface Action{void run()throws IOException;}
    private static void refused(Action action,String part)throws IOException{
        try{action.run();throw new AssertionError("expected refusal: "+part);}catch(IOException failure){check(failure.toString().contains(part),failure.toString());}
    }
    private static Path folder(Path root){return root.resolve("dimensions/local/verified_pose");}
    static void setup(Path root,Path assets,Path fixture)throws Exception{
        StockWorldInitializer.createFlat(root,assets,77);
        var rules=new StockGameRules(new CompoundTag(Map.of()),false);rules.set("random_tick_speed",0);rules.set("advance_weather",0);rules.set("mob_griefing",0);rules.set("mob_drops",0);
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(root.resolve("data/minecraft/game_rules.dat")),rules.snapshot().pack(),unused->{});
        try(var save=SavedWorldStart.open(root)){save.createManagedRealm("local",NAME,DESC,assets);}
        var region=folder(root).resolve("region");Files.copy(fixture.resolve("r.0.0.mca"),region.resolve("r.0.0.mca"));
        // Author the exact existing passive support and leave all native
        // postprocessing, generation and physical light fields genuine.
        var area=new LinkedHashMap<ChunkPos,SavedChunkFeed.LoadedChunk>();
        for(var row:ManagedRuntimeLease.physicalRows(region,AT,HALO).entrySet())area.put(row.getKey(),SavedChunkFeed.decodeStock(ChunkNbtDocument.read(row.getValue()),BOUNDS));
        int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
        var edit=LiveChunkEditor.replace(area,new BlockPos(40,80,40),stone,true).orElseThrow();
        try(var file=AnvilRegionFile.open(region,0,0,false)){
            for(var row:edit.changes())file.writePreflightCompressed(row.position(),AnvilCompression.DEFLATE.compress(row.document().bytes()),AnvilCompression.DEFLATE,1);file.force();
        }
        var fields=new LinkedHashMap<>(PreparedWorldBorder.pack(PreparedWorldBorder.Settings.defaults()).children());
        fields.put("calcite:world_settings",new CompoundTag(Map.of("clocks",new CompoundTag(Map.of(TYPE,new CompoundTag(Map.of("total_ticks",new LongTag(600),"rate",new FloatTag(1f))))),"spawning",new ByteTag((byte)0),"difficulty",new ByteTag((byte)1))));
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(folder(root).resolve("data/minecraft/world_border.dat")),new CompoundTag(fields),unused->{});
        var playerDir=root.resolve("players/data");Files.createDirectories(playerDir);
        var saves=new PlayerSaveFiles(playerDir,Clock.systemUTC());
        var seed=new CompoundTag(Map.of("UUID",new IntArrayTag(new int[]{0,31,0,72}),"playerGameType",new IntTag(0),"Health",new FloatTag(20),"SelectedItemSlot",new IntTag(2),"Inventory",new ListTag(10,List.of(new CompoundTag(Map.of("Slot",new ByteTag((byte)2),"id",new StringTag("minecraft:stone"),"count",new IntTag(7)))))));
        var previous=PlayerSaveFiles.withPose(seed,NAME,POS,new SavedPlayerPosition.Rotation(0,0));saves.save(APPROVED,previous);saves.save(APPROVED,PlayerSaveFiles.withPose(seed,NAME,POS,LOOK));
    }
    static TicketedStockWorld.MultiDimension world(SavedWorldStart save,Path assets)throws IOException{
        var generation=save.stockGeneration(TYPE,SurfaceAssets.open(assets.resolve("surface.json.gz")),CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),null);
        return new TicketedStockWorld.MultiDimension(save,List.of(new TicketedStockWorld.Spec(generation,SavedChunkTicks.stockOwner(),unused->TicketedStockWorld.MultiDimension.headlessHooks(),2,2,1,1,()->false,time->{})));
    }
    static void await(TicketedStockWorld.MultiDimension world,TicketedStockWorld.MultiDimension.ManagedHeadless handle)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(120);while(!handle.ready()){check(System.nanoTime()-deadline<0,"managed FULL timeout");world.tick();Thread.sleep(2);}
    }
    private static CompletableFuture<Void> client(PreparedCohortListener listener,LoginPackets.Profile verified,UUID claimed,boolean complete){
        var result=new CompletableFuture<Void>();Thread.ofVirtual().start(()->{
            try(var socket=new Socket()){
                socket.connect(listener.boundAddress());socket.setSoTimeout(8000);var peer=new SavedWorldTcpAdmissionTest.Client(socket);
                peer.configure(verified,listener.boundAddress().getPort(),claimed,SESSION,false);
                var next=peer.next();
                if(complete){check(Arrays.equals(next,ConfigurationPackets.finish()),"actual CONFIG finish missing");peer.send(ConfigurationPackets.acceptedFinish());check(peer.next()==null,"managed context unexpectedly admitted PLAY");}
                else check(!Arrays.equals(next,ConfigurationPackets.finish()),"foreign managed profile received CONFIG finish");
                result.complete(null);
            }catch(Throwable failure){result.completeExceptionally(failure);}
        });return result;
    }
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));Path tmp=Files.createTempDirectory("managed-verified-pose"),root=tmp.resolve("world"),journal=tmp.resolve("journal");
        try{
            Path fixture=args.length==1?Path.of(args[0]):tmp.resolve("fixture");if(args.length==0)ManagedAdoptedOverworldRuntimeTest.main(new String[]{"prepare",fixture.toString()});
            setup(root,assets,fixture);Path primary=root.resolve("players/data/"+APPROVED+".dat"),backup=root.resolve("players/data/"+APPROVED+".dat_old");byte[] p=Files.readAllBytes(primary),b=Files.readAllBytes(backup);
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            var calls=new AtomicInteger();var login=new LoginConfigurationSession((name,hash,ip)->{check(ip.isLoopbackAddress()&&!hash.isEmpty(),"actual encrypted local verifier boundary");calls.incrementAndGet();return Optional.of(name.equals(PROFILE.name())?PROFILE:OTHER);},LoginConfigurationSession.Configuration.fromPinnedVanilla(registry,"managed pose context"),SESSION,32,true);
            var verifiedResult=new AtomicReference<Result>();
            try(var save=SavedWorldStart.openWithPlayerPoseContinuity(root);var lease=save.openManagedRuntime("local",NAME,DESC,assets,AT,journal,true,Set.of(AT));var world=world(save,assets);var handle=world.openManaged(lease)){
                await(world,handle);
                try(var context=world.bindManagedLocalContext(NAME,registry);var pose=context.reservePose(APPROVED);var listener=PreparedCohortListener.bind(PreparedLoopbackLauncher.Family.IPV4,0,5000,5000,2)){
                    var projection=context.projection();check(projection.dimension().equals(NAME)&&projection.dimensionType().equals(TYPE)&&projection.dimensionTypeId()==registry.networkId("minecraft:dimension_type",TYPE).orElseThrow()&&projection.generationSeed()==SEED&&projection.gameTime()==100&&projection.bounds().equals(BOUNDS),"managed actual level mapping differs");
                    check(pose.savedPose().position().orElseThrow().equals(POS)&&pose.savedPose().rotation().orElseThrow().equals(LOOK),"independent saved pose differs");
                    refused(()->context.reservePose(FOREIGN),"already reserved");refused(handle::residentTick,"reserved for local pose");
                    try{world.level(NAME);throw new AssertionError("private dimension leaked into ordinary player registry");}catch(IllegalArgumentException expected){}
                    var verifiedSource=new AtomicReference<TicketedStockWorld.MultiDimension.ManagedHeadless.LocalContext.LocalPose.VerifiedSource>();
                    var foreign=client(listener,OTHER,APPROVED,false);
                    var preparation=new VerifiedSpawnPreparation(){
                        @Override protected VerifiedPreparedSpawn prepareVerified(VerifiedPreparation proof)throws IOException{
                            pose.bindVerifiedPreparation(proof);
                            return new VerifiedPreparedSpawn(){
                                public PlayJoinBootstrap.Bootstrap admit(VerifiedFinish finish)throws IOException{
                                    pose.bindVerifiedFinish(finish);verifiedSource.set(pose.verifiedSource(finish));verifiedResult.set(finish.result());
                                    // Existing static cohort has no managed realm
                                    // publication. This test stops at real CONFIG.
                                    throw new ProtocolException("managed realm PLAY mapping is not published");
                                }
                                public Optional<PlayPreChunkJoin> preChunkTail(VerifiedFinish finish){throw new AssertionError("not a PLAY owner");}
                                public void close(){}
                            };
                        }
                    };
                    refused(()->listener.accept().run(login,preparation),"accepted-loopback verified player");foreign.get(8,TimeUnit.SECONDS);check(verifiedSource.get()==null,"foreign verifier acquired managed pose");
                    try(var generic=PreparedCohortListener.bind(new java.net.InetSocketAddress(java.net.InetAddress.getLoopbackAddress(),0),5000,5000,2)){
                        var unscoped=client(generic,PROFILE,FOREIGN,false);refused(()->generic.accept().run(login,preparation),"accepted-loopback verified player");unscoped.get(8,TimeUnit.SECONDS);
                        check(verifiedSource.get()==null,"generic listener conveyed private scope");
                    }
                    var good=client(listener,PROFILE,FOREIGN,true);refused(()->listener.accept().run(login,preparation),"PLAY mapping is not published");good.get(8,TimeUnit.SECONDS);
                    var source=verifiedSource.get();check(source!=null&&source.realm().equals(projection)&&source.pose().position().orElseThrow().equals(POS)&&source.stock().selected()==2&&source.stock().inventory().slots().get(38).count()==7,"verified independent managed pose/inventory differs");
                    check(calls.get()==3&&verifiedResult.get().profile().equals(PROFILE),"actual verifier identity differs");
                    check(Arrays.equals(p,Files.readAllBytes(primary))&&Arrays.equals(b,Files.readAllBytes(backup)),"verified source changed saved player images");
                    Files.write(backup,p);refused(pose::verify,"checkpoint");Files.write(backup,b);pose.verify();
                }
                check(!save.realms().stream().anyMatch(r->r.name().equals(NAME)),"managed context published static realm");
                check(Arrays.equals(p,Files.readAllBytes(primary))&&Arrays.equals(b,Files.readAllBytes(backup)),"private pose receipt changed player files");
            }
            // Formerly the ordinary resolver silently interpreted the managed
            // pose coordinates as stock spawn-realm coordinates. It must now
            // refuse even when the private local owner has been unloaded.
            try(var save=SavedWorldStart.openWithPlayerPoseContinuity(root)){
                try(var ordinary=save.reservePlayer(Objects.requireNonNull(verifiedResult.get()))){refused(ordinary::prepare,"not stock spawn fallback");}
            }
            check(Arrays.equals(p,Files.readAllBytes(primary))&&Arrays.equals(b,Files.readAllBytes(backup)),"ordinary fallback refusal changed player files");
            System.out.println("managed live realm context + actual accepted-loopback verifier and CONFIG ACK / exact independent current saved pose and stock inventory / foreign UUID, stale backup, ordinary fallback refused / no PLAY or save publication");
        }finally{try(var paths=Files.walk(tmp)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
    }
}
