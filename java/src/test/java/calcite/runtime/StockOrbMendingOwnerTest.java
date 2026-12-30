package calcite.runtime;

import calcite.game.PlayerInventory.Equipment;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayContainerPackets;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockEnchantmentRegistry;
import calcite.wire.StockItemEnchantments.Levels;
import calcite.world.StockItemData;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.*;

public final class StockOrbMendingOwnerTest {
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final StockEnchantmentRegistry ENCHANTS=StockEnchantmentRegistry.builtin();
    private static final int MENDING=ENCHANTS.index("minecraft:mending"),UNBREAKING=ENCHANTS.index("minecraft:unbreaking");
    private static final Equipment[] ORDER=Equipment.values();
    private static final int SELECT=4;
    public static void main(String[] args)throws Exception{
        List<String> reference;
        try(var in=Objects.requireNonNull(StockOrbMendingOwnerTest.class.getResourceAsStream("stock-orb-mending-native.tsv"))){
            reference=new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList();
        }
        var path=Files.createTempDirectory("stock-mending-owner");
        int sameXp=0,noDraw=0;
        try{
            for(int shape=0;shape<8;shape++){
                var owner=new StockPlayInventoryOwner(null,SELECT,()->true);scene(owner,shape);
                var original=StockPlayerSlots.write(new CompoundTag(Map.of("DataVersion",new IntTag(calcite.wire.MinecraftProtocol.DATA_VERSION))),owner.inventory(),SELECT);
                var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
                var id=new UUID(1234,shape+1);
                for(long seed:new long[]{0,1,22,333,1000,-1,987654321,31415})
                    for(int xp:new int[]{1,2,3,5,17,100,32767}){
                        boolean physical=seed==0&&xp==17;
                        var from=original;
                        if(physical){
                            var store=new PlayerSaveFiles(path,Clock.systemUTC());
                            store.save(id,original);
                            from=store.load(id).orElseThrow().data();
                        }
                        var live=new StockPlayInventoryOwner(from,SELECT,()->true);
                        var before=live.inventory().snapshot(SELECT);long epoch=live.inventory().handEpoch();
                        var rng=new Random(seed);
                        var result=live.repairExperience(xp,rng);
                        if(xp==result.remaining()&&result.changed())sameXp++;
                        check(live.inventory().handEpoch()==epoch,"mending replaced mainhand identity");
                        check(result.changed()!=before.equals(live.inventory().snapshot(SELECT)),"changed receipt");
                        out.writeInt(result.remaining());out.writeInt(result.changed()?1:0);
                        for(var slot:ORDER)emit(out,slot==Equipment.MAINHAND?live.held():live.inventory().worn(slot));
                        int next=rng.nextInt();out.writeInt(next);
                        if(!result.changed()){
                            check(next==new Random(seed).nextInt(),"no damaged candidate consumed draw");
                            noDraw++;
                        }else{
                            var packet=PlayContainerPackets.readContent(live.contentPacket(),ITEMS.stockMapCodec());
                            check(packet.slots().get(36+SELECT)==null?live.held()==null:packet.slots().get(36+SELECT).equals(live.held()),
                                    "ordinary inventory wire hand");
                        }
                        if(physical){
                            var saved=StockPlayerSlots.write(from,live.inventory(),SELECT);
                            var files=new PlayerSaveFiles(path,Clock.systemUTC());files.save(id,saved);
                            var cold=new StockPlayInventoryOwner(files.load(id).orElseThrow().data(),SELECT,()->true);
                            check(cold.inventory().snapshot(SELECT).equals(live.inventory().snapshot(SELECT)),"physical cold equipment");
                        }
                    }
                String actual=shape+"\t56\t"+bytes.size()+"\t"+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
                check(actual.equals(reference.get(shape)),"native mending "+actual+" expected="+reference.get(shape));
            }
            check(sameXp>0&&noDraw>0,"repair receipt and no-candidate controls");
            System.out.println("448 native stock mending outcomes, post-draw words, eight physical cold player saves; changed-without-debit="+sameXp+", no-draw="+noDraw);
        }finally{try(var files=Files.walk(path)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static void set(StockPlayInventoryOwner owner,int slot,String name,int damage,int mend,boolean unbreakable,boolean unbreaking){
        var patch=new ArrayList<Change>();var levels=new LinkedHashMap<Integer,Integer>();
        if(damage>0)patch.add(new Change(Component.DAMAGE,new NumberValue(damage)));
        if(unbreakable)patch.add(new Change(Component.UNBREAKABLE,UnitValue.INSTANCE));
        if(mend>0)levels.put(MENDING,mend);
        if(unbreaking)levels.put(UNBREAKING,3);
        if(levels.size()==1){var entry=levels.entrySet().iterator().next();patch.add(new Change(Component.ENCHANTMENTS,new EnchantmentValue(entry.getKey(),entry.getValue())));}
        else if(!levels.isEmpty())patch.add(new Change(Component.ENCHANTMENTS,new Levels(levels)));
        var item=new Stack(StockItemData.id("minecraft:"+name),1,patch);
        if(slot==0)owner.inventory().setMenuSlot(36+SELECT,item);else owner.inventory().setWorn(ORDER[slot],item);
    }
    private static void scene(StockPlayInventoryOwner o,int shape){
        switch(shape){
            case 0->{set(o,0,"diamond_hoe",0,1,false,false);set(o,2,"iron_boots",4,0,false,false);}
            case 1->set(o,0,"diamond_hoe",1,1,false,true);
            case 2->set(o,1,"diamond_sword",99,1,false,false);
            case 3->{
                set(o,0,"diamond_hoe",1,1,false,true);set(o,1,"diamond_sword",7,1,false,false);
                set(o,2,"iron_boots",3,1,false,false);set(o,3,"iron_leggings",20,1,false,true);
                set(o,4,"diamond_chestplate",130,1,true,false);set(o,5,"golden_helmet",1,1,false,false);
            }
            case 4->{set(o,1,"diamond_sword",8,1,true,false);set(o,3,"iron_leggings",4,0,false,false);set(o,4,"book",0,1,false,false);}
            case 5->{set(o,6,"iron_chestplate",5,1,false,false);set(o,7,"wooden_axe",6,1,false,false);set(o,0,"diamond_hoe",2,1,false,false);}
            case 6->set(o,0,"diamond_hoe",37,3,false,true);
            case 7->{
                set(o,0,"diamond_hoe",19,1,false,true);set(o,1,"diamond_sword",13,1,false,true);
                set(o,2,"iron_boots",7,1,false,false);set(o,3,"iron_leggings",11,1,false,false);
                set(o,4,"diamond_chestplate",5,1,false,false);set(o,5,"golden_helmet",3,1,false,false);
            }
        }
    }
    private static void emit(DataOutputStream out,Stack value)throws Exception{
        out.writeInt(value==null?0:1);
        if(value==null)return;
        byte[] name=StockItemData.name(value.item()).getBytes(StandardCharsets.UTF_8);
        check(name.length<128,"expected short stock name");out.writeByte(name.length);out.write(name);
        out.writeInt(ITEMS.effective(value,Component.DAMAGE) instanceof NumberValue d?d.value():-1);
        out.writeInt(value.patch().stream().anyMatch(c->c.component()==Component.DAMAGE)?1:0);
        out.writeInt(value.patch().stream().anyMatch(c->c.component()==Component.UNBREAKABLE)?1:0);
        out.writeInt(StockEnchantments.level(value,"minecraft:mending"));
        out.writeInt(StockEnchantments.level(value,"minecraft:unbreaking"));
    }
    private static void check(boolean good,String label){if(!good)throw new AssertionError(label);}
}
