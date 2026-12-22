package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public final class ResidentImpulseLandTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final String[] BLOCKS={"stone","hay_block","honey_block","slime_block","powder_snow","white_bed","pointed_dripstone"};
    private static void eq(Object got,Object wanted){if(!Objects.equals(got,wanted))throw new AssertionError(got+" != "+wanted);}
    private static int state(String block){return VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:"+block));}
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static void vectors()throws Exception{
        var shapes=MovementShapeCatalog.builtin();int count=0;
        try(var in=Objects.requireNonNull(ResidentImpulseLandTest.class.getResourceAsStream("resident-impulse-land-26.4.1.tsv"))){
            for(var line:new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList()){
                if(line.startsWith("#"))continue;
                var v=line.split(" ");int block=Integer.parseInt(v[0]),grace=Integer.parseInt(v[2]);
                var impulse=new StockLanding.Impulse(new Vec3(.5,1+Double.parseDouble(v[3]),.5),grace);
                int damage=StockLanding.damage(state(BLOCKS[block]),shapes,Double.parseDouble(v[4]),3,v[1].equals("1")?0:1,d->impulse.limit(1,d));
                if(damage>0)impulse.clear();impulse.endTick();
                eq(damage,Integer.parseInt(v[5]));eq(impulse.at!=null,v[6].equals("1"));eq(impulse.grace,Integer.parseInt(v[7]));count++;
            }
        }eq(count,1008);
    }
    private record Sample(Tag impact,int grace,String type,boolean invulnerable,boolean noAI,int health,boolean keeps,int remaining){}
    private static CompoundTag row(int id,Sample x){
        var f=new HashMap<String,Tag>();f.put("id",new StringTag("minecraft:"+x.type()));f.put("UUID",LiveItemEntities.uuidTag(new UUID(0,id)));
        f.put("Health",new FloatTag(10));f.put("Pos",vec(8.5,65.125,8.5));f.put("Motion",vec(0,-1,0));f.put("NoGravity",new ByteTag((byte)1));
        f.put("fall_distance",new DoubleTag(9.875));f.put("current_impulse_context_reset_grace_time",new IntTag(x.grace()));
        if(x.impact()!=null)f.put("current_explosion_impact_pos",x.impact());
        if(x.invulnerable())f.put("Invulnerable",new ByteTag((byte)1));if(x.noAI())f.put("NoAI",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    private static void saved(Path dir)throws Exception{
        var partial=new IntArrayTag(new int[]{2,67,3,99});
        var choices=List.of(
            new Sample(new IntArrayTag(new int[]{2,70,3}),40,"cow",false,false,8,false,0),
            new Sample(new LongArrayTag(new long[]{2,64,3}),40,"cow",false,false,10,false,0),
            new Sample(partial,2,"cow",false,false,10,true,1),
            new Sample(partial,0,"cow",false,false,10,false,0),
            new Sample(new IntArrayTag(new int[]{2,70,3}),40,"cow",true,false,10,false,0),
            new Sample(partial,2,"chicken",false,false,10,true,1),
            new Sample(partial,1,"cow",false,true,10,true,0),
            new Sample(new IntArrayTag(new int[]{2,70}),40,"cow",false,false,3,false,0),
            new Sample(null,2,"cow",false,true,10,false,1)
        );
        var rows=new ArrayList<CompoundTag>();for(int i=0;i<choices.size();i++)rows.add(row(i+1,choices.get(i)));
        var store=new ItemEntityAnvil(dir);store.initializeIfAbsent(COL,rows,0,()->{});
        try(var level=ResidentWaterFallTest.level(state("stone"));var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            var owner=ResidentWaterFallTest.residents(level,store,false);
            owner.tick(List.of(),Map.of(COL,0L),0,2);owner.tick(List.of(COL),1,2);owner.flush(1,()->{});
            int count=0;
            for(var tag:store.read(COL).entities()){
                var f=tag.children();int id=(int)EntityUuids.read(f.get("UUID")).getLeastSignificantBits();var expected=choices.get(id-1);
                eq(f.get("Health"),new FloatTag(expected.health()));eq(f.get("current_impulse_context_reset_grace_time"),new IntTag(expected.remaining()));
                eq(f.get("current_explosion_impact_pos"),expected.keeps()?vec(2,67,3):null);count++;
            }
            eq(count,choices.size());
            var re=ResidentWaterFallTest.residents(level,new ItemEntityAnvil(dir),false);re.tick(List.of(COL),2,2);re.flush(2,()->{});
            var f=store.read(COL).entities().stream().filter(t->EntityUuids.read(t.children().get("UUID")).equals(new UUID(0,3))).findFirst().orElseThrow().children();
            eq(f.get("current_impulse_context_reset_grace_time"),new IntTag(0));eq(f.get("current_explosion_impact_pos"),vec(2,67,3));
        }
    }
    public static void main(String[] args)throws Exception{
        vectors();var dir=Files.createTempDirectory("resident-impulse-land");
        try{saved(dir);}finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
