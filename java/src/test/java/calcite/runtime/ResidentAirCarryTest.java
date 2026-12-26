package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Native dry air carry formula through a real held column and physical resident Anvil. */
public final class ResidentAirCarryTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID UUID1=new UUID(0,47);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final double ACROSS=(double)(1F*(1F-(1F-.91F)*1F));
    private static final double UP=(double)(1F-(1F-.98F)*1F);
    private static final Vec3 START=new Vec3(8.5,75,8.5);

    private static void check(boolean yes,String message){if(!yes)throw new AssertionError(message);}
    private static void same(double got,double expected){check(Double.doubleToRawLongBits(got)==Double.doubleToRawLongBits(expected),got+" != "+expected);}
    private static void same(Vec3 got,Vec3 expected){
        same(got.x(),expected.x());same(got.y(),expected.y());same(got.z(),expected.z());
    }
    private static int id(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static ListTag vector(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static Vec3 vector(Tag tag){
        var t=((ListTag)tag).elements();
        return new Vec3(((DoubleTag)t.get(0)).value(),((DoubleTag)t.get(1)).value(),((DoubleTag)t.get(2)).value());
    }
    private static Vec3 plus(Vec3 a,Vec3 b){return new Vec3(a.x()+b.x(),a.y()+b.y(),a.z()+b.z());}
    private static double snap(double v){return (Math.abs(v)<.003?0.0:v)+0.0;}
    private static CompoundTag body(String species,Vec3 pos,Vec3 velocity,double fall,boolean noGravity,UUID uuid){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+species));f.put("UUID",LiveItemEntities.uuidTag(uuid));
        f.put("Pos",vector(pos));f.put("Motion",vector(velocity));f.put("fall_distance",new DoubleTag(fall));
        if(noGravity)f.put("NoGravity",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    private static LiveItemEntities open(TicketedStockLevel level,ItemEntityAnvil disk)throws Exception{
        level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
        return ResidentWaterFallTest.residents(level,disk,true);
    }
    private static void verify(LiveItemEntities owner,ItemEntityAnvil disk,Vec3 p,Vec3 v,double fall)throws Exception{
        var mob=owner.mobViews().stream().filter(row->row.uuid().equals(UUID1)).findFirst().orElseThrow();
        same(mob.position(),p);same(mob.velocity(),v);check(!mob.ground(),"dry airborne body");
        var saved=disk.read(COL).entities().stream().filter(r->r.children().get("UUID").equals(LiveItemEntities.uuidTag(UUID1))).findFirst().orElseThrow().children();
        same(vector(saved.get("Motion")),v);same(vector(saved.get("Pos")),p);
        same(((DoubleTag)saved.get("fall_distance")).value(),fall);
        check(((ByteTag)saved.get("OnGround")).value()==0,"saved ground");
    }
    private static void clean(Path root)throws Exception{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    private static void trajectory(String species,Vec3 v,boolean noGravity,boolean reopen)throws Exception{
        Path root=Files.createTempDirectory("resident-air-carry");
        try{
            var store=new ItemEntityAnvil(root);Vec3 p=START;double fall=3.5;
            store.initializeIfAbsent(COL,List.of(body(species,p,v,fall,noGravity,UUID1)),0,()->{});
            int span=reopen?3:6;
            for(int first=1;first<=6;first+=span){
                if(first!=1)store=new ItemEntityAnvil(root);
                try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(COL)){
                    var owner=open(level,store);
                    for(int tick=first;tick<first+span;tick++){
                        Vec3 wanted=new Vec3(snap(v.x()),snap(v.y()),snap(v.z()));
                        Vec3 next=plus(p,wanted);
                        double dy=next.y()-p.y();if(dy<0)fall-=dy;
                        p=next;v=new Vec3(wanted.x()*ACROSS,(wanted.y()-(noGravity?0:.08))*UP,wanted.z()*ACROSS);
                        owner.tick(List.of(COL),tick,2);owner.flush(tick,()->{});
                        verify(owner,store,p,v,fall);
                    }
                }
            }
        }finally{clean(root);}
    }
    private static void refused(String kind)throws Exception{
        Path root=Files.createTempDirectory("resident-air-carry-refused");
        try{
            var store=new ItemEntityAnvil(root);
            Vec3 at=kind.equals("edge")?new Vec3(13,75,8.5):START;
            Vec3 v=new Vec3(1,.125,-.0625);
            var mob=body("cow",at,v,3.5,true,UUID1);
            var rows=new ArrayList<CompoundTag>();
            if(kind.equals("attributes")){
                var f=new LinkedHashMap<>(mob.children());f.put("attributes",new ListTag(10,List.of()));mob=new CompoundTag(f);
            }
            rows.add(mob);
            if(kind.equals("peer")){
                var f=new LinkedHashMap<>(body("pig",new Vec3(5.5,75,5.5),new Vec3(0,0,0),0,true,new UUID(0,48)).children());
                f.put("NoAI",new ByteTag((byte)1));rows.add(new CompoundTag(f));
            }
            if(kind.equals("boat"))rows.add(new CompoundTag(Map.of("id",new StringTag("minecraft:oak_boat"),
                    "UUID",LiveItemEntities.uuidTag(new UUID(0,49)),"Pos",vector(new Vec3(5,79,5)),"Motion",vector(new Vec3(0,0,0)))));
            store.initializeIfAbsent(COL,rows,0,()->{});
            try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(COL)){
                var owner=open(level,store);
                if(kind.equals("solid")||kind.equals("web"))
                    level.editable(COL).orElseThrow().world().setBlock(11,76,8,id(kind.equals("solid")?"stone":"cobweb"));
                owner.tick(List.of(COL),1,2);owner.flush(1,()->{});
                // No native movement proof: compare unchanged legacy fallback
                // rather than silently widen the dry stock-air admission.
                var wanted=new Vec3(v.x()*.5,v.y(),v.z()*.5);
                verify(owner,store,plus(at,wanted),new Vec3(wanted.x()*.91,wanted.y()*.98,wanted.z()*.91),3.5);
            }
        }finally{clean(root);}
    }
    public static void main(String[] args)throws Exception{
        trajectory("cow",new Vec3(.4,.12,-.31),true,true);
        trajectory("sheep",new Vec3(-.31,-.25,.4),false,false);
        trajectory("pig",new Vec3(.003,-.0029,-.003),true,false);
        trajectory("mooshroom",new Vec3(-.0029,.2,-.003),false,false);
        trajectory("cow",new Vec3(-.4,0,0),true,false);
        trajectory("pig",new Vec3(0,-.125,.25),true,false);
        for(String kind:List.of("edge","solid","web","attributes","peer","boat"))refused(kind);
        System.out.println("ResidentAirCarryTest: six dry 3D trajectories (36 ticks, one reopen), six refused witnesses, bitwise physical position and carry/fall");
    }
}
