package calcite.runtime;
import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayMovementPackets;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static calcite.runtime.StockInsideReadOrderTest.check;

/** Reusable source-stuck receipt, real collision owner and actual client packet guard.
 * Deliberately does not admit any new ordinary live block inside source. */
public final class StockPlayerStuckMoveTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final Vec3 INITIAL_V=new Vec3(.125,-.125,.25);
    private static final double[][] SCENES={{4.5,75,.125,0,0},{4.5,75,.25,.125,-.25},{4.5,75,0,-.25,0},
            {4.5,75,0,0,0},{4.5,75,0,0,.125},{4.5,75,1.5,0,0},{8.5,75,2,0,0},{4.5,64,0,.25,0}};
    private static StockWorldGeneration generator(Path assets)throws Exception{
        var flat=new CompoundTag(Map.of("type",new StringTag("minecraft:flat"),"settings",new CompoundTag(Map.of(
                "layers",new ListTag(10,List.of(new CompoundTag(Map.of("height",new IntTag(128),"block",new StringTag("minecraft:stone"))))),
                "biome",new StringTag("minecraft:plains")))));
        var settings=new CompoundTag(Map.of("seed",new LongTag(3053),"generate_structures",new ByteTag((byte)0),"dimensions",
                new CompoundTag(Map.of(DIM,new CompoundTag(Map.of("type",new StringTag(DIM),"generator",flat))))));
        return StockWorldGeneration.open(settings,DIM,SurfaceAssets.open(assets.resolve("surface.json.gz")),null,assets.resolve("features.gz"),null);
    }
    private static final class Store implements TicketedStockChunks.Storage {
        final Path dir;final StockWorldGeneration gen;int loads;
        Store(Path dir,StockWorldGeneration gen)throws IOException{this.dir=Files.createDirectories(dir);this.gen=gen;}
        byte[] raw(ChunkPos at)throws IOException{try(var r=AnvilRegionFile.openReadOnly(dir,at.regionX(),at.regionZ())){return r.read(at).orElseThrow();}}
        public Optional<FreshStockLighting.Full> load(ChunkPos at)throws IOException{
            loads++;try(var r=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),true)){
                var prior=ChunkNbtDocument.readFrom(r,at);
                if(prior.isPresent())return Optional.of(new FreshStockLighting.Full(SavedChunkFeed.decodeStock(prior.get(),StockInsideReadOrderTest.BOUNDS).packet(),
                        new SavedChunkTicks.Queues(List.of(),List.of()),prior.get()));
                var region=gen.begin(at);while(region.advance()){}
                var made=FreshStockLighting.finish(at,region.take().orElseThrow(),true,StockInsideReadOrderTest.TICKS,0);
                made.document().writeTo(r,AnvilCompression.DEFLATE,1);return Optional.of(made.full());
            }
        }
        public void save(ChunkPos at,ChunkNbtDocument old,ChunkNbtDocument next,AtomicBoolean permit)throws IOException{
            try(var r=AnvilRegionFile.open(dir,at.regionX(),at.regionZ(),true)){
                check(permit.get()&&Arrays.equals(old.bytes(),ChunkNbtDocument.readFrom(r,at).orElseThrow().bytes()),"current physical terrain");
                next.writeTo(r,AnvilCompression.DEFLATE,1);
            }
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated data,AtomicBoolean permit){throw new AssertionError("independent generation");}
    }

    private static String bits(double d){return Long.toUnsignedString(Double.doubleToRawLongBits(d));}
    private static String bits(Vec3 p){return bits(p.x())+"\t"+bits(p.y())+"\t"+bits(p.z());}
    private static AuthoritativeMovement.Profile profile(boolean noPhysics){
        return new AuthoritativeMovement.Profile(AuthoritativeMovement.Mode.SURVIVAL,AuthoritativeMovement.Abilities.SURVIVAL,
                AuthoritativeMovement.Posture.ON_FOOT,new AuthoritativeMovement.Body(PlayerPose.STANDING,1,.6F,noPhysics,
                false,false,false,0,.08,true));
    }
    private static AuthoritativeMovement.Physics physics(Vec3 position){return physics(position,false);}
    private static AuthoritativeMovement.Physics physics(Vec3 position,boolean ground){
        return new AuthoritativeMovement.Physics(position,INITIAL_V,ground,false,false,false,null,false);
    }
    private static final class Probe extends MovementCollisionWorld{
        AuthoritativeMovement.Physics predicted;
        Probe(Geometry world){super(world);}
        void source(int kind){if(kind==3)nativeStuck(NativeStuck.WEB);nativeStuck(NativeStuck.values()[kind]);}
        boolean pending(){return nativeStuckPending();}
        @Override public AuthoritativeMovement.Physics simulate(AuthoritativeMovement.Snapshot s,Vec3 d,boolean ground){
            predicted=super.simulate(s,d,ground);return predicted;
        }
    }
    private static void acknowledge(PlayMotionBinding packets,AuthoritativeMovement owner,AuthoritativeMovement.Result result)throws Exception{
        if(result.correction()!=null){
            var p=owner.snapshot().position();var t=result.correction();
            packets.receive(PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(t.id(),p.x(),p.y(),p.z(),0,0)));
            check(!owner.snapshot().awaitingTeleport(),"actual correction accepted");
        }
    }
    public static void main(String[] args)throws Exception{
        List<String> nativeRows=List.of();boolean emit=args.length!=0;
        if(!emit)try(var in=Objects.requireNonNull(StockPlayerStuckMoveTest.class.getResourceAsStream("stock-player-stuck-move-source.tsv"))){
            nativeRows=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        Path assets=Path.of(System.getenv("CALCITE_TEST_PLAY_ASSETS"));var root=Files.createTempDirectory("stock-player-stuck");
        int rows=0,blocked=0,accepted=0,retained=0,reopened=0,coldResumes=0;
        try{
            var store=new Store(root.resolve("terrain"),generator(assets));
            try(var level=new TicketedStockLevel(4,1,store,store.gen,new StockInsideReadOrderTest.Immediate(),true,
                    StockInsideReadOrderTest.TICKS,()->0L,StockInsideReadOrderTest.BOUNDS);var hold=level.holdSpawn(C)){
                StockLocalBlockCommandOwnerTest.load(level,C);level.promoteWaitingBodies();level.settleBetweenTicks();int loads=store.loads;
                var play=new LivePlayWorld(level,true,e->{});
                int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
                for(int y=75;y<=76;y++){var p=new BlockPos(10,y,8);check(play.replace(p,stone,3).isPresent(),"physical wall");play.flush();}
                byte[] raw=store.raw(C);
                var shape=MovementShapeCatalog.builtin();var geometry=new LiveMovementGeometry(level::block,shape,BlockRaycast.Border.widest(),-64,320);
                var filesPath=root.resolve("players/data");var files=new PlayerSaveFiles(filesPath,Clock.systemUTC());
                for(int kind=0;kind<4;kind++)for(int scene=0;scene<SCENES.length;scene++)for(boolean noPhysics:new boolean[]{false,true})for(boolean cold:new boolean[]{false,true}){
                    if(cold&&!noPhysics)continue;
                    var c=SCENES[scene];var probe=new Probe(geometry);
                    var owner=new AuthoritativeMovement(probe,physics(new Vec3(c[0],c[1],8.5),scene==7),new AuthoritativeMovement.Angles(0,0),profile(noPhysics));
                    var packets=new PlayMotionBinding(owner,()->AuthoritativeMovement.Rules.DEFAULT,()->true);
                    packets.receive(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
                    // Explicitly feed the known stock transition to the scoped
                    // protected receipt, as a future inside source will do.
                    // No production source currently admits player stuck state.
                    probe.source(kind);
                    var id=new UUID(3096,rows);
                    for(int turn=1;turn<=2;turn++){
                        if(turn==2&&cold){
                            check(probe.pending(),"live no-physics state still held before close");
                            var saved=PlayerSaveFiles.readOnly(filesPath).load(id).orElseThrow().data();
                            var old=SavedPlayerPosition.read(saved).position().orElseThrow();
                            probe=new Probe(geometry);
                            owner=SavedPlayerPosition.stockJoinMotion(probe,new Vec3(old.x(),old.y(),old.z()),new AuthoritativeMovement.Angles(0,0),saved);
                            packets=new PlayMotionBinding(owner,()->AuthoritativeMovement.Rules.DEFAULT,()->true);
                            var join=owner.teleport(owner.snapshot().position(),owner.snapshot().facing());
                            packets.receive(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
                            packets.receive(PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(join.id(),old.x(),old.y(),old.z(),0,0)));
                            check(!probe.pending()&&!owner.snapshot().awaitingTeleport(),"actual cold join clears transient motion receipt");
                            coldResumes++;
                        }
                        owner.profile(profile(noPhysics&&turn==1));packets.beginOwnerTick();
                        var from=owner.snapshot().position();
                        var target=turn==1?new Vec3(from.x()+c[2],from.y()+c[3],from.z()+c[4]):new Vec3(from.x()-.125,from.y(),from.z()-.125);
                        var result=packets.receive(PlayMovementPackets.write(new PlayMovementPackets.Position(target.x(),target.y(),target.z(),0))).result();
                        boolean rejected=result.outcome()==AuthoritativeMovement.Outcome.BLOCKED;
                        check(rejected||result.outcome()==AuthoritativeMovement.Outcome.ACCEPTED,"actual packet "+result.outcome());
                        var p=probe.predicted;check(p!=null,"actual simulation");
                        if(rejected)blocked++;else accepted++;
                        if(probe.pending())retained++;
                        String row=kind+"\t"+scene+"\t"+noPhysics+"\t"+cold+"\t"+turn+"\t"+bits(p.position())+"\t"+bits(p.velocity())
                                +"\t"+p.horizontalCollision()+"\t"+p.verticalCollision()+"\t"+p.verticalBelow()+"\t"+probe.pending()
                                +"\t"+rejected+"\t"+bits(owner.snapshot().position());
                        if(emit)System.out.println(row);else check(row.equals(nativeRows.get(rows)),"native "+rows+"\n"+row+"\n"+nativeRows.get(rows));
                        var pos=owner.snapshot().position();
                        var velocity=owner.snapshot().physics().velocity();
                        var tag=PlayerSaveFiles.withPose(new CompoundTag(Map.of("fall_distance",new DoubleTag(0),"OnGround",new ByteTag((byte)0),
                                "Motion",new ListTag(6,List.of(new DoubleTag(velocity.x()),new DoubleTag(velocity.y()),new DoubleTag(velocity.z()))))),DIM,
                                new SavedPlayerPosition.Position(pos.x(),pos.y(),pos.z()),new SavedPlayerPosition.Rotation(0,0));
                        files.save(id,tag);var persisted=PlayerSaveFiles.readOnly(filesPath).load(id).orElseThrow().data();
                        check(persisted.children().get("Pos").equals(tag.children().get("Pos"))&&!persisted.children().containsKey("stuckSpeedMultiplier"),"physical position, transient receipt not saved");reopened++;
                        acknowledge(packets,owner,result);
                        packets.receive(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));packets.endOwnerTick(true);
                        rows++;
                    }
                }
                // Before-simulation movement guards do not consume the state.
                var guardProbe=new Probe(geometry);guardProbe.source(3);
                var guarded=new AuthoritativeMovement(guardProbe,physics(new Vec3(4.5,75,8.5)),new AuthoritativeMovement.Angles(0,0),profile(false));
                var ingress=new PlayMotionBinding(guarded,()->AuthoritativeMovement.Rules.DEFAULT,()->true);
                ingress.receive(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));ingress.beginOwnerTick();
                var refused=ingress.receive(PlayMovementPackets.write(new PlayMovementPackets.Position(104.5,75,8.5,0))).result();
                check(refused.outcome()==AuthoritativeMovement.Outcome.TOO_QUICK&&guardProbe.pending()&&guardProbe.predicted==null,"too quick guard preserved");
                // Native absence of the level's movement facts is an
                // uncollided return before Body.unstuck_move.
                var absent=new Probe(new MovementCollisionWorld.Geometry(){
                    public boolean factsReady(AuthoritativeMovement.Snapshot ignored){return false;}
                    public List<BodyKinematics.Contact> blocks(AuthoritativeMovement.Snapshot s,Aabb b,MovementCollisionWorld.Query q){throw new AssertionError();}
                    public boolean isAir(AuthoritativeMovement.Snapshot s,BlockPos p){return true;}
                });
                absent.source(0);var unready=new AuthoritativeMovement(absent,physics(new Vec3(4.5,75,8.5)),new AuthoritativeMovement.Angles(0,0),profile(false));
                var unavailable=new PlayMotionBinding(unready,()->AuthoritativeMovement.Rules.DEFAULT,()->true);
                unavailable.receive(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));unavailable.beginOwnerTick();
                var direct=unavailable.receive(PlayMovementPackets.write(new PlayMovementPackets.Position(4.625,75,8.5,0))).result();
                check(direct.outcome()==AuthoritativeMovement.Outcome.ACCEPTED&&absent.pending()
                        &&absent.predicted.velocity().equals(INITIAL_V)&&unready.snapshot().position().x()==4.625,"no facts early return");
                check(Arrays.equals(raw,store.raw(C))&&store.loads==loads,"physical terrain unchanged");
            }
        }finally{StockInsideReadOrderTest.cleanup(root);}
        check(rows==192&&accepted>0&&blocked>0&&retained==64&&reopened==rows&&coldResumes==32,"lifetime coverage");
        if(!emit){check(nativeRows.size()==rows,"native rows");System.out.println(rows+" exact stock stuck movement proposals, "+accepted+" accepted/"+blocked+
                " rejected actual packets, "+retained+" no-physics retained source receipts, "+reopened+" cold player positions, "+coldResumes+" actual fresh motion owners, too-quick/no-facts guards");}
    }
}
