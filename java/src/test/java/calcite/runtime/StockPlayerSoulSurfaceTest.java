package calcite.runtime;
import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.*;
import static calcite.runtime.StockInsideReadOrderTest.check;
import static calcite.runtime.StockPlayerAirTravelTest.*;

/** Real already-held material body; independent native uniform-floor
 * projection checks the actual table shape, speed/drag, STEP type and
 * bit patterns (not a full native Living/Network execution). */
public final class StockPlayerSoulSurfaceTest {
    static final String DIM="minecraft:overworld";
    static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    static int state(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    static final int SAND=state("soul_sand"),SOIL=state("soul_soil");
    static final double[][] VELOCITIES={{.95,-.125,.95},{-.95,-.125,-.85},{.002,-.125,-.002},{.55,-.125,-.6},{.35,-.5,0}};
    static void route(LivePlayWorld world,int col,int material)throws Exception{
        for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            var p=new BlockPos(x-16*col,64,z);int s=material==0?SAND:SOIL;
            if(world.state(p).orElseThrow()!=s)check(world.replace(p,s,3).isPresent(),"actual soul surface");
        }
        world.flush();check(world.stablePassiveSupport(),"physical local route");
    }
    static String sound(LiveBlockPublications.Packet packet,StockPlayerTravel.Step receipt)throws Exception{
        check(packet.except()==1&&packet.radius()==16
                &&LiveBlockPublications.packetsFor(List.of(packet),1,(d,c,l)->true,(d,p,r)->true).isEmpty(),"actual normal self-excluded STEP");
        var s=(PlaySoundPackets.At)PlaySoundPackets.decode(packet.body());
        check(s.holder().equals(new PlaySoundPackets.Registered(ScalarItemStacks.builtin().stockSoundId(receipt.sound())))
                &&s.source().ordinal()==7&&s.position().eighthX()==(int)(receipt.at().x()*8)
                &&s.position().eighthY()==(int)(receipt.at().y()*8)&&s.position().eighthZ()==(int)(receipt.at().z()*8),"raw registered STEP");
        return receipt.sound().substring(10)+","+Integer.toUnsignedString(Float.floatToRawIntBits(s.volume()))+
                ","+Integer.toUnsignedString(Float.floatToRawIntBits(s.pitch()));
    }
    public static void main(String[] args)throws Exception{
        boolean emit=args.length>0;List<String> nativeRows=List.of();
        if(!emit)try(var in=Objects.requireNonNull(StockPlayerSoulSurfaceTest.class.getResourceAsStream("stock-player-soul-surface-source.tsv"))){
            nativeRows=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var root=Files.createTempDirectory("stock-player-soul-surface");
        var assets=Path.of(System.getenv("CALCITE_TEST_PLAY_ASSETS"));
        int rows=0,views=0,steps=0,issued=0,land=0,sandSteps=0,soilSteps=0,refused=0,mixed=0;
        try{
            var store=new StockPlayerWaterTravelTest.Store(root.resolve("terrain"),gen(assets));
            var shapes=MovementShapeCatalog.builtin();
            check(SAND==9081&&SOIL==9082&&REG.blockType(SAND)==339&&REG.blockType(SOIL)==340,"same native stock IDs");
            check(shapes.byState(SAND).boxes().equals(List.of(new Aabb(0,0,0,1,.875,1)))
                    &&shapes.byState(SOIL).boxes().equals(List.of(new Aabb(0,0,0,1,1,1))),"actual pinned shapes");
            try(var level=new TicketedStockLevel(4,1,store,store.original.gen,new StockInsideReadOrderTest.Immediate(),true,
                    StockInsideReadOrderTest.TICKS,()->0L,StockInsideReadOrderTest.BOUNDS);var hold=level.holdSpawn(new ChunkPos(0,0))){
                var cols=new ArrayList<ChunkPos>();
                for(int x=-2;x<=1;x++)for(int z=-1;z<=1;z++)cols.add(new ChunkPos(x,z));
                level.restoreTickets(cols.stream().map(c->new TicketSavedData.Restored(c,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))).toList());
                for(var c:cols)StockLocalBlockCommandOwnerTest.load(level,c);
                level.promoteWaitingBodies();level.settleBetweenTicks();level.bindStockPlayerRain(()->false,(p,r)->false);
                var world=new LivePlayWorld(level,true,e->{});
                var disk=new ItemEntityAnvil(root.resolve("entities"));for(var c:cols)disk.initializeIfAbsent(c,List.of(),0,()->{});
                var items=new LiveItemEntities(new LiveItemPhysics(level,shapes,-64,320),disk,
                        ()->{throw new AssertionError("no actor admission");},()->{throw new AssertionError("no actor UUID");});
                for(var c:cols)items.activate(c);
                var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
                int loads=store.original.loads;
                for(int material=0;material<2;material++){
                    for(int col=0;col<2;col++)route(world,col,material);
                    var image=new HashMap<ChunkPos,byte[]>();for(var c:cols)image.put(c,store.raw(c));
                    for(int scene=0;scene<5;scene++)for(int col=0;col<2;col++){
                        double surface=material==0?64.875:65;
                        var at=new Vec3(8.5-16*col,surface+(scene==4?.25:0),8.5);var v0=VELOCITIES[scene];
                        var nbt=StockPlayerGroundTravelTest.saved(new Vec3(v0[0],v0[1],v0[2]),scene!=4);
                        var player=body(level,at,nbt);var vitals=new StockPlayVitals(nbt);var inv=emptyInventory();
                        var random=new StockPlayerRandom(StockPlayerRandom.construct(400L+rows).state());var seed=random.snapshot();
                        level.enter(1,player.snapshot());level.settleBetweenTicks();
                        var moved=new ArrayList<AuthoritativeMovement.Snapshot>();var output=new LiveBlockPublications();
                        var seeds=output.soundSeeds(DIM);var receipts=new ArrayList<StockPlayerTravel.Step>();
                        var source=new StockPlayerTravel.Source(player,level,items,BlockRaycast.Border.widest(),p->{
                            check(level.ownsLocalRelativeStart(1,p)&&random.snapshot().equals(seed),"actual held view/body cursor");
                            moved.add(p);
                        },step->{
                            check(player.snapshot().position().equals(step.at()),"actual temporary sound origin");receipts.add(step);
                            output.stockPlayerTravelSound(DIM,step.at(),step.entity(),step.sound(),step.volume(),step.pitch(),seeds.getAsLong());
                        },random);
                        for(int turn=1;turn<=(scene==4?1:4);turn++){
                            moved.clear();receipts.clear();level.clearResidentReadSlots();var before=player.snapshot();
                            var packets=vitals.environmentTick(1,before,level,inv,b->{throw new AssertionError("no damage event");},source);
                            var after=player.snapshot();var p=after.physics();var v=p.velocity();
                            check(player.knownDryServerEmission()&&after.position().equals(at)&&vitals.health()==20&&vitals.fallDistance()==3.25
                                    &&fire(vitals)==-20&&random.snapshot().equals(seed)&&packets.isEmpty(),"actual surface body "+material+"/"+scene+"/"+turn);
                            check(after.firstGood().equals(before.firstGood())&&after.lastGood().equals(before.lastGood())&&
                                    after.knownMovement().equals(before.knownMovement())&&after.movePackets()==before.movePackets()
                                    &&!after.awaitingTeleport(),"client movement authority untouched");
                            var temp=at;
                            if(!moved.isEmpty()){
                                check(moved.size()==2&&moved.getLast().equals(after),"temporary and snap views");
                                temp=moved.getFirst().position();views+=2;
                            }
                            check(temp.y()==surface&&p.onGround()&&!p.horizontalCollision()&&p.verticalBelow()&&p.supportingBlock()!=null
                                    &&p.supportingBlock().y()==64&&world.state(p.supportingBlock()).orElseThrow()==(material==0?SAND:SOIL),
                                    "actual held surface support and landing");
                            if(!before.physics().onGround()&&p.onGround())land++;
                            var sounds=output.drain();check(sounds.size()==receipts.size()&&sounds.size()<=1,"actual material STEP count");
                            String heard=sounds.isEmpty()?"-":sound(sounds.getFirst(),receipts.getFirst());if(!sounds.isEmpty()){
                                steps++;if(material==0)sandSteps++;else soilSteps++;
                            }
                            var row=material+"\t"+scene+"\t"+col+"\t"+turn+"\t"+bits(temp.x())+"\t"+bits(temp.y())+"\t"+bits(temp.z())+"\t"+
                                    bits(v.x())+"\t"+bits(v.y())+"\t"+bits(v.z())+"\t"+heard;
                            if(emit)System.out.println(row);else check(row.equals(nativeRows.get(rows)),"native projection row "+rows+"\n"+row+"\n"+nativeRows.get(rows));
                            var fields=new LinkedHashMap<>(PlayerSaveFiles.withPose(vitals.snapshot(),DIM,new SavedPlayerPosition.Position(at.x(),at.y(),at.z()),
                                    new SavedPlayerPosition.Rotation(0,0)).children());
                            fields.put("Motion",vec(v.x(),v.y(),v.z()));fields.put("OnGround",new ByteTag((byte)1));
                            var uid=new UUID(3051,rows);files.save(uid,new CompoundTag(fields));
                            var cold=PlayerSaveFiles.readOnly(root.resolve("players/data")).load(uid).orElseThrow().data();
                            var restored=SavedPlayerPosition.stockJoinMotion(new MovementCollisionWorld(new LiveMovementGeometry(level::block,
                                    shapes,BlockRaycast.Border.widest(),-64,320)),at,new AuthoritativeMovement.Angles(0,0),cold);
                            var coldV=new Vec3(v.x()==0?0:v.x(),v.y()==0?0:v.y(),v.z()==0?0:v.z());
                            check(cold.children().get("Motion").equals(vec(v.x(),v.y(),v.z()))&&restored.snapshot().physics().velocity().equals(coldV)
                                    &&restored.snapshot().physics().onGround()&&new StockPlayVitals(cold).fallDistance()==3.25,"physical cold source");
                            var requests=level.pendingResidentReadRows();level.settleBetweenTicks();
                            for(var r:requests){check(level.hasReadTicket(ChunkPos.unpack(r.key()),r.level()),"actual UNKNOWN receipt");issued++;}
                            level.ageTickets(true);level.ageTickets(true);
                            for(var r:requests)check(!level.hasReadTicket(ChunkPos.unpack(r.key()),r.level()),"UNKNOWN expiry");
                            player.beginServerTick();rows++;
                        }
                        level.leave(1);level.settleBetweenTicks();
                    }
                    for(var c:cols)check(Arrays.equals(image.get(c),store.raw(c)),"physical terrain unchanged");
                }
                // Independent physical controls (not native projection rows):
                // air center above soul sand falls back to the below query;
                // actual mixed raised top and edge support may pick different
                // material from the entering floor or carried center.
                for(int scene=0;scene<3;scene++){
                    route(world,0,scene==2?1:0);
                    if(scene>0){
                        int east=scene==1?SOIL:SAND;
                        for(int z=0;z<16;z++)for(int x=9;x<16;x++){
                            var cell=new BlockPos(x,64,z);
                            if(world.state(cell).orElseThrow()!=east)check(world.replace(cell,east,3).isPresent(),"actual mixed surface");
                        }
                        world.flush();
                    }
                    var at=new Vec3(8.5,scene==0?65.25:scene==1?64.875:65,8.5);
                    double xSpeed=scene==0?.4:scene==1?.8:.7;
                    var nbt=StockPlayerGroundTravelTest.saved(new Vec3(xSpeed,-.125,0),scene!=0);
                    var player=body(level,at,nbt);var vitals=new StockPlayVitals(nbt);var inv=emptyInventory();
                    var random=new StockPlayerRandom(StockPlayerRandom.construct(1120+scene).state());var seed=random.snapshot();
                    level.enter(1,player.snapshot());level.settleBetweenTicks();
                    var moved=new ArrayList<AuthoritativeMovement.Snapshot>();
                    var source=new StockPlayerTravel.Source(player,level,items,BlockRaycast.Border.widest(),moved::add,
                            step->{throw new AssertionError("single short turn not due STEP");},random);
                    var before=player.snapshot();vitals.environmentTick(1,before,level,inv,b->{throw new AssertionError("no damage");},source);
                    var after=player.snapshot();var phys=after.physics();
                    var end=moved.isEmpty()?at:moved.getFirst().position();
                    check(player.knownDryServerEmission()&&after.position().equals(at)&&moved.size()==2
                            &&random.snapshot().equals(seed)&&vitals.fallDistance()==3.25,"actual mixed/fallback body");
                    double expectedX=(xSpeed*(scene==0?(double).4F:1.0))*(double)((scene==0?1F:.6F)*.91F);
                    check(phys.velocity().x()==expectedX&&end.x()==at.x()+xSpeed&&end.y()==(scene==0?65.125:65.0),
                            "actual carried mixed geometry/speed scene "+scene+" "+end+" "+phys);
                    if(scene==0)check(!phys.onGround()&&phys.supportingBlock()==null,"actual airborne below-speed branch");
                    if(scene==1)check(phys.onGround()&&phys.supportingBlock()!=null&&world.state(phys.supportingBlock()).orElseThrow()==SOIL,
                            "actual raised material step-up");
                    if(scene==2)check(phys.onGround()&&phys.supportingBlock()!=null&&phys.supportingBlock().x()==8
                            &&world.state(phys.supportingBlock()).orElseThrow()==SOIL,"native support x different from center");
                    level.leave(1);level.settleBetweenTicks();mixed++;
                }
                // Incompatible material/contact and old sprint source remain refused;
                // no new acceptance or effect installation.
                for(int guard=0;guard<2;guard++){
                    route(world,0,0);var at=new Vec3(8.5,64.875,8.5);
                    if(guard==0){
                        check(world.replace(new BlockPos(8,65,8),state("cobweb"),3).isPresent(),"actual unsupported web");world.flush();
                    }
                    var player=body(level,at,StockPlayerGroundTravelTest.saved(new Vec3(.4,-.125,0),true));
                    var random=new StockPlayerRandom(StockPlayerRandom.construct(980+guard).state());
                    if(guard==1)player.retireDryServerEmission();
                    level.enter(1,player.snapshot());level.settleBetweenTicks();level.clearResidentReadSlots();
                    var before=player.snapshot();var seed=random.snapshot();
                    var source=new StockPlayerTravel.Source(player,level,items,BlockRaycast.Border.widest(),
                            p->{throw new AssertionError("unproved view");},p->{throw new AssertionError("unproved sound");},random);
                    check(source.begin(1,before,level)==null&&player.snapshot().equals(before)&&random.snapshot().equals(seed)
                            &&level.pendingResidentReadRows().isEmpty(),"source refusal "+guard);refused++;
                    level.leave(1);level.settleBetweenTicks();
                    if(guard==0){check(world.replace(new BlockPos(8,65,8),0,3).isPresent(),"restore air");world.flush();}
                }
                check(store.original.loads==loads,"no extra terrain authority");
            }
        }finally{StockInsideReadOrderTest.cleanup(root);}
        check(rows==68&&views>0&&steps>0&&sandSteps>0&&soilSteps>0&&land==4&&refused==2&&mixed==3,
                "actual soul body coverage "+rows+"/"+sandSteps+"/"+soilSteps+"/"+land);
        if(!emit){
            check(nativeRows.size()==rows,"all native projection rows");
            System.out.println(rows+" native source projection rows, "+sandSteps+" sand and "+soilSteps+" soil STEP, "+land+
                    " actual landings, "+views+" views, "+issued+" UNKNOWN receipts, "+rows+" cold saves, "+mixed+" separate physical mixed/fallback cuts, "+refused+" refusals");
        }
    }
}
