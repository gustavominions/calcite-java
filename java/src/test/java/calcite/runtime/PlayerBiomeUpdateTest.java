package calcite.runtime;

import calcite.wire.PlayWorldPackets;
import calcite.wire.PlayWorldPackets.BiomeData;
import calcite.wire.TcpFrameCodec;
import calcite.world.ChunkPacket;
import calcite.world.ChunkPos;
import calcite.world.ChunkProperties;
import calcite.world.WorldChunk;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public final class PlayerBiomeUpdateTest {
    public static void main(String[] args)throws Exception{
        var a=new ChunkPos(-2,3);
        var b=new ChunkPos(2,-1);
        var pending=new ChunkPos(-1,0);
        var center=new ChunkPos(0,0);
        var first=new WorldChunk(-16,2,ChunkProperties.vanilla26_4_1(),42);
        var second=new WorldChunk(-16,2,ChunkProperties.vanilla26_4_1(),53);
        var light=ChunkPacket.Light.fromLayers(List.of(),List.of());
        var loaded=new HashMap<ChunkPos,ChunkPacket>();
        loaded.put(a,ChunkPacket.fromWorld(a,first,light,List.of()));
        loaded.put(b,ChunkPacket.fromWorld(b,second,light,List.of()));
        var view=new PlayerChunkView(pos->Optional.ofNullable(loaded.get(pos)),
                PlayerChunkView.Rate.vanilla(),PlayerChunkView.DEFAULT_BYTES_PER_TICK);
        view.track(new PlayerChunkView.View(center,2),true);
        var batch=view.next(center,false).getFirst();
        check(Set.copyOf(batch.chunks()).equals(Set.of(a,b)),"both columns sent first");
        view.batchReceived(25);
        loaded.put(pending,ChunkPacket.fromWorld(pending,first,light,List.of()));
        view.readyAgain(pending);

        first.setBiome(0,-1,0,9);
        first.setBiome(0,0,0,9);
        second.setBiome(15,-16,15,1);
        var updateA=new BiomeData(a,first.writeBiomeSections());
        var updateB=new BiomeData(b,second.writeBiomeSections());
        var updatePending=new BiomeData(pending,first.writeBiomeSections());
        check(view.pending(pending)&&!view.sent(pending),"ready column has not reached the client");
        check(view.biomeUpdate(List.of(updatePending)).isEmpty(),"no refresh for an unsent column");
        var changed=List.of(updateB,updatePending,updateA);
        var firstRefresh=view.biomeUpdate(changed).orElseThrow();

        // Pinned Calx Chunk.fill_biomes, Chunk.biome_bytes and ClientboundChunksBiomes.
        List<byte[]> nativeBodies;
        try(var reader=new BufferedReader(new InputStreamReader(PlayerBiomeUpdateTest.class
                .getResourceAsStream("/wire/chunks-biomes-779.hex"),StandardCharsets.US_ASCII))){
            nativeBodies=reader.lines().map(HexFormat.of()::parseHex).toList();
        }
        check(Arrays.equals(firstRefresh,nativeBodies.getFirst()),"exact native multi-column refresh");
        check(PlayWorldPackets.readBiomes(nativeBodies.getFirst()).equals(List.of(updateB,updateA)),
                "native chunk keys and biome bytes in producer order");

        var transport=new TcpFrameCodec(20);
        var output=new ByteArrayOutputStream();
        for(var packet:batch.packets())transport.write(output,packet);
        transport.write(output,firstRefresh);
        var input=new ByteArrayInputStream(output.toByteArray());
        PlayWorldPackets.readBatchStart(transport.read(input));
        for(var pos:batch.chunks())check(ChunkPacket.decode(transport.read(input)).position().equals(pos),"initial chunk");
        check(PlayWorldPackets.readBatchFinish(transport.read(input))==2,"initial batch finished before refresh");
        check(Arrays.equals(transport.read(input),nativeBodies.getFirst())&&transport.read(input)==null,
                "client receives only the ordinary biome refresh after its chunks");

        var movement=view.track(new PlayerChunkView.View(new ChunkPos(3,-1),2),true);
        check(movement.forgotten().contains(a)&&view.sent(b),"one column forgotten and one retained");
        check(view.unacknowledged()==0&&view.desiredPerTick()==25,"refresh did not change batch flow");
        check(Arrays.equals(view.biomeUpdate(changed).orElseThrow(),nativeBodies.getLast()),
                "exact single-column refresh for retained view");
        System.out.println("Biome refresh: two exact Calx packets, ready-but-unsent and forgotten columns excluded");
    }

    private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
}
