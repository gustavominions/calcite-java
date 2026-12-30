package calcite.runtime;

import calcite.LocatorStockWorldFixture;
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

/** Actual authored first axe transformer, ordinary hand, saved block/player/sensor owners. */
public final class StockAxeStripOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final UUID PLAYER=new UUID(63,889);
    private static final int ENTITY=73;
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final BlockPos SENSOR=new BlockPos(14,80,10);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final Stack IRON=stack("iron_axe"),COPPER=stack("copper_axe"),SHIELD=stack("shield");
    private record Projection(String name,String axis,int from,int to){}
    private record Scene(Projection projection,BlockPos pos,byte[] sound){}
    private record Native(List<Projection> states,List<Scene> scenes,CompoundTag listener){}
    private static Stack stack(String id){return new Stack(StockItemData.id("minecraft:"+id),1,List.of());}
    private static Stack damaged(Stack tool,int damage){return new Stack(tool.item(),1,List.of(new Change(Component.DAMAGE,new NumberValue(damage))));}
    private static int damage(Stack tool){return ((NumberValue)ITEMS.effective(tool,Component.DAMAGE)).value();}
    private static void eq(Object expected,Object actual){if(!Objects.equals(expected,actual))throw new AssertionError(expected+" != "+actual);}
    private static void bytes(byte[] expected,byte[] actual,String label){
        if(!Arrays.equals(expected,actual))throw new AssertionError(label+" @"+Arrays.mismatch(expected,actual)+"\n"+HexFormat.of().formatHex(expected)+"\n"+HexFormat.of().formatHex(actual));
    }
    private static Native nativeRows()throws Exception{
        var states=new LinkedHashMap<String,Projection>();var scenes=new ArrayList<Scene>();CompoundTag listener=null;
        try(var in=Objects.requireNonNull(StockAxeStripOwnerTest.class.getResourceAsStream("stock-axe-strip-native.tsv"))){
            for(String line:new String(in.readAllBytes(),StandardCharsets.UTF_8).split("\n")){
                var f=line.split("\t");String key=f[0].equals("listener")?"":f[1]+"/"+f[2];
                switch(f[0]){
                    case "state"->{eq(5,f.length);states.put(key,new Projection(f[1],f[2],Integer.parseInt(f[3]),Integer.parseInt(f[4])));}
                    case "physical"->{eq(7,f.length);scenes.add(new Scene(Objects.requireNonNull(states.get(key)),
                            new BlockPos(Integer.parseInt(f[3]),Integer.parseInt(f[4]),Integer.parseInt(f[5])),HexFormat.of().parseHex(f[6])));}
                    case "listener"->{eq(2,f.length);listener=(CompoundTag)NbtCodec.readNetwork(HexFormat.of().parseHex(f[1]));}
                    default->throw new AssertionError(line);
                }
            }
        }
        eq(75,states.size());eq(25,scenes.size());return new Native(List.copyOf(states.values()),List.copyOf(scenes),Objects.requireNonNull(listener));
    }
    private static void projection(Native expected){
        var axes=List.of("wooden_axe","stone_axe","copper_axe","iron_axe","golden_axe","diamond_axe","netherite_axe");
        int selected=0;
        for(var row:expected.states){
            eq(row.to,StockAxeStrip.target(row.from));eq(-1,StockAxeStrip.target(row.to));
            eq("minecraft:"+row.name+"[axis="+row.axis+"]",R.commandText(row.from));
            eq("minecraft:stripped_"+row.name+"[axis="+row.axis+"]",R.commandText(row.to));
            for(String axe:axes)for(Hand hand:Hand.values()){
                eq(row.to,StockAxeStrip.plan(row.from,stack(axe),hand,null,false,Mode.SURVIVAL));
                eq(-1,StockAxeStrip.plan(row.to,stack(axe),hand,null,false,Mode.SURVIVAL));
                selected++;
            }
            eq(-1,StockAxeStrip.plan(row.from,IRON,Hand.MAIN,SHIELD,false,Mode.SURVIVAL));
            eq(row.to,StockAxeStrip.plan(row.from,IRON,Hand.MAIN,SHIELD,true,Mode.SURVIVAL));
        }
        eq(1050,selected);
        int all=0;for(int s=0;s<R.blockStates().size();s++)if(StockAxeStrip.target(s)>=0)all++;
        eq(75,all);
        System.out.println("75 native axis projections (900 actual native face/provider checks); "+selected+" stock axe/hand selections");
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
                for(var scene:scenes)cells.set(scene.pos.x(),scene.pos.y()&15,scene.pos.z(),scene.projection.from);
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
    private static void use(LiveBlockUseIngress input,BlockPos p,Hand hand,int sequence)throws Exception{
        input.receive(PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(hand.ordinal(),p.pack(),
                PlayerBlockUse.Face.UP.ordinal(),.5f,.75f,.5f,false,false,sequence)),ignored->{},CENTER::equals);
        var acks=new ArrayList<byte[]>();input.beginTick(acks::add);
        eq(1,acks.size());bytes(PlayDiggingBinding.ack(sequence),acks.getFirst(),"ack");
    }
    private static List<LiveBlockPublications.Packet> sounds(LiveBlockPublications pubs)throws Exception{
        var out=new ArrayList<LiveBlockPublications.Packet>();
        for(var packet:pubs.drain()){
            String name=PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(packet.body()).varInt());
            if(name.equals("sound"))out.add(packet);
            if(name.equals("level_event"))throw new AssertionError("strip creates no level particle event");
        }
        return out;
    }
    private static void checkState(LivePlayWorld live,Scene scene,int state){eq(state,live.state(scene.pos).orElseThrow());}
    private static void physical(Path root,Path assets,PinnedVanillaRegistrySnapshot registry,Native expected)throws Exception{
        var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());var statsFile=new PlayerStatisticsFiles(root);
        int wearMain=0,wearOff=0,mainUsed=0,offUsed=0;
        try(var save=SavedWorldStart.open(root)){
            save.registry(registry);var pubs=new LiveBlockPublications();
            try(var world=LocatorStockWorldFixture.factory(assets,registry,pubs,new TickRate()).open(save)){
                world.bindEntityIds(new StockEntityIds(),12345L);var level=world.level(DIM);var holds=new ArrayList<AutoCloseable>();
                level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,
                        new calcite.game.ChunkTickets.Ticket(calcite.game.ChunkTickets.Type.FORCED,31))));
                try{
                    for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)holds.add(level.holdSpawn(new ChunkPos(dx,dz)));
                    for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)load(level,new ChunkPos(dx,dz));
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    var live=world.liveHooks(DIM).orElseThrow();var view=live.world();
                    for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)
                        eq(true,level.blocksTicking(new ChunkPos(dx,dz)));
                    live.productionArrowVibrationSources(world.liveItems(DIM).orElseThrow(),Set.of(PLAYER));
                    eq(0L,view.gameTime());pubs.drain();
                    var first=expected.scenes.getFirst();var current=new AtomicReference<>(motion(first.pos,Mode.SURVIVAL));
                    var shift=new AtomicBoolean();var protectedAt=new AtomicBoolean();var swings=new ArrayList<Hand>();
                    var stock=new StockPlayInventoryOwner(null,0,()->true);stock.ingress().attach();
                    stock.withMode(()->current.get().profile().mode());var stats=new PlayerStatistics(false);stock.bindStatistics(stats);
                    var input=new LiveBlockUseIngress(view,live.blocks(),stock,current::get,shift::get,-64,320,
                            p->true,p->protectedAt.get(),box->true,swings::add,null,false,MovementShapeCatalog.builtin(),PLAYER);
                    input.withPlayerEntity(ENTITY);int seq=1;
                    stock.inventory().setMenuSlot(36,IRON);stock.inventory().setMenuSlot(45,SHIELD);
                    use(input,first.pos,Hand.MAIN,seq++);checkState(view,first,first.projection.from);
                    eq(IRON,stock.held());eq(List.of(),sounds(pubs));eq(List.of(),swings);
                    protectedAt.set(true);shift.set(true);use(input,first.pos,Hand.MAIN,seq++);protectedAt.set(false);
                    eq(IRON,stock.held());eq(List.of(),sounds(pubs));checkState(view,first,first.projection.from);
                    current.set(motion(first.pos,Mode.ADVENTURE));use(input,first.pos,Hand.MAIN,seq++);
                    current.set(motion(first.pos,Mode.SURVIVAL));eq(List.of(),sounds(pubs));checkState(view,first,first.projection.from);
                    var terminal=damaged(IRON,((NumberValue)ITEMS.effective(IRON,Component.MAX_DAMAGE)).value()-1);
                    stock.inventory().setMenuSlot(36,terminal);use(input,first.pos,Hand.MAIN,seq++);
                    eq(terminal,stock.held());eq(List.of(),sounds(pubs));checkState(view,first,first.projection.from);
                    var disabled=new Stack(IRON.item(),1,List.of(new Change(Component.BLOCK_TRANSFORMER,null)));
                    stock.inventory().setMenuSlot(36,disabled);use(input,first.pos,Hand.MAIN,seq++);
                    eq(disabled,stock.held());eq(List.of(),sounds(pubs));checkState(view,first,first.projection.from);
                    stock.inventory().setMenuSlot(36,IRON);
                    // The first successfully accepted main-hand strip is with
                    // the shield still held and sneaking. The offhand is then
                    // its independent actual stock axe for subsequent cases.
                    for(int i=0;i<expected.scenes.size();i++){
                        var scene=expected.scenes.get(i);var hand=i%2==0?Hand.MAIN:Hand.OFF;boolean creative=i==3||i==10;
                        current.set(motion(scene.pos,creative?Mode.CREATIVE:Mode.SURVIVAL));shift.set(i==0);
                        if(i==1)stock.inventory().setMenuSlot(45,COPPER);
                        int slot=hand==Hand.MAIN?36:45;var prior=stock.inventory().menuSlot(slot);
                        use(input,scene.pos,hand,seq++);checkState(view,scene,scene.projection.to);
                        var sound=sounds(pubs);eq(1,sound.size());var packet=sound.getFirst();
                        eq(ENTITY,packet.except());eq(16.0,packet.radius());eq(DIM,packet.dimension());
                        eq(new Vec3(scene.pos.x()+.5,scene.pos.y()+.5,scene.pos.z()+.5),packet.effect());
                        bytes(scene.sound,packet.body(),scene.projection.name);
                        var actual=stock.inventory().menuSlot(slot);eq(damage(prior)+(creative?0:1),damage(actual));
                        if(hand==Hand.MAIN){mainUsed++;if(!creative)wearMain++;}
                        else{offUsed++;if(!creative)wearOff++;}
                        // An already stripped pillar never consumes another wear/sound.
                        use(input,scene.pos,hand,seq++);checkState(view,scene,scene.projection.to);
                        eq(actual,stock.inventory().menuSlot(slot));eq(List.of(),sounds(pubs));
                    }
                    eq(mainUsed+offUsed,25);
                    // Native use_on calls the predicted swing twice in this owner.
                    eq(50,swings.size());eq(wearMain,damage(stock.held()));eq(wearOff,damage(stock.inventory().menuSlot(45)));
                    eq(mainUsed,stats.value("minecraft:used","minecraft:iron_axe"));eq(offUsed,stats.value("minecraft:used","minecraft:copper_axe"));
                    var actualSensor=view.blockEntity(SENSOR).orElseThrow().children().get("listener");
                    eq(expected.listener,actualSensor);
                    files.save(PLAYER,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION))),
                            stock.inventory(),stock.selected()));statsFile.save(PLAYER,stats);view.flush();
                }finally{for(var h:holds)h.close();}
            }
        }
        try(var region=AnvilRegionFile.openReadOnly(terrain(root),0,0)){
            var doc=ChunkNbtDocument.readFrom(region,CENTER).orElseThrow();
            var decoded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true));
            for(var scene:expected.scenes)eq(scene.projection.to,decoded.world().block(scene.pos.x(),scene.pos.y(),scene.pos.z()));
            var sensor=(CompoundTag)((ListTag)doc.tag().children().get("block_entities")).elements().getFirst();
            eq(expected.listener,sensor.children().get("listener"));
        }
        var restored=new StockPlayInventoryOwner(files.load(PLAYER).orElseThrow().data(),0,()->true);
        eq(wearMain,damage(restored.held()));eq(wearOff,damage(restored.inventory().menuSlot(45)));
        var stats=statsFile.load(PLAYER,false).orElseThrow();eq(mainUsed,stats.value("minecraft:used","minecraft:iron_axe"));
        eq(offUsed,stats.value("minecraft:used","minecraft:copper_axe"));
        System.out.println("25 accepted real ordinary strip clicks, 25 exact native positional sound bodies, "+(wearMain+wearOff)+
                " wear; 25 repeat/refusal controls, cold terrain, two hand slots, stats, native source-bearing sensor candidate");
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var expected=nativeRows();projection(expected);var temp=Files.createTempDirectory("stock-axe-strip");var root=temp.resolve("world");
        try{StockWorldInitializer.createFlat(root,assets,42);seed(root,expected.scenes);physical(root,assets,registry,expected);}
        finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
