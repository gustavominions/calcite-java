package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Native storage/chunk.calx isLightOn byte_or semantics on actual existing stock FULL owner. */
public final class StockNumericLightFlagTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos TRUE=new ChunkPos(128,128),FALSE=new ChunkPos(260,260),SCALARS=new ChunkPos(320,320);
    private static final int SY=4;
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final IntTag EXTRA=new IntTag(733);
    private record Vector(Tag flag,boolean lit){}
    private static final List<Vector> VECTORS=List.of(
            new Vector(new ByteTag((byte)-1),true),new Vector(new ByteTag((byte)0),false),
            new Vector(new ShortTag((short)256),false),new Vector(new IntTag(-257),true),
            new Vector(new LongTag(-256L),false),new Vector(new LongTag(0x1_0000_0001L),true),
            new Vector(new FloatTag(-.2f),true),new Vector(new FloatTag(128f),true),
            new Vector(new DoubleTag(.9d),false),new Vector(new DoubleTag(-0d),false),
            new Vector(new DoubleTag(256d),true), // floating clamp, not integer wrap
            new Vector(new FloatTag(Float.NaN),false),new Vector(new DoubleTag(Double.POSITIVE_INFINITY),true),
            new Vector(new DoubleTag(Double.NEGATIVE_INFINITY),true),new Vector(new StringTag("bad"),false),
            new Vector(null,false));
    private static int block(String name){return VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:"+name));}
    private static final class Immediate extends AbstractExecutorService{
        private boolean shutdown;
        public void execute(Runnable r){if(shutdown)throw new RejectedExecutionException();r.run();}
        public void shutdown(){shutdown=true;}
        public List<Runnable> shutdownNow(){shutdown=true;return List.of();}
        public boolean isShutdown(){return shutdown;}
        public boolean isTerminated(){return shutdown;}
        public boolean awaitTermination(long t,TimeUnit u){return shutdown;}
    }
    private static ChunkNbtDocument full(ChunkPos at,Tag flag,boolean torch){
        var doc=ChunkNbtDocument.createFull(at,-4);
        var fields=new LinkedHashMap<>(doc.tag().children());
        if(flag!=null)fields.put("isLightOn",flag);
        fields.put("fixture:root",EXTRA);
        if(torch){
            var registry=VanillaWorldRegistries.v26_4_1().blockStates();
            var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.size(),block("air"));
            blocks.set(15,8,8,block("torch"));
            var section=ChunkSectionNbt.create(SY).withPalette(RuntimePalette.Kind.BLOCK_STATES,registry,blocks);
            fields.put("sections",new ListTag(10,List.of(section.tag())));
        }
        return doc.withTag(new CompoundTag(fields));
    }
    private static byte[] raw(Path folder,ChunkPos at)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){return region.read(at).orElseThrow();}
    }
    private static ChunkNbtDocument disk(Path folder,ChunkPos at)throws IOException{return ChunkNbtDocument.read(raw(folder,at));}
    private static void write(Path folder,ChunkNbtDocument doc)throws IOException{
        var at=doc.position();
        try(var region=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){
            doc.writeTo(region,AnvilCompression.DEFLATE,1);
        }
    }
    private static void flag(ChunkNbtDocument doc,boolean lit){
        assert EXTRA.equals(doc.tag().children().get("fixture:root"));
        assert Objects.equals(doc.tag().children().get("isLightOn"),lit?new ByteTag((byte)1):null):doc.tag();
    }
    private static ChunkPos at(int index){return new ChunkPos(SCALARS.x()+index,SCALARS.z());}
    private static void witness(Path log,Path folder,Collection<ChunkPos> changed)throws Exception{
        for(var pos:changed)StockRegionPassTest.verifyCheckpoint(log,List.of(disk(folder,pos)));
    }
    public static void main(String[] args)throws Exception{
        var tmp=Files.createTempDirectory("stock-numeric-light");
        try{
            var root=Files.createDirectory(tmp.resolve("world"));var logs=Files.createDirectory(tmp.resolve("logs"));
            SavedWorldStartTest.setUp(root);var region=root.resolve("dimensions/minecraft/overworld/region");
            var trueDoc=full(TRUE,new LongTag(257),false);
            var falseDoc=full(FALSE,new IntTag(256),true);
            write(region,trueDoc);
            var halo=new ArrayList<ChunkPos>();
            for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++){
                var pos=new ChunkPos(FALSE.x()+x,FALSE.z()+z);halo.add(pos);
                write(region,pos.equals(FALSE)?falseDoc:full(pos,new ByteTag((byte)1),false));
            }
            for(int i=0;i<VECTORS.size();i++)write(region,full(at(i),VECTORS.get(i).flag(),false));
            var trueFile=region.resolve(TRUE.regionFilename());var falseFile=region.resolve(FALSE.regionFilename());
            var scalarFile=region.resolve(SCALARS.regionFilename());
            byte[] beforeTrue=Files.readAllBytes(trueFile),beforeFalse=Files.readAllBytes(falseFile),beforeScalars=Files.readAllBytes(scalarFile);
            var beforeHalo=new LinkedHashMap<ChunkPos,byte[]>();for(var pos:halo)beforeHalo.put(pos,raw(region,pos));
            var changed=new LinkedHashSet<ChunkPos>();
            var after=new LinkedHashMap<ChunkPos,byte[]>();
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var settings=StockLocalBlockCommandOwnerTest.settings(root);
                var bounds=owner.realms().stream().filter(r->r.name().equals(DIM)).findFirst().orElseThrow().bounds();
                var storage=owner.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
                // Existing strict preview and replacement decoder still
                // refuses non-Byte light flags.
                try{SavedChunkFeed.decodeStockForLighting(trueDoc,bounds);throw new AssertionError("strict decode widened");}
                catch(IOException expected){}
                var trueFull=storage.load(TRUE).orElseThrow();flag(trueFull.document(),true);
                var falseFull=storage.load(FALSE).orElseThrow();flag(falseFull.document(),false);
                try{SavedChunkFeed.decodeStock(falseFull.document(),bounds);throw new AssertionError("false flag called lit");}
                catch(IOException expected){}
                for(int i=0;i<VECTORS.size();i++)flag(storage.load(at(i)).orElseThrow().document(),VECTORS.get(i).lit());
                assert Arrays.equals(beforeTrue,Files.readAllBytes(trueFile))&&Arrays.equals(beforeFalse,Files.readAllBytes(falseFile))
                        &&Arrays.equals(beforeScalars,Files.readAllBytes(scalarFile));
                var oldLog=Files.readAllBytes(logs.resolve("journal-1.bin"));
                try{storage.save(TRUE,trueFull.document(),trueDoc,new AtomicBoolean(true));
                    throw new AssertionError("noncanonical replacement flag admitted");}
                catch(IOException expected){}
                assert Arrays.equals(beforeTrue,Files.readAllBytes(trueFile))&&Arrays.equals(oldLog,Files.readAllBytes(logs.resolve("journal-1.bin")));
                try(var level=new TicketedStockLevel(1,1,storage,pos->{throw new AssertionError("unexpected generation");},
                        new Immediate(),bounds.hasSky(),TICKS,()->1200L,bounds)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(TRUE,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,TRUE);
                    flag(level.full(TRUE).orElseThrow().document(),true);
                    assert Arrays.equals(beforeTrue,Files.readAllBytes(trueFile));
                    owner.rescueTick(1200);
                    var live=new LivePlayWorld(level,bounds.hasSky(),published->{});
                    live.replace(new BlockPos(TRUE.x()*16+8,64,TRUE.z()*16+8),block("glass"));
                    flag(disk(region,TRUE),true);changed.add(TRUE);
                }
                // A false numeric flag is relit through the actual existing
                // halo owner, not merely changed to true at load.
                try(var level=new TicketedStockLevel(1,1,storage,pos->{throw new AssertionError("unexpected generation");},
                        new Immediate(),bounds.hasSky(),TICKS,()->1201L,bounds)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(FALSE,new Ticket(Type.PREGEN,33))));
                    owner.rescueTick(1201);
                    TicketedStockReadinessTest.install(level,FALSE);
                    flag(level.full(FALSE).orElseThrow().document(),true);
                    var torch=new BlockPos(FALSE.x()*16+15,72,FALSE.z()*16+8);
                    var other=new BlockPos(torch.x()+1,torch.y(),torch.z());
                    assert level.light(torch,false)==14&&level.light(other,false)==13:
                            level.light(torch,false)+"/"+level.light(other,false);
                    var neighbor=new ChunkPos(FALSE.x()+1,FALSE.z());
                    assert disk(region,neighbor).section(SY).orElseThrow().light(false).orElseThrow().get(0,8,8)==13;
                    flag(disk(region,FALSE),true);
                }
                for(var pos:halo)if(!Arrays.equals(beforeHalo.get(pos),raw(region,pos)))changed.add(pos);
                assert changed.contains(FALSE)&&changed.contains(new ChunkPos(FALSE.x()+1,FALSE.z()));
                for(var pos:changed)after.put(pos,raw(region,pos));
                witness(logs.resolve("journal-1.bin"),region,changed);
                assert Arrays.equals(beforeScalars,Files.readAllBytes(scalarFile));
            }
            // Real cold replay from both pre-save region headers.
            Files.write(trueFile,beforeTrue);Files.write(falseFile,beforeFalse);
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                for(var row:after.entrySet())assert Arrays.equals(row.getValue(),raw(region,row.getKey())):row.getKey();
                for(var row:beforeHalo.entrySet())if(!after.containsKey(row.getKey()))assert Arrays.equals(row.getValue(),raw(region,row.getKey()));
                flag(disk(region,TRUE),true);flag(disk(region,FALSE),true);
                assert Arrays.equals(beforeScalars,Files.readAllBytes(scalarFile));
            }
            System.out.println("stock numeric light: "+VECTORS.size()+" native byte_value vectors, true raw CAS, false actual halo relight 14/13, "+changed.size()+" journaled physical slots and cold replay; strict preview/write unchanged");
        }finally{try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
