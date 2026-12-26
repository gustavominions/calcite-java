package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Physical saved stock small-fireball impact, and transient owner attribution. */
public final class GoneSmallFireballSourceTest {
    static final ChunkPos COL=new ChunkPos(0,0);
    static final UUID P=new UUID(1,2),Q=new UUID(1,3),BLAZE=new UUID(6,6);
    static final String HASH="acc30531ef6cec85543fa93b91d0d8ad5a58dca56b04a603fa40ce758e3e4508";
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    static CompoundTag row(int i,UUID owner){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:small_fireball"));
        f.put("UUID",LiveItemEntities.uuidTag(new UUID(7,i)));
        if(owner!=null)f.put("Owner",LiveItemEntities.uuidTag(owner));
        f.put("Pos",vec(new Vec3(7.5,64.5,8.5)));f.put("Motion",vec(new Vec3(1,0,0)));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("acceleration_power",new DoubleTag(.1));return new CompoundTag(f);
    }
    static LiveItemEntities owner(LiveItemPhysics physics,ItemEntityAnvil store,AtomicInteger ids){
        return new LiveItemEntities(physics,store,ids::incrementAndGet,UUID::randomUUID);
    }
    static String u(UUID u){return u.getMostSignificantBits()+"/"+u.getLeastSignificantBits();}
    static String witness(LiveItemPhysics physics,Path dir)throws Exception{
        var disk=new ItemEntityAnvil(dir);var ids=new AtomicInteger();
        disk.initializeIfAbsent(COL,List.of(row(1,P),row(2,Q),row(3,P),row(4,null),row(5,BLAZE)),0,()->{});
        var live=owner(physics,disk,ids);live.activate(COL);
        eq(live.blazeFireballViews().size(),5);
        var sources=live.responsibleSmallFireballSources(99,Set.of(P,Q));
        eq(sources.size(),3);eq(live.responsibleSmallFireballSources(99,Set.of(P)).size(),2);
        eq(live.responsibleSmallFireballSources(99,Set.of()),List.of());
        live.tick(List.of(COL),100,2);eq(live.blazeFireballViews().size(),0);
        var trace=new StringBuilder();var online=List.of(Set.of(P),Set.of(Q),Set.of(P,Q),Set.<UUID>of());
        for(long t:List.of(100L,199L,200L))for(int i=0;i<online.size();i++){
            var found=live.responsibleSmallFireballSources(t,online.get(i));
            trace.append(t+":"+i+":"+found.size());
            for(var s:found)trace.append(":"+s.entity()+"/"+u(s.uuid())+"/"+u(s.owner())+"/"+u(s.responsible()));
            trace.append('\n');
        }
        live.flush(100,()->{});eq(disk.read(COL).entities(),List.of());
        var cold=owner(physics,new ItemEntityAnvil(dir),ids);cold.activate(COL);
        eq(cold.responsibleSmallFireballSources(100,Set.of(P,Q)),List.of());

        // Unload before impact preserves the saved Owner but is not removal.
        var disk2=new ItemEntityAnvil(dir.resolve("unload"));
        disk2.initializeIfAbsent(COL,List.of(row(6,Q)),0,()->{});
        var next=owner(physics,disk2,ids);next.activate(COL);
        var source=next.responsibleSmallFireballSources(200,Set.of(Q)).getFirst();
        eq(source.uuid(),new UUID(7,6));eq(source.owner(),Q);
        next.unload(COL);eq(next.responsibleSmallFireballSources(200,Set.of(Q)),List.of());
        eq(disk2.read(COL).entities(),List.of(row(6,Q)));
        next.activate(COL);
        var renewed=next.responsibleSmallFireballSources(200,Set.of(Q)).getFirst();eq(renewed.uuid(),source.uuid());
        if(renewed.entity()==source.entity())throw new AssertionError("unloaded id reused");
        next.tick(List.of(COL),201,2);eq(next.blazeFireballViews().size(),0);
        eq(next.responsibleSmallFireballSources(300,Set.of(Q)),List.of(renewed));
        eq(next.responsibleSmallFireballSources(301,Set.of(Q)),List.of());
        next.flush(201,()->{});eq(disk2.read(COL).entities(),List.of());
        return trace.toString();
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("gone-small-fireball");
        int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
        String trace;
        try(var level=ResidentWaterFallTest.level(stone);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320,null,true,true);
            trace=witness(physics,dir);
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        eq(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(trace.getBytes(StandardCharsets.US_ASCII))),HASH);
        if(args.length==1&&args[0].equals("--witness"))System.out.print(trace);
        else System.out.println("12 native gone-source receipts for actual small fireball owner, six block impacts, unload/reopen: "+HASH);
    }
}
