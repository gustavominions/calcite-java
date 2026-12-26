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
    private static final float AIR=1F-(1F-.91F)*1F;
    private static float floorFriction(String floor){
        return switch(floor){case "packed_ice"->.98F;case "blue_ice"->.989F;default->.6F;};
    }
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
        if(kind.equals("mixed"))world.setBlock(11,63,8,id("blue_ice"));
        if(kind.equals("soulmixed"))world.setBlock(11,63,8,id("stone"));
        if(kind.equals("soulwater"))world.setBlock(11,65,8,id("water"));
        if(kind.equals("soulstack"))for(int x=3;x<=13;x++)for(int z=3;z<=13;z++)world.setBlock(x,62,z,id("soul_sand"));
        if(kind.equals("honeymixed"))world.setBlock(11,63,8,id("stone"));
        if(kind.equals("honeywater"))world.setBlock(11,65,8,id("water"));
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
                        float contact=1F-(1F-floorFriction(floor))*1F;
                        double across=(double)((ground?contact:1F)*AIR);
                        double floorY=switch(floor){case "soul_sand"->63.875;case "honey_block"->63.9375;default->64;};
                        double gap=floorY-p.y();ground=wanted.y()<gap;
                        Vec3 next=new Vec3(p.x()+wanted.x(),p.y()+(ground?gap:wanted.y()),p.z()+wanted.z());
                        double dy=next.y()-p.y();if(dy<0)fall-=dy;
                        // The postmove feet or 0.500001f32-below cell may
                        // still be the soul-sand row even where airborne.
                        double speed=(floor.equals("soul_sand")||floor.equals("honey_block"))&&(Math.floor(next.y())==63
                                ||Math.floor(next.y()-(double).500001F)==63)?(double).4F:1.0;
                        p=next;v=new Vec3((wanted.x()*speed)*across,((ground?0:wanted.y())-(noGravity?0:.08))*DRAG,(wanted.z()*speed)*across);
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
            boolean honeyTop=kind.equals("honeyprior")||kind.equals("honeymixed")||kind.equals("honeywater");
            Vec3 at=kind.equals("edge")?new Vec3(12.75,64.25,8.5):start(honeyTop?63.9375:64.25);
            Vec3 v=new Vec3(.75,-.5,-.0625);
            var mob=body("cow",at,v,kind.equals("honeydescent")||kind.equals("honeymixed")||kind.equals("honeywater")?0:1,honeyTop,true,UUID1);
            var rows=new ArrayList<CompoundTag>();
            if(kind.equals("attributes")||kind.equals("soulattrs")){
                var f=new LinkedHashMap<>(mob.children());f.put("attributes",new ListTag(10,List.of()));mob=new CompoundTag(f);
            }
            rows.add(mob);
            if(kind.equals("peer")){
                var f=new LinkedHashMap<>(body("pig",new Vec3(5.5,64,5.5),new Vec3(0,0,0),0,true,true,new UUID(0,48)).children());
                f.put("NoAI",new ByteTag((byte)1));rows.add(new CompoundTag(f));
            }
            store.initializeIfAbsent(COL,rows,0,()->{});
            try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(COL)){
                var material=kind.startsWith("honey")?"honey_block":kind.startsWith("soul")?"soul_sand":switch(kind){case "slime"->"slime_block";case "ice"->"ice";case "mixed"->"packed_ice";default->"stone";};
                var owner=open(level,store,material,kind);
                owner.tick(List.of(COL),1,2);owner.flush(1,()->{});
                // All these witnesses leave the pre-existing approximation
                // in place. A successful clip alone cannot certify friction.
                double top=switch(material){case "soul_sand"->63.875;case "honey_block"->63.9375;default->64;};
                verify(owner,store,new Vec3(at.x()+v.x()*.5,top,at.z()+v.z()*.5),
                        new Vec3(v.x()*.5*.91,0,v.z()*.5*.91),0,true,10F);
            }
        }finally{clean(root);}
    }
    private static void honeyStickyRefused()throws Exception{
        Path root=Files.createTempDirectory("resident-honey-sticky-refused");
        try{
            var store=new ItemEntityAnvil(root);
            Vec3 at=start(65.1),v=new Vec3(0,-.4,0);
            store.initializeIfAbsent(COL,List.of(body("cow",at,v,7.5,false,false,UUID1)),0,()->{});
            try(var level=ResidentWaterFallTest.level(id("cobweb"));var held=level.holdSpawn(COL)){
                level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
                var owner=ResidentWaterFallTest.residents(level,store,true);
                owner.tick(List.of(COL),1,2);owner.flush(1,()->{});
                Vec3 entered=start(at.y()+v.y());
                double vy=(v.y()-.08)*DRAG,fall=at.y()-entered.y();
                verify(owner,store,entered,new Vec3(0,vy,0),fall,false,10F);
                // Consume the previously armed multiplier only in a
                // supported lane. Changing the terrain to honey does not
                // certify the pending mixed-state move even above its top.
                var world=level.editable(COL).orElseThrow().world();
                world.setBlock(8,64,8,0);
                for(int x=3;x<=13;x++)for(int z=3;z<=13;z++){
                    world.setBlock(x,62,z,id("stone"));world.setBlock(x,63,z,id("honey_block"));
                }
                owner.tick(List.of(COL),2,2);owner.flush(2,()->{});
                double requested=vy-.08;
                Vec3 moved=start(entered.y()+requested);
                verify(owner,store,moved,new Vec3(0,requested*.98,0),fall+(entered.y()-moved.y()),false,10F);
            }
        }finally{clean(root);}
    }
    public static void main(String[] args)throws Exception{
        // Independent native movement.calx factor assertions, not read
        // from the candidate's returned support. The stone row below
        // these surfaces deliberately has a different friction.
        var shapes=calcite.game.MovementShapeCatalog.builtin();
        for(String floor:List.of("packed_ice","blue_ice")){
            var f=shapes.factors(REG.blockType(id(floor)));
            same(f.friction(),floorFriction(floor));same(f.speedFactor(),1F);same(f.jumpFactor(),1F);
            same(f.bounceRestitution(),0F);same(f.fallDistanceReduction(),0F);
        }
        var soul=shapes.factors(REG.blockType(id("soul_sand")));
        same(soul.friction(),.6F);same(soul.speedFactor(),.4F);same(soul.jumpFactor(),1F);
        same(soul.bounceRestitution(),0F);same(soul.fallDistanceReduction(),0F);
        check(shapes.byState(id("soul_sand")).boxes().equals(List.of(new calcite.game.Aabb(0,0,0,1,.875,1))),"stock soul sand top");
        double boundary=64+(double).500001F;
        var honey=shapes.factors(REG.blockType(id("honey_block")));
        same(honey.friction(),.6F);same(honey.speedFactor(),.4F);same(honey.jumpFactor(),.5F);
        same(honey.bounceRestitution(),0F);same(honey.fallDistanceReduction(),0F);
        check(shapes.byState(id("honey_block")).boxes().equals(List.of(new calcite.game.Aabb(.0625,0,.0625,.9375,.9375,.9375))),"stock inset honey top");
        // These honey turns stay above or on the inset top. No positive
        // landing is accepted: HoneyBlock.fallOn's sound/event is separate.
        trajectory("cow","honey_block",63.9375,new Vec3(.8,-.08,-.5),0,true,false,6,true);
        trajectory("pig","honey_block",63.9375,new Vec3(.31,0,-.3),0,true,true,5,false);
        trajectory("sheep","honey_block",Math.nextDown(boundary),new Vec3(.25,0,-.31),0,false,true,2,false);
        trajectory("mooshroom","honey_block",boundary,new Vec3(.25,0,-.31),0,false,true,2,false);
        trajectory("cow","honey_block",63.9375,new Vec3(-.25,.8,.3),0,true,false,4,false);
        trajectory("pig","honey_block",64.5,new Vec3(.25,-.12,-.23),0,false,true,2,false);
        trajectory("sheep","honey_block",63.9375,new Vec3(.31,0,-.25),0,true,false,4,false);
        trajectory("cow","soul_sand",63.875,new Vec3(.4,-.08,-.31),0,true,false,6,true);
        trajectory("pig","soul_sand",64.125,new Vec3(-.31,-.25,.36),1,false,false,6,false);
        trajectory("sheep","soul_sand",64.875,new Vec3(.3,-.25,.21),1,false,false,5,false);
        trajectory("mooshroom","soul_sand",63.875,new Vec3(-.25,.8,.3),0,true,false,5,false);
        trajectory("cow","soul_sand",64.125,new Vec3(.31,-.5,-.15),1,false,true,5,false);
        trajectory("pig","soul_sand",Math.nextDown(boundary),new Vec3(.25,0,-.31),0,false,true,2,false);
        trajectory("sheep","soul_sand",boundary,new Vec3(.25,0,-.31),0,false,true,2,false);
        trajectory("cow","soul_sand",64.125,new Vec3(0,-.5,0),7.75,false,false,1,false);
        trajectory("cow","packed_ice",64,new Vec3(.36,-.08,-.23),0,true,false,6,true);
        trajectory("pig","blue_ice",64.25,new Vec3(-.3,-.25,.22),1,false,false,6,false);
        trajectory("sheep","packed_ice",64,new Vec3(.2,.35,-.18),0,true,false,5,false);
        trajectory("mooshroom","blue_ice",64.25,new Vec3(-.25,-.5,.2),1,false,true,5,false);
        trajectory("cow","blue_ice",64.25,new Vec3(0,-.5,0),7.75,false,false,1,false);
        trajectory("cow","stone",64,new Vec3(.4,-.08,-.31),0,true,false,6,false);
        trajectory("pig","dirt",64.25,new Vec3(-.31,-.25,.36),1,false,false,6,true);
        trajectory("sheep","grass_block",64.5,new Vec3(.2,-.8,.21),1,false,false,4,false);
        trajectory("mooshroom","bedrock",64,new Vec3(-.25,.4,.3),0,true,false,5,false);
        trajectory("cow","stone",64.25,new Vec3(.31,-.5,-.15),1,false,true,5,false);
        trajectory("pig","dirt",64,new Vec3(.003,0,-.031),0,true,true,5,false);
        trajectory("cow","stone",64.25,new Vec3(.2,-.5,.2),7.75,false,false,1,false);
        for(String kind:List.of("partial","slime","edge","ceiling","fluid","attributes","peer","ice","mixed","soulattrs","soulmixed","soulwater","soulstack","honeyprior","honeydescent","honeyfall","honeymixed","honeywater"))refused(kind);
        honeyStickyRefused();
        System.out.println("ResidentFloorCarryTest: twenty-seven live floor trajectories (112 ticks incl 25 honey, 32 soul sand and 23 packed/blue ice), four reopens and nineteen refused witnesses; exact horizontal, vertical, ground, fall and health Anvil state");
    }
}
