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

public final class StockPlayerStaticGeometryTest {
    static final String DIM="minecraft:overworld";
    static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    static final int STONE=REG.blockStates().decode(new StringTag("minecraft:stone"));
    static final String[] DIRS={"east","west","south","north"},HALVES={"bottom","top"},
            SHAPES={"straight","inner_left","inner_right","outer_left","outer_right"},SLABS={"bottom","top","double"};
    static String dir(int scene){return scene<40?DIRS[scene/10]:"east";}
    static int partial(int scene,boolean wet){
        if(scene<40)return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:stone_stairs"),
                "properties",new CompoundTag(Map.of("facing",new StringTag(dir(scene)),"half",new StringTag(HALVES[(scene/5)%2]),
                        "shape",new StringTag(SHAPES[scene%5]),"waterlogged",new StringTag(Boolean.toString(wet)))))));
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:stone_slab"),
                "properties",new CompoundTag(Map.of("type",new StringTag(SLABS[scene<43?scene-40:0]),"waterlogged",new StringTag(Boolean.toString(wet)))))));
    }
    static boolean xAxis(String dir){return dir.equals("east")||dir.equals("west");}
    static boolean forward(String dir){return dir.equals("east")||dir.equals("south");}
    static void route(LivePlayWorld world,int col,int scene,boolean wet)throws Exception{
        int shape=partial(scene,wet);boolean xAxis=xAxis(dir(scene)),forward=forward(dir(scene));
        for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            int k=xAxis?x:z;
            int state=k==(forward?9:7)?shape:(forward?k>=10:k<=6)?STONE:0;
            var p=new BlockPos(x-16*col,64,z);
            if(world.state(p).orElseThrow()!=state)check(world.replace(p,state,3).isPresent(),"actual authored static shape "+p);
        }
        world.flush();
        check(world.stablePassiveSupport(),"completed physical static shape route");
    }
    static Vec3 initial(int scene){
        boolean x=xAxis(dir(scene));double speed=forward(dir(scene))?.75:-.75;
        return new Vec3(scene==43?-.75:scene==44?.125:scene==45?0:x?speed:0,scene==44?-.4:-.08,scene==45?.9:x?0:speed);
    }
    static Vec3 feet(int scene,int col){
        return new Vec3((scene>=43?9.25:8.5)-16*col,scene==43||scene==45?64.5:scene==44?64.75:64,8.5);
    }
    static String sound(LiveBlockPublications.Packet packet,StockPlayerTravel.Step receipt)throws Exception{
        check(packet.except()==1&&packet.radius()==16&&LiveBlockPublications.packetsFor(List.of(packet),1,(d,c,l)->true,(d,p,r)->true).isEmpty(),
                "ordinary actual self-excluded stone sound");
        var s=(PlaySoundPackets.At)PlaySoundPackets.decode(packet.body());
        check(receipt.sound().equals("minecraft:block.stone.step")&&s.holder().equals(new PlaySoundPackets.Registered(
                ScalarItemStacks.builtin().stockSoundId(receipt.sound()))),"registered neutral stone STEP");
        return "block.stone.step,"+s.source().ordinal()+","+Integer.toUnsignedString(Float.floatToRawIntBits(s.volume()))+
                ","+Integer.toUnsignedString(Float.floatToRawIntBits(s.pitch()))+","+s.position().eighthX()+","+s.position().eighthY()+","+
                s.position().eighthZ()+","+s.seed();
    }
    public static void main(String[] args)throws Exception{
        boolean emit=args.length>0;List<String> nativeRows=List.of();
        if(!emit)try(var in=Objects.requireNonNull(StockPlayerStaticGeometryTest.class.getResourceAsStream("stock-player-static-geometry-source.tsv"))){
            nativeRows=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var root=Files.createTempDirectory("stock-player-static-geometry");var assets=Path.of(System.getenv("CALCITE_TEST_PLAY_ASSETS"));
        int rows=0,views=0,steps=0,issued=0,lifts=0,down=0,side=0,changes=0,land=0,controls=0;
        try{
            var store=new StockPlayerWaterTravelTest.Store(root.resolve("terrain"),gen(assets));
            var shapes=MovementShapeCatalog.builtin();
            try(var level=new TicketedStockLevel(4,1,store,store.original.gen,new StockInsideReadOrderTest.Immediate(),true,
                    StockInsideReadOrderTest.TICKS,()->0L,StockInsideReadOrderTest.BOUNDS);var hold=level.holdSpawn(new ChunkPos(0,0))){
                var cols=new ArrayList<ChunkPos>();
                for(int x=-2;x<=1;x++)for(int z=-1;z<=1;z++)cols.add(new ChunkPos(x,z));
                level.restoreTickets(cols.stream().map(c->new TicketSavedData.Restored(c,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))).toList());
                for(var c:cols)StockLocalBlockCommandOwnerTest.load(level,c);
                level.promoteWaitingBodies();level.settleBetweenTicks();level.bindStockPlayerRain(()->false,(p,r)->false);
                var world=new LivePlayWorld(level,true,e->{});
                var disk=new ItemEntityAnvil(root.resolve("entities"));
                for(var c:cols)disk.initializeIfAbsent(c,List.of(),0,()->{});
                var items=new LiveItemEntities(new LiveItemPhysics(level,shapes,-64,320),disk,
                        ()->{throw new AssertionError("no actor admission");},()->{throw new AssertionError("no UUID");});
                for(var c:cols)items.activate(c);
                var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
                int loads=store.original.loads;
                for(int scene=0;scene<46;scene++)for(int col=0;col<2;col++){
                    route(world,col,scene,false);
                    var physical=new HashMap<ChunkPos,byte[]>();for(var c:cols)physical.put(c,store.raw(c));
                    var at=feet(scene,col);var nbt=StockPlayerGroundTravelTest.saved(initial(scene),scene!=44);
                    var player=body(level,at,nbt);var vitals=new StockPlayVitals(nbt);var inv=emptyInventory();
                    var random=new StockPlayerRandom(StockPlayerRandom.construct(scene*2L+col).state());var seed=random.snapshot();
                    level.enter(1,player.snapshot());level.settleBetweenTicks();
                    var movedViews=new ArrayList<AuthoritativeMovement.Snapshot>();var output=new LiveBlockPublications();
                    var seeds=output.soundSeeds(DIM);var receipts=new ArrayList<StockPlayerTravel.Step>();
                    var source=new StockPlayerTravel.Source(player,level,items,BlockRaycast.Border.widest(),p->{
                        check(level.ownsLocalRelativeStart(1,p)&&random.snapshot().equals(seed),"actual held view and returned body cursor");
                        movedViews.add(p);
                    },step->{
                        check(player.snapshot().position().equals(step.at()),"actual temporary sound origin");receipts.add(step);
                        output.stockPlayerTravelSound(DIM,step.at(),step.entity(),step.sound(),step.volume(),step.pitch(),seeds.getAsLong());
                    },random);
                    for(int turn=1;turn<=4;turn++){
                        movedViews.clear();receipts.clear();level.clearResidentReadSlots();var before=player.snapshot();
                        var packets=vitals.environmentTick(1,before,level,inv,b->{throw new AssertionError("no player-owned fall hit");},source);
                        var after=player.snapshot();var p=after.physics();var v=p.velocity();
                        check(player.knownDryServerEmission()&&after.position().equals(at)&&vitals.health()==20&&vitals.fallDistance()==3.25
                                &&fire(vitals)==-20&&random.snapshot().equals(seed)&&packets.isEmpty(),"actual shaped dry body "+scene+"/"+col+"/"+turn);
                        check(after.firstGood().equals(before.firstGood())&&after.lastGood().equals(before.lastGood())&&
                                after.knownMovement().equals(before.knownMovement())&&after.movePackets()==before.movePackets()&&!after.awaitingTeleport(),
                                "client movement authority unchanged");
                        var temp=at;
                        if(!movedViews.isEmpty()){
                            check(movedViews.size()==2&&movedViews.getLast().equals(after),"actual temporary and snap views");
                            temp=movedViews.getFirst().position();views+=2;
                        }
                        if(temp.y()>at.y())lifts++;if(temp.y()<at.y())down++;if(p.horizontalCollision())side++;
                        if(!Objects.equals(before.physics().supportingBlock(),p.supportingBlock()))changes++;
                        if(!before.physics().onGround()&&p.onGround())land++;
                        var sounds=output.drain();check(sounds.size()==receipts.size()&&sounds.size()<=1,"ordinary actual sound count");
                        String heard=sounds.isEmpty()?"-":sound(sounds.getFirst(),receipts.getFirst());if(!sounds.isEmpty())steps++;
                        var row=scene+"\t"+col+"\t"+turn+"\t"+bits(temp.x())+"\t"+bits(temp.y())+"\t"+bits(temp.z())+"\t"+
                                bits(v.x())+"\t"+bits(v.y())+"\t"+bits(v.z())+"\t"+bits(vitals.fallDistance())+"\t"+p.onGround()+"\t"+
                                p.horizontalCollision()+"\t"+p.verticalCollision()+"\t"+p.verticalBelow()+"\t"+
                                StockPlayerGroundTravelTest.bs(p.supportingBlock())+"\t"+seed.seed()+"\t"+heard+"\t"+pattern(level)+"\t"+pending(level);
                        if(emit)System.out.println(row);else check(row.equals(nativeRows.get(rows)),"native row "+rows+"\n"+row+"\n"+nativeRows.get(rows));
                        var fields=new LinkedHashMap<>(PlayerSaveFiles.withPose(vitals.snapshot(),DIM,new SavedPlayerPosition.Position(at.x(),at.y(),at.z()),
                                new SavedPlayerPosition.Rotation(0,0)).children());
                        fields.put("Motion",vec(v.x(),v.y(),v.z()));fields.put("OnGround",new ByteTag((byte)(p.onGround()?1:0)));
                        var uid=new UUID(3051,rows);files.save(uid,new CompoundTag(fields));
                        var cold=PlayerSaveFiles.readOnly(root.resolve("players/data")).load(uid).orElseThrow().data();
                        var restored=SavedPlayerPosition.stockJoinMotion(new MovementCollisionWorld(new LiveMovementGeometry(level::block,
                                shapes,BlockRaycast.Border.widest(),-64,320)),at,new AuthoritativeMovement.Angles(0,0),cold);
                        // Native Tag.number_double canonicalizes signed zero on
                        // load; the physical just-written Motion retains it.
                        var coldV=new Vec3(v.x()==0?0:v.x(),v.y()==0?0:v.y(),v.z()==0?0:v.z());
                        check(cold.children().get("Motion").equals(vec(v.x(),v.y(),v.z()))&&restored.snapshot().physics().velocity().equals(coldV)
                                &&restored.snapshot().physics().onGround()==p.onGround()&&new StockPlayVitals(cold).fallDistance()==3.25,
                                "real physical cold source motion incl signed zero");
                        var requests=level.pendingResidentReadRows();level.settleBetweenTicks();
                        for(var request:requests){check(level.hasReadTicket(ChunkPos.unpack(request.key()),request.level()),"actual UNKNOWN receipt");issued++;}
                        level.ageTickets(true);level.ageTickets(true);
                        for(var request:requests)check(!level.hasReadTicket(ChunkPos.unpack(request.key()),request.level()),"UNKNOWN expiry");
                        player.beginServerTick();rows++;
                    }
                    level.leave(1);level.settleBetweenTicks();
                    for(var c:cols)check(Arrays.equals(physical.get(c),store.raw(c)),"physical terrain unchanged by body");
                }
                for(int guard=0;guard<3;guard++){
                    route(world,0,40,guard==0);
                    if(guard==1){
                        int honey=REG.blockStates().decode(new StringTag("minecraft:honey_block"));
                        check(world.replace(new BlockPos(8,63,8),honey,3).isPresent(),"actual nonneutral support");world.flush();
                    }
                    var at=guard==2?new Vec3(9.5,64.25,8.5):new Vec3(8.5,64,8.5);
                    var player=body(level,at,StockPlayerGroundTravelTest.saved(initial(40),true));
                    var random=new StockPlayerRandom(StockPlayerRandom.construct(465+guard).state());
                    var before=player.snapshot();var seed=random.snapshot();
                    level.enter(1,before);level.settleBetweenTicks();level.clearResidentReadSlots();
                    var source=new StockPlayerTravel.Source(player,level,items,BlockRaycast.Border.widest(),
                            ignored->{throw new AssertionError("unproved static body view");},ignored->{throw new AssertionError("unproved static sound");},random);
                    check(source.begin(1,before,level)==null&&player.snapshot().equals(before)&&random.snapshot().equals(seed)&&level.pendingResidentReadRows().isEmpty(),
                            "actual unsupported shape/contact refused "+guard);
                    controls++;level.leave(1);level.settleBetweenTicks();
                    if(guard==1){check(world.replace(new BlockPos(8,63,8),STONE,3).isPresent(),"restore actual support");world.flush();}
                }
                check(store.original.loads==loads,"no extra terrain authority");
            }
        }finally{StockInsideReadOrderTest.cleanup(root);}
        check(rows==368&&views>0&&steps>0&&lifts>0&&down>0&&side>0&&changes>0&&land>0&&controls==3,
                "actual geometry coverage "+lifts+"/"+down+"/"+side+"/"+changes+"/"+land);
        if(!emit){
            check(nativeRows.size()==rows,"all native rows");
            System.out.println(rows+" native static shape body/cold states, "+lifts+" step-up turns, "+down+" descents, "+side+" lateral collisions, "+
                    changes+" support changes, "+land+" actual landings, "+steps+" STEP sounds, "+views+" views, "+issued+" UNKNOWN receipts, "+controls+" terrain refusals");
        }
    }
}
