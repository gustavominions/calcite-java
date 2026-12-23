package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.BlockPos;
import calcite.game.PlayerInventory;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** D571 furnace ItemAccessor: real shared menu owner, exact input resets and two normal ticks. */
public final class StockFurnaceItemCommandTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private record Family(String name,StockStationMenu.Kind kind,String input,String output,float speed,int total){}
    private static final List<Family> FAMILIES=List.of(
            new Family("furnace",StockStationMenu.Kind.FURNACE,"raw_iron","iron_ingot",1.5f,134),
            new Family("blast_furnace",StockStationMenu.Kind.BLAST_FURNACE,"raw_gold","gold_ingot",2f,100),
            new Family("smoker",StockStationMenu.Kind.SMOKER,"beef","cooked_beef",1.2f,167));
    private static BlockPos at(int x,int y,int z){return new BlockPos(COLUMN.x()*16+x,y,COLUMN.z()*16+z);}
    private static BlockPos oven(int i){return at(2+4*i,-60,4);}
    private static BlockPos comparator(int i){return oven(i).offset(0,0,1);}
    private static final BlockPos BLOCKED=oven(3),WRONG=at(4,-60,12),PENDING=at(8,-60,12);
    private static final CompoundTag USED=new CompoundTag(Map.of("minecraft:iron_ingot_from_smelting_raw_iron",new IntTag(2)));
    private static Stack item(String name,int count){return new Stack(StockItemData.id("minecraft:"+name),count,List.of());}
    private static String coords(BlockPos p){return p.x()+" "+p.y()+" "+p.z();}
    private static int state(String name,Map<String,String> props){
        var fields=new LinkedHashMap<String,Tag>();props.forEach((k,v)->fields.put(k,new StringTag(v)));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(fields))));
    }
    private static CompoundTag row(BlockPos p,String kind,Map<String,Tag> data){
        var fields=new LinkedHashMap<String,Tag>(data);fields.put("id",new StringTag("minecraft:"+kind));
        fields.put("x",new IntTag(p.x()));fields.put("y",new IntTag(p.y()));fields.put("z",new IntTag(p.z()));
        return new CompoundTag(fields);
    }
    private static CompoundTag slotted(Stack stack,int slot)throws Exception{
        var fields=new LinkedHashMap<>(StockItemData.toSavedPlay(stack).children());fields.put("Slot",new ByteTag((byte)slot));
        return new CompoundTag(fields);
    }
    private static CompoundTag furnace(BlockPos p,Family family,int lit,int progress,int total,boolean fuel)throws Exception{
        var entries=new ArrayList<Tag>();entries.add(slotted(item(family.input,2),0));
        if(fuel)entries.add(slotted(item("coal",1),1));entries.add(slotted(item("stone",1),2));
        return row(p,family.name,Map.of("Items",new ListTag(10,entries),"lit_time_remaining",new IntTag(lit),
                "lit_total_time",new IntTag(200),"cooking_time_spent",new IntTag(progress),"cooking_total_time",new IntTag(total),
                "speed_multiplier",new FloatTag(family.speed),"RecipesUsed",USED,"CustomName",new StringTag(family.name+" marker")));
    }
    private static Path terrain(Path root){return root.resolve("dimensions/minecraft/overworld/region");}
    private static void seed(Path root,ChunkPos column,Map<BlockPos,Integer> blocks,List<Tag> entities)throws Exception{
        var doc=ChunkNbtDocument.createFull(column,-4);
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        fields.put("block_entities",new ListTag(10,entities));doc=doc.withTag(new CompoundTag(fields));
        var sections=new TreeMap<Integer,RuntimePalette>();
        blocks.forEach((p,s)->sections.computeIfAbsent(p.y()>>4,k->new RuntimePalette(
                RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0)).set(p.x()&15,p.y()&15,p.z()&15,s));
        for(var e:sections.entrySet())doc=doc.withSection(ChunkSectionNbt.create(e.getKey()).withPalette(RuntimePalette.Kind.BLOCK_STATES,
                R.blockStates(),e.getValue()));
        try(var region=AnvilRegionFile.open(terrain(root),column.regionX(),column.regionZ(),true)){
            doc.writeTo(region,AnvilCompression.DEFLATE,1);
        }
    }
    private static void fixture(Path root)throws Exception{
        var blocks=new LinkedHashMap<BlockPos,Integer>();var rows=new ArrayList<Tag>();
        for(int i=0;i<4;i++){
            var family=i<3?FAMILIES.get(i):new Family("furnace",StockStationMenu.Kind.FURNACE,"raw_iron","iron_ingot",1,200);
            blocks.put(oven(i),state(family.name,Map.of("lit","true")));
            rows.add(furnace(oven(i),family,i<3?100:26,i<3?37:0,i<3?111:200,i<3));
            blocks.put(comparator(i),state("comparator",Map.of("facing","north")));
            blocks.put(comparator(i).offset(0,-1,0),state("stone",Map.of()));
            rows.add(row(comparator(i),"comparator",Map.of("OutputSignal",new IntTag(0))));
        }
        blocks.put(WRONG,state("blast_furnace",Map.of()));rows.add(row(WRONG,"furnace",Map.of("Items",new ListTag(0,List.of()))));
        blocks.put(PENDING,state("smoker",Map.of()));rows.add(row(PENDING,"smoker",Map.of("LootTable",new StringTag("minecraft:chests/simple_dungeon"))));
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            var p=new ChunkPos(COLUMN.x()+dx,COLUMN.z()+dz);
            seed(root,p,p.equals(COLUMN)?blocks:Map.of(),p.equals(COLUMN)?rows:List.of());
        }
    }
    private static PreparedCohortService.Player player(){
        var p=new Vec3(oven(0).x()+.5,-59,oven(0).z()+.5);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(p,zero,true,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,p,p,zero,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(0,1),"Steve",1,DIM,motion);
    }
    private static final class Players implements PreparedCohortService.CommandAccess{
        final PreparedCohortService.Player player=player();
        final StockPlayInventoryOwner stock=new StockPlayInventoryOwner(null,0,()->true);
        Players()throws Exception{stock.ingress().attach();}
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
        void write(BlockPos p,String spec,String key,int count)throws Exception{
            reply(execute("item "+spec.replace("$",coords(p))),key,count,p.x(),p.y(),p.z());
        }
        StockStationMenu menu(BlockPos p){return stations.menu(p).orElseThrow();}
        boolean scheduled(int i){
            var p=comparator(i);return world.hasBlockTick(live.blocks().blockKind(world.state(p).orElseThrow()),p);
        }
        int output(int i){return ((IntTag)world.blockEntity(comparator(i)).orElseThrow().children().get("OutputSignal")).value();}
    }
    private static final String WITH="commands.item.block.replace.success.known_item",COPY="commands.item.block.replace.success",
            MODIFY="commands.item.block.modify.success";
    private static void reply(List<byte[]> packets,String key,int... first)throws Exception{
        assert packets.size()==1:packets.size();
        var n=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        if(n.children().containsKey("color")&&n.children().get("extra") instanceof ListTag extra)n=(CompoundTag)extra.elements().getFirst();
        assert n.children().get("translate").equals(new StringTag(key)):n;
        if(first.length>0){
            var list=(ListTag)n.children().get("with");
            for(int i=0;i<first.length;i++)assert calcite.command.BlockSavedText.unwrap(list.elements().get(i)).equals(new IntTag(first[i])):n;
        }
    }
    private static void data(StockStationMenu menu,int progress,int total){
        var fields=menu.data();assert fields[2]==progress&&fields[3]==total:Arrays.toString(fields);
    }
    private static String name(byte[] body)throws Exception{
        return PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(body).varInt());
    }
    private static void updates(List<byte[]> packets,Stack input,int total)throws Exception{
        var slots=new ArrayList<PlayContainerPackets.SlotUpdate<Stack>>();var properties=new HashMap<Short,Short>();
        for(var packet:packets)switch(name(packet)){
            case "container_set_slot"->slots.add(PlayContainerPackets.readSlot(packet,ITEMS.stockMapCodec()));
            case "container_set_data"->{var prop=PlayContainerPackets.readDataSlot(packet);properties.put(prop.property(),prop.value());}
            default->throw new AssertionError(name(packet));
        }
        assert slots.size()==1&&slots.getFirst().slot()==0&&slots.getFirst().stack().equals(input):slots;
        assert properties.equals(Map.of((short)2,(short)0,(short)3,(short)total)):properties;
    }
    private static void commands(Case f)throws Exception{
        var viewer1=new StockPlayInventoryOwner(null,0,()->true);var viewer2=new StockPlayInventoryOwner(null,0,()->true);
        var one=new ArrayList<byte[]>();var two=new ArrayList<byte[]>();
        assert viewer1.openStation(f.stations,oven(0),StockStationMenu.Kind.FURNACE,()->true,one::add);
        assert viewer2.openStation(f.stations,oven(0),StockStationMenu.Kind.FURNACE,()->true,two::add);
        for(int i=0;i<3;i++){
            var p=oven(i);var family=FAMILIES.get(i);var menu=f.menu(p);data(menu,37,111);
            assert !f.scheduled(i)&&f.output(i)==0;
            f.write(p,"replace block $ container.0 with "+family.input+" 3",WITH,1);data(menu,37,111);
            f.write(p,"replace block $ container.1 with dirt",WITH,1);data(menu,37,111);
            f.write(p,"replace block $ container.2 with "+family.output,WITH,1);data(menu,37,111);
            assert f.menu(p)==menu:"command replaced an open menu object";
            assert !f.scheduled(i):"same input/fuel/result setItem touched comparator";
            // Save only Items: speed/progress/recipe receipt/custom name survive non-input changes.
            var saved=f.world.blockEntity(p).orElseThrow();
            assert saved.children().get("speed_multiplier").equals(new FloatTag(family.speed));
            assert saved.children().get("RecipesUsed").equals(USED);
            if(i==0){viewer1.broadcastTable(one::add);viewer2.broadcastTable(two::add);one.clear();two.clear();}
            f.write(p,"replace block $ container.0 with "+family.input+"[max_stack_size=32] 4",WITH,1);
            data(menu,0,family.total);assert f.scheduled(i):"changed input did not touch comparator";
            assert f.menu(p)==menu;
            if(i==0){viewer1.broadcastTable(one::add);viewer2.broadcastTable(two::add);
                updates(one,menu.slot(0),family.total);updates(two,menu.slot(0),family.total);}
            reply(f.execute("item replace entity Steve hotbar.0 from block "+coords(p)+" container.0"),
                    "commands.item.entity.replace.success.single",1);
            assert f.players.stock.held().equals(menu.slot(0));
            reply(f.execute("item replace block "+coords(p)+" container.3 with stone"),"commands.item.target.no_such_slot");
        }
        assert !f.scheduled(3);
        // hopper_mixed: a wrong result blocks cooking; the command clears only the output.
        f.write(BLOCKED,"replace block $ container.2 with air",WITH,1);
        data(f.menu(BLOCKED),0,200);assert !f.scheduled(3);
        viewer1.receiveTable(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(1),ignored->{});
        viewer2.receiveTable(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(1),ignored->{});
    }
    private static void afterTicks(Case f)throws Exception{
        f.owner.tick();f.owner.tick();
        for(int i=0;i<3;i++){
            var family=FAMILIES.get(i);var p=oven(i);var menu=f.menu(p);
            data(menu,2,family.total);assert menu.data()[0]==98&&f.output(i)==1;
            // Native count-only update of the same patch retains progress.
            f.write(p,"modify block $ container.0 {type:set_count,count:5}",MODIFY,1);
            data(menu,2,family.total);
            // Same item, changed ordinary component patch: restart cooking.
            f.write(p,"replace block $ container.0 with "+family.input+"[max_stack_size=16] 5",WITH,1);
            data(menu,0,family.total);
        }
        var blocked=f.menu(BLOCKED);data(blocked,2,200);assert blocked.data()[0]==24;
        assert blocked.slot(0).equals(item("raw_iron",2))&&blocked.slot(2)==null&&f.output(3)==0;
        // Direct group copies preserve the source cut and the destination's own recipe domain.
        var source=f.menu(oven(0));var sourceSlots=List.of(source.slot(0),source.slot(1),source.slot(2));
        f.write(oven(2),"override block $ container.* from block "+coords(oven(0))+" container.*",COPY,3);
        var smoker=f.menu(oven(2));for(int n=0;n<3;n++)assert smoker.slot(n).equals(sourceSlots.get(n));
        data(smoker,0,200);for(int n=0;n<3;n++)assert source.slot(n).equals(sourceSlots.get(n));
        f.write(oven(1),"replace block $ container.0 with air",WITH,1);data(f.menu(oven(1)),0,200);
        // Clearing absent input is still the native input reset path.
        f.write(oven(1),"replace block $ container.0 with air",WITH,1);data(f.menu(oven(1)),0,200);
    }
    private static void guard(Case f)throws Exception{
        for(var p:List.of(WRONG,PENDING)){
            var prior=f.world.blockEntity(p);
            reply(f.execute("item replace block "+coords(p)+" container.0 with stone"),"commands.generic.failed");
            reply(f.execute("item replace entity Steve hotbar.0 from block "+coords(p)+" container.0"),"commands.generic.failed");
            assert prior.equals(f.world.blockEntity(p));
        }
    }
    private static void load(TicketedStockLevel level)throws Exception{
        long stop=System.nanoTime()+30_000_000_000L;
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            var p=new ChunkPos(COLUMN.x()+dx,COLUMN.z()+dz);
            while(!level.available(p)){
                level.settleBetweenTicks();level.startWork(p,true);level.startWork(p,false);
                if(System.nanoTime()>stop)throw new AssertionError("held station neighborhood unavailable: "+p);Thread.sleep(1);
            }
        }
        level.settleBetweenTicks();level.promoteWaitingBodies();level.settleBetweenTicks();
        assert level.blocksTicking(COLUMN);
    }
    private static CompoundTag saved(ChunkNbtDocument doc,BlockPos p){
        return ((ListTag)doc.tag().children().get("block_entities")).elements().stream().filter(t->t instanceof CompoundTag e
                &&new IntTag(p.x()).equals(e.children().get("x"))&&new IntTag(p.y()).equals(e.children().get("y"))
                &&new IntTag(p.z()).equals(e.children().get("z"))).map(t->(CompoundTag)t).findFirst().orElseThrow();
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-furnace-item-command");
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
                    try(var hold=level.holdSpawn(COLUMN)){
                        load(level);owner.tick();var f=new Case(owner);commands(f);guard(f);
                        normal.set(true);afterTicks(f);
                    }
                }
            }
            try(var region=AnvilRegionFile.openReadOnly(terrain(root),COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.read(region.read(COLUMN).orElseThrow());
                for(int i=0;i<3;i++){
                    var family=FAMILIES.get(i);var row=saved(doc,oven(i));
                    assert row.children().get("speed_multiplier").equals(new FloatTag(family.speed));
                    assert row.children().get("CustomName").equals(new StringTag(family.name+" marker"));
                    assert row.children().get("RecipesUsed").equals(USED);
                    assert row.children().get("cooking_time_spent").equals(new IntTag(0));
                    assert row.children().get("cooking_total_time").equals(new IntTag(i==0?134:200));
                }
                var blocked=saved(doc,BLOCKED);
                assert blocked.children().get("cooking_time_spent").equals(new IntTag(2));
                assert blocked.children().get("lit_time_remaining").equals(new IntTag(24));
                assert ((ListTag)blocked.children().get("Items")).elements().size()==1;
            }
            System.out.println("stock furnace item commands: all three kinds, native input-only touch, speed-ceil progress resets, actual dual viewers, two real cooking ticks and Anvil reopen");
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
