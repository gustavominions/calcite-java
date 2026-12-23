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

/** Native ordinary shulker ItemAccessor, absent empty Items, real lid and viewer owners. */
public final class StockShulkerItemCommandTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static BlockPos at(int x,int y,int z){return new BlockPos(COLUMN.x()*16+x,y,COLUMN.z()*16+z);}
    private static final BlockPos BOX=at(4,-60,5),RED=at(10,-60,5);
    private static BlockPos comparator(BlockPos box){return box.offset(0,0,1);}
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
    private static Path terrain(Path root){return root.resolve("dimensions/minecraft/overworld/region");}
    private static void seed(Path root,ChunkPos column,Map<BlockPos,Integer> blocks,List<Tag> entities)throws Exception{
        var doc=ChunkNbtDocument.createFull(column,-4);var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("isLightOn",new ByteTag((byte)1));fields.put("block_entities",new ListTag(10,entities));doc=doc.withTag(new CompoundTag(fields));
        var sections=new TreeMap<Integer,RuntimePalette>();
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
        rows.add(row(BOX,"shulker_box",Map.of("CustomName",new StringTag("plain marker"))));
        rows.add(row(RED,"shulker_box",Map.of("CustomName",new StringTag("red marker"),
                "Items",new ListTag(10,List.of(slotted(item("diamond",3),4))))));
        for(var p:List.of(BOX,RED)){
            blocks.put(p,state(p.equals(BOX)?"shulker_box":"red_shulker_box",Map.of("facing","up")));
            blocks.put(p.offset(0,-1,0),state("stone",Map.of()));
            blocks.put(comparator(p),state("comparator",Map.of("facing","north")));
            blocks.put(comparator(p).offset(0,-1,0),state("stone",Map.of()));
            rows.add(row(comparator(p),"comparator",Map.of("OutputSignal",new IntTag(0))));
        }
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            var p=new ChunkPos(COLUMN.x()+dx,COLUMN.z()+dz);
            seed(root,p,p.equals(COLUMN)?blocks:Map.of(),p.equals(COLUMN)?rows:List.of());
        }
    }
    private static PreparedCohortService.Player player(){
        var p=new Vec3(BOX.x()+.5,-59,BOX.z()+.5);var zero=new Vec3(0,0,0);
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
        final LiveBlockPublications publications;
        Case(PreparedCohortService.TicketedWorld owner,LiveBlockPublications publications)throws Exception{
            this.owner=owner;live=owner.liveHooks(DIM).orElseThrow();world=live.world();players=new Players();this.publications=publications;
        }
        List<byte[]> execute(String text)throws Exception{
            return StockLootRecipeCommands.execute(text,2,true,players.player,List.of(players.player),owner,players).orElseThrow();
        }
        void write(BlockPos p,String spec,String key,int number)throws Exception{
            reply(execute("item "+spec.replace("$",coords(p))),key,number,p.x(),p.y(),p.z());
        }
        StockStorageMenu store(BlockPos p)throws Exception{return new StockStorageMenu(world,List.of(p),StockStorageMenu.Kind.SHULKER,null,true);}
        boolean scheduled(BlockPos box){var p=comparator(box);return world.hasBlockTick(live.blocks().blockKind(world.state(p).orElseThrow()),p);}
        int output(BlockPos box){return ((IntTag)world.blockEntity(comparator(box)).orElseThrow().children().get("OutputSignal")).value();}
        List<Integer> lidEvents()throws Exception{
            var counts=new ArrayList<Integer>();
            for(var packet:publications.drain())if(packet.radius()==64){
                var event=PlayBlockEventPacket.decode(packet.body());
                assert event.position().pack()==BOX.pack()&&event.first()==1;
                counts.add(event.second());
            }
            return counts;
        }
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
    private static void observe(StockPlayInventoryOwner stock,List<byte[]> packets,Map<Integer,Stack> expected)throws Exception{
        stock.broadcastTable(packets::add);var actual=new LinkedHashMap<Integer,Stack>();
        for(var packet:packets){
            var slot=PlayContainerPackets.readSlot(packet,ITEMS.stockMapCodec());
            assert slot.container()==1&&!actual.containsKey((int)slot.slot());
            actual.put((int)slot.slot(),slot.stack());
        }
        assert actual.equals(expected):actual;
        packets.clear();
    }
    private static void run(Case f,java.util.concurrent.atomic.AtomicBoolean normal)throws Exception{
        assert f.store(BOX).size()==27&&f.store(RED).size()==27;
        assert !f.world.blockEntity(BOX).orElseThrow().children().containsKey("Items");
        var first=new StockPlayInventoryOwner(null,0,()->true);var second=new StockPlayInventoryOwner(null,0,()->true);
        var one=new ArrayList<byte[]>();var two=new ArrayList<byte[]>();
        assert first.openStorage(f.world,List.of(BOX),StockStorageMenu.Kind.SHULKER,()->true,one::add);
        assert second.openStorage(f.world,List.of(BOX),StockStorageMenu.Kind.SHULKER,()->true,two::add);
        one.clear();two.clear();
        assert !f.scheduled(BOX)&&!f.scheduled(RED);
        // Ordinary equal setItem still touches the native analog owner.
        f.write(RED,"replace block $ container.4 with diamond 3",WITH,1);assert f.scheduled(RED);
        f.write(BOX,"replace block $ container.0 from block "+coords(RED)+" container.4",COPY,1);
        assert f.scheduled(BOX);observe(first,one,Map.of(0,item("diamond",3)));observe(second,two,Map.of(0,item("diamond",3)));
        assert f.store(RED).slot(4).equals(item("diamond",3));
        f.write(BOX,"replace block $ container.26 with beef 2",WITH,1);
        f.write(BOX,"modify block $ container.26 {type:furnace_smelt}",MODIFY,1);
        f.write(BOX,"modify block $ container.26 {type:set_count,count:7}",MODIFY,1);
        observe(first,one,Map.of(26,item("cooked_beef",7)));observe(second,two,Map.of(26,item("cooked_beef",7)));
        reply(f.execute("item replace entity Steve hotbar.0 from block "+coords(BOX)+" container.26"),
                "commands.item.entity.replace.success.single",1);
        assert f.players.stock.held().equals(item("cooked_beef",7));
        f.write(BOX,"replace block $ container.26 with cooked_beef 7",WITH,1);
        observe(first,one,Map.of());observe(second,two,Map.of());
        assert f.world.blockEntity(BOX).orElseThrow().children().get("Items") instanceof ListTag list&&list.elements().size()==2;

        normal.set(true);f.owner.tick();assert f.lidEvents().equals(List.of(1,2));
        f.owner.tick();assert f.lidEvents().isEmpty()&&f.world.lids.active(BOX);
        assert f.output(BOX)==1&&f.output(RED)==1;
        f.write(BOX,"override block $ container.* with air",WITH,27);
        assert !f.world.blockEntity(BOX).orElseThrow().children().containsKey("Items"):"native empty shulker omits Items";
        var removed=new LinkedHashMap<Integer,Stack>();removed.put(0,null);removed.put(26,null);
        observe(first,one,removed);observe(second,two,removed);
        assert f.world.lids.active(BOX):"command replaced the opened shulker owner";
        f.write(RED,"override block $ container.* with stone 4",WITH,27);
        assert f.store(RED).slot(0).equals(item("stone",4))&&f.store(RED).slot(4)==null;
        assert f.scheduled(BOX);
        f.owner.tick();f.owner.tick();
        assert f.output(BOX)==0&&f.output(RED)==1&&f.lidEvents().isEmpty();
        first.receiveTable(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(1),ignored->{});
        second.receiveTable(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(1),ignored->{});
        f.owner.tick();assert f.lidEvents().equals(List.of(1,0))&&!first.tableOpen()&&!second.tableOpen();
    }
    private static void load(TicketedStockLevel level)throws Exception{
        long stop=System.nanoTime()+30_000_000_000L;
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            var p=new ChunkPos(COLUMN.x()+dx,COLUMN.z()+dz);
            while(!level.available(p)){
                level.settleBetweenTicks();level.startWork(p,true);level.startWork(p,false);
                if(System.nanoTime()>stop)throw new AssertionError("held shulker neighborhood unavailable: "+p);Thread.sleep(1);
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
            var plain=saved(doc,BOX);var red=saved(doc,RED);
            assert !plain.children().containsKey("Items");
            assert plain.children().get("CustomName").equals(new StringTag("plain marker"))&&red.children().get("CustomName").equals(new StringTag("red marker"));
            var entries=(ListTag)red.children().get("Items");assert entries.elements().size()==1;
            assert entries.elements().getFirst().equals(slotted(item("stone",4),0));
            assert saved(doc,comparator(BOX)).children().get("OutputSignal").equals(new IntTag(0));
            assert saved(doc,comparator(RED)).children().get("OutputSignal").equals(new IntTag(1));
            for(var p:List.of(BOX,RED)){
                int state=doc.section(p.y()>>4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow()
                        .get(p.x()&15,p.y()&15,p.z()&15);
                assert state==state(p.equals(BOX)?"shulker_box":"red_shulker_box",Map.of("facing","up"));
            }
        }
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-shulker-item-command");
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
                    try(var hold=level.holdSpawn(COLUMN)){load(level);owner.tick();run(new Case(owner,pubs),normal);}
                }
            }
            persisted(root);
            System.out.println("stock shulker item commands: ordinary colored/undyed access, native omitted empty Items, exact two-viewer deltas and lid counts, real comparator ticks and Anvil reopen");
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
