package calcite.runtime;
import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static calcite.runtime.StockInsideReadOrderTest.check;

/** Ordinary powder-snow contacts above/alongside air feet. Physical block
 * edits, accepted legs, original packet/source rows and cold body+peer receipts. */
public final class StockQuietPlayerPowderTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final HexFormat HEX=HexFormat.of();
    private static final int POWDER=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:powder_snow"));
    private static final double[][] MODES={{8.5,8.5,75,8.5,0},{.125,.125,75.875,4.5,3},{.125,.125,75.95,4.5,3},
            {-2.5,2.5,75,12.5,0},{2.5,-2.5,75,12.5,0},{15.9,15.9,75,8.5,0}};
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
    private static String slots(TicketedStockLevel l){return String.join(",",l.residentReadStatusSlots().stream().map(r->r.key()+":"+r.status()).toList());}
    private static String pending(TicketedStockLevel l){return String.join(",",l.pendingResidentReadRows().stream().map(r->r.key()+"@"+r.level()).toList());}
    private static int fire(StockPlayVitals p){return ((ShortTag)p.snapshot().children().get("Fire")).value();}
    private static String bits(double d){return Long.toUnsignedString(Double.doubleToRawLongBits(d));}
    private static CompoundTag body(int frozen,int fire,double fall,boolean immune){
        var fields=new LinkedHashMap<String,Tag>();fields.put("Fire",new ShortTag((short)fire));
        fields.put("TicksFrozen",new IntTag(frozen));fields.put("fall_distance",new DoubleTag(fall));
        if(immune)fields.put("equipment",new CompoundTag(Map.of("feet",new CompoundTag(Map.of(
                "id",new StringTag("minecraft:leather_boots"),"count",new IntTag(1))))));
        return new CompoundTag(fields);
    }
    private static final class Motion {
        final AuthoritativeMovement owner;final PlayMotionBinding packets;
        Motion(StockPlayVitals v,StockPlayInventoryOwner inv,TicketedStockLevel level,MovementShapeCatalog shapes,Vec3 start)throws Exception{
            var geometry=new LiveMovementGeometry(level::block,shapes,BlockRaycast.Border.widest(),-64,320);
            var collision=new MovementCollisionWorld(geometry){
                public void playerMoved(AuthoritativeMovement.Snapshot m,Vec3 from,boolean ground,boolean accepted,boolean up){
                    if(accepted)v.environmentMove(1,m,from,level,null,inv);
                }
            };
            owner=new AuthoritativeMovement(collision,start,new AuthoritativeMovement.Angles(0,0));
            packets=new PlayMotionBinding(owner,()->AuthoritativeMovement.Rules.DEFAULT,()->true);
            packets.receive(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
        }
        void turn(double a,double b)throws Exception{
            packets.beginOwnerTick();
            if(a!=b){
                Vec3 start=owner.snapshot().position(),end=new Vec3(start.x()==a?b:a,start.y(),start.z());
                var result=packets.receive(PlayMovementPackets.write(new PlayMovementPackets.Position(end.x(),end.y(),end.z(),0)));
                check(result.result().outcome()==AuthoritativeMovement.Outcome.ACCEPTED&&owner.snapshot().position().equals(end),"actual powder-side packet "+result.result().outcome());
            }
        }
        void end()throws Exception{packets.receive(PlayMovementPackets.write(new PlayMovementPackets.TickEnd()));packets.endOwnerTick(true);}
    }
    private static final class Peer{
        final int entity;final PlayPlayerListPacket.Entry tab;
        PreparedWorldPlay.PeerState state;List<byte[]> sent=List.of();
        Peer(int e){entity=e;tab=new PlayPlayerListPacket.Entry(new UUID(3053,e),"player"+e,List.of(),Optional.empty(),
                PlayJoinPackets.GameMode.SURVIVAL,true,0,Optional.empty(),0,true);}
    }
    private static final PreparedPeerTracking.PeerView<Peer> VIEW=new PreparedPeerTracking.PeerView<>(){
        public OptionalInt listed(Peer p){return OptionalInt.of(p.entity);}
        public Optional<PreparedWorldPlay.PeerState> state(Peer p){return Optional.of(p.state);}
        public boolean inLevel(Peer p){return true;}
        public boolean sees(Peer viewer,PreparedWorldPlay.PeerState target){return viewer.entity==2&&target.entity()==1;}
        public boolean send(Peer p,List<byte[]> packets){p.sent=packets;return true;}
    };
    private static final class Pair{
        final Peer subject=new Peer(1),viewer=new Peer(2);final PreparedPeerTracking tracking=new PreparedPeerTracking();
        Pair(StockPlayVitals v,StockPlayInventoryOwner inv,Motion motion)throws Exception{
            update(v,inv,motion);viewer.state=new PreparedWorldPlay.PeerState(2,DIM,viewer.tab,motion.owner.snapshot());
            tracking.update(List.of(subject,viewer),VIEW);tracking.update(List.of(subject,viewer),VIEW);
            check(tracking.paired(2,1),"already authorized peer");
        }
        void update(StockPlayVitals v,StockPlayInventoryOwner inv,Motion motion){
            subject.state=new PreparedWorldPlay.PeerState(1,DIM,subject.tab,motion.owner.snapshot(),inv.equipment(),
                    v.presentation(motion.owner.snapshot()),0,20,5,0,20);
        }
        void exact(StockPlayVitals v,StockPlayInventoryOwner inv,Motion motion,List<byte[]> source)throws Exception{
            update(v,inv,motion);viewer.sent=List.of();tracking.update(List.of(subject,viewer),VIEW);
            var received=new ArrayList<byte[]>();
            for(var body:viewer.sent){
                var name=PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(body).varInt());
                if((name.equals("set_entity_data")&&PlayEntityMetadata.read(body).entity()==1)
                        ||(name.equals("update_attributes")&&PlayAttributePackets.read(body).entity()==1))received.add(body);
            }
            check(received.size()==source.size(),"peer packet count "+received.size()+" "+source.size());
            for(int i=0;i<source.size();i++)check(Arrays.equals(received.get(i),source.get(i)),"actual authorized peer dirty packet "+i);
        }
    }
    private static final class Run{
        int n,issued,cold,resume,moved,attrs,removed,capRepeated,peerPackets;
        final List<String> expected;final boolean emit;final PlayerSaveFiles files;final Path players;
        final TicketedStockLevel level;final MovementShapeCatalog shapes;
        Run(boolean emit,List<String> expected,TicketedStockLevel level,MovementShapeCatalog shapes,Path players)throws Exception{
            this.emit=emit;this.expected=expected;this.level=level;this.shapes=shapes;this.players=players;
            files=new PlayerSaveFiles(players,Clock.systemUTC());
        }
        void path(int initial,int mode,boolean immune,int turns,int coldAt)throws Exception{
            var m=MODES[mode];var saved=body(initial,-5,m[4],immune);
            var v=new StockPlayVitals(saved);
            var inv=new StockPlayInventoryOwner(saved,0,()->true);inv.ingress().attach();
            var motion=new Motion(v,inv,level,shapes,new Vec3(m[0],m[2],m[3]));
            var pair=new Pair(v,inv,motion);var id=new UUID(3053,n);
            boolean hadModifier=false;
            for(int turn=1;turn<=turns;turn++){
                if(turn==coldAt){
                    Vec3 at=motion.owner.snapshot().position();saved=PlayerSaveFiles.readOnly(players).load(id).orElseThrow().data();
                    v=new StockPlayVitals(saved);motion=new Motion(v,inv,level,shapes,at);pair=new Pair(v,inv,motion);hadModifier=false;resume++;
                }
                int before=v.status().frozen();motion.turn(m[0],m[1]);if(m[0]!=m[1])moved++;
                level.clearResidentReadSlots();
                List<byte[]> packets=v.environmentTick(1,motion.owner.snapshot(),level,inv,p->{throw new AssertionError("unexpected tracked packet");});
                int frozen=v.status().frozen();
                check(v.health()==20&&fire(v)==-20&&v.fallDistance()==m[4],"quiet powder-side body, no feet hold");
                String metadata="-",attribute="-";int idx=0;double speed=(double).1F;
                if(frozen!=before){
                    var bytes=packets.get(idx++);metadata=HEX.formatHex(bytes);
                    check(PlayEntityMetadata.read(bytes).fields().equals(List.of(new PlayEntityMetadata.Field(7,new PlayEntityMetadata.IntegerField(1,frozen)))),"freeze field");
                }
                if(frozen>0||hadModifier){
                    var bytes=packets.get(idx++);attribute=HEX.formatHex(bytes);
                    var attr=PlayAttributePackets.read(bytes).attributes().getFirst();check(attr.networkId()==26&&attr.base()==(double).1F,"stock movement base");
                    if(frozen>0){
                        check(attr.modifiers().size()==1&&attr.modifiers().getFirst().id().equals("minecraft:powder_snow"),"temporary powder modifier");
                        speed+=attr.modifiers().getFirst().amount();attrs++;
                        if(frozen==140&&before==140&&hadModifier)capRepeated++;
                    }else{check(attr.modifiers().isEmpty(),"powder modifier removal");removed++;}
                }
                check(idx==packets.size(),"no extra self packet");
                hadModifier=frozen>0;pair.exact(v,inv,motion,packets);peerPackets+=packets.size();
                var pos=motion.owner.snapshot().position();
                var save=PlayerSaveFiles.withPose(StockPlayVitals.merge(saved,v.snapshot()),DIM,
                        new SavedPlayerPosition.Position(pos.x(),pos.y(),pos.z()),new SavedPlayerPosition.Rotation(0,0));
                files.save(id,save);var persisted=PlayerSaveFiles.readOnly(players).load(id).orElseThrow().data();var restored=new StockPlayVitals(persisted);
                check(restored.status().frozen()==frozen&&fire(restored)==-20&&!persisted.children().containsKey("attributes")
                        &&persisted.children().get("Pos").equals(save.children().get("Pos")),"actual cold player, transient modifier absent");cold++;
                String row=initial+"\t"+mode+"\t"+immune+"\t"+coldAt+"\t"+turn+"\t"+frozen+"\t"+fire(v)+"\t"+bits(v.fallDistance())+"\t"+bits(speed)+"\t"+metadata+"\t"+attribute+"\t"+slots(level)+"\t"+pending(level);
                if(emit)System.out.println(row);else check(row.equals(expected.get(n)),"native "+n+"\n"+row+"\n"+expected.get(n));
                var reads=level.pendingResidentReadRows();level.settleBetweenTicks();
                for(var r:reads){check(level.hasReadTicket(ChunkPos.unpack(r.key()),r.level()),"real UNKNOWN");issued++;}
                level.ageTickets(true);level.ageTickets(true);
                for(var r:reads)check(!level.hasReadTicket(ChunkPos.unpack(r.key()),r.level()),"actual expiry");
                motion.end();n++;
            }
        }
    }
    public static void main(String[] args)throws Exception{
        List<String> rows=List.of();boolean emit=args.length!=0;
        if(!emit)try(var in=Objects.requireNonNull(StockQuietPlayerPowderTest.class.getResourceAsStream("stock-quiet-player-powder-source.tsv"))){
            rows=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        Path assets=Path.of(System.getenv("CALCITE_TEST_PLAY_ASSETS"));var climate=StockSpawnSettings.load(assets.resolve("server-26.4.1.jar"));
        var root=Files.createTempDirectory("stock-powder-side");
        try{
            var store=new Store(root.resolve("terrain"),generator(assets));
            try(var level=new TicketedStockLevel(4,1,store,store.gen,new StockInsideReadOrderTest.Immediate(),true,
                    StockInsideReadOrderTest.TICKS,()->0L,StockInsideReadOrderTest.BOUNDS);var hold=level.holdSpawn(C)){
                var cols=List.of(new ChunkPos(-1,0),C,new ChunkPos(1,0));
                level.restoreTickets(cols.stream().map(at->new TicketSavedData.Restored(at,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))).toList());
                for(var at:cols)StockLocalBlockCommandOwnerTest.load(level,at);
                level.promoteWaitingBodies();level.settleBetweenTicks();int loads=store.loads;
                var clear=new StockWeatherCycle(new SavedWorldStart.StockWeatherStart(
                        new PreparedOverworldEnvironment.Weather(0,30,30,false,false,false),Map.of(),Set.of(DIM),false),Map.of(DIM,new Random(3053)));
                java.util.function.BooleanSupplier rain=()->clear.levels(DIM).orElseThrow().raining();
                level.bindStockPlayerRain(rain,level.stockRainAt(rain,climate,63));
                var rules=new StockGameRules(new CompoundTag(Map.of()),false);rules.set("freeze_damage",0);
                level.bindStockPlayerFreezeDamage(()->rules.flag("freeze_damage"));
                var play=new LivePlayWorld(level,true,e->{});
                for(var p:List.of(new BlockPos(-1,75,4),new BlockPos(8,76,8),new BlockPos(15,76,8),new BlockPos(16,76,8),
                        new BlockPos(-1,76,12),new BlockPos(0,76,12),new BlockPos(1,76,12))){
                    check(play.replace(p,POWDER,3).isPresent(),"physical snow");play.flush();check(level.block(p).orElse(-1)==POWDER,"held powder");
                }
                var raw=new HashMap<ChunkPos,byte[]>();for(var at:cols)raw.put(at,store.raw(at));var shapes=MovementShapeCatalog.builtin();
                var run=new Run(emit,rows,level,shapes,root.resolve("players/data"));
                for(int initial:new int[]{0,1,20,137,138,139,140})for(int mode=0;mode<6;mode++)for(boolean immune:new boolean[]{false,true})run.path(initial,mode,immune,1,0);
                for(int cold:new int[]{0,72})run.path(0,0,false,145,cold);
                for(int cold:new int[]{0,12})run.path(120,3,false,24,cold);
                for(var at:cols)check(Arrays.equals(raw.get(at),store.raw(at)),"physical snow remains unchanged");
                check(store.loads==loads,"no unadmitted terrain loads");
                rules.set("freeze_damage",1);
                var inv=new StockPlayInventoryOwner(null,0,()->true);inv.ingress().attach();
                var v=new StockPlayVitals(body(139,-5,0,false));var motion=new Motion(v,inv,level,shapes,new Vec3(8.5,75,8.5));
                level.clearResidentReadSlots();v.environmentTick(1,motion.owner.snapshot(),level,inv,ignored->{});
                check(v.status().frozen()==139&&slots(level).isEmpty(),"damage-enabled cap outside this owner");
                var feet=new StockPlayVitals(body(0,-5,0,false));var inSnow=new Motion(feet,inv,level,shapes,new Vec3(8.5,76,8.5));
                feet.environmentTick(1,inSnow.owner.snapshot(),level,inv,ignored->{});
                check(feet.status().frozen()==0&&slots(level).isEmpty(),"feet hold and RNG stay outside");
                if(!emit){check(run.n==rows.size()&&run.capRepeated>0&&run.resume==2,"native rows");
                    System.out.println(run.n+" positive/immune/missed powder phases, "+run.cold+" physical cold saves, "+run.resume+
                            " resumed, "+run.moved+" accepted moves, "+run.peerPackets+" exact paired dirty packets, "+
                            run.capRepeated+" repeated native cap attribute packets, "+run.issued+" actual UNKNOWN issues/expiry");}
            }
        }finally{StockInsideReadOrderTest.cleanup(root);}
    }
}
