package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.BlockPos;
import calcite.game.PlayerInventory;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.ScalarItemStacks.Change;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.PotionValue;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Ordinary stock brewing items: native setItem/touch, saved active clocks and real brew owner. */
public final class StockBrewingItemCommandTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static BlockPos at(int x,int y,int z){return new BlockPos(COLUMN.x()*16+x,y,COLUMN.z()*16+z);}
    private static BlockPos stand(int i){return at(2+4*i,-60,4);}
    private static BlockPos comparator(int i){return stand(i).offset(0,0,1);}
    private static Stack item(String name,int count){return new Stack(StockItemData.id("minecraft:"+name),count,List.of());}
    private static Stack potion(String type){return new Stack(StockItemData.id("minecraft:potion"),1,
            List.of(new Change(Component.POTION_CONTENTS,new PotionValue("minecraft:"+type,null,List.of(),null))));}
    private static final Stack WATER=potion("water"),AWKWARD=potion("awkward");
    private static String coords(BlockPos p){return p.x()+" "+p.y()+" "+p.z();}
    private static int state(String name,Map<String,String> properties){
        var fields=new LinkedHashMap<String,Tag>();properties.forEach((k,v)->fields.put(k,new StringTag(v)));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(fields))));
    }
    private static int visual(boolean a,boolean b,boolean c){return state("brewing_stand",Map.of(
            "has_bottle_0",Boolean.toString(a),"has_bottle_1",Boolean.toString(b),"has_bottle_2",Boolean.toString(c)));}
    private static CompoundTag row(BlockPos p,String kind,Map<String,Tag> data){
        var fields=new LinkedHashMap<String,Tag>(data);fields.put("id",new StringTag("minecraft:"+kind));
        fields.put("x",new IntTag(p.x()));fields.put("y",new IntTag(p.y()));fields.put("z",new IntTag(p.z()));
        return new CompoundTag(fields);
    }
    private static CompoundTag slotted(Stack stack,int slot)throws Exception{
        var fields=new LinkedHashMap<>(StockItemData.toSavedPlay(stack).children());fields.put("Slot",new ByteTag((byte)slot));
        return new CompoundTag(fields);
    }
    private static CompoundTag brewing(int i,int time,int fuel,Stack bottle,Stack reagent,Stack fuelStack)throws Exception{
        var entries=new ArrayList<Tag>();
        if(bottle!=null)entries.add(slotted(bottle,0));
        if(reagent!=null)entries.add(slotted(reagent,3));
        if(fuelStack!=null)entries.add(slotted(fuelStack,4));
        return row(stand(i),"brewing_stand",Map.of("Items",new ListTag(entries.isEmpty()?0:10,entries),
                "BrewTime",new IntTag(time),"Fuel",new IntTag(fuel),"total_brew_time",new IntTag(400),
                "total_fuel",new IntTag(20),"speed_multiplier",new FloatTag(1),"CustomName",new StringTag("stand "+i)));
    }
    private static Path terrain(Path root){return root.resolve("dimensions/minecraft/overworld/region");}
    private static void seed(Path root,ChunkPos column,Map<BlockPos,Integer> blocks,List<Tag> entities)throws Exception{
        var doc=ChunkNbtDocument.createFull(column,-4);var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("isLightOn",new ByteTag((byte)1));fields.put("block_entities",new ListTag(10,entities));
        doc=doc.withTag(new CompoundTag(fields));var sections=new TreeMap<Integer,RuntimePalette>();
        blocks.forEach((p,s)->sections.computeIfAbsent(p.y()>>4,k->new RuntimePalette(
                RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0)).set(p.x()&15,p.y()&15,p.z()&15,s));
        for(var e:sections.entrySet())doc=doc.withSection(ChunkSectionNbt.create(e.getKey()).withPalette(
                RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),e.getValue()));
        try(var region=AnvilRegionFile.open(terrain(root),column.regionX(),column.regionZ(),true)){
            doc.writeTo(region,AnvilCompression.DEFLATE,1);
        }
    }
    private static void fixture(Path root)throws Exception{
        var blocks=new LinkedHashMap<BlockPos,Integer>();var rows=new ArrayList<Tag>();
        rows.add(brewing(0,2,7,WATER,item("nether_wart",1),null));
        rows.add(brewing(1,3,4,AWKWARD,item("sugar",1),item("blaze_powder",1)));
        rows.add(brewing(2,0,0,null,null,null));
        for(int i=0;i<3;i++){
            blocks.put(stand(i),visual(i!=2,false,false));blocks.put(stand(i).offset(0,-1,0),state("stone",Map.of()));
            blocks.put(comparator(i),state("comparator",Map.of("facing","north")));
            blocks.put(comparator(i).offset(0,-1,0),state("stone",Map.of()));
            rows.add(row(comparator(i),"comparator",Map.of("OutputSignal",new IntTag(0))));
        }
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            var p=new ChunkPos(COLUMN.x()+dx,COLUMN.z()+dz);
            seed(root,p,p.equals(COLUMN)?blocks:Map.of(),p.equals(COLUMN)?rows:List.of());
        }
    }
    private static PreparedCohortService.Player player(){
        var p=new Vec3(stand(0).x()+.5,-59,stand(0).z()+.5);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(p,zero,true,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,p,p,zero,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(0,1),"Steve",1,DIM,motion);
    }
    private static final class Players implements PreparedCohortService.CommandAccess{
        final PreparedCohortService.Player player=player();
        final StockPlayInventoryOwner stock=new StockPlayInventoryOwner(null,0,()->true);
        Players()throws Exception{stock.ingress().attach();stock.inventory().setMenuSlot(36,WATER);}
        public boolean give(List<UUID> who,Stack stack,int count){throw new AssertionError("not give");}
        public Optional<PlayerInventory.PickedStack<Stack>> readCommandCopy(UUID id,int slot){return stock.readCommandCopy(slot);}
        public boolean replaceCommandCopy(UUID id,int slot,PlayerInventory.PickedStack<Stack> copy)throws IOException{
            return stock.replaceCommandCopy(slot,copy,ignored->{});}
    }
    private static final class Case{
        final PreparedCohortService.TicketedWorld owner;final LiveSimulationHooks live;final LivePlayWorld world;final Players players;
        final LiveStockStations stations;
        Case(PreparedCohortService.TicketedWorld owner)throws Exception{
            this.owner=owner;live=owner.liveHooks(DIM).orElseThrow();world=live.world();stations=live.stations();players=new Players();
        }
        List<byte[]> execute(String text)throws Exception{
            return StockLootRecipeCommands.execute(text,2,true,players.player,List.of(players.player),owner,players).orElseThrow();
        }
        StockStationMenu menu(int i){return stations.menu(stand(i)).orElseThrow();}
        void write(int i,String spec,String key,int count)throws Exception{
            var p=stand(i);reply(execute("item "+spec.replace("$",coords(p))),key,count,p.x(),p.y(),p.z());
        }
        boolean scheduled(int i){var p=comparator(i);return world.hasBlockTick(live.blocks().blockKind(world.state(p).orElseThrow()),p);}
        int output(int i){return ((IntTag)world.blockEntity(comparator(i)).orElseThrow().children().get("OutputSignal")).value();}
        void clocks(int i,int time,int fuel)throws Exception{
            var menu=menu(i);assert Arrays.equals(menu.data(),new int[]{time,fuel}):Arrays.toString(menu.data());
            var tag=world.blockEntity(stand(i)).orElseThrow();
            assert tag.children().get("BrewTime").equals(new IntTag(time))&&tag.children().get("Fuel").equals(new IntTag(fuel));
            assert tag.children().get("total_brew_time").equals(new IntTag(400))&&tag.children().get("total_fuel").equals(new IntTag(20));
            assert tag.children().get("speed_multiplier").equals(new FloatTag(1));
        }
        void visual(int i,boolean a,boolean b,boolean c){assert world.state(stand(i)).orElseThrow()==StockBrewingItemCommandTest.visual(a,b,c);}
    }
    private static final String WITH="commands.item.block.replace.success.known_item",COPY="commands.item.block.replace.success",
            MODIFY="commands.item.block.modify.success";
    private static void reply(List<byte[]> packets,String key,int... first)throws Exception{
        assert packets.size()==1:packets.size();
        var n=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        if(n.children().containsKey("color")&&n.children().get("extra") instanceof ListTag extra)n=(CompoundTag)extra.elements().getFirst();
        assert n.children().get("translate").equals(new StringTag(key)):n;
        if(first.length>0){
            var rows=(ListTag)n.children().get("with");
            for(int i=0;i<first.length;i++)assert calcite.command.BlockSavedText.unwrap(rows.elements().get(i)).equals(new IntTag(first[i])):n;
        }
    }
    private static String name(byte[] body)throws Exception{
        return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(body).varInt());
    }
    private static void updates(List<byte[]> packets,Map<Integer,Stack> expected,Map<Short,Short> data)throws Exception{
        var slots=new LinkedHashMap<Integer,Stack>();var fields=new HashMap<Short,Short>();
        for(var packet:packets)switch(name(packet)){
            case "container_set_slot"->{var slot=PlayContainerPackets.readSlot(packet,ITEMS.stockMapCodec());assert !slots.containsKey((int)slot.slot());slots.put((int)slot.slot(),slot.stack());}
            case "container_set_data"->{var prop=PlayContainerPackets.readDataSlot(packet);fields.put(prop.property(),prop.value());}
            default->throw new AssertionError(name(packet));
        }
        assert slots.equals(expected):slots;assert fields.equals(data):fields;
    }
    private static void run(Case f,java.util.concurrent.atomic.AtomicBoolean normal)throws Exception{
        var a=f.menu(0);var b=f.menu(1);var c=f.menu(2);
        var first=new StockPlayInventoryOwner(null,0,()->true);var second=new StockPlayInventoryOwner(null,0,()->true);
        var one=new ArrayList<byte[]>();var two=new ArrayList<byte[]>();
        assert first.openStation(f.stations,stand(0),StockStationMenu.Kind.BREWING_STAND,()->true,one::add);
        assert second.openStation(f.stations,stand(0),StockStationMenu.Kind.BREWING_STAND,()->true,two::add);
        one.clear();two.clear();
        assert !f.scheduled(0)&&!f.scheduled(1)&&!f.scheduled(2);
        // An equal ordinary bottle write still calls native setChanged; unlike hopper/furnace.
        f.write(0,"replace block $ container.0 from entity Steve hotbar.0",COPY,1);
        assert f.scheduled(0);f.clocks(0,2,7);
        f.write(0,"replace block $ container.1 from entity Steve hotbar.0",COPY,1);
        f.write(0,"replace block $ container.2 from block "+coords(stand(0))+" container.1",COPY,1);
        f.write(0,"replace block $ container.3 with nether_wart 2",WITH,1);
        f.write(0,"modify block $ container.3 {type:set_count,count:3}",MODIFY,1);
        f.write(0,"replace block $ container.4 with blaze_powder 2",WITH,1);
        f.clocks(0,2,7);f.visual(0,true,false,false);assert f.menu(0)==a;
        reply(f.execute("item replace entity Steve hotbar.1 from block "+coords(stand(0))+" container.2"),
                "commands.item.entity.replace.success.single",1);
        assert f.players.stock.inventory().menuSlot(37).equals(WATER);
        first.broadcastTable(one::add);second.broadcastTable(two::add);
        var expected=Map.of(1,WATER,2,WATER,3,item("nether_wart",3),4,item("blaze_powder",2));
        updates(one,expected,Map.of());updates(two,expected,Map.of());
        one.clear();two.clear();

        // A legitimate different reagent is not a command-time cancellation. The retained
        // active brewing identity must survive the write until the normal ticker sees it.
        f.write(1,"replace block $ container.3 with glistering_melon_slice 2",WITH,1);
        assert f.scheduled(1)&&f.menu(1)==b;f.clocks(1,3,4);
        f.write(2,"replace block $ container.0 from block "+coords(stand(0))+" container.0",COPY,1);
        f.write(2,"replace block $ container.3 with nether_wart",WITH,1);
        f.write(2,"replace block $ container.4 with blaze_powder",WITH,1);
        assert f.scheduled(2)&&f.menu(2)==c;f.clocks(2,0,0);f.visual(2,false,false,false);

        normal.set(true);f.owner.tick();
        f.clocks(0,1,7);f.visual(0,true,true,true);
        f.clocks(1,0,4);assert b.slot(0).equals(AWKWARD);
        f.clocks(2,400,19);assert c.slot(4)==null;f.visual(2,true,false,false);
        f.owner.tick();
        f.clocks(0,0,7);for(int n=0;n<3;n++)assert a.slot(n).equals(AWKWARD):a.slot(n);
        assert a.slot(3).equals(item("nether_wart",2))&&a.slot(4).equals(item("blaze_powder",2));
        f.clocks(1,400,3);assert b.slot(0).equals(AWKWARD)&&b.slot(3).equals(item("glistering_melon_slice",2));
        f.clocks(2,399,19);assert c.slot(0).equals(WATER)&&c.slot(3).equals(item("nether_wart",1));
        assert f.output(0)==9&&f.output(1)==3&&f.output(2)==3;
        first.broadcastTable(one::add);second.broadcastTable(two::add);
        var brewed=Map.of(0,AWKWARD,1,AWKWARD,2,AWKWARD,3,item("nether_wart",2));
        updates(one,brewed,Map.of((short)0,(short)0));updates(two,brewed,Map.of((short)0,(short)0));
        first.receiveTable(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(1),ignored->{});
        second.receiveTable(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(1),ignored->{});
    }
    private static void load(TicketedStockLevel level)throws Exception{
        long stop=System.nanoTime()+30_000_000_000L;
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            var p=new ChunkPos(COLUMN.x()+dx,COLUMN.z()+dz);
            while(!level.available(p)){
                level.settleBetweenTicks();level.startWork(p,true);level.startWork(p,false);
                if(System.nanoTime()>stop)throw new AssertionError("held brewing neighborhood unavailable: "+p);Thread.sleep(1);
            }
        }
        level.settleBetweenTicks();level.promoteWaitingBodies();level.settleBetweenTicks();assert level.blocksTicking(COLUMN);
    }
    private static CompoundTag saved(ChunkNbtDocument doc,BlockPos p){
        return ((ListTag)doc.tag().children().get("block_entities")).elements().stream().filter(t->t instanceof CompoundTag c
                &&new IntTag(p.x()).equals(c.children().get("x"))&&new IntTag(p.y()).equals(c.children().get("y"))
                &&new IntTag(p.z()).equals(c.children().get("z"))).map(t->(CompoundTag)t).findFirst().orElseThrow();
    }
    private static void persisted(Path root)throws Exception{
        try(var region=AnvilRegionFile.openReadOnly(terrain(root),COLUMN.regionX(),COLUMN.regionZ())){
            var doc=ChunkNbtDocument.read(region.read(COLUMN).orElseThrow());
            int[] time={0,400,399},fuel={7,3,19};
            for(int i=0;i<3;i++){
                var p=stand(i);var tag=saved(doc,p);var state=doc.section(p.y()>>4).orElseThrow().palette(
                        RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow().get(p.x()&15,p.y()&15,p.z()&15);
                assert state==(i==0?visual(true,true,true):visual(true,false,false));
                assert tag.children().get("BrewTime").equals(new IntTag(time[i]))&&tag.children().get("Fuel").equals(new IntTag(fuel[i]));
                assert tag.children().get("CustomName").equals(new StringTag("stand "+i));
                assert tag.children().get("total_brew_time").equals(new IntTag(400))&&tag.children().get("total_fuel").equals(new IntTag(20));
                var items=(ListTag)tag.children().get("Items");var first=(CompoundTag)items.elements().getFirst();
                assert StockItemData.fromSavedPlay(first).stack().equals(i<2?AWKWARD:WATER);
                assert items.elements().size()==(i==0?5:i==1?3:2);
            }
        }
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-brewing-item-command");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);fixture(root);
            try(var save=SavedWorldStart.open(root)){
                var pubs=new LiveBlockPublications();var normal=new java.util.concurrent.atomic.AtomicBoolean(false);
                var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(Path.class,PinnedVanillaRegistrySnapshot.class,
                        LiveBlockPublications.class,java.util.function.BiConsumer.class,java.util.function.BooleanSupplier.class,boolean.class);
                ctor.setAccessible(true);
                var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,pubs,
                        (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,edit)->{},
                        (java.util.function.BooleanSupplier)normal::get,true);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(new AtomicInteger()::incrementAndGet);owner.bindFunctionRunner(ignored->{});
                    owner.stockGameRules().set("random_tick_speed",0);owner.stockGameRules().set("spawn_mobs",0);
                    var level=owner.level(DIM);
                    try(var hold=level.holdSpawn(COLUMN)){load(level);owner.tick();run(new Case(owner),normal);}
                }
            }
            persisted(root);
            System.out.println("stock brewing item commands: legitimate bottle/reagent/fuel copies, saved clocks, same-owner reagent cancellation/restart, equal touch, two real viewers and brewing ticks, three stands persisted on Anvil reopen");
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
