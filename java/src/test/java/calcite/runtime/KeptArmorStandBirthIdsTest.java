package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

public final class KeptArmorStandBirthIdsTest {
    static final String HASH="9567b9f6940ca2b1101c6afdf5d23d907ff993b2a18b7a16c763490a3971a875";
    static final long NOW=1511;
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static class Air implements LiveItemEntities.World,calcite.game.ExperienceOrb.World{
        public boolean available(ChunkPos p){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,v,false);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<calcite.game.BodyKinematics.Contact> blocks(calcite.game.Aabb box){return List.of();}
    }
    static ChunkPos col(int i){return new ChunkPos(i,0);}
    static Vec3 at(int i){return new Vec3(16*i+4.5,64,7.5);}
    static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    static CompoundTag row(String id,Tag... riders){
        var fields=new LinkedHashMap<String,Tag>();fields.put("id",new StringTag(id));
        if(riders.length!=0)fields.put("Passengers",new ListTag(10,List.of(riders)));
        return new CompoundTag(fields);
    }
    static CompoundTag root(int i){
        var bare=i==0?row("minecraft:armor_stand",
            row("minecraft:ender_dragon",row("minecraft:cow")),
            row("mod:unknown",row("minecraft:pig")),row("minecraft:player",row("minecraft:cow")),
            row("minecraft:armor_stand",row("minecraft:pig"))):
            row(":armor_stand",row("armor_stand"),row("ender_dragon"),row("player",row("minecraft:chicken")),
                row("minecraft:Bad"),new CompoundTag(Map.of()),row("minecraft:player"));
        var f=new LinkedHashMap<>(bare.children());f.put("Pos",vec(at(i)));f.put("UUID",LiveItemEntities.uuidTag(new UUID(9,9)));f.put("opaque",new LongTag(2942));
        return new CompoundTag(f);
    }
    static Stack apple()throws Exception{return new Stack(StockItemData.id("minecraft:apple"),1,List.of());}
    static UUID itemUuid(int i){return new UUID(70,i+1);}
    static CompoundTag item(int i)throws Exception{
        return new CompoundTag(Map.of("id",new StringTag("minecraft:item"),"UUID",LiveItemEntities.uuidTag(itemUuid(i)),
            "Pos",vec(at(i)),"Motion",vec(new Vec3(0,0,0)),"Rotation",new ListTag(5,List.of(new FloatTag(17),new FloatTag(0))),
            "Item",Objects.requireNonNull(StockItemData.toSavedPlay(apple()))));
    }
    static List<CompoundTag> rows(int i)throws Exception{
        return List.of(root(i),row("mod:unknown",row("minecraft:armor_stand")),row("minecraft:player",row("minecraft:armor_stand")),
            new CompoundTag(Map.of("id",new IntTag(7))),row("minecraft:Armor_Stand"),item(i));
    }
    static LiveItemEntities owner(ItemEntityAnvil store,StockEntityIds ids,RegionCounters.Seeds seeds,boolean bind){
        var result=new LiveItemEntities(new Air(),store,ids,()->{throw new AssertionError("fallback uuid");});
        result.bindBodySeeds(seeds,()->NOW);if(bind)result.bindKeptArmorStandRoots();return result;
    }
    static void run(Path dir,int mode,StringBuilder trace)throws Exception{
        var store=new ItemEntityAnvil(dir);for(int i=0;i<2;i++)store.initializeIfAbsent(col(i),rows(i),0,()->{});
        var ids=new StockEntityIds();var seeds=new RegionCounters.Seeds(mode==0?123456L:null,mode==2?0:345678L);
        var live=owner(store,ids,seeds,true);
        for(int cycle=0;cycle<2;cycle++){
            for(int i=0;i<2;i++){
                live.activate(col(i));eq(store.read(col(i)).entities(),rows(i));
                int pos=i;var resident=live.views().stream().filter(v->v.uuid().equals(itemUuid(pos))).findFirst().orElseThrow();
                trace.append(mode+":"+cycle+":"+i+":"+resident.entity()+":"+live.bodyRandomState(itemUuid(i)).orElseThrow().seed()+":"+seeds.snapshot().next()+"\n");
                eq(live.pluginEntities(p->true).size(),i+1);
                var snapshot=seeds.snapshot();live.activate(col(i));eq(seeds.snapshot(),snapshot);
            }
            if(cycle==0){live.unload(col(0));live.unload(col(1));}
        }
        trace.append(mode+":terminal:"+ids.getAsInt()+":"+seeds.snapshot().next()+"\n");
        // Force a physical write, preserving the two opaque roots (including duplicate kept UUID)
        // and every unsupported/unknown row, then cold reopen the Anvil file.
        for(int i=0;i<2;i++){
            live.drop(null,apple(),at(i),new Vec3(0,0,0),0).orElseThrow();
        }
        live.flush(1511,()->{});
        var reopened=new ItemEntityAnvil(dir);
        for(int i=0;i<2;i++){
            var saved=reopened.read(col(i)).entities();eq(saved.subList(0,5),rows(i).subList(0,5));eq(saved.size(),7);
        }
        live.unload(col(0));live.unload(col(1));
        var again=owner(reopened,new StockEntityIds(),new RegionCounters.Seeds(17L,0),true);
        again.activate(col(0));again.activate(col(1));eq(again.pluginEntities(p->true).size(),4);
    }
    static void defaultAndDuplicate(Path dir)throws Exception{
        var storage=new ItemEntityAnvil(dir);storage.initializeIfAbsent(col(0),rows(0),0,()->{});
        var ids=new StockEntityIds();var live=owner(storage,ids,new RegionCounters.Seeds(17L,0),false);
        live.activate(col(0));eq(live.views().getFirst().entity(),1);eq(ids.getAsInt(),2);
        eq(storage.read(col(0)).entities(),rows(0));
        var dup=new ItemEntityAnvil(dir.resolve("dup"));
        dup.initializeIfAbsent(col(0),List.of(root(0),item(0),item(0)),0,()->{});
        var loaded=owner(dup,new StockEntityIds(),new RegionCounters.Seeds(17L,0),true);
        try{loaded.activate(col(0));throw new AssertionError("duplicate item UUID allowed");}
        catch(java.io.IOException expected){eq(expected.getMessage(),"duplicate item UUID in entity section");}
        eq(dup.read(col(0)).entities(),List.of(root(0),item(0),item(0)));
    }
    public static void main(String[] args)throws Exception{
        var trace=new StringBuilder();var dir=Files.createTempDirectory("kept-armor-stand");
        try{
            for(int m=0;m<3;m++)run(dir.resolve("m"+m),m,trace);
            defaultAndDuplicate(dir.resolve("default"));
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        eq(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(trace.toString().getBytes(StandardCharsets.US_ASCII))),HASH);
        if(args.length==1&&args[0].equals("--witness"))System.out.print(trace);
        else System.out.println("15 native kept-root ID/body seed receipts exact; six physical save/reopens: "+HASH);
    }
}
