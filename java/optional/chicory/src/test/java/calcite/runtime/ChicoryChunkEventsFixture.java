package calcite.runtime;

import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.plugin.*;
import calcite.plugin.wasm.ChicoryCohortProvider;
import calcite.wire.NbtCodec;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ChicoryChunkEventsFixture {
    private static final ChunkPos POS=new ChunkPos(-2,3);
    private static void check(boolean value) {if(!value)throw new AssertionError();}
    public static void main(String[] args)throws Exception {
        var root=Files.createTempDirectory("chicory-stock-");
        try{
            var wasm=root.resolve("chunk.wasm");
            Files.write(wasm,HexFormat.of().parseHex(Files.readString(Path.of("fixtures/chunk-events.hex")).replaceAll("\\s","")));
            var provider=new ChicoryCohortProvider();
            try {
                provider.wrap(List.of(new CohortPluginProvider.Module("minecraft",wasm,17,1)),root,(t,ps)->true);
                throw new AssertionError("accepted reserved plugin ID");
            } catch(IllegalArgumentException expected){check(expected.getMessage().equals("invalid plugin ID"));}
            run(root.resolve("shared"),wasm,false,17);
            run(root.resolve("wrapped"),wasm,true,17);
            var diagnostics=new ByteArrayOutputStream();
            var previous=System.err;
            try(var log=new PrintStream(diagnostics,true,java.nio.charset.StandardCharsets.UTF_8)){
                System.setErr(log);
                try{run(root.resolve("denied"),wasm,true,1);}finally{System.setErr(previous);}
            }
            check(diagnostics.toString(java.nio.charset.StandardCharsets.UTF_8).lines()
                    .filter(("plugin chunks callback returned "+CalciteV1.MISSING_CAPABILITY+": data_write: missing_capability")::equals).count()==4);
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("Chicory chunk events: both entry points, 4 scoped snapshots each, stale handles and storage denial passed");
    }
    private static void run(Path root,Path wasm,boolean wrapped,long grants)throws Exception {
        var backend=new ChicoryCohortProvider();
        PreparedCohortService.AfterTick next=(tick,players)->true;
        var runtime=wrapped?backend.wrap(List.of(new CohortPluginProvider.Module("chunks",wasm,grants,1)),root,next):
                new CalciteV1CohortRuntime(List.of(new CalciteV1CohortRuntime.Module("chunks",grants,1,
                        backend.factory("chunks",wasm,1))),root,next);
        var queues=new SavedChunkTicks.Queues(List.of(),List.of());
        var names=new SavedChunkTicks.Names(){public String name(int kind){return "minecraft:air";}public int id(String s){return 0;}};
        var storage=new TicketedStockChunks.Storage(){
            public Optional<FreshStockLighting.Full> load(ChunkPos p)throws IOException{
                var doc=ChunkNbtDocument.createFull(p,-4);
                var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new NbtCodec.ByteTag((byte)1));
                doc=doc.withTag(new NbtCodec.CompoundTag(tags));
                var body=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true));
                return Optional.of(new FreshStockLighting.Full(body.packet(),queues,doc));
            }
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos p,FreshStockLighting.Generated f,AtomicBoolean allowed){
                throw new AssertionError("read created an unsolicited chunk");
            }
        };
        byte[] expected=null;
        try(var pool=Executors.newSingleThreadExecutor();var level=new TicketedStockLevel(4,1,storage,
                p->{throw new AssertionError("read started generation");},pool,true,new SavedChunkTicks(names,names),()->0L)){
            var world=new PreparedCohortService.TicketedWorld(){
                public TicketedStockLevel level(){return level;}
                public void tick(){} public void close(){}
            };
            try{
                runtime.worldOpened(world);runtime.beforeTick(1);
                for(int turn=0;turn<2;turn++){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(POS,new Ticket(Type.UNKNOWN,33))));
                    check(level.startWork(POS,true));
                    long deadline=System.nanoTime()+10_000_000_000L;
                    while(!level.available(POS)){level.startWork(POS,false);if(System.nanoTime()>deadline)throw new AssertionError("no FULL");Thread.sleep(1);}
                    expected=NbtCodec.writeNetwork(level.fullSnapshot(POS).orElseThrow().tag());
                    for(int i=0;i<=Type.UNKNOWN.timeout;i++)level.ageTickets(true);
                    check(!level.fullResident(POS));
                }
            }finally{runtime.stopped();}
        }
        var records=root.resolve("chunks/records-v1.bin");
        if(grants==1){check(!Files.exists(records));return;}
        // Read the committed output, independently of whether an individual guest call returned.
        var found=new HashMap<String,byte[]>();
        try(var in=new DataInputStream(Files.newInputStream(records))){
            check(in.readInt()==0x434a5031);check(in.readInt()==2);
            for(int i=0;i<2;i++){
                check(in.readUnsignedByte()==0);in.readUTF();String key=in.readUTF();
                found.put(key,in.readNBytes(in.readInt()));
            }
            check(in.read()==-1);
        }
        check(Arrays.equals(expected,found.get("body")));
        check(Arrays.equals(new byte[]{10,1,0,1,'n',4,0},found.get("seen")));
    }
}
