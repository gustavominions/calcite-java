package calcite.runtime;

import calcite.command.StockCommandTree;
import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.wire.CommandTreePacket;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayChatPresentation;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.CommandSnbtPrefix;
import calcite.world.StockItemData;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** CAL-2783's thirteen native item-test rows through /execute if items and real slot cuts. */
public final class StockExecuteItemTest {
    private static final String WRITTEN="""
            {id:"minecraft:written_book",components:{"minecraft:written_book_content":{title:"T",author:"A",resolved:true,pages:["one",{text:"two",color:"red"},[{text:"a"},"b"]]}}}
            """.strip();
    private static final String HEXED="""
            {id:"minecraft:written_book",components:{"minecraft:written_book_content":{title:"T",author:"A",pages:[{text:"two",color:"#FF5555"}]}}}
            """.strip();
    private static final String NAMED="""
            {id:"minecraft:stick",components:{"minecraft:custom_name":{text:"x",color:"red"},"minecraft:custom_data":{color:"red"}}}
            """.strip();
    private static final String NAMED_HEX="""
            {id:"minecraft:stick",components:{"minecraft:custom_name":{text:"x",color:"#ff5555"},"minecraft:lore":[{text:"y",color:"#55FF55"}]}}
            """.strip();
    private static final String NAMED_BOX="""
            {id:"minecraft:shulker_box",components:{"minecraft:container":[{slot:0,item:{id:"minecraft:stick",components:{"minecraft:custom_name":{text:"x",color:"red"}}}}]}}
            """.strip();
    private record Row(String saved,String test,boolean wanted){}
    private static final List<Row> ROWS=List.of(
            new Row(WRITTEN,"written_book_content~{pages:{contains:[{text:\"two\",color:\"#FF5555\"}]}}",true),
            new Row(WRITTEN,"written_book_content~{pages:{contains:[{text:\"two\",color:\"#FF5554\"}]}}",false),
            new Row(HEXED,"written_book_content~{pages:{contains:[{text:\"two\",color:\"red\"}]}}",true),
            new Row(HEXED,"written_book_content~{pages:{contains:[{text:\"two\",color:\"dark_red\"}]}}",false),
            new Row(NAMED,"custom_name={text:\"x\",color:\"#FF5555\"}",true),
            new Row(NAMED,"custom_name={text:\"x\",color:\"#FF5556\"}",false),
            new Row(NAMED,"custom_data={color:\"#FF5555\"}",false),
            new Row(NAMED,"custom_data={color:\"red\"}",true),
            new Row(NAMED_HEX,"custom_name={text:\"x\",color:\"red\"}",true),
            new Row(NAMED_HEX,"lore=[{text:\"y\",color:\"green\"}]",true),
            new Row(NAMED_HEX,"lore=[{text:\"y\",color:\"dark_green\"}]",false),
            new Row(NAMED_BOX,"container~{items:{contains:[{components:{\"minecraft:custom_name\":{text:\"x\",color:\"#FF5555\"}}}]}}",true),
            new Row(NAMED_BOX,"container~{items:{contains:[{components:{\"minecraft:custom_name\":{text:\"x\",color:\"#FF5550\"}}}]}}",false));
    private static final String AXE="{id:\"minecraft:netherite_axe\",components:{\"minecraft:enchantments\":{\"minecraft:mending\":1,\"minecraft:unbreaking\":3},\"minecraft:damage\":27}}";
    private static final String BOOK="{id:\"minecraft:enchanted_book\",components:{\"minecraft:stored_enchantments\":{\"minecraft:mending\":1}}}";
    // The first eleven rows are the enchantment portion of native test/item_predicates.calx.
    private static final List<Row> ENCHANTMENT_ROWS=List.of(
            new Row(AXE,"minecraft:enchantments~[{enchantments:\"minecraft:mending\"}]",true),
            new Row(AXE,"enchantments~[{enchantments:[\"minecraft:sharpness\",\"minecraft:mending\"]}]",true),
            new Row(AXE,"enchantments~[{enchantments:\"minecraft:unbreaking\",levels:{min:3}}]",true),
            new Row(AXE,"enchantments~[{enchantments:\"minecraft:unbreaking\",levels:{min:4}}]",false),
            new Row(AXE,"enchantments~[{enchantments:\"minecraft:sharpness\"}]",false),
            new Row(AXE,"enchantments~[{enchantments:\"#minecraft:treasure\"}]",true),
            new Row(AXE,"enchantments~[{enchantments:\"#minecraft:curse\"}]",false),
            new Row(AXE,"!enchantments~[{enchantments:\"minecraft:mending\"}]",false),
            new Row(AXE,"enchantments~[{enchantments:\"minecraft:sharpness\"}]|enchantments~[{enchantments:\"minecraft:mending\"}]",true),
            new Row(BOOK,"stored_enchantments~[{enchantments:\"minecraft:mending\"}]",true),
            new Row(BOOK,"stored_enchantments~[{enchantments:\"minecraft:sharpness\"}]",false),
            new Row(AXE,"enchantments~[{levels:1},{levels:{min:3,max:3}}]",true),
            new Row(AXE,"enchantments~[{enchantments:[mending,unbreaking],levels:2}]",false),
            new Row(AXE,"enchantments~[{enchantments:mending},{enchantments:mending}]",true),
            new Row(AXE,"enchantments~[{enchantments:mending},{enchantments:sharpness}]",false),
            new Row(AXE,"enchantments~[{enchantments:[]}]",false),
            new Row(AXE,"enchantments~[{}]",true),
            new Row(AXE,"stored_enchantments~[]",false),
            new Row(BOOK,"stored_enchantments~[]",true),
            new Row("{id:stick}","enchantments~[]",true),
            new Row("{id:stick}","enchantments~[{}]",false),
            new Row("{id:stick}","enchantments~[{levels:{}}]",false),
            new Row("{id:stick}","stored_enchantments~[]",false));
    private static void enchantments(Owner owner)throws Exception{
        int passed=0;
        for(var row:ENCHANTMENT_ROWS){
            Stack held=saved(row.saved());
            owner.put(owner.tester.id(),0,held);
            for(String test:List.of(row.test(),row.test().replace("minecraft:",""))){
                owner.reset();
                String condition=" items entity @s hotbar.0 *["+test+"]";
                var terminal=owner.run("execute if"+condition,2,true).orElseThrow(()->new AssertionError(test));
                if(row.wanted())count(terminal,"commands.execute.conditional.pass_count",1);
                else response(terminal,"commands.execute.conditional.fail");
                var negative=owner.run("execute unless"+condition,2,true).orElseThrow();
                if(row.wanted())count(negative,"commands.execute.conditional.fail_count",1);
                else response(negative,"commands.execute.conditional.pass");
                assert owner.run("execute if"+condition+" run say yes",2,true).isPresent();
                assert owner.trace.equals(row.wanted()?List.of("Tester say yes"):List.of()) : owner.trace;
                assert owner.inventories.get(owner.tester.id()).held().equals(held)&&owner.reads==3;
                passed++;
            }
        }
        owner.put(owner.tester.id(),0,saved(AXE));owner.reset();
        for(String invalid:List.of("enchantments~[{enchantments:nonexistent}]","enchantments~[{enchantments:'#missing'}]",
                "enchantments~[{enchantments:['#treasure']}]","enchantments~[{levels:{min:3,max:2}}]",
                "enchantments~[{levels:{unknown:1}}]","enchantments~{}","enchantments~[1]",
                "enchantments~[{surprise:1}]")){
            assert owner.run("execute unless items entity @s hotbar.0 *[!"+invalid+"] run say no",2,true).isEmpty():invalid;
            assert owner.reads==0&&owner.trace.isEmpty();
        }
        System.out.println(passed+" enchantment predicate rows (native 11 x 2 namespace forms plus 12 edge rows x 2)");
    }
    private static PreparedCohortService.Player player(int id,String name){
        var p=new Vec3(id,64,0);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(p,zero,true,false,false,false,null,false);
        var snapshot=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,p,p,zero,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(0,id),name,id,"minecraft:overworld",snapshot);
    }
    private static final class Owner implements PreparedCohortService.TicketedWorld,PreparedCohortService.CommandAccess {
        final PreparedCohortService.Player tester=player(1,"Tester"),other=player(2,"Other");
        final List<PreparedCohortService.Player> players=List.of(tester,other);
        final Map<UUID,StockPlayInventoryOwner> inventories=new LinkedHashMap<>();
        final ArrayList<String> trace=new ArrayList<>();
        final StockBlockLoot loot;
        int reads;
        Owner(StockBlockLoot loot)throws Exception{this.loot=loot;for(var p:players)inventories.put(p.id(),new StockPlayInventoryOwner(null,0,()->true));}
        public Optional<StockBlockLoot> blockLoot(){return Optional.of(loot);}
        public TicketedStockLevel level(){throw new AssertionError("item query cannot touch chunks");}
        public void tick(){}
        public void close(){}
        public boolean give(List<UUID> who,Stack s,int count){throw new AssertionError("read-only");}
        public Optional<List<Stack>> commandItems(UUID player,int[] slots){
            reads++;return inventories.get(player).queryCommandSlots(slots);
        }
        Optional<List<byte[]>> run(String cmd,int level,boolean feedback)throws Exception{
            return StockExecuteCommand.execute(cmd,level,feedback,tester,players,this,this,(command,source,online)->{
                trace.add(source.name()+" "+command);
                return Optional.of(List.of());
            });
        }
        void put(UUID id,int slot,Stack s){inventories.get(id).inventory().setSlot(slot,0,s);}
        void reset(){trace.clear();reads=0;}
    }
    private static Stack saved(String text)throws Exception{
        if(text.equals(WRITTEN)||text.equals(HEXED)){
            // The live saved-book ingress still restricts composite page decoding. Supply its
            // already-admitted styled Book values, keeping all tested raw page semantics.
            boolean hex=text.equals(HEXED);
            Tag two=new CompoundTag(Map.of("text",new StringTag("two"),"color",new StringTag(hex?"#FF5555":"red")));
            var pages=new ArrayList<calcite.wire.StockBookCodec.Page>();
            if(!hex)pages.add(new calcite.wire.StockBookCodec.Page(new StringTag("one"),null));
            pages.add(new calcite.wire.StockBookCodec.Page(two,null));
            var book=new calcite.wire.StockBookCodec.StyledBook(new ScalarItemStacks.BookText("T",null),"A",0,pages,!hex);
            return new Stack(StockItemData.id("minecraft:written_book"),1,List.of(new ScalarItemStacks.Change(ScalarItemStacks.Component.WRITTEN_BOOK,book)));
        }
        if(text.equals(NAMED)||text.equals(NAMED_HEX)||text.equals(NAMED_BOX)){
            var custom=new calcite.wire.StockItemLabel(new CompoundTag(Map.of("text",new StringTag("x"),
                    "color",new StringTag(text.equals(NAMED_HEX)?"#ff5555":"red"))));
            var changes=new ArrayList<ScalarItemStacks.Change>();
            changes.add(new ScalarItemStacks.Change(ScalarItemStacks.Component.CUSTOM_NAME,custom));
            if(text.equals(NAMED))changes.add(new ScalarItemStacks.Change(ScalarItemStacks.Component.CUSTOM_DATA,
                    new calcite.wire.StockItemMetadata(new CompoundTag(Map.of("color",new StringTag("red"))))));
            if(text.equals(NAMED_HEX))changes.add(new ScalarItemStacks.Change(ScalarItemStacks.Component.LORE,
                    new calcite.wire.StockItemLabel.Lore(List.of(new calcite.wire.StockItemLabel(new CompoundTag(
                            Map.of("text",new StringTag("y"),"color",new StringTag("#55FF55"))))))));
            var named=new Stack(StockItemData.id("minecraft:stick"),1,changes);
            if(!text.equals(NAMED_BOX))return named;
            return new Stack(StockItemData.id("minecraft:shulker_box"),1,List.of(new ScalarItemStacks.Change(
                    ScalarItemStacks.Component.CONTAINER,new ScalarItemStacks.ContainerValue(1,Map.of(0,named)))));
        }
        var prefix=CommandSnbtPrefix.read(text,0).orElseThrow();
        var tag=(CompoundTag)prefix.value();
        var fields=new LinkedHashMap<>(tag.children());fields.put("count",new IntTag(1));
        var read=StockItemData.fromSavedPlay(new CompoundTag(fields));
        assert read.stack()!=null&&read.status()==StockItemData.Read.DecodedStatus.OK : read;
        return read.stack();
    }
    private static Stack stack(String item,int count){return new Stack(StockItemData.id("minecraft:"+item),count,List.of());}
    private static CompoundTag response(List<byte[]> packets,String key)throws Exception{
        assert packets.size()==1 : packets.size();
        var message=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        if(message.children().containsKey("color")&&message.children().get("extra") instanceof ListTag extra)
            message=(CompoundTag)extra.elements().getFirst();
        assert message.children().get("translate").equals(new StringTag(key)) : message;
        return message;
    }
    private static void count(List<byte[]> packets,String key,int count)throws Exception{
        var msg=response(packets,key);var with=(ListTag)msg.children().get("with");
        assert with.elements().size()==1 && with.elements().getFirst().equals(new IntTag(count)) : msg;
    }
    private static CommandTreePacket.Node child(CommandTreePacket.Tree tree,CommandTreePacket.Node parent,String name){
        return parent.children().stream().map(tree.nodes()::get)
                .filter(n->n.kind().equals(new CommandTreePacket.Literal(name))).findFirst().orElseThrow();
    }
    private static void tree()throws Exception{
        var tree=CommandTreePacket.read(CommandTreePacket.write(StockCommandTree.player(2)));
        var root=tree.nodes().get(tree.root());var execute=child(tree,root,"execute");
        for(String condition:List.of("if","unless")){
            var entity=child(tree,child(tree,child(tree,execute,condition),"items"),"entity");
            var target=tree.nodes().get(entity.children().getFirst());var slots=tree.nodes().get(target.children().getFirst());
            var predicate=tree.nodes().get(slots.children().getFirst());
            assert slots.kind() instanceof CommandTreePacket.Argument s&&s.parser()==50&&s.properties()[0]==5;
            assert predicate.kind() instanceof CommandTreePacket.Argument p&&p.parser()==25&&predicate.executable()&&predicate.redirect().isPresent();
        }
    }
    public static void main(String[] args)throws Exception{
        var loot=StockBlockLoot.load(Path.of(System.getenv("CALCITE_TEST_SERVER_JAR")),
                PinnedVanillaRegistrySnapshot.load(Path.of(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT"))));
        var owner=new Owner(loot);
        int passed=0;
        for(var row:ROWS){
            Stack held=saved(row.saved());owner.put(owner.tester.id(),0,held);owner.reset();
            String condition=" items entity @s hotbar.0 *["+row.test()+"]";
            var terminal=owner.run("execute if"+condition,2,true).orElseThrow(()->new AssertionError(row.test()));
            if(row.wanted())count(terminal,"commands.execute.conditional.pass_count",1);
            else response(terminal,"commands.execute.conditional.fail");
            var negative=owner.run("execute unless"+condition,2,true).orElseThrow();
            if(row.wanted())count(negative,"commands.execute.conditional.fail_count",1);
            else response(negative,"commands.execute.conditional.pass");
            assert owner.run("execute if"+condition+" run say yes",2,true).isPresent();
            assert owner.trace.equals(row.wanted()?List.of("Tester say yes"):List.of()) : owner.trace;
            assert owner.inventories.get(owner.tester.id()).held().equals(held)&&owner.reads==3;
            passed++;
        }
        owner.put(owner.tester.id(),0,stack("stick",3));owner.put(owner.tester.id(),1,stack("stick",7));
        owner.put(owner.other.id(),0,stack("stick",2));owner.reset();
        count(owner.run("execute if items entity @a hotbar.* stick",2,true).orElseThrow(),"commands.execute.conditional.pass_count",12);
        assert owner.reads==2;
        count(owner.run("execute if items entity @a hotbar.* *[count~{min:3}]",2,true).orElseThrow(),"commands.execute.conditional.pass_count",10);
        count(owner.run("execute if items entity @a hotbar.* *[count=2|count=7]",2,true).orElseThrow(),"commands.execute.conditional.pass_count",9);
        count(owner.run("execute if items entity @a hotbar.* *[!count=3,count]",2,true).orElseThrow(),"commands.execute.conditional.pass_count",9);
        count(owner.run("execute if items entity @s weapon.mainhand stick",2,true).orElseThrow(),"commands.execute.conditional.pass_count",3);
        owner.put(owner.tester.id(),9,stack("oak_log",4));
        count(owner.run("execute if items entity @s inventory.* #minecraft:logs",2,true).orElseThrow(),"commands.execute.conditional.pass_count",4);
        owner.reset();
        assert owner.run("execute as @a if items entity @s hotbar.0 *[count=2] run say hit",2,true).isPresent();
        assert owner.trace.equals(List.of("Other say hit"));
        assert owner.reads==2;
        owner.reset();
        response(owner.run("execute if items entity @s hotbar.8 *",2,true).orElseThrow(),"commands.execute.conditional.fail");
        response(owner.run("execute unless items entity @s hotbar.8 *",2,true).orElseThrow(),"commands.execute.conditional.pass");
        owner.reset();
        for(String unsupported:List.of(
                "*[!container~{items:{count:[{test:{},count:0}]}}]",
                "*[!written_book_content~{pages:{unknown:1}}]",
                "*[!custom_name={text:x,color:unavailable}]",
                "*[!potion_contents~{potions:swiftness}]",
                "#minecraft:nonexistent")){
            assert owner.run("execute unless items entity @s hotbar.0 "+unsupported+" run say no",2,true).isEmpty() : unsupported;
            assert owner.reads==0&&owner.trace.isEmpty();
        }
        assert owner.run("execute if items entity @s hotbar.0 * run say no",1,true).isEmpty();
        response(owner.run("execute unless items entity Nobody hotbar.0 *",2,true).orElseThrow(),"argument.entity.notfound.entity");
        assert owner.reads==0&&owner.trace.isEmpty();
        assert owner.run("execute if items entity @s hotbar.0 *",2,false).orElseThrow().isEmpty();
        enchantments(owner);tree();
        System.out.println(passed+" native CAL-2783 rows through real read-only slot cuts, numeric query feedback, nested branches, tag/count and refusal guards");
    }
}
