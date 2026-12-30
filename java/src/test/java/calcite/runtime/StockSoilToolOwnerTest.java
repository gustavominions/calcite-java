package calcite.runtime;

import calcite.StockSoilToolFactory;
import calcite.game.*;
import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.BlockPos;
import calcite.game.PlayerBlockUse.Hand;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.*;

/** Actual authenticated stock soil click, exact native provider/drop/level RNG and cold owners. */
public final class StockSoilToolOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final UUID PLAYER=new UUID(63,889);
    private static final int ENTITY=73;
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos SENSOR=new BlockPos(14,80,13);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final Stack HOE=stack("iron_hoe"),SHOVEL=stack("copper_shovel"),SHIELD=stack("shield");
    private record Scene(int id,int tool,BlockPos pos,int before,int above,int face,int after,boolean drops,long seed,byte[] sound){}
    private record Native(List<Scene> scenes,Map<Integer,CompoundTag> items,Map<Integer,Long> random,long a,long b,int sounds,CompoundTag listener){}
    private static Stack stack(String id){return new Stack(StockItemData.id("minecraft:"+id),1,List.of());}
    private static Stack damaged(Stack tool,int damage){return new Stack(tool.item(),1,List.of(new Change(Component.DAMAGE,new NumberValue(damage))));}
    private static int damage(Stack tool){return ((NumberValue)ITEMS.effective(tool,Component.DAMAGE)).value();}
    private static void eq(Object expected,Object actual){if(!Objects.equals(expected,actual))throw new AssertionError(expected+" != "+actual);}
    private static void bytes(byte[] expected,byte[] actual,String label){if(!Arrays.equals(expected,actual))throw new AssertionError(label+" @"+Arrays.mismatch(expected,actual)+" "+HexFormat.of().formatHex(expected)+" != "+HexFormat.of().formatHex(actual));}
    private static Native nativeRows()throws Exception{
        var scenes=new ArrayList<Scene>();var roots=new LinkedHashMap<Integer,CompoundTag>();var random=new HashMap<Integer,Long>();
        CompoundTag listener=null;long a=0,b=0;int sounds=0,checks=0,positive=0;
        try(var in=Objects.requireNonNull(StockSoilToolOwnerTest.class.getResourceAsStream("stock-soil-tool-native.tsv"))){
            for(String line:new String(in.readAllBytes(),StandardCharsets.UTF_8).split("\n")){
                var f=line.split("\t");switch(f[0]){
                    case "D"->{boolean hoe=f[1].equals("0");int from=Integer.parseInt(f[2]),above=Integer.parseInt(f[3]);var face=PlayerBlockUse.Face.values()[Integer.parseInt(f[4])];
                        int target=Integer.parseInt(f[6]);var plan=StockSoilTool.transform(from,above,face,hoe);eq(target,plan==null?-1:plan.state());
                        if(plan!=null){positive++;eq(plan.roots(),f[5].equals("1"));}
                        for(String material:List.of("wooden","stone","copper","iron","golden","diamond","netherite"))for(Hand hand:Hand.values()){
                            var tool=stack(material+(hoe?"_hoe":"_shovel"));var p=StockSoilTool.plan(from,above,face,tool,hand,null,false,Mode.SURVIVAL);eq(plan,p);
                            if(hand==Hand.MAIN){eq(null,StockSoilTool.plan(from,above,face,tool,hand,SHIELD,false,Mode.SURVIVAL));eq(plan,StockSoilTool.plan(from,above,face,tool,hand,SHIELD,true,Mode.SURVIVAL));}
                        }
                        checks++;
                    }
                    case "P"->scenes.add(new Scene(Integer.parseInt(f[1]),Integer.parseInt(f[2]),new BlockPos(Integer.parseInt(f[3]),Integer.parseInt(f[4]),Integer.parseInt(f[5])),Integer.parseInt(f[6]),Integer.parseInt(f[7]),Integer.parseInt(f[8]),Integer.parseInt(f[9]),Boolean.parseBoolean(f[10]),Long.parseLong(f[11]),f[12].equals("-")?null:HexFormat.of().parseHex(f[12])));
                    case "I"->{int id=Integer.parseInt(f[1]);roots.put(id,(CompoundTag)NbtCodec.readNetwork(HexFormat.of().parseHex(f[3])));random.put(id,Long.parseLong(f[4]));}
                    case "S"->{eq(roots.size(),Integer.parseInt(f[2]));a=Long.parseLong(f[3]);b=Long.parseLong(f[4]);sounds=Integer.parseInt(f[5]);listener=(CompoundTag)NbtCodec.readNetwork(HexFormat.of().parseHex(f[6]));}
                    default->throw new AssertionError(line);
                }
            }
        }
        eq(432,checks);eq(24,scenes.size());eq(6,roots.size());
        System.out.println(checks+" actual native transformer decisions ("+positive+" positive), "+checks*14+" material/hand checks");
        return new Native(List.copyOf(scenes),roots,random,a,b,sounds,Objects.requireNonNull(listener));
    }
    private static Path terrain(Path root){return root.resolve("dimensions/minecraft/overworld/region");}
    private static CompoundTag emptySensor(){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_sensor"),"x",new IntTag(SENSOR.x()),
                "y",new IntTag(SENSOR.y()),"z",new IntTag(SENSOR.z()),"last_vibration_frequency",new IntTag(0),
                "listener",new CompoundTag(Map.of("selector",new CompoundTag(Map.of("tick",new LongTag(-1))),"event_delay",new IntTag(0)))));
    }
    private static void seed(Path root,List<Scene> scenes)throws Exception{
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
            var p=new ChunkPos(dx,dz);var doc=ChunkNbtDocument.createFull(p,-4);
            var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
            if(p.equals(CENTER)){
                fields.put("block_entities",new ListTag(10,List.of(emptySensor())));
                doc=doc.withTag(new CompoundTag(fields));
                var cells=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
                for(var scene:scenes){cells.set(scene.pos.x(),scene.pos.y()&15,scene.pos.z(),scene.before);cells.set(scene.pos.x(),(scene.pos.y()+1)&15,scene.pos.z(),scene.above);}
                cells.set(SENSOR.x(),SENSOR.y()&15,SENSOR.z(),R.blockStates().decode(new StringTag("minecraft:sculk_sensor")));
                doc=doc.withSection(ChunkSectionNbt.create(5).withPalette(cells.kind(),R.blockStates(),cells));
            }else doc=doc.withTag(new CompoundTag(fields));
            try(var region=AnvilRegionFile.open(terrain(root),p.regionX(),p.regionZ(),true)){doc.writeTo(region,AnvilCompression.DEFLATE,1);}
        }
    }
    private static AuthoritativeMovement.Snapshot motion(BlockPos p,Mode mode){
        var at=new Vec3(p.x()+.5,p.y(),p.z()-.5);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(at,zero,true,false,false,false,null,false);
        return new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                new AuthoritativeMovement.Profile(mode,AuthoritativeMovement.Abilities.SURVIVAL,AuthoritativeMovement.Posture.ON_FOOT,
                        AuthoritativeMovement.Body.PLAYER),at,at,zero,0,0,0,false,0,true,false);
    }
    private static void load(TicketedStockLevel level,ChunkPos p)throws Exception{
        long end=System.nanoTime()+30_000_000_000L;
        while(!level.available(p)){
            level.settleBetweenTicks();level.startWork(p,true);level.startWork(p,false);
            if(System.nanoTime()>end)throw new AssertionError("held log column unavailable "+p);Thread.sleep(1);
        }
    }
    private static void use(LiveBlockUseIngress input,BlockPos p,Hand hand,int face,int sequence)throws Exception{
        input.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(hand.ordinal(),p.pack(),
                face,.5f,.75f,.5f,false,false,sequence)),ignored->{},CENTER::equals);
        var acks=new ArrayList<byte[]>();input.beginTick(acks::add);
        eq(1,acks.size());bytes(PlayDiggingBinding.ack(sequence),acks.getFirst(),"ack");
    }
    private static List<LiveBlockPublications.Packet> sounds(LiveBlockPublications pubs)throws Exception{
        var out=new ArrayList<LiveBlockPublications.Packet>();
        for(var packet:pubs.drain()){
            String name=PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(packet.body()).varInt());
            if(name.equals("sound"))out.add(packet);
            if(name.equals("level_event"))throw new AssertionError("soil transformer creates no level particle event");
        }
        return out;
    }
    private static void checkState(LivePlayWorld live,Scene scene,int state){eq(state,live.state(scene.pos).orElseThrow());}
    private static void physical(Path root,Path assets,PinnedVanillaRegistrySnapshot registry,Native expected)throws Exception{
        var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());var statsFile=new PlayerStatisticsFiles(root);
        var finalStates=new HashMap<BlockPos,Integer>();int usedHoe=0,usedShovel=0,wearHoe=0,wearShovel=0;var bodyRows=new LinkedHashMap<UUID,CompoundTag>();
        try(var save=SavedWorldStart.open(root)){
            save.registry(registry);var pubs=new LiveBlockPublications();
            try(var world=StockSoilToolFactory.create(assets,registry,pubs,new TickRate()).open(save)){
                world.bindEntityIds(new StockEntityIds(),12345L);var level=world.level(DIM);var holds=new ArrayList<AutoCloseable>();
                level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new calcite.game.ChunkTickets.Ticket(calcite.game.ChunkTickets.Type.FORCED,31))));
                try{
                    for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)holds.add(level.holdSpawn(new ChunkPos(dx,dz)));
                    for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)load(level,new ChunkPos(dx,dz));
                    level.promoteWaitingBodies();level.settleBetweenTicks();var live=world.liveHooks(DIM).orElseThrow();var view=live.world();
                    var entities=world.liveItems(DIM).orElseThrow();entities.activate(CENTER);live.productionArrowVibrationSources(entities,Set.of(PLAYER));
                    var loot=world.blockLoot().orElseThrow();eq(true,loot.stockSoilRootsReady());
                    var seqs=world.randomSequences().orElseThrow();var levelRng=(StockLevelRandom)world.commandLootRandom(DIM).orElseThrow();
                    eq(new StockLevelRandom(7241).snapshot(),levelRng.snapshot());eq(0L,view.gameTime());pubs.drain();
                    var first=expected.scenes.getFirst();var current=new AtomicReference<>(motion(first.pos,Mode.SURVIVAL));var shift=new AtomicBoolean();var protection=new AtomicBoolean();var drops=new AtomicBoolean(true);var swings=new ArrayList<Hand>();
                    var stock=new StockPlayInventoryOwner(null,0,()->true);stock.ingress().attach();stock.withMode(()->current.get().profile().mode());
                    var statistics=new PlayerStatistics(false);stock.bindStatistics(statistics);
                    var input=new LiveBlockUseIngress(view,live.blocks(),stock,current::get,shift::get,-64,320,p->true,p->protection.get(),box->true,swings::add,entities,false,MovementShapeCatalog.builtin(),PLAYER);
                    input.withPlayerEntity(ENTITY);input.withCakeLoot(loot,drops::get);int ack=1;var initial=levelRng.snapshot();
                    stock.inventory().setMenuSlot(36,HOE);stock.inventory().setMenuSlot(45,SHIELD);
                    use(input,first.pos,Hand.MAIN,first.face,ack++);checkState(view,first,first.before);eq(HOE,stock.held());eq(List.of(),sounds(pubs));
                    shift.set(true);protection.set(true);use(input,first.pos,Hand.MAIN,first.face,ack++);protection.set(false);checkState(view,first,first.before);eq(List.of(),sounds(pubs));
                    current.set(motion(first.pos,Mode.ADVENTURE));use(input,first.pos,Hand.MAIN,first.face,ack++);current.set(motion(first.pos,Mode.SURVIVAL));checkState(view,first,first.before);
                    var terminal=damaged(HOE,((NumberValue)ITEMS.effective(HOE,Component.MAX_DAMAGE)).value()-1);stock.inventory().setMenuSlot(36,terminal);use(input,first.pos,Hand.MAIN,first.face,ack++);eq(terminal,stock.held());checkState(view,first,first.before);
                    var disabled=new Stack(HOE.item(),1,List.of(new Change(Component.BLOCK_TRANSFORMER,null)));stock.inventory().setMenuSlot(36,disabled);use(input,first.pos,Hand.MAIN,first.face,ack++);eq(disabled,stock.held());checkState(view,first,first.before);
                    eq(initial,levelRng.snapshot());eq(List.of(),seqs.completionNames());eq(0,entities.views().size());eq(List.of(),sounds(pubs));eq(List.of(),swings);
                    stock.inventory().setMenuSlot(36,HOE);stock.inventory().setMenuSlot(45,SHOVEL);
                    int count=0;
                    for(var scene:expected.scenes){
                        boolean creative=scene.id%5==4;Hand hand=scene.tool==0?Hand.MAIN:Hand.OFF;int slot=hand==Hand.MAIN?36:45;
                        current.set(motion(scene.pos,creative?Mode.CREATIVE:Mode.SURVIVAL));drops.set(scene.drops);shift.set(false);
                        var prior=stock.inventory().menuSlot(slot);use(input,scene.pos,hand,scene.face,ack++);
                        finalStates.put(scene.pos,scene.after<0?scene.before:scene.after);checkState(view,scene,finalStates.get(scene.pos));
                        eq(scene.seed,levelRng.snapshot().seed());var emitted=sounds(pubs);
                        if(scene.after<0){eq(prior,stock.inventory().menuSlot(slot));eq(List.of(),emitted);continue;}
                        count++;eq(1,emitted.size());var packet=emitted.getFirst();eq(ENTITY,packet.except());eq(DIM,packet.dimension());
                        bytes(scene.sound,packet.body(),"soil sound "+scene.id);
                        eq(damage(prior)+(creative?0:1),damage(stock.inventory().menuSlot(slot)));
                        if(hand==Hand.MAIN){usedHoe++;if(!creative)wearHoe++;}else{usedShovel++;if(!creative)wearShovel++;}
                        var rootBody=expected.items.get(scene.id);if(rootBody!=null){
                            var uuid=EntityUuids.read(rootBody.children().get("UUID"));var item=entities.views().stream().filter(v->uuid.equals(v.uuid())).findFirst().orElseThrow();
                            var pos=(ListTag)rootBody.children().get("Pos");var vel=(ListTag)rootBody.children().get("Motion");
                            eq(item.position(),vec(pos));eq(item.velocity(),vec(vel));
                            eq(expected.random.get(scene.id),entities.bodyRandomState(uuid).orElseThrow().seed());
                            bodyRows.put(uuid,rootBody);
                        }
                    }
                    eq(count,expected.sounds);eq(count*2,swings.size());eq(wearHoe,damage(stock.held()));eq(wearShovel,damage(stock.inventory().menuSlot(45)));
                    eq(usedHoe,statistics.value("minecraft:used","minecraft:iron_hoe"));eq(usedShovel,statistics.value("minecraft:used","minecraft:copper_shovel"));
                    eq(List.of(StockSoilTool.TABLE),seqs.completionNames());var row=(CompoundTag)((CompoundTag)seqs.packed().children().get("sequences")).children().get(StockSoilTool.TABLE);
                    eq(List.of(expected.a,expected.b),Arrays.stream(((LongArrayTag)row.children().get("source")).value()).boxed().toList());
                    eq(expected.listener,view.blockEntity(SENSOR).orElseThrow().children().get("listener"));
                    eq(6,entities.views().size());entities.flush(123,()->{});view.flush();
                    files.save(PLAYER,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION))),stock.inventory(),stock.selected()));statsFile.save(PLAYER,statistics);
                }finally{for(var h:holds)h.close();}
            }
        }
        try(var region=AnvilRegionFile.openReadOnly(terrain(root),0,0)){
            var doc=ChunkNbtDocument.readFrom(region,CENTER).orElseThrow();var decoded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true));
            for(var row:finalStates.entrySet()){var p=row.getKey();eq(row.getValue(),decoded.world().block(p.x(),p.y(),p.z()));}
            var sensor=(CompoundTag)((ListTag)doc.tag().children().get("block_entities")).elements().getFirst();eq(expected.listener,sensor.children().get("listener"));
        }
        var cold=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities")).read(CENTER);eq(6,cold.entities().size());
        for(var item:cold.entities()){var nativeBody=bodyRows.get(EntityUuids.read(item.children().get("UUID")));eq(Objects.requireNonNull(nativeBody),item);}
        var restored=new StockPlayInventoryOwner(files.load(PLAYER).orElseThrow().data(),0,()->true);eq(wearHoe,damage(restored.held()));eq(wearShovel,damage(restored.inventory().menuSlot(45)));
        var stats=statsFile.load(PLAYER,false).orElseThrow();eq(usedHoe,stats.value("minecraft:used","minecraft:iron_hoe"));eq(usedShovel,stats.value("minecraft:used","minecraft:copper_shovel"));
        try(var reopened=SavedWorldStart.open(root)){var sequences=reopened.prepareStockRandomSequences().values();eq(List.of(StockSoilTool.TABLE),sequences.completionNames());}
        System.out.println(expected.sounds+" actual source-owned clicks/native sounds; 6 exact native moving-item sidecars; cold terrain/player/stats/named sequence/source sensor; 5 untouched ingress refusals");
    }
    private static Vec3 vec(ListTag tag){var e=tag.elements();return new Vec3(((DoubleTag)e.get(0)).value(),((DoubleTag)e.get(1)).value(),((DoubleTag)e.get(2)).value());}
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));var expected=nativeRows();var temp=Files.createTempDirectory("stock-soil-tool");var root=temp.resolve("world");
        try{StockWorldInitializer.createFlat(root,assets,42);seed(root,expected.scenes);physical(root,assets,registry,expected);}
        finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
