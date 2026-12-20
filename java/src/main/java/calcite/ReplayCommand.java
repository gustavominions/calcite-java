package calcite;

import calcite.runtime.CalciteInputLog;
import calcite.runtime.LiveBlockPublications;
import calcite.runtime.PreparedCohortService;
import calcite.runtime.PreparedJoinPresentation;
import calcite.runtime.ReplayDriver;
import calcite.runtime.ReplayInputTape;
import calcite.runtime.StockScoreboardCommands;
import calcite.runtime.TickRate;
import calcite.wire.MinecraftProtocol;
import calcite.wire.PacketReader;
import calcite.wire.PacketRegistry;
import calcite.wire.PinnedStockRecipeBook;
import calcite.wire.PinnedStockRecipeProperties;
import calcite.wire.PinnedStockRecipeUpdate;
import calcite.wire.PinnedStockStonecutter;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.SavedWorldStart;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/** Offline replay for the supported plugin-free, movement-only recording subset. */
final class ReplayCommand {
    private ReplayCommand() {}
    private static final String HELP="""
            java -jar calcite-java.jar --replay-play --recording FILE --replay-world NEW_DIR --assets DIR
              [--players COUNT] [--operator UUID=LEVEL]...
            Uses FILE.world as the initial snapshot. NEW_DIR must not exist.
            Supports plugin-free recordings containing movement and connection housekeeping.
            Supply the same player capacity and operator levels as the recording server.
            """;
    private record Options(Path recording,Path world,Path assets,int players,Map<UUID,Integer> operators) {}
    private static Options options(String[] args){
        Path recording=null,world=null,assets=null;int players=20;
        var operators=new HashMap<UUID,Integer>();var seen=new java.util.HashSet<String>();
        for(int i=0;i<args.length;i++){
            String key=args[i];
            if(!key.equals("--operator")&&!seen.add(key))throw new IllegalArgumentException("duplicate "+key);
            if(++i>=args.length||args[i].isBlank()||args[i].startsWith("--"))throw new IllegalArgumentException("missing value for "+key);
            String value=args[i];
            switch(key){
                case "--recording" -> recording=Path.of(value);
                case "--replay-world" -> world=Path.of(value);
                case "--assets" -> assets=Path.of(value);
                case "--players" -> players=Integer.parseInt(value);
                case "--operator" -> {
                    int at=value.indexOf('=');
                    if(at<=0)throw new IllegalArgumentException("expected UUID=LEVEL");
                    String raw=value.substring(0,at);UUID id=UUID.fromString(raw);
                    int level=Integer.parseInt(value.substring(at+1));
                    if(!id.toString().equalsIgnoreCase(raw)||level<1||level>4||operators.putIfAbsent(id,level)!=null)
                        throw new IllegalArgumentException("invalid or duplicate operator");
                }
                default -> throw new IllegalArgumentException("unknown option "+key);
            }
        }
        if(recording==null||world==null||assets==null||players<2||players>64)
            throw new IllegalArgumentException("recording, replay world, assets or player capacity invalid");
        return new Options(recording,world,assets,players,Map.copyOf(operators));
    }

    private static final Set<String> SUPPORTED=Set.of("accept_teleportation","chunk_batch_received","keep_alive",
            "move_player_pos","move_player_pos_rot","move_player_rot","move_player_status_only","player_abilities",
            "player_input","client_information","custom_payload","player_loaded","client_tick_end");
    private static void preflight(Path recording)throws IOException{
        var log=CalciteInputLog.decode(Files.readAllBytes(recording));
        if(log.torn()!=0)throw new IOException("recording has a truncated tail");
        if(log.startupPlugins().isEmpty()||!log.startupPlugins().orElseThrow().isEmpty())
            throw new IOException("replay requires a recorded empty plugin roster");
        boolean admission=false;
        for(var entry:log.records()){
            if(entry.tag()==ReplayInputTape.JAVA_PLAY_ADMISSION)admission=true;
            if(entry.tag()!=ReplayInputTape.JAVA_PLAY_PACKET)continue;
            var reader=new PacketReader(entry.body());reader.varLong();
            String name=PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.SERVERBOUND,reader.varInt());
            if(!SUPPORTED.contains(name))throw new IOException("unsupported recorded Play packet: "+name);
        }
        if(!admission)throw new IOException("recording has no replay admission data");
    }

    static int run(String[] args){
        if(args.length==1&&args[0].equals("--help")){System.out.print(HELP);return 0;}
        Options opts;
        try{opts=options(args);}catch(IllegalArgumentException invalid){
            System.err.println("Invalid replay options: "+invalid.getMessage());return 2;
        }
        try{
            if(Files.exists(opts.world(),LinkOption.NOFOLLOW_LINKS))throw new IOException("replay world must be a new directory");
            preflight(opts.recording());
            var registry=PinnedVanillaRegistrySnapshot.load(opts.assets().resolve("registry-wire-779.bin"));
            var update=PinnedStockRecipeUpdate.compose(PinnedStockRecipeProperties.load(opts.assets().resolve("recipe-properties.tsv"),registry),
                    PinnedStockStonecutter.load(opts.assets().resolve("stonecutter.tsv")));
            var catalog=PinnedStockRecipeBook.load(opts.assets().resolve("recipe-book.tsv"));
            var report=ReplayDriver.run(opts.recording(),opts.world(),registry,(privateWorld,tape)->{
                var publications=new LiveBlockPublications();var rate=new TickRate();var count=new AtomicInteger();
                var factory=new OnlineWorldFactory(opts.assets(),registry,publications,
                        (dimension,edit)->publications.sink(dimension).accept(edit),rate::runs,true);
                return new ReplayDriver.Environment(){
                    private StockScoreboardCommands scoreboard;
                    @Override public PreparedCohortService.TicketedWorld openWorld(SavedWorldStart save)throws IOException{
                        scoreboard=StockScoreboardCommands.open(privateWorld);return factory.open(save);
                    }
                    @Override public PreparedJoinPresentation presentation(PinnedVanillaRegistrySnapshot registries,
                            PreparedCohortService.TicketedWorld world){return new PreparedJoinPresentation(registries,
                                    (ack,placed)->OnlineServer.view(opts.players(),count.get(),rate,update,catalog,placed,
                                            operatorLevel(ack.profile().id()),scoreboard.snapshot(),false));}
                    @Override public int operatorLevel(UUID player){return opts.operators().getOrDefault(player,0);}
                    @Override public java.util.Optional<LiveBlockPublications> publications(){return java.util.Optional.of(publications);}
                    @Override public java.util.Optional<TickRate> rate(){return java.util.Optional.of(rate);}
                    @Override public void afterTracking(long tick,java.util.List<calcite.runtime.PreparedWorldPlay> peers){
                        count.set(ReplayDriver.activePlayers(peers));
                    }
                };
            });
            System.out.println("Replay ticks "+report.ticks()+", compared "+report.compared()+", differences "+report.differences());
            report.first().ifPresent(d->System.out.println("First difference at tick "+d.tick()+": "+d.message()));
            if(report.compared()==0){System.err.println("No recorded output was available for comparison.");return 1;}
            return report.differences()==0?0:1;
        }catch(IOException|RuntimeException failure){
            System.err.println("Replay failed: "+failure.getMessage());return 1;
        }
    }
}
