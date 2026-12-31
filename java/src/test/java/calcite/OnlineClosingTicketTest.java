package calcite;

import calcite.game.ChunkTickets;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.runtime.LiveBlockPublications;
import calcite.runtime.StockLevelRandom;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Actual ordinary stock factory terminal publication of an already
 * existing canonical ticket bank; no input, peer or game turn. */
public final class OnlineClosingTicketTest {
    private static final String KEY="dimensions/minecraft/overworld/data/minecraft/chunk_tickets.dat";
    private static void check(boolean yes,String detail){if(!yes)throw new AssertionError(detail);}
    private record Row(ChunkPos at,Ticket ticket){
        CompoundTag pack(){
            var fields=new HashMap<String,Tag>();fields.put("type",new StringTag(ticket.type().id()));fields.put("level",new IntTag(ticket.level()));
            if(ticket.ticksLeft()!=0)fields.put("ticks_left",new LongTag(ticket.ticksLeft()));
            fields.put("chunk_pos",new IntArrayTag(new int[]{at.x(),at.z()}));return new CompoundTag(fields);
        }
    }
    private static CompoundTag read(Path file)throws Exception{
        var doc=NbtCodec.readNamed(AnvilCompression.GZIP.decompress(Files.readAllBytes(file)),NbtCodec.DEFAULT_LIMITS);
        return (CompoundTag)((CompoundTag)doc.tag()).children().get("data");
    }
    public static void main(String[] args)throws Exception{
        String given=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(given==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path assets=Path.of(given),temp=Files.createTempDirectory("ordinary-online-closing-tickets");
        try{
            Path world=temp.resolve("world"),logs=Files.createDirectory(temp.resolve("logs"));
            StockWorldInitializer.createFlat(world,assets,42);
            var file=world.resolve(KEY);
            if(!Files.getFileStore(world).supportsFileAttributeView("unix")
                    ||Files.readAttributes(world,java.nio.file.attribute.BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS).fileKey()==null){
                System.out.println("closing tickets exact physical identity unavailable");return;
            }
            var rows=List.of(new Row(new ChunkPos(1,1),new Ticket(Type.FORCED,31)),
                    new Row(new ChunkPos(-1,0),new Ticket(Type.PORTAL,30,17)),
                    new Row(new ChunkPos(0,0),new Ticket(Type.FORCED,31)),
                    new Row(new ChunkPos(0,0),new Ticket(Type.PORTAL,30,4)));
            var source=new CompoundTag(Map.of("tickets",new ListTag(10,rows.stream().map(row->(Tag)row.pack()).toList())));
            var envelope=new HashMap<String,Tag>();envelope.put("data",source);envelope.put("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION));
            Files.createDirectories(file.getParent());Files.write(file,AnvilCompression.GZIP.compress(NbtCodec.writeNamed(new Named("",new CompoundTag(envelope)))));
            // Detached input projection supplies expected exact ordered
            // tags; the independent native fixture proves table behavior.
            var detached=new ChunkTickets((sim,k,l,decreased)->{});
            for(var row:rows)detached.restore(row.at.pack(),row.ticket);
            detached.activate();
            var expected=detached.ordinaryClosingPersistentSnapshot().orElseThrow().packed();
            check(!expected.equals(source),"fixture did not exercise terminal order");
            var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
            try(var save=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20);var lane=Executors.newSingleThreadExecutor()){
                save.enableTicketedBootstrap();
                var factory=new OnlineWorldFactory(assets,registry,new LiveBlockPublications(),(d,e)->{},()->false,true,false,
                        id->StockLevelRandom.dimensionSeed(47,id));
                factory.ordinaryClosingTicketOrder(true);
                try(var owner=factory.open(save,lane)){
                    owner.bindFunctionRunner(ignored->{});
                    check(read(file).equals(source),"terminal order published before the actual stop");
                }
                check(read(file).equals(expected),"real ordinary stop did not use native terminal saved order");
                check(save.checkpointDrainedRescue(),"ordinary terminal ticket source not retired");
            }
            try(var cold=SavedWorldStart.openWithRescueJournal(world,logs,"world",16L<<20)){
                check(read(file).equals(expected),"real ordinary cold terminal ticket order differs");
            }
            System.out.println("actual ordinary online closing tickets: existing four records, no game turn or peer, native terminal order and exact cold retirement");
        }finally{try(var walk=Files.walk(temp)){for(var f:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
