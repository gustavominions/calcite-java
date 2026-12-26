package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Neutral horizontal carry on a real held stock floor, with physical Anvil readback. */
public final class ResidentFloorCarryTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID UUID1=new UUID(0,47);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final float AIR=1F-(1F-.91F)*1F,CONTACT=1F-(1F-.6F)*1F;
    private static final double DRAG=(double)(1F-(1F-.98F)*1F);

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
    private static Vec3 start(double y){return new Vec3(8.5,y,8.5);}
    private static double snap(double v){return (Math.abs(v)<.003?0.0:v)+0.0;}
    private static CompoundTag body(String species,Vec3 pos,Vec3 velocity,double fall,boolean ground,boolean noGravity,UUID uuid){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+species));f.put("UUID",LiveItemEntities.uuidTag(uuid));
        f.put("Pos",vector(pos));f.put("Motion",vector(velocity));f.put("fall_distance",new DoubleTag(fall));
        f.put("OnGround",new ByteTag((byte)(ground?1:0)));
        if(noGravity)f.put("NoGravity",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    private static LiveItemEntities open(TicketedStockLevel level,ItemEntityAnvil disk,String floor,String kind)throws Exception{
        level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
        var world=level.editable(COL).orElseThrow().world();
        if(kind.equals("partial"))world.setBlock(8,63,8,id(floor));
        else for(int x=3;x<=13;x++)for(int z=3;z<=13;z++){
            world.setBlock(x,62,z,id("stone"));world.setBlock(x,63,z,id(floor));
        }
        if(kind.equals("ceiling"))world.setBlock(11,67,8,id("stone"));
        if(kind.equals("fluid"))world.setBlock(11,65,8,id("water"));
        return ResidentWaterFallTest.residents(level,disk,true);
    }
    private static void verify(LiveItemEntities owner,ItemEntityAnvil disk,Vec3 p,Vec3 v,double fall,boolean ground,float health)throws Exception{
        var mob=owner.mobViews().stream().filter(row->row.uuid().equals(UUID1)).findFirst().orElseThrow();
        same(mob.position(),p);same(mob.velocity(),v);same(mob.health(),health);check(mob.ground()==ground,"ground "+mob.ground()+" != "+ground);
        var saved=disk.read(COL).entities().stream().filter(r->r.children().get("UUID").equals(LiveItemEntities.uuidTag(UUID1))).findFirst().orElseThrow().children();
        same(vector(saved.get("Motion")),v);same(vector(saved.get("Pos")),p);same(((FloatTag)saved.get("Health")).value(),health);
        same(((DoubleTag)saved.get("fall_distance")).value(),fall);
        check((((ByteTag)saved.get("OnGround")).value()!=0)==ground,"saved ground");
    }
    private static void clean(Path root)throws Exception{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    private static void trajectory(String species,String floor,double y,Vec3 v,double fall,boolean ground,boolean noGravity,int ticks,boolean reopen)throws Exception{
        Path root=Files.createTempDirectory("resident-floor-carry");
        try{
            var store=new ItemEntityAnvil(root);Vec3 p=start(y);
            float health=species.equals("sheep")?8F:10F;
            store.initializeIfAbsent(COL,List.of(body(species,p,v,fall,ground,noGravity,UUID1)),0,()->{});
            int span=reopen?2:ticks;
            for(int first=1;first<=ticks;first+=span){
                if(first!=1)store=new ItemEntityAnvil(root);
                try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(COL)){
                    var owner=open(level,store,floor,"");
                    for(int tick=first;tick<=Math.min(ticks,first+span-1);tick++){
                        Vec3 wanted=new Vec3(snap(v.x()),snap(v.y()),snap(v.z()));
                        // travel_in_air reads the neutral floor friction only
                        // at entry; exact touch is not a colliding landing.
                        double across=(double)((ground?CONTACT:1F)*AIR);
                        double gap=64-p.y();ground=wanted.y()<gap;
                        Vec3 next=new Vec3(p.x()+wanted.x(),p.y()+(ground?gap:wanted.y()),p.z()+wanted.z());
                        double dy=next.y()-p.y();if(dy<0)fall-=dy;
                        p=next;v=new Vec3(wanted.x()*across,((ground?0:wanted.y())-(noGravity?0:.08))*DRAG,wanted.z()*across);
                        if(ground){health-=Math.max(0,(int)Math.floor(fall+1e-6-3));fall=0;}
                        owner.tick(List.of(COL),tick,2);owner.flush(tick,()->{});
                        verify(owner,store,p,v,fall,ground,health);
                    }
                }
            }
        }finally{clean(root);}
    }
    private static void refused(String kind)throws Exception{
        Path root=Files.createTempDirectory("resident-floor-carry-refused");
        try{
            var store=new ItemEntityAnvil(root);
            Vec3 at=kind.equals("edge")?new Vec3(12.75,64.25,8.5):start(64.25);
            Vec3 v=new Vec3(.75,-.5,-.0625);
            var mob=body("cow",at,v,1,false,true,UUID1);
            var rows=new ArrayList<CompoundTag>();
            if(kind.equals("attributes")){
                var f=new LinkedHashMap<>(mob.children());f.put("attributes",new ListTag(10,List.of()));mob=new CompoundTag(f);
            }
            rows.add(mob);
            if(kind.equals("peer")){
                var f=new LinkedHashMap<>(body("pig",new Vec3(5.5,64,5.5),new Vec3(0,0,0),0,true,true,new UUID(0,48)).children());
                f.put("NoAI",new ByteTag((byte)1));rows.add(new CompoundTag(f));
            }
            store.initializeIfAbsent(COL,rows,0,()->{});
            try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(COL)){
                var owner=open(level,store,kind.equals("slime")?"slime_block":"stone",kind);
                owner.tick(List.of(COL),1,2);owner.flush(1,()->{});
                // All these witnesses leave the pre-existing approximation
                // in place. A successful clip alone cannot certify friction.
                verify(owner,store,new Vec3(at.x()+v.x()*.5,64,at.z()+v.z()*.5),
                        new Vec3(v.x()*.5*.91,0,v.z()*.5*.91),0,true,10F);
            }
        }finally{clean(root);}
    }
    public static void main(String[] args)throws Exception{
        trajectory("cow","stone",64,new Vec3(.4,-.08,-.31),0,true,false,6,false);
        trajectory("pig","dirt",64.25,new Vec3(-.31,-.25,.36),1,false,false,6,true);
        trajectory("sheep","grass_block",64.5,new Vec3(.2,-.8,.21),1,false,false,4,false);
        trajectory("mooshroom","bedrock",64,new Vec3(-.25,.4,.3),0,true,false,5,false);
        trajectory("cow","stone",64.25,new Vec3(.31,-.5,-.15),1,false,true,5,false);
        trajectory("pig","dirt",64,new Vec3(.003,0,-.031),0,true,true,5,false);
        trajectory("cow","stone",64.25,new Vec3(.2,-.5,.2),7.75,false,false,1,false);
        for(String kind:List.of("partial","slime","edge","ceiling","fluid","attributes","peer"))refused(kind);
        System.out.println("ResidentFloorCarryTest: seven live floor trajectories (32 ticks), one reopen and seven refused witnesses; exact horizontal, vertical, ground, fall and health Anvil state");
    }
}
