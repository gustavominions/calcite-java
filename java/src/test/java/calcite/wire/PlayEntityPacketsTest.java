package calcite.wire;

import calcite.wire.PackedVelocity.Vec;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import static calcite.wire.PlayEntityPackets.*;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;

public final class PlayEntityPacketsTest {
    private static final int ENTITY=300, DATA_INDEX=2;
    private static final Vec AT=new Vec(-.5,63.75,19), MOTION=new Vec(.25,-.125,1.25);
    private static final Angles ANGLES=new Angles(90,-45,75);
    private static final List<TrackedDeltaStep> STEPS=List.of(
            new TrackedDeltaStep(3,new Offset((short)2,(short)-1,(short)-14)),
            new TrackedDeltaStep(128,new Offset((short)-300,(short)301,(short)302)));

    private static PlayEntityMetadata.Update metadata() {
        return new PlayEntityMetadata.Update(ENTITY,List.of(
                new PlayEntityMetadata.Field(0,new PlayEntityMetadata.Tiny((byte)16)),
                new PlayEntityMetadata.Field(1,new PlayEntityMetadata.IntegerField(1,201)),
                new PlayEntityMetadata.Field(2,new PlayEntityMetadata.OptionalComponent(Optional.of(new NbtCodec.StringTag("Fixture marker")))),
                new PlayEntityMetadata.Field(3,new PlayEntityMetadata.Flag(true)),
                new PlayEntityMetadata.Field(4,new PlayEntityMetadata.Flag(true)),
                new PlayEntityMetadata.Field(5,new PlayEntityMetadata.Flag(true)),
                new PlayEntityMetadata.Field(6,new PlayEntityMetadata.IntegerField(20,2))));
    }

    static List<byte[]> emitFixture() throws Exception {
        var packets=new ArrayList<byte[]>();
        packets.add(write(new Bundle()));
        packets.add(write(new Spawn(ENTITY,new UUID(1,2),5,AT,MOTION,packDegrees(-45),packDegrees(90),(byte)0,0)));
        packets.add(PlayEntityMetadata.write(metadata()));
        for(var p:List.<Packet>of(
                new Velocity(ENTITY,false,new Vec(0,0,0)),
                new Velocity(ENTITY,false,MOTION),
                new Velocity(ENTITY,true,new Vec(10.5,-2,0)),
                new Delta(ENTITY,true,new LinearDelta(new Offset(Short.MIN_VALUE,(short)300,Short.MAX_VALUE)),Optional.empty()),
                new Delta(ENTITY,false,new LinearDelta(new Offset((short)200,(short)-200,(short)400)),Optional.of(new PackedAngles((byte)64,(byte)-32))),
                new Rotation(ENTITY,true,new PackedAngles((byte)-68,(byte)-32)),
                new Head(ENTITY,(byte)77),
                new Delta(ENTITY,true,new SteppedDelta(true,STEPS),Optional.empty()),
                new Delta(ENTITY,false,new SteppedDelta(false,STEPS),Optional.of(new PackedAngles((byte)-7,(byte)9))),
                new Sync(ENTITY,new LinearPosition(AT),ANGLES,false),
                new Sync(ENTITY,new SteppedPosition(List.of(new AbsoluteStep(AT,3),new AbsoluteStep(new Vec(.5,63.75,21),4)),true),ANGLES,true),
                new Teleport(ENTITY,AT,MOTION,90,-45,17,false),
                new Passengers(ENTITY,List.of(301,302)),
                new Remove(List.of(300,301,302)),new Bundle())) packets.add(write(p));
        return List.copyOf(packets);
    }

    public static void main(String[] args) throws Exception {
        List<byte[]> upstream;
        try(var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                PlayEntityPacketsTest.class.getResourceAsStream("/wire/entity-tracking-779.hex")),StandardCharsets.US_ASCII))) {
            upstream=reader.lines().map(HexFormat.of()::parseHex).toList();
        }
        var emitted=emitFixture();
        check(upstream.size()==18 && emitted.size()==upstream.size(),"complete native packet set");
        for(int i=0;i<upstream.size();i++) {
            var bytes=upstream.get(i); int at=i;
            check(Arrays.equals(bytes,emitted.get(i)),"native equality "+i);
            if(i==DATA_INDEX) check(PlayEntityMetadata.read(bytes).equals(metadata()),"metadata values");
            else check(Arrays.equals(write(read(bytes)),bytes),"canonical reencode "+i);
            for(int n=0;n<bytes.length;n++) {
                var cut=Arrays.copyOf(bytes,n); rejects(()->decode(at,cut));
            }
            rejects(()->decode(at,Arrays.copyOf(bytes,bytes.length+1)));
        }
        var spawn=(Spawn)read(upstream.get(1));
        check(spawn.type()==5 && spawn.uuid().equals(new UUID(1,2)) && spawn.position().equals(AT),"spawn fields");
        check(Math.abs(spawn.velocity().z()-1.25)<1e-4 && unpackDegrees(spawn.pitch())==-45,"velocity quantization and packed angle");
        check(packDegrees(-.1f)==-1,"negative fractional angle floors");
        check(((Delta)read(upstream.get(10))).path().equals(new SteppedDelta(true,STEPS)),"stepped delta and duration");
        check(((Sync)read(upstream.get(13))).path() instanceof SteppedPosition path && path.steps().size()==2
                && path.startImmediately(),"step positions, duration and flag");
        check(PackedVelocity.decode(PackedVelocity.encode(new Vec(Double.NaN,Double.POSITIVE_INFINITY,Double.NEGATIVE_INFINITY)))
                .equals(new Vec(0,17179869183.0,-17179869183.0)),"vanilla sanitizes NaN and clamps infinities");

        var stepHeader=new PacketWriter().varInt(id("move_entity_pos")).varInt(ENTITY).varInt(-1);
        rejects(()->read(stepHeader.toByteArray()));
        rejects(()->read(new PacketWriter().varInt(id("entity_position_sync")).varInt(ENTITY).varInt(2).toByteArray()));
        rejects(()->read(new PacketWriter().varInt(id("remove_entities")).varInt(65537).toByteArray()));
        rejects(()->PackedVelocity.decode(new byte[]{4,0,0,0,0,0,0}));
        rejects(()->PlayEntityMetadata.read(new PacketWriter().varInt(id("set_entity_data")).varInt(ENTITY)
                .u8(0).varInt(7).u8(255).toByteArray())); // registry-dependent ItemStack serializer not implemented here
        rejects(()->PlayEntityMetadata.read(new PacketWriter().varInt(id("set_entity_data")).varInt(ENTITY)
                .u8(0).varInt(8).bool(false).u8(0).varInt(8).bool(true).u8(255).toByteArray()));
        System.out.println("PlayEntityPacketsTest: exact native spawn, metadata, motion, paths, teleport, passengers and removal (18 packets)");
    }
    private static int id(String name) { return PacketRegistry.id(MinecraftProtocol.State.PLAY,CLIENTBOUND,name); }
    private static void decode(int at,byte[] bytes) throws IOException {
        if(at==DATA_INDEX) PlayEntityMetadata.read(bytes); else read(bytes);
    }
    @FunctionalInterface private interface Attempt { void run() throws Exception; }
    private static void rejects(Attempt task) throws Exception {
        try { task.run(); } catch(ProtocolException expected) { return; }
        throw new AssertionError("accepted malformed entity packet");
    }
    private static void check(boolean ok,String message) { if(!ok) throw new AssertionError(message); }
}
