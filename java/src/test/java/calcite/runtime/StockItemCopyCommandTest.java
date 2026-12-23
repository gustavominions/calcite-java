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
    private static Stack cursorPacket(Owner owner,UUID recipient)throws Exception{
        assert owner.sent.size()==1&&owner.sent.getFirst().player().equals(recipient):owner.sent;
        return PlayContainerPackets.readCursor(owner.sent.getFirst().body(),ITEMS.stockMapCodec());
    }
    private static void cursorTargets(StockBlockLoot loot)throws Exception{
        var owner=new Owner(loot);var one=owner.steve();var other=owner.alice();
        one.inventory().setSlot(0,0,tool());one.inventory().setSlot(1,0,stack("stone",8));owner.seed();
        var before=one.inventory().snapshot(0);long epoch=one.inventory().handEpoch();
        reply(owner.command("item replace entity Steve player.cursor with minecraft:stick 3"),"commands.item.entity.replace.success.single.known_item");
        assert one.initialContent().cursor().equals(stack("stick",3))&&cursorPacket(owner,owner.steve.id()).equals(stack("stick",3));
        assert one.inventory().snapshot(0).equals(before)&&one.inventory().handEpoch()==epoch&&owner.writes==1;
        owner.reset();
        reply(owner.command("item modify entity Steve player.cursor {type:set_count,count:5}"),"commands.item.entity.modify.success.single");
        assert cursorPacket(owner,owner.steve.id()).equals(stack("stick",5))&&one.initialContent().cursor().equals(stack("stick",5));
        owner.reset();
        success(owner.command("item replace entity Alice player.cursor from entity Steve player.cursor"));
        assert one.initialContent().cursor().equals(stack("stick",5))&&other.initialContent().cursor().equals(stack("stick",5));
        assert cursorPacket(owner,owner.alice.id()).equals(stack("stick",5))&&owner.reads==1&&owner.writes==1;
        owner.reset();
        success(owner.command("item replace entity Steve player.cursor from entity Steve player.cursor"));
        assert owner.sent.isEmpty()&&one.initialContent().cursor().equals(stack("stick",5));
        owner.reset();
        reply(owner.command("item replace entity Alice player.cursor with air"),"commands.item.entity.replace.success.single.known_item");
        assert other.initialContent().cursor()==null&&cursorPacket(owner,owner.alice.id())==null;
        owner.reset();
        success(owner.command("item replace entity Steve horse.chest from entity Alice player.cursor"));
        assert one.initialContent().cursor()==null&&cursorPacket(owner,owner.steve.id())==null;
        owner.reset();

        // Native plugin_vanilla_items.failed_bundle_craft puts this invalid *template*
        // on the cursor and later replaces it with a plain bundle. This test covers
        // the two command writes, not the separate failed-crafting callback behavior.
        String invalidBundle="item replace entity Steve player.cursor with minecraft:bundle[minecraft:bundle_contents=[{id:\"minecraft:stone\",count:1,components:{\"minecraft:max_damage\":4}}]]";
        reply(owner.command(invalidBundle.replace("max_damage\":4","max_damage\":0")),"arguments.item.component.malformed");
        assert owner.writes==0&&owner.sent.isEmpty()&&one.initialContent().cursor()==null;
        reply(owner.command(invalidBundle),"commands.item.entity.replace.success.single.known_item");
        var sent=cursorPacket(owner,owner.steve.id());
        assert sent.equals(one.initialContent().cursor())&&ITEMS.effective(sent,Component.BUNDLE_CONTENTS) instanceof BundleValue b
                &&b.contents().size()==1&&ITEMS.effective(b.contents().getFirst(),Component.MAX_DAMAGE).equals(new NumberValue(4));
        owner.reset();
        reply(owner.command("item replace entity Steve player.cursor with minecraft:bundle"),"commands.item.entity.replace.success.single.known_item");
        assert cursorPacket(owner,owner.steve.id()).equals(stack("bundle",1));
        owner.reset();
        reply(owner.command("item replace entity Steve player.cursor with air"),"commands.item.entity.replace.success.single.known_item");
        owner.reset();

        var live=new boolean[]{true};
        assert one.openTable(()->live[0],ignored->{});
        success(owner.command("item replace entity Steve player.cursor from entity Steve hotbar.1"));
        assert one.initialContent().cursor().equals(stack("stone",8))&&cursorPacket(owner,owner.steve.id()).equals(stack("stone",8));
        owner.reset();
        reply(owner.command("item modify entity Steve player.cursor {type:set_count,count:2}"),"commands.item.entity.modify.success.single");
        assert cursorPacket(owner,owner.steve.id()).equals(stack("stone",2));
        owner.reset();
        // Marked source would need the cursor's native selected-item sidecar, not admitted here.
        other.inventory().setSlot(1,3,bundle());other.inventory().pickBundleItem(37,1);
        other.broadcastCommandInventory(ignored->{});owner.reset();
        reply(owner.command("item replace entity Steve player.cursor from entity Alice hotbar.1"),"commands.item.target.failed");
        assert owner.writes==0&&owner.sent.isEmpty()&&one.initialContent().cursor().equals(stack("stone",2));
        owner.reset();
        success(owner.command("item replace entity Steve player.cursor from entity Alice hotbar.1 {type:set_count,count:1}"));
        assert cursorPacket(owner,owner.steve.id()).equals(bundle())&&other.inventory().bundlePick(37)==1;
        owner.reset();
        reply(owner.command("item replace entity Steve player.cursor with air"),"commands.item.entity.replace.success.single.known_item");
        assert cursorPacket(owner,owner.steve.id())==null;
        owner.reset();
        live[0]=false;
        reply(owner.command("item modify entity Steve player.cursor {type:set_count,count:{type:uniform,min:1,max:3}}"),"commands.item.target.failed");
        assert owner.rng.draws.isEmpty()&&owner.writes==0&&owner.sent.isEmpty();
        assert owner.command("item replace entity Steve player.cursor with stone",1,true).isEmpty();
        assert one.inventory().snapshot(0).equals(before)&&one.inventory().handEpoch()==epoch;
        owner.reset();
    }
    private static Stack physicalOffhand(Owner owner,UUID recipient)throws Exception{
        assert owner.sent.size()==1&&owner.sent.getFirst().player().equals(recipient):owner.sent;
        var reader=new PacketReader(owner.sent.getFirst().body());
        assert reader.varInt()==PlayStockInventoryReturns.UPDATE&&reader.varInt()==40;
        var found=ITEMS.stockMapCodec().read(reader);reader.finish();return found;
    }
    private static void offhandTargets(StockBlockLoot loot)throws Exception{
        var owner=new Owner(loot);var one=owner.steve();var other=owner.alice();
        one.inventory().setSlot(0,0,tool());other.inventory().setSlot(3,3,stack("stick",1));
        var watched=one.held();owner.seed();long epoch=one.inventory().handEpoch();
        // Exact native CAL-1457 / plugin_entity_damage command setup.
        reply(owner.command("item replace entity Steve weapon.offhand with minecraft:totem_of_undying"),
                "commands.item.entity.replace.success.single.known_item");
        assert packet(owner,45).stack().equals(stack("totem_of_undying",1));
        assert one.inventory().menuSlot(45).equals(stack("totem_of_undying",1))&&other.inventory().menuSlot(45)==null;
        assert one.held().equals(watched)&&one.inventory().handEpoch()==epoch;
        owner.reset();
        // Exact native plugin_block_break offhand axe command and damage retained.
        reply(owner.command("item replace entity Steve weapon.offhand with minecraft:diamond_axe[minecraft:damage=3]"),
                "commands.item.entity.replace.success.single.known_item");
        var axe=one.inventory().menuSlot(45);
        assert axe.item()==StockItemData.id("minecraft:diamond_axe")&&ITEMS.effective(axe,Component.DAMAGE).equals(new NumberValue(3));
        assert packet(owner,45).stack().equals(axe)&&one.inventory().handEpoch()==epoch;
        owner.reset();
        reply(owner.command("item modify entity Steve weapon.offhand {type:set_damage,damage:0.5}"),
                "commands.item.entity.modify.success.single");
        var damaged=one.inventory().menuSlot(45);
        assert ITEMS.effective(damaged,Component.DAMAGE).equals(new NumberValue(780))&&packet(owner,45).stack().equals(damaged);
        owner.reset();
        success(owner.command("item replace entity Alice weapon.offhand from entity Steve weapon.offhand"));
        assert other.inventory().menuSlot(45).equals(damaged)&&one.inventory().menuSlot(45).equals(damaged);
        assert packet(owner,45).stack().equals(damaged)&&owner.sent.getFirst().player().equals(owner.alice.id());
        owner.reset();
        reply(owner.command("item replace entity Steve weapon.offhand with minecraft:air"),"commands.item.entity.replace.success.single.known_item");
        assert packet(owner,45).stack()==null&&one.inventory().menuSlot(45)==null&&one.inventory().handEpoch()==epoch;
        owner.reset();
        // CAL-819: selected bundle passes to offhand, then to another owner, with no wire mark.
        var bundle=bundle();one.inventory().setSlot(1,0,bundle);one.broadcastCommandInventory(ignored->{});
        one.receiveInventory(PlayContainerPackets.BUNDLE_SELECT_ID,
                PlayContainerPackets.writeBundleSelection(new PlayContainerPackets.BundleSelection(37,1)),ignored->{throw new AssertionError("pick output");});
        success(owner.command("item replace entity Steve weapon.offhand from entity Steve hotbar.1"));
        assert one.inventory().bundlePick(45)==1&&one.inventory().bundlePick(37)==1&&packet(owner,45).stack().equals(bundle);
        owner.reset();
        success(owner.command("item replace entity Alice hotbar.2 from entity Steve weapon.offhand"));
        assert other.inventory().bundlePick(38)==1&&packet(owner,38).stack().equals(bundle);
        owner.reset();
        reply(owner.command("item modify entity Steve weapon.offhand {type:set_count,count:1}"),"commands.item.entity.modify.success.single");
        assert one.inventory().bundlePick(45)==-1&&owner.sent.isEmpty()&&one.inventory().menuSlot(45).equals(bundle);
        owner.reset();
        // Silent subset: a new shield's native seeded equip sound is not yet bound.
        var mode=new AuthoritativeMovement.Mode[]{AuthoritativeMovement.Mode.SURVIVAL};
        one.withMode(()->mode[0]);
        reply(owner.command("item replace entity Steve weapon.offhand with shield"),"commands.item.target.failed.known_item");
        assert one.inventory().menuSlot(45).equals(bundle)&&owner.sent.isEmpty()&&owner.writes==0;
        mode[0]=AuthoritativeMovement.Mode.SPECTATOR;
        reply(owner.command("item replace entity Steve weapon.offhand with shield"),"commands.item.entity.replace.success.single.known_item");
        assert packet(owner,45).stack().equals(stack("shield",1));
        mode[0]=AuthoritativeMovement.Mode.SURVIVAL;owner.reset();
        reply(owner.command("item replace entity Steve weapon.offhand with shield"),"commands.item.entity.replace.success.single.known_item");
        assert owner.sent.isEmpty()&&owner.writes==1:"same components do not emit equip sound";
        owner.reset();
        reply(owner.command("item replace entity Steve weapon.offhand with air"),"commands.item.entity.replace.success.single.known_item");
        assert packet(owner,45).stack()==null;owner.reset();
        var live=new boolean[]{true};
        assert one.openTable(()->live[0],ignored->{});
        reply(owner.command("item replace entity Steve weapon.offhand with minecraft:stick 4"),"commands.item.entity.replace.success.single.known_item");
        assert physicalOffhand(owner,owner.steve.id()).equals(stack("stick",4));
        owner.reset();
        reply(owner.command("item replace entity Steve weapon.offhand with minecraft:stick 4"),"commands.item.entity.replace.success.single.known_item");
        assert owner.sent.isEmpty():"unchanged hidden slot";
        owner.reset();
        reply(owner.command("item modify entity Steve weapon.offhand {type:set_count,count:2}"),"commands.item.entity.modify.success.single");
        assert physicalOffhand(owner,owner.steve.id()).equals(stack("stick",2));
        owner.reset();
        reply(owner.command("item replace entity Steve weapon.offhand with air"),"commands.item.entity.replace.success.single.known_item");
        assert physicalOffhand(owner,owner.steve.id())==null;
        owner.reset();
        live[0]=false;
        reply(owner.command("item modify entity Steve weapon.offhand {type:set_count,count:{type:uniform,min:1,max:2}}"),"commands.item.target.failed");
        assert owner.writes==0&&owner.rng.draws.isEmpty()&&owner.sent.isEmpty();
        assert one.held().equals(watched)&&one.inventory().handEpoch()==epoch;
        assert owner.command("item replace entity Steve weapon.offhand with stick",1,true).isEmpty();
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
        handCopy(loot);bundleCopy(loot);orderedAndEmpty(loot);cursorTargets(loot);offhandTargets(loot);tree();
        System.out.println("native item source copy: CAL-1308 restoration epoch, CAL-819 bundle pick, exact slot packets, empty/ordered provider and cursor reads");
    }
}
