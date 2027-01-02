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

public final class StockPlayerSlowFallingTest {
    private static final String DIM="minecraft:overworld";
    private static final double[] SPEEDS={-.35,-.125,-.003,.0029,.3,.85};
    private static final MobEffects.Kind KIND=MobEffects.Kind.SLOW_FALLING;
    private static void effect(StockPlayVitals vitals,int duration,int amp){
        check(vitals.effects().chain().add(new MobEffects.Active(KIND,duration,amp),null,vitals.effects()),"actual slow falling effect");
    }
    private static void apply(StockPlayVitals vitals,int scene,int turn){
        switch(scene%4){
            case 0->{if(turn==1)effect(vitals,3,0);if(turn==5)effect(vitals,2,1);}
            case 1->{if(turn==1){effect(vitals,6,0);effect(vitals,2,1);}if(turn==7)effect(vitals,601,0);}
            case 2->{if(turn==1)effect(vitals,-1,0);if(turn==3)effect(vitals,2,3);}
            case 3->{if(turn==1)effect(vitals,1,2);if(turn==2)effect(vitals,601,0);}
        }
        vitals.flushEffects();
    }
    private static String state(StockPlayVitals vitals){
        for(var e:vitals.effects().chain().effects())if(e.kind()==KIND){
            var b=new StringBuilder().append(e.now().duration()).append(':').append(e.now().amplifier());
            for(var h:e.hidden())b.append(',').append(h.duration()).append(':').append(h.amplifier());
            return b.toString();
        }
        return "-";
    }
    private static int id(byte[] packet)throws Exception{return new PacketReader(packet).varInt();}
    private static CompoundTag saved(int scene){
        var fields=new LinkedHashMap<String,Tag>(Map.of("Fire",new ShortTag((short)-5),"fall_distance",new DoubleTag(3.25),
                "Motion",vec(scene%2==0?.25:-.125,SPEEDS[scene],scene%2==0?.1:0)));
        if(scene==5)fields.put("active_effects",new ListTag(10,List.of(new MobEffects.Active(KIND,3,0).saved())));
        return new CompoundTag(fields);
    }
    public static void main(String[] args)throws Exception{
        boolean emit=args.length>0;List<String> nativeRows=List.of();
        if(!emit)try(var in=Objects.requireNonNull(StockPlayerSlowFallingTest.class.getResourceAsStream("stock-player-slow-falling-source.tsv"))){
            nativeRows=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var root=Files.createTempDirectory("stock-player-slow-falling");var assets=Path.of(System.getenv("CALCITE_TEST_PLAY_ASSETS"));
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        int removeId=id(PlayMobEffectPackets.write(new PlayMobEffectPackets.Remove(1,KIND.id())));
        int updateId=id(PlayMobEffectPackets.write(new PlayMobEffectPackets.Update(1,KIND.id(),0,600,6)));
        int dataId=id(PlayEntityMetadata.write(new PlayEntityMetadata.Update(1,List.of(new PlayEntityMetadata.Field(1,new PlayEntityMetadata.IntegerField(1,300))))));
        int rows=0,views=0,issued=0,reset=0,rising=0,falling=0,expired=0,updates=0,removals=0,refused=0;
        try{
            var store=new StockInsideReadOrderTest.Store(root.resolve("terrain"),gen(assets));
            try(var level=StockInsideReadOrderTest.level(store);var hold=level.holdSpawn(new ChunkPos(0,0))){
                var cols=new ArrayList<ChunkPos>();
                for(int x=-2;x<=1;x++)for(int z=-1;z<=1;z++)cols.add(new ChunkPos(x,z));
                level.restoreTickets(cols.stream().map(c->new TicketSavedData.Restored(c,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))).toList());
                var physical=new HashMap<ChunkPos,byte[]>();
                for(var c:cols){StockLocalBlockCommandOwnerTest.load(level,c);physical.put(c,store.raw(c));}
                level.promoteWaitingBodies();level.settleBetweenTicks();level.bindStockPlayerRain(()->false,(p,r)->false);
                var shapes=MovementShapeCatalog.builtin();var world=new LivePlayWorld(level,true,e->{});
                var fluids=new LiveFluidWorld(world,shapes,new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                    public void event(BlockPos p,int id,int v){throw new AssertionError();}
                    public void sound(BlockPos p,String key){throw new AssertionError();}
                    public void blockChanged(BlockPos p){throw new AssertionError();}
                },new Random(0),1,2,false,true,true);
                var cells=new LiveFluidCurrents(world,fluids);
                var disk=new ItemEntityAnvil(root.resolve("entities"));for(var c:cols)disk.initializeIfAbsent(c,List.of(),0,()->{});
                var items=new LiveItemEntities(new LiveItemPhysics(level,shapes,-64,320),disk,
                        ()->{throw new AssertionError("no actor admission");},()->{throw new AssertionError("no actor UUID");});
                for(var c:cols)items.activate(c);
                var saves=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());int loads=store.loads;
                for(int scene=0;scene<SPEEDS.length;scene++)for(int col=0;col<2;col++){
                    var at=new Vec3(8.5-16*col,75.25+col*.5,8.5);
                    var nbt=saved(scene);
                    if(scene==5){
                        var initial=new UUID(516,col);
                        saves.save(initial,PlayerSaveFiles.withPose(nbt,DIM,new SavedPlayerPosition.Position(at.x(),at.y(),at.z()),new SavedPlayerPosition.Rotation(0,0)));
                        nbt=PlayerSaveFiles.readOnly(root.resolve("players/data")).load(initial).orElseThrow().data();
                    }
                    var player=body(level,at,nbt);var vitals=new StockPlayVitals(nbt);var inv=emptyInventory();
                    vitals.bindStockRespiration(registry);
                    var effectPackets=new ArrayList<byte[]>();vitals.bindEffects(1,effectPackets::add,inv::equipment);
                    var random=new StockPlayerRandom(StockPlayerRandom.construct(scene*2L+col).state());
                    var seed=random.snapshot();level.enter(1,player.snapshot());level.settleBetweenTicks();
                    var moved=new ArrayList<AuthoritativeMovement.Snapshot>();
                    var source=new StockPlayerTravel.Source(player,level,items,BlockRaycast.Border.widest(),p->{
                        check(level.ownsLocalRelativeStart(1,p)&&random.snapshot().equals(seed),"actual body_back view and returned private cursor");moved.add(p);
                    },step->{throw new AssertionError("no dry-air sound");},random,cells,6);
                    for(int turn=0;turn<=8;turn++){
                        apply(vitals,scene,turn);effectPackets.clear();
                        var before=player.snapshot();var prior=before.physics().velocity();double oldFall=vitals.fallDistance();
                        boolean pre=vitals.effects().chain().has(KIND);
                        moved.clear();level.clearResidentReadSlots();
                        boolean deferred=vitals.canDeferStockBreathing(2,false,inv,before);
                        check(deferred==pre,"actual deferred passive chain");
                        var health=vitals.tick(2,false,false,deferred);
                        check(health.isEmpty()||turn==0&&Arrays.equals(health.orElseThrow(),vitals.healthPacket()),"base tick retains full health");
                        var packets=vitals.environmentTick(1,before,level,inv,p->{throw new AssertionError("no tracked packet");},source);
                        var after=player.snapshot();var vel=after.physics().velocity();
                        boolean post=vitals.effects().chain().has(KIND);
                        if(post){
                            if(oldFall>0)reset++;
                            check(vitals.fallDistance()==0,"native entering fall forgotten");
                            if(Math.abs(prior.y())<.003||prior.y()<=0)falling++;else rising++;
                        }else check(vitals.fallDistance()==oldFall,"expired effect does not reset fall");
                        if(pre&&!post)expired++;
                        check((packets.isEmpty()||turn==0&&packets.size()==1&&Arrays.equals(packets.getFirst(),vitals.healthPacket()))
                                &&random.snapshot().equals(seed)&&player.knownDryServerEmission()&&vitals.health()==20
                                &&vitals.status().air()==300&&fire(vitals)==-20&&after.position().equals(at)&&!after.physics().onGround(),"actual quiet held body");
                        check(after.firstGood().equals(before.firstGood())&&after.lastGood().equals(before.lastGood())
                                &&after.knownMovement().equals(before.knownMovement())&&after.movePackets()==before.movePackets()
                                &&after.profile().equals(before.profile())&&!after.awaitingTeleport(),"no altered input, movement, or authority");
                        var temp=at;if(!moved.isEmpty()){
                            check(moved.size()==2&&moved.getLast().equals(after),"actual temporary/snap cut");
                            temp=moved.getFirst().position();views+=2;
                        }
                        if(turn==0&&scene!=5){
                            level.settleBetweenTicks();level.ageTickets(true);level.ageTickets(true);player.beginServerTick();continue;
                        }
                        var notices=new ArrayList<String>();
                        for(var p:effectPackets){
                            if(id(p)==removeId){removals++;notices.add(HexFormat.of().formatHex(p));}
                            else if(id(p)==updateId){updates++;notices.add(HexFormat.of().formatHex(p));}
                            else check(id(p)==dataId,"ordinary dirty effect presentation");
                        }
                        var row=scene+"\t"+col+"\t"+turn+"\t"+bits(temp.x())+"\t"+bits(temp.y())+"\t"+bits(temp.z())+"\t"+
                                bits(vel.x())+"\t"+bits(vel.y())+"\t"+bits(vel.z())+"\t"+bits(vitals.fallDistance())+"\t"+
                                random.snapshot().seed()+"\t"+pre+"\t"+post+"\t"+state(vitals)+"\t"+String.join(",",notices)+"\t"+
                                pattern(level)+"\t"+pending(level);
                        if(emit)System.out.println(row);else check(row.equals(nativeRows.get(rows)),"native row "+rows+"\n"+row+"\n"+nativeRows.get(rows));
                        var fields=new LinkedHashMap<>(PlayerSaveFiles.withPose(vitals.snapshot(),DIM,
                                new SavedPlayerPosition.Position(at.x(),at.y(),at.z()),new SavedPlayerPosition.Rotation(0,0)).children());
                        fields.put("Motion",vec(vel.x(),vel.y(),vel.z()));fields.put("OnGround",new ByteTag((byte)0));
                        var uid=new UUID(515,rows);saves.save(uid,new CompoundTag(fields));
                        var cold=PlayerSaveFiles.readOnly(root.resolve("players/data")).load(uid).orElseThrow().data();
                        var restored=SavedPlayerPosition.stockJoinMotion(new MovementCollisionWorld(new LiveMovementGeometry(level::block,shapes,
                                BlockRaycast.Border.widest(),-64,320)),at,new AuthoritativeMovement.Angles(0,0),cold);
                        var cv=new StockPlayVitals(cold);
                        check(cold.children().get("Motion").equals(vec(vel.x(),vel.y(),vel.z()))&&restored.snapshot().profile().body().equals(AuthoritativeMovement.Body.PLAYER)
                                &&cv.fallDistance()==vitals.fallDistance()&&fire(cv)==-20&&cv.effects().chain().effects().equals(vitals.effects().chain().effects()),
                                "actual cold fall, effect chain, physics without authority mutation");
                        var asks=level.pendingResidentReadRows();level.settleBetweenTicks();
                        for(var r:asks){check(level.hasReadTicket(ChunkPos.unpack(r.key()),r.level()),"actual UNKNOWN");issued++;}
                        level.ageTickets(true);level.ageTickets(true);for(var r:asks)check(!level.hasReadTicket(ChunkPos.unpack(r.key()),r.level()),"UNKNOWN expired");
                        player.beginServerTick();rows++;
                    }
                    level.leave(1);level.settleBetweenTicks();
                }
                for(int guard=0;guard<2;guard++){
                    var at=new Vec3(8.5,75.25,8.5);var nbt=saved(0);var player=body(level,at,nbt);var vitals=new StockPlayVitals(nbt);
                    var inv=emptyInventory();vitals.bindStockRespiration(registry);vitals.bindEffects(1,p->{},inv::equipment);
                    var random=new StockPlayerRandom(StockPlayerRandom.construct(90+guard).state());
                    if(guard==0)vitals.completedFall((from,to)->{throw new AssertionError("unproved advancement callback");});
                    level.enter(1,player.snapshot());level.settleBetweenTicks();var moved=new ArrayList<AuthoritativeMovement.Snapshot>();
                    var source=new StockPlayerTravel.Source(player,level,items,BlockRaycast.Border.widest(),moved::add,p->{throw new AssertionError();},random,cells,6);
                    vitals.tick(2,false);vitals.environmentTick(1,player.snapshot(),level,inv,p->{},source);level.settleBetweenTicks();
                    moved.clear();player.beginServerTick();effect(vitals,4,0);
                    if(guard==1)check(vitals.effects().chain().add(new MobEffects.Active(MobEffects.Kind.DOLPHINS_GRACE,4,0),null,vitals.effects()),"mixed actual effect");
                    vitals.flushEffects();var before=player.snapshot();var cursor=random.snapshot();
                    check(!vitals.canDeferStockBreathing(2,false,inv,before),"unproved source refused");
                    vitals.tick(2,false);vitals.environmentTick(1,before,level,inv,p->{},source);
                    check(player.snapshot().equals(before)&&random.snapshot().equals(cursor)&&moved.isEmpty()&&!player.knownDryServerEmission()&&vitals.fallDistance()==3.25,
                            "no body/fall claim from observed trigger or mixed effects");
                    refused++;level.leave(1);level.settleBetweenTicks();
                }
                for(var c:cols)check(Arrays.equals(physical.get(c),store.raw(c)),"unchanged physical terrain");
                check(store.loads==loads,"no new terrain loads");
            }
        }finally{StockInsideReadOrderTest.cleanup(root);}
        check(rows==98&&reset>0&&rising>0&&falling>0&&expired>0&&updates>0&&removals>0&&refused==2&&issued==0,"actual coverage, no redundant physical UNKNOWN after native base peek");
        if(!emit)check(nativeRows.size()==rows,"native row count");
        System.err.println(rows+" complete rows; "+reset+" positive fall resets, "+rising+" rising and "+falling+" falling/still effect turns, "+
                expired+" expiry, "+updates+" updates, "+removals+" removals, "+views+" views, "+issued+" UNKNOWN, "+refused+" refusal controls");
    }
}
