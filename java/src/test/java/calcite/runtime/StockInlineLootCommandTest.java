package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayChatPresentation;
import calcite.wire.PlayContainerPackets;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import calcite.world.SavedRandomSequences;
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
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/** Native CAL-2784 table warning command through the real loot dispatcher and stock inventory. */
public final class StockInlineLootCommandTest {
    private static final String NATIVE="""
            {pools:[{rolls:2,entries:[{type:"minecraft:item",name:"minecraft:bone",modifier:{type:"minecraft:enchant_randomly",options:"minecraft:sharpness"}}]}]}
            """.strip();
    private static final String WEIGHTED="""
            {pools:[{rolls:2,entries:[{type:item,name:stone},{type:item,name:stick}]}],modifier:{type:set_count,count:{type:uniform,min:1,max:3}}}
            """.strip();
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();

    private static final class Draws extends Random {
        final ArrayList<Integer> bounds=new ArrayList<>();
        @Override public int nextInt(int bound){bounds.add(bound);return bound-1;}
        @Override public float nextFloat(){throw new AssertionError("unexpected float draw");}
    }
    private static final class Warnings extends Handler {
        final ArrayList<String> messages=new ArrayList<>();
        @Override public void publish(LogRecord record){
            if(record.getMessage().startsWith("Couldn't")){
                assert record.getLevel()==Level.WARNING;
                messages.add(record.getMessage());
            }
        }
        @Override public void close(){}
        @Override public void flush(){}
    }
    private static PreparedCohortService.Player player(int n,String name){
        var pos=new Vec3(0,64,0);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(pos,zero,true,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,pos,pos,zero,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(0,n),name,n,"minecraft:overworld",motion);
    }
    private record Sent(UUID player,byte[] packet){}
    private record Insert(UUID player,Stack stack){}
    private static final class Owner implements PreparedCohortService.TicketedWorld,PreparedCohortService.CommandAccess {
        final StockBlockLoot loot;
        final Draws random=new Draws();
        final SavedRandomSequences sequences=SavedRandomSequences.load(42,Optional.empty());
        final PreparedCohortService.Player tester=player(1,"Tester"),other=player(2,"Other");
        final Map<UUID,StockPlayInventoryOwner> users=new LinkedHashMap<>();
        final ArrayList<Sent> sent=new ArrayList<>();
        final ArrayList<Insert> inserts=new ArrayList<>();
        Owner(StockBlockLoot stock)throws Exception{
            loot=stock.withSequences(()->sequences);
            for(var p:List.of(tester,other)){
                var inventory=new StockPlayInventoryOwner(null,0,()->true);
                inventory.ingress().attach();inventory.broadcastCommandInventory(ignored->{});
                users.put(p.id(),inventory);
            }
        }
        @Override public Optional<StockBlockLoot> blockLoot(){return Optional.of(loot);}
        @Override public Optional<RandomGenerator> commandLootRandom(String dimension){
            assert dimension.equals("minecraft:overworld");return Optional.of(random);
        }
        @Override public TicketedStockLevel level(){throw new AssertionError("no level chunk lookup");}
        @Override public void tick(){throw new AssertionError("no unrelated tick");}
        @Override public void close(){}
        @Override public boolean give(List<UUID> players,Stack stack,int count){throw new AssertionError("not give command");}
        @Override public int insertLoot(List<UUID> players,Stack stack)throws IOException{
            int received=0;
            for(var id:players){
                var owner=users.get(id);assert owner!=null;
                var plan=owner.prepareGive(stack,stack.count());
                plan.commit();owner.broadcastCommandInventory(packet->sent.add(new Sent(id,packet)));
                assert plan.overflow().isEmpty();
                inserts.add(new Insert(id,stack));received++;
            }
            return received;
        }
        Optional<List<byte[]>> execute(String command,int permission,boolean feedback)throws IOException{
            return StockLootRecipeCommands.execute(command,permission,feedback,tester,List.of(tester,other),this,this);
        }
        List<byte[]> giveTable(String table)throws IOException{return execute("loot give Tester loot "+table,2,true).orElseThrow();}
        void clearTrace(){sent.clear();inserts.clear();random.bounds.clear();}
    }
    private static Stack stack(String key,int count){return new Stack(StockItemData.id("minecraft:"+key),count,List.of());}
    private static CompoundTag response(List<byte[]> replies)throws Exception{
        assert replies.size()==1;
        var n=(CompoundTag)PlayChatPresentation.decodeSystem(replies.getFirst()).content();
        if(n.children().containsKey("color")){
            assert n.children().get("color").equals(new StringTag("red"));
            return (CompoundTag)((ListTag)n.children().get("extra")).elements().getFirst();
        }
        return n;
    }
    private static void translation(List<byte[]> replies,String key)throws Exception{
        assert response(replies).children().get("translate").equals(new StringTag(key)) : response(replies);
    }
    private static String table(String name,String modifier){
        return "{pools:[{rolls:1,entries:[{type:item,name:"+name+",modifier:"+modifier+"}]}]}";
    }
    public static void main(String[] args)throws Exception{
        var bundle=calcite.world.VerifiedVanillaBundle.open(Path.of(System.getenv("CALCITE_TEST_SERVER_JAR")));
        var stock=StockBlockLoot.load(bundle,PinnedVanillaRegistrySnapshot.load(Path.of(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT"))));
        var names=new java.util.TreeSet<String>();String prefix="data/minecraft/loot_table/";
        try(var entries=bundle.serverEntries()){
            for(var entry=entries.getNextEntry();entry!=null;entry=entries.getNextEntry()){
                String path=entry.getName();if(path.startsWith(prefix)&&path.endsWith(".json"))
                    if(!names.add("minecraft:"+path.substring(prefix.length(),path.length()-5)))throw new AssertionError("duplicate official table");
            }
        }
        var all=stock.commandLootTableNames();
        if(all.size()!=1473||!all.equals(List.copyOf(names)))throw new AssertionError("official reloadable loot registry");
        String sha=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(
                String.join("|",all).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        if(!sha.equals("4cf99b7fce405eb338f245b68d28e193f348e69003f3d8504d46ad01087bb180"))throw new AssertionError("verified table names hash");
        var capped=calcite.command.StockLootTableSuggestions.suggestions(new calcite.wire.PlayCommandSuggestions.Request(83,"/loot give Tester loot "),2,stock::commandLootTableNames).orElseThrow();
        if(!capped.suggestions().equals(all.subList(0,1000)))throw new AssertionError("native response cap/order");
        var owner=new Owner(stock);
        var warnings=new Warnings();var logger=Logger.getLogger(StockBlockLoot.class.getName());
        logger.addHandler(warnings);boolean prior=logger.getUseParentHandlers();logger.setUseParentHandlers(false);
        try{
            // The exact native fixture: two rolls, separate WARN rows, two physical insertions.
            var replies=owner.giveTable(NATIVE);
            translation(replies,"commands.drop.success.multiple");
            String expected="Couldn't find a compatible enchantment for 1 minecraft:bone";
            assert warnings.messages.equals(List.of(expected,expected)) : warnings.messages;
            assert owner.inserts.equals(List.of(new Insert(owner.tester.id(),stack("bone",1)),new Insert(owner.tester.id(),stack("bone",1))));
            assert owner.users.get(owner.tester.id()).held().equals(stack("bone",2));
            assert owner.users.get(owner.other.id()).held()==null;
            assert owner.sent.size()==2&&owner.random.bounds.isEmpty();
            for(int i=0;i<2;i++){
                var sent=owner.sent.get(i);
                var slot=PlayContainerPackets.readSlot(sent.packet(),ITEMS.stockModelCodec());
                assert sent.player().equals(owner.tester.id())&&slot.container()==0&&slot.slot()==36&&slot.stack().equals(stack("bone",i+1));
            }
            owner.clearTrace();warnings.messages.clear();

            // The enclosing table modifier runs before the next pool roll, not at the end.
            translation(owner.giveTable(WEIGHTED),"commands.drop.success.multiple");
            assert owner.random.bounds.equals(List.of(2,3,2,3)) : owner.random.bounds;
            assert owner.inserts.equals(List.of(new Insert(owner.tester.id(),stack("stick",3)),new Insert(owner.tester.id(),stack("stick",3))));
            owner.clearTrace();

            // The inline table's explicit sequence belongs to the saved bank, not the level RNG.
            String sequence="fixture:inline";
            var expectedSequences=SavedRandomSequences.load(42,Optional.empty());
            var expectedInserts=new ArrayList<Insert>();
            for(int n=0;n<2;n++){
                int choice=expectedSequences.draw(sequence,2),count=1+expectedSequences.draw(sequence,3);
                expectedInserts.add(new Insert(owner.tester.id(),stack(choice==0?"stone":"stick",count)));
            }
            String sequenced="{random_sequence:\""+sequence+"\","+WEIGHTED.substring(1);
            translation(owner.giveTable(sequenced),"commands.drop.success.multiple");
            assert owner.inserts.equals(expectedInserts)&&owner.random.bounds.isEmpty();
            assert owner.sequences.packed().equals(expectedSequences.packed()) : owner.sequences.packed();
            owner.clearTrace();

            // Real inline SNBT numbers and codec booleans, including legitimate mutation of item damage.
            translation(owner.giveTable(table("beef","[{type:set_count,count:3},{type:furnace_smelt,use_input_count:false}]")),"commands.drop.success.single");
            assert owner.inserts.getFirst().stack().equals(stack("cooked_beef",1));
            owner.clearTrace();
            translation(owner.giveTable(table("diamond_sword","{type:set_damage,damage:0.5f}")),"commands.drop.success.single");
            var sword=owner.inserts.getFirst().stack();
            int max=((NumberValue)ITEMS.effective(sword,Component.MAX_DAMAGE)).value();
            assert ITEMS.effective(sword,Component.DAMAGE).equals(new NumberValue((int)Math.floor(.5f*max)));
            assert PlayContainerPackets.readSlot(owner.sent.getFirst().packet(),ITEMS.stockModelCodec()).stack().equals(sword);
            owner.clearTrace();
            translation(owner.giveTable(table("diamond_sword","{type:enchant_randomly,options:sharpness}")),"commands.drop.success.single");
            var enchanted=owner.inserts.getFirst().stack();
            assert StockEnchantments.level(enchanted,"minecraft:sharpness")==5;
            assert owner.random.bounds.equals(List.of(1,5));
            assert PlayContainerPackets.readSlot(owner.sent.getFirst().packet(),ITEMS.stockModelCodec()).stack().equals(enchanted);
            owner.clearTrace();

            // Named and quoted resource operands resolve the same native table and sequence.
            String name="minecraft:gameplay/cat_morning_gift";
            var beforeSelection=owner.sequences.packed();
            String partial="/loot give Tester loot morning_gift";
            var selected=calcite.command.StockLootTableSuggestions.suggestions(new calcite.wire.PlayCommandSuggestions.Request(83,partial),2,
                    owner.loot::commandLootTableNames).orElseThrow();
            if(!selected.suggestions().equals(List.of(name))||selected.start()+selected.length()!=partial.length()||
                    !owner.sequences.packed().equals(beforeSelection)||!owner.random.bounds.isEmpty()||!owner.sent.isEmpty()||!owner.inserts.isEmpty())
                throw new AssertionError("actual registry lookup mutated loot owner");
            String chosen=partial.substring("/loot give Tester loot ".length(),selected.start())+selected.suggestions().getFirst();
            var independent=stock.withSequences(()->expectedSequences);
            for(String arg:List.of(chosen,"\""+name+"\"","'"+name+"'")){
                var expectedDrop=independent.namedDrops(name,null,()->{throw new AssertionError("wrong bank");});
                owner.giveTable(arg);
                assert owner.inserts.stream().map(Insert::stack).toList().equals(expectedDrop);
                assert owner.random.bounds.isEmpty()&&owner.sequences.packed().equals(expectedSequences.packed());
                owner.clearTrace();
            }

            // Failed syntax or unavailable context cannot consume RNG or partially insert a prior pool.
            var before=owner.sequences.packed();
            for(String invalid:List.of(
                    NATIVE+" trailing",
                    "{pools:[{rolls:2,entries:[{type:item,name:bone}]}],modifier:{type:copy_name,source:block_entity}}",
                    "{pools:[{rolls:1,entries:[{type:item,name:bone,condition:{type:match_tool,predicate:{}}}]}]}",
                    "{pools:[{rolls:1,entries:[{type:item,name:bone,condition:\"minecraft:tool/can_silk_touch\"}]}]}",
                    "{pools:[{rolls:1,entries:[{type:item,name:bone}]}],random_sequence:\"INVALID\"}",
                    "{pools:[{rolls:1,entries:[{type:item,name:bone}]}],modifier:{type:set_damage,damage:{type:unavailable}}}",
                    "{pools:[{rolls:1,entries:[{type:item,name:bone}]}],modifier:{type:furnace_smelt,use_input_count:}]")) {
                var failed=response(owner.giveTable(invalid));
                assert failed.children().containsKey("translate");
                assert owner.inserts.isEmpty()&&owner.sent.isEmpty()&&owner.random.bounds.isEmpty();
                assert warnings.messages.isEmpty()&&owner.sequences.packed().equals(before);
            }
            assert owner.execute("loot give Tester loot "+NATIVE,1,true).isEmpty();
            translation(owner.execute("loot give Nobody loot "+NATIVE,2,true).orElseThrow(),"argument.entity.notfound.player");
            // Native loot_command rolls the table before resolving its
            // syntactically valid but nonexistent destination selector.
            // Warnings are real, yet no inventory receipt is sent.
            assert owner.inserts.isEmpty()&&owner.sent.isEmpty()&&warnings.messages.equals(List.of(expected,expected));
            warnings.messages.clear();
            assert owner.execute("loot give Other loot "+NATIVE,2,false).orElseThrow().isEmpty();
            assert owner.users.get(owner.other.id()).held().equals(stack("bone",2));
            assert owner.sent.stream().allMatch(s->s.player().equals(owner.other.id()));
        }finally{logger.removeHandler(warnings);logger.setUseParentHandlers(prior);}
        System.out.println("inline command: native warning table + actual inventory packets, exact RNG order/sequence state, 7 refusals and permission/recipient isolation");
    }
}
