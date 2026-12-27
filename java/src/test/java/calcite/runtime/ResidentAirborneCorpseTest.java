package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** CAL-3051 residual dry corpse position, carry and fall state on the stock owner. */
public final class ResidentAirborneCorpseTest {
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final ChunkPos C=new ChunkPos(0,0),E=new ChunkPos(1,0);
    private static final UUID UUID1=new UUID(3051,71);
    private static final double AIR=(double)(1F-(1F-.91F)*1F),UP=(double)(1F-(1F-.98F)*1F);
    private static final double GROUND=(double)((1F-(1F-.6F)*1F)*(1F-(1F-.91F)*1F));
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private static int id(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static void check(boolean yes,String message){if(!yes)throw new AssertionError(message);}
    private static void same(double got,double want){check(Double.doubleToRawLongBits(got)==Double.doubleToRawLongBits(want),got+" != "+want);}
    private static void same(Vec3 got,Vec3 want){same(got.x(),want.x());same(got.y(),want.y());same(got.z(),want.z());}
    private static ListTag vector(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static Vec3 vector(Tag tag){
        var t=((ListTag)tag).elements();return new Vec3(((DoubleTag)t.get(0)).value(),((DoubleTag)t.get(1)).value(),((DoubleTag)t.get(2)).value());
    }
    private static Vec3 at(double y){return new Vec3(8.5,y,8.5);}
    private static double snap(double v){return (Math.abs(v)<.003?0.0:v)+0.0;}
    private static CompoundTag body(String species,Vec3 p,Vec3 v,double fall,boolean ground,boolean noGravity,int death){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+species));f.put("UUID",LiveItemEntities.uuidTag(UUID1));
        f.put("Pos",vector(p));f.put("Motion",vector(v));f.put("fall_distance",new DoubleTag(fall));
        f.put("Health",new FloatTag(0));f.put("OnGround",new ByteTag((byte)(ground?1:0)));
        f.put("DeathTime",new ShortTag((short)death));
        if(noGravity)f.put("NoGravity",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    private static void verify(LiveItemEntities owner,ItemEntityAnvil disk,Vec3 p,Vec3 v,double fall,boolean ground,int death)throws Exception{
        var mob=owner.mobViews().stream().filter(m->m.uuid().equals(UUID1)).findFirst().orElseThrow();
        same(mob.position(),p);same(mob.velocity(),v);same(mob.health(),0);check(mob.ground()==ground,"live ground");
        var col=ChunkPos.containing(p.x(),p.z());
        var f=disk.read(col).entities().stream().filter(r->LiveItemEntities.uuidTag(UUID1).equals(r.children().get("UUID")))
                .findFirst().orElseThrow().children();
        same(vector(f.get("Pos")),p);same(vector(f.get("Motion")),v);same(((DoubleTag)f.get("fall_distance")).value(),fall);
        same(((FloatTag)f.get("Health")).value(),0);
        check((((ByteTag)f.get("OnGround")).value()!=0)==ground,"saved ground");
        check(((ShortTag)f.get("DeathTime")).value()==death,"death age");
    }
    private static LiveItemEntities open(TicketedStockLevel level,ItemEntityAnvil disk,List<ChunkPos> cols,boolean floor,String obstacle)throws Exception{
        level.settleBetweenTicks();
        for(var c:cols){level.startWork(c,true);level.startWork(c,false);}
        for(var c:cols){
            var world=level.editable(c).orElseThrow().world();
            if(floor)for(int x=0;x<16;x++)for(int z=0;z<16;z++){
                world.setBlock(x,62,z,id("stone"));world.setBlock(x,63,z,id("stone"));
            }
            if(c.equals(C)&&!obstacle.isEmpty())world.setBlock(10,76,8,id(obstacle));
        }
        var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{});
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int limit){throw new AssertionError();}
            public void event(BlockPos p,int type,int data){throw new AssertionError();}
            public void sound(BlockPos p,String id){throw new AssertionError();}
            public void blockChanged(BlockPos p){throw new AssertionError();}
        },new Random(1),1,2,false,true,true);
        var physics=new LiveItemPhysics(level,shapes,-64,320,play,true,true);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));
        var owner=new LiveItemEntities(physics,disk,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
        owner.bindBodySeeds(new RegionCounters.Seeds(3051L,0),()->1234L);
        for(var c:cols)owner.activate(c);
        return owner;
    }
    private static void clean(Path root)throws Exception{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    private static void trajectory(String species,Vec3 p,Vec3 v,double fall,boolean ground,boolean noGravity,boolean floor,boolean seam,int ticks,boolean reopen)throws Exception{
        Path root=Files.createTempDirectory("resident-airborne-corpse");
        try{
            var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(C,List.of(body(species,p,v,fall,ground,noGravity,0)),0,()->{});
            int span=reopen?2:ticks;
            for(int first=1;first<=ticks;first+=span){
                if(first!=1)disk=new ItemEntityAnvil(root);
                try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(C);
                    var other=seam?level.holdSpawn(E):null){
                    var owner=open(level,disk,seam?List.of(C,E):List.of(C),floor,"");
                    var rng=owner.bodyRandomState(UUID1).orElseThrow();
                    for(int tick=first;tick<=Math.min(ticks,first+span-1);tick++){
                        var from=ChunkPos.containing(p.x(),p.z());
                        Vec3 ask=new Vec3(snap(v.x()),snap(v.y()),snap(v.z()));
                        double across=ground?GROUND:AIR;double gap=64-p.y();
                        ground=floor&&ask.y()<gap;
                        Vec3 next=new Vec3(p.x()+ask.x(),p.y()+(ground?gap:ask.y()),p.z()+ask.z());
                        double dy=next.y()-p.y();if(dy<0)fall-=dy;
                        check(!ground||fall==0,"fixture cannot promote positive-fall landing");
                        if(ground)fall=0;
                        p=next;v=new Vec3(ask.x()*across,((ground?0:ask.y())-(noGravity?0:.08))*UP,ask.z()*across);
                        owner.tick(List.of(from),tick,2);owner.flush(tick,()->{});
                        verify(owner,disk,p,v,fall,ground,tick);
                        if(!ChunkPos.containing(p.x(),p.z()).equals(C))check(disk.read(C).entities().isEmpty(),"source corpse row retained");
                        check(owner.bodyRandomState(UUID1).orElseThrow().equals(rng),"corpse travel drew body RNG");
                    }
                }
            }
        }finally{clean(root);}
    }
    private static void stationary(String species,double y,Vec3 v,double fall,boolean ground,boolean noGravity,boolean floor,int ticks,boolean reopen)throws Exception{
        Path root=Files.createTempDirectory("resident-noai-corpse");
        try{
            var disk=new ItemEntityAnvil(root);Vec3 p=at(y);
            var f=new LinkedHashMap<>(body(species,p,v,fall,ground,noGravity,0).children());f.put("NoAI",new ByteTag((byte)1));
            disk.initializeIfAbsent(C,List.of(new CompoundTag(f)),0,()->{});
            int span=reopen?2:ticks;
            for(int first=1;first<=ticks;first+=span){
                if(first!=1)disk=new ItemEntityAnvil(root);
                try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(C)){
                    var owner=open(level,disk,List.of(C),floor,"");
                    var rng=owner.bodyRandomState(UUID1).orElseThrow();
                    for(int tick=first;tick<=Math.min(ticks,first+span-1);tick++){
                        // ai_start_as snaps; the NoAI travel gate prevents
                        // move_relative, gravity, friction and ground rewrite.
                        v=new Vec3(snap(v.x()),snap(v.y()),snap(v.z()));
                        owner.tick(List.of(C),tick,2);owner.flush(tick,()->{});
                        verify(owner,disk,p,v,fall,ground,tick);
                        check(owner.bodyRandomState(UUID1).orElseThrow().equals(rng),"NoAI corpse RNG draw");
                    }
                }
            }
        }finally{clean(root);}
    }
    private static void refused(String kind)throws Exception{
        Path root=Files.createTempDirectory("resident-airborne-corpse-refused");
        try{
            var disk=new ItemEntityAnvil(root);
            boolean noAiFall=kind.equals("noaiFall"),babyZombie=kind.equals("babyZombie");
            boolean landing=kind.equals("landing"),edge=kind.equals("edge"),retire=kind.equals("retire");
            Vec3 p=edge?new Vec3(15.7,75,8.5):at(noAiFall?64:landing?64.25:75);
            Vec3 v=new Vec3(noAiFall?.0029:.4,landing?-.5:.125,-.2);double fall=1;
            var f=new LinkedHashMap<>(body(babyZombie?"zombie":"cow",p,v,fall,noAiFall,true,retire?19:0).children());
            if(noAiFall)f.put("NoAI",new ByteTag((byte)1));
            if(babyZombie)f.put("IsBaby",new ByteTag((byte)1));
            if(kind.equals("attrs"))f.put("attributes",new ListTag(10,List.of()));
            var rows=new ArrayList<CompoundTag>();rows.add(new CompoundTag(f));
            if(kind.equals("opaque"))rows.add(new CompoundTag(Map.of("id",new StringTag("minecraft:oak_boat"),
                    "UUID",LiveItemEntities.uuidTag(new UUID(3051,72)),"Pos",vector(new Vec3(7,79,7)),"Motion",vector(ZERO))));
            disk.initializeIfAbsent(C,rows,0,()->{});
            try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(C)){
                var owner=open(level,disk,List.of(C),landing||noAiFall,switch(kind){case "web"->"cobweb";case "water"->"water";default->"";});
                owner.tick(List.of(C),1,2);owner.flush(1,()->{});
                if(retire)check(owner.mobViews().stream().noneMatch(m->m.uuid().equals(UUID1))&&disk.read(C).entities().isEmpty(),"final death moved or retained");
                else verify(owner,disk,p,v,fall,noAiFall,1);
            }
        }finally{clean(root);}
    }
    public static void main(String[] args)throws Exception{
        if(args.length==1&&Arrays.equals(args,new String[]{"--noai"})){
            stationary("cow",75,new Vec3(.0029,-.003,-.0029),4.25,false,false,false,1,false);
            return;
        }
        trajectory("zombie",at(75),new Vec3(.4,-.25,-.31),4.25,false,false,false,false,4,true);
        trajectory("zombie",at(75),new Vec3(-.3,.4,.21),1,false,true,false,false,4,false);
        trajectory("zombie",at(64.25),new Vec3(.2,-.25,.2),0,false,true,true,false,1,false);
        stationary("cow",75,new Vec3(.0029,-.003,-.0029),4.25,false,false,false,4,true);
        stationary("pig",75,new Vec3(-.003,.0029,.003),1,false,true,false,3,false);
        stationary("sheep",64,new Vec3(.0029,-.0029,-.003),0,true,false,true,3,false);
        stationary("zombie",75,new Vec3(.0029,-.0029,.125),1,false,false,false,3,false);
        trajectory("cow",at(75),new Vec3(.4,-.25,-.31),4.25,false,false,false,false,5,true);
        trajectory("pig",at(75),new Vec3(0,.4,0),1,false,true,false,false,5,false);
        trajectory("sheep",at(75),new Vec3(.0029,-.003,.003),1,false,false,false,false,4,false);
        trajectory("mooshroom",at(75),new Vec3(.4,-.5,-.2),1,false,true,false,false,4,false);
        trajectory("cow",at(75),new Vec3(1.2,-.3,0),.5,false,false,false,false,2,false);
        trajectory("pig",at(64.25),new Vec3(.2,-.25,.2),0,false,true,true,false,1,false);
        trajectory("sheep",at(64),new Vec3(.31,.4,-.25),0,true,false,true,false,3,false);
        trajectory("mooshroom",at(64),ZERO,0,true,true,true,false,3,false);
        trajectory("cow",at(64),new Vec3(.3,-.5,.2),0,true,true,true,false,4,false);
        trajectory("pig",new Vec3(15.7,75,8.5),new Vec3(.4,.125,0),0,false,true,false,true,4,true);
        for(String kind:List.of("landing","edge","noaiFall","babyZombie","attrs","opaque","web","water","retire"))refused(kind);
        System.out.println("ResidentAirborneCorpseTest: seventeen dry trajectories/57 turns incl zombie and NoAI, four cold reopen paths, signed snap/NoGravity and seam, fall NBT and death age, nine refusals including final death; no body RNG draw");
    }
}
