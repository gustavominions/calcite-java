package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.game.MovementShapeCatalog;
import static calcite.game.AuthoritativeMovement.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.io.*;
import static calcite.runtime.StockSavedSlimeOwnerTest.*;

public final class StockSlimeActiveOwnerTest {
    private static void peer(LiveItemEntities owner,int id,Vec3 at,Mode mode,ResidentHostileSight sight){
        var zero=new Vec3(0,0,0);
        var snap=new Snapshot(new Physics(at,zero,true,false,false,false,null,false),new Angles(0,0),
                new Profile(mode,Abilities.SURVIVAL,Posture.ON_FOOT,Body.PLAYER),at,at,zero,0,0,0,false,0,true,false);
        owner.followSnowballs(new UUID(11,id),id,snap,-1,-1,sight);
    }
    private static long bits(double x){return Double.doubleToRawLongBits(x);}
    private static void run(Path root,int size,long base,List<String[]> lines,int mode)throws Exception{
        var input=new LinkedHashMap<>(row(size,true,false).children());
        input.remove("NoAI");input.put("Motion",vec(new Vec3(0,0,0)));input.put("wasOnGround",new ByteTag((byte)1));
        var disk=new ItemEntityAnvil(root);
        disk.initializeIfAbsent(C,List.of(new CompoundTag(input)),0,()->{});
        var log=new ArrayList<ResidentIdleAmbient.Sound>();
        try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(C)){
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
            int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
            var cells=level.editable(C).orElseThrow().world();
            for(int x=0;x<16;x++)for(int z=0;z<16;z++)cells.setBlock(x,63,z,stone);
            var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{});
            var liquids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                public void event(BlockPos p,int id,int n){throw new AssertionError();}
                public void sound(BlockPos p,String key){throw new AssertionError();}
                public void blockChanged(BlockPos p){throw new AssertionError();}
            },new Random(0),1,2,false,true,true);
            var physics=new LiveItemPhysics(level,shapes,-64,320,play,true,true);physics.residentFluids(new LiveFluidCurrents(play,liquids));
            var ids=new AtomicInteger();var owner=new LiveItemEntities(physics,disk,ids::incrementAndGet,UUID::randomUUID);
            owner.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(base,0),0));
            owner.bindResidentIdleAmbient(log::add);
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)owner.activate(new ChunkPos(x,z));
            eq(owner.mobViews().size(),1);eq(ids.get(),1);
            if(mode==2){
                var a=new Vec3(3.5,68.5,3.5);var b=new Vec3(6.5,68.5,3.5);
                eq(physics.stockSlimeSight(a,b),true);
                cells.setBlock(5,68,3,stone);eq(physics.stockSlimeSight(a,b),false);
                cells.setBlock(5,68,3,0);eq(physics.stockSlimeSight(a,b),true);
                eq(physics.stockSlimeSight(a,new Vec3(70,68.5,3.5)),null);
            }
            for(var l:lines){
                int t=Integer.parseInt(l[2]);
                if(mode==1){
                    if(t<=12||t>=20)peer(owner,100,t<=12?new Vec3(14.5,64,1.5):new Vec3(1.5,64,14.5),Mode.SURVIVAL,ResidentHostileSight.PLAIN);
                    else owner.forgetPlayer(100);
                }else if(mode==2){
                    peer(owner,100,new Vec3(14.5,70,1.5),Mode.SURVIVAL,ResidentHostileSight.PLAIN);
                    peer(owner,101,new Vec3(1.5,64,14.5),Mode.CREATIVE,ResidentHostileSight.PLAIN);
                    peer(owner,102,new Vec3(1.5,64,1.5),Mode.SURVIVAL,new ResidentHostileSight(1,1,ResidentHostileSight.TemptVisibility.PLAIN,0));
                }
                owner.tick(List.of(C),t,2);
                try{
                    var v=owner.mobViews().getFirst();var p=v.position();var d=v.velocity();
                    double[] xyz={p.x(),p.y(),p.z(),d.x(),d.y(),d.z()};
                    for(int j=0;j<xyz.length;j++)eq(bits(xyz[j]),Long.parseUnsignedLong(l[3+j]));
                    eq(Float.floatToRawIntBits(v.yaw()),Integer.parseUnsignedInt(l[9]));eq(v.ground(),Boolean.valueOf(l[10]));
                    eq(owner.bodyRandomState(ID).orElseThrow().seed(),Long.parseLong(l[12]));
                    owner.flush(t,()->{});var save=disk.read(C).entities().getFirst().children();
                    eq(bits(((DoubleTag)save.get("fall_distance")).value()),Long.parseUnsignedLong(l[11]));
                    eq(save.get("Pos"),vec(p));eq(save.get("Motion"),vec(d));
                }catch(Throwable f){throw new AssertionError("size="+size+" seed="+base+" tick="+t,f);}
            }
            if(log.stream().noneMatch(s->s.kind().name().contains(".jump"))||log.stream().noneMatch(s->s.kind().name().contains("squish")))throw new AssertionError(log);
            var before=disk.read(C).entities();var p=owner.mobViews().getFirst().position();
            if(mode==0)cells.setBlock((int)Math.floor(p.x()),(int)Math.floor(p.y()),(int)Math.floor(p.z()),VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:water")));
            else peer(owner,103,p,Mode.SURVIVAL,ResidentHostileSight.PLAIN);
            owner.tick(List.of(C),lines.size()+1,2);owner.flush(lines.size()+1,()->{});eq(owner.mobViews().size(),0);eq(new ItemEntityAnvil(root).read(C).entities(),before);
        }
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("active-slime-");
        try(var r=new BufferedReader(new InputStreamReader(new java.util.zip.GZIPInputStream(Objects.requireNonNull(StockSlimeActiveOwnerTest.class.getResourceAsStream("/calcite/runtime/stock-slime-flat-source.tsv.gz")))))){
            var all=r.lines().map(l->l.split(" ")).toList();
            for(int size:List.of(1,2,4))for(long base:List.of(155L,901L)){
                var picked=all.stream().filter(l->Integer.parseInt(l[0])==size&&Long.parseLong(l[1])==base).toList();
                eq(picked.size(),48);run(root.resolve(size+"-"+base),size,base,picked,0);
                run(root.resolve("excluded-"+size+"-"+base),size,base,picked.subList(0,24),2);
            }
            try(var hunt=new BufferedReader(new InputStreamReader(new java.util.zip.GZIPInputStream(Objects.requireNonNull(StockSlimeActiveOwnerTest.class.getResourceAsStream("/calcite/runtime/stock-slime-pursuit-source.tsv.gz")))))){
                var tracked=hunt.lines().map(l->l.split(" ")).toList();
                eq(tracked.stream().filter(l->l[13].equals("true")).count(),50L);
                for(int size:List.of(1,2,4))for(long base:List.of(155L,901L)){
                    var picked=tracked.stream().filter(l->Integer.parseInt(l[0])==size&&Long.parseLong(l[1])==base).toList();
                    eq(picked.size(),24);run(root.resolve("pursuit-"+size+"-"+base),size,base,picked,1);
                }
            }
        }finally{try(var s=Files.walk(root)){for(var p:s.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("576 native control/travel-kernel frames and physical saves, 6 terrain and 12 contact withdrawals; no full stock AI or chunk request-order claim");
    }
}
