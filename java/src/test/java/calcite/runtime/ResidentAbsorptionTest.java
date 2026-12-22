package calcite.runtime;

import calcite.game.*;
import calcite.game.MobEffects.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public final class ResidentAbsorptionTest {
    private static final ChunkPos COL=new ChunkPos(0,0);private static final UUID MOB=new UUID(1,6);
    private static void eq(Object a,Object b,String c){if(!Objects.equals(a,b))throw new AssertionError(c+": "+a+" != "+b);}
    private static CompoundTag modifier(String id,double amount,String op){
        return new CompoundTag(Map.of("id",new StringTag(id),"amount",new DoubleTag(amount),"operation",new StringTag(op)));
    }
    private static CompoundTag cap(double base,Tag... mods){
        var f=new HashMap<String,Tag>();f.put("id",new StringTag("minecraft:max_absorption"));f.put("base",new DoubleTag(base));
        if(mods.length>0)f.put("modifiers",new ListTag(10,List.of(mods)));return new CompoundTag(f);
    }
    private static Tag effect(Kind k,int t,int a){return new Active(k,t,a).saved();}
    private static Map<String,Tag> row(String name,int mode,float raw){
        var f=new HashMap<String,Tag>();f.put("id",new StringTag("minecraft:"+name));f.put("UUID",LiveItemEntities.uuidTag(MOB));
        f.put("Health",new FloatTag(8));f.put("NoAI",new ByteTag((byte)1));f.put("PersistenceRequired",new ByteTag((byte)1));
        f.put("NoGravity",new ByteTag((byte)1));f.put("Pos",new IntArrayTag(new int[]{8,65,8}));f.put("AbsorptionAmount",new FloatTag(raw));
        var bonus=modifier("minecraft:effect.absorption",8,"add_value");
        var max=switch(mode){case 1->cap(3.5);case 3,6,7->cap(0,bonus);case 4->cap(3.5,bonus);case 5->cap(32);default->null;};
        if(max!=null)f.put("attributes",new ListTag(10,List.of(max)));
        var a=effect(Kind.ABSORPTION,1,1);var w=effect(Kind.WITHER,40,0);
        List<Tag> effects=switch(mode){
            case 2,3->List.of(effect(Kind.ABSORPTION,3,1));
            case 4,8->List.of(new Active(Kind.ABSORPTION,new Details(2,1),List.of(new Details(5,0))).saved());
            case 5->List.of(effect(Kind.WITHER,10,6));case 6->List.of(w,a);case 7->List.of(a,w);default->List.of();
        };
        if(!effects.isEmpty())f.put("active_effects",new ListTag(10,effects));return f;
    }
    private static float abs(Map<String,Tag> f){
        var v=SavedPlayerPosition.number(f.get("AbsorptionAmount"));return v==null?0:v.floatValue();
    }
    private static void strike(LiveItemEntities owner,float amount)throws Exception{
        var target=owner.mobTarget(owner.mobViews().getFirst().entity());
        if(target.isPresent()){
            var action=owner.prepareMobStrike(target.get(),amount,target.get().position());
            if(action!=null)action.run();
        }
    }
    private static void vectors(Path dir,TicketedStockLevel level)throws Exception{
        String previous="";int tick=0,n=0,runs=0;ItemEntityAnvil store=null;LiveItemEntities owner=null;
        try(var in=Objects.requireNonNull(ResidentAbsorptionTest.class.getResourceAsStream("resident-absorption-26.4.1.tsv"))){
            for(var line:new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList()){
                if(line.startsWith("#"))continue;var v=line.split(" ");var key=String.join("-",Arrays.copyOf(v,4));int hit=Integer.parseInt(v[3]);
                if(!key.equals(previous)){
                    store=new ItemEntityAnvil(dir.resolve(key));var input=row(v[0],Integer.parseInt(v[1]),Float.intBitsToFloat(Integer.parseUnsignedInt(v[2])));
                    store.initializeIfAbsent(COL,List.of(new CompoundTag(input)),0,()->{});
                    owner=ResidentWaterFallTest.residents(level,store,false);tick=0;previous=key;runs++;
                }
                while(tick<Integer.parseInt(v[4])){
                    ++tick;
                    if(hit!=0&&(tick==1||tick==4||tick==12))strike(owner,hit==2?9:tick==1?1.5F:tick==4?4:2);
                    owner.tick(List.of(COL),tick,2);
                }
                owner.flush(tick,()->{});var stored=store.read(COL).entities().getFirst();var f=stored.children();
                eq(Float.floatToRawIntBits(((FloatTag)f.get("Health")).value()),Integer.parseUnsignedInt(v[5]),line);
                eq(Float.floatToRawIntBits(abs(f)),Integer.parseUnsignedInt(v[6]),line);
                eq((int)((ShortTag)f.get("HurtTime")).value(),Integer.parseInt(v[7]),line);
                int duration=MobEffects.readAll(f.get("active_effects")).stream().filter(e->e.kind()==Kind.ABSORPTION).mapToInt(Active::duration).findFirst().orElse(-2);
                eq(duration,Integer.parseInt(v[8]),line);
                var ward=ResidentCombatAttributes.read(stored,false).absorption();
                eq(Double.doubleToRawLongBits(ward==null?0:ward.maximum()),Long.parseUnsignedLong(v[9]),line);n++;
            }
        }eq(n,1890,"rows");eq(runs,270,"timelines");
    }
    private static void worn(Path dir,TicketedStockLevel level)throws Exception{
        var f=row("cow",0,6);var mod=new HashMap<String,Tag>(modifier("tests:ward",3,"add_value").children());
        mod.put("type",new StringTag("minecraft:max_absorption"));mod.put("slot",new StringTag("hand"));
        var held=new CompoundTag(Map.of("id",new StringTag("minecraft:stick"),"count",new IntTag(1),
                "components",new CompoundTag(Map.of("minecraft:attribute_modifiers",new ListTag(10,List.of(new CompoundTag(mod)))))));
        f.put("attributes",new ListTag(10,List.of(cap(1,modifier("tests:ward",7,"add_value"),modifier("tests:total",1,"add_multiplied_total")))));
        f.put("equipment",new CompoundTag(Map.of("mainhand",held)));
        var disk=new ItemEntityAnvil(dir);disk.initializeIfAbsent(COL,List.of(new CompoundTag(f)),0,()->{});
        var owner=ResidentWaterFallTest.residents(level,disk,false);owner.tick(List.of(COL),1,2);owner.flush(1,()->{});
        strike(owner,3);owner.flush(1,()->{});var fields=disk.read(COL).entities().getFirst().children();
        eq(abs(fields),3F,"shield protects");eq(fields.get("Health"),new FloatTag(8),"no health lost");
        var attr=(CompoundTag)((ListTag)fields.get("attributes")).elements().getFirst();
        eq(((ListTag)attr.children().get("modifiers")).elements().size(),1,"replaced permanent modifier not saved");
        owner=ResidentWaterFallTest.residents(level,new ItemEntityAnvil(dir),false);strike(owner,5);owner.flush(2,()->{});
        fields=disk.read(COL).entities().getFirst().children();eq(abs(fields),0F,"depleted after reload");eq(fields.get("Health"),new FloatTag(6),"only excess dealt");
    }
    private static void lethal(Path dir,TicketedStockLevel level)throws Exception{
        var f=row("cow",5,5F);f.put("Health",new FloatTag(1));f.remove("active_effects");
        var held=new CompoundTag(Map.of("id",new StringTag("minecraft:stick"),"count",new IntTag(1)));
        f.put("equipment",new CompoundTag(Map.of("mainhand",held)));f.put("drop_chances",new CompoundTag(Map.of("mainhand",new FloatTag(2))));
        var disk=new ItemEntityAnvil(dir);disk.initializeIfAbsent(COL,List.of(new CompoundTag(f)),0,()->{});
        var owner=ResidentWaterFallTest.residents(level,disk,true);
        var target=owner.mobTarget(owner.mobViews().getFirst().entity()).orElseThrow();var player=new UUID(9,3);
        var initial=Objects.requireNonNull(owner.prepareMobStrike(target,5,target.position(),player));
        // The plan reserves, but a discarded hit never consumes the victim's shield.
        owner.flush(0,()->{});eq(abs(disk.read(COL).entities().getFirst().children()),5F,"not settled");
        initial.run();eq(owner.mobViews().getFirst().health(),1F,"absorbed lethal amount");
        eq(owner.views().size(),0,"no premature equipment");eq(owner.orbViews().size(),0,"no premature credit");
        var lethal=Objects.requireNonNull(owner.prepareMobStrike(target,6,target.position(),player));lethal.run();owner.flush(1,()->{});
        eq(owner.mobViews().getFirst().health(),0F,"only excess in cooldown is lethal");
        int stick=StockItemData.id("minecraft:stick");eq(owner.views().stream().filter(i->i.stack().item()==stick).count(),1L,"equipment once");
        eq(owner.orbViews().isEmpty(),false,"ordinary XP credit");
        owner=ResidentWaterFallTest.residents(level,new ItemEntityAnvil(dir),true);eq(owner.mobViews().getFirst().health(),0F,"death persisted");
        eq(owner.views().stream().filter(i->i.stack().item()==stick).count(),1L,"no duplicate gear");
    }
    private static void keepInvalid(Path dir,TicketedStockLevel level)throws Exception{
        for(float bad:new float[]{Float.NaN,Float.POSITIVE_INFINITY,Float.NEGATIVE_INFINITY}){
            var disk=new ItemEntityAnvil(dir.resolve(Float.toString(bad)));var input=new CompoundTag(row("cow",2,bad));
            disk.initializeIfAbsent(COL,List.of(input),0,()->{});var owner=ResidentWaterFallTest.residents(level,disk,false);
            eq(owner.mobViews().size(),0,"non-finite body stays unowned");owner.tick(List.of(COL),1,2);owner.flush(1,()->{});
            eq(disk.read(COL).entities().getFirst(),input,"unowned saved body preserved");
        }
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("resident-absorption");
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);vectors(dir,level);worn(dir.resolve("gear"),level);lethal(dir.resolve("lethal"),level);keepInvalid(dir.resolve("invalid"),level);
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
