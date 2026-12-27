package calcite.runtime;

import calcite.command.StockCommandTree;
import calcite.game.AuthoritativeMovement;
import calcite.game.BlockPos;
import calcite.game.PlayerInventory;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.UnaryOperator;

/** D571 physical block ItemAccessor, CAL-1748 saved fields and open_menu_listeners chest deltas. */
public final class StockBlockItemCommandTest {
    private static final String WORLD="minecraft:overworld";
    private static final BlockPos CHEST=new BlockPos(2,-60,2),BARREL=new BlockPos(1026,-60,2),STONE=new BlockPos(3,-60,2);
    private static final ChunkPos A=new ChunkPos(0,0),B=new ChunkPos(64,0);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static Stack item(String key,int count){return new Stack(StockItemData.id("minecraft:"+key),count,List.of());}
    private static PreparedCohortService.Player player(){
        var p=new Vec3(2,-60,0);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(p,zero,true,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,p,p,zero,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(0,1),"Steve",1,WORLD,motion);
    }
    private static final class Players implements PreparedCohortService.CommandAccess {
        final PreparedCohortService.Player player=player();
        final StockPlayInventoryOwner stock;
        final ArrayList<byte[]> sent=new ArrayList<>();
        Players()throws Exception{stock=new StockPlayInventoryOwner(null,0,()->true);stock.ingress().attach();}
        public boolean give(List<UUID> who,Stack item,int count){throw new AssertionError("not give");}
        public Optional<PlayerInventory.PickedStack<Stack>> readCommandCopy(UUID id,int slot){assert player.id().equals(id);return stock.readCommandCopy(slot);}
        public boolean replaceCommandCopy(UUID id,int slot,PlayerInventory.PickedStack<Stack> copy)throws IOException{
            assert player.id().equals(id);return stock.replaceCommandCopy(slot,copy,sent::add);}
        public boolean modifyItem(UUID id,int slot,UnaryOperator<Stack> modifier)throws IOException{
            assert player.id().equals(id);return stock.modifyCommandSlot(slot,modifier,sent::add);}
        public int replaceCommandCopies(UUID id,int[] slots,List<PlayerInventory.PickedStack<Stack>> copies)throws IOException{
            assert player.id().equals(id);return stock.replaceCommandCopies(slots,copies,sent::add);}
    }
    private static final class Fixture {
        final PreparedCohortService.TicketedWorld owner;final Players players;
        final LivePlayWorld live;
        Fixture(PreparedCohortService.TicketedWorld owner)throws Exception{
            this.owner=owner;players=new Players();live=owner.liveHooks(WORLD).orElseThrow().world();
        }
        Optional<List<byte[]>> execute(String command,int permission,boolean feedback)throws Exception{
            return StockLootRecipeCommands.execute(command,permission,feedback,players.player,List.of(players.player),owner,players);
        }
        List<byte[]> execute(String command)throws Exception{return execute(command,2,true).orElseThrow();}
        StockStorageMenu store(BlockPos pos)throws Exception{
            return new StockStorageMenu(live,List.of(pos),pos.equals(CHEST)?StockStorageMenu.Kind.CHEST:StockStorageMenu.Kind.BARREL,null,true);
        }
    }
    private static void reply(List<byte[]> packets,String key,int... first)throws Exception{
        assert packets.size()==1:packets.size();
        var n=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        if(n.children().containsKey("color")&&n.children().get("extra") instanceof ListTag extra)
            n=(CompoundTag)extra.elements().getFirst();
        assert n.children().get("translate").equals(new StringTag(key)):n;
        if(first.length>0){
            var list=(ListTag)n.children().get("with");
            for(int i=0;i<first.length;i++)assert calcite.command.BlockSavedText.unwrap(list.elements().get(i)).equals(new IntTag(first[i])):n;
        }
    }
    private static final String WITH="commands.item.block.replace.success.known_item",COPY="commands.item.block.replace.success",
            MODIFY="commands.item.block.modify.success";
    private static CompoundTag entity(BlockPos pos,String type,String marker){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:"+type),"x",new IntTag(pos.x()),
                "y",new IntTag(pos.y()),"z",new IntTag(pos.z()),"Items",new ListTag(0,List.of()),
                "CustomName",new StringTag(marker)));
    }
    private static int state(String type){
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+type))));
    }
    private static void seed(Path world,ChunkPos chunk,BlockPos block,String type,String marker)throws Exception{
        var doc=ChunkNbtDocument.createFull(chunk,-4);
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        fields.put("block_entities",new ListTag(10,List.of(entity(block,type,marker))));
        doc=doc.withTag(new CompoundTag(fields));
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        palette.set(block.x()&15,block.y()&15,block.z()&15,state(type));
        if(block.equals(CHEST))palette.set(STONE.x()&15,STONE.y()&15,STONE.z()&15,state("stone"));
        doc=doc.withSection(ChunkSectionNbt.create(-4).withPalette(palette.kind(),REG.blockStates(),palette));
        var terrain=world.resolve("dimensions/minecraft/overworld/region");
        try(var region=AnvilRegionFile.open(terrain,chunk.regionX(),chunk.regionZ(),true)){
            doc.writeTo(region,AnvilCompression.DEFLATE,1);
        }
    }
    private static void load(TicketedStockLevel level,ChunkPos pos)throws Exception{
        long stop=System.nanoTime()+30_000_000_000L;
        while(!level.available(pos)){
            level.settleBetweenTicks();level.startWork(pos,true);level.startWork(pos,false);
            if(System.nanoTime()>stop)throw new AssertionError("held stock chunk unavailable: "+pos);
            Thread.sleep(1);
        }
    }
    private static void observed(StockPlayInventoryOwner menu,List<byte[]> packets,int slot,Stack stack)throws Exception{
        menu.broadcastTable(packets::add);
        assert packets.size()==1:packets.size();
        var read=PlayContainerPackets.readSlot(packets.getFirst(),ITEMS.stockMapCodec());
        assert read.container()==1&&read.slot()==slot&&java.util.Objects.equals(read.stack(),stack):read;
        packets.clear();
    }
    private static String completeItem(String text,String choice){
        var suggestion=calcite.command.StockScalarSuggestions.suggestions(new PlayCommandSuggestions.Request(47,text),2).orElseThrow();
        if(!suggestion.suggestions().contains(choice))throw new AssertionError("missing projected component choice "+choice);
        return text.substring(0,suggestion.start())+choice+text.substring(suggestion.start()+suggestion.length());
    }
    private static void commandTargets(Fixture f)throws Exception{
        // Native CAL-1748: two separate region parts changed in place, no setblock.
        reply(f.execute("item replace block 2 -60 2 container.0 with diamond 3"),WITH,1,2,-60,2);
        reply(f.execute("item replace block 1026 -60 2 container.4 with emerald 5"),WITH,1,1026,-60,2);
        assert f.store(CHEST).slot(0).equals(item("diamond",3))&&f.store(BARREL).slot(4).equals(item("emerald",5));
        assert f.live.state(CHEST).orElseThrow()==state("chest")&&f.live.state(BARREL).orElseThrow()==state("barrel");

        // Native open_menu_listeners: two live viewers see only changed chest slots.
        var box=new StockPlayInventoryOwner(null,0,()->true);var another=new StockPlayInventoryOwner(null,0,()->true);
        var one=new ArrayList<byte[]>();var two=new ArrayList<byte[]>();
        assert box.openStorage(f.live,List.of(CHEST),StockStorageMenu.Kind.CHEST,()->true,one::add);
        assert another.openStorage(f.live,List.of(CHEST),StockStorageMenu.Kind.CHEST,()->true,two::add);
        assert one.size()==2&&two.size()==2;one.clear();two.clear();
        reply(f.execute("item replace block 2 -60 2 container.13 with minecraft:diamond_sword"),WITH,1,2,-60,2);
        observed(box,one,13,item("diamond_sword",1));observed(another,two,13,item("diamond_sword",1));
        String damagedCommand=completeItem(completeItem("/item replace block 2 -60 2 container.13 with minecraft:diamond_sword[dam","minecraft:damage=")+"3","]").substring(1);
        reply(f.execute(damagedCommand),WITH,1,2,-60,2);
        var damaged=f.store(CHEST).slot(13);
        assert ITEMS.effective(damaged,Component.DAMAGE).equals(new NumberValue(3));
        observed(box,one,13,damaged);observed(another,two,13,damaged);
        reply(f.execute("item replace block 2 -60 2 container.13 with minecraft:diamond_sword[damage=3]"),WITH,1,2,-60,2);
        box.broadcastTable(one::add);another.broadcastTable(two::add);
        assert one.isEmpty()&&two.isEmpty():"unchanged accepted slot must not resend";
        reply(f.execute("item replace block 2 -60 2 container.13 with minecraft:air"),WITH,1,2,-60,2);
        observed(box,one,13,null);observed(another,two,13,null);
        box.receiveTable(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(1),one::add);
        another.receiveTable(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(1),two::add);
    }
    private static void provider(Fixture f)throws Exception{
        reply(f.execute("item fill block 2 -60 2 hotbar.* from block 1026 -60 2 container.4"),COPY,9,2,-60,2);
        for(int n=0;n<9;n++)assert f.store(CHEST).slot(n).equals(item("emerald",5));
        assert f.store(BARREL).slot(4).equals(item("emerald",5));
        reply(f.execute("item replace entity Steve hotbar.0 from block 1026 -60 2 container.4"),
                "commands.item.entity.replace.success.single",1);
        assert f.players.sent.size()==1&&PlayContainerPackets.readSlot(f.players.sent.removeFirst(),ITEMS.stockMapCodec()).stack().equals(item("emerald",5));
        assert f.players.stock.held().equals(item("emerald",5));
        f.players.stock.inventory().setSlot(1,0,item("beef",2));f.players.stock.broadcastCommandInventory(ignored->{});
        reply(f.execute("item replace block 1026 -60 2 container.1 from entity Steve hotbar.1"),COPY,1,1026,-60,2);
        reply(f.execute("item modify block 1026 -60 2 container.1 {type:furnace_smelt}"),MODIFY,1,1026,-60,2);
        assert f.store(BARREL).slot(1).equals(item("cooked_beef",2))&&f.players.stock.inventory().slot(1,0).equals(item("beef",2));
        reply(f.execute("item modify block 1026 -60 2 container.1 {type:set_count,count:7}"),MODIFY,1,1026,-60,2);
        assert f.store(BARREL).slot(1).equals(item("cooked_beef",7));
        // Source same part remains a cut before writes; fallback clears every remaining slot.
        reply(f.execute("item override block 2 -60 2 container.* from block 2 -60 2 container.1"),COPY,27,2,-60,2);
        var chest=f.store(CHEST);assert chest.slot(0).equals(item("emerald",5));
        for(int n=1;n<27;n++)assert chest.slot(n)==null:"override fallback "+n;
        reply(f.execute("item replace block 2 -60 2 container.* with stone 4"),WITH,1,2,-60,2);
        assert f.store(CHEST).slot(0).equals(item("stone",4))&&f.store(CHEST).slot(1)==null;
        // The block target has only this part's count, not the player pseudo-slots.
        reply(f.execute("item fill block 1026 -60 2 inventory.* with dirt"),WITH,18,1026,-60,2);
        for(int n=9;n<27;n++)assert f.store(BARREL).slot(n).equals(item("dirt",1));
    }
    private static void guards(Fixture f)throws Exception{
        var before=f.live.blockEntity(CHEST).orElseThrow();
        reply(f.execute("item replace block 2 -60 2 container.27 with diamond"),"commands.item.target.no_such_slot");
        reply(f.execute("item replace block 3 -60 2 container.0 with diamond"),"commands.item.target.not_a_container",3,-60,2);
        reply(f.execute("item replace entity Steve hotbar.0 from block 3 -60 2 container.0"),"commands.item.source.not_a_container",3,-60,2);
        reply(f.execute("item replace block 900000 -60 2 container.0 with diamond"),"argument.pos.unloaded");
        assert f.execute("item replace block 2 -60 2 container.0 with diamond",1,true).isEmpty();
        var bundle=new Stack(StockItemData.id("minecraft:bundle"),1,List.of(
                new Change(Component.BUNDLE_CONTENTS,new BundleValue(List.of(item("dirt",1))))));
        f.players.stock.inventory().setSlot(2,0,bundle);f.players.stock.broadcastCommandInventory(ignored->{});
        f.players.stock.receiveInventory(PlayContainerPackets.BUNDLE_SELECT_ID,
                PlayContainerPackets.writeBundleSelection(new PlayContainerPackets.BundleSelection(38,0)),
                ignored->{throw new AssertionError("selection output");});
        reply(f.execute("item replace block 2 -60 2 container.0 from entity Steve hotbar.2"),"commands.item.target.failed");
        assert f.live.blockEntity(CHEST).orElseThrow().equals(before):"refused command wrote storage";
        // Unresolved loot is refused without changing or materializing anything.
        assert f.live.blockEntityField(CHEST,"LootTable",new StringTag("minecraft:chests/simple_dungeon"));
        var unresolved=f.live.blockEntity(CHEST).orElseThrow();
        reply(f.execute("item replace block 2 -60 2 container.0 with diamond"),"commands.generic.failed");
        assert f.live.blockEntity(CHEST).orElseThrow().equals(unresolved);
        f.live.blockEntityFields(CHEST,Map.of(),java.util.Set.of("LootTable"));
        assert f.live.blockEntity(CHEST).orElseThrow().equals(before);
    }
    private static CompoundTag reopened(Path world,ChunkPos chunk,BlockPos pos)throws Exception{
        try(var region=AnvilRegionFile.open(world.resolve("dimensions/minecraft/overworld/region"),chunk.regionX(),chunk.regionZ(),false)){
            var doc=ChunkNbtDocument.readFrom(region,chunk).orElseThrow();
            return ((ListTag)doc.tag().children().get("block_entities")).elements().stream()
                    .filter(t->t instanceof CompoundTag c&&new IntTag(pos.x()).equals(c.children().get("x"))).map(t->(CompoundTag)t)
                    .findFirst().orElseThrow();
        }
    }
    private static void tree()throws Exception{
        var tree=CommandTreePacket.read(CommandTreePacket.write(StockCommandTree.player(2)));
        var item=child(tree,tree.nodes().get(tree.root()),"item");
        for(String operation:List.of("replace","fill","override","modify")){
            var block=child(tree,child(tree,item,operation),"block");
            var coordinate=tree.nodes().get(block.children().getFirst());
            assert coordinate.kind() instanceof CommandTreePacket.Argument arg&&arg.parser()==1;
            var slots=tree.nodes().get(coordinate.children().getFirst());
            assert slots.kind() instanceof CommandTreePacket.Argument arg&&arg.parser()==50;
        }
    }
    private static CommandTreePacket.Node child(CommandTreePacket.Tree tree,CommandTreePacket.Node parent,String name){
        return parent.children().stream().map(tree.nodes()::get).filter(n->n.kind().equals(new CommandTreePacket.Literal(name))).findFirst().orElseThrow();
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-block-item-command");
        try{
            Path world=temp.resolve("world");StockWorldInitializer.createFlat(world,assets,42);
            seed(world,A,CHEST,"chest","chest marker");seed(world,B,BARREL,"barrel","barrel marker");
            try(var save=SavedWorldStart.open(world)){
                var events=new LiveBlockPublications();
                var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(Path.class,
                        PinnedVanillaRegistrySnapshot.class,LiveBlockPublications.class,java.util.function.BiConsumer.class,
                        java.util.function.BooleanSupplier.class,boolean.class);
                ctor.setAccessible(true);
                var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,events,
                        (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,edit)->{},
                        (java.util.function.BooleanSupplier)()->true,true);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(new AtomicInteger()::incrementAndGet);var level=owner.level(WORLD);
                    try(var holdA=level.holdSpawn(A);var holdB=level.holdSpawn(B)){
                        load(level,A);load(level,B);var fixture=new Fixture(owner);
                        commandTargets(fixture);provider(fixture);guards(fixture);
                        String patchCommand=completeItem(completeItem("/item replace block 2 -60 2 container.14 with diamond[max_st","minecraft:max_stack_size=")+"5","]").substring(1)+" 3";
                        reply(fixture.execute(patchCommand),WITH,1,2,-60,2);
                        var patched=fixture.store(CHEST).slot(14);
                        assert patched.count()==3&&ITEMS.effective(patched,Component.MAX_STACK_SIZE).equals(new NumberValue(5));

                        assert fixture.live.blockEntity(CHEST).orElseThrow().children().get("CustomName").equals(new StringTag("chest marker"));
                        assert fixture.live.blockEntity(BARREL).orElseThrow().children().get("CustomName").equals(new StringTag("barrel marker"));
                    }
                }
            }
            var chest=reopened(world,A,CHEST);var barrel=reopened(world,B,BARREL);
            assert chest.children().get("CustomName").equals(new StringTag("chest marker"));
            assert barrel.children().get("CustomName").equals(new StringTag("barrel marker"));
            var stored=(ListTag)chest.children().get("Items");
            assert stored.elements().size()==2&&StockItemData.fromSavedPlay((CompoundTag)stored.elements().getFirst()).stack().equals(item("stone",4));
            var patched=StockItemData.fromSavedPlay((CompoundTag)stored.elements().getLast()).stack();
            assert patched.item()==item("diamond",3).item()&&patched.count()==3&&ITEMS.effective(patched,Component.MAX_STACK_SIZE).equals(new NumberValue(5));
            assert ((ListTag)barrel.children().get("Items")).elements().size()==20;
            tree();
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("native chest/barrel item commands: two real regions, duplicate-free viewer deltas, slot provider and live modifiers, source cuts, refusal/loot guards and persisted reopen");
    }
}
