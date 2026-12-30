package calcite.runtime;

import calcite.game.PlayerInventory;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockEnchantmentRegistry;
import calcite.world.StockItemData;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** All existing ordinary wear and Mending owners, not a synthetic ledger
 * feed. Exact native net rows and real cold physical inventory images. */
public final class StockWearNoticeOwnerTest {
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final StockEnchantmentRegistry ENCHANTS=StockEnchantmentRegistry.builtin();
    private static final int MENDING=ENCHANTS.index("minecraft:mending"),UNBREAKING=ENCHANTS.index("minecraft:unbreaking");
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
    private static Stack made(String item,int damage,int mend,int unbreaking){
        var parts=new ArrayList<Change>();
        if(damage>0)parts.add(new Change(Component.DAMAGE,new NumberValue(damage)));
        if(mend>0)parts.add(new Change(Component.ENCHANTMENTS,new EnchantmentValue(MENDING,mend)));
        if(unbreaking>0)parts.add(new Change(Component.ENCHANTMENTS,new EnchantmentValue(UNBREAKING,unbreaking)));
        return new Stack(StockItemData.id("minecraft:"+item),1,parts);
    }
    private static Stack made(String item,int damage){return made(item,damage,0,0);}
    private static int max(String item){return ((NumberValue)ITEMS.effective(made(item,0),Component.MAX_DAMAGE)).value();}
    private static void hand(StockPlayInventoryOwner owner,String item,int damage){owner.inventory().setMenuSlot(36,made(item,damage));}
    private static void wear(StockPlayInventoryOwner owner,int amount){check(owner.wearInHand(0,owner.held(),amount),"actual wear refused");}
    private static String encoded(List<PreparedCohortService.StockWear> changes)throws Exception{
        if(changes.isEmpty())return "-";
        var rows=new ArrayList<Tag>();
        for(var change:changes){
            var entry=new HashMap<String,Tag>();
            entry.put("slot",new IntTag(change.slot()));entry.put("item",StockItemData.toSavedPlay(change.item()));
            entry.put("max",new IntTag(change.max()));entry.put("left",new IntTag(change.left()));
            rows.add(new CompoundTag(entry));
        }
        return HexFormat.of().formatHex(NbtCodec.writeNetwork(new ListTag(10,rows)));
    }
    private static void physical(StockPlayInventoryOwner owner,PlayerSaveFiles files,UUID id)throws Exception{
        var base=new CompoundTag(Map.of("DataVersion",new IntTag(calcite.wire.MinecraftProtocol.DATA_VERSION)));
        var written=StockPlayerSlots.write(base,owner.inventory(),owner.selected());
        files.save(id,written);
        var restored=StockPlayerSlots.restore(files.load(id).orElseThrow().data());
        // Native same_stack ignores component patch transport ordering.
        // Compare the canonical actual cold save bytes, not Java list order.
        var again=StockPlayerSlots.write(base,restored,owner.selected());
        check(Arrays.equals(NbtCodec.writeNetwork(written),NbtCodec.writeNetwork(again)),"exact cold stock bytes");
        for(int slot=5;slot<=45;slot++)eq(StockItemData.toSavedPlay(owner.inventory().menuSlot(slot)),
                StockItemData.toSavedPlay(restored.menuSlot(slot)));
    }
    public static void main(String[] args)throws Exception{
        var reference=new LinkedHashMap<String,String>();
        try(var in=Objects.requireNonNull(StockWearNoticeOwnerTest.class.getResourceAsStream("stock-wear-notice-native.tsv"))){
            for(String line:new String(in.readAllBytes(),StandardCharsets.UTF_8).split("\n")){
                var fields=line.split("\t");if(!fields[0].equals("tcp-a"))reference.put(fields[0],fields[1]);
            }
        }
        var temp=Files.createTempDirectory("stock-wear-notice-owner");int cases=0,reported=0,rows=0;
        try{
            var files=new PlayerSaveFiles(temp.resolve("players"),Clock.systemUTC());
            for(var ref:reference.entrySet()){
                var owner=new StockPlayInventoryOwner(null,0,()->true);var listening=new AtomicBoolean(true);
                owner.bindWearObserver(listening::get);
                var rng=new StockLevelRandom(0);owner.bindDamageRandom(()->rng);
                switch(ref.getKey()){
                    case "same-slot"->{hand(owner,"diamond_pickaxe",5);wear(owner,1);wear(owner,3);}
                    case "full-repair","even-repair","partial-repair"->{
                        owner.inventory().setMenuSlot(36,made("diamond_pickaxe",10,1,0));
                        int amount=ref.getKey().equals("full-repair")?1:ref.getKey().equals("even-repair")?2:4;
                        wear(owner,amount);var result=owner.repairExperience(ref.getKey().equals("full-repair")?2:1,new Random(0));
                        check(result.changed(),"real Mending did not commit");
                    }
                    case "repair-only"->{
                        owner.inventory().setMenuSlot(36,made("diamond_pickaxe",10,1,0));
                        check(owner.repairExperience(1,new Random(0)).changed(),"repair-only actual owner");
                    }
                    case "armor"->{
                        owner.inventory().setMenuSlot(8,made("diamond_boots",4));
                        owner.inventory().setMenuSlot(7,made("diamond_leggings",3));
                        owner.inventory().setMenuSlot(6,made("diamond_chestplate",2));
                        owner.inventory().setMenuSlot(5,made("diamond_helmet",1));
                        owner.armorDamage(8,false);eq(List.of(),owner.flushWear()); // detached preview
                        owner.armorDamage(8,true);
                    }
                    case "replacement"->{
                        owner.inventory().setMenuSlot(8,made("leather_boots",max("leather_boots")-1));
                        owner.armorDamage(4,true);eq(null,owner.inventory().menuSlot(8));
                        owner.inventory().setMenuSlot(8,made("diamond_boots",2));owner.armorDamage(8,true);
                    }
                    case "tcp-b"->{hand(owner,"stone_axe",max("stone_axe")-1);wear(owner,1);eq(null,owner.held());}
                    case "break"->{hand(owner,"diamond_pickaxe",max("diamond_pickaxe")-1);wear(owner,2);eq(null,owner.held());}
                    case "offhand"->{
                        owner.inventory().setMenuSlot(45,made("diamond_axe",3));
                        check(owner.wearInHand(1,owner.inventory().menuSlot(45),1),"actual offhand wear");
                    }
                    case "glider"->{
                        owner.inventory().setMenuSlot(6,made("elytra",5));
                        check(owner.wearStockGlider(owner.stockGlider()),"actual chest glider wear");
                    }
                    case "unrelated-repair"->{
                        hand(owner,"iron_axe",2);wear(owner,1);
                        owner.inventory().setMenuSlot(36,made("diamond_hoe",10,1,0));
                        check(owner.repairExperience(1,new Random(0)).changed(),"unrelated replacement mended");
                    }
                    case "unbreaking-seed"->{
                        owner.inventory().setMenuSlot(36,made("diamond_pickaxe",1,0,3));
                        owner.wearInHand(0,owner.held(),1);
                    }
                    case "listener-off"->{
                        hand(owner,"diamond_pickaxe",1);wear(owner,1);
                        listening.set(false);
                    }
                    default->throw new AssertionError("unknown native case "+ref.getKey());
                }
                var actual=owner.flushWear();
                eq(ref.getValue(),encoded(actual));if(!actual.isEmpty()){reported++;rows+=actual.size();}
                listening.set(true);eq(List.of(),owner.flushWear());
                physical(owner,files,new UUID(71,++cases));
            }
            eq(14,cases);
            System.out.println(cases+" native stock net-wear cohorts; "+reported+" events / "+rows+" rows; every actual owner and cold physical inventory exact");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
