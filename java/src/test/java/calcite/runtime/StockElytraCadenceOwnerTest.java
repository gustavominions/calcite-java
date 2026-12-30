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

public final class StockElytraCadenceOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final Vec3 AT=new Vec3(5.5,80.5,5.5);
    private static final calcite.game.BlockPos SENSOR=new calcite.game.BlockPos(10,80,5);
    private static final UUID PLAYER=new UUID(63,889);
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final int ELYTRA=StockItemData.id("minecraft:elytra");
    private static final int UNBREAKING=StockEnchantmentRegistry.builtin().index("minecraft:unbreaking");
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final CompoundTag SAVED=new CompoundTag(Map.of("fall_distance",new DoubleTag(3.25),"DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION)));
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
            if(System.nanoTime()>end)throw new AssertionError("held glider column unavailable "+p);Thread.sleep(1);
        }
    }
    private static Stack glider(int shape){
        var patch=new ArrayList<Change>();
        int damage=shape==2?430:shape==3||shape==5?431:1;
        patch.add(new Change(Component.DAMAGE,new NumberValue(damage)));
        if(shape==1)patch.add(new Change(Component.ENCHANTMENTS,new EnchantmentValue(UNBREAKING,3)));
        if(shape==3)patch.add(new Change(Component.UNBREAKABLE,UnitValue.INSTANCE));
        if(shape==7)patch.add(new Change(Component.GLIDER,null));
        return new Stack(ELYTRA,1,patch);
    }
    private static int damage(Stack stack){return ((NumberValue)ITEMS.effective(stack,Component.DAMAGE)).value();}
    private static AuthoritativeMovement movement(Mode mode){
        var geometry=new MovementCollisionWorld.Geometry(){
            public List<BodyKinematics.Contact> blocks(Snapshot s,Aabb a,MovementCollisionWorld.Query q){return List.of();}
            public boolean isAir(Snapshot s,calcite.game.BlockPos p){return true;}
        };
        var controller=new AuthoritativeMovement(new MovementCollisionWorld(geometry),AT,new Angles(0,0));
        controller.profile(new Profile(mode,Abilities.SURVIVAL,Posture.ON_FOOT,Body.PLAYER));controller.markLoaded();
        return controller;
    }
    private static void start(LiveGliding g,PlayMotionBinding motion,TicketedStockLevel level,java.util.function.Consumer<byte[]> output)throws IOException{
        g.command(new PacketWriter().varInt(LiveGliding.COMMAND).varInt(17).varInt(6).varInt(0).toByteArray(),motion,level,output);
    }
    public static void main(String[] args)throws Exception{
        String cfg=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(cfg==null)calcite.test.StandaloneSkip.missing("stock play assets");
        Path assets=Path.of(cfg);
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        List<String> reference;
        try(var in=Objects.requireNonNull(StockElytraCadenceOwnerTest.class.getResourceAsStream("stock-elytra-cadence-native.tsv"))){
            reference=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var boundary=new StockPlayVitals(SAVED);
        boundary.clampGlidingFall(-.5);check(boundary.fallDistance()==3.25,"fall speed exact boundary");
        boundary.clampGlidingFall(-.499);check(boundary.fallDistance()==1,"slow glide clamps fall");
        var wrong=new StockPlayInventoryOwner(SAVED,0,()->true);
        var helmet=new Stack(StockItemData.id("minecraft:iron_helmet"),1,List.of());
        var wrongSlot=new Stack(ELYTRA,1,List.of(new Change(Component.EQUIPPABLE,ITEMS.effective(helmet,Component.EQUIPPABLE))));
        wrong.inventory().setWorn(Equipment.CHEST,wrongSlot);
        check(wrong.stockGlider()==null,"mismatched equippable does not get movement authority");
        var listener=(CompoundTag)NbtCodec.readNetwork(HexFormat.of().parseHex(reference.getLast().split("\t")[1]));
        Path temp=Files.createTempDirectory("stock-elytra-cadence");int posts=0,physical=0;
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
                        check(hooks.world().gameTime()==0,"held source native time");
                        for(int shape=0;shape<8;shape++){
                            var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
                            for(long seed:new long[]{0,1,22,333,1000,-1,987654321,31415}){
                                var stock=new StockPlayInventoryOwner(SAVED,0,()->true);stock.ingress().attach();
                                Mode mode=shape==4?Mode.CREATIVE:Mode.SURVIVAL;stock.withMode(()->mode);
                                stock.inventory().setWorn(Equipment.CHEST,glider(shape));
                                var vitals=new StockPlayVitals(SAVED);var playerRandom=new Random(seed);var levelRandom=new StockLevelRandom(seed+300);
                                stock.bindDamageRandom(()->levelRandom);
                                var count=new AtomicInteger();
                                boolean physicalSensor=shape==0&&seed==333;
                                var gliding=new LiveGliding(stock,vitals,()->actualItems,17)
                                        .withNativeCadence(()->playerRandom,at->{count.incrementAndGet();check(at.equals(AT),"actual glide feet");
                                            if(physicalSensor)hooks.postStockElytraGlide(PLAYER,at);});
                                var controller=movement(mode);var motion=new PlayMotionBinding(controller,()->Rules.DEFAULT,()->true);
                                var packets=new ArrayList<byte[]>();start(gliding,motion,level,packets::add);
                                var old=stock.inventory().worn(Equipment.CHEST);
                                for(int tick=1;tick<=60;tick++){
                                    boolean ground=shape==6&&tick>=13&&tick<=17;
                                    controller.updatePhysics(new Physics(AT,new Vec3(0,0,0),ground,false,false,false,null,false));
                                    if(shape==6&&tick==18)start(gliding,motion,level,packets::add);
                                    int prior=count.get();
                                    gliding.tick(motion,level,packets::add);
                                    boolean posted=count.get()!=prior;if(posted)posts++;
                                    out.writeInt(motion.snapshot().profile().body().gliding()?1:0);
                                    out.writeInt(damage(stock.inventory().worn(Equipment.CHEST)));
                                    out.writeInt(posted?1:0);out.writeDouble(vitals.fallDistance());
                                }
                                out.writeInt(playerRandom.nextInt());out.writeInt(levelRandom.nextInt());
                                if(seed==333&&shape!=7){
                                    var saved=StockPlayerSlots.write(StockPlayVitals.merge(SAVED,vitals.snapshot()),stock.inventory(),0);
                                    var folder=temp.resolve("players");var uuid=new UUID(77,shape+1);
                                    new PlayerSaveFiles(folder,Clock.systemUTC()).save(uuid,saved);
                                    var cold=new PlayerSaveFiles(folder,Clock.systemUTC()).load(uuid).orElseThrow().data();
                                    var restored=new StockPlayInventoryOwner(cold,0,()->true);var v=new StockPlayVitals(cold);
                                    var original=stock.inventory().worn(Equipment.CHEST);var read=restored.inventory().worn(Equipment.CHEST);
                                    check(StockItemData.toSavedPlay(original).equals(StockItemData.toSavedPlay(read))&&v.fallDistance()==vitals.fallDistance(),
                                            "cold glider physical wear and fall "+shape+" stacks "+original+"/"+read+" fall "+v.fallDistance()+"/"+vitals.fallDistance());
                                    physical++;
                                }
                                check(old.item()==stock.inventory().worn(Equipment.CHEST).item(),"retained worn item identity");
                            }
                            String actual=shape+"\t480\t"+bytes.size()+"\t"+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
                            check(actual.equals(reference.get(shape)),"native cadence actual "+actual+" expected "+reference.get(shape));
                        }
                        check(listener.equals(hooks.world().blockEntity(SENSOR).orElseThrow().children().get("listener")),"native player glide listener");
                        hooks.world().flush();
                    }finally{for(var h:holds)h.close();}
                }
            }
            try(var file=AnvilRegionFile.openReadOnly(terrain(root),0,0)){
                var doc=ChunkNbtDocument.read(file.read(CENTER).orElseThrow());
                var row=(CompoundTag)((ListTag)doc.tag().children().get("block_entities")).elements().getFirst();
                check(listener.equals(row.children().get("listener")),"cold real glide sensor candidate");
            }
            System.out.println("3840 native cadence ticks, "+posts+" real glide posts, "+physical+" physical cold player saves and exact isolated sensor");
        }finally{try(var files=Files.walk(temp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
}
