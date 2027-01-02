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

public final class StockPlayerLavaTravelTest {
    private static final String DIM="minecraft:overworld";
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final LivePlayerEnvironment.Rules SPARED=new LivePlayerEnvironment.Rules(true,false,true);
    private static int lava(int level){
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:lava"),
                "properties",new CompoundTag(Map.of("level",new StringTag(Integer.toString(level)))))));
    }
    private static void route(LivePlayWorld world,int scene,int col,boolean wet)throws Exception{
        boolean deep=scene%4>=2,flow=scene%3!=0;
        for(int z=5;z<=11;z++)for(int y=75;y<=77;y++)for(int x=5;x<=11;x++){
            int state=wet&&(deep||y==75)?lava(flow&&x>=8?1:0):0;
            var pos=new BlockPos(x-16*col,y,z);
            if(world.state(pos).orElseThrow()!=state)check(world.replace(pos,state,3).isPresent(),"actual held lava terrain");
        }
        world.flush();check(world.stablePassiveSupport(),"settled actual local lava");
    }
    private static Vec3 feet(int scene,int col){return new Vec3(7.85-16*col,scene%4>=2?75.125:75.6,8.5);}
    private static CompoundTag saved(int scene){
        double vy=scene/4==0?-.002:scene/4==1?-.2:.2;
        double vx=scene/4==0?0:scene%2==0?.2:-.2;
        return new CompoundTag(Map.of("Fire",new ShortTag((short)-5),"fall_distance",new DoubleTag(3.25),
                "Motion",vec(vx,vy,scene/4==0?0:.1)));
    }
    private static LiveFluidCurrents fluids(LivePlayWorld world,MovementShapeCatalog shapes,boolean fast){
        var f=new LiveFluidWorld(world,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
            public void event(BlockPos p,int id,int v){throw new AssertionError();}
            public void sound(BlockPos p,String key){throw new AssertionError();}
            public void blockChanged(BlockPos p){throw new AssertionError();}
        },new Random(0),1,2,fast,true,true);
        return new LiveFluidCurrents(world,f);
    }
    private static int flags(StockPlayVitals v,AuthoritativeMovement.Snapshot motion){
        for(var field:v.presentation(motion).metadata())if(field.slot()==0)return ((PlayEntityMetadata.Tiny)field.value()).value();
        throw new AssertionError("missing actual shared flags");
    }
    public static void main(String[] args)throws Exception{
        boolean emit=args.length>0;List<String> nativeRows=List.of();
        if(!emit)try(var in=Objects.requireNonNull(StockPlayerLavaTravelTest.class.getResourceAsStream("stock-player-lava-source.tsv"))){
            nativeRows=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var root=Files.createTempDirectory("stock-player-lava");var assets=Path.of(System.getenv("CALCITE_TEST_PLAY_ASSETS"));
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var catalogue=StockAdvancementCatalog.load(assets.resolve("server-26.4.1.jar"),registry);
        check(StockPlayerLavaTravel.verifiedFireTag(registry)&&catalogue.quietStockLavaEntry()
                &&catalogue.triggeredBy("minecraft:enter_block").size()==12&&!new StockAdvancementCatalog(Map.of(),Map.of()).quietStockLavaEntry(),"actual pristine rule and entry evidence");
        int rows=0,views=0,shallow=0,deep=0,fastRows=0,pushedRows=0,minimumPush=0,visual=0,controls=0,issued=0;
        try{
            var store=new StockPlayerDepthStriderTest.Store(root.resolve("terrain"),gen(assets));
            try(var level=new TicketedStockLevel(4,1,store,store.original.gen,new StockInsideReadOrderTest.Immediate(),true,
                    StockInsideReadOrderTest.TICKS,()->0L,StockInsideReadOrderTest.BOUNDS);var hold=level.holdSpawn(new ChunkPos(0,0))){
                var cols=new ArrayList<ChunkPos>();
                for(int x=-2;x<=1;x++)for(int z=-1;z<=1;z++)cols.add(new ChunkPos(x,z));
                level.restoreTickets(cols.stream().map(c->new TicketSavedData.Restored(c,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))).toList());
                for(var c:cols)StockLocalBlockCommandOwnerTest.load(level,c);
                level.promoteWaitingBodies();level.settleBetweenTicks();level.bindStockPlayerRain(()->false,(p,r)->false);
                var shapes=MovementShapeCatalog.builtin();var world=new LivePlayWorld(level,true,e->{});
                var slow=fluids(world,shapes,false);var fast=fluids(world,shapes,true);
                var disk=new ItemEntityAnvil(root.resolve("entities"));for(var c:cols)disk.initializeIfAbsent(c,List.of(),0,()->{});
                var items=new LiveItemEntities(new LiveItemPhysics(level,shapes,-64,320),disk,
                        ()->{throw new AssertionError("no actor admission");},()->{throw new AssertionError("no actor UUID");});
                for(var c:cols)items.activate(c);
                var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());int loads=store.original.loads;
                for(int scene=0;scene<12;scene++)for(int col=0;col<2;col++){
                    boolean first=scene%3==0,quick=scene%2!=0;var cells=quick?fast:slow;
                    route(world,scene,col,first);
                    var at=feet(scene,col);var nbt=saved(scene);
                    if(first){
                        var uid=new UUID(435,scene*2+col);saves.save(uid,PlayerSaveFiles.withPose(nbt,DIM,new SavedPlayerPosition.Position(at.x(),at.y(),at.z()),new SavedPlayerPosition.Rotation(0,0)));
                        nbt=PlayerSaveFiles.readOnly(root.resolve("players/data")).load(uid).orElseThrow().data();
                    }
                    var player=body(level,at,nbt);var vitals=new StockPlayVitals(nbt,SPARED);var inv=emptyInventory();
                    vitals.bindStockRespiration(registry);vitals.bindEffects(1,p->{},inv::equipment);
                    var random=new StockPlayerRandom(StockPlayerRandom.construct(scene*2L+col).state());var seed=random.snapshot();
                    level.enter(1,player.snapshot());level.settleBetweenTicks();
                    var moved=new ArrayList<AuthoritativeMovement.Snapshot>();var temporaryFire=new ArrayList<Integer>();
                    var source=new StockPlayerTravel.Source(player,level,items,BlockRaycast.Border.widest(),p->{
                        check(level.ownsLocalRelativeStart(1,p)&&random.snapshot().equals(seed),"actual held view and returned cursor");
                        moved.add(p);temporaryFire.add(fire(vitals));
                    },step->{throw new AssertionError("no airborne lava STEP, SWIM or hurt sound");},random,cells,6);
                    if(!first){
                        vitals.tick(2,false);vitals.environmentTick(1,player.snapshot(),level,inv,p->{},source);
                        check(player.knownDryServerEmission()&&fire(vitals)==-20,"actual preceding dry body");
                        level.settleBetweenTicks();level.ageTickets(true);level.ageTickets(true);player.beginServerTick();
                        route(world,scene,col,true);
                    }
                    var physical=new HashMap<ChunkPos,byte[]>();for(var c:cols)physical.put(c,store.raw(c));
                    for(int turn=1;turn<=5;turn++){
                        var before=player.snapshot();var prior=before.physics().velocity();int initialFire=fire(vitals);
                        var fluid=FluidCurrents.at(cells,before.box(),false,new FluidCurrents.Eyes((int)Math.floor(at.x()),
                                at.y()+PlayerPose.STANDING.eyeHeight(1F),8));
                        check(fluid.lavaDepth()>0&&fluid.waterDepth()==0,"actual stock lava immersion");
                        var impulse=fluid.lavaCurrent().impulse(quick?.007:.0023333333333333335,true);
                        var pushed=fluid.lavaCurrent().push(quick?.007:.0023333333333333335,true,prior);
                        if(!impulse.equals(new Vec3(0,0,0)))pushedRows++;
                        if(!pushed.equals(new Vec3(prior.x()+impulse.x(),prior.y()+impulse.y(),prior.z()+impulse.z())))minimumPush++;
                        if(fluid.lavaDepth()<=.4)shallow++;else deep++;if(quick)fastRows++;
                        moved.clear();temporaryFire.clear();level.clearResidentReadSlots();
                        check(vitals.canDeferStockLava(2,false,inv,before,level,true),"actual rule-spared lava base");
                        check(vitals.tick(2,false,false,false,true).isEmpty(),"native deferred base food");
                        var packets=vitals.environmentTick(1,before,level,inv,p->{throw new AssertionError("no damage/other tracking receipt");},source);
                        var after=player.snapshot();var velocity=after.physics().velocity();
                        check(player.knownDryServerEmission()&&after.position().equals(at)&&!after.physics().onGround()
                                &&vitals.health()==20&&vitals.fallDistance()==3.25&&fire(vitals)==300&&vitals.status().air()==300
                                &&random.snapshot().equals(seed),"actual rule-spared lava body, no hurt");
                        check(after.firstGood().equals(before.firstGood())&&after.lastGood().equals(before.lastGood())&&after.profile().equals(before.profile())
                                &&after.movePackets()==before.movePackets()&&after.knownMovement().equals(before.knownMovement())&&!after.awaitingTeleport(),"no accepted motion change");
                        int baseFire=initialFire>0?initialFire-1:initialFire;
                        int shared=flags(vitals,after);check(shared==(baseFire>0?1:0),"actual base flag before inside ignition");
                        String notice="-";var health=vitals.healthPacket();
                        for(var p:packets){
                            if(Arrays.equals(p,health)){check(first&&turn==1,"only first health sync");continue;}
                            check(notice.equals("-")&&turn==2&&Arrays.equals(p,PlayEntityMetadata.write(new PlayEntityMetadata.Update(1,
                                    List.of(new PlayEntityMetadata.Field(0,new PlayEntityMetadata.Tiny((byte)1)))))),"one actual native dirty fire flag");
                            notice=HexFormat.of().formatHex(p);visual++;
                        }
                        check(turn==2?!notice.equals("-"):notice.equals("-"),"native visual phase");
                        var temp=at;
                        if(!moved.isEmpty()){
                            check(moved.size()==2&&moved.getLast().equals(after)&&temporaryFire.equals(List.of(baseFire,300)),
                                    "actual base fire at temporary body then inside ignition at snap");
                            temp=moved.getFirst().position();views+=2;
                        }
                        var row=scene+"\t"+col+"\t"+turn+"\t"+bits(temp.x())+"\t"+bits(temp.y())+"\t"+bits(temp.z())+"\t"+
                                bits(velocity.x())+"\t"+bits(velocity.y())+"\t"+bits(velocity.z())+"\t"+bits(fluid.lavaDepth())+"\t"+
                                bits(pushed.x())+"\t"+bits(pushed.y())+"\t"+bits(pushed.z())+"\t"+baseFire+"\t"+fire(vitals)+"\t"+
                                bits(vitals.fallDistance())+"\t"+random.snapshot().seed()+"\t"+shared+"\t"+notice+"\t"+pattern(level)+"\t"+pending(level);
                        if(emit)System.out.println(row);else check(row.equals(nativeRows.get(rows)),"native lava row "+rows+"\n"+row+"\n"+nativeRows.get(rows));
                        var fields=new LinkedHashMap<>(PlayerSaveFiles.withPose(vitals.snapshot(),DIM,
                                new SavedPlayerPosition.Position(at.x(),at.y(),at.z()),new SavedPlayerPosition.Rotation(0,0)).children());
                        fields.put("Motion",vec(velocity.x(),velocity.y(),velocity.z()));fields.put("OnGround",new ByteTag((byte)0));
                        var uid=new UUID(1523,rows);saves.save(uid,new CompoundTag(fields));
                        var cold=PlayerSaveFiles.readOnly(root.resolve("players/data")).load(uid).orElseThrow().data();
                        var restored=SavedPlayerPosition.stockJoinMotion(new MovementCollisionWorld(new LiveMovementGeometry(level::block,shapes,
                                BlockRaycast.Border.widest(),-64,320)),at,new AuthoritativeMovement.Angles(0,0),cold);
                        var cv=new StockPlayVitals(cold,SPARED);
                        check(cold.children().get("Motion").equals(vec(velocity.x(),velocity.y(),velocity.z()))&&restored.snapshot().profile().body().equals(AuthoritativeMovement.Body.PLAYER)
                                &&cv.fallDistance()==3.25&&fire(cv)==300&&cv.health()==20,"actual cold lava fire/motion/fall");
                        var asks=level.pendingResidentReadRows();level.settleBetweenTicks();
                        for(var r:asks){check(level.hasReadTicket(ChunkPos.unpack(r.key()),r.level()),"actual UNKNOWN");issued++;}
                        level.ageTickets(true);level.ageTickets(true);for(var r:asks)check(!level.hasReadTicket(ChunkPos.unpack(r.key()),r.level()),"UNKNOWN expiry");
                        player.beginServerTick();rows++;
                    }
                    level.leave(1);level.settleBetweenTicks();
                    for(var c:cols)check(Arrays.equals(physical.get(c),store.raw(c)),"no body terrain edit");
                    route(world,scene,col,false);
                }
                for(int guard=0;guard<4;guard++){
                    int scene=2;route(world,scene,0,false);var at=feet(scene,0);var nbt=saved(scene);
                    if(guard==3){var fields=new LinkedHashMap<>(nbt.children());fields.put("HasVisualFire",new ByteTag((byte)1));nbt=new CompoundTag(fields);}
                    var player=body(level,at,nbt);var vitals=new StockPlayVitals(nbt,guard==0?new LivePlayerEnvironment.Rules(true,true,true):SPARED);
                    var inv=emptyInventory();vitals.bindStockRespiration(registry);vitals.bindEffects(1,p->{},inv::equipment);
                    var random=new StockPlayerRandom(StockPlayerRandom.construct(90+guard).state());
                    level.enter(1,player.snapshot());level.settleBetweenTicks();var moved=new ArrayList<AuthoritativeMovement.Snapshot>();
                    var source=new StockPlayerTravel.Source(player,level,items,BlockRaycast.Border.widest(),moved::add,p->{throw new AssertionError();},random,slow,6);
                    vitals.tick(2,false);vitals.environmentTick(1,player.snapshot(),level,inv,p->{},source);level.settleBetweenTicks();
                    moved.clear();player.beginServerTick();route(world,scene,0,true);
                    if(guard==2){check(world.replace(new BlockPos(8,76,8),StockPlayerDepthStriderTest.water(0),3).isPresent(),"mixed water");world.flush();}
                    var before=player.snapshot();var cursor=random.snapshot();
                    boolean defer=vitals.canDeferStockLava(2,false,inv,before,level,guard!=1);
                    check(defer==(guard==2),"actual rule/catalogue or mixed source preflight");
                    vitals.tick(2,false,false,false,defer);vitals.environmentTick(1,before,level,inv,p->{},source);
                    check(player.snapshot().equals(before)&&cursor.equals(random.snapshot())&&moved.isEmpty()&&!player.knownDryServerEmission(),
                            "no new body on harmful, unknown-entry, mixed or saved visual-only lava fallback");
                    controls++;level.leave(1);level.settleBetweenTicks();route(world,scene,0,false);
                }
                check(store.original.loads==loads,"no extra terrain loads");
            }
        }finally{StockInsideReadOrderTest.cleanup(root);}
        check(rows==120&&shallow==60&&deep==60&&fastRows==60&&pushedRows>0&&visual==24&&views>0&&controls==4,"actual lava source coverage");
        if(!emit)check(nativeRows.size()==rows,"native row count");
        System.err.println(rows+" complete rows, "+shallow+" shallow, "+deep+" deep, "+fastRows+" fast, "+pushedRows+" current, "+minimumPush+" min push, "+
                visual+" visual fire packets, "+views+" views, "+issued+" UNKNOWN, "+controls+" refusals");
    }
}
