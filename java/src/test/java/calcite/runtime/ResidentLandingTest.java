package calcite.runtime;

import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import calcite.world.VanillaWorldRegistries;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public final class ResidentLandingTest {
    private static final ChunkPos COLUMN=new ChunkPos(0,0);
    private static final String[] BLOCKS={"stone","hay_block","honey_block","slime_block","white_bed","pointed_dripstone"};
    private static final String[] MOBS={"cow","chicken","zombie","blaze"};
    private static final double[] DIST={0,2.99,3,3.9999995,4,6,15,32};
    private static int state(String shortName){
        return VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:"+shortName));
    }
    private static void equal(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void vectors()throws Exception{
        var shapes=MovementShapeCatalog.builtin();int cases=0;
        try(var in=Objects.requireNonNull(ResidentLandingTest.class.getResourceAsStream("resident-landing-26.4.1.tsv"))){
            for(var row:new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList()){
                if(row.startsWith("#"))continue;
                var p=row.split(" ");var mob="minecraft:"+MOBS[Integer.parseInt(p[1])];
                int got=StockLanding.immuneResident(mob)?0:StockLanding.damage(state(BLOCKS[Integer.parseInt(p[0])]),
                        shapes,DIST[Integer.parseInt(p[2])],3,1);
                equal(Float.floatToRawIntBits(got),Integer.parseInt(p[3]));cases++;
            }
        }
        equal(cases,192);
    }
    private static ListTag vec(double x,double y,double z){
        return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));
    }
    private static CompoundTag row(int id,String type,float health,boolean inv,boolean modified){
        var vals=new HashMap<String,Tag>();
        vals.put("id",new StringTag("minecraft:"+type));vals.put("UUID",LiveItemEntities.uuidTag(new UUID(6,id)));
        vals.put("Pos",vec(8.5,65.125,8.5));vals.put("Motion",vec(0,-1,0));vals.put("NoGravity",new ByteTag((byte)1));
        vals.put("Health",new FloatTag(health));vals.put("fall_distance",new DoubleTag(5.875));
        if(inv)vals.put("Invulnerable",new ByteTag((byte)1));
        if(modified)vals.put("attributes",new ListTag(10,List.of(
                new CompoundTag(Map.of("id",new StringTag("minecraft:safe_fall_distance"),"base",new DoubleTag(5))),
                new CompoundTag(Map.of("id",new StringTag("minecraft:fall_damage_multiplier"),"base",new DoubleTag(2))))));
        return new CompoundTag(vals);
    }
    private static void saved(Path root)throws Exception{
        var store=new ItemEntityAnvil(root);store.initializeIfAbsent(COLUMN,List.of(row(1,"cow",10,false,false),
                row(2,"zombie",20,false,false),row(3,"chicken",4,false,false),row(4,"cow",10,true,false),
                row(5,"cow",2,false,false),row(6,"cow",10,false,true)),0,()->{});
        try(var level=ResidentWaterFallTest.level(state("stone"));var hold=level.holdSpawn(COLUMN)){
            level.settleBetweenTicks();level.startWork(COLUMN,true);level.startWork(COLUMN,false);
            var owner=ResidentWaterFallTest.residents(level,store,false);
            owner.tick(List.of(COLUMN),1,2);owner.flush(1,()->{});
            float[] expected={7,17,4,10,0,8};
            int seen=0;
            for(var saved:store.read(COLUMN).entities()){
                int id=(int)LiveItemEntities.uuid(saved.children().get("UUID")).getLeastSignificantBits();
                equal(saved.children().get("Health"),new FloatTag(expected[id-1]));
                equal(saved.children().get("fall_distance"),new DoubleTag(0));
                equal(saved.children().get("HurtTime"),new ShortTag((short)(id==3||id==4?0:10)));seen++;
            }
            equal(seen,6);equal(owner.views().size(),0);equal(owner.orbViews().size(),0);
            owner=ResidentWaterFallTest.residents(level,new ItemEntityAnvil(root),false);
            for(int tick=2;tick<=21;tick++)owner.tick(List.of(COLUMN),tick,2);
            owner.flush(21,()->{});
            equal(store.read(COLUMN).entities().size(),5);
            if(owner.mobViews().stream().anyMatch(m->m.uuid().getLeastSignificantBits()==5))throw new AssertionError("dead body survived restart");
        }
    }
    private static void ordinaryLoot(Path root)throws Exception{
        var store=new ItemEntityAnvil(root);store.initializeIfAbsent(COLUMN,List.of(row(9,"cow",2,false,false)),0,()->{});
        try(var level=ResidentWaterFallTest.level(state("stone"));var hold=level.holdSpawn(COLUMN)){
            level.settleBetweenTicks();level.startWork(COLUMN,true);level.startWork(COLUMN,false);
            var owner=ResidentWaterFallTest.residents(level,store,true);
            owner.tick(List.of(COLUMN),1,2);owner.flush(1,()->{});
            if(owner.views().isEmpty())throw new AssertionError("no loot from lethal landing");
            equal(owner.orbViews().size(),0);
            var reopened=ResidentWaterFallTest.residents(level,new ItemEntityAnvil(root),true);
            equal(reopened.views().size(),owner.views().size());equal(reopened.orbViews().size(),0);
            equal(reopened.mobViews().getFirst().health(),0F);
        }
    }
    public static void main(String[] args)throws Exception{
        vectors();var dir=Files.createTempDirectory("resident-landing");
        try{saved(dir);ordinaryLoot(dir.resolve("loot"));}finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
