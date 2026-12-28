package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Actual default stock resident movement across a dry half-block step. */
public final class ResidentStepCarryTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID ID=new UUID(1829,1785);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final double HALF=(double)(.9F/2F);
    private static final float AIR=1F-(1F-.91F)*1F, CONTACT=1F-(1F-.6F)*1F;
    private static final double UP=(double)(1F-(1F-.98F)*1F);
    private record Case(String species,int axis,int sign,double y,double vy,double across,
                        boolean entryGround,boolean noGravity,boolean tall,boolean ceiling,boolean second,int ticks){}
    private static final List<Case> CASES=List.of(
            new Case("cow",0,1,64,-.08,.8,true,false,false,false,false,3),
            new Case("pig",0,-1,64,-.08,.8,true,true,false,false,false,3),
            new Case("sheep",2,1,64,-.08,.8,true,true,false,false,false,3),
            new Case("mooshroom",2,-1,64,-.08,.8,true,false,false,false,false,3),
            new Case("cow",0,-1,64.75,-.8,.8,false,false,false,false,false,2),
            new Case("pig",2,1,64.25,-.5,.8,false,true,false,false,false,2),
            new Case("sheep",0,1,64.75,-.8,.8,false,true,false,false,false,2),
            new Case("mooshroom",2,-1,64.25,-.5,.8,false,false,false,false,false,2),
            new Case("cow",0,1,64,0,.8,true,false,false,false,false,2),
            new Case("pig",2,-1,64,0,.8,true,true,false,false,false,2),
            new Case("cow",0,1,64,-.08,1.6,true,false,false,false,true,3),
            new Case("sheep",2,-1,64,-.08,1.6,true,true,false,false,true,3),
            new Case("cow",0,1,64,-.08,.8,true,false,true,false,false,1),
            new Case("pig",2,-1,64,-.08,.8,true,true,true,false,false,1),
            new Case("cow",0,1,64,-.08,.8,true,false,false,true,false,1));
    private static void check(boolean pass,String why){if(!pass)throw new AssertionError(why);}
    private static void raw(double actual,double wanted,String why){
        check(Double.doubleToRawLongBits(actual)==Double.doubleToRawLongBits(wanted),why+" "+actual+" != "+wanted);}
    private static void raw(Vec3 actual,Vec3 wanted,String why){
        raw(actual.x(),wanted.x(),why+" x");raw(actual.y(),wanted.y(),why+" y");raw(actual.z(),wanted.z(),why+" z");}
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static int id(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static int slab(String type,boolean wet){
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:stone_slab"),
                "properties",new CompoundTag(Map.of("type",new StringTag(type),"waterlogged",new StringTag(Boolean.toString(wet)))))));
    }
    private static Vec3 along(Case c,double a,double dy){return new Vec3(c.axis==0?a:0,dy,c.axis==2?a:0);}
    private static Vec3 start(Case c){return new Vec3(8.5,c.y,8.5);}
    private static double at(Vec3 p,int axis){return axis==0?p.x():p.z();}
    private static CompoundTag row(Case c,Vec3 p,Vec3 v){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:"+c.species),"UUID",LiveItemEntities.uuidTag(ID),
                "Pos",vec(p),"Motion",vec(v),"fall_distance",new DoubleTag(0),
                "OnGround",new ByteTag((byte)(c.entryGround?1:0)),"NoGravity",new ByteTag((byte)(c.noGravity?1:0)),
                "Health",new FloatTag(4),"PersistenceRequired",new ByteTag((byte)1)));
    }
    private static void terrain(TicketedStockLevel level,Case c,boolean wet)throws Exception{
        var w=level.editable(COL).orElseThrow().world();
        for(int x=0;x<16;x++)for(int z=0;z<16;z++){
            w.setBlock(x,62,z,id("stone"));w.setBlock(x,63,z,id("stone"));
            int axis=c.axis==0?x:z;
            boolean slabSide=c.sign>0?axis>=9:axis<=7;
            if(slabSide){
                boolean tall=c.tall||c.second&&(c.sign>0?axis>=11:axis<=5);
                w.setBlock(x,64,z,slab(tall?"top":"bottom",wet));
            }
            if(c.ceiling)w.setBlock(x,65,z,slab("top",false));
        }
    }
    private static void verify(LiveItemEntities owner,ItemEntityAnvil disk,Vec3 p,Vec3 v,boolean ground,String label)throws Exception{
        var m=owner.mobViews().stream().filter(n->ID.equals(n.uuid())).findFirst().orElseThrow();
        raw(m.position(),p,label+" live position");raw(m.velocity(),v,label+" live motion");
        check(m.ground()==ground&&m.health()==4F,label+" living health/ground");
        var tag=disk.read(COL).entities().stream().filter(n->ID.equals(LiveItemEntities.uuid(n.children().get("UUID")))).findFirst().orElseThrow().children();
        check(tag.get("Pos").equals(vec(p))&&tag.get("Motion").equals(vec(v)),label+" physical motion");
        raw(((DoubleTag)tag.get("fall_distance")).value(),0,label+" fall");
        check((((ByteTag)tag.get("OnGround")).value()!=0)==ground,label+" physical ground");
    }
    private static double snap(double d){return (Math.abs(d)<.003?0.0:d)+0.0;}
    private static void run(Case c,Path root)throws Exception{
        Vec3 p=start(c),v=along(c,c.sign*c.across,c.vy);
        boolean ground=c.entryGround;
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(row(c,p,v)),0,()->{});
        // Save and reopen every tick. All positions/admitted terrain are
        // real held worlds, never a replacement physics fixture.
        for(int tick=1;tick<=c.ticks;tick++){
            if(tick>1)disk=new ItemEntityAnvil(root);
            try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(COL)){
                level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
                terrain(level,c,false);
                var owner=ResidentWaterFallTest.residents(level,disk,true);
                double by=snap(v.y()),h=snap(at(v,c.axis));
                // Native Body.step_up: first candidate 0.5F lets the
                // resident across the slab; a top slab's 1.0 is too
                // high. Under the low ceiling raising 0.5 can't
                // improve lateral travel, so the original clip wins.
                boolean blocked=c.tall||c.ceiling;
                double target=p.y();
                if(tick==1)target=blocked?64:64.5;
                else if(c.second&&tick==2)target=65;
                double dy=target-p.y();
                double move=h;
                if(blocked)move=c.sign>0?Math.min(h,9-(at(p,c.axis)+HALF)):Math.max(h,8-(at(p,c.axis)-HALF));
                boolean hit=Math.abs(move-h)>=(double)1e-5F;
                double mx=hit?-h*0.0:h;
                double vy=by!=dy&&(by!=0||hit)?(0.0-by)*1.0*0.0:by;
                double drag=(double)((ground?CONTACT:1F)*AIR);
                ground=by!=dy&&by<0;
                p=new Vec3(p.x()+(c.axis==0?move:0),p.y()+dy,p.z()+(c.axis==2?move:0));
                v=along(c,mx*drag,(vy-(c.noGravity?0:.08))*UP);
                owner.tick(List.of(COL),tick,2);owner.flush(tick,()->{});
                verify(owner,disk,p,v,ground,c+" tick "+tick);
            }
        }
    }
    private static void refusedGeometry()throws Exception{
        var c=CASES.getFirst();
        try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{});
            var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int limit){throw new AssertionError();}
                public void event(BlockPos p,int kind,int data){throw new AssertionError();}
                public void sound(BlockPos p,String id){throw new AssertionError();}
                public void blockChanged(BlockPos p){throw new AssertionError();}
            },new Random(1),1,2,false,true,true);
            var physics=new LiveItemPhysics(level,shapes,-64,320,play,true,true);
            physics.residentFluids(new LiveFluidCurrents(play,fluids));
            var wanted=along(c,c.sign*c.across,c.vy);
            terrain(level,c,true);
            check(physics.simpleDryNeutralShapeCarry(start(c),.9F,1.4F,wanted,true)==null,"waterlogged witness refused");
            terrain(level,c,false);
            check(physics.simpleDryNeutralShapeCarry(start(c),.9F,1.4F,wanted,true)!=null,"ordinary dry shape admitted");
            var w=level.editable(COL).orElseThrow().world();
            w.setBlock(10,63,8,id("honey_block"));
            check(physics.simpleDryNeutralShapeCarry(start(c),.9F,1.4F,wanted,true)==null,"special factor refused");
            w.setBlock(10,63,8,id("stone"));
            check(physics.simpleDryNeutralShapeCarry(new Vec3(13.9,64,8.5),.9F,1.4F,wanted,true)==null,"absent owner refused");
            check(physics.simpleDryNeutralShapeCarry(new Vec3(9.5,64.25,8.5),.9F,1.4F,wanted,true)==null,"initial deep overlap refused");
        }
    }
    public static void main(String[] args)throws Exception{
        var catalog=MovementShapeCatalog.builtin();
        check(catalog.byState(slab("bottom",false)).boxes().equals(List.of(new Aabb(0,0,0,1,.5,1))),"bottom slab collision");
        check(catalog.byState(slab("top",false)).boxes().equals(List.of(new Aabb(0,.5,0,1,1,1))),"top slab collision");
        refusedGeometry();
        Path root=Files.createTempDirectory("native-resident-steps");
        try{
            for(int i=0;i<CASES.size();i++)run(CASES.get(i),root.resolve("case-"+i));
            System.out.println(CASES.size()+" native slab step cases across four stock adults; "+CASES.stream().mapToInt(Case::ticks).sum()+" physical turns/reopens, four witness refusals");
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
