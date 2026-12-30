package calcite.runtime;

import calcite.game.*;
import calcite.game.AuthoritativeMovement.*;
import calcite.game.PlayerInventory.Equipment;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.*;

public final class StockShieldDefenseOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final Vec3 AT=new Vec3(5.5,80.5,5.5);
    private static final calcite.game.BlockPos SENSOR=new calcite.game.BlockPos(10,80,5);
    private static final UUID PLAYER=new UUID(63,889);
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final int SHIELD=StockItemData.id("minecraft:shield");
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final CompoundTag SAVED=new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION)));
    private static Path terrain(Path root){return root.resolve("dimensions/minecraft/overworld/region");}
    private static void seed(Path root)throws Exception{
        var sensor=new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_sensor"),"x",new IntTag(SENSOR.x()),"y",new IntTag(SENSOR.y()),"z",new IntTag(SENSOR.z()),
                "last_vibration_frequency",new IntTag(0),"listener",new CompoundTag(Map.of("selector",new CompoundTag(Map.of("tick",new LongTag(-1))),"event_delay",new IntTag(0)))));
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
            var p=new ChunkPos(dx,dz);var doc=ChunkNbtDocument.createFull(p,-4);
            var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
            if(p.equals(CENTER)){
                fields.put("block_entities",new ListTag(10,List.of(sensor)));
                doc=doc.withTag(new CompoundTag(fields));
                var cells=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                cells.set(SENSOR.x(),SENSOR.y()&15,SENSOR.z(),R.blockStates().decode(new StringTag("minecraft:sculk_sensor")));
                doc=doc.withSection(ChunkSectionNbt.create(5).withPalette(cells.kind(),R.blockStates(),cells));
            }else doc=doc.withTag(new CompoundTag(fields));
            try(var region=AnvilRegionFile.open(terrain(root),p.regionX(),p.regionZ(),true)){doc.writeTo(region,AnvilCompression.DEFLATE,1);}
        }
    }
    private static void load(TicketedStockLevel level,ChunkPos p)throws Exception{
        long end=System.nanoTime()+30_000_000_000L;
        while(!level.available(p)){
            level.settleBetweenTicks();level.startWork(p,true);level.startWork(p,false);
            if(System.nanoTime()>end)throw new AssertionError("held shield column unavailable "+p);Thread.sleep(1);
        }
    }
    private static final int UNBREAKING=StockEnchantmentRegistry.builtin().index("minecraft:unbreaking");
    private static Stack shield(int shape){
        var patch=new ArrayList<Change>();
        if(shape==6||shape==11)patch.add(new Change(Component.DAMAGE,new NumberValue(335)));
        if(shape==7){patch.add(new Change(Component.DAMAGE,new NumberValue(9)));
            patch.add(new Change(Component.ENCHANTMENTS,new EnchantmentValue(UNBREAKING,3)));}
        if(shape==8)patch.add(new Change(Component.UNBREAKABLE,UnitValue.INSTANCE));
        return new Stack(SHIELD,1,patch);
    }
    private static PlayMotionBinding motion(Mode mode,float yaw){
        var geometry=new MovementCollisionWorld.Geometry(){
            public List<BodyKinematics.Contact> blocks(Snapshot s,Aabb a,MovementCollisionWorld.Query q){return List.of();}
            public boolean isAir(Snapshot s,calcite.game.BlockPos p){return true;}
        };
        var controller=new AuthoritativeMovement(new MovementCollisionWorld(geometry),AT,new Angles(yaw,0));
        controller.profile(new Profile(mode,Abilities.SURVIVAL,Posture.ON_FOOT,Body.PLAYER));controller.markLoaded();
        return new PlayMotionBinding(controller,()->Rules.DEFAULT,()->true,true);
    }
    private static void send(PlayItemUseIngress ingress,int hand,float yaw)throws Exception{
        ingress.receive(PlayItemUsePackets.write(new PlayItemUsePackets.Use(hand,1,yaw,0)),null,ignored->{},ignored->true);
    }
    private static PlayerItemUse<?> use(PlayItemUseIngress ingress)throws Exception{
        var field=PlayItemUseIngress.class.getDeclaredField("use");field.setAccessible(true);
        return (PlayerItemUse<?>)field.get(ingress);
    }
    private static void row(DataOutputStream out,int code,byte[] packet){
        try{out.writeInt(code);out.writeInt(packet.length);out.write(packet);}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    private static void capture(DataOutputStream out,byte[] body){
        try{PlayItemUsePackets.readCooldown(body);row(out,2,body);return;}catch(ProtocolException other){}
        try{var e=PlayJoinBootstrap.readEntityEvent(body);if(e.event()==47||e.event()==48){row(out,3,body);return;}}
        catch(ProtocolException other){}
        try{if(PlayCombatPackets.decode(body) instanceof PlayCombatPackets.Damage)row(out,4,body);}
        catch(IOException other){}
    }
    private static void sound(LiveBlockPublications pubs,DataOutputStream out,LiveStockItemUseWorld.SoundRequest request){
        try{
            var all=pubs.drain();check(all.size()==1,"one shared level shield sound");var packet=all.getFirst();
            check(packet.radius()==16&&packet.effect().equals(AT)&&packet.except()==request.except(),"native sound range/source/recipients");
            var s=(PlaySoundPackets.At)PlaySoundPackets.decode(packet.body());
            check(s.source()==PlaySoundPackets.Source.PLAYERS,"native shield sound category");
            if(request.sound().name().equals("minecraft:entity.player.hurt"))check(packet.except()==17,"native excludes hurt player");
            else check(packet.except()==-1,"native ward sounds include victim");
            row(out,1,packet.body());
        }catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    private static int damage(Stack stack){return stack==null?-1:((NumberValue)ITEMS.effective(stack,Component.DAMAGE)).value();}
    private static int cooldown(StockPlayInventoryOwner inventory){
        var snap=inventory.cooldowns().snapshot();
        for(var row:snap.entries())if(row.group().equals("minecraft:shield"))return Math.max(0,row.end()-snap.ticks());
        return 0;
    }
    public static void main(String[] args)throws Exception{
        String cfg=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(cfg==null)calcite.test.StandaloneSkip.missing("stock play assets");
        Path assets=Path.of(cfg);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var timed=StockTimedUse.load(registry);int attackType=registry.networkId("minecraft:damage_type","minecraft:player_attack").orElseThrow();
        var axe=new Stack(StockItemData.id("minecraft:iron_axe"),1,List.of());
        check(StockShieldDefense.axeDisable(axe)==5F&&StockShieldDefense.axeDisable(new Stack(StockItemData.id("minecraft:iron_sword"),1,List.of()))==0F,"native stock axe only disable");
        List<String> reference;try(var in=Objects.requireNonNull(StockShieldDefenseOwnerTest.class.getResourceAsStream("stock-shield-defense-native.tsv"))){
            reference=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var listener=(CompoundTag)NbtCodec.readNetwork(HexFormat.of().parseHex(reference.getLast().split("\t")[1]));
        Path temp=Files.createTempDirectory("stock-shield-defense");int physical=0,hits=0,blocks=0,breaks=0;
        try{
            Path root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);seed(root);
            try(var save=SavedWorldStart.open(root)){
                var sharedPubs=new LiveBlockPublications();
                var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(Path.class,PinnedVanillaRegistrySnapshot.class,
                    LiveBlockPublications.class,java.util.function.BiConsumer.class,java.util.function.BooleanSupplier.class,boolean.class);
                ctor.setAccessible(true);
                var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,sharedPubs,
                    (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,edit)->{},
                    (java.util.function.BooleanSupplier)()->false,true);
                try(var world=factory.open(save)){
                    world.bindEntityIds(new AtomicInteger()::incrementAndGet);world.bindFunctionRunner(ignored->{});
                    world.stockGameRules().set("random_tick_speed",0);world.stockGameRules().set("spawn_mobs",0);
                    var level=world.level(DIM);var holds=new ArrayList<AutoCloseable>();
                    level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new ChunkTickets.Ticket(ChunkTickets.Type.FORCED,31))));
                    try{
                        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)holds.add(level.holdSpawn(new ChunkPos(dx,dz)));
                        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)load(level,new ChunkPos(dx,dz));
                        level.promoteWaitingBodies();level.settleBetweenTicks();
                        var hooks=world.liveHooks(DIM).orElseThrow();
                        hooks.productionArrowVibrationSources(world.liveItems(DIM).orElseThrow(),Set.of(PLAYER));
                        for(int shape=0;shape<12;shape++){
                            var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
                            for(long seed:new long[]{0,1,22,333,1000,-1,987654321,31415}){
                                boolean off=shape%2==1;int slot=off?45:36;
                                var hand=off?PlayerBlockUse.Hand.OFF:PlayerBlockUse.Hand.MAIN;
                                var original=shield(shape);var before=new StockPlayInventoryOwner(SAVED,0,()->true);
                                before.inventory().setMenuSlot(slot,original);
                                var saved=StockPlayerSlots.write(SAVED,before.inventory(),0);
                                var inventory=new StockPlayInventoryOwner(saved,0,()->true);inventory.ingress().attach();
                                var stats=new PlayerStatistics(false);inventory.bindStatistics(stats);
                                var vitals=new StockPlayVitals(saved);var random=new StockLevelRandom(seed);
                                inventory.bindDamageRandom(()->random);
                                var pubs=new LiveBlockPublications();var tracked=new ArrayList<byte[]>();var output=new ArrayList<byte[]>();
                                java.util.function.Consumer<byte[]> self=packet->{output.add(packet);capture(out,packet);};
                                var live=new LiveStockItemUseWorld(inventory,vitals,17,self,null,null,()->Mode.SURVIVAL,tracked::add);
                                live.bindConsumptionOwner(()->new Random(444),request->{pubs.stockConsumeSound(DIM,AT,request);sound(pubs,out,request);});
                                boolean actualSensor=shape==5&&seed==333;
                                live.bindStockTimedUse(timed,()->true,action->{throw new AssertionError("shield does not play horn");},
                                        instrument->{if(actualSensor)hooks.postStockTimedUse(PLAYER,AT,instrument,false);});
                                var binding=motion(Mode.SURVIVAL,shape==11?90F:0F);
                                var ingress=new PlayItemUseIngress(live,binding,null);ingress.attach();
                                send(ingress,off?1:0,shape==11?90F:0F);
                                var use=use(ingress);check(use.timedKind()==PlayerItemUse.TimedKind.SHIELD&&use.remaining()==72000,"actual raised shield packet");
                                check(PlayEntityMetadata.read(tracked.get(1)).fields().getFirst().value().equals(new PlayEntityMetadata.Tiny((byte)(off?3:1))),"native held shield flags");
                                for(int i=0;i<(shape==0?4:5);i++)ingress.tick();
                                var defense=new StockShieldDefense(inventory,vitals,live,17,()->random,self,tracked::add);
                                for(int turn=0;turn<(shape==7||shape==9||shape==10?2:1);turn++){
                                    float amount=shape==1?2.999F:shape==2||shape==6?3F:shape==7?16.5F:4F;
                                    double dx=shape==4?5:shape==11?-5:0;
                                    double dz=shape==3||shape==9&&turn==1||shape==10&&turn==0?-5:shape==4||shape==8||shape==11?0:5;
                                    Vec3 source=new Vec3(AT.x()+dx,AT.y(),AT.z()+dz);
                                    var ward=defense.block(binding.snapshot(),source,amount,shape==5?StockShieldDefense.axeDisable(axe):0F,19,attackType);
                                    if(!ward.blocked())vitals.hit(amount,inventory,true);
                                    hits++;if(ward.blocked())blocks++;if(ward.broken())breaks++;
                                    out.writeInt(ward.blocked()?1:0);out.writeInt(ward.full()?1:0);out.writeInt(ward.broken()?1:0);
                                    out.writeFloat(vitals.health());out.writeInt(((ShortTag)vitals.snapshot().children().get("HurtTime")).value());
                                    out.writeInt(damage(inventory.inventory().menuSlot(slot)));
                                    out.writeInt(stats.value("minecraft:used","minecraft:shield"));
                                    out.writeInt(stats.value("minecraft:broken","minecraft:shield"));
                                    out.writeInt(stats.value("minecraft:custom","minecraft:damage_blocked_by_shield"));
                                    out.writeInt(use.remaining());out.writeInt(cooldown(inventory));
                                }
                                if(inventory.inventory().menuSlot(slot)==null){
                                    for(int i=0;i<3;i++)ingress.tick();
                                    check(use.active()&&use.hand()==hand&&live.raisedShield()==null,"native used-up air still active");
                                }
                                out.writeInt(use.remaining());out.writeInt(random.nextInt());
                                if(seed==333){
                                    var finalSaved=StockPlayerSlots.write(StockPlayVitals.merge(saved,vitals.snapshot()),inventory.inventory(),0);
                                    var folder=temp.resolve("players");var id=new UUID(77,shape+1);
                                    new PlayerSaveFiles(folder,Clock.systemUTC()).save(id,finalSaved);
                                    var cold=new PlayerSaveFiles(folder,Clock.systemUTC()).load(id).orElseThrow().data();
                                    var restored=new StockPlayInventoryOwner(cold,0,()->true);var coldVitals=new StockPlayVitals(cold);
                                    check(damage(restored.inventory().menuSlot(slot))==damage(inventory.inventory().menuSlot(slot))
                                            &&coldVitals.health()==vitals.health(),"cold actual shield wear and health "+shape);
                                    var statistics=new PlayerStatisticsFiles(root);statistics.save(id,stats);
                                    var coldStats=statistics.load(id,false).orElseThrow();
                                    check(coldStats.value("minecraft:custom","minecraft:damage_blocked_by_shield")==
                                            stats.value("minecraft:custom","minecraft:damage_blocked_by_shield"),"cold damage stat "+shape);
                                    physical++;
                                }
                                ingress.close();
                            }
                            String actual=shape+"\t8\t"+bytes.size()+"\t"+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
                            check(actual.equals(reference.get(shape)),"native shield damage order "+actual+" expected "+reference.get(shape));
                        }
                        check(listener.equals(hooks.world().blockEntity(SENSOR).orElseThrow().children().get("listener")),"native shield disable finished use listener");
                        hooks.world().flush();
                    }finally{for(var h:holds)h.close();}
                }
            }
            try(var file=AnvilRegionFile.openReadOnly(terrain(root),0,0)){
                var doc=ChunkNbtDocument.read(file.read(CENTER).orElseThrow());
                var row=(CompoundTag)((ListTag)doc.tag().children().get("block_entities")).elements().getFirst();
                check(listener.equals(row.children().get("listener")),"cold actual shield disable sensor");
            }
            var custom=new Stack(SHIELD,1,List.of(new Change(Component.BLOCKS_ATTACKS,null)));
            check(timed.action(custom)==null,"removed/custom shield descriptor stays fenced");
            System.out.println(hits+" exact native stock shield hits, "+blocks+" blocks, "+breaks+" breaks, "+physical+" cold player+stat saves and exact disable sensor");
        }finally{try(var files=Files.walk(temp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
}
