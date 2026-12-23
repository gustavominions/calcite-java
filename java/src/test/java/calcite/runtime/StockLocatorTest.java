package calcite.runtime;

import calcite.game.PlayerInventory.Equipment;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayWaypointPackets.*;
import calcite.world.ChunkPos;
import calcite.world.StockItemData;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public final class StockLocatorTest {
    private static final String OVER="minecraft:overworld",NETHER="minecraft:the_nether";
    private static final UUID A=new UUID(1,17),B=new UUID(1,18),C=new UUID(1,19);
    private static final Icon SIGNAL=new Icon("fixture:signal",OptionalInt.of(0x00ffaa)),
            BLACK=new Icon("minecraft:default",OptionalInt.of(0));
    private static StockLocator.Beacon beacon(int id,UUID uuid, double x,double z, boolean watcher,boolean spectator,
                                               boolean based,String realm,Icon icon){
        return new StockLocator.Beacon(id,uuid,realm,new Vec3(x,64,z),ChunkPos.containing(x,z),2,spectator,based,
                watcher?0:60000000,watcher?60000000:0,icon);
    }
    private static final class Peer {
        StockLocator.Beacon beacon;boolean fail;
        final List<byte[]> out=new ArrayList<>();
        Peer(StockLocator.Beacon b){beacon=b;}
    }
    private static final StockLocator.Peer<Peer> VIEWS=new StockLocator.Peer<>() {
        public int entity(Peer p){return p.beacon.entity();}
        public boolean placed(Peer p){return true;}
        public StockLocator.Beacon beacon(Peer p){return p.beacon;}
        public boolean send(Peer p,List<byte[]> packets){if(p.fail)return false;p.out.addAll(packets);return true;}
    };
    public static void main(String[] args)throws Exception{
        var locator=new StockLocator();
        var r=new Peer(beacon(1,new UUID(1,16),0,0,true,false,true,OVER,Icon.DEFAULT));
        var a=new Peer(beacon(2,A,-1,3,false,false,true,OVER,Icon.DEFAULT));
        var b=new Peer(beacon(3,B,96,-80,false,false,true,OVER,SIGNAL));
        var c=new Peer(beacon(4,C,1024,0,false,false,true,OVER,BLACK));
        var all=List.of(r,a,b,c);
        List<byte[]> nativeBodies;
        try(var text=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                StockLocatorTest.class.getResourceAsStream("/wire/waypoint-779.hex")),StandardCharsets.US_ASCII))){
            nativeBodies=text.lines().map(HexFormat.of()::parseHex).toList();
        }
        var loop=InetAddress.getLoopbackAddress();
        try(var server=new ServerSocket(0,1,loop);var client=new Socket(loop,server.getLocalPort());var peer=server.accept()){
            client.setSoTimeout(3000);var codec=TcpFrameCodec.uncompressed();
            locator.update(all,VIEWS,true);same(r.out.size(),3,"initial links");
            locator.update(all,VIEWS,true);same(r.out.size(),3,"stationary no work");
            a.beacon=beacon(2,A,-3,3,false,false,true,OVER,Icon.DEFAULT);
            b.beacon=beacon(3,B,112,-80,false,false,true,OVER,SIGNAL);
            c.beacon=beacon(4,C,-1024,0,false,false,true,OVER,BLACK);
            locator.update(all,VIEWS,true);same(r.out.size(),6,"updates");
            a.beacon=beacon(2,A,-4,3,false,false,true,OVER,Icon.DEFAULT);
            locator.update(all,VIEWS,true);same(r.out.size(),7,"one block");
            locator.update(all,VIEWS,false);same(r.out.size(),10,"clear all");
            for(int i=0;i<10;i++){
                codec.write(peer.getOutputStream(),r.out.get(i));
                byte[] actual=codec.read(client.getInputStream());
                same(HexFormat.of().formatHex(actual),HexFormat.of().formatHex(nativeBodies.get(i)),"native TCP body "+i);
            }
            require(a.out.isEmpty()&&b.out.isEmpty()&&c.out.isEmpty(),"sources not receiving");
        }
        r.out.clear();
        a.beacon=beacon(2,A,-4,3,false,false,false,OVER,Icon.DEFAULT);
        locator.update(List.of(r,a),VIEWS,true);same(r.out.size(),0,"first tick excluded");
        a.beacon=beacon(2,A,-4,3,false,false,true,OVER,Icon.DEFAULT);
        r.fail=true;locator.update(List.of(r,a),VIEWS,true);same(r.out.size(),0,"failed output does not advance");
        r.fail=false;locator.update(List.of(r,a),VIEWS,true);same(PlayWaypointPackets.read(r.out.getLast()).operation(),Operation.TRACK,"retry");
        a.beacon=beacon(2,A,-4,3,false,true,true,OVER,Icon.DEFAULT);
        locator.update(List.of(r,a),VIEWS,true);same(PlayWaypointPackets.read(r.out.getLast()).operation(),Operation.UNTRACK,"spectator source hidden");
        r.beacon=beacon(1,r.beacon.uuid(),0,0,true,true,true,OVER,Icon.DEFAULT);
        locator.update(List.of(r,a),VIEWS,true);same(PlayWaypointPackets.read(r.out.getLast()).operation(),Operation.TRACK,"spectator receiver");
        a.beacon=beacon(2,A,-4,3,false,false,true,NETHER,Icon.DEFAULT);
        locator.update(List.of(r,a),VIEWS,true);same(PlayWaypointPackets.read(r.out.getLast()).operation(),Operation.UNTRACK,"different realm");
        r.beacon=beacon(1,r.beacon.uuid(),0,0,true,true,true,NETHER,Icon.DEFAULT);
        locator.update(List.of(r,a),VIEWS,true);same(PlayWaypointPackets.read(r.out.getLast()).operation(),Operation.TRACK,"same new realm");
        a.beacon=new StockLocator.Beacon(2,A,NETHER,new Vec3(-4,64,3),new ChunkPos(-1,0),2,false,true,0,0,Icon.DEFAULT);
        locator.update(List.of(r,a),VIEWS,true);same(PlayWaypointPackets.read(r.out.getLast()).operation(),Operation.UNTRACK,"zero transmit hidden");
        var tx=StockLocator.Settings.read(null).transmit();
        require(tx.value(Map.of(Equipment.HEAD,new ScalarItemStacks.Stack(StockItemData.id("minecraft:carved_pumpkin"),1,List.of())),
                "minecraft:waypoint_transmit_range",false)==0,"pumpkin hides");
        require(tx.value(Map.of(),"minecraft:waypoint_transmit_range",false)==60000000,"range default");
        require(tx.value(Map.of(),"minecraft:waypoint_transmit_range",true)==0,"sneaking hides");
        var custom=StockLocator.Settings.read(new CompoundTag(Map.of("attributes",new ListTag(10,List.of(
                new CompoundTag(Map.of("id",new StringTag("minecraft:waypoint_transmit_range"),"base",new DoubleTag(48))))),
                "locator_bar_icon",new CompoundTag(Map.of("style",new StringTag("fixture:custom"),
                        "color",new ListTag(5,List.of(new FloatTag(0),new FloatTag(1),new FloatTag(.5f))))))));
        require(custom.transmit().value(Map.of(),"minecraft:waypoint_transmit_range",false)==48,"saved base");
        same(custom.icon(),new Icon("fixture:custom",OptionalInt.of(0x00ff7f)),"native vector RGB");
        var source=beacon(5,A,332,0,false,false,true,OVER,Icon.DEFAULT);
        var receiver=beacon(1,r.beacon.uuid(),0,0,true,false,true,OVER,Icon.DEFAULT);
        require(StockLocator.location(source,receiver) instanceof Chunk,"332 blocks remains chunk");
        source=beacon(5,A,332.01,0,false,false,true,OVER,Icon.DEFAULT);
        require(StockLocator.location(source,receiver) instanceof Azimuth,"beyond 332 azimuth");
        var far=beacon(5,A,1024,0,false,false,true,OVER,Icon.DEFAULT);
        var prev=StockLocator.location(far,receiver);
        require(StockLocator.moved(prev,beacon(5,A,1024,1,false,false,true,OVER,Icon.DEFAULT),receiver).equals(prev),"below half degree");
        require(!StockLocator.moved(prev,beacon(5,A,1024,16,false,false,true,OVER,Icon.DEFAULT),receiver).equals(prev),"above half degree");
        System.out.println("stock locator: 10 native TCP bodies; hidden, range, retry, dimension and azimuth boundaries");
    }
    private static void require(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static void same(Object a,Object b,String why){require(Objects.equals(a,b),why+": "+a+" != "+b);}
}
