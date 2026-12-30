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

public final class StockTotemOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final Vec3 AT=new Vec3(5.5,80.5,5.5);
    private static final calcite.game.BlockPos SENSOR=new calcite.game.BlockPos(10,80,5);
    private static final UUID PLAYER=new UUID(63,889);
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final int TOTEM=StockItemData.id("minecraft:totem_of_undying");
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
            if(System.nanoTime()>end)throw new AssertionError("held totem column unavailable "+p);Thread.sleep(1);
        }
    }
    private static Stack stack(){return new Stack(TOTEM,1,List.of());}
    private static MobEffects.Active effect(MobEffects.Kind kind,int duration,int amplifier){
        return new MobEffects.Active(kind,new MobEffects.Details(duration,amplifier,false,true,true),List.of());
    }
    private static void hand(StockPlayInventoryOwner inventory,int slot,Stack stack){inventory.inventory().setMenuSlot(slot,stack);}
    private static int present(StockPlayInventoryOwner inventory,int slot){return inventory.inventory().menuSlot(slot)==null?0:1;}
    private static int popPackets(List<byte[]> packets){
        int count=0;
        for(byte[] packet:packets)try{if(PlayJoinBootstrap.readEntityEvent(packet).event()==35)count++;}
        catch(ProtocolException other){}
        return count;
    }
    private static List<Integer> effectPackets(List<byte[]> packets)throws Exception{
        var rows=new ArrayList<Integer>();
        for(byte[] packet:packets){
            try{var update=PlayMobEffectPackets.readUpdate(packet);check(update.entity()==17&&update.blend(),"stock added effect packet");rows.add(update.effect()+100);continue;}
            catch(ProtocolException other){}
            try{var remove=PlayMobEffectPackets.readRemove(packet);check(remove.entity()==17,"stock removed effect packet");rows.add(remove.effect());}
            catch(ProtocolException other){}
        }
        return rows;
    }
    private static void writeRow(DataOutputStream out,StockPlayInventoryOwner inventory,StockPlayVitals vitals,List<byte[]> packets,
                                 java.util.Random random,int pops)throws Exception{
        out.writeInt(present(inventory,36));out.writeInt(present(inventory,45));out.writeFloat(vitals.health());
        out.writeFloat(vitals.status().absorption());out.writeInt(((ShortTag)vitals.snapshot().children().get("HurtTime")).value());
        out.writeInt(pops);var effects=vitals.effects().chain().effects();out.writeInt(effects.size());
        for(var e:effects){out.writeInt(e.kind().id());out.writeInt(e.now().duration());out.writeInt(e.now().amplifier());}
        var told=effectPackets(packets);out.writeInt(told.size());for(int e:told)out.writeInt(e);
        out.writeInt(random.nextInt());
    }
    public static void main(String[] args)throws Exception{
        String cfg=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(cfg==null)calcite.test.StandaloneSkip.missing("stock play assets");
        Path assets=Path.of(cfg);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var catalog=StockAdvancementCatalog.load(assets.resolve("server-26.4.1.jar"),registry);
        List<String> reference;try(var in=Objects.requireNonNull(StockTotemOwnerTest.class.getResourceAsStream("stock-totem-owner-native.tsv"))){
            reference=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var listener=(CompoundTag)NbtCodec.readNetwork(HexFormat.of().parseHex(reference.getLast().split("\t")[1]));
        Path temp=Files.createTempDirectory("stock-totem-owner");int physical=0,totalPops=0;
        try{
            Path root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);seed(root);
            try(var save=SavedWorldStart.open(root)){
                var pubs=new LiveBlockPublications();
                var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(Path.class,PinnedVanillaRegistrySnapshot.class,
                    LiveBlockPublications.class,java.util.function.BiConsumer.class,java.util.function.BooleanSupplier.class,boolean.class);
                ctor.setAccessible(true);
                var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,pubs,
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
                        var hooks=world.liveHooks(DIM).orElseThrow();var actualItems=world.liveItems(DIM).orElseThrow();
                        hooks.productionArrowVibrationSources(actualItems,Set.of(PLAYER));
                        var originalListener=hooks.world().blockEntity(SENSOR).orElseThrow().children().get("listener");
                        hooks.postStockTotemUse(PLAYER,AT,true);
                        check(originalListener.equals(hooks.world().blockEntity(SENSOR).orElseThrow().children().get("listener")),"careful use suppresses sensor");
                        for(int shape=0;shape<8;shape++){
                            var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
                            for(long seed:new long[]{0,1,22,333,1000,-1,987654321,31415}){
                                var inventory=new StockPlayInventoryOwner(SAVED,0,()->true);inventory.ingress().attach();
                                if(shape==0||shape==2||shape==4||shape==5||shape==6)hand(inventory,36,stack());
                                if(shape==1||shape==2||shape==4||shape==7)hand(inventory,45,stack());
                                var stats=new PlayerStatistics(false);inventory.bindStatistics(stats);
                                var ledger=new PlayerAdvancementLedger(catalog,null);var vitals=new StockPlayVitals(SAVED);
                                vitals.status().setHealth(shape==6?1F:10F,20F);
                                var packets=new ArrayList<byte[]>();vitals.bindEffects(17,packets::add,inventory::equipment);
                                var effects=vitals.effects();
                                effects.chain().add(effect(shape==6?MobEffects.Kind.WITHER:MobEffects.Kind.POISON,shape==6?40:91,0),null,effects);
                                if(shape==7)effects.chain().add(effect(MobEffects.Kind.ABSORPTION,250,1),null,effects);
                                vitals.flushEffects();packets.clear();
                                var random=new Random(seed);var criteria=new AtomicInteger();var vibrations=new AtomicInteger();
                                var pops=new AtomicInteger();boolean actualSensor=shape==0&&seed==333;
                                vitals.bindStockTotem(new StockTotemOwner(inventory,()->true,()->random,s->{
                                    criteria.incrementAndGet();ledger.usedTotem(s,0);
                                },()->{vibrations.incrementAndGet();if(actualSensor)hooks.postStockTotemUse(PLAYER,AT,false);},
                                    ()->{pops.incrementAndGet();try{inventory.broadcastCommandInventory(packets::add);}
                                    catch(ProtocolException failure){throw new IllegalStateException(failure);}
                                    packets.add(PlayJoinBootstrap.writeEntityEvent(new PlayJoinBootstrap.EntityEvent(17,(byte)35)));}));
                                if(shape==6)vitals.tick(2,false);
                                else{
                                    float[] hits=shape==4?new float[]{2,2}:shape==5?new float[]{2,20}:new float[]{20};
                                    for(float hit:hits){var result=vitals.hit(hit,inventory,true);
                                        if(result.accepted())check(result.lethal()==(vitals.health()<=0),"actual damage result agrees with healed state");}
                                }
                                int expected=shape==3||shape==4?0:1;
                                check(pops.get()==expected&&criteria.get()==expected&&vibrations.get()==expected&&popPackets(packets)==expected,"actual stock pop receipts "+shape);
                                check(stats.value("minecraft:used","minecraft:totem_of_undying")==expected,"native ITEM_USED stat");
                                byte[] ledgerSaved=ledger.snapshot();boolean progress=ledgerSaved!=null&&new String(ledgerSaved,StandardCharsets.UTF_8).contains("minecraft:adventure/totem_of_undying");
                                check(progress==(expected==1),"official used_totem advancement "+shape);
                                totalPops+=pops.get();writeRow(out,inventory,vitals,packets,random,pops.get());
                                if(seed==333){
                                    var saved=StockPlayerSlots.write(StockPlayVitals.merge(SAVED,vitals.snapshot()),inventory.inventory(),0);
                                    var folder=temp.resolve("players");var uuid=new UUID(77,shape+1);
                                    new PlayerSaveFiles(folder,Clock.systemUTC()).save(uuid,saved);
                                    var cold=new PlayerSaveFiles(folder,Clock.systemUTC()).load(uuid).orElseThrow().data();
                                    var restored=new StockPlayInventoryOwner(cold,0,()->true);var v=new StockPlayVitals(cold);
                                    check(present(restored,36)==present(inventory,36)&&present(restored,45)==present(inventory,45)
                                            &&v.health()==vitals.health()&&v.status().absorption()==vitals.status().absorption()
                                            &&v.effects().chain().effects().equals(vitals.effects().chain().effects()),"cold actual protected player "+shape);
                                    physical++;
                                }
                            }
                            String actual=shape+"\t8\t"+bytes.size()+"\t"+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
                            check(actual.equals(reference.get(shape)),"native totem row "+actual+" expected "+reference.get(shape));
                        }
                        check(listener.equals(hooks.world().blockEntity(SENSOR).orElseThrow().children().get("listener")),"native totem use listener");
                        hooks.world().flush();
                    }finally{for(var h:holds)h.close();}
                }
            }
            try(var file=AnvilRegionFile.openReadOnly(terrain(root),0,0)){
                var doc=ChunkNbtDocument.read(file.read(CENTER).orElseThrow());
                var row=(CompoundTag)((ListTag)doc.tag().children().get("block_entities")).elements().getFirst();
                check(listener.equals(row.children().get("listener")),"cold actual totem sensor");
            }
            // Controls: no new custom component executor or permission override.
            for(int shape=0;shape<4;shape++){
                var inventory=new StockPlayInventoryOwner(SAVED,0,()->true);
                var vitals=new StockPlayVitals(SAVED);var random=new Random(88);var pop=new AtomicInteger();
                Stack candidate=shape==1?new Stack(TOTEM,1,List.of(new Change(Component.DEATH_PROTECTION,null))):
                        shape==2?new Stack(StockItemData.id("minecraft:stick"),1,List.of(new Change(Component.DEATH_PROTECTION,ITEMS.effective(stack(),Component.DEATH_PROTECTION)))):stack();
                hand(inventory,36,candidate);
                int control=shape;vitals.bindStockTotem(new StockTotemOwner(inventory,()->control!=3,()->random,s->{},()->{},pop::incrementAndGet));
                var hit=vitals.hit(40,inventory,shape!=0);
                check(pop.get()==0&&present(inventory,36)==1&&random.nextInt()==new Random(88).nextInt(),"gate / removed / foreign / unavailable totem control "+shape);
                check(shape==0?!hit.accepted()&&vitals.health()==20:hit.lethal(),"original lethal gate preserved");
            }
            System.out.println("64 native damage profiles, "+totalPops+" actual held stock totems, "+physical+" cold player files, exact source-bearing physical sensor");
        }finally{try(var files=Files.walk(temp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
}
