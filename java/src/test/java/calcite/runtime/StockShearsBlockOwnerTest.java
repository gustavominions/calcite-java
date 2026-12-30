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
import java.io.IOException;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.*;

/** Native shears crop/guarded carving through ordinary stock ingress, physical body and cold owners. */
public final class StockShearsBlockOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final UUID PLAYER=new UUID(63,889);
    private static final int ENTITY=73;
    private static final ChunkPos CENTER=new ChunkPos(0,0),PUMPKINS=new ChunkPos(4,0);
    private static final BlockPos PUMPKIN_SENSOR=new BlockPos(78,80,14), GOLEM=new BlockPos(68,96,12), MATURE=new BlockPos(5,64,12);
    private static final BlockPos SENSOR=new BlockPos(14,56,14);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final Stack SHEARS=stack("shears");
    private record Crop(int id,BlockPos pos,int before,int after,int support,int water,byte[] sound){}
    private record Pumpkin(int id,BlockPos pos,int before,int after,int face,float yaw,int toward,long level,long privateRng,byte[] sound,CompoundTag body){}
    private record Native(List<Crop> crops,List<Pumpkin> pumpkins,long seqA,long seqB,CompoundTag cropListener,CompoundTag pumpkinListener){}
    private static Stack stack(String id){return new Stack(StockItemData.id("minecraft:"+id),1,List.of());}
    private static Stack damaged(Stack tool,int damage){return new Stack(tool.item(),1,List.of(new Change(Component.DAMAGE,new NumberValue(damage))));}
    private static int damage(Stack tool){return ((NumberValue)ITEMS.effective(tool,Component.DAMAGE)).value();}
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static void eq(Object expected,Object actual){if(!Objects.equals(expected,actual))throw new AssertionError(expected+" != "+actual);}
    private static void bytes(byte[] expected,byte[] actual,String label){if(!Arrays.equals(expected,actual))throw new AssertionError(label+" @"+Arrays.mismatch(expected,actual)+" "+HexFormat.of().formatHex(expected)+" != "+HexFormat.of().formatHex(actual));}
    private static CompoundTag decode(String hex)throws IOException{return (CompoundTag)NbtCodec.readNetwork(HexFormat.of().parseHex(hex));}
    private static Native nativeRows()throws Exception{
        var crops=new ArrayList<Crop>();var pumpkins=new ArrayList<Pumpkin>();var guards=new HashMap<Integer,Map<BlockPos,Integer>>();var center=new BlockPos(0,0,0);
        CompoundTag cropListener=null,pumpkinListener=null;long a=0,b=0;int states=0,positive=0,guardCount=0,noGolem=0;
        try(var in=Objects.requireNonNull(StockShearsBlockOwnerTest.class.getResourceAsStream("stock-shears-block-native.tsv"))){
            for(String line:new String(in.readAllBytes(),StandardCharsets.UTF_8).split("\n")){
                var f=line.split("\t");switch(f[0]){
                    case "D"->{int from=Integer.parseInt(f[1]),after=Integer.parseInt(f[2]);eq(after,StockShearsBlock.grown(from));states++;if(after>=0)positive++;}
                    case "C"->crops.add(new Crop(Integer.parseInt(f[1]),new BlockPos(Integer.parseInt(f[2]),Integer.parseInt(f[3]),Integer.parseInt(f[4])),Integer.parseInt(f[5]),Integer.parseInt(f[6]),Integer.parseInt(f[7]),Integer.parseInt(f[8]),HexFormat.of().parseHex(f[9])));
                    case "P"->{var p=new Pumpkin(Integer.parseInt(f[1]),new BlockPos(Integer.parseInt(f[2]),Integer.parseInt(f[3]),Integer.parseInt(f[4])),Integer.parseInt(f[5]),Integer.parseInt(f[6]),Integer.parseInt(f[7]),Float.parseFloat(f[8]),Integer.parseInt(f[9]),Long.parseLong(f[10]),Long.parseLong(f[11]),HexFormat.of().parseHex(f[12]),decode(f[13]));
                        eq(p.toward,StockShearsBlock.toward(PlayerBlockUse.Face.values()[p.face],p.yaw).ordinal());eq(p.after,StockShearsBlock.carved(PlayerBlockUse.Face.values()[p.toward]));pumpkins.add(p);}
                    case "S"->{a=Long.parseLong(f[1]);b=Long.parseLong(f[2]);eq(crops.size()+pumpkins.size(),Integer.parseInt(f[3]));cropListener=decode(f[4]);pumpkinListener=decode(f[5]);}
                    case "G"->{int id=Integer.parseInt(f[1]);guards.computeIfAbsent(id,ignored->new HashMap<>()).put(new BlockPos(Integer.parseInt(f[2]),Integer.parseInt(f[3]),Integer.parseInt(f[4])),Integer.parseInt(f[5]));}
                    case "M"->{int id=Integer.parseInt(f[1]);boolean expected=Boolean.parseBoolean(f[2]);var rows=guards.getOrDefault(id,Map.of());eq(expected,StockShearsBlock.noGolem(center,p->p.equals(center)?state("pumpkin"):rows.getOrDefault(p,0)));guardCount++;if(expected)noGolem++;}
                    default->throw new AssertionError(line);
                }
            }
        }
        eq(135,states);eq(125,positive);eq(144,guardCount);eq(15,crops.size());eq(12,pumpkins.size());
        eq(false,StockShearsBlock.noGolem(center,p->p.equals(new BlockPos(4,4,4))?-1:0));
        System.out.println(states+" native growing-head/body decisions, "+positive+" positive; "+guardCount+" native rotated golem search witnesses ("+noGolem+" no-build), actual vertical yaw/face");
        return new Native(crops,pumpkins,a,b,Objects.requireNonNull(cropListener),Objects.requireNonNull(pumpkinListener));
    }
    private static Path terrain(Path root){return root.resolve("dimensions/minecraft/overworld/region");}
    private static CompoundTag emptySensor(BlockPos pos){return new CompoundTag(Map.of("id",new StringTag("minecraft:sculk_sensor"),"x",new IntTag(pos.x()),"y",new IntTag(pos.y()),"z",new IntTag(pos.z()),"last_vibration_frequency",new IntTag(0),"listener",new CompoundTag(Map.of("selector",new CompoundTag(Map.of("tick",new LongTag(-1))),"event_delay",new IntTag(0)))));}
    private static void seed(Path root,Native nativeData)throws Exception{
        var initial=new HashMap<BlockPos,Integer>();int stone=state("stone");
        for(var row:nativeData.crops){initial.put(row.pos,row.before);initial.put(row.pos.offset(0,row.support,0),stone);if(row.water!=0)initial.put(row.pos.offset(0,-row.support,0),row.water);}
        for(var row:nativeData.pumpkins)initial.put(row.pos,row.before);
        initial.put(GOLEM,state("pumpkin"));initial.put(GOLEM.offset(0,-1,0),state("copper_block"));initial.put(MATURE,nativeData.crops.getFirst().after);
        initial.put(MATURE.offset(0,-1,0),stone);initial.put(MATURE.offset(0,1,0),state("water"));
        for(var p:List.of(SENSOR,PUMPKIN_SENSOR))initial.put(p,state("sculk_sensor"));
        var positions=new LinkedHashSet<ChunkPos>();for(var center:List.of(CENTER,PUMPKINS))for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)positions.add(new ChunkPos(center.x()+dx,center.z()+dz));
        for(var p:positions){
            var doc=ChunkNbtDocument.createFull(p,-4);var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
            if(p.equals(CENTER)||p.equals(PUMPKINS)){
                fields.put("block_entities",new ListTag(10,List.of(emptySensor(p.equals(CENTER)?SENSOR:PUMPKIN_SENSOR))));doc=doc.withTag(new CompoundTag(fields));var sections=new TreeMap<Integer,RuntimePalette>();
                for(var row:initial.entrySet()){var at=row.getKey();if(at.x()>>4!=p.x()||at.z()>>4!=p.z())continue;sections.computeIfAbsent(at.y()>>4,ignored->new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0)).set(at.x()&15,at.y()&15,at.z()&15,row.getValue());}
                for(var section:sections.entrySet())doc=doc.withSection(ChunkSectionNbt.create(section.getKey()).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),section.getValue()));
            }else doc=doc.withTag(new CompoundTag(fields));
            try(var region=AnvilRegionFile.open(terrain(root),p.regionX(),p.regionZ(),true)){doc.writeTo(region,AnvilCompression.DEFLATE,1);}
        }
    }
    private static AuthoritativeMovement.Snapshot motion(BlockPos p,Mode mode,float yaw){
        var at=new Vec3(p.x()+.5,p.y(),p.z()-.5);var zero=new Vec3(0,0,0);var physics=new AuthoritativeMovement.Physics(at,zero,true,false,false,false,null,false);
        return new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(yaw,0),new AuthoritativeMovement.Profile(mode,AuthoritativeMovement.Abilities.SURVIVAL,AuthoritativeMovement.Posture.ON_FOOT,AuthoritativeMovement.Body.PLAYER),at,at,zero,0,0,0,false,0,true,false);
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
                face,.5f,.75f,.5f,false,false,sequence)),ignored->{},p0->p0.equals(CENTER)||p0.equals(PUMPKINS));
        var acks=new ArrayList<byte[]>();input.beginTick(acks::add);
        eq(1,acks.size());bytes(PlayDiggingBinding.ack(sequence),acks.getFirst(),"ack");
    }
    private static List<LiveBlockPublications.Packet> sounds(LiveBlockPublications pubs)throws Exception{
        var out=new ArrayList<LiveBlockPublications.Packet>();
        for(var packet:pubs.drain()){
            String name=PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(packet.body()).varInt());
            if(name.equals("sound"))out.add(packet);
            if(name.equals("level_event"))throw new AssertionError("shears creates no level particle event");
        }
        return out;
    }
    private static void physical(Path root,Path assets,PinnedVanillaRegistrySnapshot registry,Native expected)throws Exception{
        var files=new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());var statsFile=new PlayerStatisticsFiles(root);var finalStates=new HashMap<BlockPos,Integer>();var bodyRows=new HashMap<UUID,CompoundTag>();int uses=0,wear=0;Stack tool=SHEARS;
        try(var save=SavedWorldStart.open(root)){
            save.registry(registry);var pubs=new LiveBlockPublications();
            try(var world=StockSoilToolFactory.create(assets,registry,pubs,new TickRate()).open(save)){
                world.bindEntityIds(new StockEntityIds(),12345L);var level=world.level(DIM);var holds=new ArrayList<AutoCloseable>();
                level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new calcite.game.ChunkTickets.Ticket(calcite.game.ChunkTickets.Type.FORCED,31)),new TicketSavedData.Restored(PUMPKINS,new calcite.game.ChunkTickets.Ticket(calcite.game.ChunkTickets.Type.FORCED,31))));
                try{
                    for(var center:List.of(CENTER,PUMPKINS))for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)holds.add(level.holdSpawn(new ChunkPos(center.x()+dx,center.z()+dz)));
                    for(var center:List.of(CENTER,PUMPKINS))for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)load(level,new ChunkPos(center.x()+dx,center.z()+dz));
                    level.promoteWaitingBodies();level.settleBetweenTicks();var live=world.liveHooks(DIM).orElseThrow();var view=live.world();var entities=world.liveItems(DIM).orElseThrow();entities.activate(PUMPKINS);
                    live.productionArrowVibrationSources(entities,Set.of(PLAYER));var loot=world.blockLoot().orElseThrow();eq(true,loot.stockPumpkinCarveReady());
                    var sequences=world.randomSequences().orElseThrow();var rng=(StockLevelRandom)world.commandLootRandom(DIM).orElseThrow();var initial=rng.snapshot();eq(new StockLevelRandom(7241).snapshot(),initial);pubs.drain();
                    var first=expected.pumpkins.getFirst();var current=new AtomicReference<>(motion(first.pos,Mode.SURVIVAL,0));var shift=new AtomicBoolean(true);var protectedAt=new AtomicBoolean();var drops=new AtomicBoolean(false);var swings=new ArrayList<Hand>();
                    var stock=new StockPlayInventoryOwner(null,0,()->true);stock.ingress().attach();stock.withMode(()->current.get().profile().mode());var statistics=new PlayerStatistics(false);stock.bindStatistics(statistics);
                    var input=new LiveBlockUseIngress(view,live.blocks(),stock,current::get,shift::get,-64,320,p->true,p->protectedAt.get(),box->true,swings::add,entities,false,MovementShapeCatalog.builtin(),PLAYER);input.withPlayerEntity(ENTITY);input.withCakeLoot(loot,drops::get);int ack=1;
                    stock.inventory().setMenuSlot(36,SHEARS);
                    use(input,first.pos,Hand.MAIN,first.face,ack++);eq(first.before,view.state(first.pos).orElseThrow());eq(SHEARS,stock.held());shift.set(false);
                    protectedAt.set(true);use(input,first.pos,Hand.MAIN,first.face,ack++);protectedAt.set(false);eq(first.before,view.state(first.pos).orElseThrow());
                    current.set(motion(first.pos,Mode.ADVENTURE,0));use(input,first.pos,Hand.MAIN,first.face,ack++);current.set(motion(first.pos,Mode.SURVIVAL,0));eq(first.before,view.state(first.pos).orElseThrow());
                    var terminal=damaged(SHEARS,((NumberValue)ITEMS.effective(SHEARS,Component.MAX_DAMAGE)).value()-1);stock.inventory().setMenuSlot(36,terminal);use(input,first.pos,Hand.MAIN,first.face,ack++);eq(terminal,stock.held());eq(first.before,view.state(first.pos).orElseThrow());
                    stock.inventory().setMenuSlot(36,SHEARS);current.set(motion(GOLEM,Mode.SURVIVAL,0));use(input,GOLEM,Hand.MAIN,1,ack++);eq(state("pumpkin"),view.state(GOLEM).orElseThrow());eq(state("copper_block"),view.state(GOLEM.offset(0,-1,0)).orElseThrow());eq(SHEARS,stock.held());
                    current.set(motion(MATURE,Mode.SURVIVAL,0));shift.set(true);use(input,MATURE,Hand.MAIN,1,ack++);eq(expected.crops.getFirst().after,view.state(MATURE).orElseThrow());
                    eq(initial,rng.snapshot());eq(List.of(),sequences.completionNames());eq(0,entities.views().size());eq(List.of(),swings);eq(List.of(),sounds(pubs));
                    for(var row:expected.crops){Hand hand=row.id%2==0?Hand.MAIN:Hand.OFF;int slot=hand==Hand.MAIN?36:45;boolean creative=row.id%4==3;
                        current.set(motion(row.pos,creative?Mode.CREATIVE:Mode.SURVIVAL,0));shift.set(true);stock.inventory().setMenuSlot(slot,tool);stock.inventory().setMenuSlot(hand==Hand.MAIN?45:36,null);
                        use(input,row.pos,hand,1,ack++);eq(row.after,view.state(row.pos).orElseThrow());finalStates.put(row.pos,row.after);eq(initial,rng.snapshot());
                        var packet=sounds(pubs);eq(1,packet.size());eq(ENTITY,packet.getFirst().except());bytes(row.sound,packet.getFirst().body(),"crop "+row.id);
                        var actual=stock.inventory().menuSlot(slot);eq(damage(tool)+(creative?0:1),damage(actual));tool=actual;uses++;if(!creative)wear++;
                    }
                    eq(expected.cropListener,view.blockEntity(SENSOR).orElseThrow().children().get("listener"));
                    for(var row:expected.pumpkins){Hand hand=row.id%2==0?Hand.MAIN:Hand.OFF;int slot=hand==Hand.MAIN?36:45;boolean creative=row.id%4==3;
                        current.set(motion(row.pos,creative?Mode.CREATIVE:Mode.SURVIVAL,row.yaw));shift.set(false);drops.set(row.id%2!=0);stock.inventory().setMenuSlot(slot,tool);stock.inventory().setMenuSlot(hand==Hand.MAIN?45:36,null);
                        use(input,row.pos,hand,row.face,ack++);eq(row.after,view.state(row.pos).orElseThrow());finalStates.put(row.pos,row.after);eq(row.level,rng.snapshot().seed());
                        var packet=sounds(pubs);eq(1,packet.size());eq(-1,packet.getFirst().except());bytes(row.sound,packet.getFirst().body(),"carve "+row.id);
                        var actual=stock.inventory().menuSlot(slot);eq(damage(tool)+(creative?0:1),damage(actual));tool=actual;uses++;if(!creative)wear++;
                        var uuid=EntityUuids.read(row.body.children().get("UUID"));var item=entities.views().stream().filter(v->uuid.equals(v.uuid())).findFirst().orElseThrow();
                        eq(item.position(),vec((ListTag)row.body.children().get("Pos")));eq(item.velocity(),vec((ListTag)row.body.children().get("Motion")));
                        eq(row.privateRng,entities.bodyRandomState(uuid).orElseThrow().seed());bodyRows.put(uuid,row.body);
                    }
                    eq(27,uses);eq(54,swings.size());eq(wear,damage(tool));eq(uses,statistics.value("minecraft:used","minecraft:shears"));eq(12,entities.views().size());
                    eq(List.of(StockShearsBlock.TABLE),sequences.completionNames());var row=(CompoundTag)((CompoundTag)sequences.packed().children().get("sequences")).children().get(StockShearsBlock.TABLE);
                    eq(List.of(expected.seqA,expected.seqB),Arrays.stream(((LongArrayTag)row.children().get("source")).value()).boxed().toList());eq(expected.pumpkinListener,view.blockEntity(PUMPKIN_SENSOR).orElseThrow().children().get("listener"));
                    entities.flush(123,()->{});view.flush();stock.inventory().setMenuSlot(36,tool);stock.inventory().setMenuSlot(45,null);files.save(PLAYER,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION))),stock.inventory(),stock.selected()));statsFile.save(PLAYER,statistics);
                }finally{for(var h:holds)h.close();}
            }
        }
        for(var col:List.of(CENTER,PUMPKINS))try(var region=AnvilRegionFile.openReadOnly(terrain(root),col.regionX(),col.regionZ())){
            var doc=ChunkNbtDocument.readFrom(region,col).orElseThrow();var decoded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true));
            for(var row:finalStates.entrySet()){var at=row.getKey();if(at.x()>>4==col.x()&&at.z()>>4==col.z())eq(row.getValue(),decoded.world().block(at.x()&15,at.y(),at.z()&15));}
            var sensor=(CompoundTag)((ListTag)doc.tag().children().get("block_entities")).elements().getFirst();eq(col.equals(CENTER)?expected.cropListener:expected.pumpkinListener,sensor.children().get("listener"));
        }
        var cold=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities")).read(PUMPKINS);eq(12,cold.entities().size());for(var item:cold.entities())eq(Objects.requireNonNull(bodyRows.get(EntityUuids.read(item.children().get("UUID")))),item);
        var restored=new StockPlayInventoryOwner(files.load(PLAYER).orElseThrow().data(),0,()->true);eq(tool,restored.held());eq(uses,statsFile.load(PLAYER,false).orElseThrow().value("minecraft:used","minecraft:shears"));
        try(var reopened=SavedWorldStart.open(root)){eq(List.of(StockShearsBlock.TABLE),reopened.prepareStockRandomSequences().values().completionNames());}
        System.out.println("15 real native head crop + 12 actual pumpkin clicks/sounds, 12 exact native private/level RNG and cold seed bodies (six with blockDrops=false), both saved source sensors; six refused/no-build controls, cold shears/stat/named sequence and 27 blocks");
    }
    private static Vec3 vec(ListTag tag){var e=tag.elements();return new Vec3(((DoubleTag)e.get(0)).value(),((DoubleTag)e.get(1)).value(),((DoubleTag)e.get(2)).value());}
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));var expected=nativeRows();var temp=Files.createTempDirectory("stock-shears-block");var root=temp.resolve("world");
        try{StockWorldInitializer.createFlat(root,assets,42);seed(root,expected);physical(root,assets,registry,expected);}
        finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
