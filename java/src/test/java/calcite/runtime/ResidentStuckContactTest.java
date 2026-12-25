package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.game.FlowingFluid.*;
import calcite.runtime.LiveItemEntities.ResidentStuck;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;

/** CAL-3242 ordinary inside effects and native one-use unstuck_move on dry no-gravity residents. */
public final class ResidentStuckContactTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final float W=.9F,H=1.4F;
    private static int id(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static final int WEB=id("cobweb"),BERRY=id("sweet_berry_bush"),
            RIPE=REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:sweet_berry_bush"),
                    "properties",new CompoundTag(Map.of("age",new StringTag("3"))))));
    private static void check(boolean yes,String detail){if(!yes)throw new AssertionError(detail);}
    private static void same(double got,double want){check(Double.doubleToRawLongBits(got)==Double.doubleToRawLongBits(want),got+" != "+want);}
    private static final class Cells implements FluidCurrents.Blocks {
        final Map<BlockPos,Integer> placed=new HashMap<>();
        public int state(BlockPos pos){return placed.getOrDefault(pos,0);}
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
    private static LiveItemEntities.LivingFall contacts(Cells c,Vec3 feet,Vec3 request,Vec3 delta){
        return ResidentFallContact.afterLivingEffects(c,body(feet),feet,W,H,request,delta,7.5,false);
    }
    private static void geometry(){
        check(REG.commandText(BERRY).equals("minecraft:sweet_berry_bush[age=0]"),"pinned zero-age ID");
        var c=new Cells();var low=new BlockPos(0,0,0);var high=new BlockPos(0,1,0);
        c.placed.put(low,WEB);
        var from=new Vec3(-.2,1.25,.5);var down=new Vec3(0,-.5,0);
        var side=contacts(c,from,down,down);
        check(side.stuck()==ResidentStuck.WEB,"body side web needs no center hit");
        same(side.fall().pendingDistance(),.5);
        var zero=new Vec3(0,0,0);
        c.placed.put(high,BERRY);
        var stationary=contacts(c,new Vec3(.5,.125,.5),zero,zero);
        check(stationary.stuck()==ResidentStuck.YOUNG_BERRY,"z/y/x stationary last row wins");
        same(stationary.fall().pendingDistance(),0);
        var moving=contacts(c,new Vec3(.5,.125,.5),new Vec3(0,-.0625,0),new Vec3(0,-.0625,0));
        check(moving.stuck()==ResidentStuck.WEB,"descending source directional last group wins");
        same(moving.fall().pendingDistance(),.0625);
        c.placed.put(high,RIPE);
        check(contacts(c,new Vec3(.5,.125,.5),zero,zero).stuck()==ResidentStuck.NONE,"unported mature berry mixed guard");
        c.placed.put(high,id("powder_snow"));
        check(contacts(c,new Vec3(.5,.125,.5),zero,zero).stuck()==ResidentStuck.NONE,"unported powder mixed guard");
        c.placed.clear();
        var empty=contacts(c,new Vec3(.5,.125,.5),down,down);
        check(empty.stuck()==ResidentStuck.NONE,"air never arms");
        same(empty.fall().pendingDistance(),8);
        var v=new Vec3(1.3,-1.2,.8);
        var web=ResidentStuck.WEB.scale(v);
        same(web.x(),v.x()*.25);same(web.y(),v.y()*(double).05F);same(web.z(),v.z()*.25);
        var berry=ResidentStuck.YOUNG_BERRY.scale(v);
        same(berry.x(),v.x()*(double).8F);same(berry.y(),v.y()*.75);same(berry.z(),v.z()*(double).8F);
        System.out.println("ResidentStuckContactTest: side-only, ordered web/young berry, exact float multipliers and unsupported mixed guards");
    }
    private static ListTag vector(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static double savedFall(ItemEntityAnvil disk)throws Exception{
        return ((DoubleTag)disk.read(COL).entities().getFirst().children().get("fall_distance")).value();
    }
    private static CompoundTag saved(String kind){
        var fields=new LinkedHashMap<String,Tag>();fields.put("id",new StringTag("minecraft:"+kind));
        fields.put("UUID",LiveItemEntities.uuidTag(new UUID(0,47)));
        fields.put("Pos",vector(8.5,65.1,8.5));fields.put("Motion",vector(0,-.4,0));
        fields.put("NoGravity",new ByteTag((byte)1));fields.put("fall_distance",new DoubleTag(7.5));
        if(kind.equals("item"))fields.put("Item",new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),"count",new IntTag(1))));
        return new CompoundTag(fields);
    }
    private static LiveItemEntities open(TicketedStockLevel level,ItemEntityAnvil disk)throws Exception{
        level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
        return ResidentWaterFallTest.residents(level,disk,true);
    }
    private static void resident(int state,ResidentStuck expected,boolean exit,boolean reopen)throws Exception{
        var root=Files.createTempDirectory("resident-stuck-contact");
        try{
            var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(saved("cow")),0,()->{});
            double y,vy;
            try(var level=ResidentWaterFallTest.level(state);var hold=level.holdSpawn(COL)){
                var owner=open(level,disk);
                owner.tick(List.of(COL),1,2);owner.flush(1,()->{});
                var first=owner.mobViews().getFirst();y=first.position().y();vy=first.velocity().y();
                check(y<65&&y>64,"inside block after first turn "+y);
                same(savedFall(disk),65.1-y);
                check(!disk.read(COL).entities().getFirst().children().containsKey("stuck"),"native transient factor must not save");
                if(!reopen){
                    if(exit)level.editable(COL).orElseThrow().world().setBlock(8,64,8,0);
                    owner.tick(List.of(COL),2,2);owner.flush(2,()->{});
                    var next=owner.mobViews().getFirst();
                    double target=y+expected.scale(new Vec3(0,vy,0)).y();
                    same(next.position().y(),target);same(next.velocity().y(),0);
                    same(next.velocity().x(),0);same(next.velocity().z(),0);
                    same(savedFall(disk),(exit?65.1-y:0)+(y-target));
                }
            }
            if(reopen){
                try(var level=ResidentWaterFallTest.level(state);var hold=level.holdSpawn(COL)){
                    disk=new ItemEntityAnvil(root);var owner=open(level,disk);
                    owner.tick(List.of(COL),2,2);owner.flush(2,()->{});
                    var next=owner.mobViews().getFirst();
                    same(next.position().y(),y+vy); // stale pending stick is not loaded
                    same(savedFall(disk),y-next.position().y());
                }
            }
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static void item()throws Exception{
        var root=Files.createTempDirectory("resident-stuck-nonliving");
        try{
            var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(saved("item")),0,()->{});
            try(var level=ResidentWaterFallTest.level(WEB);var hold=level.holdSpawn(COL)){
                var owner=open(level,disk);owner.tick(List.of(COL),1,2);owner.flush(1,()->{});
                var first=owner.views().getFirst();same(savedFall(disk),7.5+(65.1-first.position().y()));
                owner.tick(List.of(COL),2,2);owner.flush(2,()->{});
                var next=owner.views().getFirst();same(next.position().y(),first.position().y()+first.velocity().y());
                same(savedFall(disk),7.5+(65.1-first.position().y())+(first.position().y()-next.position().y()));
            }
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static void gravityReset()throws Exception{
        var root=Files.createTempDirectory("resident-stuck-gravity-reset");
        try{
            var disk=new ItemEntityAnvil(root);
            var fields=new LinkedHashMap<>(saved("cow").children());fields.remove("NoGravity");
            disk.initializeIfAbsent(COL,List.of(new CompoundTag(fields)),0,()->{});
            try(var level=ResidentWaterFallTest.level(WEB);var hold=level.holdSpawn(COL)){
                var owner=open(level,disk);owner.tick(List.of(COL),1,2);owner.flush(1,()->{});
                var first=owner.mobViews().getFirst();
                check(first.position().y()<65,"ordinary gravity contact");
                same(savedFall(disk),65.1-first.position().y());
            }
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    public static void main(String[] args)throws Exception{
        geometry();
        resident(WEB,ResidentStuck.WEB,false,false);
        resident(BERRY,ResidentStuck.YOUNG_BERRY,false,false);
        resident(WEB,ResidentStuck.WEB,true,false);
        resident(WEB,ResidentStuck.WEB,false,true);
        item();
        gravityReset();
        System.out.println("Six physical Anvil scenes: two-turn web/berry, exit keeps one use, restart drops it, nonliving unchanged, ordinary gravity fall reset");
    }
}
