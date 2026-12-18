package calcite.wire;

import calcite.world.BlockPos;
import static calcite.wire.PlayLevelInfoPackets.*;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class PlayLevelInfoPacketsTest {
    static List<byte[]> reference() throws Exception {
        try(var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                PlayLevelInfoPacketsTest.class.getResourceAsStream("/wire/play-level-779.hex")),StandardCharsets.US_ASCII))) {
            return reader.lines().map(HexFormat.of()::parseHex).toList();
        }
    }
    static LoginPackets.Profile profile() {
        return new LoginPackets.Profile(new UUID(0,2),"Player",List.of(new LoginPackets.Property("textures","demo","signature")));
    }
    static PlayPreChunkJoin tail(LoginPackets.Profile profile) {
        var self=new PlayPlayerListPacket.Entry(profile.id(),profile.name(),profile.properties(),Optional.empty(),
                PlayJoinPackets.GameMode.CREATIVE,true,300,Optional.of(new NbtCodec.StringTag("Tester")),2,true);
        return new PlayPreChunkJoin(List.of(),self,new Border(-10.0,.5,59999968,1024,1000000,29999984,5,300),
                new Time(12345678900L,List.of(new Clock(0,100000,.25f,1))),
                new Spawn(new PlayJoinPackets.GlobalPos("minecraft:overworld",new BlockPos(-7,-60,12)),-15,25),
                List.of(),new TickingState(20,true),300,new PlayWorldPackets.ChunkCenter(-12,345),List.of(),
                new Content(0,17,List.of(Stack.empty(),Stack.empty()),Stack.empty()));
    }
    public static void main(String[] args) throws Exception {
        var nativePackets=reference();
        check(nativePackets.size()==13,"native tab list and level sequence");
        var profile=profile();
        var tail=tail(profile);
        var actual=tail.encode(profile);
        for(int i=0;i<11;i++) check(Arrays.equals(actual.get(i),nativePackets.get(i)),"exact clean pre-chunk tail "+i);
        var initial=new PlayPlayerListPacket.Update(255,List.of(tail.self()));
        check(PlayPlayerListPacket.readUpdate(nativePackets.get(1)).equals(initial),"initial tab list");
        var changed=new PlayPlayerListPacket.Entry(profile.id(),"",List.of(),Optional.empty(),PlayJoinPackets.GameMode.SURVIVAL,
                false,450,Optional.empty(),0,false);
        var latency=new PlayPlayerListPacket.Update(PlayPlayerListPacket.LATENCY,List.of(changed));
        check(Arrays.equals(PlayPlayerListPacket.writeUpdate(latency),nativePackets.get(11)) &&
                PlayPlayerListPacket.readUpdate(nativePackets.get(11)).equals(latency),"selective latency update");
        check(Arrays.equals(PlayPlayerListPacket.writeRemove(List.of(profile.id())),nativePackets.get(12)) &&
                PlayPlayerListPacket.readRemove(nativePackets.get(12)).equals(List.of(profile.id())),"tab list removal");
        var expected=List.of(tail.border(),tail.time(),tail.spawn(),new GameEvent(13,0),tail.ticking(),tail.steps(),
                tail.postEffects(),tail.inventory());
        int[] positions={2,3,4,5,6,7,9,10};
        for(int i=0;i<positions.length;i++) {
            var p=nativePackets.get(positions[i]);
            check(decode(i,p).equals(expected.get(i)),"values "+i);
            for(int n=0;n<p.length;n++) rejects(i,Arrays.copyOf(p,n));
            rejects(i,Arrays.copyOf(p,p.length+1));
        }
        check(PlayWorldPackets.readChunkCenter(nativePackets.get(8)).equals(tail.view()),"initial view");
        var stack=new Stack(64,128);
        var simple=new Content(0,300,List.of(stack,Stack.empty()),stack);
        check(readContent(writeContent(simple)).equals(simple),"stack with unpatched components");
        rejects(7,new byte[]{19,0,0,0,1,1,1,0});
        try {
            tail.encode(new LoginPackets.Profile(new UUID(0,66),profile.name(),profile.properties()));
            throw new AssertionError("unverified tab list identity");
        } catch(ProtocolException expectedFailure) { }
        System.out.println("PlayLevelInfoPacketsTest: 13 native packets, 11 in pre-chunk tail order, profile identity and packet bounds");
    }
    private static Object decode(int i,byte[] p) throws ProtocolException {
        return switch(i) {
            case 0 -> readBorder(p);
            case 1 -> readTime(p);
            case 2 -> readSpawn(p);
            case 3 -> readGameEvent(p);
            case 4 -> readTickingState(p);
            case 5 -> readTickingStep(p);
            case 6 -> readPostEffects(p);
            case 7 -> readContent(p);
            default -> throw new AssertionError(i);
        };
    }
    private static void rejects(int i,byte[] p) throws ProtocolException {
        try { decode(i,p); } catch(ProtocolException expected) { return; }
        throw new AssertionError("accepted malformed packet "+i);
    }
    private static void check(boolean ok,String what) { if(!ok) throw new AssertionError(what); }
}
