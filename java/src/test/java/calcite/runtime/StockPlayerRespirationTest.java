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

public final class StockPlayerRespirationTest {
    static final String DIM="minecraft:overworld";
    static final int DROWN=6;
    static final String[] MATERIALS={"leather","copper","chainmail","golden","iron","diamond","netherite"};
    static final int RESP=StockEnchantmentRegistry.builtin().index("minecraft:respiration");
    static ScalarItemStacks.Stack helmet(int scene,int bonus,int damage){
        var patch=new ArrayList<ScalarItemStacks.Change>();
        if(damage>0)patch.add(new ScalarItemStacks.Change(ScalarItemStacks.Component.DAMAGE,new ScalarItemStacks.NumberValue(damage)));
        if(bonus>0)patch.add(new ScalarItemStacks.Change(ScalarItemStacks.Component.ENCHANTMENTS,new ScalarItemStacks.EnchantmentValue(RESP,bonus)));
        return new ScalarItemStacks.Stack(StockItemData.id("minecraft:"+MATERIALS[scene]+"_helmet"),1,patch);
    }
    static boolean gearPacket(byte[] packet,int attrId)throws Exception{
        if(id(packet)!=attrId)return false;
        return PlayAttributePackets.read(packet).attributes().stream().anyMatch(a->a.networkId()==1||a.networkId()==2||a.networkId()==28);
    }
    static String hex(byte[] b){return java.util.HexFormat.of().formatHex(b);}
    static String fb(float f){return Integer.toUnsignedString(Float.floatToRawIntBits(f));}
    static int id(byte[] packet)throws Exception{return new PacketReader(packet).varInt();}
    static final String NONE="-";
    public static void main(String[] args)throws Exception{
        boolean emit=args.length>0;List<String> nativeRows=List.of();
        if(!emit)try(var in=Objects.requireNonNull(StockPlayerRespirationTest.class.getResourceAsStream("stock-player-respiration-source.tsv"))){
            nativeRows=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var root=Files.createTempDirectory("stock-player-respiration");var assets=Path.of(System.getenv("CALCITE_TEST_PLAY_ASSETS"));
        int rows=0,bubbles=0,full=0,excess=0,ignored=0,disabled=0,coldCount=0,splashes=0,views=0,issued=0,recoveries=0,controls=0;
        int protectedTurns=0,expiration=0,promotions=0,periodic=0,draws=0,preservedTurns=0,retainedBoundary=0,gearPackets=0,initialGearPackets=0;
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        check(StockPlayerRespiration.verify(registry),"actual authenticated vanilla Respiration definition");
        if(emit)Files.write(Path.of("respiration.nbt"),NbtCodec.writeNetwork(registry.stockRespirationData().orElseThrow()));
        int effectUpdate=id(PlayMobEffectPackets.write(new PlayMobEffectPackets.Update(1,12,0,1,6)));
        int effectRemove=id(PlayMobEffectPackets.write(new PlayMobEffectPackets.Remove(1,12)));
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
                for(int scene=0;scene<7;scene++)for(int col=0;col<2;col++){
                    boolean rule=true,regen=false;
                    StockPlayerWaterTravelTest.pool(world,col,78,0,false);
                    var at=new Vec3(8.5-16*col,75.25,8.5);var saved=StockPlayerGroundTravelTest.saved(new Vec3(0,0,0),false);
                    var geometry=new LiveMovementGeometry(level::block,shapes,BlockRaycast.Border.widest(),-64,320);
                    var player=SavedPlayerPosition.stockJoinMotion(new MovementCollisionWorld(geometry),at,new AuthoritativeMovement.Angles(0,0),saved);
                    var vitals=new StockPlayVitals(saved,new LivePlayerEnvironment.Rules(rule,true,true),()->AuthoritativeMovement.Mode.SURVIVAL);
                    var inv=emptyInventory();var stats=new PlayerStatistics(false);inv.bindStatistics(stats);
                    var sentEffects=new ArrayList<byte[]>();
                    var noticesAtAir=new ArrayList<Integer>();
                    var movedViews=new ArrayList<AuthoritativeMovement.Snapshot>();
                    var noticeViewCounts=new ArrayList<Integer>();var presentationViewCounts=new ArrayList<Integer>();
                    vitals.bindEffects(1,pkt->{sentEffects.add(pkt);
                        try{if(id(pkt)==effectUpdate||id(pkt)==effectRemove){noticesAtAir.add(vitals.status().air());noticeViewCounts.add(movedViews.size());}
                            else if(id(pkt)==dataId)presentationViewCounts.add(movedViews.size());}
                        catch(Exception failure){throw new AssertionError(failure);}
                    },inv::equipment);
                    vitals.bindStockRespiration(registry);
                    inv.inventory().setWorn(PlayerInventory.Equipment.HEAD,helmet(scene,scene%3+1,0));
                    var random=new StockPlayerRandom(StockPlayerRandom.construct(scene*2L+col).state());
                    var binding=new PlayMotionBinding(player,()->AuthoritativeMovement.Rules.DEFAULT,()->true);var commands=new LiveGliding(inv,vitals,()->null,1);
                    binding.receive(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));binding.beginOwnerTick();
                    level.enter(1,player.snapshot());level.settleBetweenTicks();
                    var output=new LiveBlockPublications();var seeds=output.soundSeeds(DIM);
                    var sounds=new ArrayList<StockPlayerTravel.Step>();var tracked=new ArrayList<byte[]>();
                    var source=new StockPlayerTravel.Source(player,level,items,BlockRaycast.Border.widest(),s->{check(level.ownsLocalRelativeStart(1,s),"actual held view");random.snapshot();movedViews.add(s);},
                            step->{check(player.snapshot().position().equals(step.at())&&movedViews.isEmpty(),"base sound before body return");sounds.add(step);
                                output.stockPlayerTravelSound(DIM,step.at(),step.entity(),step.sound(),step.volume(),step.pitch(),seeds.getAsLong());},random,cells,DROWN);
                    vitals.tick(2,regen);var initialPackets=vitals.environmentTick(1,player.snapshot(),level,inv,tracked::add,source);
                    String initialGear=NONE;
                    for(var packet:initialPackets)if(gearPacket(packet,attrId)){check(initialGear.equals(NONE),"one initial equipment cut");initialGear=hex(packet);}
                    check(!initialGear.equals(NONE),"real initial dry equip");initialGearPackets++;
                    int priorBonus=scene%3+1;
                    boolean installed=false,effected=false;
                    level.settleBetweenTicks();level.ageTickets(true);level.ageTickets(true);
                    check(player.knownDryServerEmission(),"actual completed dry source");player.beginServerTick();
                    boolean active=false;
                    var physical=new HashMap<ChunkPos,byte[]>();
                    for(int turn=1;turn<=356;turn++){
                        boolean wet=turn<=350;
                        if(turn==1||turn==351){StockPlayerWaterTravelTest.pool(world,col,78,0,wet);for(var c:cols)physical.put(c,store.raw(c));}
                        if(scene%2==0&&turn==1){active=true;commands.command(new PacketWriter().varInt(LiveGliding.COMMAND).varInt(1).varInt(1).varInt(0).toByteArray(),binding,level,pkt->{throw new AssertionError();});}
                        if(turn==2)inv.inventory().setWorn(PlayerInventory.Equipment.HEAD,null);
                        if(!installed&&vitals.status().air()==-18){installed=true;inv.inventory().setWorn(PlayerInventory.Equipment.HEAD,helmet(scene,3-scene%3,0));}
                        if(installed&&!effected&&vitals.status().air()==-19&&(scene==1||scene==2)){
                            effected=true;add(vitals,scene==1?MobEffects.Kind.WATER_BREATHING:MobEffects.Kind.CONDUIT_POWER,scene==1?1:4,0);
                        }
                        if(turn==335&&installed)inv.inventory().setWorn(PlayerInventory.Equipment.HEAD,helmet(scene,3-scene%3,5));
                        if(turn==340)inv.inventory().setWorn(PlayerInventory.Equipment.HEAD,null);
                        var currentHead=inv.inventory().worn(PlayerInventory.Equipment.HEAD);
                        int afterBonus=StockEnchantments.level(currentHead,"minecraft:respiration");
                        vitals.flushEffects();sentEffects.clear();noticesAtAir.clear();noticeViewCounts.clear();presentationViewCounts.clear();
                        movedViews.clear();sounds.clear();tracked.clear();level.clearResidentReadSlots();
                        var before=player.snapshot();var seed=random.snapshot();int oldAir=vitals.status().air();float oldHealth=vitals.health();
                        boolean breathes=vitals.effects().chain().has(MobEffects.Kind.WATER_BREATHING)||vitals.effects().chain().has(MobEffects.Kind.CONDUIT_POWER);
                        boolean defer=vitals.canDeferStockDrownFood(2,regen,inv,before);
                        boolean deferRespiration=vitals.canDeferStockBreathing(2,regen,inv,before);
                        check(defer==(oldAir==-19&&!breathes)&&deferRespiration==breathes,"actual base effect/food ownership "+scene+"/"+turn);
                        if(breathes)protectedTurns++;
                        var packets=new ArrayList<byte[]>();vitals.tick(2,regen,defer,deferRespiration).ifPresent(packets::add);
                        float preBaseHealth=vitals.health();packets.addAll(vitals.environmentTick(1,before,level,inv,tracked::add,source));
                        var after=player.snapshot();var status=vitals.status();var v=after.physics().velocity();
                        check(player.knownDryServerEmission()&&after.position().equals(at)&&vitals.fallDistance()==3.25&&fire(vitals)==-20&&vitals.health()>0,"actual continued body "+scene+"/"+turn);
                        check(after.firstGood().equals(before.firstGood())&&after.lastGood().equals(before.lastGood())&&after.movePackets()==before.movePackets()&&after.knownMovement().equals(before.knownMovement())&&!after.awaitingTeleport(),"client authority unchanged");
                        boolean drew=wet&&!breathes&&priorBonus>0;
                        boolean preserved=drew&&status.air()==oldAir;
                        if(drew)draws++;
                        if(preserved){preservedTurns++;if(oldAir==-19)retainedBoundary++;}
                        boolean boundary=wet&&oldAir==-19&&!breathes&&!preserved;
                        if(breathes)check(status.air()==Math.min(300,oldAir+4),"breathing restored even on last active tick "+scene+"/"+turn);
                        if(!breathes&&!wet)check(status.air()==Math.min(300,oldAir+4),"dry recovery");
                        var noticeRows=new ArrayList<String>();
                        for(var p:sentEffects){
                            int pid=id(p);
                            if(pid==effectRemove){expiration++;noticeRows.add(hex(p));}
                            else if(pid==effectUpdate){
                                var effect=PlayMobEffectPackets.readUpdate(p);
                                if(effect.duration()==600)periodic++;else promotions++;
                                noticeRows.add(hex(p));
                            }else check(pid==dataId,"effect presentation only");
                        }
                        if(breathes){
                            for(int air: noticesAtAir)check(air==status.air(),"effect notice after native air base");
                            for(int count:noticeViewCounts)check(count==0,"effect countdown notice before borrowed body's temporary view");
                            for(int count:presentationViewCounts)check(count==movedViews.size(),"effect presentation after actual body snap");
                        }
                        var effectRows=new ArrayList<String>();
                        for(var effect:vitals.effects().chain().effects()){
                            var val=new StringBuilder().append(effect.kind().id()).append(':').append(effect.now().amplifier()).append(':').append(effect.now().duration());
                            for(var h:effect.hidden())val.append('/').append(h.amplifier()).append(':').append(h.duration());
                            effectRows.add(val.toString());
                        }
                        if(turn!=1){
                            var expected=calcite.world.WorldgenRandom.Legacy.fromState(seed);
                            if(drew)expected.nextDouble();
                            check(random.snapshot().equals(expected.snapshot()),"exact retained one-draw oxygen cursor");
                        }
                        if(!wet&&status.air()>oldAir)recoveries++;
                        String event=NONE,damage=NONE,health=NONE,gear=NONE;var visible=new ArrayList<byte[]>();List<PlayEntityMetadata.Field> meta=List.of();
                        boolean healthSeen=false;
                        for(byte[] p:packets){int id=id(p);
                            if(id==eventId){check(event.equals(NONE),"one bubble");event=hex(p);visible.add(p);}
                            else if(id==damageId){check(damage.equals(NONE),"one damage event");damage=hex(p);visible.add(p);}
                            else if(id==healthId){check(!healthSeen,"one health sync");healthSeen=true;health=hex(p);}
                            else if(id==dataId){var decoded=PlayEntityMetadata.read(p);check(decoded.entity()==1,"own dirty metadata");meta=decoded.fields();}
                            else if(gearPacket(p,attrId)){check(gear.equals(NONE),"one ordered gear update");gear=hex(p);gearPackets++;visible.add(p);}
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
                                fb(status.exhaustion())+"\t"+status.foodTimer()+"\t"+stats.value("minecraft:custom","minecraft:damage_taken")+"\t"+random.snapshot().seed()+"\t"+flags+"\t"+pose.wireId()+"\t"+event+"\t"+damage+"\t"+health+"\t"+splash+"\t"+injury+"\t"+pattern(level)+"\t"+pending(level)+"\t"+breathes+"\t"+String.join(",",effectRows)+"\t"+String.join(",",noticeRows)+"\t"+priorBonus+"\t"+afterBonus+"\t"+drew+"\t"+preserved+"\t"+gear+"\t"+(turn==1?initialGear:NONE);
                        if(emit)System.out.println(row);else check(row.equals(nativeRows.get(rows)),"native drowning row "+rows+"\n"+row+"\n"+nativeRows.get(rows));
                        if(turn==1||turn==2||turn==3||turn==319||turn==320||turn==321||turn==327||turn==335||turn==340||turn==341||turn==351||turn==356){
                            var save=new LinkedHashMap<>(PlayerSaveFiles.withPose(vitals.snapshot(),DIM,new SavedPlayerPosition.Position(at.x(),at.y(),at.z()),new SavedPlayerPosition.Rotation(0,0)).children());
                            save.put("Motion",vec(v.x(),v.y(),v.z()));save.put("OnGround",new ByteTag((byte)(after.physics().onGround()?1:0)));
                            var uid=new UUID(3072,rows);files.save(uid,StockPlayerSlots.write(new CompoundTag(save),inv.inventory(),inv.selected()));var physicalSave=PlayerSaveFiles.readOnly(root.resolve("players/data")).load(uid).orElseThrow().data();
                            var cold=new StockPlayVitals(physicalSave);var cf=cold.snapshot().children();
                            for(String k:List.of("Air","Health","AbsorptionAmount","HurtTime","foodLevel","foodSaturationLevel","foodExhaustionLevel","foodTickTimer","active_effects"))check(Objects.equals(cf.get(k),fields.get(k)),"actual cold state "+k);
                            check(physicalSave.children().get("Motion").equals(vec(v.x(),v.y(),v.z())),"actual cold body");
                            var coldGear=StockPlayerSlots.restore(physicalSave).worn(PlayerInventory.Equipment.HEAD);
                            check(sameHead(coldGear,currentHead)&&!physicalSave.children().containsKey("attributes"),"cold exact equipment and no transient bonus");
                            coldCount++;
                        }
                        var requests=level.pendingResidentReadRows();level.settleBetweenTicks();for(var req:requests){check(level.hasReadTicket(ChunkPos.unpack(req.key()),req.level()),"actual native read ticket");issued++;}
                        level.ageTickets(true);level.ageTickets(true);for(var req:requests)check(!level.hasReadTicket(ChunkPos.unpack(req.key()),req.level()),"actual read expiry");
                        if(turn==350||turn==356)for(var c:cols)check(Arrays.equals(physical.get(c),store.raw(c)),"unchanged physical terrain");
                        player.beginServerTick();rows++;priorBonus=afterBonus;
                    }
                    if(col==0&&scene<4){
                        // Real unsupported inventory enters the existing
                        // fallback, not an exact equipped oxygen source.
                        ScalarItemStacks.Stack bad=switch(scene){
                            case 0->helmet(scene,4,0);
                            case 1->new ScalarItemStacks.Stack(StockItemData.id("minecraft:turtle_helmet"),1,List.of());
                            case 2->helmet(scene,1,10000);
                            default->helmet(scene,1,0);
                        };
                        inv.inventory().setWorn(PlayerInventory.Equipment.HEAD,bad);
                        if(scene==3)inv.inventory().setMenuSlot(36,new ScalarItemStacks.Stack(StockItemData.id("minecraft:stick"),1,List.of()));
                        StockPlayerWaterTravelTest.pool(world,col,78,0,true);
                        movedViews.clear();sounds.clear();tracked.clear();var prior=player.snapshot();var cursor=random.snapshot();
                        vitals.tick(2,regen);
                        var refused=vitals.environmentTick(1,prior,level,inv,tracked::add,source);
                        check(!player.knownDryServerEmission()&&player.snapshot().position().equals(prior.position())&&
                                player.snapshot().physics().velocity().equals(prior.physics().velocity())&&random.snapshot().equals(cursor)&&
                                movedViews.isEmpty()&&sounds.isEmpty(),"unsupported gear refuses real body/cursor");
                        for(var p:refused)check(!gearPacket(p,attrId),"no invented gear packet");
                        controls++;
                        StockPlayerWaterTravelTest.pool(world,col,78,0,false);
                    }
                    level.leave(1);level.settleBetweenTicks();
                }
                check(store.original.loads==initialLoads,"no extra terrain loads");
            }
        }finally{StockInsideReadOrderTest.cleanup(root);}
        check(rows==4984&&coldCount==168&&splashes==14&&controls==4&&protectedTurns>0&&expiration>0&&draws>0&&preservedTurns>0&&retainedBoundary>0,
                "actual respiration owners "+protectedTurns+"/"+expiration+"/"+draws+"/"+preservedTurns+"/"+retainedBoundary);
        if(!emit)check(nativeRows.size()==rows,"all native rows");
        System.err.println(rows+" continuous native oxygen/body rows, "+draws+" chance draws, "+preservedTurns+" retained, "+retainedBoundary+" retained boundaries, "+protectedTurns+" protected, "+expiration+" removals, "+bubbles+" bubbles, "+full+" full, "+gearPackets+" actual gear packets, "+initialGearPackets+" dry equip, "+coldCount+" cold, "+views+" real views, "+issued+" UNKNOWN receipts, "+controls+" actual gear refusals");
    }
    private static boolean sameHead(ScalarItemStacks.Stack a,ScalarItemStacks.Stack b){
        if(a==null||b==null)return a==b;
        var items=ScalarItemStacks.builtin();
        return a.item()==b.item()&&a.count()==b.count()&&Objects.equals(items.effective(a,ScalarItemStacks.Component.DAMAGE),items.effective(b,ScalarItemStacks.Component.DAMAGE))&&
                Objects.equals(items.effective(a,ScalarItemStacks.Component.ENCHANTMENTS),items.effective(b,ScalarItemStacks.Component.ENCHANTMENTS));
    }
    private static void add(StockPlayVitals vitals,MobEffects.Kind kind,int duration,int amplifier){
        check(vitals.effects().chain().add(new MobEffects.Active(kind,duration,amplifier),null,vitals.effects()),"actual effect add");
    }
}
