package calcite.runtime;

import calcite.StockCopperToolFactory;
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

/** Pinned native 13 dry copper family transformations through actual stock ingress and cold MCA. */
public final class StockCopperToolsOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final UUID PLAYER=new UUID(63,889);
    private static final int ENTITY=73;
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos SENSOR=new BlockPos(14,80,14);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final Stack AXE=stack("iron_axe"),SHIELD=stack("shield"),HONEY=new Stack(StockItemData.id("minecraft:honeycomb"),64,List.of());
    private static final BlockPos WET=new BlockPos(14,72,12),BAD_DOOR=new BlockPos(14,80,12),BAD_BULB=new BlockPos(14,88,12);
    private static int state(String name,Map<String,String> props){
        var tags=new HashMap<String,Tag>();props.forEach((k,v)->tags.put(k,new StringTag(v)));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(tags))));
    }
    private static final int WET_STATE=state("exposed_copper_trapdoor",Map.of("waterlogged","true")),
            BAD_DOOR_STATE=state("exposed_copper_door",Map.of("half","lower")),
            BAD_BULB_STATE=state("exposed_copper_bulb",Map.of("powered","true"));
    private record Scene(int action,int family,BlockPos pos,int from,int to,int dy,int other,int nextOther,byte[] sound,byte[] event){}
    private record Native(List<Scene> scenes,Map<BlockPos,Integer> initial,CompoundTag listener,int projections){}
    private static Stack stack(String id){return new Stack(StockItemData.id("minecraft:"+id),1,List.of());}
    private static Stack damaged(Stack tool,int damage){return new Stack(tool.item(),1,List.of(new Change(Component.DAMAGE,new NumberValue(damage))));}
    private static int damage(Stack tool){return ((NumberValue)ITEMS.effective(tool,Component.DAMAGE)).value();}
    private static void eq(Object expected,Object actual){if(!Objects.equals(expected,actual))throw new AssertionError(expected+" != "+actual);}
    private static void bytes(byte[] expected,byte[] actual,String label){if(!Arrays.equals(expected,actual))throw new AssertionError(label+" @"+Arrays.mismatch(expected,actual)+" "+HexFormat.of().formatHex(expected)+" != "+HexFormat.of().formatHex(actual));}
    private static Native nativeRows()throws Exception{
        var scenes=new ArrayList<Scene>();var initial=new HashMap<BlockPos,Integer>();var keys=new HashMap<String,Scene>();
        CompoundTag listener=null;int projections=0,dry=0,positive=0;var all=new HashSet<Integer>();
        try(var in=Objects.requireNonNull(StockCopperToolsOwnerTest.class.getResourceAsStream("stock-copper-tools-native.tsv"))){
            for(String line:new String(in.readAllBytes(),StandardCharsets.UTF_8).split("\n")){
                var f=line.split("\t");switch(f[0]){
                    case "D"->{int s=Integer.parseInt(f[1]);eq(true,all.add(s));boolean wet=Boolean.parseBoolean(f[4]);projections++;
                        for(boolean wax:new boolean[]{false,true}){
                            int nativeState=Integer.parseInt(f[wax?3:2]);var projected=StockCopperTools.projection(s,wax);eq(nativeState,projected==null?-1:projected.state());
                            var choices=wax?List.of(HONEY):List.of(stack("wooden_axe"),stack("stone_axe"),stack("copper_axe"),AXE,stack("golden_axe"),stack("diamond_axe"),stack("netherite_axe"));
                            for(var tool:choices)for(Hand hand:Hand.values()){
                                var p=StockCopperTools.plan(s,tool,hand,null,false,Mode.SURVIVAL);eq(wet?null:projected,p);
                                if(hand==Hand.MAIN){eq(wet||!wax?null:projected,StockCopperTools.plan(s,tool,hand,SHIELD,false,Mode.SURVIVAL));eq(wet?null:projected,StockCopperTools.plan(s,tool,hand,SHIELD,true,Mode.SURVIVAL));}
                            }
                            if(!wet&&projected!=null)positive++;
                        }
                        if(!wet)dry++;
                    }
                    case "P"->{var row=new Scene(Integer.parseInt(f[1]),Integer.parseInt(f[2]),new BlockPos(Integer.parseInt(f[3]),Integer.parseInt(f[4]),Integer.parseInt(f[5])),Integer.parseInt(f[6]),Integer.parseInt(f[7]),Integer.parseInt(f[8]),Integer.parseInt(f[9]),Integer.parseInt(f[10]),HexFormat.of().parseHex(f[11]),HexFormat.of().parseHex(f[12]));scenes.add(row);keys.put(f[1]+"/"+f[2],row);initial.put(row.pos,row.from);}
                    case "B"->{var scene=keys.get(f[1]+"/"+f[2]);initial.put(scene.pos.offset(Integer.parseInt(f[3]),Integer.parseInt(f[4]),Integer.parseInt(f[5])),Integer.parseInt(f[6]));}
                    case "S"->{eq(projections,Integer.parseInt(f[1]));eq(scenes.size(),Integer.parseInt(f[2]));listener=(CompoundTag)NbtCodec.readNetwork(HexFormat.of().parseHex(f[3]));}
                    default->throw new AssertionError(line);
                }
            }
        }
        initial.put(WET,WET_STATE);initial.put(BAD_DOOR,BAD_DOOR_STATE);initial.put(BAD_BULB,BAD_BULB_STATE);
        eq(39,scenes.size());eq(projections,all.size());for(int state=0;state<R.blockStates().size();state++)eq(all.contains(state),StockCopperTools.handles(state));
        System.out.println(projections+" native stock copper states, "+dry+" dry ("+positive+" direct positive), "+(projections*16)+" stock material/hand checks");
        return new Native(scenes,initial,Objects.requireNonNull(listener),projections);
    }
    private static Path terrain(Path root){return root.resolve("dimensions/minecraft/overworld/region");}
    private static CompoundTag emptySensor(){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_sensor"),"x",new IntTag(SENSOR.x()),
                "y",new IntTag(SENSOR.y()),"z",new IntTag(SENSOR.z()),"last_vibration_frequency",new IntTag(0),
                "listener",new CompoundTag(Map.of("selector",new CompoundTag(Map.of("tick",new LongTag(-1))),"event_delay",new IntTag(0)))));
    }
    private static void seed(Path root,Map<BlockPos,Integer> initial)throws Exception{
        for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++){
            var p=new ChunkPos(dx,dz);var doc=ChunkNbtDocument.createFull(p,-4);var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
            if(p.equals(CENTER)){
                fields.put("block_entities",new ListTag(10,List.of(emptySensor())));doc=doc.withTag(new CompoundTag(fields));
                var sections=new TreeMap<Integer,RuntimePalette>();
                for(var entry:initial.entrySet()){
                    var at=entry.getKey();var cells=sections.computeIfAbsent(at.y()>>4,ignored->new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0));
                    cells.set(at.x(),at.y()&15,at.z(),entry.getValue());
                }
                sections.computeIfAbsent(SENSOR.y()>>4,ignored->new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0)).set(SENSOR.x(),SENSOR.y()&15,SENSOR.z(),R.blockStates().decode(new StringTag("minecraft:sculk_sensor")));
                for(var row:sections.entrySet())doc=doc.withSection(ChunkSectionNbt.create(row.getKey()).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),row.getValue()));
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
    private static void use(LiveBlockUseIngress input,BlockPos p,Hand hand,int sequence)throws Exception{
        input.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(hand.ordinal(),p.pack(),
                PlayerBlockUse.Face.UP.ordinal(),.5f,.75f,.5f,false,false,sequence)),ignored->{},CENTER::equals);
        var acks=new ArrayList<byte[]>();input.beginTick(acks::add);
        eq(1,acks.size());bytes(PlayDiggingBinding.ack(sequence),acks.getFirst(),"ack");
    }
    private static List<LiveBlockPublications.Packet> feedback(LiveBlockPublications pubs)throws Exception{
        var out=new ArrayList<LiveBlockPublications.Packet>();for(var packet:pubs.drain()){
            String name=PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(packet.body()).varInt());
            if(name.equals("sound")||name.equals("level_event"))out.add(packet);
        }return out;
    }
    private static void physical(Path root,Path assets,PinnedVanillaRegistrySnapshot registry,Native expected)throws Exception{
        var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());var statsFile=new PlayerStatisticsFiles(root);int axeUse=0,axeWear=0,honeyUse=0,honeyWear=0;
        var finalStates=new HashMap<BlockPos,Integer>();Stack axe=AXE,honey=HONEY;
        try(var save=SavedWorldStart.open(root)){
            save.registry(registry);var pubs=new LiveBlockPublications();var edits=new ArrayList<LiveChunkEditor.Edit>();
            try(var world=StockCopperToolFactory.create(assets,registry,pubs,new TickRate(),(dimension,edit)->{if(DIM.equals(dimension)&&edit.block()!=null)edits.add(edit);}).open(save)){
                world.bindEntityIds(new StockEntityIds(),12345L);var level=world.level(DIM);var holds=new ArrayList<AutoCloseable>();
                level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new calcite.game.ChunkTickets.Ticket(calcite.game.ChunkTickets.Type.FORCED,31))));
                try{
                    for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)holds.add(level.holdSpawn(new ChunkPos(dx,dz)));
                    for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)load(level,new ChunkPos(dx,dz));
                    level.promoteWaitingBodies();level.settleBetweenTicks();var live=world.liveHooks(DIM).orElseThrow();var view=live.world();
                    var entities=world.liveItems(DIM).orElseThrow();live.productionArrowVibrationSources(entities,Set.of(PLAYER));
                    var levelRng=(StockLevelRandom)world.commandLootRandom(DIM).orElseThrow();var nativeInitial=levelRng.snapshot();eq(new StockLevelRandom(7241).snapshot(),nativeInitial);pubs.drain();edits.clear();
                    var first=expected.scenes.getFirst();var current=new AtomicReference<>(motion(first.pos,Mode.SURVIVAL));var shift=new AtomicBoolean();var protection=new AtomicBoolean();var swings=new ArrayList<Hand>();
                    var stock=new StockPlayInventoryOwner(null,0,()->true);stock.ingress().attach();stock.withMode(()->current.get().profile().mode());var statistics=new PlayerStatistics(false);stock.bindStatistics(statistics);
                    var input=new LiveBlockUseIngress(view,live.blocks(),stock,current::get,shift::get,-64,320,p->true,p->protection.get(),box->true,swings::add,entities,false,MovementShapeCatalog.builtin(),PLAYER);input.withPlayerEntity(ENTITY);int seq=1;
                    stock.inventory().setMenuSlot(36,AXE);stock.inventory().setMenuSlot(45,SHIELD);use(input,first.pos,Hand.MAIN,seq++);eq(first.from,view.state(first.pos).orElseThrow());eq(AXE,stock.held());eq(List.of(),feedback(pubs));
                    shift.set(true);protection.set(true);use(input,first.pos,Hand.MAIN,seq++);protection.set(false);eq(first.from,view.state(first.pos).orElseThrow());eq(List.of(),feedback(pubs));
                    current.set(motion(first.pos,Mode.ADVENTURE));use(input,first.pos,Hand.MAIN,seq++);current.set(motion(first.pos,Mode.SURVIVAL));eq(first.from,view.state(first.pos).orElseThrow());
                    var terminal=damaged(AXE,((NumberValue)ITEMS.effective(AXE,Component.MAX_DAMAGE)).value()-1);stock.inventory().setMenuSlot(36,terminal);use(input,first.pos,Hand.MAIN,seq++);eq(terminal,stock.held());eq(first.from,view.state(first.pos).orElseThrow());
                    var patched=new Stack(AXE.item(),1,List.of(new Change(Component.BLOCK_TRANSFORMER,null)));stock.inventory().setMenuSlot(36,patched);use(input,first.pos,Hand.MAIN,seq++);eq(patched,stock.held());eq(first.from,view.state(first.pos).orElseThrow());
                    stock.inventory().setMenuSlot(36,AXE);
                    for(var bad:List.of(WET,BAD_DOOR,BAD_BULB)){
                        current.set(motion(bad,Mode.SURVIVAL));int before=expected.initial.get(bad);use(input,bad,Hand.MAIN,seq++);
                        eq(before,view.state(bad).orElseThrow());eq(AXE,stock.held());finalStates.put(bad,before);
                    }
                    eq(List.of(),feedback(pubs));eq(List.of(),edits);eq(List.of(),swings);eq(nativeInitial,levelRng.snapshot());
                    int doors=0;
                    for(var scene:expected.scenes){
                        Hand hand=scene.family%2==0?Hand.MAIN:Hand.OFF;int slot=hand==Hand.MAIN?36:45;boolean wax=scene.action==2,creative=scene.family%5==4;
                        var tool=wax?honey:axe;current.set(motion(scene.pos,creative?Mode.CREATIVE:Mode.SURVIVAL));
                        // Native honeycomb does not inherit axe main-hand blocking intent.
                        boolean shieldWax=wax&&scene.family==0;shift.set(!shieldWax);stock.inventory().setMenuSlot(slot,tool);
                        stock.inventory().setMenuSlot(hand==Hand.MAIN?45:36,shieldWax?SHIELD:null);
                        eq(scene.from,view.state(scene.pos).orElseThrow());if(scene.other>=0)eq(scene.other,view.state(scene.pos.offset(0,scene.dy,0)).orElseThrow());
                        use(input,scene.pos,hand,seq++);eq(scene.to,view.state(scene.pos).orElseThrow());finalStates.put(scene.pos,scene.to);
                        eq(nativeInitial,levelRng.snapshot());var observed=feedback(pubs);eq(2,observed.size());
                        for(int n=0;n<2;n++){var packet=observed.get(n);eq(ENTITY,packet.except());eq(DIM,packet.dimension());
                            bytes(wax?(n==0?scene.event:scene.sound):(n==0?scene.sound:scene.event),packet.body(),"copper feedback "+scene.action+"/"+scene.family+"/"+n);}
                        var actual=stock.inventory().menuSlot(slot);
                        if(wax){honeyUse++;if(!creative)honeyWear++;eq(tool.count()-(creative?0:1),actual.count());honey=actual;}
                        else{axeUse++;if(!creative)axeWear++;eq(damage(tool)+(creative?0:1),damage(actual));axe=actual;}
                        if(scene.other>=0){var other=scene.pos.offset(0,scene.dy,0);eq(scene.nextOther,view.state(other).orElseThrow());finalStates.put(other,scene.nextOther);doors++;
                            var pair=edits.stream().filter(e->e.block().packedPosition()==scene.pos.pack()||e.block().packedPosition()==other.pack()).toList();
                            eq(2,pair.size());eq(scene.pos.pack(),pair.get(0).block().packedPosition());eq(scene.to,pair.get(0).block().stateId());
                            eq(other.pack(),pair.get(1).block().packedPosition());eq(scene.nextOther,pair.get(1).block().stateId());
                        }
                        edits.clear();
                    }
                    eq(3,doors);eq(78,swings.size());eq(axeWear,damage(axe));eq(64-honeyWear,honey.count());
                    eq(axeUse,statistics.value("minecraft:used","minecraft:iron_axe"));eq(honeyUse,statistics.value("minecraft:used","minecraft:honeycomb"));
                    eq(expected.listener,view.blockEntity(SENSOR).orElseThrow().children().get("listener"));
                    stock.inventory().setMenuSlot(36,axe);stock.inventory().setMenuSlot(45,honey);
                    files.save(PLAYER,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION))),stock.inventory(),stock.selected()));statsFile.save(PLAYER,statistics);view.flush();
                }finally{for(var h:holds)h.close();}
            }
        }
        try(var region=AnvilRegionFile.openReadOnly(terrain(root),0,0)){
            var doc=ChunkNbtDocument.readFrom(region,CENTER).orElseThrow();var decoded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true));
            for(var row:finalStates.entrySet()){var at=row.getKey();eq(row.getValue(),decoded.world().block(at.x(),at.y(),at.z()));}
            var sensor=(CompoundTag)((ListTag)doc.tag().children().get("block_entities")).elements().getFirst();eq(expected.listener,sensor.children().get("listener"));
        }
        var restored=new StockPlayInventoryOwner(files.load(PLAYER).orElseThrow().data(),0,()->true);eq(axe,restored.held());eq(honey,restored.inventory().menuSlot(45));
        var stats=statsFile.load(PLAYER,false).orElseThrow();eq(axeUse,stats.value("minecraft:used","minecraft:iron_axe"));eq(honeyUse,stats.value("minecraft:used","minecraft:honeycomb"));
        System.out.println("39 actual copper tool clicks/78 exact native feedback packets, 3 two-half door updates in native clicked/follow order, cold 42 changed and 3 refused block states and player hand/stat/sensor rows; 8 untouched ingress refusals");
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));var expected=nativeRows();var temp=Files.createTempDirectory("stock-copper-tools");var root=temp.resolve("world");
        try{StockWorldInitializer.createFlat(root,assets,42);seed(root,expected.initial);physical(root,assets,registry,expected);}
        finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
