package calcite.runtime;

import calcite.wire.PacketReader;
import calcite.wire.PacketWriter;
import calcite.wire.PlayBlockActionPackets;
import calcite.wire.PlayWorldPackets;
import calcite.wire.PlayWorldPackets.SectionBlock;
import calcite.wire.PlayWorldPackets.SectionPosition;
import calcite.wire.ProtocolException;
import calcite.world.BlockPos;
import calcite.world.ChunkPacket;
import calcite.world.ChunkPos;
import calcite.world.LiveChunkEditor;
import calcite.world.NibbleLayer;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

public final class LiveSectionPublicationsTest {
    public static void main(String[] args)throws Exception{
        List<byte[]> nativeBodies;
        try(var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                LiveSectionPublicationsTest.class.getResourceAsStream("/wire/section-updates-779.hex")),StandardCharsets.US_ASCII))){
            nativeBodies=reader.lines().map(HexFormat.of()::parseHex).toList();
        }
        var published=new LiveBlockPublications();
        var sink=published.sink("minecraft:overworld");
        var otherDimension=published.sink("minecraft:the_nether");
        var first=new SectionPosition(-2,-4,3);
        var upper=new BlockPos(-17,33,50);
        var other=new BlockPos(91,-2,-11);
        var light=ChunkPacket.Light.fromLayers(List.of(),List.of());
        var otherPacket=new ChunkPacket(other.chunk(),List.of(),new byte[]{0},List.of(),light);
        put(sink,upper,14);
        var changed=new LiveChunkEditor.Change(other.chunk(),otherPacket,null);
        sink.accept(new LiveChunkEditor.Edit(new PlayBlockActionPackets.Update(first.block(271).pack(),29), List.of(changed),
                List.of(new LiveChunkEditor.LightChange(other.chunk(), light, Set.of(), Set.of(0)))));
        put(sink,first.block(0),1);
        put(sink,other,501);
        put(otherDimension,other,501);
        put(sink,first.block(389),170);
        put(sink,first.block(4095),65536);
        for(int i=0;i<35;i++)put(sink,first.block((i*193+19)&4095),200000+i);
        put(sink,first.block(271),400000);
        var packets=published.drain();
        equal(packets.size(),5);
        equal(packets.get(0).column(),new ChunkPos(-2,3));
        exact(packets.get(0).body(),nativeBodies.get(0));
        exact(packets.get(1).body(),nativeBodies.get(1));
        exact(packets.get(2).body(),new ChunkPacket.LightUpdate(other.chunk(),light).encode());
        equal(packets.get(2).column(),other.chunk());
        exact(packets.get(3).body(),nativeBodies.get(2));
        exact(packets.get(4).body(),nativeBodies.get(2));
        equal(packets.get(4).dimension(),"minecraft:the_nether");
        equal(published.drain().size(),0);
        partialLight(published,sink,other);

        var decoded=PlayWorldPackets.readSectionBlocks(nativeBodies.getFirst());
        equal(decoded.position(),first);
        equal(decoded.blocks().getFirst(),new SectionBlock(0,1));
        equal(decoded.blocks().size(),39);
        equal(decoded.blocks().stream().filter(b->b.index()==271).toList(),List.of(new SectionBlock(271,400000)));
        var extremes=PlayWorldPackets.readSectionBlocks(nativeBodies.getLast());
        equal(extremes.position(),new SectionPosition(-2097152,-524288,2097151));
        equal(extremes.blocks(),List.of(new SectionBlock(0,0),new SectionBlock(4095,Integer.MAX_VALUE)));
        exact(PlayWorldPackets.writeSectionBlocks(extremes),nativeBodies.getLast());

        var wide=nativeBodies.getFirst();
        for(int n=0;n<wide.length;n++)rejected(Arrays.copyOf(wide,n));
        rejected(Arrays.copyOf(wide,wide.length+1));
        rejected(nativeBodies.get(1));
        int id=new PacketReader(wide).varInt();
        rejected(new PacketWriter().varInt(id).i64(0).varInt(4097).toByteArray());
        rejected(new PacketWriter().varInt(id).i64(0).varInt(1).varLong(1L<<44).toByteArray());
        System.out.println("Section publication: 4 exact native packet bodies, ordered light/cells, deduped wide states and realm isolation");
    }

    private static void put(Consumer<LiveChunkEditor.Edit> sink,BlockPos pos,int state){
        sink.accept(new LiveChunkEditor.Edit(new PlayBlockActionPackets.Update(pos.pack(),state),List.of()));
    }

    private static void partialLight(LiveBlockPublications published, Consumer<LiveChunkEditor.Edit> sink,
                                     BlockPos pos) throws Exception {
        var old = ChunkPacket.Light.fromLayers(Arrays.asList(light(4), null, light(0), light(12)),
                Arrays.asList(null, light(5), light(0), light(2)));
        var latest = ChunkPacket.Light.fromLayers(Arrays.asList(light(9), light(10), null, light(14)),
                Arrays.asList(light(0), light(7), light(8), null));
        var before = new LiveChunkEditor.LightChange(pos.chunk(), old, Set.of(0, 2, 7), Set.of(1, 3));
        var after = new LiveChunkEditor.LightChange(pos.chunk(), latest, Set.of(1), Set.of(0, 2));
        var block = new PlayBlockActionPackets.Update(pos.pack(), 1);
        sink.accept(new LiveChunkEditor.Edit(block, List.of(), List.of(before)));
        sink.accept(new LiveChunkEditor.Edit(block, List.of(), List.of(after)));
        var packets = published.drain();
        equal(packets.size(), 2);
        var expected = ChunkPacket.Light.fromLayers(Arrays.asList(light(9), light(10), null, null),
                Arrays.asList(light(0), light(7), light(8), null));
        exact(packets.getFirst().body(), new ChunkPacket.LightUpdate(pos.chunk(), expected).encode());
        exact(packets.getLast().body(), PlayBlockActionPackets.writeResponse(block));
        var savedOnly = new ChunkPacket(pos.chunk(), List.of(), new byte[]{0}, List.of(), latest);
        sink.accept(new LiveChunkEditor.Edit(block, List.of(new LiveChunkEditor.Change(pos.chunk(),savedOnly,null))));
        equal(published.drain().size(), 1);
    }

    private static NibbleLayer light(int value) { return new NibbleLayer(value); }
    private static void rejected(byte[] bytes)throws Exception{
        try{PlayWorldPackets.readSectionBlocks(bytes);throw new AssertionError("accepted malformed section packet");}
        catch(ProtocolException expected){}
    }
    private static void equal(Object a,Object b){if(!a.equals(b))throw new AssertionError(a+" != "+b);}
    private static void exact(byte[] a,byte[] b){equal(HexFormat.of().formatHex(a),HexFormat.of().formatHex(b));}
}
