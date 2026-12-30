package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.game.FlowingFluid.Direction;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** All native ordinary dry join families on the actual marked saved SPAWN
 * holder, its first block-ready post-process and its cold physical body. */
public final class SavedPostJoinShapesTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos AT=new ChunkPos(138,138);
    private static final int MIN=-64,SECTIONS=24;
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(MIN,SECTIONS,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final TicketedStockChunks.Generate NO_GENERATION=pos->{throw new AssertionError("saved column generated: "+pos);};
    private record Row(int x,int y,int z,int before,int[] neighbors,int after){}
    private static void check(boolean yes,String what){if(!yes)throw new AssertionError(what);}
    private static final class Immediate extends AbstractExecutorService{
        private boolean shutdown;
        public void execute(Runnable r){if(shutdown)throw new RejectedExecutionException();r.run();}
        public void shutdown(){shutdown=true;}
        public List<Runnable> shutdownNow(){shutdown=true;return List.of();}
        public boolean isShutdown(){return shutdown;}
        public boolean isTerminated(){return shutdown;}
        public boolean awaitTermination(long t,TimeUnit u){return shutdown;}
    }
    private static int state(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static ChunkNbtDocument with(ChunkNbtDocument doc,String key,Tag value){
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put(key,value);return doc.withTag(new CompoundTag(fields));
    }
    private static ChunkNbtDocument without(ChunkNbtDocument doc,String key){
        var fields=new LinkedHashMap<>(doc.tag().children());fields.remove(key);return doc.withTag(new CompoundTag(fields));
    }
    private static ChunkNbtDocument putState(ChunkNbtDocument doc,BlockPos local,int state){
        var sec=doc.section(local.y()>>4).orElseThrow();
        var palette=sec.palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
        palette.set(local.x(),local.y()&15,local.z(),state);
        return doc.withSection(sec.withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette));
    }
    private static ChunkNbtDocument body(ChunkPos at,List<Row> rows,boolean marked){
        var doc=ChunkNbtDocument.createFull(at,MIN>>4);
        int biome=REG.biomes().decode(new StringTag("minecraft:plains"));
        var palettes=new ArrayList<RuntimePalette>();
        var offsets=new ArrayList<List<Tag>>();
        for(int i=0;i<SECTIONS;i++){
            palettes.add(new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0));
            offsets.add(new ArrayList<>());
        }
        var placed=new HashMap<BlockPos,Integer>();
        for(var row:rows){
            var pos=new BlockPos(row.x,row.y,row.z);
            check(placed.putIfAbsent(pos,row.before)==null,"duplicate center");
            for(var d:Direction.values())check(placed.putIfAbsent(d.move(pos),row.neighbors[d.ordinal()])==null,"overlapping fixture");
            offsets.get((row.y-MIN)>>4).add(new ShortTag((short)((row.z<<8)|((row.y&15)<<4)|row.x)));
        }
        placed.forEach((pos,value)->palettes.get((pos.y()-MIN)>>4).set(pos.x(),pos.y()&15,pos.z(),value));
        var sections=new ArrayList<Tag>();var marks=new ArrayList<Tag>();
        for(int i=0;i<SECTIONS;i++){
            var sec=ChunkSectionNbt.create((MIN>>4)+i).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palettes.get(i))
                    .withPalette(RuntimePalette.Kind.BIOMES,REG.biomes(),new RuntimePalette(RuntimePalette.Kind.BIOMES,REG.biomes().size(),biome));
            sections.add(sec.tag());
            var row=offsets.get(i);marks.add(new ListTag(row.isEmpty()?0:2,row));
        }
        doc=with(doc,"sections",new ListTag(10,sections));
        if(marked){
            doc=with(with(doc,"status",new StringTag("minecraft:spawn")),"PostProcessing",new ListTag(9,marks));
            doc=without(doc,"isLightOn"); // require existing physical halo light
        }else doc=with(doc,"isLightOn",new ByteTag((byte)1));
        return doc;
    }
    private static void write(Path folder,ChunkNbtDocument doc)throws IOException{
        var at=doc.position();
        try(var region=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){doc.writeTo(region,AnvilCompression.DEFLATE,71);}
    }
    private static byte[] read(Path folder,ChunkPos at)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){return region.read(at).orElseThrow();}
    }
    private static void exact(WorldChunk world,List<Row> rows,boolean after){
        for(var row:rows){
            var pos=new BlockPos(row.x,row.y,row.z);
            check(world.block(row.x,row.y,row.z)==(after?row.after:row.before),
                    "native marked center "+pos+" expected "+(after?row.after:row.before));
            for(var d:Direction.values()){
                var n=d.move(pos);
                check(world.block(n.x(),n.y(),n.z())==row.neighbors[d.ordinal()],"neighbor state changed "+n);
            }
        }
    }
    public static void main(String[] args)throws Exception{
        check(args.length==1,"native complete shape row witness required");
        byte[] raw=Files.readAllBytes(Path.of(args[0]));
        String sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
        check(raw.length==20_344&&sha.equals("aa285d77499aac6076ccea6374ba82b12bee06424c254bf080357a67fae33901"),"pinned native dry join witness");
        var b=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        check(b.getInt()==14&&b.getInt()==26&&b.getInt()==37&&b.getInt()==462,"native complete 77-owner shape suite");
        var rows=new ArrayList<Row>();var owners=new HashSet<Integer>();
        while(b.hasRemaining()){
            int x=b.getInt(),y=b.getInt(),z=b.getInt(),initial=b.getInt();int[] n=new int[6];
            for(int i=0;i<6;i++)n[i]=b.getInt();
            rows.add(new Row(x,y,z,initial,n,b.getInt()));owners.add(REG.blockType(initial));
        }
        check(rows.size()==462&&owners.size()==77,"all native state owners");
        var before=body(AT,rows,true);
        var initial=SavedChunkFeed.decodeStockForLighting(with(before,"status",new StringTag("minecraft:full")),BOUNDS).world();
        exact(initial,rows,false);
        var plan=SavedPostProcessing.prepare(before,initial).orElseThrow();
        var expected=new ArrayList<SavedPostProcessing.Change>();
        for(var row:rows)if(row.before!=row.after)
            expected.add(new SavedPostProcessing.Change(new calcite.world.BlockPos((AT.x()<<4)+row.x,row.y,(AT.z()<<4)+row.z),row.after));
        check(plan.changes().equals(expected),"actual native dry ordered shape pass differs");
        // Unchanged fluid, cross-column and undecidable dynamic boundaries.
        // Section 3 (y=48) rather than a synthetic above-world query.
        var boundary=body(AT,List.of(),false);
        var baseMarks=new ArrayList<Tag>(Collections.nCopies(SECTIONS,new ListTag(0,List.of())));
        int y=48,section=(y-MIN)>>4;
        var wet=REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:oak_fence"),"properties",
                new CompoundTag(Map.of("waterlogged",new StringTag("true"))))));
        for(int mode=0;mode<3;mode++){
            int x=mode==1?0:4,z=4;
            var at=new BlockPos(x,y,z);
            var source=putState(boundary,at,mode==0?wet:state("oak_fence"));
            if(mode==2)source=putState(source,at.offset(1,0,0),state("moving_piston"));
            baseMarks.set(section,new ListTag(2,List.of(new ShortTag((short)((z<<8)|((y&15)<<4)|x)))));
            source=with(source,"PostProcessing",new ListTag(9,baseMarks));
            check(SavedPostProcessing.prepare(source,SavedChunkFeed.decodeStockForLighting(source,BOUNDS).world()).isEmpty(),
                    "unsupported dry mark boundary "+mode);
        }
        var root=Files.createTempDirectory("saved-post-join-native");
        try{
            SavedWorldStartTest.setUp(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            write(folder,before);
            var tickets=new ArrayList<TicketSavedData.Restored>();
            var halo=new LinkedHashMap<ChunkPos,byte[]>();
            for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++){
                var at=new ChunkPos(AT.x()+x,AT.z()+z);
                if(!at.equals(AT))write(folder,body(at,List.of(),false));
                tickets.add(new TicketSavedData.Restored(at,new Ticket(Type.PREGEN,33)));
            }
            byte[] after;
            try(var owner=SavedWorldStart.open(root)){
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                check(storage.borderProbe().orElseThrow().inspect(AT) instanceof TicketedStockChunks.SavedSpawn,
                        "real existing marked SPAWN owner refused");
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,()->100L,BOUNDS)){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(AT,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,AT);
                    level.restoreTickets(tickets);
                    for(var ticket:tickets)if(!level.available(ticket.position())){
                        level.startWork(ticket.position(),true);level.startWork(ticket.position(),false);
                        check(level.available(ticket.position()),"existing native halo unavailable");
                    }
                    check(level.available(AT)&&!level.blocksTicking(AT),"marked FULL ran before block readiness");
                    var held=ChunkNbtDocument.read(read(folder,AT));
                    check(SavedPostProcessing.hasMarks(held),"held FULL lost mark cut");
                    exact(SavedChunkFeed.decodeStock(held,BOUNDS).world(),rows,false);
                    for(var ticket:tickets)if(!ticket.position().equals(AT))halo.put(ticket.position(),read(folder,ticket.position()));
                    level.restoreTickets(List.of(new TicketSavedData.Restored(AT,new Ticket(Type.ENDER_PEARL,32))));
                    check(level.blocksTicking(AT),"native marked owner did not become ready");
                    var consumed=ChunkNbtDocument.read(read(folder,AT));
                    check(!SavedPostProcessing.hasMarks(consumed),"actual marked shape pass not durably cleared");
                    exact(SavedChunkFeed.decodeStock(consumed,BOUNDS).world(),rows,true);
                    after=consumed.bytes();
                    for(var row:halo.entrySet())check(Arrays.equals(row.getValue(),read(folder,row.getKey())),"actual mark wrote neighboring column");
                }
            }
            try(var owner=SavedWorldStart.open(root)){
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                var cold=storage.load(AT).orElseThrow().document();
                check(Arrays.equals(after,cold.bytes()),"actual native saved shape cold bytes differed");
                exact(SavedChunkFeed.decodeStock(cold,BOUNDS).world(),rows,true);
                for(var row:halo.entrySet())check(Arrays.equals(row.getValue(),read(folder,row.getKey())),"cold neighbor changed");
            }
            System.out.printf("77 complete native dry join owners, 462 native rows, %d changes; actual SPAWN held/FULL post-process/cold exact; 16 neighbor comparisons; SHA-256 %s%n",expected.size(),sha);
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
