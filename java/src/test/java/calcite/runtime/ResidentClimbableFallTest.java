package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.game.FlowingFluid.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** Native mob.inside_walk_resolved, first center-inside clamp before check_fall_dy. */
public final class ResidentClimbableFallTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final float W=.9F,H=1.4F;
    private static int id(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static void check(boolean yes,String detail){if(!yes)throw new AssertionError(detail);}
    private static void same(double got,double want){check(Double.doubleToRawLongBits(got)==Double.doubleToRawLongBits(want),got+" != "+want);}
    private static final class Cells implements FluidCurrents.Blocks {
        BlockPos at;
        int state=id("vine");
        public int state(BlockPos pos){return pos.equals(at)?state:0;}
        public Liquid fluid(int state){return new Liquid(0,0,false);}
        public int emptyFluid(){return 0;}
        public boolean loaded(int x,int z,int y){return true;}
        public boolean hasFluidSections(int x,int z,int minY,int maxY){return false;}
        public boolean water(int f){return false;}
        public boolean lava(int f){return false;}
        public boolean swimmable(int f){return false;}
        public boolean fluidFlowBlocker(int s){return false;}
        public boolean ice(int s){return false;}
        public boolean sturdy(int s,BlockPos p,Direction d){return false;}
    }
    private static Aabb body(Vec3 p){
        double half=W/2F;
        return new Aabb(p.x()-half,p.y(),p.z()-half,p.x()+half,p.y()+H,p.z()+half);
    }
    private static void touches(Cells c,BlockPos tagged,Vec3 from,Vec3 d,boolean expected){
        c.at=tagged;check(ResidentFallContact.touchesClimbable(c,from,W,H,d,d)==expected,
                "center-inside "+c.state+" "+tagged+" along "+from+" + "+d+" != "+expected);
    }
    private static void geometry(){
        var c=new Cells();
        var block=new BlockPos(0,0,0);
        // Native #climbable contains exactly these nine stock blocks. Unlike
        // water contact, a center hit resets prior distance but cannot erase
        // the downward displacement accumulated later in the tick.
        for(String name:List.of("ladder","vine","scaffolding","weeping_vines","weeping_vines_plant",
                "twisting_vines","twisting_vines_plant","cave_vines","cave_vines_plant")){
            c.state=id(name);
            touches(c,block,new Vec3(.5,1.25,.5),new Vec3(0,-.5,0),true);
            touches(c,block,new Vec3(-.25,1.25,.5),new Vec3(0,-.5,0),false);
            var start=new Vec3(.5,1.25,.5);var d=new Vec3(0,-.5,0);
            var live=ResidentFallContact.afterLiving(c,body(start),start,W,H,d,d,5,false);
            same(live.pendingDistance(),.5);
            var landed=ResidentFallContact.afterLiving(c,body(start),start,W,H,d,d,5,true);
            same(landed.landedDistance().orElseThrow(),.5);
            var nonliving=ResidentFallContact.after(c,body(start),d,d,5,false);
            same(nonliving.pendingDistance(),5.5);
        }
        c.state=id("vine");
        touches(c,block,new Vec3(.5,1.25,.5),new Vec3(0,-.25,0),false); // exactly ends at entering face, clip t==1 is excluded
        touches(c,block,new Vec3(1,.5,.5),new Vec3(0,0,0),true); // both faces inclusive at origin
        touches(c,block,new Vec3(-.5,.5,.5),new Vec3(1,0,0),true);
        touches(c,block,new Vec3(.5,.5,-.5),new Vec3(0,0,1),true);
        touches(c,block,new Vec3(1.5,.5,.5),new Vec3(-1,0,0),true);
        touches(c,block,new Vec3(.5,.5,1.5),new Vec3(0,0,-1),true);
        // Native remembers first body contact even if its center missed,
        // so the later horizontal leg must not reinterpret that same Inside.
        touches(c,block,new Vec3(-.2,1.125,.5),new Vec3(.7,-.5,0),false);
        touches(c,block,new Vec3(-.8,1.125,.5),new Vec3(1.3,-.5,0),true);
        // The axis tie/order belongs to the originally requested movement,
        // not the displacement that survived collision.
        c.at=block;var side=new Vec3(-.8,.5,-.2);var clipped=new Vec3(1.3,0,.7);
        check(!ResidentFallContact.touchesClimbable(c,side,W,H,clipped,clipped),"x first: side is recorded before center");
        check(ResidentFallContact.touchesClimbable(c,side,W,H,new Vec3(.2,0,2),clipped),"z first despite shorter actual z");
        touches(c,new BlockPos(-17,-12,-17),new Vec3(-16.5,-10.75,-16.5),new Vec3(0,-.5,0),true);
        // Shared sixteen-step budget, with the native endpoint fallback.
        touches(c,new BlockPos(0,5,0),new Vec3(.5,30.5,.5),new Vec3(0,-30,0),false);
        touches(c,block,new Vec3(.5,30.5,.5),new Vec3(0,-30,0),true);
        // The ordinary climbable path must not acquire the separate collision,
        // stuck movement or portal rules of unsupported effect categories.
        for(String name:List.of("stone","cobweb","sweet_berry_bush","end_portal","end_gateway","powder_snow")){
            c.state=id(name);
            touches(c,block,new Vec3(.5,1.25,.5),new Vec3(0,-.5,0),false);
        }
        System.out.println("ResidentClimbableFallTest: nine stock tag states, signed center contacts, strict entry, first-contact and budget checks");
    }
    private static ListTag vector(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static double saveFall(ItemEntityAnvil store)throws Exception{
        return ((DoubleTag)store.read(COL).entities().getFirst().children().get("fall_distance")).value();
    }
    private static void physical(String name,int state,double x,boolean reset)throws Exception{
        var root=Files.createTempDirectory("resident-climbable");
        try {
            var fields=new LinkedHashMap<String,Tag>();
            fields.put("id",new StringTag("minecraft:"+name));
            fields.put("UUID",LiveItemEntities.uuidTag(new UUID(0,47)));
            fields.put("Pos",vector(x,65.1,8.5));fields.put("Motion",vector(0,-.4,0));
            fields.put("NoGravity",new ByteTag((byte)1)); fields.put("fall_distance",new DoubleTag(7.5));
            if(name.equals("item"))fields.put("Item",new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),"count",new IntTag(1))));
            var store=new ItemEntityAnvil(root);store.initializeIfAbsent(COL,List.of(new CompoundTag(fields)),0,()->{});
            double y,fall;
            try(var level=ResidentWaterFallTest.level(state);var hold=level.holdSpawn(COL)){
                level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
                var owner=ResidentWaterFallTest.residents(level,store,true);
                owner.tick(List.of(COL),1,2);owner.flush(1,()->{});
                y=name.equals("item")?owner.views().getFirst().position().y():owner.mobViews().getFirst().position().y();
                check(y<65&&y>64,"crossed vine's top, airborne "+y);
                double dy=65.1-y;
                fall=(reset?0:7.5)+dy; same(saveFall(store),fall);
            }
            try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
                level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
                store=new ItemEntityAnvil(root);
                var owner=ResidentWaterFallTest.residents(level,store,true);
                owner.tick(List.of(COL),2,2);owner.flush(2,()->{});
                double next=name.equals("item")?owner.views().getFirst().position().y():owner.mobViews().getFirst().position().y();
                check(next<y,"dry continuation");
                same(saveFall(store),fall+(y-next));
            }
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    public static void main(String[] args)throws Exception{
        geometry();
        physical("cow",id("vine"),8.5,true);
        physical("cow",id("vine"),7.8,false);
        physical("cow",0,8.5,false);
        physical("item",id("vine"),8.5,false);
        System.out.println("Four physical Anvil falls: resident center reset, side-only and dry controls, nonliving unchanged, cold dry continuation");
    }
}
