package calcite.runtime;

import calcite.game.*;
import calcite.game.MobEffects.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public final class ResidentDamageOverTimeTest {
    private static final ChunkPos COL=new ChunkPos(0,0);private static final UUID MOB=new UUID(1,6);
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static Tag effect(Kind k,int time,int amp){return new Active(k,time,amp).saved();}
    private static List<Tag> effects(int mode){
        return switch(mode){
            case 0->List.of(effect(Kind.POISON,50,0));case 1->List.of(effect(Kind.WITHER,40,0));
            case 2->List.of(effect(Kind.POISON,-1,1),effect(Kind.WITHER,-1,2));
            case 3->List.of(effect(Kind.RESISTANCE,1,4),effect(Kind.WITHER,40,0));
            case 4->List.of(effect(Kind.WITHER,40,0),effect(Kind.RESISTANCE,1,4));
            case 5->List.of(effect(Kind.WITHER,6,6),effect(Kind.POISON,12,5));
            case 6->List.of(effect(Kind.POISON,5,31),effect(Kind.RESISTANCE,5,1));
            case 7->List.of(effect(Kind.WITHER,-1,0));default->throw new AssertionError(mode);
        };
    }
    private static Map<String,Tag> row(String name,float health,List<Tag> active){
        var f=new HashMap<String,Tag>();f.put("id",new StringTag("minecraft:"+name));f.put("UUID",LiveItemEntities.uuidTag(MOB));
        f.put("Health",new FloatTag(health));f.put("NoAI",new ByteTag((byte)1));f.put("PersistenceRequired",new ByteTag((byte)1));
        f.put("Pos",new IntArrayTag(new int[]{8,65,8}));f.put("active_effects",new ListTag(10,active));return f;
    }
    private static int duration(Map<String,Tag> f,Kind k){
        return MobEffects.readAll(f.get("active_effects")).stream().filter(e->e.kind()==k).mapToInt(Active::duration).findFirst().orElse(-2);
    }
    private static void vectors(Path dir,TicketedStockLevel level)throws Exception{
        String previous="";int tick=0,n=0,runs=0;ItemEntityAnvil store=null;LiveItemEntities owner=null;
        try(var in=Objects.requireNonNull(ResidentDamageOverTimeTest.class.getResourceAsStream("resident-damage-over-time-26.4.1.tsv"))){
            for(var line:new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList()){
                if(line.startsWith("#"))continue;var v=line.split(" ");var key=v[0]+"-"+v[1]+"-"+v[2];
                if(!key.equals(previous)){
                    store=new ItemEntityAnvil(dir.resolve(key));
                    store.initializeIfAbsent(COL,List.of(new CompoundTag(row(v[0],Float.intBitsToFloat(Integer.parseInt(v[2])),effects(Integer.parseInt(v[1]))))),0,()->{});
                    owner=ResidentWaterFallTest.residents(level,store,false);tick=0;previous=key;runs++;
                }
                while(tick<Integer.parseInt(v[3]))owner.tick(List.of(COL),++tick,2);
                owner.flush(tick,()->{});
                var body=store.read(COL).entities().stream().filter(r->MOB.equals(EntityUuids.read(r.children().get("UUID")))).findFirst();
                eq(body.isEmpty(),Boolean.parseBoolean(v[9]));eq(owner.mobViews().isEmpty(),body.isEmpty());
                if(body.isPresent()){
                    var f=body.get().children();
                    eq(Float.floatToRawIntBits(((FloatTag)f.get("Health")).value()),Integer.parseInt(v[4]));
                    eq((int)((ShortTag)f.get("HurtTime")).value(),Integer.parseInt(v[5]));eq((int)((ShortTag)f.get("DeathTime")).value(),Integer.parseInt(v[6]));
                    eq(duration(f,Kind.POISON),Integer.parseInt(v[7]));eq(duration(f,Kind.WITHER),Integer.parseInt(v[8]));
                }n++;
            }
        }eq(n,544);eq(runs,48);
    }
    private static void credited(Path dir,TicketedStockLevel level,boolean drops,boolean credit,boolean late)throws Exception{
        var store=new ItemEntityAnvil(dir);var f=row("zombie",1,List.of(effect(Kind.WITHER,40,0)));
        if(credit){f.put("last_hurt_by_player",LiveItemEntities.uuidTag(new UUID(4,3)));f.put("last_hurt_by_player_memory_time",new IntTag(late?1:2));}
        var head=new Stack(StockItemData.id("minecraft:iron_helmet"),1,List.of());f.put("equipment",new CompoundTag(Map.of("head",StockItemData.toSavedPlay(head))));
        f.put("drop_chances",new CompoundTag(Map.of("head",new FloatTag(2))));
        store.initializeIfAbsent(COL,List.of(new CompoundTag(f)),0,()->{});var owner=ResidentWaterFallTest.residents(level,store,drops);
        owner.tick(List.of(),0,2);owner.flush(0,()->{});eq(owner.mobViews().getFirst().health(),1F);
        owner.tick(List.of(COL),1,2);owner.flush(1,()->{});owner=ResidentWaterFallTest.residents(level,new ItemEntityAnvil(dir),drops);
        eq(owner.mobViews().getFirst().health(),0F);eq(!owner.orbViews().isEmpty(),drops&&credit&&!late);
        eq(owner.views().stream().filter(i->i.stack().item()==head.item()).count(),drops?1L:0L);
        for(int tick=2;tick<=20;tick++)owner.tick(List.of(COL),tick,2);
        eq(owner.mobViews().size(),1);owner.tick(List.of(COL),21,2);owner.flush(21,()->{});eq(owner.mobViews().size(),0);
        eq(owner.views().stream().filter(i->i.stack().item()==head.item()).count(),drops?1L:0L);
    }
    private static void hidden(Path dir,TicketedStockLevel level)throws Exception{
        var other=effect(Kind.GLOWING,135,0);
        var row=row("cow",8,List.of(other,new Active(Kind.POISON,new Details(1,5),List.of(new Details(26,0))).saved()));
        var store=new ItemEntityAnvil(dir);store.initializeIfAbsent(COL,List.of(new CompoundTag(row)),0,()->{});
        var owner=ResidentWaterFallTest.residents(level,store,false);owner.tick(List.of(COL),1,2);owner.flush(1,()->{});
        var f=store.read(COL).entities().getFirst().children();eq(duration(f,Kind.POISON),25);
        eq(((ListTag)f.get("active_effects")).elements().getFirst(),other);
        // Reload clears the damage cooldown, but the downgraded poison's saved duration is 25.
        owner=ResidentWaterFallTest.residents(level,new ItemEntityAnvil(dir),false);owner.tick(List.of(COL),2,2);owner.flush(2,()->{});
        eq(owner.mobViews().getFirst().health(),6F);eq(duration(store.read(COL).entities().getFirst().children(),Kind.POISON),24);
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("resident-damage-over-time");
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);vectors(dir,level);hidden(dir.resolve("hidden"),level);
            int i=0;for(boolean drops:List.of(false,true))for(boolean credit:List.of(false,true))for(boolean late:List.of(false,true))
                credited(dir.resolve("credits"+i++),level,drops,credit,late);
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
