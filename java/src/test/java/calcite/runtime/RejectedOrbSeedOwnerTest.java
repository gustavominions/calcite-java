package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

public final class RejectedOrbSeedOwnerTest {
    static final long NOW=1511;
    static final String HASH="a89309a14d170cd26dc23cd81673859356f5a6c42fb49c7e0e13aaccca945df9";
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static final class Air implements LiveItemEntities.World,calcite.game.ExperienceOrb.World{
        public boolean available(ChunkPos p){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,v,false);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<calcite.game.BodyKinematics.Contact> blocks(calcite.game.Aabb box){return List.of();}
    }
    static Vec3 at(int i){return new Vec3(4.5+16*i,64,7.5);}
    static ChunkPos col(int i){return new ChunkPos(i,0);}
    static UUID uuid(int i){return new UUID(34,i+1);}
    static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    static CompoundTag row(int i,Tag pos){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:experience_orb"),
            "UUID",LiveItemEntities.uuidTag(uuid(i)),"Pos",pos,"Motion",vec(new Vec3(0,0,0)),
            "Rotation",new ListTag(5,List.of(new FloatTag(17),new FloatTag(0))),"Value",new ShortTag((short)3)));
    }
    static List<CompoundTag> rows(int i){
        Tag bad=switch(i){
            case 0->vec(new Vec3(Double.NaN,64,7.5));
            case 1->new ListTag(5,List.of(new FloatTag((float)at(i).x()),new FloatTag(Float.NaN),new FloatTag(7.5F)));
            default->new ListTag(6,List.of(new DoubleTag(at(i).x()),new DoubleTag(64),new DoubleTag(Double.NaN),new DoubleTag(9)));
        };
        return List.of(row(i,bad),row(i,vec(at(i))));
    }
    static LiveItemEntities owner(ItemEntityAnvil disk,StockEntityIds ids,RegionCounters.Seeds seeds){
        var live=new LiveItemEntities(new Air(),disk,ids,()->{throw new AssertionError("fallback UUID");});
        if(seeds!=null)live.bindBodySeeds(seeds,()->NOW);return live;
    }
    static void run(Path dir,int mode,StringBuilder trace)throws Exception{
        var disk=new ItemEntityAnvil(dir);
        for(int i=0;i<3;i++)disk.initializeIfAbsent(col(i),rows(i),0,()->{});
        var ids=new StockEntityIds();var seeds=new RegionCounters.Seeds(mode==0?123456L:null,mode==2?0:345678L);
        var live=owner(disk,ids,seeds);
        for(int cycle=0;cycle<2;cycle++){
            for(int i=0;i<3;i++){
                live.activate(col(i));eq(disk.read(col(i)).entities(),rows(i));
                var pos=i;var orb=live.pluginEntities(p->true).stream().filter(e->e.uuid().equals(uuid(pos))).findFirst().orElseThrow();
                eq(orb.position(),at(i));eq(live.pluginEntities(p->true).size(),i+1);
                trace.append(mode+":"+cycle+":"+i+":"+orb.entity()+":"+live.bodyRandomState(uuid(i)).orElseThrow().seed()+":"+seeds.snapshot().next()+"\n");
                var before=seeds.snapshot();live.activate(col(i));eq(seeds.snapshot(),before);
            }
            if(cycle==0)for(int i=0;i<3;i++)live.unload(col(i));
        }
        trace.append(mode+":terminal:"+ids.getAsInt()+":"+seeds.snapshot().next()+"\n");
        for(int i=0;i<3;i++)live.drop(null,new Stack(StockItemData.id("minecraft:apple"),1,List.of()),at(i),new Vec3(0,0,0),0).orElseThrow();
        live.flush(1511,()->{});
        var reopened=new ItemEntityAnvil(dir);
        for(int i=0;i<3;i++){
            var saved=reopened.read(col(i)).entities();
            eq(saved.getFirst(),rows(i).getFirst());eq(saved.size(),3);
            eq(saved.stream().filter(r->new StringTag("minecraft:experience_orb").equals(r.children().get("id"))).count(),2L);
            live.unload(col(i));
        }
        var again=owner(reopened,new StockEntityIds(),new RegionCounters.Seeds(4L,0));
        for(int i=0;i<3;i++)again.activate(col(i));
        eq(again.orbViews().size(),3);
    }
    static void controls(Path dir)throws Exception{
        var disk=new ItemEntityAnvil(dir);disk.initializeIfAbsent(col(0),rows(0),0,()->{});
        var ids=new StockEntityIds();var unbound=owner(disk,ids,null);unbound.activate(col(0));
        eq(unbound.bodyRandomState(uuid(0)).isEmpty(),true);eq(ids.getAsInt(),2);
        var samples=List.of(
            row(0,vec(new Vec3(Double.POSITIVE_INFINITY,64,7.5))),
            row(0,new ListTag(6,List.of(new DoubleTag(Double.NaN),new DoubleTag(64)))),
            row(0,new ListTag(6,List.of(new DoubleTag(4.5),new DoubleTag(64),new DoubleTag(7.5),new DoubleTag(Double.NaN)))),
            new CompoundTag(Map.of("id",new StringTag("mod:unknown"),"Pos",vec(new Vec3(Double.NaN,64,7.5)))),
            new CompoundTag(Map.of("id",new StringTag("minecraft:experience_orb"),"Pos",vec(at(0)))),
            row(0,vec(at(0))));
        var source=new ItemEntityAnvil(dir.resolve("controls"));source.initializeIfAbsent(col(0),samples,0,()->{});
        ids=new StockEntityIds();var seeds=new RegionCounters.Seeds(null,345678);
        var before=RegionCounters.Seeds.fromState(seeds.snapshot());before.take(1,NOW);
        var narrow=owner(source,ids,seeds);narrow.activate(col(0));
        eq(narrow.pluginEntities(p->true).getFirst().entity(),1);eq(seeds.snapshot(),before.snapshot());eq(ids.getAsInt(),2);
        var dup=new ItemEntityAnvil(dir.resolve("dup"));dup.initializeIfAbsent(col(0),List.of(rows(0).getFirst(),rows(0).getLast(),rows(0).getLast()),0,()->{});
        try{owner(dup,new StockEntityIds(),new RegionCounters.Seeds(4L,0)).activate(col(0));throw new AssertionError("duplicate live UUID accepted");}
        catch(java.io.IOException expected){eq(expected.getMessage(),"duplicate or invalid orb identity");}
        eq(dup.read(col(0)).entities().size(),3);
    }
    public static void main(String[] args)throws Exception{
        var trace=new StringBuilder();var dir=Files.createTempDirectory("rejected-orb-seeds");
        try{for(int m=0;m<3;m++)run(dir.resolve("m"+m),m,trace);controls(dir.resolve("plain"));}
        finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        eq(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(trace.toString().getBytes(StandardCharsets.US_ASCII))),HASH);
        if(args.length==1&&args[0].equals("--witness"))System.out.print(trace);
        else System.out.println("21 native rejected-orb ID/body seed receipts exact, nine physical column writes/reopens: "+HASH);
    }
}
