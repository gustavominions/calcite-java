package calcite.runtime;

import calcite.game.*;
import calcite.wire.*;
import calcite.wire.ProtocolException;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.world.*;
import javax.crypto.CipherInputStream;
import javax.crypto.CipherOutputStream;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;
import static calcite.wire.MinecraftProtocol.State.PLAY;
import static calcite.runtime.SavedPlayerPosition.Position;
import static calcite.runtime.SavedPlayerPosition.Rotation;

public final class PlayerReconnectTest {
    private static final int THRESHOLD=24;
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos CHUNK=new ChunkPos(0,0);
    private static final calcite.world.BlockPos SPAWN=new calcite.world.BlockPos(0,-63,0);
    private static final LoginPackets.Profile A=new LoginPackets.Profile(new UUID(101,1),"FirstPlayer",List.of());
    private static final LoginPackets.Profile B=new LoginPackets.Profile(new UUID(101,2),"OtherPlayer",List.of());
    private static final ConfigurationPackets.KnownPack CORE=new ConfigurationPackets.KnownPack("minecraft","core","26.4.1");
    private static final String RELOAD_REGISTRY="minecraft:world_clock";
    private static final Vec3 RELOAD_VELOCITY=new Vec3(.0625,-.125,.25);
    private static final UUID SERVER=new UUID(7,8),CLAIMED=new UUID(9,10);
    private static void require(boolean yes,String detail){if(!yes)throw new AssertionError(detail);}
    private static void eq(Object x,Object want){if(!Objects.equals(x,want))throw new AssertionError(x+" != "+want);}
    private static void until(java.util.function.BooleanSupplier complete)throws Exception{
        long limit=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while(!complete.getAsBoolean()&&System.nanoTime()<limit)Thread.sleep(5);
        require(complete.getAsBoolean(),"timed out waiting for authoritative state");
    }

    private static final class Fixture implements PlayerPlacement.LevelAccess {
        final PlayerSaveFiles saves;
        final SavedChunkFeed feed;
        final ChunkPacket preloaded;
        final ExecutorService disk;
        final Set<UUID> active=ConcurrentHashMap.newKeySet();
        final AtomicInteger numbers=new AtomicInteger(700),authChecks=new AtomicInteger();
        final ConcurrentLinkedQueue<Peer> peers=new ConcurrentLinkedQueue<>();
        final Map<UUID,CompletableFuture<Void>> pendingSaves=new ConcurrentHashMap<>();
        final AtomicBoolean holdFirstSave=new AtomicBoolean(true);
        final AtomicReference<BoundedPlayTranscript.SwingViewer> originalOtherViewer=new AtomicReference<>();
        volatile boolean useStaleTracker;
        final CountDownLatch firstSaveEntered=new CountDownLatch(1), firstSaveRelease=new CountDownLatch(1), reconnectWaiting=new CountDownLatch(1);
        Fixture(Path root, ExecutorService disk)throws Exception{
            this.disk=disk;
            saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            for(var player:List.of(A,B)){
                saves.save(player.id(),PlayerSaveFiles.withPose(new NbtCodec.CompoundTag(Map.of("FixtureOwner",new NbtCodec.StringTag(player.name()))),
                        DIM,new Position(.5,-63,.5),new Rotation(0,0)));
            }
            Path dir=root.resolve("region");
            var names=VanillaWorldRegistries.v26_4_1();
            var stone=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,names.blockStates().size(),0);stone.set(0,0,0,1);
            var sec=ChunkSectionNbt.create(-4).withPalette(RuntimePalette.Kind.BLOCK_STATES,names.blockStates(),stone);
            var data=new LinkedHashMap<>(ChunkNbtDocument.createFull(CHUNK,-4).withSection(sec).tag().children());
            data.put("isLightOn",new NbtCodec.ByteTag((byte)1));
            try(var file=AnvilRegionFile.open(dir,0,0,true)){
                file.write(CHUNK,NbtCodec.writeNamed(new NbtCodec.Named("",new NbtCodec.CompoundTag(data))),AnvilCompression.DEFLATE);
            }
            feed=SavedChunkFeed.vanilla(dir,new SavedChunkFeed.Dimension(-64,1,true),(c,e)->Optional.empty());
            preloaded=feed.read(CHUNK).orElseThrow();
        }
        public List<String> dimensions(){return List.of(DIM);}
        public PlayerPlacement.Spawn worldSpawn(){return new PlayerPlacement.Spawn(DIM,SPAWN,new Rotation(0,0));}
        public boolean worldSpawnPending(){return false;}
        public double distanceToBorder(String d,int x,int z){return 29_999_984;}
        public void requestSearchChunk(String d,ChunkPos c){throw new AssertionError("fixture known pose");}
        public boolean full(String d,ChunkPos c){return d.equals(DIM)&&c.equals(preloaded.position());}
        public void touchSearchChunk(String d,ChunkPos c){throw new AssertionError("fixture known pose");}
        public OptionalInt safeColumnY(String d,int x,int z){throw new AssertionError("fixture known pose");}
        public int fixupHeight(String d,calcite.world.BlockPos p){throw new AssertionError("fixture known pose");}
        public void requestSpawnArea(String d,ChunkPos c,int n){eq(c,CHUNK);eq(n,3);}
        public int loadingLevel(String d,ChunkPos c){return full(d,c)?33:34;}
        public void updateEntities(String d,ChunkPos c,int n){}
        public boolean entitiesLoaded(String d,ChunkPos c){return full(d,c);}
        public void keepSpawnArea(String d,ChunkPos c,int n){}
        void saveLater(LoginPackets.Profile profile,NbtCodec.CompoundTag original,AuthoritativeMovement.Snapshot end){
            var p=end.position();var r=end.facing();
            var doc=PlayerSaveFiles.withPose(original,DIM,new Position(p.x(),p.y(),p.z()),new Rotation(r.yaw(),r.pitch()));
            pendingSaves.put(profile.id(),CompletableFuture.runAsync(()->{
                try{
                    if(profile.equals(A)&&holdFirstSave.compareAndSet(true,false)){
                        firstSaveEntered.countDown();
                        if(!firstSaveRelease.await(7,TimeUnit.SECONDS))throw new IOException("fixture save gate timed out");
                    }
                    saves.save(profile.id(),doc);
                }catch(InterruptedException e){Thread.currentThread().interrupt();throw new CompletionException(e);}
                catch(IOException e){throw new UncheckedIOException(e);}
            },disk));
        }
        NbtCodec.CompoundTag initial(LoginPackets.Profile profile)throws IOException{
            var f=pendingSaves.get(profile.id());
            if(f!=null)try{if(!f.isDone())reconnectWaiting.countDown();f.get(6,TimeUnit.SECONDS);}
            catch(InterruptedException e){Thread.currentThread().interrupt();throw new InterruptedIOException();}
            catch(ExecutionException|TimeoutException e){throw new IOException("prior save did not finish",e);}
            return saves.load(profile.id()).orElseThrow().data();
        }
    }

    // Independently owned, vanilla no-component test stacks; the menu/binding are production classes.
    private static final class FixtureInventory implements InventoryMenu.World<PlayLevelInfoPackets.Stack> {
        private static final PlayContainerPackets.Bounds BOUNDS=new PlayContainerPackets.Bounds(1686,123);
        private static final int STONE=1; // 26.4.1 verified in inventory-native-26.4.1.tsv
        private static final PlayLevelInfoPackets.Stack EMPTY=PlayLevelInfoPackets.Stack.empty();
        private static final PlayContainerPackets.StackCodec<PlayLevelInfoPackets.Stack> STACKS=new PlayContainerPackets.StackCodec<>(){
            public PlayLevelInfoPackets.Stack read(PacketReader r)throws ProtocolException{
                int count=r.varInt();if(count==0)return null;
                int item=r.varInt();
                if(r.varInt()!=0||r.varInt()!=0)throw new ProtocolException("unexpected components in fixture");
                return new PlayLevelInfoPackets.Stack(count,item);
            }
            public void write(PacketWriter w,PlayLevelInfoPackets.Stack s){
                w.varInt(s==null?0:s.count());if(s!=null)w.varInt(s.item()).varInt(0).varInt(0);
            }
        };
        final Thread owner=Thread.currentThread();
        final PlayerInventory<PlayLevelInfoPackets.Stack> slots=new PlayerInventory<>();
        final InventoryMenu<PlayLevelInfoPackets.Stack> menu;
        final AtomicInteger activity=new AtomicInteger(),closeCalls=new AtomicInteger();
        PlayLevelInfoPackets.Stack carried;
        PlayLevelInfoPackets.Content preChunk;
        java.util.function.Consumer<byte[]> output;
        FixtureInventory(int initialState,int initialCount){
            slots.setMenuSlot(36,stack(initialCount));
            menu=new InventoryMenu<>(this,initialState);menu.initialize();
        }
        PlayInventoryIngress route(){
            onOwner();
            return new PlayInventoryIngress(out->{require(output==null,"only one installed inventory route");output=out;return menu;},BOUNDS);
        }
        void onOwner(){eq(Thread.currentThread(),owner);}
        public boolean ready(){onOwner();return true;}
        public void acted(){onOwner();activity.incrementAndGet();}
        public PlayLevelInfoPackets.Stack slot(int n){onOwner();return slots.menuSlot(n);}
        public PlayLevelInfoPackets.Stack carried(){onOwner();return carried;}
        public void setSlot(int n,PlayLevelInfoPackets.Stack value){onOwner();slots.setMenuSlot(n,value);}
        public void setCarried(PlayLevelInfoPackets.Stack value){onOwner();carried=value;}
        public PlayLevelInfoPackets.Stack withCount(PlayLevelInfoPackets.Stack value,int count){return new PlayLevelInfoPackets.Stack(count,value.item());}
        public int count(PlayLevelInfoPackets.Stack value){return value.count();}
        public boolean sameStack(PlayLevelInfoPackets.Stack a,PlayLevelInfoPackets.Stack b){return Objects.equals(a,b);}
        public boolean sameComponents(PlayLevelInfoPackets.Stack a,PlayLevelInfoPackets.Stack b){return a.item()==b.item();}
        public boolean mayPickup(int n){return true;}
        public boolean mayPlace(int n,PlayLevelInfoPackets.Stack value){return true;}
        public int itemMaximum(PlayLevelInfoPackets.Stack value){return 64;}
        public int slotMaximum(int n,PlayLevelInfoPackets.Stack value){return 64;}
        public PlayContainerPackets.HashedStack hashVisible(PlayLevelInfoPackets.Stack value){
            return new PlayContainerPackets.HashedStack(value.item(),value.count(),Map.of(),Set.of());
        }
        public void sendFull(int state,List<PlayLevelInfoPackets.Stack> values,PlayLevelInfoPackets.Stack cursor){
            onOwner();
            var content=new PlayLevelInfoPackets.Content(0,state,values.stream().map(FixtureInventory::visible).toList(),visible(cursor));
            if(output==null){require(preChunk==null,"join inventory initialized twice");preChunk=content;}
            else try{output.accept(PlayLevelInfoPackets.writeContent(content));}
            catch(ProtocolException p){throw new UncheckedIOException(p);}
        }
        public void sendSlot(int state,int n,PlayLevelInfoPackets.Stack value){
            onOwner();
            try{output.accept(PlayContainerPackets.writeSlot(new PlayContainerPackets.SlotUpdate<>(0,state,(short)n,value),STACKS));}
            catch(ProtocolException p){throw new UncheckedIOException(p);}
        }
        public void sendCursor(PlayLevelInfoPackets.Stack cursor){
            onOwner();
            try{output.accept(PlayContainerPackets.writeCursor(cursor,STACKS));}
            catch(ProtocolException p){throw new UncheckedIOException(p);}
        }
        public void closeInventory(){
            onOwner();
            eq(carried,null);for(int n=0;n<=4;n++)eq(slot(n),null); // Exercise close dispatch, not synthetic crafting/return behavior.
            closeCalls.incrementAndGet();
        }
        static PlayLevelInfoPackets.Stack visible(PlayLevelInfoPackets.Stack v){return v==null?EMPTY:v;}
        static PlayLevelInfoPackets.Stack stack(int count){return new PlayLevelInfoPackets.Stack(count,STONE);}
        static PlayContainerPackets.HashedStack hash(int count){
            return count==0?PlayContainerPackets.HashedStack.EMPTY:new PlayContainerPackets.HashedStack(STONE,count,Map.of(),Set.of());
        }
        static byte[] click(int state,int slot,int button,int changed,int carried)throws ProtocolException{
            return PlayContainerPackets.writeClick(new PlayContainerPackets.Header(0,state,(short)slot,(byte)button,0),
                    new PlayContainerPackets.Predictions(Map.of((short)slot,hash(changed)),hash(carried)),BOUNDS);
        }
    }

    private static final class FixtureHeld implements PlayerHeldInput.World<PlayLevelInfoPackets.Stack> {
        final Peer peer;
        final PlayerHeldInput<PlayLevelInfoPackets.Stack> input=new PlayerHeldInput<>(this);
        final AtomicInteger chosen=new AtomicInteger(), raw=new AtomicInteger(-1), activity=new AtomicInteger();
        final AtomicInteger warns=new AtomicInteger(), epoch=new AtomicInteger(), stopUse=new AtomicInteger();
        final AtomicInteger swings=new AtomicInteger(), resetAttack=new AtomicInteger();
        final AtomicBoolean crouching=new AtomicBoolean();
        final AtomicReference<PlayLevelInfoPackets.Stack> marked=new AtomicReference<>();
        PlayHeldIngress.Effects effects;
        FixtureHeld(Peer peer){this.peer=peer;}
        PlayHeldIngress route(){
            onOwner();
            return new PlayHeldIngress(peer.entity,out->{effects=out;return input;},entity->{
                eq(entity,peer.entity);
                if(peer.f.useStaleTracker)return List.of(Objects.requireNonNull(peer.f.originalOtherViewer.get()));
                var tracked=new ArrayList<BoundedPlayTranscript.SwingViewer>();
                for(var observer:peer.f.peers){
                    if(!observer.play.connected())continue;
                    observer.play.swingViewer().ifPresent(viewer->{
                        if(observer.profile.equals(B))peer.f.originalOtherViewer.compareAndSet(null,viewer);
                        // Exercise explicit self exclusion and duplicates even with a sloppy tracker.
                        tracked.add(viewer);tracked.add(viewer);
                    });
                }
                return tracked;
            });
        }
        void onOwner(){peer.inventory.onOwner();}
        public int selectedSlot(){onOwner();return chosen.get();}
        public void selectSlot(int slot){onOwner();chosen.set(slot);}
        public void advanceHandEpoch(){onOwner();epoch.incrementAndGet();}
        public PlayerBlockUse.Hand usedItemHand(){return PlayerBlockUse.Hand.MAIN;}
        public void stopUsing(){onOwner();stopUse.incrementAndGet();}
        public boolean clientLoaded(){onOwner();return peer.movement.snapshot().loaded();}
        public void rememberInput(int flags){onOwner();raw.set(flags);}
        public boolean sneaking(){onOwner();return crouching.get();}
        public void setSneaking(boolean value){onOwner();crouching.set(value);}
        public void acted(){onOwner();activity.incrementAndGet();}
        public void resetAttackStrength(){onOwner();resetAttack.incrementAndGet();}
        public int entityId(){return peer.entity;}
        public PlayLevelInfoPackets.Stack markedHeld(PlayerBlockUse.Hand hand){
            onOwner();
            return hand==PlayerBlockUse.Hand.MAIN?peer.inventory.slots.selected(chosen.get()):null;
        }
        public NbtCodec.Tag animationComponent(PlayerBlockUse.Hand hand,String key){
            if(chosen.get()!=1||markedHeld(hand)==null||!key.equals(PlayerHeldInput.ATTACK_ANIMATION))return null;
            // Optional registry hook is a fixture; verify that the *actual* selected stack enables its output.
            return new NbtCodec.CompoundTag(Map.of("type",new NbtCodec.StringTag("stab"),"duration",new NbtCodec.IntTag(9)));
        }
        public boolean listensForSlotChange(){return true;}
        public boolean cancelSlotChange(int old,int next){onOwner();eq(old,chosen.get());return next==8;}
        public boolean listensForSwing(){return true;}
        public void playerSwing(PlayerBlockUse.Hand hand,boolean sneak,PlayLevelInfoPackets.Stack stack){
            onOwner();eq(hand,PlayerBlockUse.Hand.MAIN);eq(sneak,crouching.get());marked.set(stack);
        }
        public void warnInvalidSlot(int value){onOwner();eq(value,-1);warns.incrementAndGet();}
        public void sendHeldSlot(int slot){onOwner();effects.correctSelected(slot);}
        public void sendSwing(int entity,PlayerBlockUse.Hand hand,PlayerHeldInput.Animation animation,boolean selfAlso){
            onOwner();require(!selfAlso,"punch already predicted by source");effects.swing(entity,hand,animation,selfAlso);
            swings.incrementAndGet();
        }
    }

    private enum OrbReplay { NONE, READY, NOT_READY, REMOVED }

    private static final class Peer implements ConfigSpawnBridge.Host,BoundedPlayTranscript.Host {
        final Fixture f;
        final LoginPackets.Profile profile;
        String initialBrand;
        boolean observeMod;
        final java.util.concurrent.ConcurrentLinkedQueue<String> modCallbacks=new java.util.concurrent.ConcurrentLinkedQueue<>();
        final ConfigSpawnBridge spawn=new ConfigSpawnBridge(this,1,Duration.ofSeconds(4));
        final BoundedPlayTranscript play=new BoundedPlayTranscript(this,24,4,Duration.ofSeconds(3));
        final AtomicReference<AuthoritativeMovement.Snapshot> latest=new AtomicReference<>();
        volatile NbtCodec.CompoundTag initialData;
        volatile PlayPreChunkJoin tail;
        PlayJoinBootstrap.Bootstrap original;
        final AtomicBoolean reloadRequested=new AtomicBoolean();
        final AtomicReference<String> pendingSystemChat=new AtomicReference<>();
        final AtomicReference<Boolean> systemChatSent=new AtomicReference<>();
        final AtomicLong clockOffset=new AtomicLong();
        final AtomicReference<Result> resumedOptions=new AtomicReference<>(),closedOptions=new AtomicReference<>();
        final AtomicReference<AuthoritativeMovement.Snapshot> beforeRegistry=new AtomicReference<>();
        final AtomicInteger closed=new AtomicInteger();
        AuthoritativeMovement movement;
        final boolean hasInventory,hasHeld,hasReload;
        final OrbReplay orbReplay;
        final AtomicBoolean changeOrbDuringConfig=new AtomicBoolean(),orbAdvanced=new AtomicBoolean(),dirtyAtOrbResume=new AtomicBoolean();
        private static final ExperienceOrbTracking.Values ORB_VALUE=new ExperienceOrbTracking.Values((byte)0,false,0,7);
        volatile FixtureInventory inventory;
        volatile FixtureHeld held;
        int entity;
        volatile BoundedPlayTranscript.CloseReason expectedClose=BoundedPlayTranscript.CloseReason.PEER_EOF;
        Peer(Fixture f,LoginPackets.Profile profile){this(f,profile,false);}
        Peer(Fixture f,LoginPackets.Profile profile,boolean hasInventory){this(f,profile,hasInventory,false);}
        Peer(Fixture f,LoginPackets.Profile profile,boolean hasInventory,boolean hasHeld){this(f,profile,hasInventory,hasHeld,false);}
        Peer(Fixture f,LoginPackets.Profile profile,boolean hasInventory,boolean hasHeld,boolean hasReload){
            this(f,profile,hasInventory,hasHeld,hasReload,OrbReplay.NONE);
        }
        Peer(Fixture f,LoginPackets.Profile profile,boolean hasInventory,boolean hasHeld,boolean hasReload,OrbReplay orbReplay){
            this.f=f;this.profile=profile;this.hasInventory=hasInventory;this.hasHeld=hasHeld;this.hasReload=hasReload;
            this.orbReplay=orbReplay;
            require(!hasHeld||hasInventory,"held fixture shares the admitted inventory");
        }
        public PlayerPlacement begin(Result authenticated)throws IOException{
            eq(authenticated.profile(),profile);
            return PlayerPlacement.begin(profile.id(),new PlayerPlacement.Settings(PlayJoinPackets.GameMode.SURVIVAL,false,10),f,
                    id->{eq(id,profile.id());return Objects.requireNonNull(initialData);},()->17);
        }
        public void recheckAdmission(Result finalOptions){eq(finalOptions.profile(),profile);}
        public int nextEntityId(){return f.numbers.getAndIncrement();}
        public PlayJoinBootstrap.Bootstrap bootstrap(Result auth,PlayerPlacement.Join joined)throws IOException{
            entity=joined.entityId();
            var p=joined.position();var r=joined.rotation();
            var prefix=JoinWirePrefix.of(joined,List.of(new JoinWirePrefix.Dimension(DIM,0,-63,PlayJoinPackets.Difficulty.NORMAL,true,false)),
                    new JoinWirePrefix.Settings(false,2,2,2,false,false,false,true,false));
            var floorCell=new calcite.game.BlockPos(0,-64,0);
            var floor=new BodyKinematics.Contact(floorCell,ShapeCollision.Shape.of(new Aabb(0,-64,0,1,-63,1)));
            var geometry=new MovementCollisionWorld(new MovementCollisionWorld.Geometry(){
                public List<BodyKinematics.Contact> blocks(AuthoritativeMovement.Snapshot state,Aabb box,MovementCollisionWorld.Query q){
                    return floor.shape().boxes().getFirst().intersects(box)?List.of(floor):List.of();
                }
                public boolean isAir(AuthoritativeMovement.Snapshot state,calcite.game.BlockPos cell){return !cell.equals(floorCell);}
            });
            var pos=new Vec3(p.x(),p.y(),p.z());var look=new AuthoritativeMovement.Angles(r.yaw(),r.pitch());
            movement=new AuthoritativeMovement(geometry,pos,look);
            var warp=movement.teleport(pos,look);
            var self=new PlayPlayerListPacket.Entry(profile.id(),profile.name(),profile.properties(),Optional.empty(),
                    joined.mode(),true,0,Optional.empty(),0,true);
            if(hasInventory)inventory=profile.equals(A)?new FixtureInventory(0,5):new FixtureInventory(7,7);
            if(hasHeld)held=new FixtureHeld(this);
            tail=new PlayPreChunkJoin(List.of(),self,new PlayLevelInfoPackets.Border(0,0,59999968,59999968,0,29999984,5,15),
                    new PlayLevelInfoPackets.Time(0,List.of()),new PlayLevelInfoPackets.Spawn(new PlayJoinPackets.GlobalPos(DIM,SPAWN),0,0),
                    List.of(),new PlayLevelInfoPackets.TickingState(20,false),0,new PlayWorldPackets.ChunkCenter(0,0),List.of(),
                    inventory==null?new PlayLevelInfoPackets.Content(0,0,List.of(PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty()):inventory.preChunk);
            var tab=new PlayRecipePackets.BookTab(false,false);
            original=new PlayJoinBootstrap.Bootstrap(prefix,new PlayRecipePackets.Update(List.of(),PlayRecipePackets.RegistryEntries.empty()),
                    new PlayJoinBootstrap.EntityEvent(joined.entityId(),(byte)24),
                    new CommandTreePacket.Tree(List.of(new CommandTreePacket.Node(new CommandTreePacket.Root(),false,false,List.of(),OptionalInt.empty())),0),
                    new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(PlayRecipePackets.RegistryEntries.empty(),true),
                    PlayJoinBootstrap.readPosition(PlayMotionBinding.encodeTeleport(warp)),
                    new PlayJoinBootstrap.ServerData(new NbtCodec.StringTag("isolated reconnect fixture"),Optional.empty()));
            return original;
        }
        private PlayRegistryResume.State resumeState(Result retained,AuthoritativeMovement.Snapshot pos){
            eq(retained.profile(),profile);eq(movement.snapshot(),pos);beforeRegistry.set(pos);resumedOptions.set(retained);
            require(f.active.contains(profile.id()),"same existing world owner after registry ACK");
            var joining=f.active.stream().filter(id->!id.equals(profile.id())).map(id->{
                var p=id.equals(A.id())?A:B;
                return new PlayPlayerListPacket.Entry(id,p.name(),p.properties(),Optional.empty(),PlayJoinPackets.GameMode.SURVIVAL,
                        true,0,Optional.empty(),0,true);
            }).toList();
            var center=ChunkPos.containing(pos.position().x(),pos.position().z());
            var level=new PlayPreChunkJoin(joining,tail.self(),tail.border(),tail.time(),tail.spawn(),tail.weather(),tail.ticking(),tail.steps(),
                    new PlayWorldPackets.ChunkCenter(center.x(),center.z()),orbReplay==OrbReplay.NOT_READY?List.of(
                            new PlayPreChunkJoin.ActiveEffect(1,0,140,true,false,true),
                            new PlayPreChunkJoin.ActiveEffect(7,2,60,false,true,true)):List.of(),tail.postEffects(),tail.inventory());
            int radius=PlayerChunkView.negotiatedRadius(retained.clientInformation().viewDistance(),2,0);
            return new PlayRegistryResume.State(original.prefix(),original.recipes(),original.permissions(),original.commands(),
                    original.bookSettings(),original.book(),level,new PlayRegistryResume.View(
                    p->orbReplay==OrbReplay.NOT_READY?Optional.empty():f.feed.read(p),PlayerChunkView.Rate.vanilla(),
                    radius,2,2,PlayerChunkView.DEFAULT_BYTES_PER_TICK));
        }
        void requestedReload(){
            String probe=pendingSystemChat.getAndSet(null);
            if(probe!=null)try{
                systemChatSent.set(play.emitPreparedSystemChat(List.of(
                        new PlayChatPresentation.SystemMessage(new NbtCodec.StringTag(probe),false).encode())));
            }catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
            if(!reloadRequested.compareAndSet(true,false))return;
            require(play.requestRegistryReload(),"active owner starts bounded registry reentry");
            var saved=movement.snapshot().physics();
            movement.updatePhysics(new AuthoritativeMovement.Physics(saved.position(),RELOAD_VELOCITY,saved.onGround(),
                    saved.horizontalCollision(),saved.verticalCollision(),saved.verticalBelow(),saved.supportingBlock(),saved.blockless()));
        }
        public BoundedPlayTranscript.Session open(Result auth){
            eq(auth.profile(),profile);require(f.active.add(profile.id()),"duplicate active owner");
            var chunks=new SavedChunkViewSource(f.feed,2);
            var session=new BoundedPlayTranscript.Session(new PlayMotionBinding(movement,()->AuthoritativeMovement.Rules.DEFAULT,()->true),
                    new PlayerChunkView(chunks,PlayerChunkView.Rate.vanilla(),PlayerChunkView.DEFAULT_BYTES_PER_TICK),
                    chunks,2,2,movement.snapshot(),(a,reply)->latest.set(reply.snapshot()),inventory==null?null:inventory.route(),
                    held==null?null:held.route(),null,orbReplay==OrbReplay.NONE?null:orbRoute());
            if(observeMod)session.playChannels=new BoundedPlayTranscript.PlayChannels(){
                public List<String> names(){return List.of("minecraft:mod_list");}
                public List<ConfigurationPackets.CustomPayload> received(String name,byte[] bytes){
                    if(name.equals("minecraft:mod_list")){
                        require(closed.get()==0,"registered callback ran after the peer closed");
                        modCallbacks.add(java.util.HexFormat.of().formatHex(bytes));
                    }
                    return List.of();
                }
            };
            return session;
        }
        private static ExperienceOrbTracking.Pose orbPose(boolean changed) {
            return new ExperienceOrbTracking.Pose(new PackedVelocity.Vec(changed?.875:.75,-63,.5),
                    new PackedVelocity.Vec(changed?.125:0,0,0),0,0,false);
        }
        private PlayOrbTracking orbRoute(){
            var tracker=new ExperienceOrbTracking(301,new UUID(3,4),50,orbPose(false),ORB_VALUE);
            return new PlayOrbTracking(tracker,viewer->{
                boolean advanced=changeOrbDuringConfig.get();
                if(advanced&&orbReplay==OrbReplay.REMOVED){
                    orbAdvanced.set(true);
                    return Optional.of(new PlayOrbTracking.Removed());
                }
                boolean tick=advanced&&orbAdvanced.compareAndSet(false,true);
                boolean ready=orbReplay!=OrbReplay.NOT_READY||resumedOptions.get()==null;
                var frame=ExperienceOrbTracking.Tick.unchanged(orbPose(advanced),ORB_VALUE);
                if(!ready){
                    boolean newDirty=dirtyAtOrbResume.compareAndSet(false,true);
                    tick|=newDirty;
                    frame=new ExperienceOrbTracking.Tick(orbPose(advanced),
                            new ExperienceOrbTracking.Values((byte)0,false,0,9),false,false,newDirty,false,false,false,false);
                }
                return Optional.of(new PlayOrbTracking.Present(frame,tick,true,false,false,ready));
            },100);
        }
        public void closed(Result auth,BoundedPlayTranscript.CloseInfo end){
            eq(auth.profile(),profile);
            closedOptions.set(auth);
            eq(end.reason(),expectedClose);
            if(expectedClose==BoundedPlayTranscript.CloseReason.REJECTED_PACKET)
                require(end.failure().orElseThrow() instanceof ProtocolException,"wire decode error owned by the rejected peer");
            require(f.active.remove(profile.id()),"closed a different player");
            eq(closed.incrementAndGet(),1);
            f.saveLater(profile,initialData,end.snapshot());
        }
        LoginConfigurationSession.PreparedSpawn prepare(Result authenticated)throws IOException{
            initialData=f.initial(authenticated.profile()); // admission waits for prior disk save, not the tick owner
            var lease=spawn.prepare(authenticated);
            return new LoginConfigurationSession.PreparedSpawn(){
                public PlayJoinBootstrap.Bootstrap admit(Result a)throws IOException{return lease.admit(a);}
                public Optional<PlayPreChunkJoin> preChunkTail(Result a){eq(a.profile(),profile);return Optional.of(tail);}
                public void close()throws IOException{lease.close();}
            };
        }
        Result serve(Socket peer)throws Exception{
            var config=new LoginConfigurationSession.Configuration("calcite",List.of("minecraft:vanilla"),List.of(CORE),List.of(),List.of());
            var login=new LoginConfigurationSession((name,digest,address)->{
                require(address.isLoopbackAddress()&&digest.matches("[0-9A-V]{40}"),"online exchange inputs");
                f.authChecks.incrementAndGet();return name.equals(profile.name())?Optional.of(profile):Optional.empty();
            },config,SERVER,THRESHOLD,true);
            peer.setSoTimeout(9000);
            return login.runWithPlayConversation(peer.getInputStream(),peer.getOutputStream(),peer.getInetAddress(),this::prepare,
                    (auth,channel)->play.run(auth,new BoundedPlayTranscript.PacketChannel(){
                        public byte[] receive()throws IOException{return channel.receive();}
                        public LoginConfigurationSession.ModListReceiver modList(){return channel.modList();}
                        public void send(byte[] body)throws IOException{channel.send(body);}
                        public void stopReading()throws IOException{if(!peer.isInputShutdown())peer.shutdownInput();}
                    },hasReload?new PlayRegistryResume(channel.bindRegistryReload(replacement()),entity,this::resumeState):null));
        }
        private static LoginConfigurationSession.Configuration replacement()throws IOException{
            var row=new LoginConfigurationSession.RegistryValue("minecraft:overworld",
                    new NbtCodec.CompoundTag(Map.of("fixture_revision",new NbtCodec.IntTag(2))),CORE);
            return new LoginConfigurationSession.Configuration("reload fixture",List.of("minecraft:vanilla"),List.of(CORE),
                    List.of(new LoginConfigurationSession.Registry(RELOAD_REGISTRY,List.of(row))),List.of());
        }
    }

    private static final class Client implements AutoCloseable {
        final Socket socket=new Socket();
        private InputStream in;
        private OutputStream out;
        private TcpFrameCodec frames=TcpFrameCodec.uncompressed();
        private PlayJoinBootstrap.PlayerPosition pos;
        private PlayLevelInfoPackets.Content content;
        final Future<Result> completion;
        int entity;
        Client(ServerSocket listener,ExecutorService pipe,Peer expected)throws Exception{
            this(listener,pipe,expected,true);
        }
        Client(ServerSocket listener,ExecutorService pipe,Peer expected,boolean loaded)throws Exception{
            expected.f.peers.add(expected);
            completion=pipe.submit(()->{try(var server=listener.accept()){return expected.serve(server);}});
            socket.connect(listener.getLocalSocketAddress(),5000);socket.setSoTimeout(9000);
            in=socket.getInputStream();out=socket.getOutputStream();join(expected.profile,loaded,expected.initialBrand,expected.observeMod);
        }
        byte[] read()throws IOException{
            byte[] p=frames.read(in);if(p==null)throw new EOFException("missing expected packet");return p;
        }
        void send(byte[] body)throws IOException{frames.write(out,body);out.flush();}
        void join(LoginPackets.Profile profile,boolean loaded,String brand,boolean modChannel)throws Exception{
            send(LoginPackets.writeHello(new LoginPackets.Hello(profile.name(),CLAIMED)));
            var challenge=LoginPackets.readServerKey(read());var key=SessionCrypto.generateKey();
            var crypto=SessionCrypto.derive(779,challenge.salt(),true,false,key,profile.name(),challenge.publicKey(),challenge.serverId());
            send(LoginPackets.writeClientKey(new LoginPackets.ClientKey(key.getPublic().getEncoded(),crypto.integrityDigest())));
            eq(LoginPackets.readApplyOptions(read()),LoginPackets.ENCRYPTION);send(LoginPackets.writeOptionsApplied());
            in=new CipherInputStream(in,crypto.cipher(true,false));out=new CipherOutputStream(out,crypto.cipher(false,true));
            eq(LoginPackets.readCompression(read()),THRESHOLD);
            eq(LoginPackets.readFinished(read()).profile(),profile);
            send(LoginPackets.writeLoginAcknowledged());frames=new TcpFrameCodec(THRESHOLD);
            ConfigurationPackets.readCustomPayload(CLIENTBOUND,read());ConfigurationPackets.readEnabledFeatures(read());
            eq(ConfigurationPackets.readKnownPacks(CLIENTBOUND,read()),List.of(CORE));
            send(modProperty(MinecraftProtocol.State.CONFIGURATION,"version"));
            if(brand!=null)send(ConfigurationPackets.writeBrand(SERVERBOUND,brand));
            send(ConfigurationPackets.writeKnownPacks(SERVERBOUND,List.of(CORE)));ConfigurationPackets.readTags(read());
            require(Arrays.equals(read(),ConfigurationPackets.finish()),"configuration ready only after spawn gate");
            send(ConfigurationPackets.acceptedFinish());
            if(!loaded)send(PlayHeldInputPackets.write(new PlayHeldInputPackets.Input(PlayerHeldInput.SHIFT)));
            for(int i=0;i<22;i++){
                byte[] packet=read();String name=PacketRegistry.name(PLAY,CLIENTBOUND,new PacketReader(packet).varInt());
                if(i==0)entity=PlayJoinPackets.readLogin(packet).entityId();
                if(name.equals("player_position"))pos=PlayJoinBootstrap.readPosition(packet);
                if(name.equals("container_set_content"))content=PlayLevelInfoPackets.readContent(packet);
            }
            if(modChannel){
                var announce=ConfigurationPackets.readCustomPayload(PLAY,CLIENTBOUND,read());
                eq(announce.channel(),"minecraft:register");
                eq(new String(announce.bytes(),java.nio.charset.StandardCharsets.UTF_8),"minecraft:mod_list");
            }
            PlayWorldPackets.readBatchStart(read());eq(ChunkPacket.decode(read()).position(),CHUNK);
            eq(PlayWorldPackets.readBatchFinish(read()),1);send(PlayWorldPackets.writeBatchAcknowledged(30));
            send(PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(pos.teleportId(),pos.x(),pos.y(),pos.z(),pos.yaw(),pos.pitch())));
            if(loaded)send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
        }
        void leave(LoginPackets.Profile profile)throws Exception{
            socket.shutdownOutput();eq(completion.get(8,TimeUnit.SECONDS).profile(),profile);
        }
        public void close()throws IOException{socket.close();}
    }

    @FunctionalInterface private interface WithPeers {
        void run(Fixture fixture,ServerSocket listener,ExecutorService sockets)throws Exception;
    }
    private static void withPeers(Path folder,WithPeers work)throws Exception{
        try(var disk=Executors.newSingleThreadExecutor();var pipe=Executors.newVirtualThreadPerTaskExecutor();
            var owner=Executors.newSingleThreadExecutor();var listener=new ServerSocket()){
            var f=new Fixture(folder,disk);var stopping=new AtomicBoolean();
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(),0));listener.setSoTimeout(9000);
            var ticker=owner.submit(()->{
                try{
                    while(!stopping.get()){
                        long now=System.nanoTime()/1_000_000;
                        for(var p:f.peers){p.spawn.tick();p.requestedReload();p.play.tick(now+p.clockOffset.get());}
                        Thread.sleep(5);
                    }
                }finally{for(var p:f.peers){p.play.shutdownOnCoordinator();p.spawn.shutdownOnCoordinator();}}
                return null;
            });
            Throwable primary=null;
            try{work.run(f,listener,pipe);}
            catch(Exception|Error failed){primary=failed;throw failed;}
            finally{
                f.firstSaveRelease.countDown();stopping.set(true);
                try{ticker.get(5,TimeUnit.SECONDS);}
                catch(Exception cleanup){if(primary==null)throw cleanup;primary.addSuppressed(cleanup);}
            }
        }
    }
    private static void run(Path folder)throws Exception{
        withPeers(folder,(f,listener,pipe)->{
            var first=new Peer(f,A);var other=new Peer(f,B);
            try(var a=new Client(listener,pipe,first);var b=new Client(listener,pipe,other)){
                eq(f.active,Set.of(A.id(),B.id()));require(a.entity!=b.entity,"different runtime IDs");
                a.send(PlayMovementPackets.write(new PlayMovementPackets.PositionRotation(.75,-63,.5,31,9,1)));
                a.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                a.leave(A);eq(first.closed.get(),1);eq(f.active,Set.of(B.id()));
                // Start the reconnect while its predecessor's actual disk write is held.
                require(f.firstSaveEntered.await(5,TimeUnit.SECONDS),"first save started");
                var again=new Peer(f,A);
                var reopen=pipe.submit(()->new Client(listener,pipe,again));
                try {
                    require(f.reconnectWaiting.await(5,TimeUnit.SECONDS),"reconnect is waiting on prior save");
                    require(!reopen.isDone(),"reconnect cannot see stale .dat");
                    eq(SavedPlayerPosition.read(f.saves.load(A.id()).orElseThrow().data()).position().orElseThrow().x(),.5);
                    // The other socket still handles ingress on the same tick owner while A waits.
                    b.send(PlayMovementPackets.write(new PlayMovementPackets.Rotation(42,-3,1)));
                    b.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                    until(()->other.latest.get()!=null&&other.latest.get().facing().yaw()==42f);
                    require(!f.pendingSaves.containsKey(B.id()),"do not save/clear the other peer");
                } finally{f.firstSaveRelease.countDown();}
                try(var resumed=reopen.get(8,TimeUnit.SECONDS)){
                    eq(resumed.pos.x(),.75);eq(resumed.pos.yaw(),31f);eq(resumed.pos.pitch(),9f);
                    require(resumed.entity!=a.entity&&resumed.entity!=b.entity,"fresh IDs for reconnect, no hot restart");
                    eq(f.active,Set.of(A.id(),B.id()));
                    var restored=f.saves.load(A.id()).orElseThrow();
                    eq(restored.data().children().get("FixtureOwner"),new NbtCodec.StringTag(A.name()));
                    eq(restored.from(),PlayerSaveFiles.From.CURRENT);
                    var untouched=f.saves.load(B.id()).orElseThrow();
                    eq(SavedPlayerPosition.read(untouched.data()).rotation().orElseThrow(),new Rotation(0,0));
                    resumed.leave(A);
                }
                eq(f.active,Set.of(B.id()));
                b.leave(B);eq(other.closed.get(),1);require(f.active.isEmpty(),"all owner sessions drained");
                f.pendingSaves.get(A.id()).get(5,TimeUnit.SECONDS);f.pendingSaves.get(B.id()).get(5,TimeUnit.SECONDS);
                eq(f.authChecks.get(),3);require(f.saves.load(CLAIMED).isEmpty(),"claimed UUID never persisted");
                eq(SavedPlayerPosition.read(f.saves.load(B.id()).orElseThrow().data()).rotation().orElseThrow(),new Rotation(42,-3));
                until(()->f.peers.stream().allMatch(p->p.spawn.pending()==0&&!p.play.connected()));
            }
        });
    }

    private static void runInventory(Path folder)throws Exception{
        withPeers(folder,(f,listener,pipe)->{
            f.holdFirstSave.set(false);
            var first=new Peer(f,A,true);var other=new Peer(f,B,true);
            try(var a=new Client(listener,pipe,first);var b=new Client(listener,pipe,other)){
                eq(f.active,Set.of(A.id(),B.id()));
                eq(a.content.state(),1);eq(b.content.state(),8);
                eq(a.content.slots().size(),46);eq(b.content.slots().size(),46);
                eq(a.content.slots().get(36),FixtureInventory.stack(5));eq(b.content.slots().get(36),FixtureInventory.stack(7));
                eq(a.content.carried(),FixtureInventory.EMPTY);eq(b.content.carried(),FixtureInventory.EMPTY);

                // Successful prediction sends nothing; the next correction must be state 2, not a join/state reset.
                a.send(FixtureInventory.click(1,36,1,2,3));
                a.send(FixtureInventory.click(1,37,1,64,63));
                eq(PlayContainerPackets.readSlot(a.read(),FixtureInventory.STACKS),
                        new PlayContainerPackets.SlotUpdate<>(0,2,(short)37,FixtureInventory.stack(1)));
                eq(PlayContainerPackets.readCursor(a.read(),FixtureInventory.STACKS),FixtureInventory.stack(2));

                // B's state 8 and stack 7 are independent. A's state number cannot make B's stale prediction authoritative.
                b.send(FixtureInventory.click(2,36,1,2,3));
                var repair=PlayLevelInfoPackets.readContent(b.read());
                eq(repair.state(),9);eq(repair.container(),0);
                eq(repair.slots().get(36),FixtureInventory.stack(3));
                eq(repair.slots().get(37),FixtureInventory.EMPTY);
                eq(repair.carried(),FixtureInventory.stack(4));

                a.send(FixtureInventory.click(2,38,0,2,0)); // exact prediction: puts the remaining cursor down
                a.send(PlayContainerPackets.writeClose(0));
                until(()->first.inventory.closeCalls.get()==1);
                eq(other.inventory.closeCalls.get(),0);
                eq(first.inventory.activity.get(),3);eq(other.inventory.activity.get(),1);

                // Malformed predictions close the authenticated sender only; another owner session still processes TCP input.
                other.expectedClose=BoundedPlayTranscript.CloseReason.REJECTED_PACKET;
                byte[] malformed=FixtureInventory.click(9,36,0,0,7);
                b.send(Arrays.copyOf(malformed,malformed.length-1));
                try{b.completion.get(5,TimeUnit.SECONDS);throw new AssertionError("truncated click should reject");}
                catch(ExecutionException declared){require(declared.getCause() instanceof ProtocolException,"malformed inventory classification");}
                eq(other.closed.get(),1);eq(f.active,Set.of(A.id()));
                a.send(FixtureInventory.click(900,36,1,0,0));
                var survives=PlayLevelInfoPackets.readContent(a.read());
                eq(survives.state(),3);eq(survives.slots().get(36),FixtureInventory.stack(1));
                eq(survives.slots().get(37),FixtureInventory.stack(1));eq(survives.slots().get(38),FixtureInventory.stack(2));
                eq(survives.carried(),FixtureInventory.stack(1));
                a.leave(A);
                require(f.active.isEmpty(),"inventory peers drained");eq(first.closed.get(),1);
                until(()->f.peers.stream().allMatch(p->p.spawn.pending()==0&&!p.play.connected()));
            }
        });
    }

    private static void select(Client client,int slot)throws IOException{
        client.send(PlayHeldInputPackets.write(new PlayHeldInputPackets.Carried((short)slot)));
    }

    private static void punch(Client client)throws IOException{
        client.send(PlayHeldInputPackets.write(new PlayHeldInputPackets.Punch()));
    }

    private static void runHeld(Path folder)throws Exception{
        withPeers(folder,(f,listener,pipe)->{
            f.holdFirstSave.set(false);
            var first=new Peer(f,A,true,true);var other=new Peer(f,B,true,true);
            try(var a=new Client(listener,pipe,first,false)){
                // Sent before reading the Play tail. The real loaded marker is not yet sent.
                until(()->first.held.raw.get()==PlayerHeldInput.SHIFT);
                require(!first.held.crouching.get(),"unloaded input must not set the shared crouch flag");
                eq(first.held.activity.get(),0);
                a.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
                a.send(PlayHeldInputPackets.write(new PlayHeldInputPackets.Input(PlayerHeldInput.SHIFT|4)));
                until(()->first.held.crouching.get());
                eq(first.held.raw.get(),PlayerHeldInput.SHIFT|4);eq(first.held.activity.get(),1);
                try(var b=new Client(listener,pipe,other)){
                    eq(f.active,Set.of(A.id(),B.id()));
                    // Use actual clicks to change the selected inventory stack that the swing callback later observes.
                    a.send(FixtureInventory.click(1,36,0,0,5));
                    a.send(FixtureInventory.click(1,37,0,5,0));
                    select(a,1);select(a,-1);select(a,8);
                    eq(PlayJoinPackets.readHeldSlot(a.read()),1);
                    eq(first.held.chosen.get(),1);eq(first.held.epoch.get(),1);eq(first.held.stopUse.get(),1);
                    eq(first.held.warns.get(),1);
                    eq(other.held.chosen.get(),0);eq(other.held.epoch.get(),0);require(!other.held.crouching.get(),"A cannot crouch B");

                    punch(a);
                    eq(PlayHeldInputPackets.readSwing(b.read()),new PlayHeldInputPackets.SwingAnimation(a.entity,0,2,9));
                    eq(first.held.marked.get(),FixtureInventory.stack(5));until(()->first.held.resetAttack.get()==1);
                    select(b,8);
                    // A duplicate swing must not precede B's own held-slot correction.
                    eq(PlayJoinPackets.readHeldSlot(b.read()),0);
                    punch(b);
                    // A did not receive its own predicted swing; B independently swings the default animation.
                    eq(PlayHeldInputPackets.readSwing(a.read()),new PlayHeldInputPackets.SwingAnimation(b.entity,0,1,6));
                    eq(other.held.marked.get(),FixtureInventory.stack(7));until(()->other.held.resetAttack.get()==1);
                    b.leave(B);
                }
                var newB=new Peer(f,B,true,true);
                f.useStaleTracker=true;
                try(var resumed=new Client(listener,pipe,newB)){
                    var before=first.latest.get().tick();
                    until(()->first.latest.get().tick()>before+9);
                    punch(a);
                    until(()->first.held.swings.get()==2);
                    select(resumed,8);
                    eq(PlayJoinPackets.readHeldSlot(resumed.read()),0); // old recipient handle must not follow UUID into new connection
                    require(resumed.entity!=other.entity,"reconnect needs a new entity ID");
                    resumed.leave(B);
                }
                a.leave(A);require(f.active.isEmpty(),"held input peers drained");
                until(()->f.peers.stream().allMatch(p->p.spawn.pending()==0&&!p.play.connected()));
            }
        });
    }

    private static final List<String> RESUME_ORDER=List.of("login","change_difficulty","player_abilities","set_held_slot",
            "update_recipes","entity_event","commands","recipe_book_settings","recipe_book_add","player_info_update",
            "player_position","initialize_border","set_time","set_default_spawn_position","game_event","ticking_state",
            "ticking_step","set_chunk_cache_center","post_effects","container_set_content");

    private static List<String> orbRegistryFixture()throws IOException{
        try(var r=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                PlayerReconnectTest.class.getResourceAsStream("/wire/orb-registry-779.hex"))))){
            var expected=r.lines().toList();
            eq(expected.size(),9);
            return expected;
        }
    }
    private static void readOrbPair(Client peer,List<String> expected,int offset)throws IOException{
        for(int i=offset;i<offset+4;i++)eq(HexFormat.of().formatHex(peer.read()),expected.get(i));
    }

    private static void runRegistry(Path folder,OrbReplay orbReplay)throws Exception{
        var expectedOrb=orbReplay==OrbReplay.NONE?List.<String>of():orbRegistryFixture();
        withPeers(folder,(f,listener,pipe)->{
            f.holdFirstSave.set(false);
            var first=new Peer(f,A,true,false,true,orbReplay);var other=new Peer(f,B,true,false,true);
            try(var a=new Client(listener,pipe,first);var b=new Client(listener,pipe,other)){
                eq(f.active,Set.of(A.id(),B.id()));
                if(orbReplay!=OrbReplay.NONE)readOrbPair(a,expectedOrb,0);
                a.send(PlayMovementPackets.write(new PlayMovementPackets.PositionRotation(.75,-63,.5,31,9,1)));
                a.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                a.send(FixtureInventory.click(1,36,0,0,5));
                a.send(FixtureInventory.click(1,37,0,5,0));
                until(()->first.latest.get().position().x()==.75&&first.inventory.activity.get()==2);
                first.reloadRequested.set(true);
                RegistryReconfiguration.readStart(a.read());
                if(orbReplay!=OrbReplay.NONE){
                    first.changeOrbDuringConfig.set(true);
                    until(first.orbAdvanced::get);
                }

                a.send(PlayMovementPackets.write(new PlayMovementPackets.PositionRotation(.875,-63,.5,70,1,1)));
                a.send(FixtureInventory.click(1,37,0,0,5)); // old Play, dropped, not applied or interpreted as config
                b.send(PlayMovementPackets.write(new PlayMovementPackets.Rotation(42,-3,1)));
                b.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                until(()->other.latest.get().facing().yaw()==42);
                eq(first.latest.get().position().x(),.75);eq(first.inventory.activity.get(),2);
                eq(f.active,Set.of(A.id(),B.id()));

                a.send(RegistryReconfiguration.ackPacket());
                eq(ConfigurationPackets.readKnownPacks(CLIENTBOUND,a.read()),List.of(CORE));
                if(orbReplay==OrbReplay.NONE){
                    first.clockOffset.addAndGet(15_000);
                    var config=MinecraftProtocol.State.CONFIGURATION;
                    long challenge=ConnectionPackets.readKeepAlive(config,CLIENTBOUND,a.read());
                    first.clockOffset.addAndGet(160);
                    a.send(ConnectionPackets.keepAlive(config,SERVERBOUND,challenge));
                }
                var options=new ConfigurationPackets.ClientInformation("pt_br",(byte)7,orbReplay==OrbReplay.NONE
                        ?ConfigurationPackets.ChatVisibility.HIDDEN:ConfigurationPackets.ChatVisibility.FULL,true,
                        34,ConfigurationPackets.MainHand.LEFT,false,true,ConfigurationPackets.ParticleStatus.ALL);
                a.send(ConfigurationPackets.writeClientInformation(options));
                a.send(ConfigurationPackets.writeBrand(SERVERBOUND,"new-listener"));
                a.send(ConfigurationPackets.writeKnownPacks(SERVERBOUND,List.of())); // full registry payload path
                var synced=ConfigurationPackets.readRegistry(a.read());
                eq(synced.id(),RELOAD_REGISTRY);
                eq(synced.entries().getFirst().data(),new NbtCodec.CompoundTag(Map.of("fixture_revision",new NbtCodec.IntTag(2))));
                eq(ConfigurationPackets.readTags(a.read()),List.of());
                require(Arrays.equals(a.read(),ConfigurationPackets.finish()),"no fresh spawn or branding during reentry");
                a.send(ConfigurationPackets.acceptedFinish());

                PlayJoinBootstrap.PlayerPosition reteleport=null;
                for(var name:RESUME_ORDER){
                    if(name.equals("post_effects")&&orbReplay==OrbReplay.NOT_READY){
                        readOrbPair(a,expectedOrb,4);
                        eq(PlayMobEffectPackets.readUpdate(a.read()),new PlayMobEffectPackets.Update(a.entity,1,0,140,5));
                        eq(PlayMobEffectPackets.readUpdate(a.read()),new PlayMobEffectPackets.Update(a.entity,7,2,60,6));
                    }
                    byte[] body=a.read();
                    eq(PacketRegistry.name(PLAY,CLIENTBOUND,new PacketReader(body).varInt()),name);
                    switch(name){
                        case "login" -> eq(PlayJoinPackets.readLogin(body).entityId(),a.entity);
                        case "entity_event" -> eq(PlayJoinBootstrap.readEntityEvent(body).entityId(),a.entity);
                        case "player_info_update" -> eq(PlayPlayerListPacket.readUpdate(body).entries().stream().map(PlayPlayerListPacket.Entry::id).toList(),List.of(B.id(),A.id()));
                        case "player_position" -> {
                            reteleport=PlayJoinBootstrap.readPosition(body);
                            eq(reteleport.teleportId(),a.pos.teleportId()+1);eq(reteleport.relativeFlags(),0);
                            eq(reteleport.x(),.75);eq(reteleport.yaw(),31f);eq(reteleport.pitch(),9f);
                            eq(reteleport.dx(),0.0);eq(reteleport.dy(),0.0);eq(reteleport.dz(),0.0);
                        }
                        case "set_chunk_cache_center" -> eq(PlayWorldPackets.readChunkCenter(body),new PlayWorldPackets.ChunkCenter(0,0));
                        case "container_set_content" -> {
                            var contents=PlayLevelInfoPackets.readContent(body);
                            eq(contents.container(),0);eq(contents.state(),2);
                            eq(contents.slots().get(36),FixtureInventory.EMPTY);eq(contents.slots().get(37),FixtureInventory.stack(5));
                            eq(contents.carried(),FixtureInventory.EMPTY);
                        }
                        default -> { }
                    }
                }
                eq(first.resumedOptions.get().profile(),A);eq(first.resumedOptions.get().clientInformation(),options);
                eq(first.resumedOptions.get().clientBrand(),Optional.of("new-listener"));
                if(orbReplay==OrbReplay.NONE)require(first.resumedOptions.get().latencyMillis()>=40,"reload RTT reaches resumed owner");
                require(!first.resumedOptions.get().acceptedAllKnownPacks(),"full registry branch");
                eq(first.beforeRegistry.get().facing(),new AuthoritativeMovement.Angles(31,9));
                eq(first.beforeRegistry.get().physics().velocity(),RELOAD_VELOCITY);
                eq(first.inventory.closeCalls.get(),1);eq(other.inventory.closeCalls.get(),0);
                if(orbReplay==OrbReplay.NOT_READY){
                    // Dirty state sampled while rebuilding the listener belongs to the next
                    // owner tick, not the bootstrap's pairing baseline and not a lost event.
                    eq(HexFormat.of().formatHex(a.read()),expectedOrb.get(8));
                }
                if(orbReplay!=OrbReplay.NOT_READY){
                    PlayWorldPackets.readBatchStart(a.read());
                    require(Arrays.equals(a.read(),f.preloaded.encode()),"fresh client view resends the actual saved chunk");
                    eq(PlayWorldPackets.readBatchFinish(a.read()),1);
                    if(orbReplay==OrbReplay.READY)readOrbPair(a,expectedOrb,4);
                    a.send(PlayWorldPackets.writeBatchAcknowledged(30));
                }
                until(()->first.latest.get().awaitingTeleport());
                eq(first.latest.get().physics().velocity(),RELOAD_VELOCITY);
                require(reteleport!=null,"reentry must arm a fresh teleport");
                a.send(PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(reteleport.teleportId(),reteleport.x(),reteleport.y(),reteleport.z(),reteleport.yaw(),reteleport.pitch())));
                a.send(PlayMovementPackets.write(new PlayMovementPackets.PositionRotation(.85,-63,.5,38,9,1)));
                a.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                until(()->first.latest.get().position().x()==.85);
                if(orbReplay==OrbReplay.NONE){
                    first.pendingSystemChat.set("hidden after configuration");
                    until(()->first.systemChatSent.get()!=null);
                    eq(first.systemChatSent.get(),false);
                    first.systemChatSent.set(null);
                    var full=new ConfigurationPackets.ClientInformation(options.language(),options.viewDistance(),
                            ConfigurationPackets.ChatVisibility.FULL,options.chatColors(),options.modelCustomisation(),
                            options.mainHand(),options.textFiltering(),options.allowsListing(),options.particleStatus());
                    a.send(PlayClientInformationPacket.write(full));
                    a.send(PlayMovementPackets.write(new PlayMovementPackets.Rotation(39,9,1)));
                    a.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                    until(()->first.latest.get().facing().yaw()==39f);
                    first.pendingSystemChat.set("visible after configuration");
                    until(()->first.systemChatSent.get()!=null);
                    eq(first.systemChatSent.get(),true);
                    var message=PlayChatPresentation.decodeSystem(a.read());
                    eq(message.content(),new NbtCodec.StringTag("visible after configuration"));
                    eq(message.overlay(),false);
                }
                eq(other.latest.get().facing().yaw(),42f);
                eq(f.authChecks.get(),2);eq(f.numbers.get(),702);eq(f.active,Set.of(A.id(),B.id()));
                other.expectedClose=BoundedPlayTranscript.CloseReason.REJECTED_PACKET;
                other.reloadRequested.set(true);
                RegistryReconfiguration.readStart(b.read());
                byte[] ack=RegistryReconfiguration.ackPacket();
                b.send(Arrays.copyOf(ack,ack.length+1));
                try{b.completion.get(5,TimeUnit.SECONDS);throw new AssertionError("malformed Play reconfiguration ACK should reject");}
                catch(ExecutionException declared){require(declared.getCause() instanceof ProtocolException,"malformed ACK classified without resuming");}
                eq(other.closed.get(),1);eq(other.resumedOptions.get(),null);eq(f.active,Set.of(A.id()));
                a.send(PlayMovementPackets.write(new PlayMovementPackets.Rotation(41,8,1)));
                a.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));
                until(()->first.latest.get().facing().yaw()==41);
                a.leave(A);eq(first.closedOptions.get(),first.resumedOptions.get());
                // No extra remove or duplicate old/new pairing may be left unread.
                if(orbReplay!=OrbReplay.NONE)eq(a.in.read(),-1);
                require(f.active.isEmpty(),"registry reentry peers drained");
                until(()->f.peers.stream().allMatch(p->p.spawn.pending()==0&&!p.play.connected()));
            }
        });
    }

    private static byte[] modProperty(MinecraftProtocol.State phase,String key)throws ProtocolException{
        var fields=new PacketWriter().varInt(1).string("test:client",256).varInt(1)
                .string("test:"+key,64).string("v1",128);
        return ConfigurationPackets.writeCustomPayload(phase,SERVERBOUND,"minecraft:mod_list",fields.toByteArray());
    }
    private static byte[] playBrand(String brand)throws ProtocolException{
        return ConfigurationPackets.writeCustomPayload(PLAY,SERVERBOUND,"minecraft:brand",new PacketWriter().string(brand,32767).toByteArray());
    }
    static void connectionBrand(Path folder)throws Exception{
        withPeers(folder,(f,listener,pipe)->{
            f.holdFirstSave.set(false);
            var first=new Peer(f,A);first.initialBrand="vanilla";
            var other=new Peer(f,B);
            try(var a=new Client(listener,pipe,first);var b=new Client(listener,pipe,other)){
                first.expectedClose=BoundedPlayTranscript.CloseReason.REJECTED_PACKET;
                // Ordinary owner ordering: earlier turn applies, duplicate brand is
                // terminal, later input cannot execute on the same connection.
                a.send(PlayMovementPackets.write(new PlayMovementPackets.Rotation(21,2,1)));
                a.send(playBrand("other"));
                a.send(PlayMovementPackets.write(new PlayMovementPackets.Rotation(99,2,1)));
                var why=(NbtCodec.CompoundTag)ConnectionPackets.readDisconnect(PLAY,a.read());
                eq(why.children().get("translate"),new NbtCodec.StringTag("disconnect.packetError"));
                until(()->first.closed.get()==1);
                eq(first.latest.get().facing().yaw(),21f);
                // An independent peer which didn't send CONFIG brand can send one in Play.
                b.send(playBrand(""));
                b.send(PlayMovementPackets.write(new PlayMovementPackets.Rotation(15,-2,1)));
                until(()->other.latest.get().facing().yaw()==15);
                other.expectedClose=BoundedPlayTranscript.CloseReason.REJECTED_PACKET;
                b.send(playBrand(""));
                why=(NbtCodec.CompoundTag)ConnectionPackets.readDisconnect(PLAY,b.read());
                eq(why.children().get("translate"),new NbtCodec.StringTag("disconnect.packetError"));
                until(()->other.closed.get()==1);
            }
            var fresh=new Peer(f,A);
            try(var again=new Client(listener,pipe,fresh)){
                again.send(playBrand("vanilla"));
                again.send(PlayMovementPackets.write(new PlayMovementPackets.Rotation(32,3,1)));
                until(()->fresh.latest.get().facing().yaw()==32);
                again.leave(A);
            }
        });
    }

    private static void connectionModList(Path folder)throws Exception{
        withPeers(folder,(f,listener,pipe)->{
            f.holdFirstSave.set(false);
            var first=new Peer(f,A);first.observeMod=true;
            var other=new Peer(f,B);other.observeMod=true;
            try(var a=new Client(listener,pipe,first);var b=new Client(listener,pipe,other)){
                first.expectedClose=BoundedPlayTranscript.CloseReason.REJECTED_PACKET;
                a.send(modProperty(PLAY,"version")); // previously registered on this socket in CONFIG
                var why=(NbtCodec.CompoundTag)ConnectionPackets.readDisconnect(PLAY,a.read());
                eq(why.children().get("translate"),new NbtCodec.StringTag("disconnect.packetError"));
                until(()->first.closed.get()==1);
                eq(first.modCallbacks.size(),1); // duplicate reached existing valid callback before state rejection
                b.send(NativeModListBoundsTest.packet(PLAY,
                        NativeModListBoundsTest.metadata(430,"test:client","test:build","v1")));
                b.send(PlayMovementPackets.write(new PlayMovementPackets.Rotation(15,-2,1)));
                until(()->other.latest.get().facing().yaw()==15);
                eq(other.modCallbacks.size(),0); // typed metadata, unchanged old callback cap
                other.expectedClose=BoundedPlayTranscript.CloseReason.REJECTED_PACKET;
                b.send(modProperty(PLAY,"build"));
                why=(NbtCodec.CompoundTag)ConnectionPackets.readDisconnect(PLAY,b.read());
                eq(why.children().get("translate"),new NbtCodec.StringTag("disconnect.packetError"));
                until(()->other.closed.get()==1);
                eq(other.modCallbacks.size(),1); // small registered callback before native duplicate refusal
            }
            var fresh=new Peer(f,A);
            try(var again=new Client(listener,pipe,fresh)){
                again.send(modProperty(PLAY,"build"));
                again.send(PlayMovementPackets.write(new PlayMovementPackets.Rotation(32,3,1)));
                until(()->fresh.latest.get().facing().yaw()==32);
                again.leave(A);
            }
            var malformed=new Peer(f,B);malformed.observeMod=true;malformed.expectedClose=BoundedPlayTranscript.CloseReason.REJECTED_PACKET;
            try(var again=new Client(listener,pipe,malformed)){
                again.send(ConfigurationPackets.writeCustomPayload(PLAY,SERVERBOUND,"minecraft:mod_list",new byte[]{1}));
                var rejected=(NbtCodec.CompoundTag)ConnectionPackets.readDisconnect(PLAY,again.read());
                eq(rejected.children().get("translate"),new NbtCodec.StringTag("disconnect.packetError"));
                until(()->malformed.closed.get()==1);
                eq(malformed.modCallbacks.size(),0); // malformed shape never reaches callback
            }
        });
    }

    private static void reloadWithoutAcknowledgement(Path folder)throws Exception{
        withPeers(folder,(f,listener,pipe)->{
            f.holdFirstSave.set(false);
            var peer=new Peer(f,A,true,false,true);
            try(var a=new Client(listener,pipe,peer)){
                peer.expectedClose=BoundedPlayTranscript.CloseReason.KEEP_ALIVE_FAILED;
                peer.reloadRequested.set(true);
                RegistryReconfiguration.readStart(a.read());
                peer.clockOffset.addAndGet(15_000);
                var reason=(NbtCodec.CompoundTag)ConfigurationPackets.readDisconnect(a.read());
                eq(reason.children().get("translate"),new NbtCodec.StringTag("disconnect.timeout"));
                try{a.completion.get(4,TimeUnit.SECONDS);throw new AssertionError("missing reload timeout");}
                catch(ExecutionException ended){require(ended.getCause() instanceof ProtocolException,"configuration time-out");}
                eq(peer.closed.get(),1);
                require(f.active.isEmpty()&&peer.resumedOptions.get()==null,"timed-out reentry did not resume");
            }
        });
    }

    private static void inventoryOutputScope()throws Exception{
        var fixture=new FixtureInventory(0,5);var route=fixture.route();
        try{route.broadcast(p->{});throw new AssertionError("unattached inventory route broadcast");}
        catch(IllegalStateException expected){}
        route.attach();route.broadcast(p->{throw new AssertionError("unchanged inventory broadcast");});
        try{route.attach();throw new AssertionError("duplicate inventory route attachment");}
        catch(IllegalStateException expected){}
        try{fixture.sendCursor(FixtureInventory.stack(5));throw new AssertionError("inventory output leaked outside dispatch");}
        catch(IllegalStateException expected){}
        try(var wrong=Executors.newSingleThreadExecutor()){
            Future<?> denied=wrong.submit(()->route.broadcast(p->{}));
            try{denied.get(5,TimeUnit.SECONDS);throw new AssertionError("non-owner inventory broadcast");}
            catch(ExecutionException expected){require(expected.getCause() instanceof IllegalStateException,"inventory owner exception");}
        }
    }

    public static void main(String[] args)throws Exception{
        inventoryOutputScope();
        var dir=Files.createTempDirectory("calcite-player-reconnect");
        try{
            run(dir.resolve("reconnect"));runInventory(dir.resolve("inventory"));runHeld(dir.resolve("held"));
            for(var orbCase:OrbReplay.values())runRegistry(dir.resolve("registry-"+orbCase),orbCase);
            reloadWithoutAcknowledgement(dir.resolve("registry-timeout"));
            connectionModList(dir.resolve("mod-list"));
            connectionBrand(dir.resolve("brand"));
        }
        finally{try(var files=Files.walk(dir)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.delete(file);}}
        System.out.println("Two-peer reconnect: independent verified fixture identities, real TCP/Anvil/GZIP, persisted authoritative pose and isolated cleanup passed");
        System.out.println("Two-peer container zero: initial snapshot, silent prediction, ordered slot/cursor repair, stale-state full refresh, close and malformed-peer isolation passed");
        System.out.println("Two-peer held input: loaded gate, own selected stack, observer-only swings and no stale viewer transfer on reconnect passed");
        System.out.println("Two-peer registry reentry: same encrypted connection, authoritative player/pose/velocity, actual Anvil and inventory resync, independent peer passed");
        System.out.println("Orb registry reentry: suppressed old Play movement, exact fresh pair before post-effects or after resent Anvil, silently retired while configuring");
        System.out.println("ok");
    }
}
