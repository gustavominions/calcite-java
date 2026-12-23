package calcite;

import calcite.runtime.LiveBlockPublications;
import calcite.runtime.PreparedCohortService;
import calcite.runtime.TickRate;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PreparedCohortListener;
import calcite.wire.PreparedLoopbackLauncher;
import calcite.world.StockWorldInitializer;
import java.io.IOException;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;

public final class OnlineRescueCheckpointTest {
    public static void main(String[] args)throws Exception{
        var configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(configured==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(configured);
        var base=Files.createTempDirectory("calcite-stop-journal");
        try{
            var world=base.resolve("world");var logs=base.resolve("journals");
            StockWorldInitializer.createFlat(world,assets,42);
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            run(world,logs,assets,registry,false);
            // CAL-709: the first ordinary stock close saves each newly created
            // dimension's ticket data even when nobody placed a ticket.
            var firstTickets=new LinkedHashMap<Path,byte[]>();
            for(String name:List.of("overworld","the_end","the_nether")){
                var path=world.resolve("dimensions/minecraft/"+name+"/data/minecraft/chunk_tickets.dat");
                byte[] bytes=Files.readAllBytes(path);
                try(var in=new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(bytes))){
                    var root=(calcite.wire.NbtCodec.CompoundTag)calcite.wire.NbtCodec.readNamed(in.readAllBytes(),calcite.wire.NbtCodec.DEFAULT_LIMITS).tag();
                    assert root.children().get("DataVersion").equals(new calcite.wire.NbtCodec.IntTag(calcite.wire.MinecraftProtocol.DATA_VERSION));
                    assert root.children().get("data").equals(new calcite.wire.NbtCodec.CompoundTag(Map.of()));
                }
                firstTickets.put(path,bytes);
            }
            assert Files.notExists(logs.resolve("journal-1.bin"))&&Files.isRegularFile(logs.resolve("journal-2.bin"));
            long empty=Files.size(logs.resolve("journal-2.bin"));
            try{run(world,logs,assets,registry,true);throw new AssertionError("failed stop reported success");}
            catch(IOException expected){assert expected.toString().contains("fixture: stop"):expected;}
            assert Files.isRegularFile(logs.resolve("journal-1.bin"))&&Files.size(logs.resolve("journal-1.bin"))>empty;
            run(world,logs,assets,registry,false);
            assert Files.notExists(logs.resolve("journal-1.bin"))&&Files.size(logs.resolve("journal-2.bin"))==empty;
            for(var entry:firstTickets.entrySet())assert Arrays.equals(entry.getValue(),Files.readAllBytes(entry.getKey()));
            System.out.println("online rescue: clean stop trims, native empty dimension tickets, failed stop retains, replay and clean restart");
        }finally{try(var files=Files.walk(base)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }

    private static void run(Path world,Path logs,Path assets,PinnedVanillaRegistrySnapshot registry,boolean fail)throws Exception{
        var rate=new TickRate();
        var out=new LiveBlockPublications();
        var factory=new OnlineWorldFactory(assets,registry,out,(where,edit)->{},rate::runs,true);
        var policy=new PreparedCohortService.Policy("calcite-fixture",new UUID(21,1),32,true,rate,()->17L,2,20,Duration.ofSeconds(5));
        try(var listener=PreparedCohortListener.bind(PreparedLoopbackLauncher.Family.IPV4,0,200,30000,2)){
            PreparedCohortService.runWithTicketedWorld(listener,world,registry,(name,digest,ip)->Optional.empty(),policy,
                    (ack,placed)->{throw new AssertionError("fixture has no clients");},
                    new PreparedCohortService.AfterTick(){
                        public void worldOpened(PreparedCohortService.TicketedWorld owner){
                            var commands=new calcite.runtime.StockFunctionCommands();
                            owner.bindFunctionRunner(callback->commands.scheduled(callback,owner.functions().orElseThrow(),
                                    (cmd,permission)->{throw new AssertionError("empty stock world invoked "+cmd);}));
                        }
                        public boolean continuePlaying(long tick,List<PreparedCohortService.Player> players){return tick<2;}
                        public void stopped()throws IOException{if(fail)throw new IOException("fixture: stop");}
                    },factory,out,null,new PreparedCohortService.RescueOptions(logs,16L<<20));
        }
    }
}
