package calcite.runtime;

import calcite.game.ScheduledBlockTicks;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.FloatTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.wire.PlayLevelInfoPackets;
import calcite.wire.TcpFrameCodec;
import calcite.world.LevelData;
import calcite.world.PreparedOverworldTick;
import calcite.world.SavedWorldClocks;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class PlayWorldAgeSyncTest {
    private record Reference(int attempt, long serverTick, long gameTime, byte[] body) {
        private static Reference read(String line) {
            var fields=line.split("\t");
            return new Reference(Integer.parseInt(fields[0]),Long.parseLong(fields[1]),Long.parseLong(fields[2]),
                    HexFormat.of().parseHex(fields[3]));
        }
    }

    public static void main(String[] args)throws Exception{
        var metadata=LevelData.parse(new CompoundTag(Map.of("Time",new LongTag(5_000_000_000L))));
        var clocks=SavedWorldClocks.load(Optional.of(new CompoundTag(Map.of("overworld",new CompoundTag(Map.of(
                "total_ticks",new LongTag(1000),"partial_tick",new FloatTag(.75F),"rate",new FloatTag(.5F)))))));
        var world=new PreparedOverworldTick(metadata,clocks,new ScheduledBlockTicks(),new ScheduledBlockTicks());
        var rate=new TickRate();
        List<Reference> original;
        try(var reader=new BufferedReader(new InputStreamReader(PlayWorldAgeSyncTest.class
                .getResourceAsStream("/wire/world-age-sync-779.tsv"),StandardCharsets.US_ASCII))){
            original=reader.lines().map(Reference::read).toList();
        }
        check(original.size()==3,"native fixture count");
        var transport=new TcpFrameCodec(6);
        var output=new ByteArrayOutputStream();
        long serverTick=0;
        int updates=0;
        for(int attempt=1;attempt<66;attempt++){
            if(attempt==20||attempt==41||attempt==61)continue;
            serverTick++;
            rate.setFrozen(serverTick>=20&&serverTick<=40);
            rate.tick();
            world.advanceClocks(rate.runs(),serverTick<41);
            var packet=PlayWorldAgeSync.packet(serverTick,world);
            var next=updates<original.size()?original.get(updates):null;
            check(packet.isPresent()==(next!=null&&next.attempt()==attempt),"exact global cadence at attempt "+attempt);
            if(packet.isPresent()){
                var got=packet.orElseThrow();
                check(next.serverTick()==serverTick&&next.gameTime()==world.gameTime(),"pre-level world age");
                check(Arrays.equals(got,next.body()),"exact native age packet at tick "+serverTick);
                check(PlayLevelInfoPackets.readTime(got).clocks().isEmpty(),"periodic update does not carry clock entries");
                transport.write(output,got);
                updates++;
            }
            world.tickTime(rate.runs(),ignored->{});
        }
        check(updates==original.size()&&world.gameTime()==5_000_000_041L,"world ran outside freeze only");
        var input=new ByteArrayInputStream(output.toByteArray());
        for(var nativePacket:original)check(Arrays.equals(transport.read(input),nativePacket.body()),"framed age update");
        check(transport.read(input)==null,"no extra packets");
        System.out.println("World age sync: three native age-only frames on server ticks 20, 40 and 60, before level time");
    }

    private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
}
