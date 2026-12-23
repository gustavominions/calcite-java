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
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.random.RandomGenerator;

/** Native items_from: source cuts, empty stack copy, CAL-819 selection, and CAL-1308 held epochs. */
public final class StockItemCopyCommandTest {
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final class Draws extends Random {
        final ArrayList<Integer> draws=new ArrayList<>();
        @Override public int nextInt(int bound){draws.add(bound);return bound-1;}
    }
    private static PreparedCohortService.Player player(int n,String name){
        var pos=new Vec3(0,64,0);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(pos,zero,true,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,pos,pos,zero,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(0,n),name,n,"minecraft:overworld",motion);
    }
    private record Sent(UUID player,byte[] body){}
    private static final class Owner implements PreparedCohortService.TicketedWorld,PreparedCohortService.CommandAccess{
        final PreparedCohortService.Player steve=player(1,"Steve"),alice=player(2,"Alice");
        final Map<UUID,StockPlayInventoryOwner> by=new LinkedHashMap<>();
        final ArrayList<Sent> sent=new ArrayList<>();
        final Draws rng=new Draws();final StockBlockLoot loot;
        int reads,writes;
        Owner(StockBlockLoot loot)throws IOException{
            this.loot=loot;
            for(var p:List.of(steve,alice)){
                var inv=new StockPlayInventoryOwner(null,p==steve?0:3,()->true);
                inv.ingress().attach();by.put(p.id(),inv);
            }
        }
        public Optional<StockBlockLoot> blockLoot(){return Optional.of(loot);}
        public Optional<RandomGenerator> commandLootRandom(String dimension){assert dimension.equals("minecraft:overworld");return Optional.of(rng);}
        public TicketedStockLevel level(){throw new AssertionError("no chunk access");}
        public void tick(){}
        public void close(){}
        public boolean give(List<UUID> who,Stack item,int count){throw new AssertionError("not give");}
        public Optional<PlayerInventory.PickedStack<Stack>> readCommandCopy(UUID who,int slot){
            reads++;return by.get(who).readCommandCopy(slot);
        }
        public boolean replaceCommandCopy(UUID who,int slot,PlayerInventory.PickedStack<Stack> copy)throws IOException{
            boolean accepted=by.get(who).replaceCommandCopy(slot,copy,b->sent.add(new Sent(who,b)));
            if(accepted)writes++;
            return accepted;
        }
        public boolean modifyItem(UUID who,int slot,UnaryOperator<Stack> modify)throws IOException{
            boolean accepted=by.get(who).modifyCommandSlot(slot,modify,b->sent.add(new Sent(who,b)));
            if(accepted)writes++;
            return accepted;
        }
        Optional<List<byte[]>> command(String cmd,int permission,boolean feedback)throws Exception{
            return StockLootRecipeCommands.execute(cmd,permission,feedback,steve,List.of(steve,alice),this,this);
        }
        List<byte[]> command(String cmd)throws Exception{return command(cmd,2,true).orElseThrow();}
        StockPlayInventoryOwner steve(){return by.get(steve.id());}
        StockPlayInventoryOwner alice(){return by.get(alice.id());}
        void seed()throws IOException{for(var inv:by.values())inv.broadcastCommandInventory(ignored->{});reset();}
        void reset(){sent.clear();reads=0;writes=0;rng.draws.clear();}
    }
    private static Stack stack(String key,int count){return new Stack(StockItemData.id("minecraft:"+key),count,List.of());}
    private static Stack tool(){
        int mending=StockEnchantmentRegistry.builtin().index("minecraft:mending"),fortune=StockEnchantmentRegistry.builtin().index("minecraft:fortune");
        return new Stack(StockItemData.id("minecraft:diamond_pickaxe"),1,List.of(new Change(Component.DAMAGE,new NumberValue(7)),
                new Change(Component.ENCHANTMENTS,new StockItemEnchantments.Levels(Map.of(mending,1,fortune,1)))));
    }
    private static Stack bundle(){return new Stack(StockItemData.id("minecraft:bundle"),1,List.of(
            new Change(Component.BUNDLE_CONTENTS,new BundleValue(List.of(stack("stone",1),stack("dirt",1))))));}
    private static CompoundTag reply(List<byte[]> packets,String key)throws Exception{
        assert packets.size()==1;
        var n=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        if(n.children().containsKey("color")&&n.children().get("extra") instanceof ListTag extra)
            n=(CompoundTag)extra.elements().getFirst();
        assert n.children().get("translate").equals(new StringTag(key)) : n;
        return n;
    }
    private static void success(List<byte[]> packets)throws Exception{
        var n=reply(packets,"commands.item.entity.replace.success.single");
        assert ((ListTag)n.children().get("with")).elements().size()==2 : n;
    }
    private static PlayContainerPackets.SlotUpdate<Stack> packet(Owner owner,int expectedSlot)throws Exception{
        assert owner.sent.size()==1 : owner.sent;
        var p=PlayContainerPackets.readSlot(owner.sent.getFirst().body(),ITEMS.stockMapCodec());
        assert p.container()==0&&p.slot()==expectedSlot : p;
        return p;
    }
    private static void handCopy(StockBlockLoot loot)throws Exception{
        var owner=new Owner(loot);var inv=owner.steve().inventory();Stack pick=tool();
        inv.setSlot(0,0,pick);owner.seed();long epoch=inv.handEpoch();
        // CAL-1308 native test.plugin_block_break restore sequence.
        success(owner.command("item replace entity Steve hotbar.1 from entity Steve weapon.mainhand"));
        assert inv.slot(1,0).equals(pick)&&owner.steve().held().equals(pick)&&inv.handEpoch()==epoch;
        assert packet(owner,37).stack().equals(pick)&&owner.reads==1&&owner.writes==1;
        owner.reset();
        reply(owner.command("item replace entity Steve weapon.mainhand with minecraft:stick"),"commands.item.entity.replace.success.single.known_item");
        assert owner.steve().held().equals(stack("stick",1))&&inv.handEpoch()==epoch+1;
        owner.reset();
        success(owner.command("item replace entity Steve weapon.mainhand from entity Steve hotbar.1"));
        assert owner.steve().held().equals(pick)&&inv.handEpoch()==epoch+2&&packet(owner,36).stack().equals(pick);
        // Byte-identical replacement remains a replacement of the watched hand.
        owner.reset();epoch=inv.handEpoch();
        success(owner.command("item replace entity Steve weapon.mainhand from entity Steve hotbar.1"));
        assert inv.handEpoch()==epoch+1&&owner.sent.isEmpty();
        owner.reset();

        // The other player's selected mainhand is hotbar 3, not always hotbar 0.
        success(owner.command("item replace entity Alice weapon.mainhand from entity Steve weapon.mainhand"));
        assert owner.alice().held().equals(pick)&&packet(owner,39).stack().equals(pick);
        assert owner.sent.getFirst().player().equals(owner.alice.id());
        owner.reset();
        reply(owner.command("item modify entity Alice weapon.mainhand {type:set_damage,damage:0.5}"),"commands.item.entity.modify.success.single");
        var alice=owner.alice().held();
        int max=((NumberValue)ITEMS.effective(alice,Component.MAX_DAMAGE)).value();
        assert ITEMS.effective(alice,Component.DAMAGE).equals(new NumberValue((int)Math.floor(max*.5f)));
        assert owner.steve().held().equals(pick)&&packet(owner,39).stack().equals(alice);
    }
    private static void bundleCopy(StockBlockLoot loot)throws Exception{
        var owner=new Owner(loot);var inv=owner.alice().inventory();var bundle=bundle();
        inv.setMenuSlot(1,bundle);inv.pickBundleItem(1,1);owner.seed();
        // Native CAL-819: source grid's ephemeral selection is copied, not only the saved item.
        success(owner.command("item replace entity Alice hotbar.1 from entity Alice player.crafting.0"));
        assert inv.menuSlot(1).equals(bundle)&&inv.bundlePick(1)==1;
        assert inv.menuSlot(37).equals(bundle)&&inv.bundlePick(37)==1;
        assert packet(owner,37).stack().equals(bundle);
        owner.reset();
        success(owner.command("item replace entity Steve hotbar.4 from entity Alice hotbar.1"));
        assert owner.steve().inventory().menuSlot(40).equals(bundle)&&owner.steve().inventory().bundlePick(40)==1;
        assert inv.bundlePick(37)==1&&packet(owner,40).stack().equals(bundle);
        owner.reset();
        // A direct loot modifier rebuilds its Stack from components, not the ephemeral mark.
        success(owner.command("item replace entity Steve hotbar.4 from entity Alice hotbar.1 {type:set_count,count:1}"));
        assert owner.steve().inventory().bundlePick(40)==-1&&owner.steve().inventory().menuSlot(40).equals(bundle);
        assert inv.bundlePick(37)==1;
    }
    private static void orderedAndEmpty(StockBlockLoot loot)throws Exception{
        var owner=new Owner(loot);
        owner.alice().inventory().setSlot(1,3,stack("stick",7));owner.steve().inventory().setSlot(4,0,stack("stone",2));owner.seed();
        // Native ItemProvider's first stack is empty, not an omitted candidate.
        success(owner.command("item replace entity Steve hotbar.4 from entity @a hotbar.1"));
        assert owner.steve().inventory().menuSlot(40)==null&&packet(owner,40).stack()==null;
        assert owner.reads==2&&owner.writes==1&&owner.alice().inventory().slot(1,3).equals(stack("stick",7));
        owner.reset();
        success(owner.command("item replace entity Steve hotbar.4 from entity @a hotbar.1 {type:set_count,count:{type:uniform,min:1,max:3}}"));
        assert owner.rng.draws.equals(List.of(3,3)) : owner.rng.draws;
        assert owner.reads==2&&owner.writes==1&&owner.sent.isEmpty()&&owner.steve().inventory().slot(4,0)==null;
        owner.reset();
        owner.steve().inventory().setSlot(1,0,stack("beef",3));owner.seed();
        var response=reply(owner.command("item replace entity @a hotbar.4 from entity @a hotbar.1 {type:furnace_smelt}"),
                "commands.item.entity.replace.success.multiple");
        assert owner.reads==2&&owner.writes==2;
        for(var inv:owner.by.values())assert inv.inventory().slot(4,0).equals(stack("cooked_beef",3));
        assert owner.steve().inventory().slot(1,0).equals(stack("beef",3));
        assert owner.alice().inventory().slot(1,3).equals(stack("stick",7));
        owner.reset();

        // The actual active cursor can be copied without consuming it.
        var one=owner.steve();
        var h=new PlayContainerPackets.Header(0,one.initialContent().state(),(short)37,(byte)0,PlayContainerPackets.Input.PICKUP.ordinal());
        var preds=new PlayContainerPackets.Predictions(Map.of((short)37,StockItemData.hashVisiblePlay(null)),StockItemData.hashVisiblePlay(stack("beef",3)));
        one.receiveInventory(PlayContainerPackets.CLICK_ID,PlayContainerPackets.writeClick(h,preds,
                new PlayContainerPackets.Bounds(ITEMS.itemCount(),ITEMS.componentCount())),ignored->{});
        assert one.initialContent().cursor().equals(stack("beef",3))&&one.inventory().slot(1,0)==null;
        success(owner.command("item replace entity Alice hotbar.2 from entity Steve player.cursor"));
        assert owner.alice().inventory().slot(2,3).equals(stack("beef",3))&&one.initialContent().cursor().equals(stack("beef",3));
        assert packet(owner,38).stack().equals(stack("beef",3));
        owner.reset();
        reply(owner.command("item replace entity Steve hotbar.4 from entity Alice container.50"),"commands.item.source.no_such_slot");
        reply(owner.command("item replace entity Steve hotbar.4 from entity Nobody hotbar.1"),"argument.entity.notfound.entity");
        int reads=owner.reads;
        reply(owner.command("item replace entity Steve hotbar.4 from entity Alice hotbar.1 {type:copy_name,source:block_entity}"),
                "commands.generic.failed");
        assert owner.reads==reads&&owner.writes==0&&owner.sent.isEmpty()&&owner.rng.draws.isEmpty();
        assert owner.steve().inventory().slot(4,0).equals(stack("cooked_beef",3));
        assert owner.command("item replace entity Steve hotbar.4 from entity Alice hotbar.1",1,true).isEmpty();
    }
    private static CommandTreePacket.Node child(CommandTreePacket.Tree tree,CommandTreePacket.Node n,String name){
        return n.children().stream().map(tree.nodes()::get).filter(c->c.kind().equals(new CommandTreePacket.Literal(name))).findFirst().orElseThrow();
    }
    private static void tree()throws Exception{
        var tree=CommandTreePacket.read(CommandTreePacket.write(StockCommandTree.player(2)));
        var target=child(tree,child(tree,child(tree,tree.nodes().get(tree.root()),"item"),"replace"),"entity");
        var who=tree.nodes().get(target.children().getFirst());var slot=tree.nodes().get(who.children().getFirst());
        var from=child(tree,child(tree,slot,"from"),"entity");
        var source=tree.nodes().get(from.children().getFirst());var srcSlot=tree.nodes().get(source.children().getFirst());
        var modifier=tree.nodes().get(srcSlot.children().getFirst());
        assert srcSlot.kind() instanceof CommandTreePacket.Argument s&&s.parser()==50&&srcSlot.executable();
        assert modifier.kind() instanceof CommandTreePacket.Argument m&&m.parser()==30&&modifier.executable();
    }
    public static void main(String[] args)throws Exception{
        var loot=StockBlockLoot.load(Path.of(System.getenv("CALCITE_TEST_SERVER_JAR")),
                PinnedVanillaRegistrySnapshot.load(Path.of(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT"))));
        handCopy(loot);bundleCopy(loot);orderedAndEmpty(loot);tree();
        System.out.println("native item source copy: CAL-1308 restoration epoch, CAL-819 bundle pick, exact slot packets, empty/ordered provider and cursor reads");
    }
}
