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
import static calcite.runtime.StockPlayerAirTravelTest.*;

public final class StockPlayerDolphinsGraceTest {
    static final String DIM="minecraft:overworld";
    static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    static final int[] ROUTES={40,41,0,2,7,10,13,24,36,39,40,41,45,45,40,41,46,46,47,47};
    static Vec3 feet(int scene,int col){return new Vec3((ROUTES[scene]==45?9.25:8.5)-16*col,ROUTES[scene]==45?64.5:ROUTES[scene]==47?75.125:64,8.5);}
    static Vec3 initial(int scene){
        int route=ROUTES[scene];String dir=StockPlayerStaticGeometryTest.dir(route);
        boolean x=StockPlayerStaticGeometryTest.xAxis(dir),pos=StockPlayerStaticGeometryTest.forward(dir);double v=pos?.85:-.85;
        return new Vec3(route==45?0:x?v:.1,-.08,route==45?.9:x?.1:v);
    }
    static void route(LivePlayWorld world,int col,int scene,int turn)throws Exception{
        int start=-16*col,route=ROUTES[scene];boolean deep=scene%2!=0,wet=turn>=1&&(turn<=6||route>=46);
        int partial=StockPlayerStaticGeometryTest.partial(route<46?route:40,wet);int base=route==47?75:64;
        String dir=StockPlayerStaticGeometryTest.dir(route);boolean axis=StockPlayerStaticGeometryTest.xAxis(dir),forward=StockPlayerStaticGeometryTest.forward(dir);
        for(int z=0;z<16;z++)for(int y=base;y<=base+3;y++)for(int x=0;x<16;x++){
            int k=axis?x:z;
            int value=route<46&&y==64&&(turn>0||route==45)&&k==(forward?9:7)?partial:
                    wet&&(deep||y==base)&&x>=5&&x<=11&&z>=5&&z<=11?water(x>=8&&scene%3!=0?3:0):0;
            var at=new BlockPos(x+start,y,z);if(world.state(at).orElseThrow()!=value)check(world.replace(at,value,3).isPresent(),"actual held wet shape edit");
        }
        world.flush();check(world.stablePassiveSupport(),"actual settled wet shape terrain");
    }
    static final String[] MATERIALS={"leather","copper","chainmail","golden","iron","diamond","netherite"};
    static final int DEPTH=StockEnchantmentRegistry.builtin().index("minecraft:depth_strider"),RESP=StockEnchantmentRegistry.builtin().index("minecraft:respiration");
    static ScalarItemStacks.Stack boots(int scene,int enchantment,int amount,int damage){return gear("minecraft:"+MATERIALS[scene%7]+"_boots",enchantment,amount,damage);}
    static ScalarItemStacks.Stack helmet(int amount){return gear("minecraft:iron_helmet",RESP,amount,0);}
    static ScalarItemStacks.Stack gear(String key,int enchantment,int amount,int damage){
        var patch=new ArrayList<ScalarItemStacks.Change>();
        if(damage>0)patch.add(new ScalarItemStacks.Change(ScalarItemStacks.Component.DAMAGE,new ScalarItemStacks.NumberValue(damage)));
        if(amount>0)patch.add(new ScalarItemStacks.Change(ScalarItemStacks.Component.ENCHANTMENTS,new ScalarItemStacks.EnchantmentValue(enchantment,amount)));
        return new ScalarItemStacks.Stack(StockItemData.id(key),1,patch);
    }
    static String hex(byte[] packet){return HexFormat.of().formatHex(packet);}
    static int id(byte[] packet)throws Exception{return new PacketReader(packet).varInt();}
    static boolean aquaticPacket(byte[] packet,int attr)throws Exception{return id(packet)==attr&&PlayAttributePackets.read(packet).attributes().stream().anyMatch(a->a.networkId()==37||a.networkId()==28);}
    static boolean sameGear(ScalarItemStacks.Stack a,ScalarItemStacks.Stack b){
        if(a==null||b==null)return a==b;
        var items=ScalarItemStacks.builtin();
        return a.item()==b.item()&&a.count()==b.count()&&Objects.equals(items.effective(a,ScalarItemStacks.Component.DAMAGE),items.effective(b,ScalarItemStacks.Component.DAMAGE))&&Objects.equals(items.effective(a,ScalarItemStacks.Component.ENCHANTMENTS),items.effective(b,ScalarItemStacks.Component.ENCHANTMENTS));
    }
    static void addBreathing(StockPlayVitals vitals,MobEffects.Kind kind){check(vitals.effects().chain().add(new MobEffects.Active(kind,2,0),null,vitals.effects()),"actual stock effect owner");}
    static void grace(StockPlayVitals vitals,int duration,int amp){
        check(vitals.effects().chain().add(new MobEffects.Active(MobEffects.Kind.DOLPHINS_GRACE,duration,amp),null,vitals.effects()),"actual accepted stock aquatic effect");
    }
    static void changeGrace(StockPlayVitals vitals,int scene,int turn){
        switch(scene%4){
            case 0->{if(turn==1)grace(vitals,2,0);if(turn==3){grace(vitals,6,0);grace(vitals,2,1);}}
            case 1->{if(turn==1)grace(vitals,3,0);if(turn==4)grace(vitals,2,1);if(turn==6)grace(vitals,3,0);}
            case 2->{if(turn==1)grace(vitals,-1,0);if(turn==3)grace(vitals,2,3);}
            case 3->{if(turn==1)grace(vitals,1,2);if(turn==2)grace(vitals,601,0);}
        }
        vitals.flushEffects();
    }
    static String graceState(StockPlayVitals vitals){
        for(var e:vitals.effects().chain().effects())if(e.kind()==MobEffects.Kind.DOLPHINS_GRACE){
            var s=new StringBuilder().append(e.now().duration()).append(':').append(e.now().amplifier());
            for(var h:e.hidden())s.append(',').append(h.duration()).append(':').append(h.amplifier());
            return s.toString();
        }
        return "-";
    }
    static int water(int level){
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:water"),
                "properties",new CompoundTag(Map.of("level",new StringTag(Integer.toString(level)))))));
    }
    static final class Store implements TicketedStockChunks.Storage{
        final StockInsideReadOrderTest.Store original;
        Store(Path root,StockWorldGeneration gen)throws IOException{original=new StockInsideReadOrderTest.Store(root,gen);}
        public Optional<FreshStockLighting.Full> load(ChunkPos c)throws IOException{return original.load(c);}
        byte[] raw(ChunkPos c)throws IOException{return original.raw(c);}
        public void save(ChunkPos c,ChunkNbtDocument old,ChunkNbtDocument next,AtomicBoolean permit)throws IOException{
            try(var r=AnvilRegionFile.open(original.dir,c.regionX(),c.regionZ(),true)){
                check(permit.get()&&Arrays.equals(old.bytes(),ChunkNbtDocument.readFrom(r,c).orElseThrow().bytes()),"current physical water terrain");
                next.writeTo(r,AnvilCompression.DEFLATE,2);
            }
        }
        public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated g,AtomicBoolean permit){throw new AssertionError("no generation");}
    }
    static String soundRow(LiveBlockPublications.Packet packet,StockPlayerTravel.Step receipt)throws Exception{
        check(packet.except()==1&&packet.radius()==16,"real self-excluded player water sound");
        check(LiveBlockPublications.packetsFor(List.of(packet),1,(d,c,l)->true,(d,p,r)->true).isEmpty(),"no packet to self");
        var s=(PlaySoundPackets.At)PlaySoundPackets.decode(packet.body());
        check(s.holder().equals(new PlaySoundPackets.Registered(ScalarItemStacks.builtin().stockSoundId(receipt.sound()))),"actual stock player sound ID");
        return receipt.sound().substring("minecraft:".length())+","+s.source().ordinal()+","+
                Integer.toUnsignedString(Float.floatToRawIntBits(s.volume()))+","+Integer.toUnsignedString(Float.floatToRawIntBits(s.pitch()))+
                ","+s.position().eighthX()+","+s.position().eighthY()+","+s.position().eighthZ()+","+s.seed();
    }
    public static void main(String[] args)throws Exception{
        boolean emit=args.length>0;List<String> nativeRows=List.of();
        if(!emit)try(var in=Objects.requireNonNull(StockPlayerDolphinsGraceTest.class.getResourceAsStream("stock-player-dolphins-grace-source.tsv"))){
            nativeRows=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var root=Files.createTempDirectory("stock-player-dolphins-grace");var assets=Path.of(System.getenv("CALCITE_TEST_PLAY_ASSETS"));
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        check(StockPlayerRespiration.verify(registry)&&StockPlayerRespiration.verifyDepthStrider(registry),"actual authenticated aquatic registry definitions");
        if(emit){
            var data=registry.stockAquaticEnchantmentData();
            Files.write(Path.of("respiration.nbt"),NbtCodec.writeNetwork(data.get("minecraft:respiration")));
            Files.write(Path.of("depth-strider.nbt"),NbtCodec.writeNetwork(data.get("minecraft:depth_strider")));
        }
        int attrId=id(PlayAttributePackets.write(new PlayAttributePackets.Update(1,List.of(new PlayAttributePackets.Attribute(37,0,List.of())))));
        int removeId=id(PlayMobEffectPackets.write(new PlayMobEffectPackets.Remove(1,12)));
        int effectUpdateId=id(PlayMobEffectPackets.write(new PlayMobEffectPackets.Update(1,29,0,600,6)));
        int dataId=id(PlayEntityMetadata.write(new PlayEntityMetadata.Update(1,List.of(new PlayEntityMetadata.Field(1,new PlayEntityMetadata.IntegerField(1,300))))));
        int graceWet=0,graceDepth=0,graceNoBreath=0,graceExpired=0,graceUpdates=0,graceDry=0;
        int depthGround=0,depthAir=0,depthTurns=0,combinedDraws=0,protectedTurns=0,gearPackets=0,initialGearPackets=0,removals=0,flat=0,free=0;
        int rows=0,splashes=0,swims=0,views=0,issued=0,underwater=0,wetSteps=0,drySteps=0,landings=0,lifts=0,exits=0,airRecovery=0,
                dryEntryParticles=0,wetExitSuppressed=0,shortExits=0,activeEntries=0,controls=0;
        try{
            var store=new Store(root.resolve("terrain"),gen(assets));
            var shapes=MovementShapeCatalog.builtin();
            try(var level=new TicketedStockLevel(4,1,store,store.original.gen,new StockInsideReadOrderTest.Immediate(),true,
                    StockInsideReadOrderTest.TICKS,()->0L,StockInsideReadOrderTest.BOUNDS);var hold=level.holdSpawn(new ChunkPos(0,0))){
                var cols=new ArrayList<ChunkPos>();
                for(int x=-2;x<=1;x++)for(int z=-1;z<=1;z++)cols.add(new ChunkPos(x,z));
                level.restoreTickets(cols.stream().map(c->new TicketSavedData.Restored(c,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))).toList());
                for(var c:cols)StockLocalBlockCommandOwnerTest.load(level,c);
                level.promoteWaitingBodies();level.settleBetweenTicks();level.bindStockPlayerRain(()->false,(p,r)->false);
                var world=new LivePlayWorld(level,true,e->{});
                var fluids=new LiveFluidWorld(world,shapes,new LiveFluidWorld.Effects(){
                    public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                    public void event(BlockPos p,int id,int v){throw new AssertionError();}
                    public void sound(BlockPos p,String key){throw new AssertionError();}
                    public void blockChanged(BlockPos p){throw new AssertionError();}
                },new Random(0),1,2,false,true,true);
                var cells=new LiveFluidCurrents(world,fluids);
                var disk=new ItemEntityAnvil(root.resolve("entities"));
                for(var c:cols)disk.initializeIfAbsent(c,List.of(),0,()->{});
                var items=new LiveItemEntities(new LiveItemPhysics(level,shapes,-64,320),disk,
                        ()->{throw new AssertionError("no actor admission");},()->{throw new AssertionError("no actor UUID");});
                for(var c:cols)items.activate(c);
                var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
                int loads=store.original.loads;
                int particles=0,shapeParticles=0,wetLifts=0,wetLandings=0,wetCollisions=0;
                for(int scene=0;scene<ROUTES.length;scene++)for(int col=0;col<2;col++){
                    boolean deep=scene%2!=0;
                    route(world,col,scene,0);
                    var at=feet(scene,col);
                    var nbt=StockPlayerGroundTravelTest.saved(initial(scene),ROUTES[scene]!=47);
                    float pitch=deep?scene%3==0?30:-20:0;
                    var geometry=new LiveMovementGeometry(level::block,shapes,BlockRaycast.Border.widest(),-64,320);
                    var player=SavedPlayerPosition.stockJoinMotion(new MovementCollisionWorld(geometry),at,new AuthoritativeMovement.Angles(0,pitch),nbt);
                    var vitals=new StockPlayVitals(nbt);var inv=emptyInventory();vitals.bindStockRespiration(registry);
                    boolean combined=scene%4==1;
                    var helmetSlot=PlayerInventory.Equipment.HEAD;var bootSlot=PlayerInventory.Equipment.FEET;
                    inv.inventory().setWorn(bootSlot,scene%2==0?boots(scene,DEPTH,scene%3+1,0):null);
                    inv.inventory().setWorn(helmetSlot,combined?helmet(2):null);
                    var effectPackets=new ArrayList<byte[]>();vitals.bindEffects(1,effectPackets::add,inv::equipment);
                    int priorOxygen=combined?2:0;
                    var random=new StockPlayerRandom(StockPlayerRandom.construct(scene*2L+col).state());
                    var binding=new PlayMotionBinding(player,()->AuthoritativeMovement.Rules.DEFAULT,()->true);
                    var commands=new LiveGliding(inv,vitals,()->null,1);
                    binding.receive(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
                    binding.beginOwnerTick();
                    level.enter(1,player.snapshot());level.settleBetweenTicks();
                    var movedViews=new ArrayList<AuthoritativeMovement.Snapshot>();var output=new LiveBlockPublications();
                    var seeds=output.soundSeeds(DIM);var receipts=new ArrayList<StockPlayerTravel.Step>();
                    var splashCursor=new StockPlayerRandom[]{null};
                    var source=new StockPlayerTravel.Source(player,level,items,BlockRaycast.Border.widest(),p->{
                        check(level.ownsLocalRelativeStart(1,p),"real current view");
                        random.snapshot(); // body cursor already returned
                        movedViews.add(p);
                    },step->{
                        check(player.snapshot().position().equals(step.at()),"sound at actual source cut");
                        if(step.sound().contains("splash")){
                            check(movedViews.isEmpty(),"base splash before temporary view");
                            check(splashCursor[0]!=null&&random.snapshot().equals(splashCursor[0].snapshot()),
                                    "actual prior-dry particle cursor consumed before base SPLASH");
                        }
                        else check(step.sound().equals("minecraft:entity.player.swim")||step.sound().equals("minecraft:block.stone.step"),"ordinary wet/dry sound");
                        receipts.add(step);output.stockPlayerTravelSound(DIM,step.at(),step.entity(),step.sound(),step.volume(),step.pitch(),seeds.getAsLong());
                    },random,cells,6);
                    var tracked=new ArrayList<byte[]>();
                    var drySeed=random.snapshot();vitals.tick(2,false);
                    var dry=vitals.environmentTick(1,player.snapshot(),level,inv,tracked::add,source);
                    String initialGear="-";
                    for(var p:dry)if(aquaticPacket(p,attrId)){check(initialGear.equals("-"),"one initial aquatic packet");initialGear=hex(p);initialGearPackets++;}
                    check(tracked.size()==(initialGear.equals("-")?0:1)&&random.snapshot().equals(drySeed)&&player.snapshot().position().equals(at)&&
                            player.knownDryServerEmission(),"actual completed prior dry body");
                    level.settleBetweenTicks();level.ageTickets(true);level.ageTickets(true);
                    var physical=new HashMap<ChunkPos,byte[]>();for(var c:cols)physical.put(c,store.raw(c));
                    int priorFlags=0,priorPose=0;
                    boolean previousWet=false,active=false;
                    for(int turn=1;turn<=8;turn++){
                        boolean wet=turn<=6||ROUTES[scene]>=46;
                        boolean exiting=!wet&&previousWet;
                        if(wet!=previousWet){
                            route(world,col,scene,turn);
                            for(var c:cols)physical.put(c,store.raw(c));
                        }
                        if(turn==1)inv.inventory().setWorn(bootSlot,boots(scene,DEPTH,scene%3+1,0));
                        if(turn==3){inv.inventory().setWorn(bootSlot,boots(scene,DEPTH,(scene+1)%3+1,0));if(combined)inv.inventory().setWorn(helmetSlot,helmet(1));}
                        if(turn==4){inv.inventory().setWorn(bootSlot,null);if(combined)inv.inventory().setWorn(helmetSlot,null);}
                        if(turn==5){inv.inventory().setWorn(bootSlot,boots(scene,DEPTH,3,0));if(combined)inv.inventory().setWorn(helmetSlot,helmet(3));}
                        if(turn==6)inv.inventory().setWorn(bootSlot,boots(scene,DEPTH,3,5));
                        if(turn==7){inv.inventory().setWorn(bootSlot,null);if(combined)inv.inventory().setWorn(helmetSlot,null);}
                        if(combined&&(turn==2||turn==5)){addBreathing(vitals,turn==2?MobEffects.Kind.WATER_BREATHING:MobEffects.Kind.CONDUIT_POWER);vitals.flushEffects();}
                        changeGrace(vitals,scene,turn);
                        effectPackets.clear();tracked.clear();
                        int bootLevel=StockEnchantments.level(inv.inventory().worn(bootSlot),"minecraft:depth_strider");
                        float efficiency=bootLevel==0?0F:.33333334F+.33333334F*(bootLevel-1);
                        boolean breathes=vitals.effects().chain().has(MobEffects.Kind.WATER_BREATHING)||vitals.effects().chain().has(MobEffects.Kind.CONDUIT_POWER);
                        boolean graceBefore=vitals.effects().chain().has(MobEffects.Kind.DOLPHINS_GRACE);
                        boolean start=scene%3!=0&&(turn==1||turn==5);
                        boolean stop=scene%3!=0&&(turn==4||turn==8);
                        boolean attr=start||stop;
                        if(start)active=true;if(stop)active=false;
                        if(attr)commands.command(new PacketWriter().varInt(LiveGliding.COMMAND).varInt(1).varInt(active?1:2).varInt(0).toByteArray(),
                                binding,level,packet->{throw new AssertionError("settled owner sends dirty presentation");});
                        var support=player.snapshot().physics().supportingBlock();
                        var below=new BlockPos(support==null?(int)Math.floor(at.x()):support.x(),(int)Math.floor(at.y()-(double).2F),support==null?(int)Math.floor(at.z()):support.z());
                        int state=world.state(below).orElseThrow();
                        boolean particle=active&&!previousWet&&state!=0&&!StockPlayerWaterTravel.water(state);
                        if(particle){particles++;if(REG.blockType(state)!=REG.blockTypeId("minecraft:stone"))shapeParticles++;}
                        if(wet&&!previousWet&&active){activeEntries++;if(particle)dryEntryParticles++;}
                        if(exiting&&active)wetExitSuppressed++;
                        movedViews.clear();receipts.clear();level.clearResidentReadSlots();var before=player.snapshot();int oldAir=vitals.status().air();
                        splashCursor[0]=null;
                        if(wet&&!previousWet){
                            var expected=new StockPlayerRandom(random.snapshot());
                            if(particle){expected.nextDouble();expected.nextDouble();}
                            expected.nextFloat();expected.nextFloat();
                            for(int i=0,n=(int)Math.ceil(1F+before.profile().body().pose().width(1F)*20F)*5;i<n;i++)expected.nextDouble();
                            splashCursor[0]=expected;
                        }
                        boolean defer=vitals.canDeferStockBreathing(2,false,inv,before);
                        check(defer==(breathes||graceBefore),"actual passive aquatic base retained");
                        var ownerPackets=new ArrayList<byte[]>();vitals.tick(2,false,false,defer).ifPresent(ownerPackets::add);
                        // Independently sample the actual current eye cut, not a synthetic effect input.
                        double eye=at.y()+before.profile().body().pose().eyeHeight(1F);
                        var eyeSource=FluidCurrents.at(cells,before.box(),false,new FluidCurrents.Eyes((int)Math.floor(at.x()),eye,(int)Math.floor(at.z())));
                        boolean drew=eyeSource.waterEyes()&&!breathes&&priorOxygen>0;
                        var packets=vitals.environmentTick(1,before,level,inv,tracked::add,source);
                        check(ownerPackets.isEmpty(),"ordinary health remains settled");
                        boolean graceAfter=vitals.effects().chain().has(MobEffects.Kind.DOLPHINS_GRACE);
                        if(graceAfter&&wet){graceWet++;if(efficiency>0F)graceDepth++;if(!breathes&&eyeSource.waterEyes())graceNoBreath++;}
                        if(graceAfter&&!wet)graceDry++;
                        if(graceBefore&&!graceAfter)graceExpired++;
                        if(drew)combinedDraws++;
                        if(breathes&&eyeSource.waterEyes())protectedTurns++;
                        if(wet&&efficiency>0F){depthTurns++;if(before.physics().onGround())depthGround++;else depthAir++;}
                        if(wet&&ROUTES[scene]==46)flat++;
                        if(wet&&ROUTES[scene]==47)free++;
                        var notices=new ArrayList<String>();
                        for(var p:effectPackets){if(id(p)==removeId){notices.add(hex(p));removals++;}
                            else if(id(p)==effectUpdateId){notices.add(hex(p));graceUpdates++;}
                            else check(id(p)==dataId,"ordinary effect metadata only");}
                        String gearPacket="-";
                        for(var p:packets)if(aquaticPacket(p,attrId)){check(gearPacket.equals("-"),"one settled aquatic modifier update");gearPacket=hex(p);gearPackets++;}
                        check(tracked.size()==(gearPacket.equals("-")?0:1),"only tracked aquatic packet");
                        var after=player.snapshot();var v=after.physics().velocity();
                        check(player.knownDryServerEmission()&&after.position().equals(at)&&
                                fire(vitals)==-20&&vitals.fallDistance()==3.25&&vitals.health()==20,"actual wet shape body returned "+scene+" "+col+" "+turn+" before="+before.physics()+" after="+after.physics()+" known="+player.knownDryServerEmission());
                        check(after.firstGood().equals(before.firstGood())&&after.lastGood().equals(before.lastGood())&&after.movePackets()==before.movePackets()
                                &&after.knownMovement().equals(before.knownMovement())&&!after.awaitingTeleport(),"no client authority change");
                        var pose=after.profile().body().pose();
                        int flags=(active?8:0)|(pose==PlayerPose.SWIMMING?16:0);
                        if(!before.physics().onGround()&&after.physics().onGround()){
                            landings++;if(wet)wetLandings++;
                        }

                        if(before.physics().onGround()&&!after.physics().onGround())lifts++;
                        if(wet&&after.physics().horizontalCollision())wetCollisions++;
                        if(exiting){
                            exits++;if(vitals.status().air()>oldAir)airRecovery++;
                            if(before.profile().body().pose()==PlayerPose.SWIMMING){
                                shortExits++;
                                check(after.profile().body().pose()==PlayerPose.STANDING&&!player.stockSwimPose(),"actual short wet body exits into ordinary standing");
                                if(!movedViews.isEmpty())check(movedViews.getFirst().profile().body().pose()==PlayerPose.SWIMMING,
                                        "actual old swim dimensions retained through temporary dry body");
                            }
                        }
                        boolean airChanged=vitals.status().air()!=oldAir,changedFlags=flags!=priorFlags,changedPose=pose.wireId()!=priorPose;
                        if(airChanged)underwater++;
                        boolean metadata=airChanged||changedFlags||changedPose;
                        check(packets.size()==(metadata?1:0)+(attr?1:0)+(gearPacket.equals("-")?0:1),"exact dirty presentation ordering "+scene+"/"+turn);
                        if(metadata){
                            var fields=new ArrayList<PlayEntityMetadata.Field>();
                            if(changedFlags)fields.add(new PlayEntityMetadata.Field(0,new PlayEntityMetadata.Tiny((byte)flags)));
                            if(airChanged)fields.add(new PlayEntityMetadata.Field(1,new PlayEntityMetadata.IntegerField(1,vitals.status().air())));
                            if(changedPose)fields.add(new PlayEntityMetadata.Field(6,new PlayEntityMetadata.IntegerField(20,pose.wireId())));
                            check(Arrays.equals(packets.getFirst(),PlayEntityMetadata.write(new PlayEntityMetadata.Update(1,fields))),"native flags/air/pose presentation");
                        }
                        if(attr){
                            var modifiers=active?List.of(new PlayAttributePackets.Modifier("minecraft:sprinting",(double).3F,PlayAttributePackets.Operation.ADD_MULTIPLIED_TOTAL)):
                                    List.<PlayAttributePackets.Modifier>of();
                            var attrs=new PlayAttributePackets.Attribute(26,(double).1F,modifiers);
                            check(Arrays.equals(packets.get(metadata?1:0),PlayAttributePackets.write(new PlayAttributePackets.Update(1,List.of(attrs)))),"real sprint attribute packet");
                        }
                        priorFlags=flags;priorPose=pose.wireId();
                        var temp=at;
                        if(!movedViews.isEmpty()){
                            check(movedViews.size()==2&&movedViews.getLast().equals(after),"one body and snap");
                            temp=movedViews.getFirst().position();views+=2;
                            if(wet&&temp.y()>at.y())wetLifts++;
                        }
                        var sounds=output.drain();check(sounds.size()==receipts.size()&&sounds.size()<=3,"actual registered sound owner receipts");
                        String splash="-";var emitted=new ArrayList<String>();boolean stoneStep=false;
                        for(int i=0;i<sounds.size();i++){
                            String sound=soundRow(sounds.get(i),receipts.get(i));
                            if(receipts.get(i).sound().contains("splash")){splash=sound;splashes++;}
                            else{
                                emitted.add(sound);
                                if(receipts.get(i).sound().contains("stone.step"))stoneStep=true;else swims++;
                            }
                        }
                        String steps=emitted.isEmpty()?"-":(stoneStep?"minecraft:step":"minecraft:swim")+","+String.join(";",emitted);
                        if(stoneStep){if(!wet){drySteps++;check(emitted.size()==1,"dry step");}
                            else{wetSteps++;check(emitted.size()==2&&emitted.getFirst().startsWith("entity.player.swim"),"native wet STEP order");}}
                        var phys=after.physics();
                        String row=scene+"\t"+col+"\t"+turn+"\t"+bits(temp.x())+"\t"+bits(temp.y())+"\t"+bits(temp.z())+"\t"+
                                bits(v.x())+"\t"+bits(v.y())+"\t"+bits(v.z())+"\t"+vitals.status().air()+"\t"+random.snapshot().seed()+
                                "\t"+flags+"\t"+pose.wireId()+"\t"+particle+"\t"+
                                (player.stockSprintSeen()?bits(vitals.movementSpeed(inv.equipment())):"-")+"\t"+bits(vitals.fallDistance())+"\t"+phys.onGround()+"\t"+
                                phys.horizontalCollision()+"\t"+phys.verticalCollision()+"\t"+phys.verticalBelow()+"\t"+StockPlayerGroundTravelTest.bs(phys.supportingBlock())+
                                "\t"+splash+"\t"+steps+"\t"+pattern(level)+"\t"+pending(level)+"\t"+priorOxygen+"\t"+
                                Integer.toUnsignedString(Float.floatToRawIntBits(efficiency))+"\t"+before.physics().onGround()+"\t"+breathes+"\t"+drew+"\t"+
                                String.join(",",notices)+"\t"+gearPacket+"\t"+(turn==1?initialGear:"-")+"\t"+graceBefore+"\t"+graceAfter+"\t"+graceState(vitals);
                        if(emit)System.out.println(row);else check(row.equals(nativeRows.get(rows)),"native water row "+rows+"\n"+row+"\n"+nativeRows.get(rows));
                        var fields=new LinkedHashMap<>(PlayerSaveFiles.withPose(vitals.snapshot(),DIM,new SavedPlayerPosition.Position(at.x(),at.y(),at.z()),
                                new SavedPlayerPosition.Rotation(0,0)).children());fields.put("Motion",vec(v.x(),v.y(),v.z()));fields.put("OnGround",new ByteTag((byte)(phys.onGround()?1:0)));
                        var uid=new UUID(3056,rows);files.save(uid,StockPlayerSlots.write(new CompoundTag(fields),inv.inventory(),inv.selected()));
                        var cold=PlayerSaveFiles.readOnly(root.resolve("players/data")).load(uid).orElseThrow().data();
                        var coldBody=SavedPlayerPosition.stockJoinMotion(new MovementCollisionWorld(new LiveMovementGeometry(level::block,shapes,
                                BlockRaycast.Border.widest(),-64,320)),at,new AuthoritativeMovement.Angles(0,0),cold);
                        var restored=StockPlayerSlots.restore(cold);
                        check(sameGear(restored.worn(bootSlot),inv.inventory().worn(bootSlot))&&sameGear(restored.worn(helmetSlot),inv.inventory().worn(helmetSlot))&&!cold.children().containsKey("attributes"),"actual cold aquatic gear, no transient modifier");
                        var coldVitals=new StockPlayVitals(cold);
                        check(coldVitals.effects().chain().effects().equals(vitals.effects().chain().effects()),"actual persisted native effect duration/hidden chain");
                        check(coldBody.snapshot().physics().velocity().equals(new Vec3(v.x()==0?0:v.x(),v.y()==0?0:v.y(),v.z()==0?0:v.z()))&&
                                cold.children().get("Motion").equals(vec(v.x(),v.y(),v.z()))&&coldVitals.status().air()==vitals.status().air()
                                &&coldBody.snapshot().physics().onGround()==phys.onGround()
                                &&coldVitals.fallDistance()==3.25&&fire(coldVitals)==-20
                                &&coldBody.snapshot().profile().body().pose()==PlayerPose.STANDING&&!coldBody.stockSprintSeen()
                                &&!coldBody.stockSwimPose(),"actual cold source state; transient sprint/pose not invented from save");
                        var asks=level.pendingResidentReadRows();level.settleBetweenTicks();
                        for(var r:asks){check(level.hasReadTicket(ChunkPos.unpack(r.key()),r.level()),"actual native UNKNOWN");issued++;}
                        level.ageTickets(true);level.ageTickets(true);for(var r:asks)check(!level.hasReadTicket(ChunkPos.unpack(r.key()),r.level()),"UNKNOWN expires");
                        player.beginServerTick();previousWet=wet;priorOxygen=StockEnchantments.level(inv.inventory().worn(helmetSlot),"minecraft:respiration");rows++;
                    }
                    level.leave(1);level.settleBetweenTicks();
                    for(var c:cols)check(Arrays.equals(physical.get(c),store.raw(c)),"held water terrain unchanged during source travel");
                    route(world,col,0,0);if(ROUTES[scene]==47)route(world,col,scene,0);
                }
                System.err.println("particles="+particles+" shapeParticles="+shapeParticles+" wetLifts="+wetLifts+" wetLandings="+wetLandings+" wetCollisions="+wetCollisions);
                check(particles>0&&shapeParticles>0&&wetLifts>0&&wetCollisions>0,"actual wet shape source coverage");
                for(int guard=0;guard<3;guard++){
                    int scene=16;route(world,0,scene,0);var at=feet(scene,0);
                    var nbt=StockPlayerGroundTravelTest.saved(initial(scene),true);
                    var player=body(level,at,nbt);var vitals=new StockPlayVitals(nbt);var inv=emptyInventory();
                    vitals.bindStockRespiration(registry);
                    var random=new StockPlayerRandom(StockPlayerRandom.construct(99+guard).state());
                    level.enter(1,player.snapshot());level.settleBetweenTicks();
                    var source=new StockPlayerTravel.Source(player,level,items,BlockRaycast.Border.widest(),ignored->{},step->{throw new AssertionError("unproved gear sound");},random,cells,6);
                    vitals.environmentTick(1,player.snapshot(),level,inv,ignored->{},source);level.settleBetweenTicks();
                    check(player.knownDryServerEmission(),"actual prior dry owner");
                    var bad=switch(guard){
                        case 0->boots(scene,DEPTH,4,0);
                        case 1->boots(scene,DEPTH,3,10000);
                        default->boots(scene,StockEnchantmentRegistry.builtin().index("minecraft:frost_walker"),1,0);
                    };
                    inv.inventory().setWorn(PlayerInventory.Equipment.FEET,bad);
                    player.beginServerTick();route(world,0,scene,1);
                    var prior=player.snapshot();var cursor=random.snapshot();
                    var refused=vitals.environmentTick(1,prior,level,inv,trackedPacket->{throw new AssertionError("no unproved gear packet");},source);
                    check(!player.knownDryServerEmission()&&player.snapshot().position().equals(prior.position())&&player.snapshot().physics().velocity().equals(prior.physics().velocity())&&random.snapshot().equals(cursor),"actual unsupported feet refuse body");
                    for(var packet:refused)check(!aquaticPacket(packet,attrId),"no unproved aquatic update");
                    controls++;level.leave(1);level.settleBetweenTicks();route(world,0,scene,0);
                }
                check(store.original.loads==loads,"no extra terrain loads");
            }
        }finally{StockInsideReadOrderTest.cleanup(root);}
        check(graceWet>0&&graceDepth>0&&graceNoBreath>0&&graceExpired>0&&graceUpdates>0&&graceDry>0,"actual grace cadence");
        System.err.println("grace wet="+graceWet+" with depth="+graceDepth+" unprotected eyes="+graceNoBreath+" dry="+graceDry+" expiry="+graceExpired+" updates="+graceUpdates);
        check(rows==320&&controls==3&&depthGround>0&&depthAir>0&&combinedDraws>0&&protectedTurns>0&&removals>0&&flat>0&&free>0,
                "actual aquatic source coverage "+rows+"/"+depthGround+"/"+depthAir+"/"+combinedDraws+"/"+protectedTurns);
        if(!emit)check(nativeRows.size()==rows,"all native rows");
        System.err.println(rows+" actual native rows, "+depthTurns+" Depth Strider wet turns ("+depthGround+" ground / "+depthAir+" off), "+flat+" flat and "+free+" free-water turns, "+combinedDraws+" oxygen draws, "+protectedTurns+" effect protected, "+removals+" removals, "+gearPackets+" changed aquatic packets, "+initialGearPackets+" dry equip, "+swims+" SWIM, "+wetSteps+" wet STEP, "+views+" views, "+issued+" UNKNOWN, "+controls+" gear refusals");
    }
}
