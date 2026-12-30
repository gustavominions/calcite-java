package calcite.runtime;

import calcite.game.PlayerInventory.Equipment;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayContainerPackets;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockEnchantmentRegistry;
import calcite.world.StockItemData;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.*;

public final class StockPlayerDurabilityOwnerTest {
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final int UNBREAKING=StockEnchantmentRegistry.builtin().index("minecraft:unbreaking");
    private static final long[] SEEDS={0,1,22,333,1000,-1,987654321,31415};
    private static final String[] ITEMS_TO_WEAR={"diamond_pickaxe","iron_chestplate","elytra","turtle_helmet","leather_boots","shield","netherite_helmet","wooden_hoe"};
    private static final Equipment[] ARMOR={Equipment.FEET,Equipment.LEGS,Equipment.CHEST,Equipment.HEAD};
    public static void main(String[] args)throws Exception{
        List<String> ref;
        try(var in=Objects.requireNonNull(StockPlayerDurabilityOwnerTest.class.getResourceAsStream("stock-player-durability-native.tsv"))){
            ref=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var bits=new ByteArrayOutputStream();var membership=new DataOutputStream(bits);int armorCount=0;
        for(int id=0;id<ITEMS.itemCount();id++){
            boolean armor=StockEnchantments.armorItem(id);membership.writeInt(armor?1:0);if(armor)armorCount++;
        }
        check(ref.getFirst().equals("armor_tag\t"+ITEMS.itemCount()+"\t"+armorCount+"\t"+digest(bits)),"native armor tag");
        Path path=Files.createTempDirectory("stock-wear-owner");int physical=0,retired=0,zeroWear=0;
        try{
            for(int item=0;item<ITEMS_TO_WEAR.length;item++){
                String name=ITEMS_TO_WEAR[item];var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
                for(int lv:new int[]{0,1,2,3,255})for(int amount:new int[]{1,2,7,32,128,129,512,4096})for(long seed:SEEDS){
                    var stack=made(name,1,lv,false);int hand=(seed&1)==0?0:1,slot=hand==0?36:45;
                    var direct=new StockLevelRandom(seed);
                    int change=StockEnchantments.wear(stack,amount,direct);
                    var rng=new StockLevelRandom(seed);var owner=new StockPlayInventoryOwner(null,0,()->true);
                    owner.inventory().setMenuSlot(slot,stack);
                    boolean save=lv==3&&amount==129&&seed==333;
                    var uuid=new UUID(900,item+1);
                    if(save)owner=cold(path,uuid,owner);
                    owner.bindDamageRandom(()->rng);
                    long epoch=owner.inventory().handEpoch();
                    var observed=owner.inventory().menuSlot(slot);
                    boolean changed=owner.wearInHand(hand,observed,amount);
                    var left=owner.inventory().menuSlot(slot);
                    check(changed==(change!=0),"same actual wear decision "+name+"/"+lv+"/"+amount+"/"+seed+" change="+change+" actual="+changed);
                    check(hand!=0||left==null||owner.inventory().handEpoch()==epoch,"same-hand retag replaced authority");
                    if(left==null)retired++;
                    if(change==0){check(left.equals(observed),"zero damage changed stack");zeroWear++;}
                    out.writeInt(change);emit(out,left);
                    int next=rng.nextInt();check(direct.nextInt()==next,"actual level draw order");out.writeInt(next);
                    if(save){
                        var cold=cold(path,uuid,owner);physical++;
                        check(cold.inventory().snapshot(0).equals(owner.inventory().snapshot(0)),"physical cold hand outcome");
                        var packet=PlayContainerPackets.readContent(owner.contentPacket(),ITEMS.stockMapCodec());
                        check(Objects.equals(packet.slots().get(slot),left),"actual inventory packet");
                    }
                }
                compare(ref,item+1,name,320,bytes);
            }
            for(int shape=0;shape<4;shape++){
                var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
                for(long seed:SEEDS)for(int wear:new int[]{1,2,5,128,129,512}){
                    var owner=new StockPlayInventoryOwner(null,0,()->true);var gear=gear(shape);
                    for(int i=0;i<4;i++)owner.inventory().setWorn(ARMOR[i],gear[i]);
                    boolean save=seed==333&&wear==5;var uuid=new UUID(901,shape+1);
                    if(save)owner=cold(path,uuid,owner);
                    var rng=new StockLevelRandom(seed);owner.bindDamageRandom(()->rng);
                    var source=shape==2?LiveCombatEnchantments.Source.FIREBALL:LiveCombatEnchantments.Source.MELEE;
                    var before=owner.inventory().snapshot(0);var initial=rng.snapshot();
                    owner.armorDamage(wear*4F,false,source);
                    check(before.equals(owner.inventory().snapshot(0))&&initial.equals(rng.snapshot()),"preview drew or mutated");
                    owner.armorDamage(wear*4F,true,source);
                    for(var slot:ARMOR)emit(out,owner.inventory().worn(slot));
                    out.writeInt(rng.nextInt());
                    if(save){var cold=cold(path,uuid,owner);physical++;check(cold.inventory().snapshot(0).equals(owner.inventory().snapshot(0)),"physical cold armor outcome");}
                }
                compare(ref,9+shape,"armor:"+shape,48,bytes);
            }
            // Explicitly refused non-damageable, unmatched observation and
            // unbreakable hand never ask for or consume the level stream.
            var owner=new StockPlayInventoryOwner(null,0,()->true);
            owner.bindDamageRandom(()->{throw new AssertionError("refused hand borrowed level RNG");});
            var no=made("diamond_pickaxe",1,3,true);owner.inventory().setMenuSlot(36,no);
            check(!owner.wearInHand(0,no,3),"unbreakable hand");
            check(!owner.wearInHand(0,made("iron_pickaxe",1,3,false),3),"foreign held observation");
            var plain=made("stick",0,3,false);owner.inventory().setMenuSlot(36,plain);
            check(!owner.wearInHand(0,plain,1),"non-damageable hand");
            System.out.println("2560 native stock hand cases + 192 complete armor hits, "+physical+
                    " physical cold player saves, "+retired+" broken items, "+zeroWear+" no-wear outcomes, full pinned armor tag");
        }finally{try(var files=Files.walk(path)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static Stack made(String name,int damage,int lv,boolean unbreak){
        var patch=new ArrayList<Change>();if(damage>0)patch.add(new Change(Component.DAMAGE,new NumberValue(damage)));
        if(unbreak)patch.add(new Change(Component.UNBREAKABLE,UnitValue.INSTANCE));
        if(lv>0)patch.add(new Change(Component.ENCHANTMENTS,new EnchantmentValue(UNBREAKING,lv)));
        return new Stack(StockItemData.id("minecraft:"+name),1,patch);
    }
    private static Stack[] gear(int shape){
        return switch(shape){
            case 0->new Stack[]{made("iron_boots",185,1,false),made("iron_leggings",210,2,false),made("diamond_chestplate",527,3,false),made("golden_helmet",1,3,false)};
            case 1->new Stack[]{made("iron_boots",1,1,false),made("netherite_leggings",1,2,false),made("elytra",1,3,false),made("turtle_helmet",1,1,false)};
            case 2->new Stack[]{made("netherite_boots",1,3,false),made("netherite_leggings",1,3,false),made("diamond_chestplate",1,3,false),made("netherite_helmet",1,3,false)};
            default->new Stack[]{made("iron_boots",1,3,true),made("iron_leggings",1,3,true),made("diamond_chestplate",1,3,true),made("iron_helmet",1,3,true)};
        };
    }
    private static StockPlayInventoryOwner cold(Path path,UUID id,StockPlayInventoryOwner owner)throws Exception{
        var data=StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION))),owner.inventory(),0);
        new PlayerSaveFiles(path,Clock.systemUTC()).save(id,data);
        return new StockPlayInventoryOwner(new PlayerSaveFiles(path,Clock.systemUTC()).load(id).orElseThrow().data(),0,()->true);
    }
    private static void emit(DataOutputStream out,Stack stack)throws Exception{
        out.writeInt(stack==null?0:1);if(stack==null)return;
        byte[] id=StockItemData.name(stack.item()).getBytes(StandardCharsets.UTF_8);
        check(id.length<128,"stock short id");out.writeByte(id.length);out.write(id);
        out.writeInt(ITEMS.effective(stack,Component.DAMAGE) instanceof NumberValue d?d.value():-1);
        out.writeInt(stack.patch().stream().anyMatch(c->c.component()==Component.DAMAGE)?1:0);
    }
    private static String digest(ByteArrayOutputStream bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));}
    private static void compare(List<String> reference,int n,String name,int rows,ByteArrayOutputStream bytes)throws Exception{
        String actual=name+"\t"+rows+"\t"+bytes.size()+"\t"+digest(bytes);
        check(actual.equals(reference.get(n)),"native differential "+actual+" expected "+reference.get(n));
    }
    private static void check(boolean pass,String label){if(!pass)throw new AssertionError(label);}
}
