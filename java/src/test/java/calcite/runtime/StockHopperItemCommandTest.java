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

/** D571 resolved ordinary hopper/dropper/dispenser setItem and the live transfer/analog owner. */
public final class StockHopperItemCommandTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final List<StockStorageMenu.Kind> DESTINATIONS=List.of(
            StockStorageMenu.Kind.BARREL,StockStorageMenu.Kind.DISPENSER,StockStorageMenu.Kind.DROPPER);
    private static BlockPos at(int x,int y,int z){return new BlockPos(COLUMN.x()*16+x,y,COLUMN.z()*16+z);}
    private static BlockPos hopper(int i){return at(2+4*i,-59,3);}
    private static BlockPos target(int i){return hopper(i).offset(0,-1,0);}
    private static BlockPos hopperComparator(int i){return hopper(i).offset(0,0,-1);}
    private static BlockPos targetComparator(int i){return target(i).offset(0,0,1);}
    private static final BlockPos BAD_HOPPER=at(1,-59,12),BAD_DISPENSER=at(4,-59,12),
            BAD_DROPPER=at(7,-59,12),PENDING=at(10,-59,12);
    private static int state(String name,Map<String,String> props){
        var fields=new LinkedHashMap<String,Tag>();props.forEach((k,v)->fields.put(k,new StringTag(v)));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(fields))));
    }
    private static int state(String name){return state(name,Map.of());}
    private static Stack item(String name,int count){return new Stack(StockItemData.id("minecraft:"+name),count,List.of());}
    private static String coords(BlockPos p){return p.x()+" "+p.y()+" "+p.z();}
    private static CompoundTag entity(BlockPos p,String kind,Map<String,Tag> data){
        var fields=new LinkedHashMap<String,Tag>(data);
        fields.put("id",new StringTag("minecraft:"+kind));fields.put("x",new IntTag(p.x()));
        fields.put("y",new IntTag(p.y()));fields.put("z",new IntTag(p.z()));
        return new CompoundTag(fields);
    }
    private static final ListTag EMPTY=new ListTag(0,List.of());
    private static void seed(Path world,ChunkPos column,Map<BlockPos,Integer> blocks,List<Tag> entities)throws Exception{
        var doc=ChunkNbtDocument.createFull(column,-4);
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        fields.put("block_entities",new ListTag(10,entities));doc=doc.withTag(new CompoundTag(fields));
        var sections=new TreeMap<Integer,RuntimePalette>();
        blocks.forEach((p,s)->sections.computeIfAbsent(p.y()>>4,k->new RuntimePalette(
                RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0)).set(p.x()&15,p.y()&15,p.z()&15,s));
        for(var row:sections.entrySet())doc=doc.withSection(ChunkSectionNbt.create(row.getKey()).withPalette(
                RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),row.getValue()));
        try(var region=AnvilRegionFile.open(terrain(world),column.regionX(),column.regionZ(),true)){
            doc.writeTo(region,AnvilCompression.DEFLATE,1);
        }
    }
    private static Path terrain(Path world){return world.resolve("dimensions/minecraft/overworld/region");}
    private static void fixture(Path world)throws Exception{
        var blocks=new LinkedHashMap<BlockPos,Integer>();var entities=new ArrayList<Tag>();
        for(int i=0;i<3;i++){
            var hopper=hopper(i);var target=target(i);String kind=DESTINATIONS.get(i).title;
            blocks.put(hopper,state("hopper",Map.of("facing","down","enabled","true")));
            blocks.put(target,state(kind));
            entities.add(entity(hopper,"hopper",Map.of("Items",EMPTY,"TransferCooldown",new IntTag(0),"CustomName",new StringTag("hopper "+i))));
            entities.add(entity(target,kind,Map.of("Items",EMPTY,"CustomName",new StringTag(kind+" marker"))));
            for(var comparator:List.of(hopperComparator(i),targetComparator(i))){
                blocks.put(comparator,state("comparator",Map.of("facing",comparator.equals(hopperComparator(i))?"south":"north")));
                blocks.put(comparator.offset(0,-1,0),state("stone"));
                entities.add(entity(comparator,"comparator",Map.of("OutputSignal",new IntTag(0))));
            }
        }
        blocks.put(BAD_HOPPER,state("hopper"));entities.add(entity(BAD_HOPPER,"dropper",Map.of("Items",EMPTY)));
        blocks.put(BAD_DISPENSER,state("dispenser"));entities.add(entity(BAD_DISPENSER,"hopper",Map.of("Items",EMPTY)));
        blocks.put(BAD_DROPPER,state("dropper"));
        blocks.put(PENDING,state("dispenser"));entities.add(entity(PENDING,"dispenser",Map.of(
                "LootTable",new StringTag("minecraft:chests/simple_dungeon"),"LootTableSeed",new LongTag(123))));
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            var p=new ChunkPos(COLUMN.x()+dx,COLUMN.z()+dz);
            seed(world,p,p.equals(COLUMN)?blocks:Map.of(),p.equals(COLUMN)?entities:List.of());
        }
    }
    private static PreparedCohortService.Player player(){
        var p=new Vec3(hopper(0).x()+.5,-58,hopper(0).z()+.5);var zero=new Vec3(0,0,0);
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
        Case(PreparedCohortService.TicketedWorld owner)throws Exception{
            this.owner=owner;live=owner.liveHooks(DIM).orElseThrow();world=live.world();players=new Players();
        }
        List<byte[]> execute(String command)throws Exception{
            return StockLootRecipeCommands.execute(command,2,true,players.player,List.of(players.player),owner,players).orElseThrow();
        }
        void target(BlockPos p,String spec,String key,int count)throws Exception{
            reply(execute("item "+spec.replace("$",coords(p))),key,count,p.x(),p.y(),p.z());
        }
        StockStorageMenu store(BlockPos p,StockStorageMenu.Kind kind)throws Exception{
            return new StockStorageMenu(world,List.of(p),kind,null,true);
        }
        boolean scheduled(BlockPos p){
            return world.hasBlockTick(live.blocks().blockKind(world.state(p).orElseThrow()),p);
        }
        int output(BlockPos p){return ((IntTag)world.blockEntity(p).orElseThrow().children().get("OutputSignal")).value();}
    }
    private static void reply(List<byte[]> packets,String key,int... first)throws Exception{
        assert packets.size()==1:packets.size();
        var n=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        if(n.children().containsKey("color")&&n.children().get("extra") instanceof ListTag extra)
            n=(CompoundTag)extra.elements().getFirst();
        assert n.children().get("translate").equals(new StringTag(key)):n;
        if(first.length>0){
            var rows=(ListTag)n.children().get("with");
            for(int i=0;i<first.length;i++)assert calcite.command.BlockSavedText.unwrap(rows.elements().get(i)).equals(new IntTag(first[i])):n;
        }
    }
    private static final String WITH="commands.item.block.replace.success.known_item",
            FROM="commands.item.block.replace.success",MODIFY="commands.item.block.modify.success";
    private static void operations(Case f)throws Exception{
        for(int i=0;i<3;i++){
            var h=hopper(i);var p=target(i);var kind=DESTINATIONS.get(i);
            assert f.scheduled(h)&&!f.scheduled(hopperComparator(i))&&!f.scheduled(targetComparator(i));
            f.target(h,"fill block $ container.* with dirt",WITH,5);
            for(int n=0;n<5;n++)assert f.store(h,StockStorageMenu.Kind.HOPPER).slot(n).equals(item("dirt",1));
            // Native override uses the first entry followed by empty slots.
            f.target(h,"override block $ container.* with stone 5",WITH,5);
            assert f.store(h,StockStorageMenu.Kind.HOPPER).slot(0).equals(item("stone",5));
            for(int n=1;n<5;n++)assert f.store(h,StockStorageMenu.Kind.HOPPER).slot(n)==null;
            f.target(h,"replace block $ container.4 with beef 2",WITH,1);
            f.target(h,"modify block $ container.4 {type:furnace_smelt}",MODIFY,1);
            assert f.store(h,StockStorageMenu.Kind.HOPPER).slot(4).equals(item("cooked_beef",2));
            assert !f.scheduled(hopperComparator(i)):"hopper setItem incorrectly touched its comparator";
            // The store identity and its slot bounds drive both source and destination.
            f.target(p,"replace block $ container."+(kind.size-1)+" from block "+coords(h)+" container.4",FROM,1);
            assert f.store(p,kind).slot(kind.size-1).equals(item("cooked_beef",2));
            assert f.scheduled(targetComparator(i)):"ordinary container omitted native touch";
            reply(f.execute("item replace entity Steve hotbar.0 from block "+coords(p)+" container."+(kind.size-1)),
                    "commands.item.entity.replace.success.single",1);
            assert f.players.stock.held().equals(item("cooked_beef",2));
            f.target(h,"replace block $ container.4 with air",WITH,1);
            f.target(p,"replace block $ container."+(kind.size-1)+" with air",WITH,1);
            f.target(p,"replace block $ container.0 from block "+coords(h)+" container.0",FROM,1);
            f.target(p,"modify block $ container.0 {type:set_count,count:3}",MODIFY,1);
            assert f.store(p,kind).slot(0).equals(item("stone",3));
            assert ((IntTag)f.world.blockEntity(h).orElseThrow().children().get("TransferCooldown")).value()==0;
            reply(f.execute("item replace block "+coords(h)+" container.5 with stone"),"commands.item.target.no_such_slot");
            reply(f.execute("item replace entity Steve hotbar.0 from block "+coords(p)+" container."+kind.size),
                    "commands.item.source.no_such_slot");
            assert f.output(hopperComparator(i))==0&&f.output(targetComparator(i))==0;
        }
        // All three hoppers are untouched by /item, despite accepted and persisted slot writes.
        for(int i=0;i<3;i++)assert !f.scheduled(hopperComparator(i));
    }
    private static void guards(Case f)throws Exception{
        for(var p:List.of(BAD_HOPPER,BAD_DISPENSER,BAD_DROPPER,PENDING)){
            var before=f.world.blockEntity(p);
            reply(f.execute("item replace block "+coords(p)+" container.0 with stone"),"commands.generic.failed");
            reply(f.execute("item replace entity Steve hotbar.0 from block "+coords(p)+" container.0"),"commands.generic.failed");
            assert f.world.blockEntity(p).equals(before):p;
        }
    }
    private static void liveTick(Case f)throws Exception{
        // Native hopper_mixed tick 1: each admitted pair moves exactly one item.
        f.owner.tick();
        for(int i=0;i<3;i++){
            var h=hopper(i);var p=target(i);
            assert f.store(h,StockStorageMenu.Kind.HOPPER).slot(0).equals(item("stone",4)):i;
            assert f.store(p,DESTINATIONS.get(i)).slot(0).equals(item("stone",4)):i;
            assert f.world.blockEntity(h).orElseThrow().children().get("TransferCooldown").equals(new IntTag(8));
            assert f.scheduled(hopperComparator(i)):"real transfer omitted comparator notice";
            assert f.output(hopperComparator(i))==0&&f.output(targetComparator(i))==0;
        }
        f.owner.tick();
        for(int i=0;i<3;i++){
            assert f.output(targetComparator(i))==1:"ordinary command comparator delay";
            assert f.output(hopperComparator(i))==0:"hopper comparator fired early";
        }
        f.owner.tick();
        for(int i=0;i<3;i++){
            assert f.output(hopperComparator(i))==1:"hopper transfer comparator delay";
            assert f.store(hopper(i),StockStorageMenu.Kind.HOPPER).slot(0).equals(item("stone",4));
            assert f.store(target(i),DESTINATIONS.get(i)).slot(0).equals(item("stone",4));
        }
    }
    private static void load(TicketedStockLevel level)throws Exception{
        long stop=System.nanoTime()+30_000_000_000L;
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            var p=new ChunkPos(COLUMN.x()+dx,COLUMN.z()+dz);
            while(!level.available(p)){
                level.settleBetweenTicks();level.startWork(p,true);level.startWork(p,false);
                if(System.nanoTime()>stop)throw new AssertionError("held hopper neighborhood unavailable: "+p);
                Thread.sleep(1);
            }
        }
        level.settleBetweenTicks();level.promoteWaitingBodies();level.settleBetweenTicks();
        assert level.blocksTicking(COLUMN):"fixture lacks real block-ticking body";
    }
    private static CompoundTag saved(ChunkNbtDocument doc,BlockPos p){
        return ((ListTag)doc.tag().children().get("block_entities")).elements().stream()
                .filter(t->t instanceof CompoundTag c&&new IntTag(p.x()).equals(c.children().get("x"))
                        &&new IntTag(p.y()).equals(c.children().get("y"))&&new IntTag(p.z()).equals(c.children().get("z")))
                .map(t->(CompoundTag)t).findFirst().orElseThrow();
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-hopper-item-command");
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
                        load(level);
                        // Register/unpack the held neighborhood at the current time without advancing gameplay.
                        owner.tick();
                        var f=new Case(owner);
                        operations(f);guards(f);
                        normal.set(true);liveTick(f);
                    }
                }
            }
            try(var region=AnvilRegionFile.openReadOnly(terrain(root),COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.read(region.read(COLUMN).orElseThrow());
                for(int i=0;i<3;i++){
                    for(var p:List.of(hopper(i),target(i))){
                        var row=saved(doc,p);var items=(ListTag)row.children().get("Items");
                        assert items.elements().size()==1;
                        assert StockItemData.fromSavedPlay((CompoundTag)items.elements().getFirst()).stack().equals(item("stone",4));
                        assert row.children().get("CustomName").equals(new StringTag(p.equals(hopper(i))?"hopper "+i:DESTINATIONS.get(i).title+" marker"));
                    }
                    for(var p:List.of(hopperComparator(i),targetComparator(i)))assert saved(doc,p).children().get("OutputSignal").equals(new IntTag(1));
                }
                assert saved(doc,PENDING).children().get("LootTableSeed").equals(new LongTag(123));
            }
            System.out.println("stock hopper/dispenser/dropper command: exact ranges and saved item access, hopper no touch vs ordinary comparator delay, three real transfers, guard and Anvil reopen");
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
