package calcite.runtime;

import calcite.game.*;
import calcite.game.MobEffects.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public final class ResidentHealingTest {
    private static final ChunkPos COL=new ChunkPos(0,0);private static final UUID MOB=new UUID(1,6);
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static Tag effect(Kind k,int time,int amp){return new Active(k,time,amp).saved();}
    private static List<Tag> effects(int mode){
        return switch(mode){
            case 0->List.of(effect(Kind.REGENERATION,51,0));
            case 1->List.of(effect(Kind.REGENERATION,-1,1));
            case 2->List.of(effect(Kind.REGENERATION,5,31));
            case 3->List.of(effect(Kind.INSTANT_HEALTH,6,1));
            case 4->List.of(effect(Kind.INSTANT_DAMAGE,4,1));
            case 5->List.of(effect(Kind.INSTANT_DAMAGE,2,0),effect(Kind.INSTANT_HEALTH,2,0));
            case 6->List.of(effect(Kind.INSTANT_HEALTH,2,0),effect(Kind.INSTANT_DAMAGE,2,0));
            case 7->List.of(effect(Kind.RESISTANCE,2,4),effect(Kind.INSTANT_DAMAGE,15,1));
            case 8->List.of(effect(Kind.INSTANT_HEALTH,2,29),effect(Kind.REGENERATION,2,7));
            case 9->List.of(effect(Kind.INSTANT_DAMAGE,12,30),effect(Kind.REGENERATION,12,6));
            case 10->List.of(effect(Kind.INSTANT_DAMAGE,12,31),effect(Kind.REGENERATION,12,6));
            case 11->List.of(effect(Kind.WITHER,12,7),effect(Kind.REGENERATION,12,6));
            case 12->List.of(effect(Kind.REGENERATION,12,6),effect(Kind.WITHER,12,7));
            case 13->List.of(effect(Kind.INSTANT_HEALTH,-1,0));
            case 14->List.of(effect(Kind.INSTANT_DAMAGE,-1,32));
            default->throw new AssertionError(mode);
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
        try(var in=Objects.requireNonNull(ResidentHealingTest.class.getResourceAsStream("resident-healing-26.4.1.tsv"))){
            for(var line:new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList()){
                if(line.startsWith("#"))continue;var v=line.split(" ");var key=v[0]+"-"+v[1]+"-"+v[2];
                if(!key.equals(previous)){
                    store=new ItemEntityAnvil(dir.resolve(key));
                    int mode=Integer.parseInt(v[1]);
                    var input=row(v[0],Float.intBitsToFloat(Integer.parseInt(v[2])),effects(mode));
                    if(mode%2==0)input.put("attributes",new ListTag(10,List.of(attribute(10.75))));
                    store.initializeIfAbsent(COL,List.of(new CompoundTag(input)),0,()->{});
                    owner=ResidentWaterFallTest.residents(level,store,false);tick=0;previous=key;runs++;
                }
                while(tick<Integer.parseInt(v[3]))owner.tick(List.of(COL),++tick,2);
                owner.flush(tick,()->{});
                var body=store.read(COL).entities().stream().filter(r->MOB.equals(EntityUuids.read(r.children().get("UUID")))).findFirst();
                eq(body.isEmpty(),Boolean.parseBoolean(v[10]));eq(owner.mobViews().isEmpty(),body.isEmpty());
                if(body.isPresent()){
                    var f=body.get().children();
                    eq(Float.floatToRawIntBits(((FloatTag)f.get("Health")).value()),Integer.parseInt(v[4]));
                    eq((int)((ShortTag)f.get("HurtTime")).value(),Integer.parseInt(v[5]));eq((int)((ShortTag)f.get("DeathTime")).value(),Integer.parseInt(v[6]));
                    eq(duration(f,Kind.REGENERATION),Integer.parseInt(v[7]));eq(duration(f,Kind.INSTANT_HEALTH),Integer.parseInt(v[8]));
                    eq(duration(f,Kind.INSTANT_DAMAGE),Integer.parseInt(v[9]));
                }n++;
            }
        }eq(n,1510);eq(runs,135);
    }
    private static CompoundTag attribute(double base){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:max_health"),"base",new DoubleTag(base)));
    }
    private static void boundaries(Path dir,TicketedStockLevel level)throws Exception{
        // +4 on equip is first noticed after the first turn's effects, never at initial load.
        var mod=new CompoundTag(Map.of("id",new StringTag("test:health"),"type",new StringTag("minecraft:max_health"),
                "operation",new StringTag("add_value"),"amount",new DoubleTag(4),"slot",new StringTag("hand")));
        var item=new CompoundTag(Map.of("id",new StringTag("minecraft:stick"),"count",new IntTag(1),
                "components",new CompoundTag(Map.of("minecraft:attribute_modifiers",new ListTag(10,List.of(mod))))));
        var saved=row("cow",8.5F,List.of(new Active(Kind.REGENERATION,new Details(1,7),List.of(new Details(8,6))).saved()));
        saved.put("attributes",new ListTag(10,List.of(attribute(9))));
        saved.put("equipment",new CompoundTag(Map.of("mainhand",item)));
        var store=new ItemEntityAnvil(dir);store.initializeIfAbsent(COL,List.of(new CompoundTag(saved)),0,()->{});
        var owner=ResidentWaterFallTest.residents(level,store,false);
        owner.tick(List.of(),0,2);eq(owner.mobViews().getFirst().health(),8.5F);
        for(int i=1;i<=3;i++)owner.tick(List.of(COL),i,2);
        eq(owner.mobViews().getFirst().health(),11F);owner.flush(3,()->{});
        eq(duration(store.read(COL).entities().getFirst().children(),Kind.REGENERATION),5);
        owner=ResidentWaterFallTest.residents(level,new ItemEntityAnvil(dir),false);
        eq(owner.mobViews().getFirst().health(),9F);owner.tick(List.of(COL),4,2);eq(owner.mobViews().getFirst().health(),9F);
        owner.tick(List.of(COL),5,2);eq(owner.mobViews().getFirst().health(),10F);
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("resident-healing");
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);vectors(dir,level);boundaries(dir.resolve("gear"),level);
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
