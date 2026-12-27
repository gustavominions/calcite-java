package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import calcite.runtime.StockFramedMapRosterTest.Peer;
import calcite.runtime.StockFramedMapRosterTest.Slot;

/** The actual three-frame due chronology and a 32-life roster over
 * one 64-row locked map, compared with the native executable. */
public final class StockFramedMultiRosterTest {
    private static final int COUNT=32,TURNS=80;
    private static final String OVER="minecraft:overworld";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final byte[] COLORS=new byte[16384];
    static{for(int i=0;i<COLORS.length;i++)COLORS[i]=(byte)(i*73+11);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static BlockPos anchor(int i){return new BlockPos(i*7%16,64+i/16,i*11%16);}
    private static StockMapScaling.MapData source(){
        var rows=new ArrayList<Tag>();for(int i=0;i<64;i++)rows.add(StockFrameTreeIndexTest.row(anchor(i),500+i,180));
        return new StockMapScaling.MapData(OVER,0,0,0,true,false,true,new StockMapScaling.SavedContents(
                new ByteArrayTag(COLORS),null,new ListTag(10,rows),null));
    }
    private static final class Trace{
        final boolean emit;final MessageDigest digest;
        int packets,bytes,full,observations;
        Trace(boolean emit)throws Exception{this.emit=emit;digest=MessageDigest.getInstance("SHA-256");}
        void line(String line){digest.update((line+"\n").getBytes(StandardCharsets.UTF_8));if(emit)System.out.println(line);}
        void packet(String prefix,Peer p,byte[] packet){
            try{
                var decoded=PlayMapPackets.decode(packet);
                eq(decoded.mapId(),7);eq(decoded.locked(),true);eq(decoded.scale(),(byte)0);
                eq(Arrays.equals(packet,decoded.encode()),true);
                packets++;bytes+=packet.length;if(decoded.patch().isPresent())full++;
                line(prefix+" "+p.i+" "+p.slot.serial+" "+HexFormat.of().formatHex(packet));
            }catch(IOException failed){throw new UncheckedIOException(failed);}
        }
    }
    private static void exercise(Path root,boolean emit)throws Exception{
        SavedWorldStartTest.setUp(root);
        var initial=source();var file=Files.createDirectories(root.resolve("data/minecraft/maps")).resolve("7.dat");
        StockFrameTreeIndexTest.seed(file,initial);byte[] original=Files.readAllBytes(file),after;
        var journal=Files.createDirectory(root.resolveSibling(root.getFileName()+"-multi-rescue"));
        var store=new ItemEntityAnvil(Files.createDirectories(root.resolve("dimensions/minecraft/overworld/entities")));
        store.initializeIfAbsent(CENTER,List.of(StockFrameTreeIndexTest.physical(anchor(0),4,1),
                StockFrameTreeIndexTest.physical(anchor(1),5,2),StockFrameTreeIndexTest.physical(anchor(2),2,3)),1,()->{});
        var side=store.read(CENTER);var trace=new Trace(emit);int nextLife=0;
        var expected=initial.replaceFrame(anchor(0),101,90).replaceFrame(anchor(1),102,270).replaceFrame(anchor(2),103,180);
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            var maps=saved.stockMapScaling();var ids=new AtomicInteger(100);
            var owner=new LiveItemEntities(new LiveFixedFrameSignalsTest.Space(),store,ids::incrementAndGet,()->{throw new AssertionError();});
            maps.bindPhysicalFrames(owner,OVER);owner.activate(CENTER);eq(ids.get(),103);
            var order=new ArrayList<Integer>();var slots=new Slot[COUNT];var peers=new Peer[COUNT];
            for(int i=0;i<COUNT;i++){slots[i]=new Slot(i);peers[i]=new Peer(maps,slots[i],i);order.add(i);}
            try{
                for(int i:order)if(slots[i].kind==1){
                    var p=peers[i];p.ordinaryTick();eq(p.packets.size(),1);
                    trace.packet("ordinary",p,p.packets.removeFirst());
                }
                var held=Map.of(CENTER,8L);
                for(int t=0;t<TURNS;t++){
                    if(t>0)for(int n=1;n<=9;n++){
                        owner.tick(List.of(CENTER),held,(t-1L)*10+n,2);
                        for(var p:peers)eq(p.packets.size(),0);
                    }
                    for(var s:slots)s.time=t*10L;
                    if(t>=40)for(int i=0;i<COUNT;i++){
                        var s=slots[i];
                        if((t*7+i*13)%53==0)s.active=!s.active;
                        if((t*11+i*3)%41==0)s.hidden=!s.hidden;
                        if((t*5+i*7)%37==0)s.kind=(s.kind+1)%4;
                        if((t*3+i*17)%59==0)s.realm=1-s.realm;
                        if((t*17+i*11)%97==0){
                            s.serial++;nextLife++;peers[i].close();eq(order.remove(Integer.valueOf(i)),true);
                            peers[i]=new Peer(maps,s,i);order.add(i);
                        }else peers[i].setKind();
                    }
                    final int turn=t;
                    for(Peer p:peers){
                        p.observer=packet->{
                            // Structural validation happens once for
                            // each actual frame due; marker projection
                            // still runs for each recipient. Capture the
                            // actual chronological output for that due.
                            long val=maps.frameValidationCount();
                            eq(val>=turn*3L+1&&val<=turn*3L+3,true);
                            int frame=(int)((val-1)%3);
                            trace.packet("frame "+turn+" "+frame,p,packet);
                        };
                    }
                    owner.tick(t==0?List.of():List.of(CENTER),held,t*10L,2);
                    eq(maps.frameValidationCount(),(t+1)*3L);
                    for(int i:order){
                        var p=peers[i];
                        if(!slots[i].active||slots[i].realm!=0)eq(p.packets.size(),0);
                        else trace.observations+=3;
                        p.packets.clear();p.observer=null;
                    }
                }
                trace.line("observations "+trace.observations);
                eq(maps.snapshot(7),expected);
                eq(Arrays.equals(original,Files.readAllBytes(file)),true);
                saved.rescueTick((TURNS-1)*10L);saved.checkpointStockMapFrames();after=Files.readAllBytes(file);
                owner.unload(CENTER);owner.tick(List.of(),Map.of(),TURNS*10L,2);
                eq(maps.frameValidationCount(),240L);for(var p:peers)eq(p.packets.size(),0);
            }finally{for(var p:peers)p.close();}
        }
        eq(store.read(CENTER).digest(),side.digest());Files.write(file,original);
        try(var saved=SavedWorldStart.openWithRescueJournal(root,journal,"world",16L<<20)){
            eq(Arrays.equals(after,Files.readAllBytes(file)),true);eq(saved.stockMapScaling().snapshot(7),StockMapScaling.MapData.read(expected.packedData()));
        }
        eq(trace.observations,5529);eq(trace.packets,1120);eq(nextLife,13);
        String hash=HexFormat.of().formatHex(trace.digest.digest());
        eq(hash,"18fab25488be7584cfd64c2f1f7089e807e032dc72df57b99a315fff4db65796");
        if(!emit)System.out.println("actual native three-frame roster: "+trace.observations+" exact recipient observations, "+
                trace.packets+" packets/"+trace.bytes+" bytes, "+trace.full+" full rasters, 240 structural validations, 13 new lives, exact native chronology and physical cold rescue");
    }
    /** A sink mutates the map through another actual physical frame
     * callback while a recipient publication is in progress. The
     * next original recipient must not reuse the stale data stamp. */
    private static void reentrant(Path root)throws Exception{
        Files.createDirectories(root);SavedWorldStartTest.setUp(root);
        var east=new ChunkPos(1,0);var second=new BlockPos(20,64,4);
        var rows=new ArrayList<>(((ListTag)source().contents().frames()).elements());
        rows.add(StockFrameTreeIndexTest.row(second,600,180));
        var initial=new StockMapScaling.MapData(OVER,0,0,0,true,false,true,new StockMapScaling.SavedContents(
                new ByteArrayTag(COLORS),null,new ListTag(10,rows),null));
        var expected=initial.replaceFrame(anchor(0),101,90).replaceFrame(second,102,270);
        var file=Files.createDirectories(root.resolve("data/minecraft/maps")).resolve("7.dat");
        StockFrameTreeIndexTest.seed(file,initial);byte[] original=Files.readAllBytes(file);
        var store=new ItemEntityAnvil(Files.createDirectories(root.resolve("dimensions/minecraft/overworld/entities")));
        store.initializeIfAbsent(CENTER,List.of(StockFrameTreeIndexTest.physical(anchor(0),4,1)),1,()->{});
        store.initializeIfAbsent(east,List.of(StockFrameTreeIndexTest.physical(second,5,2)),1,()->{});
        class FrameSpace implements LiveItemEntities.World,calcite.game.ExperienceOrb.World{
            public boolean available(ChunkPos p){return p.equals(CENTER)||p.equals(east);}
            public LiveItemEntities.Move move(calcite.game.Vec3 p,calcite.game.Vec3 v){throw new AssertionError();}
            public LiveItemEntities.Fluid fluid(calcite.game.Vec3 p){return LiveItemEntities.Fluid.NONE;}
            public double groundFriction(calcite.game.Vec3 p){return .6;}
            public int minY(){return 0;}
            public List<calcite.game.BodyKinematics.Contact> blocks(calcite.game.Aabb b){return List.of();}
        }
        try(var saved=SavedWorldStart.open(root)){
            var maps=saved.stockMapScaling();var ids=new AtomicInteger(100);var space=new FrameSpace();
            var a=new LiveItemEntities(space,store,ids::incrementAndGet,()->{throw new AssertionError();});
            var b=new LiveItemEntities(space,store,ids::incrementAndGet,()->{throw new AssertionError();});
            maps.bindPhysicalFrames(a,OVER);maps.bindPhysicalFrames(b,OVER);
            a.activate(CENTER);b.activate(east);eq(ids.get(),102);
            var s0=new Slot(0);s0.kind=0;var s1=new Slot(1);s1.kind=0;
            var s2=new Slot(2);s2.kind=0;s2.realm=1;
            try(var p0=new Peer(maps,s0,0);var p1=new Peer(maps,s1,1);var other=new Peer(maps,s2,2)){
                var nested=new java.util.concurrent.atomic.AtomicBoolean();
                p0.observer=ignored->{
                    if(nested.compareAndSet(false,true)){
                        eq(maps.frameValidationCount(),1L);
                        try{b.tick(List.of(),Map.of(east,2L),0,2);}catch(IOException failure){throw new UncheckedIOException(failure);}
                        eq(maps.frameValidationCount(),2L);
                    }
                };
                a.tick(List.of(),Map.of(CENTER,1L),0,2);
                eq(nested.get(),true);eq(maps.frameValidationCount(),3L);
                eq(maps.snapshot(7),expected);eq(other.packets.size(),0);
                eq(Arrays.equals(original,Files.readAllBytes(file)),true);
                a.unload(CENTER);b.unload(east);
            }
        }
    }
    public static void main(String[] args)throws Exception{
        boolean emit=args.length>0&&args[0].equals("--witness");
        var root=Files.createTempDirectory("stock-native-framed-multi");var data=root.resolve("world");
        try{
            Files.createDirectories(data);exercise(data,emit);
            reentrant(root.resolve("reentrant"));
            if(!emit)System.out.println("actual re-entrant physical frame callback changed the held identity: two due callbacks required three structural validations, other-level sink silent");
        }
        finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
