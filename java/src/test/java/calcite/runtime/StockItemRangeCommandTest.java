package calcite.runtime;

import calcite.command.StockCommandTree;
import calcite.game.AuthoritativeMovement;
import calcite.game.PlayerInventory;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.world.StockItemData;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.random.RandomGenerator;

/** Native Provider.of/cycle/or_empty and actual owner range broadcasts (D571/CAL-165). */
public final class StockItemRangeCommandTest {
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final class Draws extends Random {
        final ArrayList<Integer> bounds=new ArrayList<>();
        @Override public int nextInt(int bound){bounds.add(bound);return bound-1;}
    }
    private static Stack item(String key,int count){return new Stack(StockItemData.id("minecraft:"+key),count,List.of());}
    private static PreparedCohortService.Player player(int id,String name){
        var p=new Vec3(id,64,0);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(p,zero,true,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,p,p,zero,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(0,id),name,id,"minecraft:overworld",motion);
    }
    private record Packet(UUID recipient,byte[] body){}
    private record Read(UUID owner,int slot){}
    private static final class Owner implements PreparedCohortService.TicketedWorld,PreparedCohortService.CommandAccess{
        final PreparedCohortService.Player steve=player(1,"Steve"),alice=player(2,"Alice");
        final List<PreparedCohortService.Player> players=List.of(steve,alice);
        final Map<UUID,StockPlayInventoryOwner> inventories=new LinkedHashMap<>();
        final StockBlockLoot loot;final Draws rng=new Draws();
        final ArrayList<Packet> sent=new ArrayList<>();final ArrayList<Read> reads=new ArrayList<>();
        int writes,batches,single;
        Owner(StockBlockLoot loot)throws Exception{
            this.loot=loot;
            for(var player:players){
                var owner=new StockPlayInventoryOwner(null,0,()->true);
                owner.ingress().attach();inventories.put(player.id(),owner);
            }
        }
        StockPlayInventoryOwner one(){return inventories.get(steve.id());}
        StockPlayInventoryOwner two(){return inventories.get(alice.id());}
        public Optional<StockBlockLoot> blockLoot(){return Optional.of(loot);}
        public Optional<RandomGenerator> commandLootRandom(String dim){return Optional.of(rng);}
        public TicketedStockLevel level(){throw new AssertionError("plain range must not access chunks");}
        public void tick(){}
        public void close(){}
        public boolean give(List<UUID> who,Stack item,int count){throw new AssertionError("not give");}
        public Optional<PlayerInventory.PickedStack<Stack>> readCommandCopy(UUID who,int slot){
            reads.add(new Read(who,slot));return inventories.get(who).readCommandCopy(slot);
        }
        public boolean replaceCommandCopy(UUID who,int slot,PlayerInventory.PickedStack<Stack> copy)throws IOException{
            single++;boolean ok=inventories.get(who).replaceCommandCopy(slot,copy,b->sent.add(new Packet(who,b)));
            if(ok)writes++;
            return ok;
        }
        public boolean modifyItem(UUID who,int slot,UnaryOperator<Stack> modifier)throws IOException{
            single++;boolean ok=inventories.get(who).modifyCommandSlot(slot,modifier,b->sent.add(new Packet(who,b)));
            if(ok)writes++;
            return ok;
        }
        public int replaceCommandCopies(UUID who,int[] slots,List<PlayerInventory.PickedStack<Stack>> copies)throws IOException{
            batches++;int n=inventories.get(who).replaceCommandCopies(slots,copies,b->sent.add(new Packet(who,b)));writes+=n;return n;
        }
        public int modifyItems(UUID who,int[] slots,UnaryOperator<Stack> modifier)throws IOException{
            batches++;int n=inventories.get(who).modifyCommandSlots(slots,modifier,b->sent.add(new Packet(who,b)));writes+=n;return n;
        }
        Optional<List<byte[]>> run(String command,int permission,boolean feedback)throws IOException{
            return StockLootRecipeCommands.execute(command,permission,feedback,steve,players,this,this);
        }
        List<byte[]> run(String command)throws IOException{return run(command,2,true).orElseThrow();}
        void reset(){sent.clear();reads.clear();rng.bounds.clear();writes=batches=single=0;}
        void seed(){for(var inv:inventories.values())try{inv.broadcastCommandInventory(ignored->{});}
            catch(ProtocolException e){throw new AssertionError(e);}reset();}
    }
    private static void reply(List<byte[]> packets,String key,Integer count)throws Exception{
        assert packets.size()==1:packets.size();
        var n=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        if(n.children().containsKey("color")&&n.children().get("extra") instanceof ListTag extra)
            n=(CompoundTag)extra.elements().getFirst();
        assert n.children().get("translate").equals(new StringTag(key)):n;
        if(count!=null){
            var args=(ListTag)n.children().get("with");
            assert calcite.command.BlockSavedText.unwrap(args.elements().getFirst()).equals(new IntTag(count)):n;
        }
    }
    private static void frames(Owner owner,UUID who,int previous,List<Integer> slots,List<Stack> stacks)throws Exception{
        var found=owner.sent.stream().filter(p->p.recipient().equals(who)).toList();
        assert found.size()==slots.size():found.size()+" vs "+slots.size();
        for(int i=0;i<slots.size();i++){
            var p=PlayContainerPackets.readSlot(found.get(i).body(),ITEMS.stockMapCodec());
            assert p.container()==0&&p.slot()==slots.get(i)&&p.state()==((previous+i+1)&32767):p;
            assert Objects.equals(p.stack(),stacks.get(i)):p;
        }
    }
    private static final String REPLACED="commands.item.entity.replace.success.single";
    private static final String KNOWN=REPLACED+".known_item";
    private static void withProviders(StockBlockLoot loot)throws Exception{
        var owner=new Owner(loot);var one=owner.one();var inv=one.inventory();
        inv.setSlot(10,0,item("stone",3));owner.seed();int state=one.initialContent().state();
        reply(owner.run("item replace entity Steve inventory.* with minecraft:stick 2"),KNOWN,1);
        assert inv.slot(9,0).equals(item("stick",2))&&inv.slot(10,0).equals(item("stone",3));
        assert owner.writes==1&&owner.batches==1&&owner.single==0;
        frames(owner,owner.steve.id(),state,List.of(9),List.of(item("stick",2)));
        owner.reset();state=one.initialContent().state();
        // Native player_has_slot removes the last 18 of container.*; broadcast is
        // in menu order (inventory before hotbar) even though writes are hotbar first.
        long epoch=inv.handEpoch();
        reply(owner.run("item fill entity Steve container.* with bread"),KNOWN,36);
        var slots=java.util.stream.IntStream.range(9,45).boxed().toList();
        frames(owner,owner.steve.id(),state,slots,java.util.Collections.nCopies(36,item("bread",1)));
        assert owner.writes==36&&owner.batches==1&&owner.single==0&&inv.handEpoch()==epoch+1;
        owner.reset();state=one.initialContent().state();
        reply(owner.run("item fill entity Steve hotbar.* with bread"),KNOWN,9);
        assert owner.writes==9&&owner.batches==1&&owner.sent.isEmpty()&&inv.handEpoch()==epoch+2;
        owner.reset();state=one.initialContent().state();
        reply(owner.run("item override entity Steve hotbar.* with stick"),KNOWN,9);
        var want=new ArrayList<Stack>();want.add(item("stick",1));for(int n=1;n<9;n++)want.add(null);
        frames(owner,owner.steve.id(),state,java.util.stream.IntStream.range(36,45).boxed().toList(),want);
        assert inv.slot(0,0).equals(item("stick",1));for(int n=1;n<9;n++)assert inv.slot(n,0)==null;
        assert inv.slot(9,0).equals(item("bread",1));
        owner.reset();int a=one.initialContent().state(),b=owner.two().initialContent().state();
        reply(owner.run("item fill entity @a hotbar.* with stone"),"commands.item.entity.replace.success.multiple.known_item",2);
        assert owner.writes==18&&owner.batches==2&&owner.sent.size()==18;
        slots=java.util.stream.IntStream.range(36,45).boxed().toList();
        frames(owner,owner.steve.id(),a,slots,java.util.Collections.nCopies(9,item("stone",1)));
        frames(owner,owner.alice.id(),b,slots,java.util.Collections.nCopies(9,item("stone",1)));
    }

    private static void sourcedProviders(StockBlockLoot loot)throws Exception{
        var owner=new Owner(loot);var one=owner.one();var two=owner.two();var inv=one.inventory();
        inv.setSlot(0,0,item("dirt",2));two.inventory().setSlot(0,0,item("stone",7));owner.seed();
        int a=one.initialContent().state(),b=two.initialContent().state();
        // Source cuts for every player precede writes; provider restarts for each target.
        reply(owner.run("item fill entity @a hotbar.* from entity @a hotbar.0"),"commands.item.entity.replace.success.multiple",2);
        assert owner.reads.equals(List.of(new Read(owner.steve.id(),0),new Read(owner.alice.id(),0)));
        assert owner.writes==18&&owner.batches==2;
        for(var stock:owner.inventories.values())for(int n=0;n<9;n++)
            assert stock.inventory().slot(n,0).equals(n%2==0?item("dirt",2):item("stone",7));
        // Including a null source is still one provider entry, not skipped.
        owner.reset();two.inventory().setSlot(0,0,null);owner.seed();
        reply(owner.run("item fill entity Steve hotbar.* from entity @a hotbar.0"),REPLACED,9);
        for(int n=0;n<9;n++)assert Objects.equals(inv.slot(n,0),n%2==0?item("dirt",2):null);
        assert owner.writes==9&&owner.batches==1&&owner.reads.size()==2;
        owner.reset();
        inv.setSlot(18,0,item("stick",4));owner.seed();a=one.initialContent().state();
        reply(owner.run("item replace entity Steve inventory.* from entity Steve hotbar.*"),REPLACED,9);
        assert inv.slot(18,0).equals(item("stick",4)):"replace must stop when source exhausted";
        for(int n=0;n<9;n++)assert Objects.equals(inv.slot(9+n,0),n%2==0?item("dirt",2):null);
        assert owner.reads.size()==9&&owner.writes==9;
        owner.reset();
        reply(owner.run("item override entity Steve inventory.* from entity Steve hotbar.0"),REPLACED,27);
        assert inv.slot(9,0).equals(item("dirt",2));
        for(int n=10;n<36;n++)assert inv.slot(n,0)==null:"override fallback";
        owner.reset();
        // Native modifier runs for all source slots, even when only first is used.
        reply(owner.run("item replace entity Steve inventory.0 from entity Steve hotbar.* {type:set_count,count:{type:uniform,min:1,max:3}}"),REPLACED,1);
        assert owner.reads.size()==9&&owner.rng.bounds.equals(java.util.Collections.nCopies(9,3));
        assert inv.slot(9,0).equals(item("dirt",3))&&owner.single==1&&owner.writes==1;
        owner.reset();
        a=one.initialContent().state();
        reply(owner.run("item modify entity Steve hotbar.* {type:set_count,count:{type:uniform,min:1,max:3}}"),
                "commands.item.entity.modify.success.single",9);
        assert owner.rng.bounds.equals(java.util.Collections.nCopies(9,3))&&owner.batches==1&&owner.writes==9;
        frames(owner,owner.steve.id(),a,List.of(36,38,40,42,44),java.util.Collections.nCopies(5,item("dirt",3)));
    }
    private static void selectedBundles(StockBlockLoot loot)throws Exception{
        var owner=new Owner(loot);var two=owner.two();var one=owner.one();
        var bundle=new Stack(StockItemData.id("minecraft:bundle"),1,List.of(
                new Change(Component.BUNDLE_CONTENTS,new BundleValue(List.of(item("stone",1),item("dirt",1))))));
        two.inventory().setSlot(0,0,bundle);owner.seed();
        two.receiveInventory(PlayContainerPackets.BUNDLE_SELECT_ID,
                PlayContainerPackets.writeBundleSelection(new PlayContainerPackets.BundleSelection(36,1)),
                ignored->{throw new AssertionError("selection must be silent");});
        reply(owner.run("item fill entity Steve hotbar.* from entity Alice weapon.mainhand"),REPLACED,9);
        for(int n=36;n<45;n++)assert one.inventory().menuSlot(n).equals(bundle)&&one.inventory().bundlePick(n)==1;
        assert two.inventory().bundlePick(36)==1&&owner.writes==9&&owner.batches==1;
        owner.reset();reply(owner.run("item modify entity Steve hotbar.* {type:set_count,count:1}"),
                "commands.item.entity.modify.success.single",9);
        for(int n=36;n<45;n++)assert one.inventory().bundlePick(n)==-1;
        assert owner.sent.isEmpty()&&owner.writes==9&&two.inventory().bundlePick(36)==1;
        owner.reset();
        assert owner.run("item fill entity Steve hotbar.* with stone",1,true).isEmpty();
        reply(owner.run("item fill entity Steve weapon.* with stone"),KNOWN,2);
        assert owner.writes==2&&owner.rng.bounds.isEmpty();
        assert one.inventory().slot(98,0).equals(item("stone",1));
        assert one.inventory().slot(99,0).equals(item("stone",1));
    }
    private static void equipmentAndGrid(StockBlockLoot loot)throws Exception{
        var owner=new Owner(loot);var one=owner.one();var inv=one.inventory();owner.seed();
        reply(owner.run("item replace entity Steve armor.head with stone"),KNOWN,1);
        assert inv.slot(103,0).equals(item("stone",1));
        reply(owner.run("item replace entity Steve armor.feet with stone"),"commands.item.target.failed.known_item",null);
        assert inv.slot(100,0)==null;
        reply(owner.run("item replace entity Steve armor.feet with iron_boots"),"commands.item.target.failed.known_item",null);
        assert inv.slot(100,0)==null;
        one.withMode(()->AuthoritativeMovement.Mode.SPECTATOR);
        reply(owner.run("item replace entity Steve armor.feet with iron_boots"),KNOWN,1);
        assert inv.slot(100,0).equals(item("iron_boots",1));
        reply(owner.run("item replace entity Steve weapon.offhand from entity Steve armor.feet"),REPLACED,1);
        assert inv.slot(99,0).equals(item("iron_boots",1));
        reply(owner.run("item modify entity Steve weapon.* {type:set_count,count:1}"),"commands.item.entity.modify.success.single",2);
        reply(owner.run("item override entity Steve weapon.* with air"),KNOWN,2);
        assert inv.slot(98,0)==null&&inv.slot(99,0)==null;
        reply(owner.run("item fill entity Steve player.crafting.* with stone"),KNOWN,4);
        for(int i=1;i<=4;i++)assert inv.menuSlot(i).equals(item("stone",1));
        reply(owner.run("item replace entity Steve hotbar.* from entity Steve player.crafting.*"),REPLACED,4);
        for(int i=0;i<4;i++)assert inv.slot(i,0).equals(item("stone",1));
        reply(owner.run("item override entity Steve player.crafting.* with air"),KNOWN,4);
        for(int i=1;i<=4;i++)assert inv.menuSlot(i)==null;
        reply(owner.run("item fill entity Steve armor.* with stone"),"commands.generic.failed",null);
        assert inv.slot(103,0).equals(item("stone",1));
    }
    private static CommandTreePacket.Node child(CommandTreePacket.Tree tree,CommandTreePacket.Node parent,String name){
        return parent.children().stream().map(tree.nodes()::get)
                .filter(n->n.kind().equals(new CommandTreePacket.Literal(name))).findFirst().orElseThrow();
    }
    private static void tree()throws Exception{
        var tree=CommandTreePacket.read(CommandTreePacket.write(StockCommandTree.player(2)));
        var root=tree.nodes().get(tree.root());
        assert root.children().stream().map(tree.nodes()::get).filter(n->n.kind().equals(new CommandTreePacket.Literal("item"))).count()==1;
        var item=child(tree,root,"item");
        for(String operation:List.of("fill","override")){
            var entity=child(tree,child(tree,item,operation),"entity");
            var player=tree.nodes().get(entity.children().getFirst());
            var slots=tree.nodes().get(player.children().getFirst());
            assert slots.kind() instanceof CommandTreePacket.Argument arg&&arg.parser()==50&&arg.properties()[0]==5;
            var source=child(tree,child(tree,slots,"from"),"entity");
            var src=tree.nodes().get(source.children().getFirst());
            var srcslots=tree.nodes().get(src.children().getFirst());
            assert srcslots.executable()&&srcslots.kind() instanceof CommandTreePacket.Argument arg&&arg.parser()==50;
            assert child(tree,slots,"with").children().size()==1;
        }
    }
    public static void main(String[] args)throws Exception{
        var loot=StockBlockLoot.load(Path.of(System.getenv("CALCITE_TEST_SERVER_JAR")),
                PinnedVanillaRegistrySnapshot.load(Path.of(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT"))));
        withProviders(loot);sourcedProviders(loot);selectedBundles(loot);equipmentAndGrid(loot);tree();
        System.out.println("native plain player ranges: provider once/cycle/fallback/empty and restart per player; full source cuts and RNG, selected bundles, actual one-pass inventory frames and fill/override tree");
    }
}
