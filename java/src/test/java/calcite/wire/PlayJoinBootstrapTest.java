package calcite.wire;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

import static calcite.wire.PlayJoinBootstrap.*;
import static calcite.wire.CommandTreePacket.*;
import static calcite.wire.PlayRecipePackets.*;
import static calcite.wire.PlayWorldPackets.*;
import static calcite.wire.PlayMovementPackets.*;

public final class PlayJoinBootstrapTest {
    static Bootstrap fixture() {
        int id = 0x01020304;
        var recipes = new Update(List.of(new ItemSet("minecraft:furnace_input",List.of(1,2))),
                RegistryEntries.empty());
        var nodes = List.of(
                new Node(new Root(),false,false,List.of(1),OptionalInt.empty()),
                new Node(new Literal("wire"),false,true,List.of(2,3),OptionalInt.empty()),
                new Node(new Argument("count",24,new byte[]{3,0,0,0,1,0,0,0,10},Optional.of(new Suggestion(4,List.of("1","2")))),
                        true,false,List.of(),OptionalInt.empty()),
                new Node(new Literal("alias"),false,false,List.of(),OptionalInt.of(1)));
        var settings = new BookSettings(new BookTab(true,false),new BookTab(false,true),new BookTab(true,true),new BookTab(false,false));
        return new Bootstrap(PlayJoinPacketsTest.fixture(),recipes,new EntityEvent(id,(byte)26),new Tree(nodes,0),
                settings,new BookAdd(RegistryEntries.empty(),true),
                new PlayerPosition(300,0.5,-60.0,-0.25,0.25,0.0,-0.125,90.0f,-15.0f,11),
                new ServerData(new NbtCodec.StringTag("Wire fixture"),Optional.empty()));
    }
    static List<byte[]> reference() throws Exception {
        try (var in = new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                PlayJoinBootstrapTest.class.getResourceAsStream("/wire/play-bootstrap-779.hex")),StandardCharsets.US_ASCII))) {
            return in.lines().map(HexFormat.of()::parseHex).toList();
        }
    }
    static List<byte[]> supplemental() throws Exception {
        var packets = new ArrayList<byte[]>(fixture().encode().subList(4,11));
        packets.add(writeBatchStart()); packets.add(writeBatchFinish(300));
        packets.add(writeChunkCenter(new ChunkCenter(-12,345)));
        packets.add(writeChunkRadius(16)); packets.add(writeSimulationDistance(8)); packets.add(writeBatchAcknowledged(9.5f));
        for (Inbound p : movements()) packets.add(PlayMovementPackets.write(p));
        return List.copyOf(packets);
    }
    static Update fixtureNonemptyUpdate() {
        // Stone holder -> item stack display of item 2, count 1, no added or removed components.
        return new Update(fixture().recipes().itemSets(),new RegistryEntries(1,new byte[]{2,1,5,2,1,0,0}));
    }
    static List<Inbound> movements() {
        return List.of(new TeleportAccepted(300,0.5,-60.0,-0.25,90.0f,-15.0f),
                new Position(0.5,-60.0,-0.25,1),new PositionRotation(0.5,-60.0,-0.25,90.0f,-15.0f,3),
                new Rotation(90.0f,-15.0f,2),new StatusOnly(0),new TickEnd(),new PlayerLoaded());
    }
    public static void main(String[] args) throws Exception {
        var actual = supplemental();
        var expected = reference();
        check(expected.size() == 20 && actual.size() == expected.size(),"packet count");
        for (int i=0;i<expected.size();i++)
            check(Arrays.equals(actual.get(i),expected.get(i)),"Calx bytes at index " + i + ": " + HexFormat.of().formatHex(actual.get(i)));
        var v = fixture();
        check(readUpdate(expected.get(0)).itemSets().equals(v.recipes().itemSets()),"property set");
        rejects(() -> readUpdate(writeUpdate(fixtureNonemptyUpdate()))); // Same no-registry limitation as Calx.
        check(readEntityEvent(expected.get(1)).equals(v.permissions()),"permission event");
        var tree = CommandTreePacket.read(expected.get(2));
        check(tree.nodes().get(1).restricted() && tree.nodes().get(3).redirect().getAsInt() == 1,"permission and redirect");
        check(Arrays.equals(CommandTreePacket.write(tree),expected.get(2)),"command parser options and suggestions");
        check(readBookSettings(expected.get(3)).equals(v.bookSettings()),"recipe tabs");
        check(readBookAdd(expected.get(4)).replace(),"empty recipe synchronization");
        check(readPosition(expected.get(5)).equals(v.position()),"teleport");
        check(readServerData(expected.get(6)).motd().equals(v.data().motd()),"MOTD");
        readBatchStart(expected.get(7));
        check(readBatchFinish(expected.get(8)) == 300 && readChunkCenter(expected.get(9)).equals(new ChunkCenter(-12,345)),
                "batch size and position");
        check(readChunkRadius(expected.get(10)) == 16 && readSimulationDistance(expected.get(11)) == 8
                && readBatchAcknowledged(expected.get(12)) == 9.5f,"chunk settings and client acknowledgement");
        for (int i=0;i<7;i++) {
            byte[] source=expected.get(13+i);
            check(PlayMovementPackets.read(source).equals(movements().get(i)),"movement fields");
            rejects(() -> PlayMovementPackets.read(Arrays.copyOf(source,source.length-1)));
            rejects(() -> PlayMovementPackets.read(Arrays.copyOf(source,source.length+1)));
        }
        var flags = (PositionRotation)PlayMovementPackets.read(expected.get(15));
        check(flags.onGround() && flags.horizontalCollision(),"both movement flags");
        var nonfinite = (Position)PlayMovementPackets.read(PlayMovementPackets.write(new Position(Double.NaN,Double.NEGATIVE_INFINITY,0,129)));
        check(Double.isNaN(nonfinite.x()) && nonfinite.y()==Double.NEGATIVE_INFINITY && nonfinite.flags()==129,
                "validation belongs to the server movement handler");
        byte[] commands = expected.get(2);
        for (int n=0;n<commands.length;n++) {
            byte[] truncated=Arrays.copyOf(commands,n); rejects(() -> CommandTreePacket.read(truncated));
        }
        rejects(() -> CommandTreePacket.read(Arrays.copyOf(commands,commands.length+1)));
        rejects(() -> CommandTreePacket.write(new Tree(List.of(new Node(new Root(),false,false,List.of(8),OptionalInt.empty())),0)));
        rejects(() -> readBatchStart(new byte[]{13,0}));
        System.out.println("PlayJoinBootstrapTest: 20 native packets match, join/command/movement/chunk decoding and bounds checked");
    }
    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
    @FunctionalInterface private interface Attempt { void run() throws Exception; }
    private static void rejects(Attempt a) throws Exception {
        try { a.run(); } catch (ProtocolException e) { return; }
        throw new AssertionError("expected protocol rejection");
    }
}
