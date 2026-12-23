package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.*;
import java.util.zip.GZIPInputStream;

public final class ChunkSaveFailureLogTest {
    private static final ChunkPos AT=new ChunkPos(128,128);
    private static final BlockPos BLOCK=new BlockPos(2050,100,2050);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final String STORE="Failed to store chunk [128, 128]: ",SAVE="Failed to save chunk 128,128";

    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("calcite-chunk-save-log");
        var logger=Logger.getLogger(SavedWorldStart.class.getName());
        var logs=new ArrayList<LogRecord>();
        var capture=new Handler(){
            public void publish(LogRecord r){logs.add(r);}
            public void flush(){}
            public void close(){}
        };
        logger.addHandler(capture);
        try{
            SavedWorldStartTest.setUp(root);
            try(var world=SavedWorldStart.open(root);var in=new GZIPInputStream(
                    Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat")))){
                var settings=(CompoundTag)((CompoundTag)NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag()).children().get("data");
                for(var dimension:List.of("minecraft:overworld","minecraft:the_end")){
                    var bounds=world.realms().stream().filter(r->r.name().equals(dimension)).findFirst().orElseThrow().bounds();
                    var storage=world.openStockChunkStorage(dimension,settings,TICKS,FreshStockLighting::project);
                    var dir=root.resolve("dimensions/"+dimension.replace(':','/')+"/region");
                    var file=dir.resolve("r.4.4.mca");
                    var backup=dir.resolve("r.4.4.before");
                    var doc=ChunkNbtDocument.createFull(AT,bounds.minY()>>4);
                    var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
                    try(var region=AnvilRegionFile.open(dir,4,4,true)){
                        doc.withTag(new CompoundTag(fields)).writeTo(region,AnvilCompression.DEFLATE,1);
                    }
                    var publications=new ArrayList<LiveChunkEditor.Edit>();
                    try(var level=new TicketedStockLevel(1,1,storage,p->{throw new AssertionError("generated "+p);},
                            new Immediate(),bounds.hasSky(),TICKS,()->0L,bounds)){
                        level.restoreTickets(List.of(new TicketSavedData.Restored(AT,new Ticket(Type.PREGEN,33))));
                        TicketedStockReadinessTest.install(level,AT);
                        var live=new LivePlayWorld(level,bounds.hasSky(),publications::add);
                        for(String block:List.of("white_stained_glass","glass")){
                            logs.clear();
                            int prior=publications.size();
                            var oldPacket=level.full(AT).orElseThrow().packet().encode();
                            var oldFile=Files.readAllBytes(file);
                            Files.move(file,backup);
                            Files.createDirectory(file); // a deterministic, real write refusal on every OS
                            int state=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:"+block));
                            try{
                                try{
                                    live.replace(BLOCK,state);
                                    throw new AssertionError("directory accepted as region file");
                                }catch(IOException expected){
                                    check(expected.getMessage().contains("not a regular file"),"unexpected "+expected);
                                }
                                // Observe before any chunk completion, other input, retry or shutdown.
                                check(logs.size()==2,"failed save not logged immediately: "+logs.stream().map(LogRecord::getMessage).toList());
                                check(logs.get(0).getMessage().startsWith(STORE)&&logs.get(1).getMessage().equals(SAVE),"native diagnostic order");
                                check(logs.get(1).getThrown() instanceof IOException,"save failure cause missing");
                                check(publications.size()==prior&&Arrays.equals(oldPacket,level.full(AT).orElseThrow().packet().encode()),
                                        "failed save published a packet");
                                check(Arrays.equals(oldFile,Files.readAllBytes(backup)),"failed write touched original region");
                            }finally{
                                Files.delete(file);
                                Files.move(backup,file);
                            }
                            live.flush(); // retained edit retries once storage is writable
                            check(publications.size()==prior+1,"pending edit was lost");
                            check(logs.size()==2,"successful retry duplicated a diagnostic");
                            try(var region=AnvilRegionFile.openReadOnly(dir,4,4)){
                                var reopened=ChunkNbtDocument.readFrom(region,AT).orElseThrow();
                                var decoded=SavedChunkFeed.decodeStock(reopened,bounds);
                                check(decoded.world().block(2,100,2)==state,"retried block not durable");
                            }
                        }
                    }
                    check(logs.size()==2,"shutdown duplicated save diagnostic");
                }
            }
        }finally{
            logger.removeHandler(capture);
            try(var paths=Files.walk(root)){
                for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);
            }
        }
        System.out.println("chunk save failure: flat Overworld and End, two writes each, immediate diagnostics once per failed save, retry persisted, packet withheld");
    }
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    private static final class Immediate extends AbstractExecutorService {
        private boolean stopped;
        public void shutdown(){stopped=true;}
        public List<Runnable> shutdownNow(){stopped=true;return List.of();}
        public boolean isShutdown(){return stopped;}
        public boolean isTerminated(){return stopped;}
        public boolean awaitTermination(long timeout,TimeUnit unit){return stopped;}
        public void execute(Runnable job){job.run();}
    }
}
