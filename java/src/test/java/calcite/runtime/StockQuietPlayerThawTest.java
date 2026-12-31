package calcite.runtime;
import calcite.game.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayAttributePackets;
import calcite.wire.PlayEntityMetadata;
import calcite.wire.PlayMovementPackets;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import static calcite.runtime.StockInsideReadOrderTest.check;

/** Ordinary dry-air player freezing exit, native f32 movement penalty and
 * actual cold player file resume. No powder-snow movement or damage claim. */
public final class StockQuietPlayerThawTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final HexFormat HEX=HexFormat.of();
    private static String slots(TicketedStockLevel l){return String.join(",",l.residentReadStatusSlots().stream().map(r->r.key()+":"+r.status()).toList());}
    private static String pending(TicketedStockLevel l){return String.join(",",l.pendingResidentReadRows().stream().map(r->r.key()+"@"+r.level()).toList());}
    private static int fire(StockPlayVitals p){return ((ShortTag)p.snapshot().children().get("Fire")).value();}
    private static String bits(double d){return Long.toUnsignedString(Double.doubleToRawLongBits(d));}
    private static StockPlayVitals body(int frozen,int fire)throws Exception{return new StockPlayVitals(new CompoundTag(Map.of(
            "Fire",new ShortTag((short)fire),"TicksFrozen",new IntTag(frozen))));}
    private static final class Motion {
        final AuthoritativeMovement owner;final PlayMotionBinding packets;
        Motion(StockPlayVitals v,StockPlayInventoryOwner inv,TicketedStockLevel level,MovementShapeCatalog shapes,Vec3 start){
            var geometry=new LiveMovementGeometry(level::block,shapes,BlockRaycast.Border.widest(),-64,320);
            var collision=new MovementCollisionWorld(geometry){
                public void playerMoved(AuthoritativeMovement.Snapshot m,Vec3 from,boolean ground,boolean accepted,boolean up){
                    if(accepted)v.environmentMove(1,m,from,level,null,inv);
                }
            };
            owner=new AuthoritativeMovement(collision,start,new AuthoritativeMovement.Angles(0,0));
            packets=new PlayMotionBinding(owner,()->AuthoritativeMovement.Rules.DEFAULT,()->true);
        }
        void start()throws Exception{packets.receive(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));}
        void turn(boolean move)throws Exception{
            packets.beginOwnerTick();
            if(move){
                Vec3 start=owner.snapshot().position(),end=new Vec3(start.x()==8.5?8.625:8.5,75,8.5);
                var result=packets.receive(PlayMovementPackets.write(new PlayMovementPackets.Position(end.x(),end.y(),end.z(),0)));
                check(result.result().outcome()==AuthoritativeMovement.Outcome.ACCEPTED&&owner.snapshot().position().equals(end),"actual thaw packet");
            }
        }
        void end()throws Exception{packets.receive(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));packets.endOwnerTick(true);}
    }
    private static StockWorldGeneration gen(Path assets)throws Exception{
        var flat=new CompoundTag(Map.of("type",new StringTag("minecraft:flat"),"settings",new CompoundTag(Map.of(
                "layers",new ListTag(10,List.of(new CompoundTag(Map.of("height",new IntTag(128),"block",new StringTag("minecraft:stone"))))),
                "biome",new StringTag("minecraft:plains")))));
        var settings=new CompoundTag(Map.of("seed",new LongTag(3053),"generate_structures",new ByteTag((byte)0),"dimensions",
                new CompoundTag(Map.of(DIM,new CompoundTag(Map.of("type",new StringTag(DIM),"generator",flat))))));
        return StockWorldGeneration.open(settings,DIM,SurfaceAssets.open(assets.resolve("surface.json.gz")),null,assets.resolve("features.gz"),null);
    }
    private static final class Run {
        int n,issued,cold,resume,moved,attrs,removed;
        final List<String> expected;final boolean emit;final PlayerSaveFiles files;final Path players;
        final TicketedStockLevel level;final MovementShapeCatalog shapes;final java.util.concurrent.atomic.AtomicBoolean rain;
        Run(boolean emit,List<String> expected,TicketedStockLevel level,MovementShapeCatalog shapes,Path players,java.util.concurrent.atomic.AtomicBoolean rain)throws Exception{
            this.emit=emit;this.expected=expected;this.level=level;this.shapes=shapes;this.players=players;this.rain=rain;
            files=new PlayerSaveFiles(players,Clock.systemUTC());
        }
        void path(int initial,int mode,int turns,int coldAt)throws Exception{
            rain.set(mode==1);var v=body(initial,1);
            var inv=new StockPlayInventoryOwner(null,0,()->true);inv.ingress().attach();
            var motion=new Motion(v,inv,level,shapes,new Vec3(8.5,75,8.5));motion.start();
            var id=new UUID(3053,n); boolean hadModifier=false;
            for(int turn=1;turn<=turns;turn++){
                if(turn==coldAt){
                    Vec3 at=motion.owner.snapshot().position();var saved=PlayerSaveFiles.readOnly(players).load(id).orElseThrow().data();
                    v=new StockPlayVitals(saved);motion=new Motion(v,inv,level,shapes,at);motion.start();
                    hadModifier=false;resume++;
                }
                check(v.status().frozen()>0,"expected frozen");
                motion.turn(mode==1);if(mode==1)moved++;level.clearResidentReadSlots();
                var packets=v.environmentTick(1,motion.owner.snapshot(),level,inv,p->{throw new AssertionError("unexpected tracked packet");});
                int frozen=v.status().frozen();check(v.health()==20&&fire(v)==-20,"quiet cold body");
                String metadata=HEX.formatHex(packets.getFirst());var meta=PlayEntityMetadata.read(packets.getFirst());
                check(meta.fields().equals(List.of(new PlayEntityMetadata.Field(7,new PlayEntityMetadata.IntegerField(1,frozen)))),"actual dirty freezing metadata");
                String attribute="-";double speed=(double).1F;
                if(frozen>0||hadModifier){
                    check(packets.size()==2,"native changed attribute");var raw=packets.getLast();attribute=HEX.formatHex(raw);
                    var a=PlayAttributePackets.read(raw).attributes().getFirst();check(a.networkId()==26&&a.base()==(double).1F,"native stock walk base");
                    if(frozen>0){
                        check(a.modifiers().size()==1&&a.modifiers().getFirst().id().equals("minecraft:powder_snow"),"actual transient modifier");
                        speed+=a.modifiers().getFirst().amount();attrs++;
                        check(v.movementSpeed(Map.of())==speed,"attack movement-speed owner");
                    }else{check(a.modifiers().isEmpty(),"penalty removed");removed++;}
                }else check(packets.size()==1,"no dirty speed attribute");
                hadModifier=frozen>0;
                var present=v.presentation(motion.owner.snapshot());check(present.metadata().contains(meta.fields().getFirst()),"peer current freeze");
                check(present.attributes().size()==(hadModifier?1:0),"peer exact live modifier");
                Vec3 pos=motion.owner.snapshot().position();var save=PlayerSaveFiles.withPose(v.snapshot(),DIM,
                        new SavedPlayerPosition.Position(pos.x(),pos.y(),pos.z()),new SavedPlayerPosition.Rotation(0,0));files.save(id,save);
                var persisted=PlayerSaveFiles.readOnly(players).load(id).orElseThrow().data();var restored=new StockPlayVitals(persisted);
                check(restored.status().frozen()==frozen&&fire(restored)==-20&&!persisted.children().containsKey("attributes")
                        &&persisted.children().get("Pos").equals(save.children().get("Pos")),"cold native transient attribute absent");cold++;
                String row=initial+"\t"+mode+"\t"+coldAt+"\t"+turn+"\t"+frozen+"\t"+fire(v)+"\t"+bits(speed)+"\t"+metadata+"\t"+attribute+"\t"+slots(level)+"\t"+pending(level);
                if(emit)System.out.println(row);else check(row.equals(expected.get(n)),"native "+n+"\n"+row+"\n"+expected.get(n));
                var reads=level.pendingResidentReadRows();level.settleBetweenTicks();
                for(var r:reads){check(level.hasReadTicket(ChunkPos.unpack(r.key()),r.level()),"real UNKNOWN");issued++;}
                level.ageTickets(true);level.ageTickets(true);
                for(var r:reads)check(!level.hasReadTicket(ChunkPos.unpack(r.key()),r.level()),"native UNKNOWN expiry");
                motion.end();n++;
            }
        }
    }
    public static void main(String[] args)throws Exception{
        List<String> rows=List.of();boolean emit=args.length!=0;
        if(!emit)try(var in=Objects.requireNonNull(StockQuietPlayerThawTest.class.getResourceAsStream("stock-quiet-player-thaw-source.tsv"))){
            rows=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var assets=Path.of(System.getenv("CALCITE_TEST_PLAY_ASSETS"));var climate=StockSpawnSettings.load(assets.resolve("server-26.4.1.jar"));
        var root=Files.createTempDirectory("stock-player-thaw");
        try{
            var store=new StockInsideReadOrderTest.Store(root.resolve("terrain"),gen(assets));
            try(var level=StockInsideReadOrderTest.level(store);var hold=level.holdSpawn(C)){
                StockLocalBlockCommandOwnerTest.load(level,C);level.promoteWaitingBodies();level.settleBetweenTicks();
                byte[] raw=store.raw(C);int loads=store.loads;
                var rain=new java.util.concurrent.atomic.AtomicBoolean();
                var clear=new StockWeatherCycle(new SavedWorldStart.StockWeatherStart(
                        new PreparedOverworldEnvironment.Weather(0,30,30,false,false,false),Map.of(),Set.of(DIM),false),Map.of(DIM,new Random(3053)));
                var wet=new StockWeatherCycle(new SavedWorldStart.StockWeatherStart(
                        new PreparedOverworldEnvironment.Weather(0,30,30,true,false,false),Map.of(),Set.of(DIM),false),Map.of(DIM,new Random(3053)));
                java.util.function.BooleanSupplier raining=()->(rain.get()?wet:clear).levels(DIM).orElseThrow().raining();
                level.bindStockPlayerRain(raining,level.stockRainAt(raining,climate,63));
                var run=new Run(emit,rows,level,MovementShapeCatalog.builtin(),root.resolve("players/data"),rain);
                for(int initial=1;initial<=140;initial++)for(int mode=0;mode<2;mode++)run.path(initial,mode,1,0);
                for(int initial:new int[]{3,20,139,140})for(int mode=0;mode<2;mode++)for(int cold:new int[]{0,2})run.path(initial,mode,(initial+1)/2,cold);
                check(Arrays.equals(raw,store.raw(C))&&store.loads==loads,"no terrain change or load");
                if(!emit){check(run.n==rows.size(),"native rows");System.out.println(run.n+" thaw states/physical saves, "+run.resume+" cold resumptions, "+run.moved+
                        " accepted moves, "+run.attrs+" native speed updates / "+run.removed+" removals, "+run.issued+" UNKNOWN issues/expiry");}
            }
        }finally{StockInsideReadOrderTest.cleanup(root);}
    }
}
