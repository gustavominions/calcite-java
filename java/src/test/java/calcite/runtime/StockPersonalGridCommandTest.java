package calcite.runtime;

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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.random.RandomGenerator;

/** Native write_player_slot personal crafting SlotAccess, CAL-1201 and CAL-1466. */
public final class StockPersonalGridCommandTest {
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final class Draws extends Random {
        int calls;
        @Override public int nextInt(int n){calls++;return n-1;}
    }
    private static Stack item(String key,int count){return new Stack(StockItemData.id("minecraft:"+key),count,List.of());}
    private static PreparedCohortService.Player player(){
        var p=new Vec3(0,64,0);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(p,zero,true,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,p,p,zero,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(0,1),"Steve",1,"minecraft:overworld",motion);
    }
    private static final class Owner implements PreparedCohortService.TicketedWorld,PreparedCohortService.CommandAccess{
        final PreparedCohortService.Player player=player();
        final StockPlayInventoryOwner stock;
        final StockBlockLoot loot;
        final Draws rng=new Draws();
        final ArrayList<byte[]> sent=new ArrayList<>();
        final ArrayList<StockPlayInventoryOwner.CraftReceipt> receipts=new ArrayList<>();
        final PlayerStatistics stats=new PlayerStatistics(false);
        final boolean[] ready={true};
        int writes,reads;
        Owner(StockBlockLoot loot,StockCraftingRecipes recipes)throws Exception{
            this.loot=loot;stock=new StockPlayInventoryOwner(null,0,()->ready[0],recipes);stock.ingress().attach();
            stock.bindCraftReceipts(receipts::add);stock.bindStatistics(stats);
        }
        public Optional<StockBlockLoot> blockLoot(){return Optional.of(loot);}
        public Optional<RandomGenerator> commandLootRandom(String dimension){return Optional.of(rng);}
        public TicketedStockLevel level(){throw new AssertionError("personal grid must not touch chunks");}
        public void tick(){}
        public void close(){}
        public boolean give(List<UUID> who,Stack item,int count){throw new AssertionError("not give");}
        public Optional<PlayerInventory.PickedStack<Stack>> readCommandCopy(UUID who,int slot){
            assert who.equals(player.id());reads++;return stock.readCommandCopy(slot);
        }
        public boolean replaceCommandCopy(UUID who,int slot,PlayerInventory.PickedStack<Stack> copy)throws IOException{
            assert who.equals(player.id());boolean ok=stock.replaceCommandCopy(slot,copy,sent::add);if(ok)writes++;return ok;
        }
        public boolean modifyItem(UUID who,int slot,UnaryOperator<Stack> modifier)throws IOException{
            assert who.equals(player.id());boolean ok=stock.modifyCommandSlot(slot,modifier,sent::add);if(ok)writes++;return ok;
        }
        Optional<List<byte[]>> run(String command,int permission,boolean feedback)throws IOException{
            return StockLootRecipeCommands.execute(command,permission,feedback,player,List.of(player),this,this);
        }
        List<byte[]> run(String command)throws IOException{return run(command,2,true).orElseThrow();}
        void reset(){sent.clear();writes=reads=rng.calls=0;}
        void click(int slot,int button,PlayContainerPackets.Input input)throws Exception{
            var h=new PlayContainerPackets.Header(0,stock.initialContent().state(),(short)slot,(byte)button,input.ordinal());
            var payload=PlayContainerPackets.writeClick(h,new PlayContainerPackets.Predictions(Map.of(),PlayContainerPackets.HashedStack.EMPTY),
                    new PlayContainerPackets.Bounds(ITEMS.itemCount(),ITEMS.componentCount()));
            stock.receiveInventory(PlayContainerPackets.CLICK_ID,payload,sent::add);
        }
    }
    private static void reply(List<byte[]> packets,String key)throws Exception{
        assert packets.size()==1:packets.size();
        var n=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        if(n.children().containsKey("color")&&n.children().get("extra") instanceof ListTag extra)
            n=(CompoundTag)extra.elements().getFirst();
        assert n.children().get("translate").equals(new StringTag(key)):n;
    }
    private static void gridPackets(Owner owner,int previous,Stack result,int input,Stack changed)throws Exception{
        int n=input<0?2:3;
        assert owner.sent.size()==n:owner.sent.size();
        for(int i=0;i<n;i++){
            var packet=PlayContainerPackets.readSlot(owner.sent.get(i),ITEMS.stockMapCodec());
            assert packet.container()==0&&packet.state()==((previous+i+1)&32767):packet;
            assert packet.slot()==(i<2?0:input)&&java.util.Objects.equals(packet.stack(),i<2?result:changed):packet;
        }
        assert owner.stock.initialContent().state()==((previous+n)&32767);
    }
    private static final String KNOWN="commands.item.entity.replace.success.single.known_item";
    private static final String MODIFIED="commands.item.entity.modify.success.single";
    private static void replace(Owner owner,String slot,String stack,Stack result,int input,Stack changed)throws Exception{
        owner.reset();int state=owner.stock.initialContent().state();
        reply(owner.run("item replace entity Steve player.crafting."+slot+" with "+stack),KNOWN);
        gridPackets(owner,state,result,input,changed);assert owner.writes==1;
    }
    private static void recipes(Owner owner)throws Exception{
        var stock=owner.stock;var inv=stock.inventory();var held=item("stick",1);inv.setSlot(0,0,held);
        stock.broadcastCommandInventory(ignored->{});long epoch=inv.handEpoch();
        // Actual native plugin_vanilla_items grid-edits-outside-click fixture.
        replace(owner,"0","minecraft:oak_log",item("oak_planks",4),1,item("oak_log",1));
        replace(owner,"0","minecraft:birch_log 3",item("birch_planks",4),1,item("birch_log",3));
        // Same preview and same input: both native result emissions still occur.
        replace(owner,"0","minecraft:birch_log 3",item("birch_planks",4),-1,null);
        replace(owner,"1","minecraft:quartz",null,2,item("quartz",1));
        replace(owner,"1","minecraft:air",item("birch_planks",4),2,null);
        assert owner.receipts.isEmpty()&&owner.stats.value("minecraft:crafted","minecraft:birch_planks")==0;
        assert inv.menuSlot(0).equals(item("birch_planks",4))&&inv.menuSlot(1).equals(item("birch_log",3));
        assert inv.handEpoch()==epoch&&stock.held().equals(held);
        owner.reset();owner.click(0,2,PlayContainerPackets.Input.SWAP);
        assert inv.menuSlot(38).equals(item("birch_planks",4))&&inv.menuSlot(1).equals(item("birch_log",2));
        assert owner.receipts.size()==1&&owner.receipts.getFirst().recipe().equals("minecraft:birch_planks")
                &&owner.receipts.getFirst().grid().getFirst().equals(item("birch_log",3)):owner.receipts;
        assert owner.stats.value("minecraft:crafted","minecraft:birch_planks")==4;
        assert inv.handEpoch()==epoch&&stock.held().equals(held);
        owner.reset();
        int state=stock.initialContent().state();
        reply(owner.run("item modify entity Steve player.crafting.0 {type:set_count,count:1}"),MODIFIED);
        gridPackets(owner,state,item("birch_planks",4),1,item("birch_log",1));
        replace(owner,"0","air",null,1,null);
        owner.reset();stock.broadcastCommandInventory(owner.sent::add);
        assert owner.sent.isEmpty():"duplicate result after command";
        assert owner.receipts.size()==1;
    }
    private static void bundle(Owner owner)throws Exception{
        var stock=owner.stock;var inv=stock.inventory();
        Stack bundle=new Stack(StockItemData.id("minecraft:bundle"),1,List.of(new Change(Component.BUNDLE_CONTENTS,
                new BundleValue(List.of(item("stone",1),item("dirt",1))))));
        // Exact CAL-1466 command, then actual selection and source copy.
        replace(owner,"0","minecraft:bundle[minecraft:bundle_contents=[{id:\"minecraft:stone\",count:1},{id:\"minecraft:dirt\",count:1}]] 1",null,1,bundle);
        owner.reset();
        stock.receiveInventory(PlayContainerPackets.BUNDLE_SELECT_ID,
                PlayContainerPackets.writeBundleSelection(new PlayContainerPackets.BundleSelection(1,1)),owner.sent::add);
        assert owner.sent.isEmpty()&&inv.bundlePick(1)==1;
        reply(owner.run("item replace entity Steve hotbar.1 from entity Steve player.crafting.0"),"commands.item.entity.replace.success.single");
        assert inv.bundlePick(37)==1&&inv.bundlePick(1)==1&&inv.menuSlot(37).equals(bundle);
        owner.reset();int state=stock.initialContent().state();
        reply(owner.run("item replace entity Steve player.crafting.3 from entity Steve hotbar.1"),"commands.item.entity.replace.success.single");
        gridPackets(owner,state,null,4,bundle);
        assert inv.bundlePick(4)==1&&inv.bundlePick(37)==1&&inv.bundlePick(1)==1;
        owner.reset();state=stock.initialContent().state();
        reply(owner.run("item modify entity Steve player.crafting.3 {type:set_count,count:1}"),MODIFIED);
        gridPackets(owner,state,null,-1,null);assert inv.bundlePick(4)==-1;
        replace(owner,"3","air",null,4,null);
        replace(owner,"0","air",null,1,null);
    }
    private static void guards(Owner owner)throws Exception{
        var stock=owner.stock;owner.reset();assert stock.openTable(()->true,ignored->{});
        reply(owner.run("item replace entity Steve player.crafting.0 with stone"),"commands.item.target.failed.known_item");
        reply(owner.run("item modify entity Steve player.crafting.0 {type:set_count,count:{type:uniform,min:1,max:5}}"),"commands.item.target.failed");
        assert owner.writes==0&&owner.rng.calls==0&&owner.sent.isEmpty()&&stock.inventory().menuSlot(1)==null;
        stock.receiveTable(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(1),ignored->{});
        owner.ready[0]=false;
        reply(owner.run("item replace entity Steve player.crafting.0 with oak_log"),"commands.item.target.failed.known_item");
        owner.ready[0]=true;
        assert owner.writes==0&&owner.sent.isEmpty()&&stock.inventory().menuSlot(1)==null;
        assert owner.run("item replace entity Steve player.crafting.0 with oak_log",1,true).isEmpty();
    }
    public static void main(String[] args)throws Exception{
        var jar=Path.of(System.getenv("CALCITE_TEST_SERVER_JAR"));var registry=PinnedVanillaRegistrySnapshot.load(
                Path.of(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT")));
        var owner=new Owner(StockBlockLoot.load(jar,registry),StockCraftingRecipes.load(jar,registry));
        recipes(owner);bundle(owner);guards(owner);
        System.out.println("personal crafting commands: duplicate native result states before grid delta, latest recipe actual take/receipt/stat, CAL-1466 packet-selected bundle transfers and closed-menu guards");
    }
}
