package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.MovementCollisionWorld;
import calcite.game.BodyKinematics;
import calcite.game.PlayMotionBinding;
import calcite.game.ShapeCollision;
import calcite.game.Aabb;
import calcite.game.Vec3;
import calcite.game.Mining;
import calcite.game.PlayerDigging;
import calcite.game.PlayerBlockUse;
import calcite.game.PlayerEffects;
import calcite.game.PlayerInventory;
import calcite.wire.*;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.world.*;
import javax.crypto.CipherInputStream;
import javax.crypto.CipherOutputStream;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;
import static calcite.wire.MinecraftProtocol.State.PLAY;

public final class LoopbackPlayTranscriptTest {
    private static final ChunkPos CHUNK=new ChunkPos(0,0);
    private static final String OVERWORLD="minecraft:overworld";
    private static final BlockPos ORIGIN=new BlockPos(0,-63,0);
    private static final BlockPos LAMP=new BlockPos(0,-60,0), WEST_LIGHT=new BlockPos(-1,-60,0),
            FLOOR=new BlockPos(0,-64,0), SUPPORT=new BlockPos(0,-61,0);
    private static final int GLOWSTONE=9099, GLOWSTONE_BLOCK=347, GLOWSTONE_ITEM=457, INITIAL_TIMESTAMP=128, SAVE_TIMESTAMP=256;
    private static final NbtCodec.StringTag PRESERVED=new NbtCodec.StringTag("ordinary saved extension");
    private static final LoginPackets.Profile PROFILE=new LoginPackets.Profile(new UUID(1,2),"LocalPlayer",List.of());
    private static final UUID CLAIMED=new UUID(5,6),SERVER=new UUID(9,10);
    private static final ConfigurationPackets.KnownPack CORE=new ConfigurationPackets.KnownPack("minecraft","core","26.4.1");
    private static final int THRESHOLD=24;
    private static void require(boolean yes,String err){if(!yes)throw new AssertionError(err);}
    private static void eq(Object x,Object want){if(!Objects.equals(x,want))throw new AssertionError(x+" != "+want);}

    private static final ChunkPos WEST=new ChunkPos(-3,0), EAST=new ChunkPos(1,0), NEW_EDGE=new ChunkPos(4,0);
    private record DiskWorld(SavedChunkFeed feed,Set<calcite.game.BlockPos> stones,Set<ChunkPos> persisted){}
    private static DiskWorld save(Path folder,boolean crossing,boolean digging,boolean placing)throws IOException{
        boolean editable=digging||placing;
        var names=VanillaWorldRegistries.v26_4_1();
        var positions=new ArrayList<>(crossing?List.of(CHUNK,WEST,EAST,NEW_EDGE):List.of(CHUNK));
        if(editable)for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)if(x!=0||z!=0)positions.add(new ChunkPos(x,z));
        for(var pos:positions){
            var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,names.blockStates().size(),0);
            int localX=crossing&&pos.equals(CHUNK)?15:0;
            palette.set(localX,0,0,1);
            if(placing&&pos.equals(CHUNK))palette.set(0,3,0,1);
            var section=ChunkSectionNbt.create(-4).withPalette(RuntimePalette.Kind.BLOCK_STATES,names.blockStates(),palette);
            var doc=ChunkNbtDocument.createFull(pos,-4);
            if(editable){
                section=section.withLight(true,new NibbleLayer(15));
                doc=doc.withSection(ChunkSectionNbt.create(-5).withLight(true,new NibbleLayer(15)))
                        .withSection(ChunkSectionNbt.create(-3).withLight(true,new NibbleLayer(15)));
            }
            var root=new LinkedHashMap<>(doc.withSection(section).tag().children());
            if(editable)root.put("test:untouched",PRESERVED);
            root.put("isLightOn",new NbtCodec.ByteTag((byte)1));
            try(var file=AnvilRegionFile.open(folder,pos.regionX(),pos.regionZ(),true)){
                file.write(pos,NbtCodec.writeNamed(new NbtCodec.Named("",new NbtCodec.CompoundTag(root))),AnvilCompression.DEFLATE);
            }
        }
        var seen=new HashSet<calcite.game.BlockPos>();
        // Collision support in the test comes from the same Anvil palettes the client is sent.
        for(var c:positions)try(var file=AnvilRegionFile.openReadOnly(folder,c.regionX(),c.regionZ())){
            var doc=ChunkNbtDocument.readFrom(file,c).orElseThrow();
            for(var sec:doc.sections()){
                var palette=sec.palette(RuntimePalette.Kind.BLOCK_STATES,names.blockStates());
                if(palette.isEmpty())continue;
                for(int x=0;x<16;x++)for(int z=0;z<16;z++)for(int y=0;y<16;y++)
                    if(palette.get().get(x,y,z)==1)seen.add(new calcite.game.BlockPos(c.x()*16+x,sec.y()*16+y,c.z()*16+z));
            }
        }
        var feed=SavedChunkFeed.vanilla(folder,new SavedChunkFeed.Dimension(-64,1,true),(c,e)->Optional.empty());
        if(digging){
            eq(BlockStateSyntax.parse(names,"minecraft:glowstone",false).state(),GLOWSTONE);
            var seeded=SavedLightingWorld.open(feed,CHUNK).orElseThrow();
            seeded.replaceBlock(LAMP,GLOWSTONE).orElseThrow();
            eq(seeded.lightValue(false,WEST_LIGHT),14);
            writePlan(folder,seeded.prepareSave(),INITIAL_TIMESTAMP);
        }
        return new DiskWorld(feed,Set.copyOf(seen),Set.copyOf(positions));
    }

    private static void writePlan(Path folder,SavedWorldWritePlan plan,int timestamp)throws IOException{
        var regions=new LinkedHashMap<SavedWorldWritePlan.Region,AnvilRegionFile>();
        try{
            for(var region:plan.chunks().stream().map(SavedWorldWritePlan.Region::containing).distinct().toList())
                regions.put(region,AnvilRegionFile.open(folder,region.x(),region.z(),false));
            plan.writeTo(regions,AnvilCompression.DEFLATE,timestamp);
            for(var p:plan.chunks())eq(regions.get(SavedWorldWritePlan.Region.containing(p)).timestamp(p),timestamp);
        }finally{
            IOException error=null;
            for(var file:regions.values())try{file.close();}catch(IOException ex){
                if(error==null)error=ex;else error.addSuppressed(ex);
            }
            if(error!=null)throw error;
        }
    }

    private static byte[] stored(Path folder,ChunkPos pos)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(folder,pos.regionX(),pos.regionZ())){
            return region.read(pos).orElseThrow();
        }
    }
    private static final class World implements PlayerPlacement.LevelAccess {
        final ChunkPacket preloaded;
        int requested,marked;
        World(ChunkPacket preloaded){this.preloaded=preloaded;}
        public List<String> dimensions(){return List.of(OVERWORLD);}
        public PlayerPlacement.Spawn worldSpawn(){return new PlayerPlacement.Spawn(OVERWORLD,ORIGIN,new SavedPlayerPosition.Rotation(0,0));}
        public boolean worldSpawnPending(){return false;}
        public double distanceToBorder(String d,int x,int z){return 29_999_984;}
        public void requestSearchChunk(String d,ChunkPos c){throw new AssertionError("fixture uses saved position");}
        public boolean full(String d,ChunkPos c){return d.equals(OVERWORLD)&&c.equals(preloaded.position());}
        public void touchSearchChunk(String d,ChunkPos c){throw new AssertionError("fixture uses saved position");}
        public OptionalInt safeColumnY(String d,int x,int z){throw new AssertionError("fixture uses saved position");}
        public int fixupHeight(String d,BlockPos p){throw new AssertionError("fixture uses saved position");}
        // A read-only fixture with one existing FULL chunk; no loader promises the absent neighbors.
        public void requestSpawnArea(String d,ChunkPos c,int r){eq(c,CHUNK);eq(r,3);requested++;}
        public int loadingLevel(String d,ChunkPos c){return full(d,c)?33:34;}
        public void updateEntities(String d,ChunkPos c,int r){marked++;}
        public boolean entitiesLoaded(String d,ChunkPos c){return full(d,c);}
        public void keepSpawnArea(String d,ChunkPos c,int r){}
    }

    private static final class Host implements ConfigSpawnBridge.Host,BoundedPlayTranscript.Host {
        private final World world;
        private final DiskWorld disk;
        private final boolean crossing,digging,placing,orbObserver,joinEffects;
        private final BlockingQueue<PlayOrbTracking.Sample> orbSamples=new ArrayBlockingQueue<>(4);
        private final AtomicBoolean orbPaired=new AtomicBoolean();
        private final AtomicInteger orbCallbacks=new AtomicInteger();
        private static final ExperienceOrbTracking.Values ORB_VALUES=new ExperienceOrbTracking.Values((byte)0,false,0,7);
        final AtomicReference<BoundedPlayTranscript.CloseInfo> closed=new AtomicReference<>();
        final LinkedHashSet<UUID> activePlayers=new LinkedHashSet<>();
        private Thread worldOwner;
        private void owner(){
            if(worldOwner==null)worldOwner=Thread.currentThread();
            require(worldOwner==Thread.currentThread()&&!worldOwner.isVirtual(),"game state only on platform coordinator");
        }
        final AtomicReference<PlayPreChunkJoin> tail=new AtomicReference<>();
        final AtomicReference<AuthoritativeMovement.Snapshot> snapshot=new AtomicReference<>();
        final AtomicInteger admitted=new AtomicInteger(),opened=new AtomicInteger();
        private AuthoritativeMovement controller;
        private SavedLightingWorld lighting;
        private int entity;
        final AtomicInteger breakCount=new AtomicInteger(),placeCount=new AtomicInteger(),observedHeldCount=new AtomicInteger();
        final PlayerInventory<PlayLevelInfoPackets.Stack> items=new PlayerInventory<>();
        final AtomicReference<SavedLightingWorld.Edit> edit=new AtomicReference<>();
        final AtomicBoolean saveRequested=new AtomicBoolean();
        final CompletableFuture<SavedWorldWritePlan> savePlan=new CompletableFuture<>();
        Host(World world,DiskWorld disk,boolean crossing,boolean digging,boolean placing,boolean orbObserver,boolean joinEffects){
            this.world=world;this.disk=disk;this.crossing=crossing;this.digging=digging;this.placing=placing;this.orbObserver=orbObserver;
            this.joinEffects=joinEffects;
        }
        private static ExperienceOrbTracking.Pose orbPose(double x,double vx){
            return new ExperienceOrbTracking.Pose(new PackedVelocity.Vec(x,-63,.5),
                    new PackedVelocity.Vec(vx,0,0),0,0,false);
        }
        private static PlayOrbTracking.Present orbFrame(double x,double vx,boolean ticking){
            return new PlayOrbTracking.Present(ExperienceOrbTracking.Tick.unchanged(orbPose(x,vx),ORB_VALUES),
                    ticking,true,false,false,true);
        }
        private PlayOrbTracking orbRoute(){
            var orb=new ExperienceOrbTracking(301,new UUID(3,4),50,orbPose(.75,0),ORB_VALUES);
            return new PlayOrbTracking(orb, viewer->{
                owner();eq(viewer.position(),new Vec3(.5,-63,.5));orbCallbacks.incrementAndGet();
                if(!orbPaired.get())return Optional.of(orbFrame(.75,0,false));
                return Optional.ofNullable(orbSamples.poll());
            },100);
        }
        void prepareSaveOnOwner(){
            if(!saveRequested.compareAndSet(true,false))return;
            owner();
            try{savePlan.complete(lighting.prepareSave());}catch(IOException failure){savePlan.completeExceptionally(failure);}
        }
        public PlayerPlacement begin(Result authenticated)throws IOException{
            owner();eq(authenticated.profile(),PROFILE);
            return PlayerPlacement.begin(authenticated.profile().id(),new PlayerPlacement.Settings(digging?PlayJoinPackets.GameMode.CREATIVE:PlayJoinPackets.GameMode.SURVIVAL,false,10),
                    world,id->new NbtCodec.CompoundTag(Map.of("Pos",new NbtCodec.ListTag(6,List.of(
                            new NbtCodec.DoubleTag(crossing?15.5:.5),new NbtCodec.DoubleTag(-63),new NbtCodec.DoubleTag(.5))))),()->17);
        }
        public void recheckAdmission(Result finalOptions){owner();eq(finalOptions.profile(),PROFILE);}
        public int nextEntityId(){owner();return 500+admitted.getAndIncrement();}
        public PlayJoinBootstrap.Bootstrap bootstrap(Result auth,PlayerPlacement.Join joined)throws IOException{
            var prefix=JoinWirePrefix.of(joined,List.of(new JoinWirePrefix.Dimension(OVERWORLD,0,-63,PlayJoinPackets.Difficulty.NORMAL,true,false)),
                    new JoinWirePrefix.Settings(false,1,2,2,false,false,false,true,false));
            var p=joined.position();var rot=joined.rotation();
            owner();entity=joined.entityId();
            var contacts=disk.stones.stream().sorted(Comparator.comparingInt(calcite.game.BlockPos::x)
                            .thenComparingInt(calcite.game.BlockPos::z).thenComparingInt(calcite.game.BlockPos::y))
                    .map(c->new BodyKinematics.Contact(c,ShapeCollision.Shape.of(new Aabb(c.x(),c.y(),c.z(),
                            c.x()+1,c.y()+1,c.z()+1)))).toList();
            var geometry=new MovementCollisionWorld(new MovementCollisionWorld.Geometry(){
                public List<BodyKinematics.Contact> blocks(AuthoritativeMovement.Snapshot state,Aabb bounds,MovementCollisionWorld.Query q){
                    return contacts.stream().filter(c->c.shape().boxes().getFirst().intersects(bounds)).toList();
                }
                public boolean isAir(AuthoritativeMovement.Snapshot state,calcite.game.BlockPos at){return !disk.stones.contains(at);}
            });
            var pos=new Vec3(p.x(),p.y(),p.z());var facing=new AuthoritativeMovement.Angles(rot.yaw(),rot.pitch());
            controller=new AuthoritativeMovement(geometry,pos,facing);
            if(digging)controller.profile(new AuthoritativeMovement.Profile(AuthoritativeMovement.Mode.CREATIVE,
                    new AuthoritativeMovement.Abilities(false,true,.05F),AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER));
            var teleport=controller.teleport(pos,facing);
            if(placing){
                items.setMenuSlot(36,new PlayLevelInfoPackets.Stack(2,GLOWSTONE_ITEM));
                observedHeldCount.set(2);
            }
            var self=new PlayPlayerListPacket.Entry(auth.profile().id(),auth.profile().name(),auth.profile().properties(),Optional.empty(),
                    joined.mode(),true,0,Optional.empty(),0,true);
            tail.set(new PlayPreChunkJoin(List.of(),self,new PlayLevelInfoPackets.Border(0,0,59999968,59999968,0,29999984,5,15),
                    new PlayLevelInfoPackets.Time(0,List.of()),new PlayLevelInfoPackets.Spawn(new PlayJoinPackets.GlobalPos(OVERWORLD,ORIGIN),0,0),
                    List.of(),new PlayLevelInfoPackets.TickingState(20,false),0,new PlayWorldPackets.ChunkCenter(0,0),
                    joinEffects?readJoinEffects():List.of(),List.of(),
                    inventoryContent()));
            var root=new CommandTreePacket.Node(new CommandTreePacket.Root(),false,false,List.of(),OptionalInt.empty());
            var tab=new PlayRecipePackets.BookTab(false,false);
            return new PlayJoinBootstrap.Bootstrap(prefix,new PlayRecipePackets.Update(List.of(),PlayRecipePackets.RegistryEntries.empty()),
                    new PlayJoinBootstrap.EntityEvent(joined.entityId(),(byte)24),new CommandTreePacket.Tree(List.of(root),0),
                    new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(PlayRecipePackets.RegistryEntries.empty(),true),
                    PlayJoinBootstrap.readPosition(PlayMotionBinding.encodeTeleport(teleport)),
                    new PlayJoinBootstrap.ServerData(new NbtCodec.StringTag("local recorded chunk fixture"),Optional.empty()));
        }
        private static List<PlayPreChunkJoin.ActiveEffect> readJoinEffects(){
            var saved=CommandSnbtPrefix.read("""
                    {active_effects:[{id:"minecraft:night_vision",duration:-1,ambient:1b,show_particles:0b,show_icon:1b,
                    hidden_effect:{duration:44}},{id:"minecraft:speed",amplifier:2,duration:200}]}
                    """.strip(),0).orElseThrow();
            return PlayerEffects.read((NbtCodec.CompoundTag)saved.value()).effects().stream().map(effect->{
                var d=effect.now();
                return new PlayPreChunkJoin.ActiveEffect(effect.kind().id(),d.amplifier(),d.duration(),d.ambient(),d.visible(),d.showIcon());
            }).toList();
        }
        public BoundedPlayTranscript.Session open(Result authenticated)throws IOException{
            owner();eq(authenticated.profile(),PROFILE);eq(opened.incrementAndGet(),1);
            if(digging||placing)lighting=SavedLightingWorld.open(disk.feed,CHUNK).orElseThrow();
            var source=new SavedChunkViewSource(p->!(digging||placing)||p.equals(CHUNK)?disk.feed.read(p):Optional.empty(),2);
            require(activePlayers.add(authenticated.profile().id()),"player opened only once");
            var view=new PlayerChunkView(source,PlayerChunkView.Rate.vanilla(),PlayerChunkView.DEFAULT_BYTES_PER_TICK);
            return new BoundedPlayTranscript.Session(new PlayMotionBinding(controller,()->AuthoritativeMovement.Rules.DEFAULT,()->true),
                    view,source,2,2,controller.snapshot(),(auth,reply)->snapshot.set(reply.snapshot()),null,null,
                    digging||placing?diggingRoute():null,orbObserver?orbRoute():null);
        }
        private PlayLevelInfoPackets.Content inventoryContent(){
            var empty=PlayLevelInfoPackets.Stack.empty();
            if(joinEffects)return new PlayLevelInfoPackets.Content(0,1,Collections.nCopies(PlayerInventory.MENU_SLOTS,empty),empty);
            if(!placing)return new PlayLevelInfoPackets.Content(0,0,List.of(empty),empty);
            var values=new ArrayList<PlayLevelInfoPackets.Stack>();
            for(int n=0;n<PlayerInventory.MENU_SLOTS;n++)values.add(Objects.requireNonNullElse(items.menuSlot(n),empty));
            return new PlayLevelInfoPackets.Content(0,0,values,empty);
        }
        private static boolean editable(BlockPos p){return p.chunk().equals(CHUNK)&&p.y()>=-64&&p.y()<-48;}
        private PlayerBlockUse<PlayLevelInfoPackets.Stack,Void> placementRoute(PlayDigIngress.Effects effects){
            var projection=new SavedOrdinaryPlacement.Held<PlayLevelInfoPackets.Stack>(){
                private int slot(PlayerBlockUse.Hand hand){return hand==PlayerBlockUse.Hand.MAIN?36:45;}
                public PlayLevelInfoPackets.Stack current(PlayerBlockUse.Hand hand){owner();return items.menuSlot(slot(hand));}
                public OptionalInt fullCubeState(PlayLevelInfoPackets.Stack stack){
                    return stack.item()==GLOWSTONE_ITEM?OptionalInt.of(GLOWSTONE):OptionalInt.empty();
                }
                public int count(PlayLevelInfoPackets.Stack stack){return stack.count();}
                public PlayLevelInfoPackets.Stack withCount(PlayLevelInfoPackets.Stack stack,int count){return new PlayLevelInfoPackets.Stack(count,stack.item());}
                public void put(PlayerBlockUse.Hand hand,PlayLevelInfoPackets.Stack stack){
                    owner();items.setMenuSlot(slot(hand),stack);
                    if(hand==PlayerBlockUse.Hand.MAIN)observedHeldCount.set(stack==null?0:stack.count());
                }
            };
            var placement=new SavedOrdinaryPlacement<>(lighting,projection,(click,to,shape)->
                    editable(BlockPos.unpack(click.hit().pos().pack()))&&editable(to));
            return new PlayerBlockUse<>(new PlayerBlockUse.World<>(){
                public PlayerBlockUse.View player(){
                    owner();var pos=controller.snapshot();
                    return new PlayerBlockUse.View(0,pos.loaded(),pos.position(),pos.profile().body().pose(),pos.profile().body().scale(),
                            4.5,pos.profile().mode(),pos.awaitingTeleport(),false,false);
                }
                public PlayLevelInfoPackets.Stack held(PlayerBlockUse.Hand hand){return projection.current(hand);}
                public OptionalInt blockAt(int dimension,calcite.game.BlockPos p){
                    owner();eq(dimension,0);var at=BlockPos.unpack(p.pack());
                    return editable(at)?OptionalInt.of(lighting.blockState(at)):OptionalInt.empty();
                }
                public int minimumY(int dimension){return -64;}
                public int maximumY(int dimension){return -49;}
                public String itemId(PlayLevelInfoPackets.Stack stack){return stack.item()==GLOWSTONE_ITEM?"minecraft:glowstone":"";}
                public Void preparePlacement(PlayerBlockUse.Interaction<PlayLevelInfoPackets.Stack> click){return null;}
                public PlayerBlockUse.BlockResult useWithItem(PlayerBlockUse.Interaction<PlayLevelInfoPackets.Stack> click,Void unused,
                        PlayerBlockUse.Effects<PlayLevelInfoPackets.Stack> result){return PlayerBlockUse.BlockResult.PASS;}
                public PlayerBlockUse.BlockResult useWithoutItem(PlayerBlockUse.Interaction<PlayLevelInfoPackets.Stack> click,Void unused,
                        PlayerBlockUse.Effects<PlayLevelInfoPackets.Stack> result){return PlayerBlockUse.BlockResult.PASS;}
                public boolean useItem(PlayerBlockUse.Interaction<PlayLevelInfoPackets.Stack> click,Void unused,
                        PlayerBlockUse.Effects<PlayLevelInfoPackets.Stack> result){
                    var accepted=placement.place(click,player());
                    if(accepted.isEmpty())return false;
                    var committed=accepted.get();
                    eq(committed.previousState(),0);eq(committed.block().packedPosition(),LAMP.pack());
                    eq(lighting.lightValue(false,WEST_LIGHT),14);
                    require(edit.compareAndSet(null,committed),"exactly one authoritative placement");
                    placeCount.incrementAndGet();effects.edited(committed);
                    return true;
                }
                public void sendBlockIn(int dimension,calcite.game.BlockPos p){
                    var state=blockAt(dimension,p);
                    if(state.isPresent())effects.correct(BlockPos.unpack(p.pack()),state.getAsInt());
                }
                public boolean blockItem(PlayLevelInfoPackets.Stack stack){return projection.fullCubeState(stack).isPresent();}
                public void acknowledge(int sequence){owner();effects.acknowledge(sequence);}
            });
        }
        private PlayDigIngress diggingRoute()throws IOException{
            var facts=Mining.Blocks.builtin();
            var attrs=new Mining.Attributes(){
                public double efficiency(){return 0;}
                public double breakSpeed(){return 1;}
                public double submergedSpeed(){return .2;}
            };
            return new PlayDigIngress(effects->new PlayerDigging(new PlayerDigging.World(){
                public PlayerDigging.View player(){
                    owner();var pos=controller.snapshot();
                    return new PlayerDigging.View(entity,0,pos.loaded(),pos.position(),pos.profile().body().pose(),
                            pos.profile().body().scale(),4.5,pos.profile().mode(),true,true,0);
                }
                public PlayerDigging.Equipment equipment(){
                    return new PlayerDigging.Equipment(true,null,attrs,false,controller.snapshot().physics().onGround(),-1,-1,false);
                }
                public PlayerDigging.Cell state(int dimension,calcite.game.BlockPos p){
                    owner();eq(dimension,0);
                    var at=BlockPos.unpack(p.pack());
                    if(!at.chunk().equals(CHUNK)||p.y()<-64||p.y()>=-48)return null;
                    int value=lighting.blockState(at);
                    int template=switch(value){case GLOWSTONE -> GLOWSTONE_BLOCK;case 0,1 -> value;
                        default -> throw new AssertionError("unsupported fixture block identity "+value);};
                    return new PlayerDigging.Cell(value,template,facts.hardness(template),value==0,false);
                }
                public int maximumY(int d){return -49;}
                public PlayerDigging.BreakOutcome breakBlock(PlayerDigging.Target target){
                    owner();eq(target.player().entity(),entity);
                    if(target.state().air())return PlayerDigging.BreakOutcome.NOT_BROKEN;
                    eq(target.block().pack(),LAMP.pack());eq(target.state().state(),GLOWSTONE);
                    eq(lighting.lightValue(false,WEST_LIGHT),14);
                    var committed=lighting.replaceBlock(BlockPos.unpack(target.block().pack()),0).orElseThrow();
                    eq(committed.previousState(),GLOWSTONE);eq(lighting.lightValue(false,WEST_LIGHT),0);
                    require(edit.compareAndSet(null,committed),"exactly one authoritative world edit");
                    breakCount.incrementAndGet();effects.edited(committed);
                    return PlayerDigging.BreakOutcome.BROKEN;
                }
                public void sendAck(PlayerDigging.View player,int sequence){owner();effects.acknowledge(sequence);}
                public void sendUpdate(PlayerDigging.View player,calcite.game.BlockPos p,int visibleState){
                    owner();effects.correct(BlockPos.unpack(p.pack()),visibleState);
                }
            },facts),placing?this::placementRoute:null);
        }
        public void closed(Result authenticated, BoundedPlayTranscript.CloseInfo info){
            owner();eq(authenticated.profile(),PROFILE);require(activePlayers.remove(PROFILE.id()),"close removed installed player");
            require(closed.compareAndSet(null,info),"owner cleanup called exactly once");
        }
    }
    private static LoginConfigurationSession.SpawnPreparation prepared(ConfigSpawnBridge bridge,Host host){
        return auth->{
            var prepared=bridge.prepare(auth);
            return new LoginConfigurationSession.PreparedSpawn(){
                public PlayJoinBootstrap.Bootstrap admit(Result finalAuth)throws IOException{return prepared.admit(finalAuth);}
                public Optional<PlayPreChunkJoin> preChunkTail(Result finalAuth){eq(finalAuth.profile(),PROFILE);return Optional.of(host.tail.get());}
                public void close()throws IOException{prepared.close();}
            };
        };
    }
    private static final class Client {
        private InputStream in;private OutputStream out;
        private TcpFrameCodec frames=TcpFrameCodec.uncompressed();
        Client(Socket socket)throws IOException{in=socket.getInputStream();out=socket.getOutputStream();}
        void send(byte[] body)throws IOException{frames.write(out,body);out.flush();}
        byte[] receive()throws IOException{byte[] b=frames.read(in);if(b==null)throw new EOFException("fixture client expected packet");return b;}
        String name(byte[] b)throws IOException{return PacketRegistry.name(PLAY,CLIENTBOUND,new PacketReader(b).varInt());}
        void configure()throws Exception{
            send(LoginPackets.writeHello(new LoginPackets.Hello(PROFILE.name(),CLAIMED)));
            var server=LoginPackets.readServerKey(receive());var client=SessionCrypto.generateKey();
            var keys=SessionCrypto.derive(779,server.salt(),true,false,client,PROFILE.name(),server.publicKey(),server.serverId());
            send(LoginPackets.writeClientKey(new LoginPackets.ClientKey(client.getPublic().getEncoded(),keys.integrityDigest())));
            eq(LoginPackets.readApplyOptions(receive()),LoginPackets.ENCRYPTION);send(LoginPackets.writeOptionsApplied());
            in=new CipherInputStream(in,keys.cipher(true,false));out=new CipherOutputStream(out,keys.cipher(false,true));
            eq(LoginPackets.readCompression(receive()),THRESHOLD);
            var finished=LoginPackets.readFinished(receive());eq(finished.profile(),PROFILE);eq(finished.sessionId(),SERVER);
            send(LoginPackets.writeLoginAcknowledged());frames=new TcpFrameCodec(THRESHOLD);
            ConfigurationPackets.readCustomPayload(CLIENTBOUND,receive());ConfigurationPackets.readEnabledFeatures(receive());
            eq(ConfigurationPackets.readKnownPacks(CLIENTBOUND,receive()),List.of(CORE));
            send(ConfigurationPackets.writeKnownPacks(SERVERBOUND,List.of(CORE)));
            ConfigurationPackets.readTags(receive());
            require(Arrays.equals(receive(),ConfigurationPackets.finish()),"finish after prepared FULL chunk");
        }
    }

    enum End { HALF_CLOSE, MALFORMED_INGRESS, COORDINATOR_STOP, CROSS_CHUNK, DIG_SAVE, PLACE_SAVE, ORB_TRACKING, JOIN_EFFECTS }
    private static void run(Path folder, End ending)throws Exception{
        boolean crossing=ending==End.CROSS_CHUNK;
        boolean digging=ending==End.DIG_SAVE,placing=ending==End.PLACE_SAVE;
        var disk=save(folder,crossing,digging,placing);var data=disk.feed.read(CHUNK).orElseThrow();
        boolean joinEffects=ending==End.JOIN_EFFECTS;
        var world=new World(data);var host=new Host(world,disk,crossing,digging,placing,ending==End.ORB_TRACKING,joinEffects);
        var bridge=new ConfigSpawnBridge(host,2,Duration.ofSeconds(4));
        var play=new BoundedPlayTranscript(host,32,4,Duration.ofSeconds(3));
        var stop=new AtomicBoolean();
        var verifierCalls=new AtomicInteger();
        var config=new LoginConfigurationSession.Configuration("calcite",List.of("minecraft:vanilla"),List.of(CORE),List.of(),List.of());
        var login=new LoginConfigurationSession((name,digest,peer)->{
            require(peer.isLoopbackAddress()&&name.equals(PROFILE.name())&&digest.matches("[0-9A-V]{40}"),"verifier test inputs");
            verifierCalls.incrementAndGet();return Optional.of(PROFILE);
        },config,SERVER,THRESHOLD,true);
        try(var listener=new ServerSocket();var socket=new Socket();var sockets=Executors.newVirtualThreadPerTaskExecutor();
            var owner=Executors.newSingleThreadExecutor()){
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(),0));listener.setSoTimeout(5000);
            var tick=owner.submit(()->{
                try{
                    while(!stop.get()){long now=System.nanoTime()/1_000_000;bridge.tick();play.tick(now);host.prepareSaveOnOwner();Thread.sleep(5);}
                }finally{play.shutdownOnCoordinator();bridge.shutdownOnCoordinator();}
                return null;
            });
            try{
                var returnValue=sockets.submit(()->{
                    try(var peer=listener.accept()){
                        peer.setSoTimeout(5000);
                        return login.runWithPlayConversation(peer.getInputStream(),peer.getOutputStream(),peer.getInetAddress(),prepared(bridge,host), (auth,channel)->{
                            play.run(auth,new BoundedPlayTranscript.PacketChannel(){
                                public byte[] receive()throws IOException{return channel.receive();}
                                public void send(byte[] packet)throws IOException{channel.send(packet);}
                                public void stopReading()throws IOException{if(!peer.isInputShutdown())peer.shutdownInput();}
                            });
                        });
                    }
                });
                socket.connect(listener.getLocalSocketAddress(),4000);socket.setSoTimeout(5000);
                var client=new Client(socket);client.configure();eq(host.admitted.get(),0);eq(host.opened.get(),0);
                client.send(ConfigurationPackets.acceptedFinish());
                var names=new ArrayList<String>();PlayJoinBootstrap.PlayerPosition position=null;
                var joinReference=joinEffects?joinEffectBodies():List.<byte[]>of();
                if(joinEffects)eq(joinReference.size(),5);
                for(int i=0;i<(joinEffects?24:22);i++){
                    var bytes=client.receive();var name=client.name(bytes);names.add(name);
                    if(joinEffects&&i>=19)
                        require(Arrays.equals(bytes,joinReference.get(i-19)),"native pre-chunk effects order and bytes "+i);
                    if(i==0){var joined=PlayJoinPackets.readLogin(bytes);eq(joined.entityId(),500);require(joined.onlineMode(),"verifier comes before admission");
                        eq(joined.spawn().mode(),digging?PlayJoinPackets.GameMode.CREATIVE:PlayJoinPackets.GameMode.SURVIVAL);}
                    if(name.equals("player_position"))position=PlayJoinBootstrap.readPosition(bytes);
                    if(placing&&name.equals("container_set_content")){
                        var inventory=PlayLevelInfoPackets.readContent(bytes);
                        eq(inventory.slots().get(36),new PlayLevelInfoPackets.Stack(2,GLOWSTONE_ITEM));
                    }
                    if(name.equals("set_chunk_cache_center"))eq(PlayWorldPackets.readChunkCenter(bytes),new PlayWorldPackets.ChunkCenter(0,0));
                }
                var expectedNames=new ArrayList<>(List.of("login","change_difficulty","player_abilities","set_held_slot","update_recipes","entity_event","commands",
                        "recipe_book_settings","recipe_book_add","player_position","server_data","player_info_update","player_info_update",
                        "initialize_border","set_time","set_default_spawn_position","game_event","ticking_state","ticking_step",
                        "set_chunk_cache_center","post_effects","container_set_content"));
                if(joinEffects)expectedNames.addAll(20,List.of("update_mob_effect","update_mob_effect"));
                eq(names,expectedNames);
                if(position==null)throw new AssertionError("no initial teleport");
                if(crossing){
                    var observed=new HashSet<ChunkPos>();
                    while(observed.size()<3){
                        for(var c:parseBatch(client,disk.feed))require(observed.add(c),"initial chunk sent once");
                        client.send(PlayWorldPackets.writeBatchAcknowledged(25));
                    }
                    eq(observed,Set.of(WEST,CHUNK,EAST));
                }else{
                    eq(parseBatch(client,disk.feed),List.of(CHUNK));
                }
                switch(ending){
                    case CROSS_CHUNK -> {
                        var east=new Vec3(16.25,-63,.5);
                        eq(position.x(),15.5);
                        client.send(PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(position.teleportId(),position.x(),position.y(),position.z(),position.yaw(),position.pitch())));
                        client.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
                        client.send(PlayMovementPackets.write(new PlayMovementPackets.PositionRotation(east.x(),east.y(),east.z(),23,7,1)));
                        client.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                        eq(PlayWorldPackets.readChunkCenter(client.receive()),new PlayWorldPackets.ChunkCenter(1,0));
                        for(int z=-3;z<=3;z++){
                            var body=client.receive();eq(client.name(body),"forget_level_chunk");
                            var reader=new PacketReader(body);reader.varInt();
                            eq(ChunkPos.unpack(reader.i64()),new ChunkPos(-3,z));reader.finish();
                        }
                        eq(parseBatch(client,disk.feed),List.of(NEW_EDGE));
                        client.send(PlayWorldPackets.writeBatchAcknowledged(25));
                        socket.shutdownOutput();
                        eq(returnValue.get(8,TimeUnit.SECONDS).profile(),PROFILE);
                        var snapshot=host.snapshot.get();
                        eq(snapshot.position(),east);eq(snapshot.facing(),new AuthoritativeMovement.Angles(23,7));
                        require(snapshot.loaded()&&!snapshot.awaitingTeleport(),"crossed boundary authoritatively");
                    }
                    case HALF_CLOSE, JOIN_EFFECTS -> {
                        client.send(PlayWorldPackets.writeBatchAcknowledged(25));
                        client.send(PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(position.teleportId(),position.x(),position.y(),position.z(),position.yaw(),position.pitch())));
                        client.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
                        client.send(PlayMovementPackets.write(new PlayMovementPackets.Rotation(37,12,1)));
                        client.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                        socket.shutdownOutput(); // Owner must drain even if inbound isn't processed yet.
                        eq(returnValue.get(8,TimeUnit.SECONDS).profile(),PROFILE);
                        var snapshot=host.snapshot.get();
                        require(snapshot.loaded()&&!snapshot.awaitingTeleport(),"auth teleport and player-loaded reached motion owner before drain: "+snapshot);
                        eq(snapshot.facing(),new AuthoritativeMovement.Angles(37,12));
                        eq(snapshot.position(),new Vec3(.5,-63,.5));
                    }
                    case MALFORMED_INGRESS -> {
                        byte[] ack=PlayWorldPackets.writeBatchAcknowledged(25);
                        client.send(Arrays.copyOf(ack,ack.length-1)); // A framed packet with a truncated float.
                        try{returnValue.get(8,TimeUnit.SECONDS);throw new AssertionError("invalid ACK accepted");}
                        catch(ExecutionException rejected){require(rejected.getCause() instanceof calcite.wire.ProtocolException,"expected protocol denial: "+rejected);}
                        require(!host.snapshot.get().loaded(),"invalid input did not load the player");
                    }
                    case DIG_SAVE -> {
                        byte[] oldCenter=stored(folder,CHUNK),oldWest=stored(folder,WEST_LIGHT.chunk());
                        client.send(PlayWorldPackets.writeBatchAcknowledged(25));
                        client.send(PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(position.teleportId(),position.x(),position.y(),position.z(),position.yaw(),position.pitch())));
                        client.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
                        client.send(PlayBlockActionPackets.writeAction(new PlayBlockActionPackets.PlayerAction(
                                PlayerDigging.Action.START_DESTROY_BLOCK.ordinal(),new BlockPos(15,-60,15).pack(),1,9)));
                        eq(PlayBlockActionPackets.readResponse(client.receive()),new PlayBlockActionPackets.Ack(9));
                        eq(host.breakCount.get(),0);
                        client.send(PlayBlockActionPackets.writeAction(new PlayBlockActionPackets.PlayerAction(
                                PlayerDigging.Action.START_DESTROY_BLOCK.ordinal(),LAMP.pack(),1,10)));
                        eq(PlayBlockActionPackets.readResponse(client.receive()),new PlayBlockActionPackets.Update(LAMP.pack(),0));
                        byte[] publishedLight=client.receive();
                        eq(ChunkPacket.LightUpdate.decode(publishedLight).position(),CHUNK);
                        // The light changed in neighbors as well, but the client has only been sent the center.
                        eq(PlayBlockActionPackets.readResponse(client.receive()),new PlayBlockActionPackets.Ack(10));
                        var edit=host.edit.get();
                        require(edit.light().stream().anyMatch(u->u.position().equals(WEST_LIGHT.chunk())),"live relight crosses west chunk");
                        eq(host.breakCount.get(),1);
                        require(Arrays.equals(oldCenter,stored(folder,CHUNK))&&Arrays.equals(oldWest,stored(folder,WEST_LIGHT.chunk())),
                                "gameplay edit did not write the region files");
                        host.saveRequested.set(true);
                        var plan=host.savePlan.get(5,TimeUnit.SECONDS);
                        require(plan.chunks().containsAll(List.of(CHUNK,WEST_LIGHT.chunk())),"write plan retains cross-region light");
                        require(Arrays.equals(oldCenter,stored(folder,CHUNK)),"preparing owner plan does not change disk");
                        sockets.submit(()->{writePlan(folder,plan,SAVE_TIMESTAMP);return null;}).get(5,TimeUnit.SECONDS);
                        var fresh=SavedLightingWorld.open(disk.feed,CHUNK).orElseThrow();
                        eq(fresh.blockState(LAMP),0);eq(fresh.blockState(new BlockPos(0,-64,0)),1);
                        eq(fresh.lightValue(false,WEST_LIGHT),0);
                        require(Arrays.equals(publishedLight,new ChunkPacket.LightUpdate(CHUNK,fresh.snapshot(CHUNK).orElseThrow().light()).encode()),
                                "reopened chunk light equals the encrypted published update");
                        try(var region=AnvilRegionFile.openReadOnly(folder,0,0)){
                            var document=ChunkNbtDocument.readFrom(region,CHUNK).orElseThrow();
                            eq(document.tag().children().get("test:untouched"),PRESERVED);
                        }
                        socket.shutdownOutput();
                        eq(returnValue.get(8,TimeUnit.SECONDS).profile(),PROFILE);
                    }
                    case PLACE_SAVE -> {
                        byte[] before=stored(folder,CHUNK);
                        client.send(PlayWorldPackets.writeBatchAcknowledged(25));
                        client.send(PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(position.teleportId(),position.x(),position.y(),position.z(),position.yaw(),position.pitch())));
                        client.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
                        // UP on the floor would put a full block through the player, and must only repair its prediction.
                        use(client,FLOOR,41);
                        update(client,FLOOR,1);update(client,ORIGIN,0);
                        eq(PlayBlockActionPackets.readResponse(client.receive()),new PlayBlockActionPackets.Ack(41));
                        eq(host.placeCount.get(),0);eq(host.observedHeldCount.get(),2);
                        // The top of the real saved support is clear and reachable.
                        use(client,SUPPORT,42);
                        update(client,LAMP,GLOWSTONE);
                        byte[] published=client.receive();
                        eq(ChunkPacket.LightUpdate.decode(published).position(),CHUNK);
                        update(client,SUPPORT,1);update(client,LAMP,GLOWSTONE);
                        eq(PlayBlockActionPackets.readResponse(client.receive()),new PlayBlockActionPackets.Ack(42));
                        eq(host.placeCount.get(),1);eq(host.observedHeldCount.get(),1);
                        require(host.edit.get().light().stream().anyMatch(u->u.position().equals(WEST_LIGHT.chunk())),"placement light crosses west chunk");
                        // Same hit now refers to an occupied destination, never consume the second stack unit.
                        use(client,SUPPORT,43);update(client,SUPPORT,1);update(client,LAMP,GLOWSTONE);
                        eq(PlayBlockActionPackets.readResponse(client.receive()),new PlayBlockActionPackets.Ack(43));
                        eq(host.placeCount.get(),1);eq(host.observedHeldCount.get(),1);
                        require(Arrays.equals(before,stored(folder,CHUNK)),"ordinary placement does not auto-save");
                        host.saveRequested.set(true);var plan=host.savePlan.get(5,TimeUnit.SECONDS);
                        require(plan.chunks().containsAll(List.of(CHUNK,WEST_LIGHT.chunk())),"placement saves west light as well as changed block");
                        sockets.submit(()->{writePlan(folder,plan,SAVE_TIMESTAMP);return null;}).get(5,TimeUnit.SECONDS);
                        var reopened=SavedLightingWorld.open(disk.feed,CHUNK).orElseThrow();
                        eq(reopened.blockState(SUPPORT),1);eq(reopened.blockState(LAMP),GLOWSTONE);
                        eq(reopened.blockState(ORIGIN),0);eq(reopened.lightValue(false,WEST_LIGHT),14);
                        require(Arrays.equals(published,new ChunkPacket.LightUpdate(CHUNK,reopened.snapshot(CHUNK).orElseThrow().light()).encode()),
                                "placed block relight survives reopen byte-for-byte");
                        socket.shutdownOutput();
                        eq(returnValue.get(8,TimeUnit.SECONDS).profile(),PROFILE);
                    }
                    case ORB_TRACKING -> {
                        // parseBatch above had to receive the stored column and batch finish first.
                        // Play starts before the client acknowledges the batch or declares player_loaded.
                        try(var expected=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                                LoopbackPlayTranscriptTest.class.getResourceAsStream("/wire/orb-owner-779.hex"))))){
                            orbBodies(client,expected,4);
                            host.orbPaired.set(true);
                            host.orbSamples.add(Host.orbFrame(.875,.125,true));
                            orbBodies(client,expected,2);
                            host.orbSamples.add(Host.orbFrame(33,.125,true));
                            orbBodies(client,expected,1);
                            host.orbSamples.add(Host.orbFrame(.9375,.125,true));
                            orbBodies(client,expected,4);
                            host.orbSamples.add(new PlayOrbTracking.Removed());
                            orbBodies(client,expected,1);
                            eq(expected.readLine(),null);
                        }
                        int calls=host.orbCallbacks.get();
                        // The same lease cannot silently accept another entity after removal.
                        host.orbSamples.add(Host.orbFrame(.75,0,true));
                        client.send(PlayWorldPackets.writeBatchAcknowledged(25));
                        socket.shutdownOutput();
                        eq(returnValue.get(8,TimeUnit.SECONDS).profile(),PROFILE);
                        eq(host.orbCallbacks.get(),calls);
                        eq(host.orbSamples.size(),1);
                        eq(socket.getInputStream().read(),-1);
                    }
                    case COORDINATOR_STOP -> {
                        // Leave the client up and the server reader waiting. Owner shutdown must
                        // interrupt only the read and still let the result/free resources finish.
                        stop.set(true);tick.get(5,TimeUnit.SECONDS);
                        eq(returnValue.get(8,TimeUnit.SECONDS).profile(),PROFILE);
                    }
                }
                eq(verifierCalls.get(),1);eq(host.admitted.get(),1);eq(host.opened.get(),1);
                require(!play.connected(),"transport released after owner drain");
                long limit=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
                while(bridge.pending()>0&&System.nanoTime()<limit)Thread.sleep(5);
                eq(bridge.pending(),0);eq(world.requested,1);require(world.marked>0,"ready entities check reached");
                var closed=host.closed.get();
                require(closed!=null&&host.activePlayers.isEmpty(),"owner open/close paired without a ghost player");
                eq(closed.reason(),switch(ending){
                    case CROSS_CHUNK, HALF_CLOSE, DIG_SAVE, PLACE_SAVE, ORB_TRACKING, JOIN_EFFECTS -> BoundedPlayTranscript.CloseReason.PEER_EOF;
                    case MALFORMED_INGRESS -> BoundedPlayTranscript.CloseReason.REJECTED_PACKET;
                    case COORDINATOR_STOP -> BoundedPlayTranscript.CloseReason.OWNER_SHUTDOWN;
                });
                eq(closed.snapshot(),host.snapshot.get());
                require(closed.failure().isPresent()==(ending==End.MALFORMED_INGRESS),"cleanup failure classification");
            }finally{stop.set(true);tick.get(5,TimeUnit.SECONDS);}
        }
    }
    private static List<byte[]> joinEffectBodies()throws IOException{
        // Native saved effects and the surrounding cache, post-effect and inventory packet writers.
        try(var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                LoopbackPlayTranscriptTest.class.getResourceAsStream("/wire/join-effects-779.hex"))))){
            return reader.lines().map(HexFormat.of()::parseHex).toList();
        }
    }
    private static void use(Client client,BlockPos clicked,int sequence)throws IOException{
        client.send(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0,clicked.pack(),1,.5f,1f,.5f,false,false,sequence)));
    }
    private static void update(Client client,BlockPos p,int state)throws IOException{
        eq(PlayBlockActionPackets.readResponse(client.receive()),new PlayBlockActionPackets.Update(p.pack(),state));
    }
    private static void orbBodies(Client client,BufferedReader expected,int count)throws IOException{
        for(int i=0;i<count;i++){
            var nativeBody=expected.readLine();
            if(nativeBody==null)throw new EOFException("missing native orb body");
            eq(HexFormat.of().formatHex(client.receive()),nativeBody);
        }
    }
    private static List<ChunkPos> parseBatch(Client client,SavedChunkFeed feed)throws Exception{
        PlayWorldPackets.readBatchStart(client.receive());
        var positions=new ArrayList<ChunkPos>();
        for(;;){
            byte[] body=client.receive();String name=client.name(body);
            if(name.equals("chunk_batch_finished")){eq(PlayWorldPackets.readBatchFinish(body),positions.size());return positions;}
            eq(name,"level_chunk_with_light");
            var p=ChunkPacket.decode(body).position();
            require(Arrays.equals(body,feed.read(p).orElseThrow().encode()),"exact stored Anvil packet body at "+p);
            positions.add(p);
        }
    }
    public static void main(String[] args)throws Exception{
        Path temp=Files.createTempDirectory("calcite-loopback-play");
        try{for(var end:End.values())run(temp.resolve(end.name()),end);}
        finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("Loopback: encrypted compressed 22-packet join, exact Anvil batches across cache-center/forget update, Play ingress, owner open/close and drain passed");
        System.out.println("Loopback orb: stored chunk precedes tracking, 12 native bodies across pair/move/range-loss/re-pair/removal");
        System.out.println("Loopback saved world edit: creative reach check, glowstone removal, scoped light update and ACK, explicit cross-region save and exact reopen passed");
        System.out.println("Loopback ordinary placement: body/occupancy denial, survival consumption, scoped cross-region light and exact saved reopen passed");
        System.out.println("Loopback join effects: two native non-blended effect bodies between cache center and post-effects before the first chunk");
        System.out.println("ok");
    }
}
