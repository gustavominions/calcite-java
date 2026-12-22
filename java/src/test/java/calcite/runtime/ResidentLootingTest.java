package calcite.runtime;

import calcite.game.*;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;

public final class ResidentLootingTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    // This resident's first roll is .99998, above .98 without Looting.
    private static final UUID MOB=new UUID(0,5189),PLAYER=new UUID(1,2);
    private static final Vec3 AIM=new Vec3(4,0,3),AT=new Vec3(4,65,9),ZERO=new Vec3(0,0,0);
    static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static Stack held(int level){
        if(level==0)return null;
        return new Stack(StockItemData.id("minecraft:diamond_sword"),1,List.of(new Change(Component.ENCHANTMENTS,
                new EnchantmentValue(StockEnchantmentRegistry.builtin().index("minecraft:looting"),level))));
    }
    private static void vectors()throws Exception{
        int n=0;
        try(var in=Objects.requireNonNull(ResidentLootingTest.class.getResourceAsStream("resident-looting-26.4.1.tsv"))){
            for(var row:new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList()){
                if(row.startsWith("#"))continue;var v=row.split(" ");
                var main=v[1].equals("0")?held(Integer.parseInt(v[0])):null;
                int lv=v[2].equals("1")?LiveCombatEnchantments.level(main,"looting"):0;
                float chance=ResidentDeathEquipment.adjustedChance(Float.intBitsToFloat(Integer.parseInt(v[3])),lv);
                eq(Float.floatToRawIntBits(chance),Integer.parseInt(v[4]));n++;
            }
        }eq(n,252);
    }
    enum Hit{MELEE,SNOWBALL,FIREBALL,FALL}
    private static void actual(Path dir,TicketedStockLevel level,Hit hit,int enchant,float base,boolean present,boolean drops,boolean expect)throws Exception{
        int helm=StockItemData.id("minecraft:diamond_helmet");
        var gear=new Stack(helm,1,List.of(new Change(Component.DAMAGE,new NumberValue(1))));
        var locked=new Stack(StockItemData.id("minecraft:iron_helmet"),1,List.of());
        var fields=new HashMap<String,Tag>();fields.put("id",new StringTag(hit==Hit.SNOWBALL?"minecraft:blaze":"minecraft:zombie"));
        fields.put("UUID",LiveItemEntities.uuidTag(MOB));fields.put("Pos",new IntArrayTag(new int[]{8,65,8}));
        fields.put("NoAI",new ByteTag((byte)1));fields.put("Health",new FloatTag(1));
        fields.put("equipment",new CompoundTag(Map.of("head",StockItemData.toSavedPlay(gear),"offhand",StockItemData.toSavedPlay(locked))));
        fields.put("drop_chances",new CompoundTag(Map.of("head",new FloatTag(base),"offhand",new FloatTag(0))));
        fields.put("last_hurt_by_player",LiveItemEntities.uuidTag(PLAYER));fields.put("last_hurt_by_player_memory_time",new IntTag(75));
        var store=new ItemEntityAnvil(dir);store.initializeIfAbsent(COL,List.of(new CompoundTag(fields)),0,()->{});
        var owner=ResidentWaterFallTest.residents(level,store,drops);var t=owner.mobTarget(owner.mobViews().getFirst().entity()).orElseThrow();
        var hand=new AtomicReference<Stack>(held(enchant==0?100:0));var reads=new AtomicInteger();
        var s=new Snapshot(new Physics(AT,ZERO,true,false,false,false,null,false),new Angles(0,0),Profile.SURVIVAL,AT,AT,ZERO,0,0,0,false,0,true,false);
        owner.followSnowballs(PLAYER,81,s,-1,StockItemData.id("minecraft:diamond_sword"),ResidentHostileSight.PLAIN,
                ()->{reads.incrementAndGet();return hand.get();});
        if(!present)owner.forgetPlayer(81);
        // The held slot changes after the shooter was listed, but before collision.
        hand.set(held(enchant));
        switch(hit){
            case MELEE->Objects.requireNonNull(owner.prepareMobStrike(t,10,AT,present?PLAYER:null,hand.get())).run();
            case SNOWBALL->owner.snowballHit(t.entity(),AIM,PLAYER);
            case FIREBALL->owner.smallFireballHit(t.entity(),AIM,PLAYER);
            case FALL->owner.mobLanded(t,10);
        }
        eq(reads.get(),(hit==Hit.FIREBALL||hit==Hit.SNOWBALL)&&drops&&present?1:0);
        owner.flush(1,()->{});var reopened=ResidentWaterFallTest.residents(level,new ItemEntityAnvil(dir),drops);
        var mob=reopened.mobViews().getFirst();eq(mob.health(),0F);
        eq(mob.equipment().stream().anyMatch(slot->slot.stack().item()==helm),!expect);
        eq(mob.equipment().stream().anyMatch(slot->slot.stack().item()==locked.item()),true);
        var helmets=reopened.views().stream().filter(item->item.stack().item()==helm).toList();eq(helmets.size(),expect?1:0);
        if(expect){int wear=((NumberValue)ScalarItemStacks.builtin().effective(helmets.getFirst().stack(),Component.DAMAGE)).value();
            eq(base>1?wear==1:wear>1,true);}
        eq(!reopened.orbViews().isEmpty(),drops); // old player credit still earns experience, not the attacker's Looting
    }
    public static void main(String[] args)throws Exception{
        vectors();var dir=Files.createTempDirectory("resident-looting");
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);int n=0;
            for(var hit:Hit.values()){
                boolean source=hit!=Hit.FALL;
                actual(dir.resolve("case"+n++),level,hit,100,.01F,true,true,source);
                actual(dir.resolve("case"+n++),level,hit,3,.98F,true,true,source);
                actual(dir.resolve("case"+n++),level,hit,0,.98F,true,true,false);
                actual(dir.resolve("case"+n++),level,hit,100,.01F,false,true,false);
                actual(dir.resolve("case"+n++),level,hit,100,.01F,true,false,false);
                actual(dir.resolve("case"+n++),level,hit,100,0,true,true,false);
                actual(dir.resolve("case"+n++),level,hit,100,2,true,true,true);
            }
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
