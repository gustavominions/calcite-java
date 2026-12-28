package calcite.world;

import calcite.LocatorStockWorldFixture;
import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.runtime.*;
import calcite.test.StandaloneSkip;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.net.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Two encrypted clients, actual owner motion, native relative wire and absolute ACK/save. */
public final class StockLocalRelativeMoveTcpTest {
    private static final UUID SERVER=new UUID(1802,103);
    private static final LoginPackets.Profile A=new LoginPackets.Profile(new UUID(1802,104),"Alex",List.of()),
            B=new LoginPackets.Profile(new UUID(1802,105),"Steve",List.of());
    private static final String OVER="minecraft:overworld";
    private static final Vec3 WALKED=new Vec3(2.25,64,1.75),BY=new Vec3(.1,0,-.2),UP=new Vec3(2.25,1,1.75),DOWN=new Vec3(-1.25,-1,-.75),CROSS=new Vec3(15.25,0,.25),AIR_WALK=new Vec3(2.75,65.25,1.75),AIR_BY=new Vec3(.125,1.125,-.25),SURVIVAL_AIR_BY=new Vec3(.625,2.375,-.25),AIR_SECOND=new Vec3(14.5,-.875,.25);
    private static final List<Vec3> REFUSED=List.of(new Vec3(128,0,0),new Vec3(0,-200,0),new Vec3(3.25,0,-.25),
            new Vec3(6.25,0,-.25),new Vec3(Double.NaN,0,0),new Vec3(0,0,0));
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void eq(Object a,Object b,String why){check(Objects.equals(a,b),why+": "+a+" != "+b);}
    private static void raw(double a,double b,String why){eq(Double.doubleToRawLongBits(a),Double.doubleToRawLongBits(b),why);}
    private static void vec(Vec3 a,Vec3 b,String why){raw(a.x(),b.x(),why+" X");raw(a.y(),b.y(),why+" Y");raw(a.z(),b.z(),why+" Z");}
    private static String name(byte[] p)throws Exception{return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(p).varInt());}
    private static void prepare(Path root,boolean terrace,boolean cross,boolean air,boolean survivalAir)throws Exception{
        var dir=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));var states=VanillaWorldRegistries.v26_4_1().blockStates();
        int stone=states.decode(new StringTag("minecraft:stone"));var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);
        for(int x=0;x<16;x++)for(int z=0;z<16;z++)floor.set(x,15,z,stone);
        var section=ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,states,floor);
        for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
            var at=new ChunkPos(x,z);var doc=ChunkNbtDocument.createFull(at,-4).withSection(section);
            if(at.equals(new ChunkPos(0,0))){
                var wall=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);wall.set(5,0,1,stone);
                if(terrace)for(int px=4;px<=5;px++)for(int pz=3;pz<=4;pz++)wall.set(px,0,pz,stone);
                doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,states,wall));
            }
            if(cross&&at.equals(new ChunkPos(1,0))){
                var wall=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,states.size(),0);wall.set(3,0,1,stone);
                doc=doc.withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,states,wall));
            }
            var f=new LinkedHashMap<>(doc.tag().children());f.put("isLightOn",new ByteTag((byte)1));f.put("block_entities",new ListTag(0,List.of()));
            try(var file=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),false)){doc.withTag(new CompoundTag(f)).writeTo(file,AnvilCompression.DEFLATE,1);}
        }
        var players=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
        for(var p:List.of(A,B))players.save(p.id(),PlayerSaveFiles.withPose(new CompoundTag(air&&p.equals(A)?survivalAir?Map.of("playerGameType",new IntTag(0)):
                Map.of("playerGameType",new IntTag(1),"abilities",new CompoundTag(Map.of("flying",new ByteTag((byte)1)))):Map.of("playerGameType",new IntTag(1))),OVER,
                new SavedPlayerPosition.Position(p.equals(A)?1.5:8.5,64,1.5),new SavedPlayerPosition.Rotation(30,12)));
    }
    private static final class Capture{
        final List<byte[]> positions=Collections.synchronizedList(new ArrayList<>());
        final Set<ChunkPos> chunks=ConcurrentHashMap.newKeySet();
        final List<PlayWorldPackets.ChunkCenter> centers=Collections.synchronizedList(new ArrayList<>());
        int forget,respawn;
        void observed(byte[] p)throws Exception{
            switch(name(p)){
                case "player_position"->positions.add(p);
                case "set_chunk_cache_center"->centers.add(PlayWorldPackets.readChunkCenter(p));
                case "level_chunk_with_light"->chunks.add(ChunkPacket.decode(p).position());
                case "forget_level_chunk"->forget++;
                case "respawn"->respawn++;
                default->{}
            }
        }
    }
    public static void main(String[] args)throws Exception{
        boolean survivalAir=Arrays.asList(args).contains("--survival-air");
        boolean terrace=Arrays.asList(args).contains("--terrace"),cross=Arrays.asList(args).contains("--cross-column"),
                air=Arrays.asList(args).contains("--air")||survivalAir;
        if((terrace?1:0)+(cross?1:0)+(air?1:0)>1)throw new IllegalArgumentException("select one focused fixture");
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(path==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(path),tmp=Files.createTempDirectory("stock-relative-local-tcp");
        try{
            Path world=tmp.resolve("world");StockWorldInitializer.createFlat(world,assets,42);prepare(world,terrace,cross,air,survivalAir);
            var target=exercise(world,assets,PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin")),terrace,cross,air,survivalAir);
            var saves=new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC());
            var cold=calcite.runtime.SavedPlayerPosition.read(saves.load(A.id()).orElseThrow().data());
            eq(cold.dimension().orElseThrow(),OVER,"cold same world");var p=cold.position().orElseThrow();
            vec(new Vec3(p.x(),p.y(),p.z()),target,"cold absolute player position");
            eq(cold.rotation().orElseThrow(),new SavedPlayerPosition.Rotation(30,12),"cold unchanged yaw/pitch");
            var other=SavedPlayerPosition.read(saves.load(B.id()).orElseThrow().data()).position().orElseThrow();
            eq(other,new SavedPlayerPosition.Position(8.5,64,1.5),"other peer unchanged cold");
        }finally{try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println((air?(survivalAir?"actual encrypted stock survival free-air relative move (including falling cross-column): ":
                "actual encrypted stock creative air relative move (including cross-column): "):cross?"actual encrypted stock relative FULL crossing with deferred ACK tickets: ":terrace?"actual encrypted stock relative terrace up/down: ":"actual encrypted stock relative move: ")+" flags511/zero rotation+wire delta rounded from current owner, nonzero known horizontal velocity, absolute ACK and cold pose, blocked/out-of-height/held refusals plus pending ACK, other client isolated, "+(cross||air?"no forced ticket/realm change, normal player ticket moves on ACK":"no ticket/realm changes")+", two healthy saves");
    }
    private static Vec3 exercise(Path root,Path assets,PinnedVanillaRegistrySnapshot registry,boolean terrace,boolean cross,boolean air,boolean survivalAir)throws Exception{
        final var rejected=air?survivalAir?List.of(new Vec3(128,0,0),new Vec3(0,-200,0),new Vec3(3.25,0,-.25),new Vec3(6.25,0,-.25)):
                List.of(new Vec3(128,0,0),new Vec3(0,-200,0),new Vec3(2.75,-1.25,-.25),new Vec3(5.75,-1.25,-.25)):
                cross?List.of(new Vec3(128,0,0),new Vec3(17.25,0,-.25),new Vec3(15.25,300,.25)):terrace?List.of(new Vec3(0,-200,0),new Vec3(0,-.5,0),new Vec3(0,-1,0)):REFUSED;
        final Vec3 by=air?survivalAir?SURVIVAL_AIR_BY:AIR_BY:cross?CROSS:terrace?UP:BY;
        var rate=new TickRate();rate.setRate(40);
        var tab=new PlayRecipePackets.BookTab(false,false);var empty=PlayRecipePackets.RegistryEntries.empty();
        var recipes=new PreparedJoinPresentation.Recipes(new PlayRecipePackets.Update(List.of(),empty),new PlayRecipePackets.BookSettings(tab,tab,tab,tab),new PlayRecipePackets.BookAdd(empty,true));
        var effects=new PlayerEffectPresentation.Snapshot(List.of(),List.of(),new PlayerEffectPresentation.Appearance(false,false,List.of(),null));
        var policy=new PreparedCohortService.Policy("local-relative-fixture",SERVER,32,true,rate,()->17L,2,1800,Duration.ofSeconds(8));
        var stop=new AtomicBoolean();var want=new AtomicInteger();var asked=new AtomicInteger();var tick=new AtomicLong();
        var seen=new AtomicReference<AuthoritativeMovement.Snapshot>();var before=new AtomicReference<AuthoritativeMovement.Snapshot>();
        var placement=new AtomicReference<RegionScheduler.Placement>();
        var observer=new PreparedCohortService.AfterTick(){
            PreparedCohortService.TicketedWorld owner;
            public void worldOpened(PreparedCohortService.TicketedWorld value)throws java.io.IOException{
                owner=value;owner.bindFunctionRunner(ignored->{});owner.setGameRule("spawn_mobs",0);owner.setGameRule("random_tick_speed",0);owner.setGameRule("advance_weather",0);
            }
            public boolean listensForStockRelativeMoves(){return true;}
            public Optional<Vec3> stockRelativeMove(long now,PreparedCohortService.Player p){
                if(!p.id().equals(A.id())||want.get()==asked.get())return Optional.empty();
                int phase=want.get();check(p.dimension().equals(OVER)&&p.selectorEntered()>0,"current owner receipt");
                if(phase==rejected.size()+1||(terrace||air)&&phase==rejected.size()+3)before.set(p.motion());asked.set(phase);
                return Optional.of(phase<=rejected.size()?rejected.get(phase-1):phase==rejected.size()+1?by:
                        (terrace||air)&&phase==rejected.size()+3?(air?AIR_SECOND:DOWN):new Vec3(.25,0,.25));
            }
            public boolean continuePlaying(long now,List<PreparedCohortService.Player> players){
                if(players.size()==2){
                    tick.set(now);placement.set(owner.regionPlacement());
                    seen.set(players.stream().filter(p->p.id().equals(A.id())).findFirst().orElseThrow().motion());
                }
                return !stop.get();
            }
        };
        var pub=new LiveBlockPublications();var factory=LocatorStockWorldFixture.factory(assets,registry,pub,rate);
        var status=new WireServer.Status(2,0,"relative local fixture",List.of(),Optional.empty(),true,"");
        var authority=java.security.KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic();var chat=new PreparedCohortService.ChatPolicy(List.of(authority),100,100);
        Vec3 target;
        try(var listener=PreparedCohortListener.bind(new InetSocketAddress("127.0.0.1",0),200,30000,2);var service=Executors.newSingleThreadExecutor();var readers=Executors.newFixedThreadPool(2)){
            var address=listener.boundAddress();
            var drive=service.submit(()->PreparedCohortService.runWithTicketedWorld(listener,root,registry,
                    (n,digest,ip)->List.of(A,B).stream().filter(p->p.name().equals(n)).findFirst(),policy,
                    (ack,placed)->new PreparedJoinPresentation.OwnerView(status,0,2,0,rate.snapshot(),recipes,effects,
                            new PreparedOverworldEnvironment.Levels(0,0,0,0),new PlayLevelInfoPackets.Content(0,0,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty())),
                    observer,factory,pub,chat));
            try(var sa=new Socket();var sb=new Socket()){
                var aw=new Capture();var bw=new Capture();var a=join(sa,address,A,aw);var b=join(sb,address,B,bw);
                var ar=readers.submit(()->{read(a,aw);return null;});var br=readers.submit(()->{read(b,bw);return null;});
                synchronized(a){SavedWorldTcpAdmissionTest.move(a,WALKED,30,12);}
                SavedWorldTcpAdmissionTest.until(()->seen.get()!=null&&seen.get().loaded()&&!seen.get().awaitingTeleport()&&
                        seen.get().position().equals(WALKED)&&seen.get().physics().onGround()&&seen.get().knownMovement().x()!=0);
                if(air&&!survivalAir){
                    check(seen.get().profile().abilities().flying()&&seen.get().profile().abilities().mayFly(),
                            "existing verified saved creative flight, no new flight input authority");
                    synchronized(a){a.send(PlayMovementPackets.write(new PlayMovementPackets.PositionRotation(AIR_WALK.x(),AIR_WALK.y(),AIR_WALK.z(),30,12,0)));
                        a.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));}
                    SavedWorldTcpAdmissionTest.until(()->seen.get().position().equals(AIR_WALK)&&!seen.get().physics().onGround()
                            &&seen.get().knownMovement().y()!=0);
                }
                if(survivalAir)check(seen.get().profile().mode()==AuthoritativeMovement.Mode.SURVIVAL&&!seen.get().profile().abilities().mayFly(),"ordinary no-flight Survival origin");
                var origin=air&&!survivalAir?AIR_WALK:WALKED;
                var oldPlacement=placement.get();
                if(cross||air)check(aw.chunks.contains(new ChunkPos(1,0))&&aw.chunks.size()==49,"destination already sent before request");
                for(int i=1;i<=rejected.size();i++){
                    int phase=i;long at=tick.get();want.set(i);
                    SavedWorldTcpAdmissionTest.until(()->asked.get()==phase&&tick.get()>at+1);
                    eq(aw.positions.size(),1,"no refused wire "+phase);eq(seen.get().position(),origin,"refused position "+phase);
                }
                int accept=rejected.size()+1;want.set(accept);
                SavedWorldTcpAdmissionTest.until(()->asked.get()==accept&&aw.positions.size()==2&&seen.get().awaitingTeleport());
                var start=before.get();check(start.knownMovement().x()!=0&&(air&&!survivalAir?start.knownMovement().y()!=0:start.knownMovement().y()==0),"actual nonzero native known movement");
                target=new Vec3(start.position().x()+by.x(),start.position().y()+by.y(),start.position().z()+by.z());
                var wire=new Vec3(target.x()-start.position().x(),target.y()-start.position().y(),target.z()-start.position().z());
                var pos=PlayJoinBootstrap.readPosition(aw.positions.get(1));
                eq(pos.relativeFlags(),511,"all native Relative bits");vec(new Vec3(pos.x(),pos.y(),pos.z()),wire,"native current-minus-destination double");
                vec(new Vec3(pos.dx(),pos.dy(),pos.dz()),new Vec3(0,0,0),"native zero wire delta velocity");
                raw(pos.yaw(),0,"native zero wire yaw");raw(pos.pitch(),0,"native zero wire pitch");
                eq(pos.teleportId(),PlayJoinBootstrap.readPosition(aw.positions.getFirst()).teleportId()+1,"one allocated teleport ID");
                byte[] expected=PlayJoinBootstrap.writePosition(new PlayJoinBootstrap.PlayerPosition(pos.teleportId(),wire.x(),wire.y(),wire.z(),0,0,0,0,0,511));
                check(Arrays.equals(aw.positions.get(1),expected),"complete exact native-derived position body");
                var rotated=AuthoritativeMovement.rotateDelta(start.knownMovement(),start.facing(),start.facing());
                var velocity=new Vec3(rotated.x()+0, (rotated.y()+0)*0.0, rotated.z()+0);
                vec(seen.get().physics().velocity(),velocity,"native server retained horizontal velocity");
                vec(seen.get().position(),target,"native absolute server destination");
                eq(seen.get().facing(),start.facing(),"native retained face");check(seen.get().physics().onGround(),"native server settle ground");
                long at=tick.get();want.set(accept+1);
                SavedWorldTcpAdmissionTest.until(()->asked.get()==accept+1&&tick.get()>at+1);
                eq(aw.positions.size(),2,"pending teleport refusal");eq(seen.get().position(),target,"no second motion");
                if(cross){
                    SavedWorldTcpAdmissionTest.until(()->aw.centers.contains(new PlayWorldPackets.ChunkCenter(1,0)));
                    eq(placement.get().players(),oldPlacement.players(),"native old player ticket anchor before ACK");
                    eq(placement.get().tickets(),oldPlacement.tickets(),"no forced destination ticket");
                    long staleAt=tick.get();
                    synchronized(a){a.send(PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(pos.teleportId()-1,target.x(),target.y(),target.z(),30,12)));}
                    SavedWorldTcpAdmissionTest.until(()->tick.get()>staleAt+2);
                    check(seen.get().awaitingTeleport(),"stale ACK must not commit ticket");
                    eq(placement.get().players(),oldPlacement.players(),"stale ACK preserves prior player ticket");
                }
                synchronized(a){a.send(PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(pos.teleportId(),target.x(),target.y(),target.z(),30,12)));}
                Vec3 firstTarget=target;
                SavedWorldTcpAdmissionTest.until(()->!seen.get().awaitingTeleport()&&seen.get().position().equals(firstTarget));
                if(air){
                    check(firstTarget.y()==66.375,"actual fractional air target");
                    var walked=new Vec3(firstTarget.x()+.125,firstTarget.y()-.25,firstTarget.z());
                    synchronized(a){a.send(PlayMovementPackets.write(new PlayMovementPackets.PositionRotation(walked.x(),walked.y(),walked.z(),30,12,0)));
                        a.send(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));}
                    SavedWorldTcpAdmissionTest.until(()->seen.get().position().equals(walked)&&seen.get().knownMovement().y()<0
                            &&!seen.get().floating()&&seen.get().floatingTicks()==0);
                    want.set(accept+2);
                    SavedWorldTcpAdmissionTest.until(()->asked.get()==accept+2&&aw.positions.size()==3&&seen.get().awaitingTeleport());
                    var prior=before.get();
                    target=new Vec3(prior.position().x()+AIR_SECOND.x(),prior.position().y()+AIR_SECOND.y(),prior.position().z()+AIR_SECOND.z());
                    var second=PlayJoinBootstrap.readPosition(aw.positions.get(2));
                    var delta=new Vec3(target.x()-prior.position().x(),target.y()-prior.position().y(),target.z()-prior.position().z());
                    eq(second.relativeFlags(),511,"native air crossing flags");vec(new Vec3(second.x(),second.y(),second.z()),delta,"native air crossing wire");
                    vec(new Vec3(second.dx(),second.dy(),second.dz()),new Vec3(0,0,0),"native air crossing zero delta");
                    var kept=AuthoritativeMovement.rotateDelta(prior.knownMovement(),prior.facing(),prior.facing());
                    vec(seen.get().physics().velocity(),new Vec3(kept.x()+0,(kept.y()+0)*0.0,kept.z()+0),"native air descending retained velocity");
                    vec(seen.get().position(),target,"native air crossing absolute position");check(seen.get().physics().onGround(),"native teleport settles even in free air");
                    SavedWorldTcpAdmissionTest.until(()->aw.centers.contains(new PlayWorldPackets.ChunkCenter(1,0)));
                    eq(placement.get().players(),oldPlacement.players(),"air crossing prior anchor before ACK");
                    Vec3 last=target;
                    synchronized(a){a.send(PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(second.teleportId(),last.x(),last.y(),last.z(),30,12)));}
                    SavedWorldTcpAdmissionTest.until(()->!seen.get().awaitingTeleport()&&seen.get().position().equals(last));
                }else if(terrace){
                    eq(firstTarget.y(),65.0,"real upper stone support");
                    // Walk on the upper FULL stone terrace, then move down to a
                    // different real ground column cell without stopping.
                    var walkedUpper=new Vec3(firstTarget.x()+.15,firstTarget.y(),firstTarget.z()+.1);
                    synchronized(a){SavedWorldTcpAdmissionTest.move(a,walkedUpper,30,12);}
                    SavedWorldTcpAdmissionTest.until(()->seen.get().position().equals(walkedUpper)&&seen.get().physics().onGround()&&seen.get().knownMovement().x()!=0);
                    want.set(accept+2);
                    SavedWorldTcpAdmissionTest.until(()->asked.get()==accept+2&&aw.positions.size()==3&&seen.get().awaitingTeleport());
                    var prior=before.get();
                    target=new Vec3(prior.position().x()+DOWN.x(),prior.position().y()+DOWN.y(),prior.position().z()+DOWN.z());
                    var down=PlayJoinBootstrap.readPosition(aw.positions.get(2));
                    var relative=new Vec3(target.x()-prior.position().x(),target.y()-prior.position().y(),target.z()-prior.position().z());
                    eq(down.relativeFlags(),511,"native down flags");vec(new Vec3(down.x(),down.y(),down.z()),relative,"native down wire");
                    vec(new Vec3(down.dx(),down.dy(),down.dz()),new Vec3(0,0,0),"native down zero delta");
                    var kept=AuthoritativeMovement.rotateDelta(prior.knownMovement(),prior.facing(),prior.facing());
                    vec(seen.get().physics().velocity(),new Vec3(kept.x()+0,(kept.y()+0)*0.0,kept.z()+0),"native down retained velocity");
                    vec(seen.get().position(),target,"native down absolute position");eq(target.y(),64.0,"actual lower stone support");
                    Vec3 last=target;
                    synchronized(a){a.send(PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(down.teleportId(),last.x(),last.y(),last.z(),30,12)));}
                    SavedWorldTcpAdmissionTest.until(()->!seen.get().awaitingTeleport()&&seen.get().position().equals(last));
                }
                eq(bw.positions.size(),1,"other peer no self-relative packet");
                if(cross||air){
                    SavedWorldTcpAdmissionTest.until(()->placement.get().players().stream().anyMatch(player->player.x()==1&&player.z()==0));
                    eq(placement.get().players().size(),oldPlacement.players().size(),"same two entity ticket owners");
                    eq(placement.get().players().stream().map(RegionLayout.Player::id).sorted().toList(),
                            oldPlacement.players().stream().map(RegionLayout.Player::id).sorted().toList(),"same entity identities");
                    eq(placement.get().players().stream().filter(player->player.x()==1&&player.z()==0).count(),1L,"only acknowledged player anchor moved");
                    check(aw.forget>0,"ordinary sender forgets old fringe after real view shift");
                }else{eq(aw.forget,0,"same view");eq(aw.chunks.size(),49,"no new FULL view");}
                eq(bw.forget,0,"other peer view");eq(aw.respawn,0,"no realm change");eq(bw.respawn,0,"other realm unchanged");
                eq(placement.get().tickets(),oldPlacement.tickets(),"same exact ticket graph");
                check(!ar.isDone()&&!br.isDone(),"both peers stay active");
                sa.shutdownOutput();sb.shutdownOutput();stop.set(true);ar.get(10,TimeUnit.SECONDS);br.get(10,TimeUnit.SECONDS);
            }finally{stop.set(true);var result=drive.get(30,TimeUnit.SECONDS);
                check(result.exits().size()==2&&result.exits().stream().allMatch(e->e.saved()&&e.failure().isEmpty()),"unhealthy cohort "+result.exits());}
        }
        return target;
    }
    private static SavedWorldTcpAdmissionTest.Client join(Socket socket,InetSocketAddress address,LoginPackets.Profile profile,Capture out)throws Exception{
        socket.connect(address);socket.setSoTimeout(20000);var c=new SavedWorldTcpAdmissionTest.Client(socket);
        c.configure(profile,address.getPort(),profile.id(),SERVER,false);check(Arrays.equals(c.read(),ConfigurationPackets.finish()),"configuration finish");
        c.send(ConfigurationPackets.acceptedFinish());
        for(int i=0;i<4096;i++){
            var p=c.read();out.observed(p);
            switch(name(p)){
                case "player_position"->{SavedWorldTcpAdmissionTest.ack(c,PlayJoinBootstrap.readPosition(p));c.send(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));}
                case "chunk_batch_finished"->{c.send(PlayWorldPackets.writeBatchAcknowledged(64));if(out.chunks.size()==49)return c;}
                default->{}
            }
        }
        throw new AssertionError("missing full stock view "+out.chunks.size());
    }
    private static void read(SavedWorldTcpAdmissionTest.Client c,Capture out)throws Exception{
        for(byte[] p;(p=c.next())!=null;){out.observed(p);if(name(p).equals("chunk_batch_finished"))synchronized(c){c.send(PlayWorldPackets.writeBatchAcknowledged(64));}}
    }
}
