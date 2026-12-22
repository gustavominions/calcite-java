package calcite.runtime;

import calcite.game.*;
import calcite.game.PlayerInventory.Equipment;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayEquipmentPackets.Slot;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class ResidentDeathEquipmentTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID VICTIM=new UUID(1,9),PLAYER=new UUID(5,6);
    private static final int SWORD=StockItemData.id("minecraft:wooden_sword"),STONE=StockItemData.id("minecraft:stone");
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static List<Slot> gear(){
        var out=new ArrayList<Slot>();
        for(var slot:Equipment.values()){
            int n=slot.ordinal();var changes=new ArrayList<Change>();
            if(n<=4){changes.add(new Change(Component.MAX_DAMAGE,new NumberValue(40)));changes.add(new Change(Component.DAMAGE,new NumberValue(7)));}
            if(n==3)changes.add(new Change(Component.UNBREAKABLE,UnitValue.INSTANCE));
            if(n==4)changes.add(new Change(Component.ENCHANTMENTS,new EnchantmentValue(StockEnchantmentRegistry.builtin().index("minecraft:vanishing_curse"),1)));
            out.add(new Slot(slot,new Stack(n<=4?SWORD:STONE,1,changes)));
        }
        return List.copyOf(out);
    }
    private static CompoundTag chances(int variant){
        var f=new HashMap<String,Tag>();float[] base={0,.5F,2,1,2,.75F,1,0};
        if(variant<2)for(var slot:Equipment.values())f.put(slot.saveKey(),new FloatTag(variant==1?1:base[slot.ordinal()]));
        return new CompoundTag(f);
    }
    private static void vectors()throws Exception{
        var items=ScalarItemStacks.builtin();int count=0;
        try(var in=Objects.requireNonNull(ResidentDeathEquipmentTest.class.getResourceAsStream("resident-equipment-death-26.4.1.tsv"))){
            for(var row:new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList()){
                if(row.startsWith("#"))continue;var v=row.split(" ");
                int who=Integer.parseInt(v[0]);var r=ResidentDeathEquipment.roll(gear(),chances(Integer.parseInt(v[2])),
                        who==0?"minecraft:cow":who==3?"minecraft:blaze":"minecraft:zombie",who==2,false,v[1].equals("1"),
                        new WorldgenRandom.Legacy(Long.parseLong(v[3])).rawSeed(),new WorldgenRandom.Legacy(Long.parseLong(v[3])));
                int mask=0,i=7;for(var drop:r.dropped()){
                    mask|=1<<drop.kind().ordinal();
                    int wear=items.effective(drop.stack(),Component.DAMAGE) instanceof NumberValue n?n.value():-1;
                    eq(wear,Integer.parseInt(v[i++]));
                }
                eq(mask,Integer.parseInt(v[4]));eq(i,v.length);eq(r.reward(),Integer.parseInt(v[5]));eq(r.random().rawSeed(),Long.parseLong(v[6]));count++;
            }
        }eq(count,192);
        eq(ResidentDeathEquipment.chance(new CompoundTag(Map.of("head",new FloatTag(-1))),Equipment.HEAD),.085F);
        eq(ResidentDeathEquipment.chance(new CompoundTag(Map.of("head",new StringTag("2"))),Equipment.HEAD),.085F);
    }
    private static void actual(Path dir,TicketedStockLevel level,PinnedVanillaRegistrySnapshot snapshot,boolean credited,boolean gamerule,boolean baby,boolean cow)throws Exception{
        var gear=new HashMap<String,Tag>();var savedGear=gear();
        // Main hand guaranteed, shield never drops, a cursed chest never drops (even at chance 2).
        var original=savedGear.getFirst().stack();gear.put("mainhand",StockItemData.toSavedPlay(original));
        gear.put("offhand",StockItemData.toSavedPlay(new Stack(STONE,1,List.of())));
        gear.put("chest",StockItemData.toSavedPlay(savedGear.get(4).stack()));
        var chances=new CompoundTag(Map.of("mainhand",new FloatTag(2),"offhand",new FloatTag(0),"chest",new FloatTag(2)));
        var fields=new HashMap<String,Tag>();
        fields.put("id",new StringTag(cow?"minecraft:cow":"minecraft:zombie"));fields.put("UUID",LiveItemEntities.uuidTag(VICTIM));
        fields.put("Pos",new IntArrayTag(new int[]{8,65,8}));fields.put("Health",new FloatTag(2));fields.put("NoAI",new ByteTag((byte)1));
        if(baby){if(cow)fields.put("Age",new IntTag(-50));else fields.put("IsBaby",new ByteTag((byte)1));}
        fields.put("equipment",new CompoundTag(gear));fields.put("drop_chances",chances);
        var store=new ItemEntityAnvil(dir);store.initializeIfAbsent(COL,List.of(new CompoundTag(fields)),0,()->{});
        var owner=ResidentWaterFallTest.residents(level,store,gamerule);var t=owner.mobTarget(owner.mobViews().getFirst().entity()).orElseThrow();
        var viewer=new LiveResidentMobTracker(snapshot);var at=t.position();
        eq(viewer.refresh(owner.mobViews(),List.of(),at,c->true).stream().anyMatch(b->Arrays.equals(b,equip(t.entity(),owner.mobViews().getFirst().equipment()))),true);
        var one=Objects.requireNonNull(owner.prepareMobStrike(t,20,new Vec3(4,65,4),credited?PLAYER:null));
        owner.flush(0,()->{});eq(owner.views().size(),0);eq(owner.mobViews().getFirst().equipment().size(),3);
        // Discard the first reservation. A second one must not consume the first one's equipment or reward.
        var two=Objects.requireNonNull(owner.prepareMobStrike(t,20,new Vec3(4,65,4),credited?PLAYER:null));two.run();
        var update=viewer.refresh(owner.mobViews(),List.of(),at,c->true);
        boolean drops=gamerule&&(!cow||!baby);
        eq(update.stream().anyMatch(b->Arrays.equals(b,equip(t.entity(),List.of(new Slot(Equipment.MAINHAND,null))))),drops);
        eq(viewer.refresh(owner.mobViews(),List.of(),at,c->true).isEmpty(),true);owner.flush(1,()->{});
        var reopened=ResidentWaterFallTest.residents(level,new ItemEntityAnvil(dir),gamerule);
        eq(reopened.mobViews().getFirst().equipment().size(),drops?2:3);eq(reopened.mobViews().getFirst().health(),0F);
        var corpse=store.read(COL).entities().stream().filter(e->VICTIM.equals(EntityUuids.read(e.children().get("UUID")))).findFirst().orElseThrow();
        var kept=((CompoundTag)corpse.children().get("equipment")).children();
        eq(kept.containsKey("mainhand"),!drops);eq(kept.containsKey("offhand")&&kept.containsKey("chest"),true);
        for(var drop:reopened.views())eq(drop.position(),at);
        var weapons=reopened.views().stream().filter(v->v.stack().item()==SWORD).toList();eq(weapons.size(),drops?1:0);
        if(drops)eq(ScalarItemStacks.builtin().effective(weapons.getFirst().stack(),Component.DAMAGE),new NumberValue(7));
        int xp=0;
        for(var row:store.read(COL).entities())if(new StringTag("minecraft:experience_orb").equals(row.children().get("id"))){
            var f=row.children();xp+=((ShortTag)f.get("Value")).value()*(f.get("Count") instanceof IntTag n?n.value():1);
        }
        if(credited&&drops&&!cow){int base=baby?12:5;eq(xp>=base+1&&xp<=base+3,true);}
        else if(credited&&drops)eq(xp>=1&&xp<=3,true);else eq(xp,0);
        try{one.run();throw new AssertionError("stale reservation");}catch(IllegalStateException expected){}
    }
    private static byte[] equip(int id,List<Slot> slots){try{return PlayEquipmentPackets.write(id,slots);}catch(Exception e){throw new AssertionError(e);}}
    public static void main(String[] args)throws Exception{
        vectors();var dir=Files.createTempDirectory("resident-death-gear");var registry=PinnedVanillaRegistrySnapshot.load(Path.of(args[0]));
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            for(boolean human:List.of(false,true))for(boolean drops:List.of(false,true))for(boolean baby:List.of(false,true))for(boolean cow:List.of(false,true))
                actual(dir.resolve("case"+human+drops+baby+cow),level,registry,human,drops,baby,cow);
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
