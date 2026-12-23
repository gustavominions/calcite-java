package calcite.runtime;

import calcite.command.StockCommandTree;
import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.wire.CommandTreePacket;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayChatPresentation;
import calcite.wire.PlayContainerPackets;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import calcite.world.StockItemData;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.random.RandomGenerator;
import java.util.function.UnaryOperator;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/** CAL-2784, actual /item replace and /item modify on stock physical player slots. */
public final class StockItemModifyCommandTest {
    private static final String SHARP="{type:\"minecraft:enchant_randomly\",options:\"minecraft:sharpness\"}";
    private static final String HALF="{type:\"minecraft:set_damage\",damage:0.5}";
    private static final String SMELT="{type:\"minecraft:furnace_smelt\"}";
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();

    private static final class Draws extends Random {
        final ArrayList<Integer> bounds=new ArrayList<>();
        @Override public int nextInt(int bound){bounds.add(bound);return bound-1;}
        @Override public float nextFloat(){throw new AssertionError("unexpected float draw");}
    }
    private static final class Warnings extends Handler {
        final ArrayList<String> messages=new ArrayList<>();
        public void publish(LogRecord r){
            if(r.getMessage().startsWith("Couldn't")){
                assert r.getLevel()==Level.WARNING;
                messages.add(r.getMessage());
            }
        }
        public void close(){}
        public void flush(){}
    }
    private static PreparedCohortService.Player player(int n,String name){
        var pos=new Vec3(0,64,0);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(pos,zero,true,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,pos,pos,zero,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(0,n),name,n,"minecraft:overworld",motion);
    }
    private record Sent(UUID player,byte[] body){}
    private static final class Owner implements PreparedCohortService.TicketedWorld,PreparedCohortService.CommandAccess {
        final PreparedCohortService.Player tester=player(1,"Tester"),other=player(2,"Other");
        final StockBlockLoot loot;
        final Draws random=new Draws();
        final Map<UUID,StockPlayInventoryOwner> inventories=new LinkedHashMap<>();
        final ArrayList<Sent> sent=new ArrayList<>();
        int writes;
        Owner(StockBlockLoot loot)throws IOException{
            this.loot=loot;
            for(var p:List.of(tester,other)){
                var inv=new StockPlayInventoryOwner(null,0,()->true);
                inv.ingress().attach();inv.broadcastCommandInventory(ignored->{});
                inventories.put(p.id(),inv);
            }
        }
        public Optional<StockBlockLoot> blockLoot(){return Optional.of(loot);}
        public Optional<RandomGenerator> commandLootRandom(String dim){assert dim.equals("minecraft:overworld");return Optional.of(random);}
        public TicketedStockLevel level(){throw new AssertionError("no chunk query");}
        public void tick(){}
        public void close(){}
        public boolean give(List<UUID> who,Stack stack,int count){throw new AssertionError("not give");}
        public boolean modifyItem(UUID who,int slot,UnaryOperator<Stack> operation)throws IOException{
            boolean modified=inventories.get(who).modifyCommandSlot(slot,operation,b->sent.add(new Sent(who,b)));
            if(modified)writes++;
            return modified;
        }
        Optional<List<byte[]>> execute(String command,int level,boolean feedback)throws IOException{
            return StockLootRecipeCommands.execute(command,level,feedback,tester,List.of(tester,other),this,this);
        }
        List<byte[]> replace(String item)throws IOException {
            return execute("item replace entity Tester hotbar.0 with minecraft:"+item,2,true).orElseThrow();
        }
        List<byte[]> modify(String md)throws IOException {
            return execute("item modify entity Tester hotbar.0 "+md,2,true).orElseThrow();
        }
        Stack slot(int index){return inventories.get(tester.id()).inventory().slot(index,0);}
        void clear(){sent.clear();random.bounds.clear();writes=0;}
    }
    private static Stack stack(String key,int count){return new Stack(StockItemData.id("minecraft:"+key),count,List.of());}
    private static CompoundTag reply(List<byte[]> replies,String key)throws Exception{
        assert replies.size()==1;
        var n=(CompoundTag)PlayChatPresentation.decodeSystem(replies.getFirst()).content();
        if(n.children().containsKey("color")&&n.children().get("extra") instanceof ListTag extra)
            n=(CompoundTag)extra.elements().getFirst();
        assert n.children().get("translate").equals(new StringTag(key)) : n;
        return n;
    }
    private static List<Tag> args(CompoundTag n){return ((ListTag)n.children().get("with")).elements();}
    private static void success(List<byte[]> replies)throws Exception{
        var data=reply(replies,"commands.item.entity.modify.success.single");
        assert args(data).size()==2 : data;
    }
    private static void stock(Owner owner,String item,int count)throws Exception{
        assert owner.slot(0).equals(stack(item,count));
        assert owner.inventories.get(owner.other.id()).held()==null;
    }
    private static void replace(Owner owner,String input)throws Exception{
        var response=reply(owner.replace(input),"commands.item.entity.replace.success.single.known_item");
        assert args(response).size()==3;
        var shown=(CompoundTag)args(response).getLast();
        assert shown.children().get("translate").equals(new StringTag("chat.square_brackets"));
        assert owner.writes==1&&owner.sent.size()==1;
        assert PlayContainerPackets.readSlot(owner.sent.getFirst().body(),ITEMS.stockModelCodec()).stack().equals(owner.slot(0));
        owner.clear();
    }
    private static CommandTreePacket.Node find(CommandTreePacket.Tree tree,CommandTreePacket.Node parent,String literal){
        return parent.children().stream().map(tree.nodes()::get)
                .filter(n->n.kind().equals(new CommandTreePacket.Literal(literal))).findFirst().orElseThrow();
    }
    private static void tree()throws Exception{
        var op=CommandTreePacket.read(CommandTreePacket.write(StockCommandTree.player(2)));
        var root=op.nodes().get(op.root());
        var item=find(op,root,"item");
        var entity=find(op,find(op,item,"modify"),"entity");
        var target=op.nodes().get(entity.children().getFirst());
        var slots=op.nodes().get(target.children().getFirst());var modifier=op.nodes().get(slots.children().getFirst());
        assert slots.kind() instanceof CommandTreePacket.Argument s&&s.parser()==50&&s.properties()[0]==5;
        assert modifier.kind() instanceof CommandTreePacket.Argument m&&m.parser()==30&&m.properties()[0]==4&&modifier.executable();
        var give=find(op,find(op,root,"loot"),"give");var recipients=op.nodes().get(give.children().getFirst());
        var loot=find(op,recipients,"loot");var table=op.nodes().get(loot.children().getFirst());
        assert table.kind() instanceof CommandTreePacket.Argument t&&t.parser()==32&&t.properties()[0]==2&&table.executable();
        var normal=StockCommandTree.player(1);
        assert normal.nodes().get(normal.root()).children().stream().map(normal.nodes()::get)
                .noneMatch(n->n.kind().equals(new CommandTreePacket.Literal("item")));
    }
    public static void main(String[] argv)throws Exception{
        var stock=StockBlockLoot.load(Path.of(System.getenv("CALCITE_TEST_SERVER_JAR")),
                PinnedVanillaRegistrySnapshot.load(Path.of(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT"))));
        var owner=new Owner(stock);var warnings=new Warnings();
        var logger=Logger.getLogger(StockBlockLoot.class.getName());boolean prior=logger.getUseParentHandlers();
        logger.addHandler(warnings);logger.setUseParentHandlers(false);
        try{
            // Native src/test/loot_warnings.calx: all six original command lines.
            replace(owner,"stick 3");success(owner.modify(SHARP));stock(owner,"stick",3);
            assert warnings.messages.equals(List.of("Couldn't find a compatible enchantment for 3 minecraft:stick"));
            assert owner.random.bounds.isEmpty()&&owner.writes==1&&owner.sent.isEmpty();owner.clear();warnings.messages.clear();
            replace(owner,"diamond_sword");success(owner.modify(SHARP));
            assert StockEnchantments.level(owner.slot(0),"minecraft:sharpness")==5&&owner.random.bounds.equals(List.of(1,5));
            assert owner.sent.size()==1&&PlayContainerPackets.readSlot(owner.sent.getFirst().body(),ITEMS.stockModelCodec()).stack().equals(owner.slot(0));
            assert warnings.messages.isEmpty();owner.clear();

            replace(owner,"stick 3");success(owner.modify(HALF));stock(owner,"stick",3);
            assert warnings.messages.equals(List.of("Couldn't set damage of loot item 3 minecraft:stick"));
            assert owner.sent.isEmpty();owner.clear();warnings.messages.clear();
            replace(owner,"diamond_sword");success(owner.modify(HALF));
            int max=((NumberValue)ITEMS.effective(owner.slot(0),Component.MAX_DAMAGE)).value();
            assert ITEMS.effective(owner.slot(0),Component.DAMAGE).equals(new NumberValue((int)Math.floor(max*.5f)));
            assert warnings.messages.isEmpty()&&owner.sent.size()==1;owner.clear();

            replace(owner,"stick 3");success(owner.modify(SMELT));stock(owner,"stick",3);
            assert warnings.messages.equals(List.of("Couldn't smelt 3 minecraft:stick because there is no smelting recipe"));
            assert owner.sent.isEmpty();owner.clear();warnings.messages.clear();
            replace(owner,"beef 3");success(owner.modify(SMELT));stock(owner,"cooked_beef",3);
            assert warnings.messages.isEmpty()&&owner.sent.size()==1;owner.clear();

            // Direct sequences modify the actual current stack; count clamps to maximum, never splits.
            success(owner.modify("[{type:set_count,count:100},{type:limit_count,limit:70}]"));
            stock(owner,"cooked_beef",64);owner.clear();
            success(owner.modify("{type:set_count,count:-1}"));assert owner.slot(0)==null;owner.clear();
            // Empty slots still draw/warn, and remain empty even where a count changes.
            success(owner.modify("{type:set_count,count:{type:uniform,min:1,max:3}}"));
            assert owner.random.bounds.equals(List.of(3))&&owner.slot(0)==null&&owner.sent.isEmpty();owner.clear();
            success(owner.modify(HALF));assert warnings.messages.equals(List.of("Couldn't set damage of loot item 0 minecraft:air"));
            assert owner.slot(0)==null&&owner.sent.isEmpty();owner.clear();warnings.messages.clear();
            success(owner.modify(SHARP));assert warnings.messages.equals(List.of("Couldn't find a compatible enchantment for 0 minecraft:air"));
            assert owner.random.bounds.isEmpty();owner.clear();warnings.messages.clear();
            success(owner.modify("[{type:set_count,count:3},{type:furnace_smelt}]"));
            assert owner.slot(0)==null&&warnings.messages.isEmpty();owner.clear();

            // Known-item feedback has the actual bracketed hover template and stack count.
            var response=reply(owner.replace("stick 3"),"commands.item.entity.replace.success.single.known_item");
            var shown=(CompoundTag)args(response).getLast();var hover=(CompoundTag)shown.children().get("hover_event");
            assert hover.children().get("action").equals(new StringTag("show_item"));
            assert hover.children().get("id").equals(new StringTag("minecraft:stick"));
            assert hover.children().get("count").equals(new IntTag(3));
            stock(owner,"stick",3);owner.clear();
            reply(owner.replace("stick 65"),"arguments.item.overstacked");stock(owner,"stick",3);
            for(String md:List.of("\"fixture:unknown\"","[\"fixture:unknown\"]","{type:copy_name,source:block_entity}",
                    "{type:set_damage,damage:{type:unknown}}",HALF+" trailing")){
                owner.modify(md);assert owner.slot(0).equals(stack("stick",3));
                assert owner.sent.isEmpty()&&owner.writes==0&&owner.random.bounds.isEmpty()&&warnings.messages.isEmpty();
            }
            // Unmapped tag ordering is refused rather than imitating a sorted native holder set.
            var unsafeTag="loot give Tester loot {pools:[{rolls:2,entries:[{type:tag,name:\"minecraft:logs\",expand:true}]}]}";
            owner.execute(unsafeTag,2,true);assert owner.writes==0&&owner.random.bounds.isEmpty();
            assert owner.execute("item modify entity Tester hotbar.0 "+HALF,1,true).isEmpty();
            reply(owner.execute("item modify entity Nobody hotbar.0 "+HALF,2,true).orElseThrow(),"argument.entity.notfound.entity");
            assert owner.writes==0&&warnings.messages.isEmpty();
            var air=owner.execute("item replace entity Tester hotbar.0 with air",2,true).orElseThrow();
            var empty=(CompoundTag)args(reply(air,"commands.item.entity.replace.success.single.known_item")).getLast();
            assert !empty.children().containsKey("hover_event")&&!empty.children().containsKey("color")&&owner.slot(0)==null;
            owner.clear();

            assert owner.execute("item replace entity @a hotbar.2 with bone 2",2,false).orElseThrow().isEmpty();
            assert owner.writes==2&&owner.sent.stream().map(Sent::player).distinct().count()==2;
            owner.clear();
            reply(owner.execute("item modify entity @a hotbar.2 {type:set_count,count:1}",2,true).orElseThrow(),
                    "commands.item.entity.modify.success.multiple");
            for(var inv:owner.inventories.values())assert inv.inventory().slot(2,0).equals(stack("bone",1));
            assert owner.writes==2&&owner.sent.size()==2;
        }finally{logger.removeHandler(warnings);logger.setUseParentHandlers(prior);}
        tree();
        System.out.println("six native item warning commands, empty RNG/warnings, sequence count clamp, refusal and recipient isolation, actual slot packets and parser tree");
    }
}
