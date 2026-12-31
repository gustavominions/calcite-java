package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

public final class StockTickBitsOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos A=new ChunkPos(-19,138);
    private static final ChunkProperties P=ChunkProperties.vanilla26_4_1();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private record Source(int plant,int lava,long[][][] words){}
    private static Source source()throws IOException{
        try(var stream=Objects.requireNonNull(StockTickBitsOwnerTest.class.getResourceAsStream("stock-tick-bits-native.tsv"));
            var r=new BufferedReader(new InputStreamReader(stream,StandardCharsets.UTF_8))){
            var ids=r.readLine().split("\\|");assert ids[0].equals("states");
            int plant=Integer.parseInt(ids[1]),lava=Integer.parseInt(ids[2]),n=0;
            var result=new long[4][4][64];
            for(String line;(line=r.readLine())!=null;){
                var cols=line.split("\\|");assert cols.length==66;
                int cut=Integer.parseInt(cols[0]),sec=Integer.parseInt(cols[1]);assert cut*4+sec==n++;
                for(int i=0;i<64;i++)result[cut][sec][i]=Long.parseUnsignedLong(cols[i+2]);
            }
            assert n==16;return new Source(plant,lava,result);
        }
    }
    private static final class Immediate extends AbstractExecutorService{
        private boolean down;
        public void execute(Runnable r){if(down)throw new RejectedExecutionException();r.run();}
        public void shutdown(){down=true;}public List<Runnable> shutdownNow(){down=true;return List.of();}
        public boolean isShutdown(){return down;}public boolean isTerminated(){return down;}
        public boolean awaitTermination(long n,TimeUnit u){return down;}
    }
    private static ChunkNbtDocument column(ChunkPos at,Source src){
        var doc=ChunkNbtDocument.createFull(at,-4);var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(fields));
        if(!at.equals(A))return doc;
        for(int sec=0;sec<4;sec++){
            var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),sec==1?src.plant():1);
            if(sec==0)for(int p=0;p<4096;p++){
                if(p%97==0)palette.set(p,src.plant());else if(p%211==0)palette.set(p,src.lava());
            }
            if(sec==3)palette.set(4095,src.lava());
            doc=doc.withSection(ChunkSectionNbt.create(sec-4).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette));
        }
        return doc;
    }
    private static void write(Path folder,ChunkNbtDocument doc)throws IOException{
        var at=doc.position();try(var region=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){
            doc.writeTo(region,AnvilCompression.DEFLATE,1);
        }
    }
    private static byte[] raw(Path folder)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(folder,A.regionX(),A.regionZ())){return region.read(A).orElseThrow();}
    }
    private static void verify(WorldChunk w,Source src,int cut){
        for(int sec=0;sec<4;sec++){
            var view=w.stockTickBits(sec);assert view!=null;long[] words=new long[64];
            for(int p=0;p<4096;p++){
                int x=p&15,y=p>>8,z=(p>>4)&15;int bits=x|(z<<8)|(y<<16);
                boolean got=view.mayTick(bits);
                int state=w.block(x,-64+sec*16+y,z);
                assert got==(P.ticking(state)||P.tickingFluid(state)):cut+"/"+sec+"/"+p;
                if(got)words[p>>6]|=1L<<(p&63);
            }
            assert Arrays.equals(words,src.words()[cut][sec]):cut+"/"+sec;
        }
    }
    private static void set(LivePlayWorld live,int sec,int p,int state)throws IOException{
        var pos=new BlockPos(A.x()*16+(p&15),-64+sec*16+(p>>8),A.z()*16+((p>>4)&15));
        if(live.replace(pos,state,2).isEmpty())throw new AssertionError("held stock edit refused "+pos);
    }
    public static void main(String[] args)throws Exception{
        if(!WorldChunk.stockTickBitsReferenceEnabled()){
            // Default must not allocate or use the exact reference cache.
            var defaultBody=new WorldChunk(-64,24,P);
            defaultBody.setBlock(0,-64,0,8);
            assert !defaultBody.supportsStockTickBits()&&defaultBody.stockTickBits(0)==null;
            Path executable=Path.of(System.getProperty("java.home"),"bin",
                    System.getProperty("os.name").startsWith("Windows")?"java.exe":"java");
            var child=new ProcessBuilder(executable.toString(),"-ea","-XX:ActiveProcessorCount=2","-Xmx650m",
                    "-Dcalcite.referenceStockTickBits=true","-cp",System.getProperty("java.class.path"),
                    StockTickBitsOwnerTest.class.getName()).inheritIO().start();
            if(child.waitFor()!=0)throw new AssertionError("explicit native TickBits child failed");
            return;
        }
        var src=source();var tmp=Files.createTempDirectory("stock-tick-bits-owner");
        try{
            var root=Files.createDirectory(tmp.resolve("world"));var logs=Files.createDirectory(tmp.resolve("logs"));
            SavedWorldStartTest.setUp(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)write(folder,column(new ChunkPos(A.x()+dx,A.z()+dz),src));
            byte[] after;
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var bounds=owner.realms().stream().filter(r->r.name().equals(DIM)).findFirst().orElseThrow().bounds();
                var ticks=SavedChunkTicks.stockOwner();
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),ticks,FreshStockLighting::project);
                try(var level=new TicketedStockLevel(1,1,storage,p->{throw new AssertionError("unexpected generation");},
                        new Immediate(),bounds.hasSky(),ticks,()->1230L,bounds)){
                    var tickets=new ArrayList<TicketSavedData.Restored>();
                    for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)tickets.add(new TicketSavedData.Restored(new ChunkPos(A.x()+dx,A.z()+dz),new Ticket(Type.PREGEN,33)));
                    level.restoreTickets(tickets);
                    for(var at:level.fullDemand())TicketedStockReadinessTest.install(level,at);
                    var held=level.editable(A).orElseThrow().world();
                    var initial=raw(folder);verify(held,src,0);assert Arrays.equals(initial,raw(folder));
                    // The pure cache release/reacquire cannot change terrain.
                    var released=held.stockTickBits(0);held.releaseStockTickBits();
                    assert released!=held.stockTickBits(0);verify(held,src,0);
                    owner.rescueTick(1230);
                    var live=new LivePlayWorld(level,bounds.hasSky(),published->{});
                    for(int i=0;i<32;i++)set(live,0,i*97,1);
                    set(live,1,0,1);set(live,2,2057,src.lava());set(live,3,4095,1);
                    var current=level.editable(A).orElseThrow().world();verify(current,src,1);
                    current.releaseStockTickBits();verify(current,src,2);
                    after=raw(folder);
                }
            }
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var bounds=owner.realms().stream().filter(r->r.name().equals(DIM)).findFirst().orElseThrow().bounds();
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),SavedChunkTicks.stockOwner(),FreshStockLighting::project);
                var doc=storage.load(A).orElseThrow().document();
                var cold=SavedChunkFeed.decodeStock(doc,bounds).world();verify(cold,src,3);
                assert Arrays.equals(after,raw(folder));
            }
            System.out.println("Native TickBits: 1,024 words / 65,536 cell bits across held, edited, released/rebuilt and physical cold cuts; 35 actual ordinary edits; MCA read unchanged and cold exact");
        }finally{try(var files=Files.walk(tmp)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
