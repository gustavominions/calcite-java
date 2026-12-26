package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Actual held stock level, live adult resident and physical Anvil receipt for neutral floor travel. */
public final class ResidentNeutralFloorTravelTest {
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final double DRAG=(double)(1F-(1F-.98F)*1F);
    private static int id(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static void check(boolean yes,String message){if(!yes)throw new AssertionError(message);}
    private static void same(double got,double expected){check(Double.doubleToRawLongBits(got)==Double.doubleToRawLongBits(expected),got+" != "+expected);}
    private static ListTag vector(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static CompoundTag body(String species,double x,double y,double vy,double fall,boolean ground,boolean attributes){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+species));f.put("UUID",LiveItemEntities.uuidTag(new UUID(0,47)));
        f.put("Pos",vector(x,y,8.5));f.put("Motion",vector(0,vy,0));f.put("fall_distance",new DoubleTag(fall));
        f.put("OnGround",new ByteTag((byte)(ground?1:0)));
        if(attributes)f.put("attributes",new ListTag(10,List.of()));
        return new CompoundTag(f);
    }
    private static LiveItemEntities open(TicketedStockLevel level,ItemEntityAnvil store,String floor,String gap)throws Exception{
        level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
        var world=level.editable(COL).orElseThrow().world();
        if(gap.equals("partial"))world.setBlock(8,63,8,id(floor));
        else for(int x=4;x<=12;x++)for(int z=4;z<=12;z++){
            world.setBlock(x,62,z,id("stone"));world.setBlock(x,63,z,id(floor));
        }
        if(gap.equals("ceiling"))world.setBlock(8,67,8,id("stone"));
        if(gap.equals("fluid"))world.setBlock(9,64,8,id("water"));
        return ResidentWaterFallTest.residents(level,store,true);
    }
    private static void verify(LiveItemEntities owner,ItemEntityAnvil store,double x,double y,double vy,double fall,boolean ground,float health)throws Exception{
        var mob=owner.mobViews().getFirst();
        same(mob.position().x(),x);same(mob.position().y(),y);same(mob.position().z(),8.5);
        same(mob.velocity().x(),0);same(mob.velocity().y(),vy);same(mob.velocity().z(),0);
        check(mob.ground()==ground,"ground "+mob.ground()+" != "+ground);same(mob.health(),health);
        var saved=store.read(COL).entities().getFirst().children();
        same(((DoubleTag)((ListTag)saved.get("Pos")).elements().get(1)).value(),y);
        same(((DoubleTag)((ListTag)saved.get("Motion")).elements().get(1)).value(),vy);
        same(((DoubleTag)saved.get("fall_distance")).value(),fall);
        check((((ByteTag)saved.get("OnGround")).value()!=0)==ground,"saved OnGround");
        same(((FloatTag)saved.get("Health")).value(),health);
    }
    private static void clean(Path root)throws Exception{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    private static float maxHealth(String mob){return mob.equals("sheep")?8F:10F;}
    private static void travel(String species,String floor,double y,double v,double initialFall,boolean ground,int ticks,boolean reopen)throws Exception{
        travel(species,floor,y,v,initialFall,ground,ticks,reopen,false);
    }
    private static void travel(String species,String floor,double y,double v,double initialFall,boolean ground,int ticks,boolean reopen,boolean noGravity)throws Exception{
        Path root=Files.createTempDirectory("resident-neutral-floor");
        try{
            var disk=new ItemEntityAnvil(root);double fall=initialFall;float health=maxHealth(species);
            var fields=new LinkedHashMap<>(body(species,8.5,y,v,fall,ground,false).children());
            if(noGravity)fields.put("NoGravity",new ByteTag((byte)1));
            disk.initializeIfAbsent(COL,List.of(new CompoundTag(fields)),0,()->{});
            int half=reopen?2:ticks;
            for(int segment=0,first=1;first<=ticks;segment++,first+=half){
                if(segment!=0)disk=new ItemEntityAnvil(root);
                try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
                    var owner=open(level,disk,floor,"");
                    for(int tick=first;tick<=Math.min(ticks,first+half-1);tick++){
                        // Native collide_move measures the clipped displacement,
                        // including the exact-touch nonlanding case. Neutral
                        // restitution then stops the carry before gravity.
                        double ask=Math.abs(v)<.003?0:v+0.0;
                        double gap=64-y;ground=ask<gap;
                        double old=y;y=y+(ground?gap:ask);
                        if(y-old<0)fall=fall-(y-old);
                        v=((ground?0:ask)-(noGravity?0:.08))*DRAG;
                        if(ground){health-=Math.max(0,(int)Math.floor(fall+1e-6-3));fall=0;}
                        owner.tick(List.of(COL),tick,2);owner.flush(tick,()->{});
                        verify(owner,disk,8.5,y,v,fall,ground,health);
                    }
                }
            }
        }finally{clean(root);}
    }
    private static void refused(String kind)throws Exception{
        Path root=Files.createTempDirectory("resident-neutral-floor-refused");
        try{
            var disk=new ItemEntityAnvil(root);
            var floor=kind.equals("slime")?"slime_block":"stone";
            double x=kind.equals("edge")?4.2:8.5;
            disk.initializeIfAbsent(COL,List.of(body("cow",x,64.25,-.5,1,false,kind.equals("attributes"))),0,()->{});
            try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
                String gap=kind.equals("partial")||kind.equals("fluid")||kind.equals("ceiling")?kind:"";
                var owner=open(level,disk,floor,gap);
                owner.tick(List.of(COL),1,2);owner.flush(1,()->{});
                // All of these leave the native neutral-floor proof. Legacy
                // collision/landing behavior remains in place, including its
                // existing incomplete post-landing velocity.
                verify(owner,disk,x,64,0,0,true,10F);
            }
        }finally{clean(root);}
    }
    public static void main(String[] args)throws Exception{
        travel("pig","dirt",64.5,-.5,1,false,5,true,true);
        travel("sheep","grass_block",64,.00295,0,true,4,false,true);
        travel("cow","stone",64,.25,0,true,4,false,true);
        travel("mooshroom","bedrock",64.25,-.5,7.75,false,1,false,true);
        travel("cow","stone",64.25,-.5,1,false,5,false);
        travel("pig","dirt",64.5,-.5,1,false,5,true);
        travel("sheep","grass_block",64,-.0784,0,true,4,false);
        travel("mooshroom","bedrock",64,0,0,true,4,false);
        travel("cow","stone",65.5,-.25,.5,false,6,false);
        travel("cow","stone",64,.2,0,true,6,false);
        travel("cow","stone",64,0.0029,0,true,3,false);
        travel("cow","stone",64.25,-.5,7.75,false,1,false);
        for(String kind:List.of("partial","slime","attributes","edge","ceiling","fluid"))refused(kind);
        System.out.println("ResidentNeutralFloorTravelTest: twelve live trajectories incl exact-touch, floor approach, grounded rest, restart, fall settlement/damage; six refused physical witnesses");
    }
}
