package calcite.wire;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.UUID;
import static calcite.wire.MinecraftProtocol.State.PLAY;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PlayWaypointPackets.*;

public final class PlayWaypointPacketsTest {
    private static final UUID A=new UUID(1,17), B=new UUID(1,18), C=new UUID(1,19);
    private static final Icon SIGNAL=new Icon("fixture:signal",OptionalInt.of(0x00ffaa)),
            BLACK=new Icon("minecraft:default",OptionalInt.of(0));

    static List<Waypoint> ownedLinks(){
        return List.of(Waypoint.track(A,Icon.DEFAULT,new Block(-1,64,3)),
                Waypoint.track(B,SIGNAL,new Chunk(6,-5)),
                Waypoint.track(C,BLACK,new Azimuth(-(float)(Math.PI/2))));
    }
    static List<UUID> removedLinks(){return List.of(A,B,C);}
    static List<byte[]> fixture()throws ProtocolException {
        return List.of(write(ownedLinks().get(0)),write(ownedLinks().get(1)),write(ownedLinks().get(2)),
                write(Waypoint.track(A,Icon.DEFAULT,new Block(-3,64,3))), // two blocks: broken link, re-track
                write(Waypoint.update(B,SIGNAL,new Chunk(7,-5))),
                write(Waypoint.update(C,BLACK,new Azimuth((float)(Math.PI/2)))),
                write(Waypoint.update(A,Icon.DEFAULT,new Block(-4,64,3))), // one block: update, not re-track
                write(Waypoint.untrack(A)),write(Waypoint.untrack(B)),write(Waypoint.untrack(C)));
    }
    public static void main(String[] args)throws Exception {
        List<byte[]> nativeBodies;
        try(var r=new BufferedReader(new InputStreamReader(Objects.requireNonNull(PlayWaypointPacketsTest.class
                .getResourceAsStream("/wire/waypoint-779.hex")),StandardCharsets.US_ASCII))){
            nativeBodies=r.lines().map(HexFormat.of()::parseHex).toList();
        }
        var java=fixture();
        check(nativeBodies.size()==10&&java.size()==10,"native fixture packet count");
        for(int i=0;i<10;i++){
            var nativeBody=nativeBodies.get(i);
            bytes(java.get(i),nativeBody,"native waypoint "+i);
            bytes(write(read(nativeBody)),nativeBody,"round-trip waypoint "+i);
            for(int len=0;len<nativeBody.length;len++){
                var cut=Arrays.copyOf(nativeBody,len);
                deny(()->read(cut));
            }
            deny(()->read(Arrays.copyOf(nativeBody,nativeBody.length+1)));
        }
        check(read(nativeBodies.get(2)).icon().rgb().orElseThrow()==0,"explicit black is not absent");
        check(read(nativeBodies.get(0)).icon().rgb().isEmpty(),"default icon has no explicit RGB");
        check(read(nativeBodies.get(3)).operation()==Operation.TRACK
                &&read(nativeBodies.get(6)).operation()==Operation.UPDATE,"ordinary block movement can track anew or update");
        check(read(nativeBodies.get(8)).equals(Waypoint.untrack(B)),"untrack uses default style and no color");
        int id=PacketRegistry.id(PLAY,CLIENTBOUND,"waypoint");
        deny(()->read(new PacketWriter().varInt(id).varInt(3).toByteArray()));
        deny(()->read(new PacketWriter().varInt(id).varInt(0).bool(false).string("named",32).toByteArray()));
        deny(()->read(head(id,0).varInt(0).toByteArray())); // track with no location
        deny(()->read(head(id,1).varInt(1).varInt(0).varInt(0).varInt(0).toByteArray())); // untrack with location
        deny(()->read(head(id,0).varInt(4).toByteArray())); // unknown variant
        deny(()->read(head(id,2).varInt(3).f32(Float.NaN).toByteArray()));
        deny(()->write(Waypoint.track(A,new Icon("Bad Namespace:bad",OptionalInt.empty()),new Chunk(0,0))));
        deny(()->write(Waypoint.track(A,new Icon("a".repeat(32767),OptionalInt.empty()),new Chunk(0,0))));
        var large=Waypoint.track(B,SIGNAL,new Block(Integer.MIN_VALUE,2048,Integer.MAX_VALUE));
        check(read(write(large)).equals(large),"block coordinates are signed VarInts without packed-coordinate range");
        System.out.println("Waypoint wire: 10 exact native frames in recipient order, UUID/style/RGB/position variants, invalid data rejected");
    }
    private static PacketWriter head(int id,int op) {
        return new PacketWriter().varInt(id).varInt(op).bool(true).uuid(A).string("minecraft:default",32767).bool(false);
    }
    private static void bytes(byte[] a,byte[] b,String why) {
        check(Arrays.equals(a,b),why+": "+HexFormat.of().formatHex(a)+" vs "+HexFormat.of().formatHex(b));
    }
    @FunctionalInterface private interface Try { void run()throws Exception; }
    private static void deny(Try task)throws Exception {
        try{task.run();}catch(ProtocolException expected){return;}
        throw new AssertionError("malformed locator-bar packet accepted");
    }
    private static void check(boolean condition,String label){if(!condition)throw new AssertionError(label);}
}
