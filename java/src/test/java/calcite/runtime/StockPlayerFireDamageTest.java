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

public final class StockPlayerFireDamageTest {
    private static final String DIM="minecraft:overworld";
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final LivePlayerEnvironment.Rules ACTIVE=new LivePlayerEnvironment.Rules(true,true,true);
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
        var fields=new LinkedHashMap<String,Tag>(Map.of("Fire",new ShortTag((short)-5),"fall_distance",new DoubleTag(3.25),
                "Motion",vec(scene%2==0?.1:-.1,-.002,0)));
        if(scene!=0)fields.put("active_effects",new ListTag(10,List.of(new MobEffects.Active(MobEffects.Kind.FIRE_RESISTANCE,scene==1?3:scene==2?1:-1,0).saved())));
        return new CompoundTag(fields);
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
    static boolean wet(int turn){return turn<=10||turn==12||turn==13;}
    static String hex(byte[] p){return HexFormat.of().formatHex(p);}
    static int id(byte[] p)throws Exception{return new PacketReader(p).varInt();}
    static String fb(float f){return Integer.toUnsignedString(Float.floatToRawIntBits(f));}
    static String effectState(StockPlayVitals v){
        for(var e:v.effects().chain().effects())if(e.kind()==MobEffects.Kind.FIRE_RESISTANCE){
            var s=new StringBuilder().append(e.now().duration()).append(':').append(e.now().amplifier());
            for(var h:e.hidden())s.append(',').append(h.duration()).append(':').append(h.amplifier());
            return s.toString();
        }
        return "-";
    }
    static String soundRow(LiveBlockPublications.Packet p,StockPlayerTravel.Step step)throws Exception{
        check(p.except()==(step.includeSelf()?-1:1),"actual native self audience");
        var q=(PlaySoundPackets.At)PlaySoundPackets.decode(p.body());
        check(q.holder().equals(new PlaySoundPackets.Registered(ScalarItemStacks.builtin().stockSoundId(step.sound()))),"actual registered fire sounds");
        return step.sound().substring("minecraft:".length())+","+q.source().ordinal()+","+fb(q.volume())+","+fb(q.pitch())+","+
                q.position().eighthX()+","+q.position().eighthY()+","+q.position().eighthZ()+","+q.seed()+","+step.includeSelf();
    }
    public static void main(String[] args)throws Exception{
        boolean emit=args.length>0;List<String> nativeRows=List.of();
        if(!emit)try(var in=Objects.requireNonNull(StockPlayerFireDamageTest.class.getResourceAsStream("stock-player-fire-damage-source.tsv"))){
            nativeRows=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var root=Files.createTempDirectory("stock-player-fire-damage");var assets=Path.of(System.getenv("CALCITE_TEST_PLAY_ASSETS"));
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var catalogue=StockAdvancementCatalog.load(assets.resolve("server-26.4.1.jar"),registry);
        var facts=StockPlayerFireDamage.verify(registry);
        check(facts!=null&&catalogue.quietStockLavaEntry()&&catalogue.quietStockFireHurt(),"actual pinned damage and criterion definitions");
        int damageId=id(new PlayCombatPackets.Damage(1,facts.lava().id(),OptionalInt.empty(),OptionalInt.empty(),Optional.empty()).encode());
        int velocityId=id(PlayEntityPackets.write(new PlayEntityPackets.Velocity(1,false,new PackedVelocity.Vec(0,0,0))));
        int dataId=id(PlayEntityMetadata.write(new PlayEntityMetadata.Update(1,List.of(new PlayEntityMetadata.Field(0,new PlayEntityMetadata.Tiny((byte)1))))));
        int healthId=id(new StockPlayVitals(null).healthPacket());
        int updateId=id(PlayMobEffectPackets.write(new PlayMobEffectPackets.Update(1,MobEffects.Kind.FIRE_RESISTANCE.id(),0,600,6)));
        int removeId=id(PlayMobEffectPackets.write(new PlayMobEffectPackets.Remove(1,MobEffects.Kind.FIRE_RESISTANCE.id())));
        int rows=0,views=0,fullLava=0,fullBase=0,excess=0,ignored=0,immune=0,burn=0,updates=0,removals=0,issued=0,controls=0;
        try{
            var store=new StockPlayerDepthStriderTest.Store(root.resolve("terrain"),gen(assets));
            try(var level=new TicketedStockLevel(4,1,store,store.original.gen,new StockInsideReadOrderTest.Immediate(),true,
                    StockInsideReadOrderTest.TICKS,()->0L,StockInsideReadOrderTest.BOUNDS);var hold=level.holdSpawn(new ChunkPos(0,0))){
                var cols=new ArrayList<ChunkPos>();for(int x=-2;x<=1;x++)for(int z=-1;z<=1;z++)cols.add(new ChunkPos(x,z));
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
                for(int scene=0;scene<4;scene++)for(int col=0;col<2;col++){
                    var cells=scene%2==0?slow:fast;
                    route(world,scene,col,true);var at=feet(scene,col);var nbt=saved(scene);
                    var initial=new UUID(415,scene*2+col);
                    saves.save(initial,PlayerSaveFiles.withPose(nbt,DIM,new SavedPlayerPosition.Position(at.x(),at.y(),at.z()),new SavedPlayerPosition.Rotation(0,0)));
                    nbt=PlayerSaveFiles.readOnly(root.resolve("players/data")).load(initial).orElseThrow().data();
                    var player=body(level,at,nbt);var vitals=new StockPlayVitals(nbt,ACTIVE);var inv=emptyInventory();
                    var stats=new PlayerStatistics(false);inv.bindStatistics(stats);
                    vitals.bindStockRespiration(registry);vitals.bindStockFireDamage(facts);
                    var effectPackets=new ArrayList<byte[]>();vitals.bindEffects(1,effectPackets::add,inv::equipment);vitals.flushEffects();
                    var random=new StockPlayerRandom(StockPlayerRandom.construct(scene*2L+col).state());
                    level.enter(1,player.snapshot());level.settleBetweenTicks();
                    var moved=new ArrayList<AuthoritativeMovement.Snapshot>();var steps=new ArrayList<StockPlayerTravel.Step>();
                    var publications=new LiveBlockPublications();var seeds=publications.soundSeeds(DIM);var tracked=new ArrayList<byte[]>();
                    var source=new StockPlayerTravel.Source(player,level,items,BlockRaycast.Border.widest(),p->{
                        check(level.ownsLocalRelativeStart(1,p),"actual returned body view");random.snapshot();moved.add(p);
                    },step->{
                        check(step.at().equals(player.snapshot().position()),"actual fire sound source cut");
                        steps.add(step);publications.stockPlayerTravelSound(DIM,step.at(),step.entity(),step.sound(),step.volume(),step.pitch(),seeds.getAsLong(),step.includeSelf());
                    },random,cells,6);
                    boolean previousWet=true;
                    var physical=new HashMap<ChunkPos,byte[]>();for(var c:cols)physical.put(c,store.raw(c));
                    for(int turn=1;turn<=15;turn++){
                        boolean wet=wet(turn);
                        if(wet!=previousWet){route(world,scene,col,wet);for(var c:cols)physical.put(c,store.raw(c));}
                        if(scene==1&&turn==11)check(vitals.effects().chain().add(new MobEffects.Active(MobEffects.Kind.FIRE_RESISTANCE,1,0),null,vitals.effects()),"actual last dose");
                        if(scene==3&&turn==4)check(vitals.effects().chain().add(new MobEffects.Active(MobEffects.Kind.FIRE_RESISTANCE,2,1),null,vitals.effects()),"actual hidden effect promotion");
                        vitals.flushEffects();effectPackets.clear();
                        var before=player.snapshot();int initialFire=fire(vitals);float oldHealth=vitals.health();var seed=random.snapshot();
                        boolean pre=vitals.effects().chain().has(MobEffects.Kind.FIRE_RESISTANCE);
                        moved.clear();steps.clear();tracked.clear();level.clearResidentReadSlots();
                        check(vitals.canDeferStockLava(2,false,inv,before,level,true),"actual deferred active fire owner "+scene+"/"+turn);
                        check(vitals.tick(2,false,false,false,true).isEmpty(),"native deferred food");
                        var packets=vitals.environmentTick(1,before,level,inv,tracked::add,source);
                        var after=player.snapshot();var velocity=after.physics().velocity();var status=vitals.status();
                        boolean post=vitals.effects().chain().has(MobEffects.Kind.FIRE_RESISTANCE);
                        boolean due=!wet&&initialFire>0&&initialFire%20==0;
                        check(player.knownDryServerEmission()&&after.position().equals(at)&&!after.physics().onGround()&&vitals.health()>0
                                &&vitals.fallDistance()==3.25&&status.air()==300,"actual continuous active held body "+scene+"/"+turn);
                        check(after.firstGood().equals(before.firstGood())&&after.lastGood().equals(before.lastGood())&&after.profile().equals(before.profile())
                                &&after.movePackets()==before.movePackets()&&after.knownMovement().equals(before.knownMovement()),"unchanged client movement authority");
                        String damage="-",metadata="-",health="-",sync="-";var ordered=new ArrayList<String>();var expectedTracked=new ArrayList<byte[]>();
                        for(var p:packets){
                            int id=id(p);
                            if(id==damageId){check(damage.equals("-"),"one damage packet");damage=hex(p);ordered.add("D");expectedTracked.add(p);}
                            else if(id==velocityId){check(sync.equals("-"),"one settled velocity feedback");sync=hex(p);ordered.add("V");expectedTracked.add(p);}
                            else if(id==healthId){check(health.equals("-"),"one health packet");health=hex(p);ordered.add("H");}
                            else if(id==dataId){check(metadata.equals("-"),"one dirty data packet");metadata=hex(p);ordered.add("M");}
                            else throw new AssertionError("unproved hurt packet "+id);
                        }
                        check(tracked.size()==expectedTracked.size(),"exact tracked damage/velocity count");
                        for(int i=0;i<tracked.size();i++)check(Arrays.equals(tracked.get(i),expectedTracked.get(i)),"exact tracked identity");
                        boolean full=!damage.equals("-");
                        if(full){check(!sync.equals("-")&&Arrays.equals(java.util.HexFormat.of().parseHex(sync),PlayEntityPackets.write(new PlayEntityPackets.Velocity(1,false,new PackedVelocity.Vec(velocity.x(),velocity.y(),velocity.z())))),"actual settled velocity feedback");
                            if(wet)fullLava++;else fullBase++;
                        }else check(sync.equals("-"),"no velocity without native full hit");
                        if(vitals.health()<oldHealth&&!full)excess++;
                        if((wet||due)&&vitals.health()==oldHealth){if(wet?post:pre)immune++;else ignored++;}
                        var temp=at;
                        if(!moved.isEmpty()){check(moved.size()==2&&moved.getLast().equals(after),"actual temporary/snap view");temp=moved.getFirst().position();views+=2;}
                        var sounds=publications.drain();check(sounds.size()==steps.size(),"actual registered fire sound delivery");
                        var sr=new ArrayList<String>();
                        for(int i=0;i<sounds.size();i++){
                            var step=steps.get(i);sr.add(soundRow(sounds.get(i),step));
                            if(step.sound().equals("minecraft:entity.generic.burn"))burn++;
                        }
                        if(wet&&vitals.health()<oldHealth){
                            var expected=new StockPlayerRandom(seed);expected.nextFloat();
                            check(random.snapshot().equals(expected.snapshot()),"actual once-per-accepted private burn float");
                        }else check(random.snapshot().equals(seed),"no private draw from ignored, immune, or base fire");
                        var notices=new ArrayList<String>();
                        for(var p:effectPackets){
                            if(id(p)==removeId){removals++;notices.add(hex(p));}
                            else if(id(p)==updateId){updates++;notices.add(hex(p));}
                            else check(id(p)==dataId,"stock effect presentation");
                        }
                        var fields=vitals.snapshot().children();int ht=((ShortTag)fields.get("HurtTime")).value();
                        var row=scene+"\t"+col+"\t"+turn+"\t"+wet+"\t"+bits(temp.x())+"\t"+bits(temp.y())+"\t"+bits(temp.z())+"\t"+
                                bits(velocity.x())+"\t"+bits(velocity.y())+"\t"+bits(velocity.z())+"\t"+fire(vitals)+"\t"+flags(vitals,after)+"\t"+
                                fb(vitals.health())+"\t"+ht+"\t"+status.food()+"\t"+fb(status.saturation())+"\t"+fb(status.exhaustion())+"\t"+
                                status.foodTimer()+"\t"+stats.value("minecraft:custom","minecraft:damage_taken")+"\t"+random.snapshot().seed()+"\t"+
                                pre+"\t"+post+"\t"+effectState(vitals)+"\t"+String.join(",",notices)+"\t"+damage+"\t"+health+"\t"+metadata+"\t"+sync+"\t"+
                                String.join("",ordered)+"\t"+(sr.isEmpty()?"-":String.join(";",sr))+"\t"+pattern(level)+"\t"+pending(level);
                        if(emit)System.out.println(row);else check(row.equals(nativeRows.get(rows)),"native active fire row "+rows+"\n"+row+"\n"+nativeRows.get(rows));
                        var savedFields=new LinkedHashMap<>(PlayerSaveFiles.withPose(vitals.snapshot(),DIM,
                                new SavedPlayerPosition.Position(at.x(),at.y(),at.z()),new SavedPlayerPosition.Rotation(0,0)).children());
                        savedFields.put("Motion",vec(velocity.x(),velocity.y(),velocity.z()));savedFields.put("OnGround",new ByteTag((byte)0));
                        var uid=new UUID(427,rows);saves.save(uid,new CompoundTag(savedFields));
                        var cold=PlayerSaveFiles.readOnly(root.resolve("players/data")).load(uid).orElseThrow().data();
                        var cv=new StockPlayVitals(cold,ACTIVE);
                        check(cold.children().get("Motion").equals(vec(velocity.x(),velocity.y(),velocity.z()))
                                &&cv.health()==vitals.health()&&fire(cv)==fire(vitals)&&cv.fallDistance()==3.25
                                &&cv.effects().chain().effects().equals(vitals.effects().chain().effects()),"actual cold fire/vital/body data");
                        var asks=level.pendingResidentReadRows();level.settleBetweenTicks();
                        for(var r:asks){check(level.hasReadTicket(ChunkPos.unpack(r.key()),r.level()),"actual damage event UNKNOWN");issued++;}
                        level.ageTickets(true);level.ageTickets(true);for(var r:asks)check(!level.hasReadTicket(ChunkPos.unpack(r.key()),r.level()),"UNKNOWN expiry");
                        player.beginServerTick();rows++;previousWet=wet;
                    }
                    level.leave(1);level.settleBetweenTicks();for(var c:cols)check(Arrays.equals(physical.get(c),store.raw(c)),"no body terrain edit");
                    route(world,scene,col,false);
                }
                // Existing actual observer or lethal offer does not gain a
                // new held body or private burn draw from this source.
                for(int guard=0;guard<5;guard++){
                    int scene=0;route(world,scene,0,true);var at=feet(scene,0);var fields=new LinkedHashMap<>(saved(scene).children());
                    if(guard==0)fields.put("Health",new FloatTag(4F));
                    if(guard==2)fields.put("Silent",new ByteTag((byte)1));
                    if(guard==3)fields.put("Invulnerable",new ByteTag((byte)1));
                    if(guard==4)fields.put("invulnerable_time",new IntTag(20));
                    var nbt=new CompoundTag(fields);var player=body(level,at,nbt);var vitals=new StockPlayVitals(nbt,ACTIVE);var inv=emptyInventory();
                    vitals.bindStockRespiration(registry);vitals.bindStockFireDamage(facts);
                    var random=new StockPlayerRandom(StockPlayerRandom.construct(99+guard).state());var seed=random.snapshot();
                    level.enter(1,player.snapshot());level.settleBetweenTicks();var before=player.snapshot();
                    var view=new ArrayList<AuthoritativeMovement.Snapshot>();var source=new StockPlayerTravel.Source(player,level,items,
                            BlockRaycast.Border.widest(),view::add,p->{throw new AssertionError("no new harmful sound");},random,slow,6);
                    boolean defer=vitals.canDeferStockLava(2,false,inv,before,level,guard!=1);
                    check(defer==(guard==0),"actual lethal preflight, unknown criterion, silent or saved immunity");
                    vitals.tick(2,false,false,false,defer);vitals.environmentTick(1,before,level,inv,p->{},source);
                    check(view.isEmpty()&&player.snapshot().equals(before)&&random.snapshot().equals(seed)&&!player.knownDryServerEmission(),"no lethal/unknown body continuation");
                    controls++;level.leave(1);level.settleBetweenTicks();route(world,scene,0,false);
                }
                check(store.original.loads==loads,"no new terrain loads");
            }
        }finally{StockInsideReadOrderTest.cleanup(root);}
        check(rows==120&&fullLava>0&&fullBase>0&&excess>0&&ignored>0&&immune>0&&burn>0&&updates>0&&removals>0&&controls==5,"actual active fire coverage");
        if(!emit)check(nativeRows.size()==rows,"native rows");
        System.err.println(rows+" complete rows, "+fullLava+" full lava, "+fullBase+" full periodic base, "+excess+" excess, "+ignored+" ignored, "+immune+" immune, "+burn+" private burn draws, "+updates+" updates, "+removals+" removals, "+views+" views, "+issued+" UNKNOWN, "+controls+" refusals");
    }
}
