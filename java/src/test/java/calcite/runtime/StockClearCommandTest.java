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
import java.util.UUID;
import java.util.function.Predicate;

/** Native ClearInventoryCommands and CAL-255 through real inventory owner, menu and cursor state. */
public final class StockClearCommandTest {
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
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
        final Map<UUID,StockPlayInventoryOwner> by=new LinkedHashMap<>();
        final ArrayList<Sent> sent=new ArrayList<>();
        int calls;
        Owner(StockBlockLoot loot)throws Exception{
            this.loot=loot;
            for(var p:List.of(tester,other)){
                var inv=new StockPlayInventoryOwner(null,0,()->true);
                inv.ingress().attach();by.put(p.id(),inv);
            }
        }
        public Optional<StockBlockLoot> blockLoot(){return Optional.of(loot);}
        public TicketedStockLevel level(){throw new AssertionError("no chunk access");}
        public void tick(){}
        public void close(){}
        public boolean give(List<UUID> who,Stack stack,int count){throw new AssertionError("not give");}
        public int clearCommandItems(UUID id,Predicate<Stack> predicate,int most)throws IOException{
            calls++;return by.get(id).clearCommandItems(predicate,most,b->sent.add(new Sent(id,b)));
        }
        Optional<List<byte[]>> execute(String cmd,int level,boolean feedback)throws Exception{
            return StockLootRecipeCommands.execute(cmd,level,feedback,tester,List.of(tester,other),this,this);
        }
        List<byte[]> execute(String cmd)throws Exception{return execute(cmd,2,true).orElseThrow();}
        StockPlayInventoryOwner first(){return by.get(tester.id());}
        StockPlayInventoryOwner second(){return by.get(other.id());}
        void seed()throws Exception {
            for(var inv:by.values())inv.broadcastCommandInventory(ignored->{});
            sent.clear();calls=0;
        }
        void reset(){sent.clear();calls=0;}
    }
    private static Stack stack(String item,int count){return new Stack(StockItemData.id("minecraft:"+item),count,List.of());}
    private static Stack damaged(String item,int damage){return new Stack(StockItemData.id("minecraft:"+item),1,
            List.of(new Change(Component.DAMAGE,new NumberValue(damage))));}
    private static Stack tagged(String item,int count){
        var nbt=new CompoundTag(Map.of("color",new StringTag("red"),
                "nested",new CompoundTag(Map.of("a",new IntTag(1),"b",new IntTag(2))),
                "list",new ListTag(3,List.of(new IntTag(1),new IntTag(2),new IntTag(3)))));
        return new Stack(StockItemData.id("minecraft:"+item),count,List.of(new Change(Component.CUSTOM_DATA,new StockItemMetadata(nbt))));
    }
    private static CompoundTag reply(List<byte[]> replies,String key)throws Exception{
        assert replies.size()==1 : replies.size();
        var n=(CompoundTag)PlayChatPresentation.decodeSystem(replies.getFirst()).content();
        if(n.children().containsKey("color")&&n.children().get("extra") instanceof ListTag extra)
            n=(CompoundTag)extra.elements().getFirst();
        assert n.children().get("translate").equals(new StringTag(key)) : n;
        return n;
    }
    private static Tag arg(CompoundTag message,int index){return calcite.command.BlockSavedText.unwrap(((ListTag)message.children().get("with")).elements().get(index));}
    private static void count(List<byte[]> replies,String key,int expected)throws Exception{
        var message=reply(replies,key);
        assert arg(message,0).equals(new IntTag(expected)) : message;
    }
    private static void pickup(StockPlayInventoryOwner inv,int container,int state,int slot,Stack before,
            Stack cursorAfter,Stack slotAfter,java.util.function.Consumer<byte[]> output)throws Exception{
        var h=new PlayContainerPackets.Header(container,state,(short)slot,(byte)0,PlayContainerPackets.Input.PICKUP.ordinal());
        var predictions=new PlayContainerPackets.Predictions(Map.of((short)slot,StockItemData.hashVisiblePlay(slotAfter)),
                StockItemData.hashVisiblePlay(cursorAfter));
        var bounds=new PlayContainerPackets.Bounds(ITEMS.itemCount(),ITEMS.componentCount());
        inv.receiveInventory(PlayContainerPackets.CLICK_ID,PlayContainerPackets.writeClick(h,predictions,bounds),output);
    }
    private static int packetId(byte[] body)throws Exception{return new PacketReader(body).varInt();}
    private static final int SLOT=PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,"container_set_slot");
    private static final int CURSOR=PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,"set_cursor_item");

    private static void physical(StockBlockLoot loot)throws Exception{
        var owner=new Owner(loot);var one=owner.first();var inv=one.inventory();var other=owner.second().inventory();
        inv.setSlot(0,0,stack("bread",3));inv.setSlot(2,0,stack("bread",6));inv.setSlot(9,0,stack("bread",4));
        inv.setWorn(PlayerInventory.Equipment.OFFHAND,stack("bread",2));inv.setWorn(PlayerInventory.Equipment.FEET,stack("iron_boots",1));
        inv.setMenuSlot(1,stack("oak_log",1));inv.setSlot(3,0,stack("bread",5));
        other.setSlot(0,0,stack("bread",4));
        owner.seed();
        pickup(one,0,one.initialContent().state(),39,stack("bread",5),stack("bread",5),null,ignored->{});
        assert one.initialContent().cursor().equals(stack("bread",5))&&inv.slot(3,0)==null;
        long epoch=inv.handEpoch();
        count(owner.execute("clear Tester minecraft:bread 0"),"commands.clear.test.single",20);
        assert owner.sent.isEmpty()&&owner.calls==1&&inv.handEpoch()==epoch;
        assert one.initialContent().cursor().equals(stack("bread",5));
        owner.reset();
        count(owner.execute("clear Tester bread 4"),"commands.clear.success.single",4);
        assert inv.slot(0,0)==null&&inv.slot(2,0).equals(stack("bread",5))&&inv.slot(9,0).equals(stack("bread",4));
        assert inv.worn(PlayerInventory.Equipment.OFFHAND).equals(stack("bread",2))&&inv.handEpoch()!=epoch;
        assert owner.sent.size()==2&&owner.sent.stream().allMatch(s->s.player().equals(owner.tester.id()));
        var first=PlayContainerPackets.readSlot(owner.sent.getFirst().body(),ITEMS.stockMapCodec());
        var second=PlayContainerPackets.readSlot(owner.sent.getLast().body(),ITEMS.stockMapCodec());
        assert first.slot()==36&&first.stack()==null&&second.slot()==38&&second.stack().equals(stack("bread",5));

        owner.reset();
        var joint=reply(owner.execute("clear @a bread 2"),"commands.clear.success.multiple");
        assert arg(joint,0).equals(new IntTag(4))&&arg(joint,1).equals(new IntTag(2));
        assert inv.slot(2,0).equals(stack("bread",3))&&other.slot(0,0).equals(stack("bread",2));
        assert owner.calls==2&&owner.sent.size()==2;
        owner.reset();
        var miss=reply(owner.execute("clear @a diamond 0"),"clear.failed.multiple");
        assert arg(miss,0).equals(new IntTag(2))&&owner.sent.isEmpty();
        owner.reset();
        // The derived 4-plank result is not part of stock.
        assert inv.menuSlot(0).equals(stack("oak_planks",4));
        reply(owner.execute("clear Tester oak_planks 0"),"clear.failed.single");
        assert inv.menuSlot(0).equals(stack("oak_planks",4))&&owner.sent.isEmpty();
        owner.reset();
        count(owner.execute("clear Tester oak_log"),"commands.clear.success.single",1);
        assert inv.menuSlot(0)==null&&inv.menuSlot(1)==null;
        assert owner.sent.size()==2;
        assert PlayContainerPackets.readSlot(owner.sent.get(0).body(),ITEMS.stockMapCodec()).slot()==0;
        assert PlayContainerPackets.readSlot(owner.sent.get(1).body(),ITEMS.stockMapCodec()).slot()==1;
        owner.reset();

        // Hand epoch is unchanged by native /clear queries and misses (CAL-1580 deferred work).
        inv.setSlot(0,0,damaged("diamond_sword",7));owner.seed();epoch=inv.handEpoch();
        count(owner.execute("clear Tester diamond_sword 0"),"commands.clear.test.single",1);
        reply(owner.execute("clear Tester iron_sword"),"clear.failed.single");
        assert inv.handEpoch()==epoch&&owner.sent.isEmpty()&&inv.slot(0,0).equals(damaged("diamond_sword",7));
        count(owner.execute("clear Tester diamond_sword"),"commands.clear.success.single",1);
        assert inv.slot(0,0)==null&&inv.handEpoch()!=epoch;

        owner.reset();
        count(owner.execute("clear Tester bread"),"commands.clear.success.single",14);
        assert one.initialContent().cursor()==null&&inv.slot(2,0)==null&&inv.slot(9,0)==null;
        assert inv.worn(PlayerInventory.Equipment.OFFHAND)==null&&inv.worn(PlayerInventory.Equipment.FEET)!=null;
        assert owner.sent.size()==4&&packetId(owner.sent.getLast().body())==CURSOR;
        assert PlayContainerPackets.readCursor(owner.sent.getLast().body(),ITEMS.stockMapCodec())==null;
        owner.reset();
        count(owner.execute("clear"),"commands.clear.success.single",1);
        assert inv.worn(PlayerInventory.Equipment.FEET)==null;
        assert other.slot(0,0).equals(stack("bread",2)); // bare clear means only the command source
    }

    private static void equipmentAndTable(StockBlockLoot loot)throws Exception{
        var owner=new Owner(loot);var one=owner.first();var inv=one.inventory();
        inv.setSlot(0,0,stack("stick",1));inv.setSlot(1,0,stack("stick",2));
        inv.setWorn(PlayerInventory.Equipment.OFFHAND,stack("shield",1));
        owner.seed();
        var packets=new ArrayList<byte[]>();assert one.openTable(()->true,packets::add);
        var content=PlayContainerPackets.readContent(packets.getLast(),ITEMS.stockMapCodec());
        int container=content.container();
        pickup(one,container,content.state(),37,stack("stick",1),stack("stick",1),null,ignored->{});
        // Exact client prediction leaves the state unchanged; put the item in table grid slot 1.
        pickup(one,container,content.state(),1,null,null,stack("stick",1),ignored->{});
        pickup(one,container,content.state(),38,stack("stick",2),stack("stick",2),null,ignored->{});
        assert one.initialContent().cursor().equals(stack("stick",2));
        owner.reset();
        // Clear player inventory/cursor, not the open crafting table's separate grid.
        count(owner.execute("clear Tester stick"),"commands.clear.success.single",2);
        assert owner.sent.size()==1&&packetId(owner.sent.getFirst().body())==CURSOR;
        assert one.initialContent().cursor()==null;
        owner.reset();
        count(owner.execute("clear Tester shield"),"commands.clear.success.single",1);
        assert inv.worn(PlayerInventory.Equipment.OFFHAND)==null;
        assert owner.sent.size()==1;
        var hidden=new PacketReader(owner.sent.getFirst().body());
        assert hidden.varInt()==PlayStockInventoryReturns.UPDATE&&hidden.varInt()==40&&ITEMS.stockMapCodec().read(hidden)==null;
        hidden.finish();
        // Table's independent input was not counted or cleared; normal close returns it.
        one.receiveTable(PlayContainerPackets.CLOSE_ID,PlayContainerPackets.writeClose(container),ignored->{});
        assert !one.tableOpen()&&one.held().equals(stack("stick",1));
        owner.reset();
        count(owner.execute("clear Tester stick 0"),"commands.clear.test.single",1);
        assert owner.sent.isEmpty();
    }

    private static void equipmentOrder(StockBlockLoot loot)throws Exception{
        var owner=new Owner(loot);var inv=owner.first().inventory();
        var gear=List.of(PlayerInventory.Equipment.FEET,PlayerInventory.Equipment.LEGS,PlayerInventory.Equipment.CHEST,
                PlayerInventory.Equipment.HEAD,PlayerInventory.Equipment.OFFHAND,PlayerInventory.Equipment.BODY,PlayerInventory.Equipment.SADDLE);
        var names=List.of("iron_boots","iron_leggings","iron_chestplate","iron_helmet","shield","iron_horse_armor","saddle");
        for(int i=0;i<gear.size();i++)inv.setWorn(gear.get(i),stack(names.get(i),1));
        owner.seed();
        count(owner.execute("clear Tester * 3"),"commands.clear.success.single",3);
        for(int i=0;i<gear.size();i++)assert i<3?inv.worn(gear.get(i))==null:inv.worn(gear.get(i)).equals(stack(names.get(i),1));
        owner.reset();
        count(owner.execute("clear Tester * 2"),"commands.clear.success.single",2);
        assert inv.worn(PlayerInventory.Equipment.HEAD)==null&&inv.worn(PlayerInventory.Equipment.OFFHAND)==null;
        assert inv.worn(PlayerInventory.Equipment.BODY)!=null&&inv.worn(PlayerInventory.Equipment.SADDLE)!=null;
        owner.reset();
        count(owner.execute("clear Tester * 0"),"commands.clear.test.single",2);
        assert owner.sent.isEmpty();
        count(owner.execute("clear Tester *"),"commands.clear.success.single",2);
        assert inv.worn(PlayerInventory.Equipment.BODY)==null&&inv.worn(PlayerInventory.Equipment.SADDLE)==null;
    }

    private static String completePredicate(Owner owner,String prefix,String choice){
        var response=calcite.command.StockScalarSuggestions.suggestions(new PlayCommandSuggestions.Request(59,prefix),2,
                List::of,java.util.Set::of,owner.loot::itemTagNames,name->false,
                name->StockExecuteCommand.completionEnchantmentTagIds(owner,name)).orElseThrow();
        if(!response.suggestions().contains(choice))throw new AssertionError("missing live predicate choice: "+prefix+" -> "+response);
        return prefix.substring(0,response.start())+choice+prefix.substring(response.start()+response.length());
    }
    private static void predicates(StockBlockLoot loot)throws Exception{
        var owner=new Owner(loot);var inv=owner.first().inventory();
        inv.setSlot(0,0,damaged("diamond_sword",4));inv.setSlot(1,0,damaged("iron_sword",9));
        inv.setSlot(3,0,stack("stick",2));owner.seed();
        String partial=completePredicate(owner,"/clear Tester *[dam","minecraft:damage");
        partial=completePredicate(owner,partial,"~")+"{damage:{min:4,max:5}}";
        String completed=completePredicate(owner,partial,"]").substring(1);
        count(owner.execute(completed+" 0"),"commands.clear.test.single",1);
        count(owner.execute("clear Tester *[damage~{durability:{max:250}}] 0"),"commands.clear.test.single",1);
        assert owner.sent.isEmpty();
        owner.reset();
        count(owner.execute(completed),"commands.clear.success.single",1);
        assert inv.slot(0,0)==null&&inv.slot(1,0).equals(damaged("iron_sword",9));
        owner.reset();
        // Custom data is available to the typed predicate, but arbitrary custom_data is still
        // excluded by this stock player's Play wire projection. Exercise count-only on its
        // typed owner cut without claiming an admitted custom-data inventory packet.
        inv.setSlot(2,0,tagged("stick",3));
        count(owner.execute("clear Tester *[custom_data~{nested:{a:1},list:[2,1]}] 0"),"commands.clear.test.single",3);
        count(owner.execute("clear Tester *[custom_data~'{nested:{a:1}}'] 0"),"commands.clear.test.single",3);
        count(owner.execute("clear Tester stick[custom_data~{}] 0"),"commands.clear.test.single",5);
        reply(owner.execute("clear Tester *[custom_data~{color:\"#FF5555\"}] 0"),"clear.failed.single");
        reply(owner.execute("clear Tester *[custom_data~{nested:{a:1b}}] 0"),"clear.failed.single");
        reply(owner.execute("clear Tester *[custom_data~{list:[]}] 0"),"clear.failed.single");
        assert owner.sent.isEmpty();
        owner.reset();
        for(String malformed:List.of("damage~{damage:{min:3,max:1}}","damage~abc","custom_data~'{oops'","!container~{items:{count:[{test:{unknown:{}},count:0}]}}")){
            reply(owner.execute("clear Tester *["+malformed+"]"),"command.unknown.argument");
            assert owner.calls==0&&owner.sent.isEmpty();
        }
        assert owner.execute("clear Tester",1,true).isEmpty();
        reply(owner.execute("clear Nobody"),"argument.entity.notfound.player");
        assert owner.calls==0;
    }

    private static void enchantments(StockBlockLoot loot)throws Exception{
        var owner=new Owner(loot);var inv=owner.first().inventory();var registry=StockEnchantmentRegistry.builtin();
        int mending=registry.index("minecraft:mending"),unbreaking=registry.index("minecraft:unbreaking");
        assert mending>=0&&unbreaking>=0;
        var axe=new Stack(StockItemData.id("minecraft:netherite_axe"),1,List.of(new Change(Component.ENCHANTMENTS,
                new StockItemEnchantments.Levels(Map.of(mending,1,unbreaking,3)))));
        var book=new Stack(StockItemData.id("minecraft:enchanted_book"),1,List.of(new Change(Component.STORED_ENCHANTMENTS,
                new EnchantmentValue(mending,1))));
        inv.setSlot(0,0,axe);inv.setSlot(1,0,book);inv.setSlot(2,0,stack("stick",2));owner.seed();
        long epoch=inv.handEpoch();
        String tagged=completePredicate(owner,"/clear Tester *[enchantments~[{enchantments:'#treasure'}]","]").substring(1);
        count(owner.execute(tagged+" 0"),"commands.clear.test.single",1);
        var missing=calcite.command.StockScalarSuggestions.suggestions(new PlayCommandSuggestions.Request(59,
                "/clear Tester *[enchantments~[{enchantments:'#missing'}]"),2,List::of,java.util.Set::of,
                owner.loot::itemTagNames,name->false,name->StockExecuteCommand.completionEnchantmentTagIds(owner,name)).orElseThrow();
        assert missing.suggestions().isEmpty()&&owner.sent.isEmpty();
        count(owner.execute("clear Tester *[stored_enchantments~[{enchantments:mending}]] 0"),"commands.clear.test.single",1);
        reply(owner.execute("clear Tester *[enchantments~[{enchantments:'#curse'}]] 0"),"clear.failed.single");
        assert owner.sent.isEmpty()&&inv.handEpoch()==epoch;
        owner.reset();
        reply(owner.execute("clear Tester *[!enchantments~[{enchantments:'#missing'}]]"),"command.unknown.argument");
        assert owner.calls==0&&owner.sent.isEmpty();
        count(owner.execute("clear Tester *[enchantments~[{levels:{min:3}},{enchantments:mending}]]"),"commands.clear.success.single",1);
        assert inv.slot(0,0)==null&&inv.slot(1,0).equals(book)&&inv.slot(2,0).equals(stack("stick",2));
        assert inv.handEpoch()!=epoch&&owner.sent.size()==1;
        var packet=PlayContainerPackets.readSlot(owner.sent.getFirst().body(),ITEMS.stockMapCodec());
        assert packet.slot()==36&&packet.stack()==null;
    }
    private static void potions(StockBlockLoot loot)throws Exception{
        var owner=new Owner(loot);var inv=owner.first().inventory();
        var haste=new PotionEffect(calcite.game.MobEffects.Kind.HASTE,new calcite.game.MobEffects.Details(100,0));
        int item=StockItemData.id("minecraft:potion");
        var one=new Stack(item,1,List.of(new Change(Component.POTION_CONTENTS,new PotionValue("minecraft:swiftness",List.of(haste)))));
        var two=new Stack(item,1,List.of(new Change(Component.POTION_CONTENTS,new PotionValue("minecraft:water",List.of()))));
        inv.setSlot(0,0,one);inv.setSlot(1,0,two);owner.seed();
        long epoch=inv.handEpoch();
        count(owner.execute("clear Tester *[potion_contents~{potions:swiftness,effects:{size:2}}] 0"),"commands.clear.test.single",1);
        count(owner.execute("clear Tester *[potion_contents~{effects:{count:[{test:{haste:{}},count:0}]}}] 0"),"commands.clear.test.single",1);
        assert owner.sent.isEmpty()&&inv.handEpoch()==epoch;
        owner.reset();
        reply(owner.execute("clear Tester *[!potion_contents~{effects:{count:[{test:{unknown:{}},count:0}]}}]"),"command.unknown.argument");
        assert owner.calls==0&&owner.sent.isEmpty();
        count(owner.execute("clear Tester *[potion_contents~{effects:{contains:[{haste:{duration:100}}]}}]"),"commands.clear.success.single",1);
        assert inv.slot(0,0)==null&&inv.slot(1,0).equals(two)&&inv.handEpoch()!=epoch&&owner.sent.size()==1;
        var packet=PlayContainerPackets.readSlot(owner.sent.getFirst().body(),ITEMS.stockMapCodec());
        assert packet.slot()==36&&packet.stack()==null;
    }
    private static void fireworks(StockBlockLoot loot)throws Exception{
        var owner=new Owner(loot);var inv=owner.first().inventory();
        var star=new FireworkExplosion(FireworkShape.STAR,List.of(0xff),List.of(),false,true);
        var rocket=new Stack(StockItemData.id("minecraft:firework_rocket"),4,List.of(new Change(Component.FIREWORKS,
                new Fireworks(255,List.of(star)))));
        var ordinary=stack("firework_rocket",3);
        var ingredient=new Stack(StockItemData.id("minecraft:firework_star"),2,List.of(new Change(Component.FIREWORK_EXPLOSION,star)));
        inv.setSlot(0,0,rocket);inv.setSlot(1,0,ordinary);inv.setSlot(2,0,ingredient);owner.seed();
        long epoch=inv.handEpoch();
        count(owner.execute("clear Tester *[fireworks~{flight_duration:255,explosions:{contains:[{shape:star,has_twinkle:1}]}}] 0"),
                "commands.clear.test.single",4);
        count(owner.execute("clear Tester *[firework_explosion~{has_twinkle:1}] 0"),"commands.clear.test.single",2);
        assert owner.sent.isEmpty()&&inv.handEpoch()==epoch;
        owner.reset();
        reply(owner.execute("clear Tester *[!fireworks~{explosions:{contains:[{shape:missing}]}}]"),"command.unknown.argument");
        assert owner.calls==0&&owner.sent.isEmpty();
        count(owner.execute("clear Tester *[fireworks~{flight_duration:{min:2}}] 3"),"commands.clear.success.single",3);
        var remaining=new Stack(rocket.item(),1,rocket.patch());
        assert inv.slot(0,0).equals(remaining)&&inv.slot(1,0).equals(ordinary)&&inv.slot(2,0).equals(ingredient);
        assert inv.handEpoch()!=epoch&&owner.sent.size()==1;
        var packet=PlayContainerPackets.readSlot(owner.sent.getFirst().body(),ITEMS.stockMapCodec());
        assert packet.slot()==36&&packet.stack().equals(remaining);
    }
    /** Actual stock clear command on both native spellings, no stack mutation
     * during count queries, then selected destructive edits and cold inventory save. */
    private static void collections(StockBlockLoot loot)throws Exception{
        var owner=new Owner(loot);var inventory=owner.first().inventory();
        var samples=new java.util.LinkedHashMap<String,Stack>();
        try(var inputs=new java.io.BufferedReader(new java.io.InputStreamReader(java.util.Objects.requireNonNull(
                StockClearCommandTest.class.getResourceAsStream("stock-collection-item-cases.tsv"))));
            var expect=new java.io.BufferedReader(new java.io.InputStreamReader(java.util.Objects.requireNonNull(
                StockClearCommandTest.class.getResourceAsStream("stock-collection-item-native.tsv"))))){
            for(String line;(line=inputs.readLine())!=null;){
                var row=line.split("\t",-1);var read=calcite.world.CommandSnbtPrefix.read(row[1],0).orElseThrow();
                assert read.end()==row[1].length();
                var stack=StockItemData.fromSavedPlay((CompoundTag)read.value());
                Stack held;
                boolean detachedStyled=row[0].startsWith("book-")&&stack.status()==StockItemData.Read.DecodedStatus.UNSUPPORTED;
                if(detachedStyled){
                    // The existing live codec refuses composite styled pages on
                    // slot packets. Evaluate its already typed passive projection
                    // separately, like the read-only execute-items witness.
                    var one=new calcite.wire.StockBookCodec.Page(new StringTag("one"),null);
                    var two=new calcite.wire.StockBookCodec.Page(new CompoundTag(Map.of(
                            "text",new StringTag("two"),"color",new StringTag("red"))),new StringTag("two-filtered"));
                    var book=new calcite.wire.StockBookCodec.StyledBook(new BookText("Title","T"),"Ada",2,List.of(one,two,one),true);
                    held=new Stack(StockItemData.id("minecraft:written_book"),1,List.of(new Change(Component.WRITTEN_BOOK,book)));
                }else{
                    assert stack.status()==StockItemData.Read.DecodedStatus.OK&&!stack.partial()&&stack.stack()!=null:row[0]+" "+stack;
                    held=stack.stack();
                }
                samples.put(row[0],held);
                if(!detachedStyled){inventory.setSlot(0,0,held);owner.seed();}
                long epoch=inventory.handEpoch();
                for(String form:List.of(row[2],row[2].replace("minecraft:",""))){
                    var nativeRow=expect.readLine().split("\t");assert nativeRow[0].equals(row[0]);
                    if(detachedStyled){
                        var predicate=calcite.command.StockItemTest.compile(form,loot::itemTagIds,loot::enchantmentTagIds);
                        assert predicate.test(held)==nativeRow[1].equals("true"):row[0]+" "+form;
                        continue;
                    }
                    var result=owner.execute("clear Tester "+form+" 0");
                    try{
                        if(nativeRow[1].equals("true"))count(result,"commands.clear.test.single",held.count());
                        else reply(result,"clear.failed.single");
                    }catch(AssertionError failure){throw new AssertionError(row[0]+" "+form+" "+result,failure);}
                    assert inventory.slot(0,0).equals(held)&&inventory.handEpoch()==epoch&&owner.sent.isEmpty();
                }
            }
            assert expect.readLine()==null;
        }
        int slot=0;
        for(String label:List.of("contains","bundle-match","plain-book-metadata","writable-count","exact-enchant"))
            inventory.setSlot(slot++,0,samples.get(label));
        owner.seed();long epoch=inventory.handEpoch();
        for(String invalid:List.of(
                "!bundle_contents~{items:{count:[{test:{predicates:{unknown:{}}},count:0}]}}",
                "!container~{items:{count:[{test:{components:{enchantments:{missing:1}}},count:0}]}}",
                "!container~{items:{contains:[{items:'#minecraft:missing'}]}}",
                "!written_book_content~{pages:{count:[{test:{text:'x'},count:{min:4,max:2}}]}}",
                "!written_book_content~{generation:'wrong'}")){
            reply(owner.execute("clear Tester *["+invalid+"]"),"command.unknown.argument");
            assert owner.calls==0&&owner.sent.isEmpty()&&inventory.handEpoch()==epoch:invalid;
        }
        count(owner.execute("clear Tester *[bundle_contents~{items:{count:[{test:{items:diamond_sword},count:1}]}}]"),"commands.clear.success.single",1);
        assert inventory.slot(1,0)==null&&inventory.slot(0,0).equals(samples.get("contains"))&&owner.sent.size()==1;
        assert PlayContainerPackets.readSlot(owner.sent.getFirst().body(),ITEMS.stockMapCodec()).slot()==37;
        owner.reset();
        count(owner.execute("clear Tester *[written_book_content~{title:'Title',generation:2,pages:{size:3}}]"),"commands.clear.success.single",1);
        assert inventory.slot(2,0)==null&&inventory.slot(3,0).equals(samples.get("writable-count"))&&owner.sent.size()==1;
        assert PlayContainerPackets.readSlot(owner.sent.getFirst().body(),ITEMS.stockMapCodec()).slot()==38;
        Path folder=java.nio.file.Files.createTempDirectory("stock-collection-clear");
        try{
            var saves=new PlayerSaveFiles(folder,java.time.Clock.systemUTC());var id=owner.tester.id();
            saves.save(id,StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION))),inventory,0));
            var cold=StockPlayerSlots.restore(PlayerSaveFiles.readOnly(folder).load(id).orElseThrow().data());
            for(int i=0;i<5;i++)assert java.util.Objects.equals(inventory.slot(i,0),cold.slot(i,0));
            assert cold.slot(0,0).equals(samples.get("contains"))&&cold.slot(4,0).equals(samples.get("exact-enchant"));
        }finally{try(var files=java.nio.file.Files.walk(folder)){for(var f:files.sorted(java.util.Comparator.reverseOrder()).toList())java.nio.file.Files.deleteIfExists(f);}}
        System.out.println("native typed collection items/pages: 60 live count queries + 22 detached styled-page cases, nested refusals, two selective physical removals and cold stack persistence");
    }
    private static void tree()throws Exception{
        var tree=CommandTreePacket.read(CommandTreePacket.write(StockCommandTree.player(2)));
        var root=tree.nodes().get(tree.root());
        var clear=root.children().stream().map(tree.nodes()::get).filter(n->n.kind().equals(new CommandTreePacket.Literal("clear"))).findFirst().orElseThrow();
        assert clear.executable();
        var targets=tree.nodes().get(clear.children().getFirst());
        var item=tree.nodes().get(targets.children().getFirst());
        var max=tree.nodes().get(item.children().getFirst());
        assert targets.executable()&&item.executable()&&max.executable();
        assert item.kind() instanceof CommandTreePacket.Argument a&&a.parser()==25;
    }
    public static void main(String[] args)throws Exception{
        var loot=StockBlockLoot.load(Path.of(System.getenv("CALCITE_TEST_SERVER_JAR")),
                PinnedVanillaRegistrySnapshot.load(Path.of(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT"))));
        physical(loot);equipmentAndTable(loot);equipmentOrder(loot);predicates(loot);enchantments(loot);potions(loot);fireworks(loot);collections(loot);tree();
        System.out.println("native clear: count/no mutation, per-player cap, physical slot/grid/cursor order, open table isolation, raw damage/custom_data predicates and hand epochs");
    }
}
