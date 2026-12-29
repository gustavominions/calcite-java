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
        @Override public int replaceLoot(List<UUID> targets,int start,int count,List<Stack> drops)throws IOException{
            assert targets.equals(List.of(player.id()));int changed=0;
            for(int i=0;i<count;i++){
                int slot=start+i;
                if(!(slot>=0&&slot<36||slot>=98&&slot<=103))continue;
                stock.inventory().setSlot(slot,stock.selected(),i<drops.size()?drops.get(i):null);changed++;
            }
            if(changed>0)stock.broadcastCommandInventory(sent::add);
            return changed;
        }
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
    private static void lootSlotOwner(Fixture f)throws Exception{
        String entity="/loot replace entity @s weapon";
        String selected=completeItem(entity,"weapon.mainhand").substring(1)+" 1 mine 3 -60 2 minecraft:diamond_pickaxe";
        String block=completeItem("/loot replace block 2 -60 2 container.","container.1").substring(1)+" 1 mine 3 -60 2 minecraft:diamond_pickaxe";
        var old=f.live.blockEntity(CHEST).orElseThrow();
        var hand=f.players.stock.held();
        assert f.execute(selected,1,true).isEmpty()&&f.execute(block,1,true).isEmpty();
        assert f.live.blockEntity(CHEST).orElseThrow().equals(old)&&java.util.Objects.equals(f.players.stock.held(),hand);
        reply(f.execute(selected),"commands.drop.success.single_with_table");
        assert f.players.stock.held().equals(item("cobblestone",1));
        reply(f.execute(block),"commands.drop.success.single_with_table");
        assert f.store(CHEST).slot(1).equals(item("cobblestone",1));
        // Restore the fixture's prior slots using the existing owner after the
        // completed replacement was physically verified.
        f.players.stock.inventory().setSlot(98,f.players.stock.selected(),hand);
        f.players.stock.broadcastCommandInventory(ignored->{});
        f.players.sent.clear();
        f.execute("item replace block 2 -60 2 container.1 with air");
        assert f.store(CHEST).slot(1)==null;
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
    private static final String META="{\"pack\":{\"description\":\"named stock modifiers\",\"min_format\":[129,0],\"max_format\":[129,0]}}";
    private static final String SEVEN="{\"function\":\"set_count\",\"count\":7}";
    private static void put(Path root,String path,String value)throws Exception{
        var file=root.resolve(path);Files.createDirectories(file.getParent());Files.writeString(file,value);
    }
    private static Path namedPack(Path world)throws Exception{
        var lower=world.resolve("datapacks/lower");put(lower,"pack.mcmeta",META);
        put(lower,"data/lent/item_modifier/seven.json",SEVEN.replace("7","3"));
        var pack=world.resolve("datapacks/lent");put(pack,"pack.mcmeta",META);
        put(pack,"data/lent/item_modifier/seven.json",SEVEN);
        put(pack,"data/lent/item_modifier/group.json","[{\"type\":\"set_count\",\"count\":2,\"add\":true},{\"function\":\"minecraft:limit_count\",\"limit\":{\"max\":5}}]");
        put(pack,"data/lent/item_modifier/smelt.json","{\"function\":\"minecraft:furnace_smelt\"}");
        put(pack,"data/lent/item_modifier/damage.json","{\"type\":\"minecraft:set_damage\",\"damage\":0.5}");
        put(pack,"data/lent/item_modifier/random_count.json","{\"type\":\"set_count\",\"count\":{\"type\":\"uniform\",\"min\":1,\"max\":3}}");
        put(pack,"data/minecraft/item_modifier/enchanted.json","{\"type\":\"minecraft:enchant_randomly\",\"options\":\"minecraft:sharpness\"}");
        put(pack,"data/custom/item_modifier/foo/bar_baz.json",SEVEN);
        put(pack,"data/lent/item_modifier/malformed.json","{oops");
        put(pack,"data/lent/item_modifier/context.json","{\"function\":\"minecraft:copy_components\",\"source\":\"block_entity\"}");
        put(pack,"data/lent/item_modifier/reference.json","\"lent:seven\"");
        put(pack,"data/lent/item_modifier/oversized.json",SEVEN+" ".repeat(32768));
        put(pack,"data/lent/item_modifier/deep.json","[".repeat(33)+SEVEN+"]".repeat(33));
        var off=world.resolve("datapacks/off");put(off,"pack.mcmeta",META);
        put(off,"data/off/item_modifier/seven.json",SEVEN);
        var old=LevelDatFile.readCurrent(world);
        LevelDatFile.saveCurrent(world,new LevelData(old.name(),old.gameType(),old.difficulty(),old.allowCommands(),old.time(),
                old.spawn(),old.initialized(),old.brands(),old.modded(),old.removedFeatures(),old.versionHistory(),old.player(),
                Optional.of(new LevelData.DataPacks(List.of("vanilla","file/lower","file/lent"),List.of("file/off"))),old.features()),
                System.currentTimeMillis());
        return pack;
    }
    private static void modifierSuggestion(String input,StockBlockLoot loot,List<String> want)throws Exception{
        var request=new PlayCommandSuggestions.Request(55,input);
        for(int level:new int[]{2,3,4}){
            var got=calcite.command.StockItemModifierSuggestions.suggestions(request,level,loot::selectedItemModifierNames).orElseThrow();
            assert got.id()==55&&got.suggestions().equals(want):input+" -> "+got;
            int start=want.isEmpty()?0:input.lastIndexOf(' ')+1,length=want.isEmpty()?0:input.length()-start;
            assert got.start()==start&&got.length()==length;
            var wire=new PacketReader(got.encode());
            assert wire.varInt()==PlayCommandSuggestions.RESPONSE&&wire.varInt()==55;
            assert wire.varInt()==start&&wire.varInt()==length&&wire.varInt()==want.size();
            for(String name:want)assert wire.string(32767).equals(name)&&!wire.bool();
            wire.finish();
        }
    }
    private static void namedModifiers(Fixture f,Path pack)throws Exception{
        var loot=f.owner.blockLoot().orElseThrow();
        var names=List.of("custom:foo/bar_baz","lent:damage","lent:group","lent:random_count","lent:seven","lent:smelt","minecraft:enchanted");
        assert loot.selectedItemModifierNames().equals(names):loot.selectedItemModifierNames();
        assert loot.selectedItemModifierNames()==loot.selectedItemModifierNames();
        class Draws extends java.util.Random {
            final ArrayList<Integer> bounds=new ArrayList<>();
            @Override public int nextInt(int n){bounds.add(n);return n-1;}
        }
        var sword=item("diamond_sword",1);var beef=item("beef",3);
        var pairs=List.of(
            new Object[]{"lent:random_count","{type:set_count,count:{type:uniform,min:1,max:3}}",beef,List.of(3)},
            new Object[]{"lent:group","[{type:set_count,count:2,add:1b},{type:limit_count,limit:{max:5}}]",beef,List.of()},
            new Object[]{"lent:damage","{type:set_damage,damage:0.5}",sword,List.of()},
            new Object[]{"lent:smelt","{type:furnace_smelt}",beef,List.of()},
            new Object[]{"enchanted","{type:enchant_randomly,options:\"minecraft:sharpness\"}",sword,List.of(1,5)});
        for(var pair:pairs){
            var a=new Draws();var b=new Draws();
            var named=loot.selectedCommandModifier((String)pair[0]).apply((Stack)pair[2],a);
            var direct=loot.commandModifier((String)pair[1]).apply((Stack)pair[2],b);
            assert java.util.Objects.equals(named,direct)&&a.bounds.equals(b.bounds)&&a.bounds.equals(pair[3]):java.util.Arrays.toString(pair);
        }
        // Real captured selected names may include data for a context the
        // pinned stock modifier facts do not own. Refuse those operations.
        var changed=pack.getParent().getParent().getParent().resolve("test-modifier-facts");
        put(changed,"datapacks/p/pack.mcmeta",META);
        put(changed,"datapacks/p/data/p/item_modifier/count.json",SEVEN);
        put(changed,"datapacks/p/data/p/item_modifier/smelt.json","{\"type\":\"furnace_smelt\"}");
        put(changed,"datapacks/p/data/p/recipe/changed.json","{}");
        var changedPacks=calcite.pack.ServerDataPacks.open(changed,Optional.empty(),LevelData.VANILLA_FEATURES);
        var guarded=loot.withSelectedStorageBlockLoot(changedPacks,(ns,path)->{throw new AssertionError("storage read");});
        assert guarded.selectedItemModifierNames().equals(List.of("p:count"));
        String valid="{\"type\":\"minecraft:smelting\",\"ingredient\":[\"minecraft:stick\",\"minecraft:paper\"],"
                +"\"cookingtime\":7,\"experience\":0.25,\"category\":\"misc\",\"result\":{\"id\":\"minecraft:diamond\"}}";
        for(String invalid:List.of(valid.replace("minecraft:paper","minecraft:air"),
                valid.replace("minecraft:stick","unknown:stick"),valid.replace("minecraft:stick","#minecraft:logs"),
                valid.replace("minecraft:diamond","unknown:diamond"),valid.replace("misc","unrecognised"),
                valid.replace("minecraft:smelting","unknown:smelting"),valid.replace("7,","7,\"cookingtime\":8,"),
                valid.replace("\"id\":","\"components\":{},\"id\":"))){
            put(changed,"datapacks/p/data/p/recipe/changed.json",invalid);
            var v=loot.withSelectedStorageBlockLoot(calcite.pack.ServerDataPacks.open(changed,Optional.empty(),LevelData.VANILLA_FEATURES),
                    (ns,path)->{throw new AssertionError();});
            assert v.selectedItemModifierNames().equals(List.of("p:count")):invalid;
        }
        put(changed,"datapacks/p/data/p/recipe/changed.json",valid);
        var accepted=loot.withSelectedStorageBlockLoot(calcite.pack.ServerDataPacks.open(changed,Optional.empty(),LevelData.VANILLA_FEATURES),
                (ns,path)->{throw new AssertionError();});
        for(String in:List.of("stick","paper"))assert accepted.selectedCommandModifier("p:smelt")
                .apply(item(in,3),new Draws()).equals(item("diamond",3));
        put(changed,"datapacks/p/data/p/tags/item/any.json","{\"values\":[]}");
        assert loot.withSelectedStorageBlockLoot(calcite.pack.ServerDataPacks.open(changed,Optional.empty(),LevelData.VANILLA_FEATURES),
                (ns,path)->{throw new AssertionError();}).selectedItemModifierNames().equals(List.of("p:count"));
        // Source-native 1000 suggestions cap from a real selected resource
        // catalogue, with no filesystem reopen or slot access during hints.
        var bulk=changed.resolve("bulk");
        put(bulk,"datapacks/p/pack.mcmeta",META);
        for(int i=0;i<1003;i++)put(bulk,"datapacks/p/data/bulk/item_modifier/m%04d.json".formatted(i),SEVEN);
        var bulkPacks=calcite.pack.ServerDataPacks.open(bulk,Optional.empty(),LevelData.VANILLA_FEATURES);
        var bulkLoot=loot.withSelectedStorageBlockLoot(bulkPacks,(ns,path)->{throw new AssertionError("storage read");});
        assert bulkLoot.selectedItemModifierNames().size()==1003;
        var cap=calcite.command.StockItemModifierSuggestions.suggestions(
                new PlayCommandSuggestions.Request(1,"/item modify entity Steve hotbar.0 bulk:m"),2,bulkLoot::selectedItemModifierNames).orElseThrow();
        assert cap.suggestions().size()==1000&&cap.suggestions().getFirst().equals("bulk:m0000")&&cap.suggestions().getLast().equals("bulk:m0999");
        modifierSuggestion("/item modify block 1026 -60 2 container.1 ",loot,names);
        modifierSuggestion("/item modify entity Steve hotbar.1 lent:s",loot,List.of("lent:seven","lent:smelt"));
        modifierSuggestion("item modify entity @s weapon.mainhand Seven",loot,List.of("lent:seven"));
        modifierSuggestion("/execute as @s run item modify block 1026 -60 2 container.1 baz",loot,List.of("custom:foo/bar_baz"));
        modifierSuggestion("/item modify entity Steve hotbar.1 lent:seven",loot,List.of());
        modifierSuggestion("/item modify block 1026 -60 2 container.1 off:",loot,List.of());
        for(String invalid:List.of("/item modify entity Steve armor.head ","/item modify block 1 2 3 container.0 #lent:",
                "/item modify block 1 2 3 container.0 {type:set_count","/item replace entity Steve hotbar.1 with "))
            assert calcite.command.StockItemModifierSuggestions.suggestions(new PlayCommandSuggestions.Request(1,invalid),2,
                    ()->{throw new AssertionError("unsupported accessed modifier catalogue");}).isEmpty():invalid;
        for(int level:new int[]{0,1,5})assert calcite.command.StockItemModifierSuggestions.suggestions(
                new PlayCommandSuggestions.Request(1,"/item modify entity Steve hotbar.1 "),level,
                ()->{throw new AssertionError("unprivileged modifier catalogue");}).isEmpty();
        // Existing physical block and player accessors. Apply an actual
        // suggested name, then compare identical direct native modifier.
        var start=f.store(BARREL).slot(1);assert start.equals(item("cooked_beef",7));
        String input="/item modify block 1026 -60 2 container.1 lent:g";
        var suggestion=calcite.command.StockItemModifierSuggestions.suggestions(new PlayCommandSuggestions.Request(1,input),2,
                loot::selectedItemModifierNames).orElseThrow();
        String command=input.substring(1,suggestion.start())+suggestion.suggestions().getFirst();
        reply(f.execute(command),MODIFY,1,1026,-60,2);
        assert f.store(BARREL).slot(1).equals(item("cooked_beef",5));
        reply(f.execute("item modify block 1026 -60 2 container.1 lent:seven"),MODIFY,1,1026,-60,2);
        assert f.store(BARREL).slot(1).equals(start);
        reply(f.execute("item modify block 1026 -60 2 container.1 [{type:set_count,count:2,add:1b},{type:limit_count,limit:{max:5}}]"),MODIFY,1,1026,-60,2);
        assert f.store(BARREL).slot(1).equals(item("cooked_beef",5));
        var before=f.live.blockEntity(BARREL).orElseThrow();
        for(String bad:List.of("lent:context","lent:malformed","lent:reference","lent:deep","lent:oversized","off:seven","lent:absent"))
            reply(f.execute("item modify block 1026 -60 2 container.1 "+bad),"commands.generic.failed");
        assert f.execute("item modify block 1026 -60 2 container.1 lent:seven",1,true).isEmpty();
        assert f.live.blockEntity(BARREL).orElseThrow().equals(before);
        // The selected pack is captured, not read from mutable disk later.
        put(pack,"data/lent/item_modifier/seven.json",SEVEN.replace("7","9"));
        reply(f.execute("item modify block 1026 -60 2 container.1 lent:seven"),MODIFY,1,1026,-60,2);
        assert f.store(BARREL).slot(1).equals(start);
        f.players.sent.clear();
        reply(f.execute("item modify entity Steve hotbar.1 lent:smelt"),"commands.item.entity.modify.success.single",1);
        assert f.players.stock.inventory().slot(1,0).equals(item("cooked_beef",2));
        reply(f.execute("item modify entity Steve hotbar.1 lent:group"),"commands.item.entity.modify.success.single",1);
        assert f.players.stock.inventory().slot(1,0).equals(item("cooked_beef",4));
        assert f.players.sent.size()==2;
    }

    /** Exact real owner source cut and native provider loop for all twelve
     * already-admitted source/destination copy branches. */
    private static void namedCopies(Path root,Path assets,PinnedVanillaRegistrySnapshot registry)throws Exception{
        StockWorldInitializer.createFlat(root,assets,42);
        seed(root,A,CHEST,"chest","copy destination");seed(root,B,BARREL,"barrel","copy source");
        namedPack(root);
        var original=new Stack[]{item("beef",1),null,item("diamond",2),item("emerald",3),null,item("dirt",4),
                item("stone",5),null,item("stick",6)};
        var sentinel=item("bone",6);
        var expectedBlock=new Stack[27];var expectedPlayer=new Stack[27];
        var id=player().id();var saves=new PlayerSaveFiles(root.resolve("players/data"),java.time.Clock.systemUTC());
        try(var save=SavedWorldStart.open(root)){
            save.registry(registry);
            try(var owner=calcite.LocatorStockWorldFixture.factory(assets,registry,new LiveBlockPublications(),new TickRate()).open(save)){
                owner.bindEntityIds(new AtomicInteger()::incrementAndGet);var level=owner.level(WORLD);
                try(var holdA=level.holdSpawn(A);var holdB=level.holdSpawn(B)){
                    load(level,A);load(level,B);var f=new Fixture(owner);
                    var source=f.store(BARREL);
                    for(int i=0;i<original.length;i++){
                        source.set(i,original[i]);f.players.stock.inventory().setSlot(i,0,original[i]);
                    }
                    source.save();f.players.stock.broadcastCommandInventory(ignored->{});
                    var loot=owner.blockLoot().orElseThrow();
                    var rng=(StockLevelRandom)owner.commandLootRandom(WORLD).orElseThrow();
                    for(String operation:List.of("replace","fill","override"))for(boolean destBlock:new boolean[]{false,true})
                        for(boolean sourceBlock:new boolean[]{false,true}){
                            var destination=f.store(CHEST);
                            for(int i=0;i<27;i++){
                                destination.set(i,sentinel);f.players.stock.inventory().setSlot(i+9,0,sentinel);
                            }
                            destination.save();f.players.stock.broadcastCommandInventory(ignored->{});
                            f.players.sent.clear();
                            String target=destBlock?"block 2 -60 2 container.*":"entity Steve inventory.*";
                            String from=sourceBlock?"block 1026 -60 2 hotbar.*":"entity Steve hotbar.*";
                            String input="/item "+operation+" "+target+" from "+from+" lent:r";
                            modifierSuggestion(input,loot,List.of("lent:random_count"));
                            var hint=calcite.command.StockItemModifierSuggestions.suggestions(new PlayCommandSuggestions.Request(1,input),2,
                                    loot::selectedItemModifierNames).orElseThrow();
                            var command=input.substring(1,hint.start())+hint.suggestions().getFirst();
                            var nativeRng=WorldgenRandom.Legacy.fromState(rng.snapshot());
                            var provider=new Stack[9];
                            for(int i=0;i<9;i++){
                                int count=1+nativeRng.nextInt(3); // even the empty source draws
                                if(original[i]!=null)provider[i]=new Stack(original[i].item(),count,original[i].patch());
                            }
                            int count=operation.equals("replace")?9:27;
                            reply(f.execute(command),destBlock?COPY:"commands.item.entity.replace.success.single",count);
                            assert rng.snapshot().equals(nativeRng.snapshot()):"copy random source order "+command;
                            var expected=destBlock?expectedBlock:expectedPlayer;
                            for(int i=0;i<27;i++){
                                var value=operation.equals("fill")?provider[i%9]:i<9?provider[i]:operation.equals("replace")?sentinel:null;
                                expected[i]=value;
                                var got=destBlock?f.store(CHEST).slot(i):f.players.stock.inventory().slot(i+9,0);
                                assert java.util.Objects.equals(got,value):command+" at "+i+" -> "+got+" != "+value;
                            }
                            for(int i=0;i<9;i++){
                                assert java.util.Objects.equals(f.store(BARREL).slot(i),original[i]);
                                assert java.util.Objects.equals(f.players.stock.inventory().slot(i,0),original[i]);
                            }
                            if(destBlock)assert f.players.sent.isEmpty();
                            else assert !f.players.sent.isEmpty();
                        }
                    // Source range larger than destination: native resolves and
                    // modifies *all* gathered source rows, not only the first.
                    var oracle=WorldgenRandom.Legacy.fromState(rng.snapshot());
                    int first=1+oracle.nextInt(3);for(int i=1;i<9;i++)oracle.nextInt(3);
                    reply(f.execute("item replace block 2 -60 2 container.0 from entity Steve hotbar.* lent:random_count"),COPY,1);
                    assert rng.snapshot().equals(oracle.snapshot());
                    expectedBlock[0]=item("beef",first);
                    assert f.store(CHEST).slot(0).equals(expectedBlock[0]);

                    // Native source is a frozen cut even for overlapping
                    // destination. Here replace writes back the same hotbar
                    // after all original source rows have been modified.
                    oracle=WorldgenRandom.Legacy.fromState(rng.snapshot());
                    var overlap=new Stack[9];for(int i=0;i<9;i++){
                        int count=1+oracle.nextInt(3);if(original[i]!=null)overlap[i]=new Stack(original[i].item(),count,List.of());
                    }
                    reply(f.execute("item replace entity Steve hotbar.* from entity Steve hotbar.* lent:random_count"),
                            "commands.item.entity.replace.success.single",9);
                    assert rng.snapshot().equals(oracle.snapshot());
                    for(int i=0;i<9;i++)assert java.util.Objects.equals(f.players.stock.inventory().slot(i,0),overlap[i]);
                    var before=f.live.blockEntity(CHEST).orElseThrow();var beforeRng=rng.snapshot();
                    for(String cmd:List.of("item replace block 2 -60 2 container.1 from block 1026 -60 2 hotbar.* lent:reference",
                            "item fill block 2 -60 2 container.* from block 1026 -60 2 hotbar.* lent:context",
                            "item override block 2 -60 2 container.* from entity Steve hotbar.* lent:absent"))
                        reply(f.execute(cmd),"commands.generic.failed");
                    assert f.execute("item replace block 2 -60 2 container.1 from entity Steve hotbar.* lent:random_count",1,true).isEmpty();
                    assert before.equals(f.live.blockEntity(CHEST).orElseThrow())&&beforeRng.equals(rng.snapshot());
                    // Last real player destination must be the modified
                    // source, not a sentinel reset for a subsequent block row.
                    oracle=WorldgenRandom.Legacy.fromState(rng.snapshot());
                    for(int i=0;i<27;i++){
                        expectedPlayer[i]=null;
                        if(i<9){
                            int count=1+oracle.nextInt(3);
                            if(original[i]!=null)expectedPlayer[i]=new Stack(original[i].item(),count,List.of());
                        }
                    }
                    reply(f.execute("item override entity Steve inventory.* from block 1026 -60 2 hotbar.* lent:random_count"),
                            "commands.item.entity.replace.success.single",27);
                    assert rng.snapshot().equals(oracle.snapshot());
                    for(int i=0;i<27;i++)assert java.util.Objects.equals(f.players.stock.inventory().slot(i+9,0),expectedPlayer[i]);

                    // Capture final actual stock owner inventory through its
                    // established save serializer into a separately owned fixture
                    // UUID (no synthetic cohort checkpoint claim).
                    var pose=PlayerSaveFiles.withPose(new CompoundTag(Map.of()),WORLD,
                            new SavedPlayerPosition.Position(2,-60,0),new SavedPlayerPosition.Rotation(0,0));
                    saves.save(id,saves.stockInventory().write(pose,f.players.stock.inventory(),0));
                }
            }
        }
        var saved=(ListTag)reopened(root,A,CHEST).children().get("Items");var slots=new Stack[27];
        for(Tag row:saved.elements()){
            var held=(CompoundTag)row;int n=((ByteTag)held.children().get("Slot")).value();
            slots[n]=StockItemData.fromSavedPlay(held).stack();
        }
        assert java.util.Arrays.equals(slots,expectedBlock):"cold destination slots";
        var unchanged=(ListTag)reopened(root,B,BARREL).children().get("Items");
        var sourceSlots=new Stack[9];
        for(Tag row:unchanged.elements()){
            var held=(CompoundTag)row;int n=((ByteTag)held.children().get("Slot")).value();
            sourceSlots[n]=StockItemData.fromSavedPlay(held).stack();
        }
        assert java.util.Arrays.equals(sourceSlots,original):"cold copy source slots";
        var cold=saves.stockInventory().restore(saves.load(id).orElseThrow().data());
        for(int i=0;i<27;i++)assert java.util.Objects.equals(cold.slot(i+9,0),expectedPlayer[i]);
        System.out.println("12 actual copy branches/36 response bodies, 135 source draws including unused, overlapping and final player save, two physical Anvil regions and 27 explicit stock player saved slots exact");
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
        var loot=child(tree,tree.nodes().get(tree.root()),"loot");
        var replace=child(tree,loot,"replace");
        for(String target:List.of("entity","block")){
            var argument=tree.nodes().get(child(tree,replace,target).children().getFirst());
            var slot=tree.nodes().get(argument.children().getFirst());
            assert slot.kind() instanceof CommandTreePacket.Argument a&&a.parser()==26;
        }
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
    /** Same folder stack/input names as selected_smelting_recipe_fixture.calx.
     * No active plugin or station. The op2 detached modifier and physical barrel
     * use the captured world pack, including after a cold reopen. */
    private static void selectedCooking(Path world,Path assets,PinnedVanillaRegistrySnapshot registry)throws Exception{
        StockWorldInitializer.createFlat(world,assets,42);
        seed(world,B,BARREL,"barrel","cooking witness");
        var lower=world.resolve("datapacks/lower");var upper=world.resolve("datapacks/higher");
        put(lower,"pack.mcmeta",META);put(upper,"pack.mcmeta",META);
        var packs=new LevelData.DataPacks(List.of("vanilla","file/lower","file/higher"),List.of());
        var old=LevelDatFile.readCurrent(world);
        LevelDatFile.saveCurrent(world,new LevelData(old.name(),old.gameType(),old.difficulty(),old.allowCommands(),old.time(),
            old.spawn(),old.initialized(),old.brands(),old.modded(),old.removedFeatures(),old.versionHistory(),old.player(),
            Optional.of(packs),old.features()),System.currentTimeMillis());
        String first=null,last=null;
        try(var reader=new java.io.BufferedReader(new java.io.InputStreamReader(java.util.Objects.requireNonNull(
            StockBlockItemCommandTest.class.getResourceAsStream("/calcite/runtime/selected-cooking-probe.tsv"))))){
            for(String line;(line=reader.readLine())!=null;){
                var row=line.split("\t");var id=row[1].split(":");
                String path="data/"+id[0]+"/recipe/"+id[1]+".json",raw=row[3];
                String input=(raw.startsWith("#")?"#minecraft:"+raw.substring(1):"minecraft:"+raw);
                String doc="{\"type\":\"minecraft:%s\",\"ingredient\":\"%s\",\"cookingtime\":40,\"result\":{\"id\":\"minecraft:%s\",\"count\":%s}}"
                    .formatted(row[2],input,row[4],row[5]);
                put(row[0].equals("lower")?lower:upper,path,doc);
                if(row[0].equals("higher")&&row[1].equals("a:first")){first=path;last=doc;}
            }
        }
        put(upper,"data/probe/item_modifier/smelt.json","{\"function\":\"minecraft:furnace_smelt\"}");
        put(upper,"data/probe/item_modifier/one.json","{\"function\":\"minecraft:furnace_smelt\",\"use_input_count\":false}");
        for(int epoch=0;epoch<2;epoch++){
            try(var save=SavedWorldStart.open(world)){
                save.registry(registry);
                try(var owner=calcite.LocatorStockWorldFixture.factory(assets,registry,new LiveBlockPublications(),new TickRate()).open(save)){
                    owner.bindEntityIds(new AtomicInteger()::incrementAndGet);
                    var level=owner.level(WORLD);
                    try(var hold=level.holdSpawn(B)){
                        load(level,B);var f=new Fixture(owner);var loot=owner.blockLoot().orElseThrow();
                        assert loot.selectedItemModifierNames().equals(List.of("probe:one","probe:smelt"));
                        // Editing after capture changes only the next cold epoch.
                        if(epoch==0)put(upper,first,last.replace("minecraft:diamond","minecraft:emerald"));
                        String input=epoch==0?"diamond":"emerald";
                        var md=loot.selectedCommandModifier("probe:smelt");java.util.random.RandomGenerator r=()->{throw new AssertionError("smelt drew rng");};
                        for(var row:List.of(new Object[]{"beef","book",9},new Object[]{"cobblestone","cobblestone",3},
                            new Object[]{"gold_nugget",input,6},new Object[]{"iron_nugget","iron_ingot",6},
                            new Object[]{"oak_log","stick",6},new Object[]{"potato","baked_potato",3}))
                            assert md.apply(item((String)row[0],3),r).equals(item((String)row[1],(int)row[2])):java.util.Arrays.toString(row);
                        assert loot.selectedCommandModifier("probe:one").apply(item("gold_nugget",41),r).equals(item(input,2));
                        assert md.apply(item("gold_nugget",41),r).equals(item(input,64));
                        // The selected named projection does not replace the normal stock table.
                        assert loot.commandModifier("{type:furnace_smelt}").apply(item("beef",3),r).equals(item("cooked_beef",3));
                        if(epoch==1)assert f.store(BARREL).slot(0).equals(item("diamond",6));
                        reply(f.execute("item replace block 1026 -60 2 container.0 with gold_nugget 3"),WITH,1,1026,-60,2);
                        assert f.execute("item modify block 1026 -60 2 container.0 probe:smelt",1,true).isEmpty();
                        assert f.store(BARREL).slot(0).equals(item("gold_nugget",3));
                        reply(f.execute("item modify block 1026 -60 2 container.0 probe:smelt"),MODIFY,1,1026,-60,2);
                        assert f.store(BARREL).slot(0).equals(item(input,6));
                    }
                }
            }
        }
        var cold=(ListTag)reopened(world,B,BARREL).children().get("Items");
        assert cold.elements().stream().filter(v->v instanceof CompoundTag c&&c.children().get("Slot").equals(new ByteTag((byte)0)))
            .map(v->StockItemData.fromSavedPlay((CompoundTag)v).stack()).findFirst().orElseThrow().equals(item("emerald",6));
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-block-item-command");
        try{
            Path world=temp.resolve("world");StockWorldInitializer.createFlat(world,assets,42);
            seed(world,A,CHEST,"chest","chest marker");seed(world,B,BARREL,"barrel","barrel marker");
            Path pack=namedPack(world);
            try(var save=SavedWorldStart.open(world)){
                save.registry(registry);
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
                        lootSlotOwner(fixture);commandTargets(fixture);provider(fixture);guards(fixture);namedModifiers(fixture,pack);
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
            // Actual committed cold pack epoch and byte-owned barrel data.
            try(var save=SavedWorldStart.open(world)){
                save.registry(registry);
                try(var owner=calcite.LocatorStockWorldFixture.factory(assets,registry,new LiveBlockPublications(),new TickRate()).open(save)){
                owner.bindEntityIds(new AtomicInteger()::incrementAndGet);
                var level=owner.level(WORLD);
                try(var hold=level.holdSpawn(B)){
                    load(level,B);var fixture=new Fixture(owner);
                    assert fixture.store(BARREL).slot(1).equals(item("cooked_beef",7));
                    reply(fixture.execute("item modify block 1026 -60 2 container.1 lent:seven"),MODIFY,1,1026,-60,2);
                    assert fixture.store(BARREL).slot(1).equals(item("cooked_beef",9));
                    modifierSuggestion("/item modify block 1026 -60 2 container.1 lent:s",owner.blockLoot().orElseThrow(),List.of("lent:seven","lent:smelt"));
                }
                }
            }
            var coldItems=(ListTag)reopened(world,B,BARREL).children().get("Items");
            assert coldItems.elements().stream().filter(v->v instanceof CompoundTag c&&c.children().get("Slot").equals(new ByteTag((byte)1)))
                    .map(v->StockItemData.fromSavedPlay((CompoundTag)v).stack()).findFirst().orElseThrow().equals(item("cooked_beef",9));
            namedCopies(temp.resolve("copies"),assets,registry);
            selectedCooking(temp.resolve("selected-cooking"),assets,registry);
            tree();
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("native chest/barrel item commands: two real regions, duplicate-free viewer deltas, slot provider and live inline and named modifiers, exact selected suggestion bodies, cold pack replacement, source cuts, refusal/loot guards and persisted reopen");
    }
}
