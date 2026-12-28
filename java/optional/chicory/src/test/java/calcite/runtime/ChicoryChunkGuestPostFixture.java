package calcite.runtime;
import calcite.plugin.*;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.Vec3;
import calcite.plugin.wasm.ChicoryEndpoint;
import calcite.runtime.*;
import calcite.world.*;
import calcite.wire.NbtCodec;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Real ticketed FULL owner and physical Anvil before/after, with an actual ABI1.1 guest. */
public final class ChicoryChunkGuestPostFixture {
    private static final ChunkPos AT=new ChunkPos(-2,3);
    private static final String OVER="minecraft:overworld";
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private record Delivery(long channel,byte[] bytes){}
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("chicory-held-chunk-post");
        var fixture=HexFormat.of().parseHex(Files.readString(Path.of("fixtures/held-chunk-post.hex")).replaceAll("\\s",""));
        var seen=new ArrayList<Delivery>();var backend=ChicoryEndpoint.module("held",fixture);
        CalciteV1PluginRuntime.Factory observe=()->{
            var guest=backend.open();
            return new CalciteV1PluginRuntime.Module(){
                public int abiVersion()throws Exception{return guest.abiVersion();}
                public boolean bind()throws Exception{return guest.bind();}
                public int onLoad(CalciteV1.ContextToken t,CalciteV1Core core)throws Exception{return guest.onLoad(t,core);}
                public int onCall(CalciteV1.ContextToken t,int kind,long target,int length,CalciteV1Core core)throws Exception{
                    int status=guest.onCall(t,kind,target,length,core);
                    if(kind==3){check(t.scope()==1&&status==0,"actual held region callback");seen.add(new Delivery(target,core.output()));}
                    return status;
                }
                public int onUnload(CalciteV1.ContextToken t,CalciteV1Core core)throws Exception{return guest.onUnload(t,core);}
                public void close()throws Exception{guest.close();}
            };
        };
        try{
            var regions=Files.createDirectories(root.resolve("region"));
            var doc=ChunkNbtDocument.createFull(AT,-4);
            var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new NbtCodec.ByteTag((byte)1));
            doc=doc.withTag(new NbtCodec.CompoundTag(fields));
            try(var file=AnvilRegionFile.open(regions,AT.regionX(),AT.regionZ(),false)){
                doc.writeTo(file,AnvilCompression.DEFLATE,1);
            }
            byte[] physical=doc.bytes();var loads=new AtomicInteger();
            var queues=new SavedChunkTicks.Queues(List.of(),List.of());
            var names=new SavedChunkTicks.Names(){public String name(int kind){return "minecraft:air";}public int id(String s){return 0;}};
            var storage=new TicketedStockChunks.Storage(){
                public Optional<FreshStockLighting.Full> load(ChunkPos at)throws IOException{
                    loads.incrementAndGet();
                    if(!at.equals(AT))throw new AssertionError("unexpected unrelated demand "+at);
                    try(var file=AnvilRegionFile.open(regions,at.regionX(),at.regionZ(),true)){
                        var saved=ChunkNbtDocument.readFrom(file,at).orElseThrow();
                        var body=SavedChunkFeed.decodeStock(saved,new SavedChunkFeed.Dimension(-64,24,true));
                        return Optional.of(new FreshStockLighting.Full(body.packet(),queues,saved));
                    }
                }
                public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos at,FreshStockLighting.Generated g,AtomicBoolean allowed){
                    throw new AssertionError("guest started generation");
                }
            };
            try(var pool=Executors.newSingleThreadExecutor();var level=new TicketedStockLevel(4,1,storage,
                    at->{throw new AssertionError("guest caused generation");},pool,true,new SavedChunkTicks(names,names),()->0L)){
                long first=install(level);
                var runtime=new CalciteV1CohortRuntime(List.of(new CalciteV1CohortRuntime.Module("held",1,1,observe)),
                        root.resolve("plugin-data"),(tick,players)->true,name->name.equals(OVER)?CalciteV1WorldBlocks.World.stock(level,name):null);
                var spawn=new LiveItemEntities.NaturalSpawn(7,new UUID(1798,7),"minecraft:pig",new Vec3(-31,65,49),0,10,false);
                try{
                    int reads=loads.get();
                    runtime.beforeTick(1);runtime.allowNaturalSpawn(OVER,spawn);runtime.continuePlaying(1,List.of());
                    runtime.beforeTick(2);runtime.continuePlaying(2,List.of());
                    check(seen.size()==1&&seen.getFirst().channel()==1&&Arrays.equals(seen.getFirst().bytes(),physical),"exact first physical body");
                    runtime.beforeTick(3);runtime.allowNaturalSpawn(OVER,spawn);runtime.continuePlaying(3,List.of()); // negative callback
                    runtime.beforeTick(4);runtime.allowNaturalSpawn(OVER,spawn); // channel3, old FULL permit
                    check(loads.get()==reads,"no guest extra loads");
                    for(int i=0;i<=Type.UNKNOWN.timeout;i++)level.ageTickets(true);
                    check(level.fullResidencyOrder(AT)==0,"old published FULL withdrawn");
                    long second=install(level);check(second!=first&&second>0,"physical new FULL order");
                    int reloaded=loads.get();
                    runtime.allowNaturalSpawn(OVER,spawn); // channel4, same directory handle reissued
                    runtime.continuePlaying(4,List.of());
                    runtime.beforeTick(5);runtime.continuePlaying(5,List.of());
                    check(seen.size()==2&&seen.getLast().channel()==4&&Arrays.equals(seen.getLast().bytes(),physical),
                            "only fresh FULL permit can deliver after withdrawal/rehold");
                    check(loads.get()==reloaded&&level.fullResidencyOrder(AT)==second,"no new hold or disk read by guest");
                }finally{runtime.stopped();}
            }
            try(var file=AnvilRegionFile.open(regions,AT.regionX(),AT.regionZ(),true)){
                check(Arrays.equals(physical,ChunkNbtDocument.readFrom(file,AT).orElseThrow().bytes()),"physical saved bytes unchanged");
            }
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("ok: actual ABI1.1 held FULL mailbox, physical Anvil exact, rollback, same stable handle reissued with new permit, no guest work");
    }
    private static long install(TicketedStockLevel level)throws Exception{
        level.restoreTickets(List.of(new TicketSavedData.Restored(AT,new Ticket(Type.UNKNOWN,33))));
        check(level.startWork(AT,true),"explicit owner ticket");
        long deadline=System.nanoTime()+10_000_000_000L;
        while(!level.fullResident(AT)){
            level.startWork(AT,false);if(System.nanoTime()>deadline)throw new AssertionError("no FULL");Thread.sleep(1);
        }
        return level.fullResidencyOrder(AT);
    }
}
