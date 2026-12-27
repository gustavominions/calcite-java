package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

/** Physical saved owner and actual per-viewer packet tracker; no socket/auth bypass. */
public final class StockEmbeddedArrowTrackingTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final Vec3 AT=new Vec3(8.5,64.25,8.5);
    private static final UUID P=new UUID(1,2),Q=new UUID(1,3);
    private static final Predicate<ChunkPos> SENT=COL::equals,NO=ignored->false;
    private static CompoundTag row(int i,UUID owner,int life,float yaw,float pitch){
        var fields=new LinkedHashMap<>(StockEmbeddedArrowSourceTest.row(i,owner,AT,life,7).children());
        fields.put("Rotation",new ListTag(5,List.of(new FloatTag(yaw),new FloatTag(pitch))));
        return new CompoundTag(fields);
    }
    private static byte[] spawn(int entity,int ordinal,int owner,int yaw,int pitch){
        // Protocol 779 native AddEntity (1), Arrow type 6, low precision zero
        // vector 00, packed pitch/yaw/head, and the existing owner ID.
        return ByteBuffer.allocate(48).put((byte)1).put((byte)entity).putLong(7).putLong(ordinal)
            .put((byte)6).putDouble(AT.x()).putDouble(AT.y()).putDouble(AT.z()).put((byte)0)
            .put((byte)pitch).put((byte)yaw).put((byte)0).put((byte)owner).array();
    }
    private static byte[] data(int entity){return new byte[]{102,(byte)entity,10,8,1,(byte)255};}
    private static byte[] delta(int entity,int yaw,int pitch){return new byte[]{56,(byte)entity,0,0,0,0,0,0,0,(byte)yaw,(byte)pitch};}
    private static byte[] remove(int entity){return new byte[]{79,1,(byte)entity};}
    private static void packets(List<byte[]> actual,byte[]... expected){
        if(actual.size()!=expected.length)throw new AssertionError("packet count "+actual.size()+" expected "+expected.length);
        for(int i=0;i<expected.length;i++)if(!Arrays.equals(actual.get(i),expected[i]))throw new AssertionError("packet "+i+" got "+HexFormat.of().formatHex(actual.get(i))+" expected "+HexFormat.of().formatHex(expected[i]));
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("stock-arrow-tracking");
        int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
        try(var level=ResidentWaterFallTest.level(stone);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            var physical=new ItemEntityAnvil(dir);
            physical.initializeIfAbsent(COL,List.of(row(1,P,100,90,-45),row(2,Q,1198,-90,22.5f)),0,()->{});
            var owner=new LiveItemEntities(new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320,null,true,true),
                    physical,new AtomicInteger()::incrementAndGet,()->new UUID(8,0));owner.activate(COL);
            var a=new LiveArrowTracker();var b=new LiveArrowTracker();
            java.util.function.ToIntFunction<UUID> shooters=id->id.equals(P)?42:0;
            byte[] bundle={0};
            packets(a.refresh(owner,AT,4,NO,SENT,shooters));packets(a.refresh(owner,AT,4,SENT,NO,shooters));
            packets(a.refresh(owner,AT,4,SENT,SENT,shooters),
                bundle,spawn(1,1,42,64,-32),data(1),bundle,bundle,spawn(2,2,0,-64,16),data(2),bundle);
            packets(a.refresh(owner,AT,4,SENT,SENT,shooters));
            packets(b.refresh(owner,AT,4,SENT,NO,shooters)); // no implicit grant through another viewer
            owner.tick(List.of(),0,2);packets(a.refresh(owner,AT,4,SENT,SENT,shooters)); // tracker count frozen
            int d=0;
            for(int turn=1;turn<=42;turn++){
                owner.tick(List.of(COL),turn,2);
                var next=a.refresh(owner,AT,4,SENT,SENT,shooters);
                if(turn==1){packets(next,delta(1,64,-32),delta(2,-64,16));d+=2;}
                else if(turn==2){packets(next,remove(2));packets(b.refresh(owner,AT,4,SENT,SENT,shooters),bundle,spawn(1,1,42,64,-32),data(1),bundle);}
                else if(turn==21||turn==41){packets(next,delta(1,64,-32));d++;}
                else packets(next);
                if(turn>2){
                    var other=b.refresh(owner,AT,4,SENT,SENT,shooters);
                    if(turn==21||turn==41)packets(other,delta(1,64,-32));else packets(other);
                }
                packets(a.refresh(owner,AT,4,SENT,SENT,shooters)); // no duplicate send on same turn
            }
            if(d!=4)throw new AssertionError("native periodic packet count");
            var boundary=new Vec3(AT.x()+64,300,AT.z());packets(a.refresh(owner,boundary,8,SENT,SENT,shooters));
            packets(a.refresh(owner,new Vec3(boundary.x()+.001,300,AT.z()),8,SENT,SENT,shooters),remove(1));
            packets(a.refresh(owner,new Vec3(AT.x()+32.01,0,AT.z()),2,SENT,SENT,shooters)); // smaller client view cap
            packets(a.refresh(owner,AT,4,SENT,SENT,shooters),bundle,spawn(1,1,42,64,-32),data(1),bundle);
            owner.flush(42,()->{});owner.unload(COL);owner.activate(COL);
            // Renewed physical UUID must retire old network entity first. No retained owner packet.
            packets(a.refresh(owner,AT,4,SENT,SENT,shooters),remove(1),bundle,spawn(3,1,42,64,-32),data(3),bundle);
            owner.tick(List.of(COL),43,2);packets(a.refresh(owner,AT,4,SENT,SENT,shooters),delta(3,64,-32));
            packets(a.refresh(owner,AT,4,SENT,NO,shooters),remove(3));packets(a.refresh(owner,AT,4,SENT,NO,shooters));
            packets(a.refresh(owner,AT,4,SENT,SENT,shooters),bundle,spawn(3,1,42,64,-32),data(3),bundle);
            a.reset();packets(a.refresh(owner,AT,4,SENT,NO,shooters)); // dimension reset does not leak old identity
        }finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("embedded arrow tracking: exact native 779 bundle/spawn/slot10/PosRot/remove bodies; own-track 0/20/40 and late viewer, sent/listed/radius gates, expiry, renewed physical identity and reset");
    }
}
