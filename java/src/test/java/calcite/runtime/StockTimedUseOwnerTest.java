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

public final class StockTimedUseOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final Vec3 AT=new Vec3(5.5,80.5,5.5);
    private static final calcite.game.BlockPos SENSOR=new calcite.game.BlockPos(10,80,5);
    private static final UUID PLAYER=new UUID(63,889);
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final int HORN=StockItemData.id("minecraft:goat_horn"),SPYGLASS=StockItemData.id("minecraft:spyglass");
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
            if(System.nanoTime()>end)throw new AssertionError("held instrument column unavailable "+p);Thread.sleep(1);
        }
    }
    private static Stack held(String name){
        if(name.equals("spyglass"))return new Stack(SPYGLASS,1,List.of());
        var named=StockItemOrnaments.Named.parse(StockItemOrnaments.Registry.INSTRUMENT,name);
        return new Stack(HORN,1,name.equals("ponder_goat_horn")?List.of():List.of(new Change(Component.INSTRUMENT,named)));
    }
    private static PlayMotionBinding motion(Mode mode){
        var geometry=new MovementCollisionWorld.Geometry(){
            public List<BodyKinematics.Contact> blocks(Snapshot s,Aabb a,MovementCollisionWorld.Query q){return List.of();}
            public boolean isAir(Snapshot s,calcite.game.BlockPos p){return true;}
        };
        var controller=new AuthoritativeMovement(new MovementCollisionWorld(geometry),AT,new Angles(0,0));
        controller.profile(new Profile(mode,Abilities.SURVIVAL,Posture.ON_FOOT,Body.PLAYER));controller.markLoaded();
        return new PlayMotionBinding(controller,()->Rules.DEFAULT,()->true,true);
    }
    private static void send(PlayItemUseIngress ingress,int hand,int seq)throws Exception{
        ingress.receive(PlayItemUsePackets.write(new PlayItemUsePackets.Use(hand,seq,0,0)),null,ignored->{},ignored->true);
    }
    private static void release(PlayItemUseIngress ingress)throws Exception{
        check(ingress.release(PlayBlockActionPackets.ACTION_PACKET_ID,PlayBlockActionPackets.writeAction(
                new PlayBlockActionPackets.PlayerAction(6,0,0,0))),"real use release ingress");
    }
    private static PlayerItemUse<?> use(PlayItemUseIngress ingress)throws Exception{
        var field=PlayItemUseIngress.class.getDeclaredField("use");field.setAccessible(true);
        return (PlayerItemUse<?>)field.get(ingress);
    }
    private static void row(DataOutputStream out,int code,byte[] packet){
        try{out.writeInt(code);out.writeInt(packet.length);out.write(packet);}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    private static void sound(LiveBlockPublications pubs,DataOutputStream out,boolean horn){
        try{
            var all=pubs.drain();check(all.size()==1,"one real level sound");
            var p=all.getFirst();check(p.effect().equals(AT)&&p.except()==17&&p.radius()==(horn?256:16),"native sound range/except");
            check(LiveBlockPublications.packetsFor(all,17,(d,c,l)->true,(d,a,r)->true).isEmpty(),"never echo client's use sound");
            check(LiveBlockPublications.packetsFor(all,18,(d,c,l)->true,(d,a,r)->true).size()==1,"near other peer hears stock sound");
            var decoded=PlaySoundPackets.decode(p.body());
            check(horn?decoded instanceof PlaySoundPackets.FromEntity e&&e.source()==PlaySoundPackets.Source.RECORDS&&e.entity()==17:
                    decoded instanceof PlaySoundPackets.At at&&at.source()==PlaySoundPackets.Source.PLAYERS,"native horn entity or scope positional sound");
            row(out,1,p.body());
        }catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    public static void main(String[] args)throws Exception{
        String cfg=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(cfg==null)calcite.test.StandaloneSkip.missing("stock play assets");
        Path assets=Path.of(cfg);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var timed=StockTimedUse.load(registry);
        List<String> reference;try(var in=Objects.requireNonNull(StockTimedUseOwnerTest.class.getResourceAsStream("stock-timed-use-native.tsv"))){
            reference=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var listener=(CompoundTag)NbtCodec.readNetwork(HexFormat.of().parseHex(reference.getLast().split("\t")[1]));
        Path temp=Files.createTempDirectory("stock-timed-use");int physical=0,turns=0,postsTotal=0;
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
                        var hooks=world.liveHooks(DIM).orElseThrow();var actualItems=world.liveItems(DIM).orElseThrow();
                        hooks.productionArrowVibrationSources(actualItems,Set.of(PLAYER));
                        var profiles=reference.stream().filter(row->!row.startsWith("descriptor\t")&&!row.startsWith("listener\t")).toList();
                        for(String row:reference)if(row.startsWith("descriptor\t")){
                            String[] f=row.split("\t");var descriptor=timed.descriptor("minecraft:"+f[1]);
                            check(descriptor!=null&&ITEMS.stockSoundId(descriptor.sound())==Integer.parseInt(f[2])
                                    &&descriptor.ticks()==Integer.parseInt(f[3])&&descriptor.volume()*16==Float.parseFloat(f[4]),
                                    "exact native named instrument descriptor "+f[1]);
                            if(!f[1].equals("ponder_goat_horn")){
                                var candidate=held(f[1]);var saved=StockItemData.toSavedPlay(candidate);
                                check(StockItemData.fromOwnedStockPlay(saved).stack().equals(candidate),"owned only named stock instrument");
                                check(StockItemData.fromSavedPlay(saved).stack()==null,"guest/command NBT still refused");
                                try{ITEMS.writeCreative((short)36,candidate);throw new AssertionError("creative named horn admitted");}
                                catch(ProtocolException refused){}
                            }
                        }
                        for(int variant=0;variant<profiles.size();variant++){
                            String name=profiles.get(variant).split("\t")[0];boolean horn=!name.equals("spyglass");int duration=horn?140:1200;
                            var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
                            for(int shape=0;shape<5;shape++){
                                Stack original=held(name);boolean cross=shape==4&&horn;
                                var prior=new StockPlayInventoryOwner(SAVED,0,()->true);
                                prior.inventory().setMenuSlot(36,cross?held("spyglass"):original);
                                if(cross)prior.inventory().setMenuSlot(45,original);
                                var admitted=StockPlayerSlots.write(SAVED,prior.inventory(),0);
                                var stock=new StockPlayInventoryOwner(admitted,0,()->true);stock.ingress().attach();
                                var stats=new PlayerStatistics(false);stock.bindStatistics(stats);
                                var vitals=new StockPlayVitals(SAVED);var pubs=new LiveBlockPublications();var random=new Random(333);
                                var self=new ArrayList<byte[]>();var peer=new ArrayList<byte[]>();
                                var live=new LiveStockItemUseWorld(stock,vitals,17,body->{
                                    self.add(body);
                                    try{PlayItemUsePackets.readCooldown(body);row(out,2,body);return;}catch(ProtocolException other){}
                                    try{var event=PlayJoinBootstrap.readEntityEvent(body);if(event.event()==9)row(out,3,body);}catch(ProtocolException other){}
                                },null,null,()->Mode.SURVIVAL,peer::add);
                                live.bindConsumptionOwner(()->random,request->{pubs.stockConsumeSound(DIM,AT,request);sound(pubs,out,false);});
                                var posts=new AtomicInteger();var finishes=new AtomicInteger();boolean physicalSensor=variant==0&&shape==0;
                                live.bindStockTimedUse(timed,()->true,action->{pubs.stockHornSound(DIM,AT,17,action);sound(pubs,out,true);},
                                    instrument->{if(instrument)posts.incrementAndGet();else finishes.incrementAndGet();
                                        if(physicalSensor)hooks.postStockTimedUse(PLAYER,AT,instrument,false);});
                                var binding=motion(Mode.SURVIVAL);var ingress=new PlayItemUseIngress(live,binding,null);ingress.attach();
                                send(ingress,0,1);if(cross)send(ingress,1,2);
                                var use=use(ingress);check(use.active()&&use.remaining()==(cross?1200:duration),"real held timed use");
                                check(peer.size()==2,"one held equipment packet and metadata, no duplicate via active hand");
                                check(Arrays.equals(peer.getFirst(),PlayEquipmentPackets.write(17,List.of(
                                    new PlayEquipmentPackets.Slot(PlayerInventory.Equipment.MAINHAND,stock.held())))),"native start equipment for peers");
                                var changed=PlayEntityMetadata.read(peer.get(1));
                                check(changed.fields().getFirst().value().equals(new PlayEntityMetadata.Tiny((byte)1)),"actual living use flag");
                                for(int tick=1;tick<=duration;tick++){
                                    if(tick==21&&(shape==1||shape==2)){
                                        if(shape==1)release(ingress);else stock.inventory().setMenuSlot(36,new Stack(StockItemData.id("minecraft:stick"),1,List.of()));
                                    }
                                    if(tick==21&&shape==3)send(ingress,0,3);
                                    ingress.tick();turns++;
                                    out.writeInt(use.remaining());out.writeFloat(stock.cooldowns().left("minecraft:goat_horn"));
                                }
                                if(cross)release(ingress);
                                check(!use.active(),"completed or cancelled timed use");
                                check(stock.cooldowns().left("minecraft:goat_horn")==0F,"native cooldown elapsed");
                                out.writeInt(stats.value("minecraft:used","minecraft:goat_horn"));
                                out.writeInt(stats.value("minecraft:used","minecraft:spyglass"));
                                out.writeInt(posts.get());out.writeInt(finishes.get());out.writeInt(use.remaining());out.writeInt(random.nextInt());
                                postsTotal+=posts.get();
                                if(shape!=2){
                                    check((cross?stock.inventory().menuSlot(45):stock.held()).equals(original),"retained held stack exactly");
                                    if(shape==0){
                                        var saved=StockPlayerSlots.write(StockPlayVitals.merge(SAVED,vitals.snapshot()),stock.inventory(),0);
                                        var folder=temp.resolve("players");var id=new UUID(77,variant+1);
                                        new PlayerSaveFiles(folder,Clock.systemUTC()).save(id,saved);
                                        var cold=new PlayerSaveFiles(folder,Clock.systemUTC()).load(id).orElseThrow().data();
                                        var restored=new StockPlayInventoryOwner(cold,0,()->true);
                                        check(StockItemData.toSavedPlay(original).equals(StockItemData.toSavedPlay(restored.held())),"cold named held stock item "+name);
                                        physical++;
                                    }
                                }
                                ingress.close();
                            }
                            String actual=name+"\t5\t"+bytes.size()+"\t"+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
                            check(actual.equals(profiles.get(variant)),"native timed use raw body/turns "+actual+" expected "+profiles.get(variant));
                        }
                        check(listener.equals(hooks.world().blockEntity(SENSOR).orElseThrow().children().get("listener")),"native horn source listener");
                        hooks.world().flush();
                    }finally{for(var h:holds)h.close();}
                }
            }
            try(var file=AnvilRegionFile.openReadOnly(terrain(root),0,0)){
                var doc=ChunkNbtDocument.read(file.read(CENTER).orElseThrow());
                var row=(CompoundTag)((ListTag)doc.tag().children().get("block_entities")).elements().getFirst();
                check(listener.equals(row.children().get("listener")),"cold actual horn sensor");
            }
            // Removed and inline holders are still not executable; pre-use
            // cancellation and stale hand continue through the same gate.
            var original=held("ponder_goat_horn");
            var inline=new StockItemOrnaments.Instrument("minecraft:item.goat_horn.sound.0",7F,256F,0,
                    new StockItemLabel(new StringTag("inline")));
            check(timed.action(new Stack(HORN,1,List.of(new Change(Component.INSTRUMENT,inline))))==null,"inline horn stays unadmitted");
            check(timed.action(new Stack(HORN,1,List.of(new Change(Component.INSTRUMENT,null))))==null,"removed instrument refused");
            for(Stack rejected:List.of(new Stack(HORN,1,List.of(new Change(Component.INSTRUMENT,inline))),
                    new Stack(HORN,1,List.of(new Change(Component.INSTRUMENT,null))),
                    new Stack(SPYGLASS,1,List.of(new Change(Component.INSTRUMENT,StockItemOrnaments.Named.parse(StockItemOrnaments.Registry.INSTRUMENT,"sing_goat_horn")))),
                    new Stack(HORN,2,List.of(new Change(Component.INSTRUMENT,StockItemOrnaments.Named.parse(StockItemOrnaments.Registry.INSTRUMENT,"sing_goat_horn")))))){
                try{StockItemData.toSavedPlay(rejected);throw new AssertionError("invalid owned live instrument encoded");}
                catch(ProtocolException refused){}
                var raw=new LinkedHashMap<String,Tag>();raw.put("id",new StringTag(StockItemData.name(rejected.item())));raw.put("count",new IntTag(rejected.count()));
                var change=rejected.patch().getFirst();raw.put("components",new CompoundTag(Map.of(change.value()==null?"!minecraft:instrument":"minecraft:instrument",
                        change.value()==null?new CompoundTag(Map.of()):((StockItemOrnaments.Entry)change.value()).saved())));
                check(StockItemData.fromOwnedStockPlay(new CompoundTag(raw)).stack()==null,"invalid owned source instrument refused");
            }
            for(int shape=0;shape<3;shape++){
                var stock=new StockPlayInventoryOwner(SAVED,0,()->true);stock.ingress().attach();stock.inventory().setMenuSlot(36,original);
                var vitals=new StockPlayVitals(SAVED);var sounds=new AtomicInteger();var listened=new AtomicInteger();
                Mode mode=shape==2?Mode.SPECTATOR:Mode.SURVIVAL;
                var live=new LiveStockItemUseWorld(stock,vitals,17,ignored->{},null,null,()->mode);
                live.bindStockTimedUse(timed,()->true,ignored->sounds.incrementAndGet(),ignored->{});
                int control=shape;
                live.bindDirectUse(()->true,()->new LiveStockItemUseWorld.UsePlayer(DIM,0,mode,true),(hand,s,sneak)->{
                    listened.incrementAndGet();
                    if(control==1)stock.inventory().setMenuSlot(36,held("spyglass"));
                    return new PreparedCohortService.DirectUseDecision(control==0,false,0);
                });
                var ingress=new PlayItemUseIngress(live,motion(mode),null);ingress.attach();send(ingress,0,1);
                check(sounds.get()==0&&!use(ingress).active()&&listened.get()==(shape==2?0:1),"existing direct gate refusal "+shape);
                ingress.close();
            }
            System.out.println("45 native timed-use profiles and 8 exact named descriptors, "+turns+" ticks, "+postsTotal+" real horn plays, "+physical+" cold held stock saves and exact physical sensor");
        }finally{try(var files=Files.walk(temp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
}
