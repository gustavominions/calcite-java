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

public final class StockPlayerDrowningTest {
    static final String DIM="minecraft:overworld";
    static final int DROWN=6;
    static String hex(byte[] b){return java.util.HexFormat.of().formatHex(b);}
    static String fb(float f){return Integer.toUnsignedString(Float.floatToRawIntBits(f));}
    static int id(byte[] packet)throws Exception{return new PacketReader(packet).varInt();}
    static final String NONE="-";
    public static void main(String[] args)throws Exception{
        boolean emit=args.length>0;List<String> nativeRows=List.of();
        if(!emit)try(var in=Objects.requireNonNull(StockPlayerDrowningTest.class.getResourceAsStream("stock-player-drowning-source.tsv"))){
            nativeRows=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var root=Files.createTempDirectory("stock-player-drowning");var assets=Path.of(System.getenv("CALCITE_TEST_PLAY_ASSETS"));
        int rows=0,bubbles=0,full=0,excess=0,ignored=0,disabled=0,coldCount=0,splashes=0,views=0,issued=0,recoveries=0,controls=0;
        int eventId=id(PlayJoinBootstrap.writeEntityEvent(new PlayJoinBootstrap.EntityEvent(1,(byte)67)));
        int damageId=id(new PlayCombatPackets.Damage(1,DROWN,OptionalInt.empty(),OptionalInt.empty(),Optional.empty()).encode());
        int healthId=id(PlayRespawnPackets.writeHealth(new PlayRespawnPackets.Health(20F,20,5F)));
        int dataId=id(PlayEntityMetadata.write(new PlayEntityMetadata.Update(1,List.of(new PlayEntityMetadata.Field(1,new PlayEntityMetadata.IntegerField(1,300))))));
        int attrId=id(PlayAttributePackets.write(new PlayAttributePackets.Update(1,List.of(new PlayAttributePackets.Attribute(26,.1F,List.of())))));
        try{
            var store=new StockPlayerWaterTravelTest.Store(root.resolve("terrain"),gen(assets));
            var shapes=MovementShapeCatalog.builtin();
            try(var level=new TicketedStockLevel(4,1,store,store.original.gen,new StockInsideReadOrderTest.Immediate(),true,
                    StockInsideReadOrderTest.TICKS,()->0L,StockInsideReadOrderTest.BOUNDS);var hold=level.holdSpawn(new ChunkPos(0,0))){
                var cols=new ArrayList<ChunkPos>();for(int x=-2;x<=1;x++)for(int z=-1;z<=1;z++)cols.add(new ChunkPos(x,z));
                level.restoreTickets(cols.stream().map(c->new TicketSavedData.Restored(c,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))).toList());
                for(var c:cols)StockLocalBlockCommandOwnerTest.load(level,c);
                level.promoteWaitingBodies();level.settleBetweenTicks();level.bindStockPlayerRain(()->false,(p,r)->false);
                var world=new LivePlayWorld(level,true,e->{});
                var fluids=new LiveFluidWorld(world,shapes,new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                    public void event(BlockPos p,int n,int data){throw new AssertionError();}
                    public void sound(BlockPos p,String key){throw new AssertionError();}
                    public void blockChanged(BlockPos p){throw new AssertionError();}
                },new Random(0),1,2,false,true,true);
                var cells=new LiveFluidCurrents(world,fluids);
                var disk=new ItemEntityAnvil(root.resolve("entities"));
                for(var c:cols)disk.initializeIfAbsent(c,List.of(),0,()->{});
                var items=new LiveItemEntities(new LiveItemPhysics(level,shapes,-64,320),disk,()->{throw new AssertionError();},()->{throw new AssertionError();});
                for(var c:cols)items.activate(c);
                var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());int initialLoads=store.original.loads;
                for(int scene=0;scene<4;scene++)for(int col=0;col<2;col++){
                    boolean rule=scene!=1,regen=scene==0;
                    StockPlayerWaterTravelTest.pool(world,col,78,0,false);
                    var at=new Vec3(8.5-16*col,75.25,8.5);var saved=StockPlayerGroundTravelTest.saved(new Vec3(0,0,0),false);
                    var geometry=new LiveMovementGeometry(level::block,shapes,BlockRaycast.Border.widest(),-64,320);
                    var player=SavedPlayerPosition.stockJoinMotion(new MovementCollisionWorld(geometry),at,new AuthoritativeMovement.Angles(0,0),saved);
                    var vitals=new StockPlayVitals(saved,new LivePlayerEnvironment.Rules(rule,true,true),()->AuthoritativeMovement.Mode.SURVIVAL);
                    var inv=emptyInventory();var stats=new PlayerStatistics(false);inv.bindStatistics(stats);
                    var random=new StockPlayerRandom(StockPlayerRandom.construct(scene*2L+col).state());
                    var binding=new PlayMotionBinding(player,()->AuthoritativeMovement.Rules.DEFAULT,()->true);var commands=new LiveGliding(inv,vitals,()->null,1);
                    binding.receive(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));binding.beginOwnerTick();
                    level.enter(1,player.snapshot());level.settleBetweenTicks();
                    var movedViews=new ArrayList<AuthoritativeMovement.Snapshot>();var output=new LiveBlockPublications();var seeds=output.soundSeeds(DIM);
                    var sounds=new ArrayList<StockPlayerTravel.Step>();var tracked=new ArrayList<byte[]>();
                    var source=new StockPlayerTravel.Source(player,level,items,BlockRaycast.Border.widest(),s->{check(level.ownsLocalRelativeStart(1,s),"actual held view");random.snapshot();movedViews.add(s);},
                            step->{check(player.snapshot().position().equals(step.at())&&movedViews.isEmpty(),"base sound before body return");sounds.add(step);
                                output.stockPlayerTravelSound(DIM,step.at(),step.entity(),step.sound(),step.volume(),step.pitch(),seeds.getAsLong());},random,cells,DROWN);
                    vitals.tick(2,regen);vitals.environmentTick(1,player.snapshot(),level,inv,tracked::add,source);level.settleBetweenTicks();level.ageTickets(true);level.ageTickets(true);
                    check(player.knownDryServerEmission(),"actual completed dry source");player.beginServerTick();
                    boolean active=false;
                    var physical=new HashMap<ChunkPos,byte[]>();
                    for(int turn=1;turn<=366;turn++){
                        boolean wet=turn<=360;
                        if(turn==1||turn==361){StockPlayerWaterTravelTest.pool(world,col,78,0,wet);for(var c:cols)physical.put(c,store.raw(c));}
                        if(scene%2==0&&turn==1){active=true;commands.command(new PacketWriter().varInt(LiveGliding.COMMAND).varInt(1).varInt(1).varInt(0).toByteArray(),binding,level,pkt->{throw new AssertionError();});}
                        if(turn==318&&(scene==2||scene==3)){
                            // Existing actual damage owner, only a test
                            // precondition before the recorded tick.
                            var prior=vitals.environmentHit(scene==2?2F:1F,inv,LiveCombatEnchantments.Source.DROWN,false);
                            check(prior.full()&&!prior.lethal(),"real prior cooldown source");
                        }
                        movedViews.clear();sounds.clear();tracked.clear();level.clearResidentReadSlots();
                        var before=player.snapshot();var seed=random.snapshot();int oldAir=vitals.status().air();float oldHealth=vitals.health();
                        boolean defer=vitals.canDeferStockDrownFood(2,regen,inv,before);
                        check(defer==(oldAir==-19),"actual base boundary food ownership "+scene+"/"+turn);
                        var packets=new ArrayList<byte[]>();vitals.tick(2,regen,defer).ifPresent(packets::add);
                        float preBaseHealth=vitals.health();packets.addAll(vitals.environmentTick(1,before,level,inv,tracked::add,source));
                        var after=player.snapshot();var status=vitals.status();var v=after.physics().velocity();
                        check(player.knownDryServerEmission()&&after.position().equals(at)&&vitals.fallDistance()==3.25&&fire(vitals)==-20&&vitals.health()>0,"actual continued body "+scene+"/"+turn);
                        check(after.firstGood().equals(before.firstGood())&&after.lastGood().equals(before.lastGood())&&after.movePackets()==before.movePackets()&&after.knownMovement().equals(before.knownMovement())&&!after.awaitingTeleport(),"client authority unchanged");
                        boolean boundary=wet&&oldAir==-19;
                        if(turn!=1)check(random.snapshot().equals(seed),"ordinary oxygen and damage no private draws");
                        if(!wet&&status.air()>oldAir)recoveries++;
                        String event=NONE,damage=NONE,health=NONE;var visible=new ArrayList<byte[]>();List<PlayEntityMetadata.Field> meta=List.of();
                        boolean healthSeen=false;
                        for(byte[] p:packets){int id=id(p);
                            if(id==eventId){check(event.equals(NONE),"one bubble");event=hex(p);visible.add(p);}
                            else if(id==damageId){check(damage.equals(NONE),"one damage event");damage=hex(p);visible.add(p);}
                            else if(id==healthId){check(!healthSeen,"one health sync");healthSeen=true;health=hex(p);}
                            else if(id==dataId){var decoded=PlayEntityMetadata.read(p);check(decoded.entity()==1,"own dirty metadata");meta=decoded.fields();}
                            else check(id==attrId,"no invented hurt animation or velocity packet "+id);
                        }
                        check(tracked.size()==visible.size(),"exact boundary tracked count");for(int k=0;k<tracked.size();k++)check(Arrays.equals(tracked.get(k),visible.get(k)),"exact visible damage chain");
                        if(boundary){
                            bubbles++;check(event.equals(hex(PlayJoinBootstrap.writeEntityEvent(new PlayJoinBootstrap.EntityEvent(1,(byte)67))))&&status.air()==0,"native air reset/bubble");
                            if(!rule){disabled++;check(damage.equals(NONE)&&vitals.health()==preBaseHealth,"rule disabled without hit");}
                            else if(!damage.equals(NONE)){full++;check(damage.equals(hex(new PlayCombatPackets.Damage(1,DROWN,OptionalInt.empty(),OptionalInt.empty(),Optional.empty()).encode())),"full native drowning event");}
                            else if(vitals.health()<preBaseHealth){excess++;}else{ignored++;}
                            if(vitals.health()!=preBaseHealth)check(meta.contains(new PlayEntityMetadata.Field(9,new PlayEntityMetadata.Decimal(vitals.health()))),"actual dirty damage health");
                            check(meta.contains(new PlayEntityMetadata.Field(1,new PlayEntityMetadata.IntegerField(1,0))),"actual dirty air reset");
                        }else check(event.equals(NONE)&&damage.equals(NONE),"no false boundary event");
                        var temp=at;if(!movedViews.isEmpty()){check(movedViews.size()==2&&movedViews.getLast().equals(after),"real temporary movement and snap");temp=movedViews.getFirst().position();views+=2;}
                        var wireSounds=output.drain();check(wireSounds.size()==sounds.size(),"exact registered sounds");String splash=NONE,injury=NONE;
                        for(int i=0;i<sounds.size();i++){
                            String s=StockPlayerWaterTravelTest.soundRow(wireSounds.get(i),sounds.get(i));
                            if(sounds.get(i).sound().contains("splash")){splashes++;splash=s;}else{check(sounds.get(i).sound().equals("minecraft:entity.player.hurt_drown"),"ordinary drown sound");injury=s;}
                        }
                        check((!damage.equals(NONE))==(!injury.equals(NONE)),"only actual full injury sound");
                        var fields=vitals.snapshot().children();var pose=after.profile().body().pose();int flags=(active?8:0)|(pose==PlayerPose.SWIMMING?16:0);
                        var row=scene+"\t"+col+"\t"+turn+"\t"+bits(temp.x())+"\t"+bits(temp.y())+"\t"+bits(temp.z())+"\t"+bits(v.x())+"\t"+bits(v.y())+"\t"+bits(v.z())+"\t"+
                                status.air()+"\t"+fb(vitals.health())+"\t"+fb(status.absorption())+"\t"+((ShortTag)fields.get("HurtTime")).value()+"\t"+status.food()+"\t"+fb(status.saturation())+"\t"+
                                fb(status.exhaustion())+"\t"+status.foodTimer()+"\t"+stats.value("minecraft:custom","minecraft:damage_taken")+"\t"+random.snapshot().seed()+"\t"+flags+"\t"+pose.wireId()+"\t"+event+"\t"+damage+"\t"+health+"\t"+splash+"\t"+injury+"\t"+pattern(level)+"\t"+pending(level);
                        if(emit)System.out.println(row);else check(row.equals(nativeRows.get(rows)),"native drowning row "+rows+"\n"+row+"\n"+nativeRows.get(rows));
                        if(turn==1||turn==318||turn==319||turn==320||turn==321||turn==339||turn==340||turn==341||turn==359||turn==360||turn==361||turn==366){
                            var save=new LinkedHashMap<>(PlayerSaveFiles.withPose(vitals.snapshot(),DIM,new SavedPlayerPosition.Position(at.x(),at.y(),at.z()),new SavedPlayerPosition.Rotation(0,0)).children());
                            save.put("Motion",vec(v.x(),v.y(),v.z()));save.put("OnGround",new ByteTag((byte)(after.physics().onGround()?1:0)));
                            var uid=new UUID(3072,rows);files.save(uid,new CompoundTag(save));var physicalSave=PlayerSaveFiles.readOnly(root.resolve("players/data")).load(uid).orElseThrow().data();
                            var cold=new StockPlayVitals(physicalSave);var cf=cold.snapshot().children();
                            for(String k:List.of("Air","Health","AbsorptionAmount","HurtTime","foodLevel","foodSaturationLevel","foodExhaustionLevel","foodTickTimer"))check(Objects.equals(cf.get(k),fields.get(k)),"actual cold state "+k);
                            check(physicalSave.children().get("Motion").equals(vec(v.x(),v.y(),v.z())),"actual cold body");coldCount++;
                        }
                        var requests=level.pendingResidentReadRows();level.settleBetweenTicks();for(var req:requests){check(level.hasReadTicket(ChunkPos.unpack(req.key()),req.level()),"actual native read ticket");issued++;}
                        level.ageTickets(true);level.ageTickets(true);for(var req:requests)check(!level.hasReadTicket(ChunkPos.unpack(req.key()),req.level()),"actual read expiry");
                        if(turn==360||turn==366)for(var c:cols)check(Arrays.equals(physical.get(c),store.raw(c)),"unchanged physical terrain");
                        player.beginServerTick();rows++;
                    }
                    if(col==0&&(scene==0||scene==2)){
                        boolean lethal=scene==2;
                        StockPlayerWaterTravelTest.pool(world,col,78,0,true);
                        // Use real continuous oxygen ticks, never install a
                        // synthetic -19 air or unproved wet body history.
                        int additional=0;
                        while(vitals.status().air()>-19){
                            if(lethal&&additional==20){
                                // Age the previous whole damage in real
                                // water first, then use the existing
                                // actual damage owner to leave one HP.
                                var prior=vitals.environmentHit(vitals.health()-1F,inv,LiveCombatEnchantments.Source.DROWN,false);
                                check(prior.full()&&!prior.lethal()&&vitals.health()==1F,"actual low health predecessor");
                            }
                            additional++;
                            movedViews.clear();sounds.clear();tracked.clear();vitals.tick(2,regen);
                            vitals.environmentTick(1,player.snapshot(),level,inv,tracked::add,source);
                            check(player.knownDryServerEmission(),"actual extra continuous held body "+scene+"/"+additional+" "+player.snapshot().physics());
                            level.settleBetweenTicks();level.ageTickets(true);level.ageTickets(true);player.beginServerTick();output.drain();
                        }
                        final int[] called={0};Runnable listener=lethal?()->{}:items.onPlayerDamage(x->{called[0]++;throw new AssertionError("no new external damage callback");});
                        try{
                            movedViews.clear();sounds.clear();tracked.clear();var before=player.snapshot();var seed=random.snapshot();
                            check(vitals.canDeferStockDrownFood(2,regen,inv,before),"actual oxygen threshold before unsupported owner");
                            vitals.tick(2,regen,true);var packets=vitals.environmentTick(1,before,level,inv,tracked::add,source);
                            check(!player.knownDryServerEmission()&&player.snapshot().position().equals(before.position())
                                    &&player.snapshot().physics().velocity().equals(before.physics().velocity())&&random.snapshot().equals(seed)
                                    &&movedViews.isEmpty()&&sounds.isEmpty()&&called[0]==0,"unsupported observer/lethal body cut remains retired");
                            for(var packet:packets)check(id(packet)!=damageId,"no claimed exact source damage packet");
                            if(lethal)check(vitals.health()==0,"legacy death owner preserved");
                            controls++;
                        }finally{listener.run();}
                        StockPlayerWaterTravelTest.pool(world,col,78,0,false);
                    }
                    level.leave(1);level.settleBetweenTicks();
                }
                check(store.original.loads==initialLoads,"no extra terrain loads");
            }
        }finally{StockInsideReadOrderTest.cleanup(root);}
        check(rows==2928&&bubbles==24&&full==14&&excess==2&&ignored==2&&disabled==6&&coldCount==96&&splashes==8&&recoveries==48&&controls==2,"actual oxygen cases "+bubbles+"/"+full+"/"+excess+"/"+ignored+"/"+disabled);
        if(!emit)check(nativeRows.size()==rows,"all native rows");
        System.err.println(rows+" continuous native oxygen/body rows, "+bubbles+" bubbles, "+full+" full, "+excess+" excess, "+ignored+" ignored, "+disabled+" rule disabled, "+recoveries+" recovery, "+coldCount+" cold, "+views+" real views, "+issued+" UNKNOWN receipts, "+controls+" actual observer/lethal refusals");
    }
}
