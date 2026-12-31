package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

/** Actual currently held ordinary FULL saved row read and exact unique guard;
 * no new row admission, with physical source renewal and cold receipts. */
public final class StockRestBlockEntityRowsTest {
    static final String DIM="minecraft:overworld",REGION="dimensions/minecraft/overworld/region";
    static final int[] COUNTS={0,1,4,12,32,48,80,160,256};
    static final String[] TYPES={"barrel","furnace","chest","dropper","dispenser","blast_furnace","smoker","brewing_stand"};
    static final ChunkPos HEAVY=new ChunkPos(1,1);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    static ChunkPos column(int n){return new ChunkPos(n/3-1,n%3-1);}
    static BlockPos position(ChunkPos at,int i){return new BlockPos(at.x()*16+(i%8)*2,-48+i/64*16,at.z()*16+(i/8%8)*2);}
    static CompoundTag row(BlockPos p,int n,String name){
        // Native JavaHashMap field order for these actual canonical saved rows.
        var fields=new HashMap<String,Tag>();
        fields.put("id",new StringTag("minecraft:"+TYPES[n%TYPES.length]));
        fields.put("x",new IntTag(p.x()));fields.put("y",new IntTag(p.y()));fields.put("z",new IntTag(p.z()));
        fields.put("keepPacked",new ByteTag((byte)0));fields.put("Items",new ListTag(0,List.of()));
        fields.put("CustomName",new StringTag(name));
        return new CompoundTag(fields);
    }
    static void seed(Path root)throws Exception{
        StockDirectRegionHeldFixture.seed(root);
        Path region=root.resolve(REGION);
        for(int n=0;n<COUNTS.length;n++){
            ChunkPos at=column(n);int count=COUNTS[n];
            try(var file=AnvilRegionFile.open(region,at.regionX(),at.regionZ(),false)){
                var before=ChunkNbtDocument.readFrom(file,at).orElseThrow();
                var world=new WorldChunk(-64,24,ChunkProperties.vanilla26_4_1());
                var sections=new TreeMap<Integer,RuntimePalette>();var rows=new ArrayList<Tag>();
                for(int i=0;i<count;i++){
                    BlockPos p=position(at,i);int state=REG.blockStates().decode(new StringTag("minecraft:"+TYPES[i%TYPES.length]));
                    var palette=sections.computeIfAbsent(p.y()>>4,ignored->new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0));
                    palette.set(p.x()&15,p.y()&15,p.z()&15,state);world.setBlock(p.x()&15,p.y(),p.z()&15,state);
                    rows.add(row(p,i,"stock-"+n+"-"+i));
                }
                Collections.shuffle(rows,new Random(42+n));
                for(var entry:sections.entrySet())before=before.withSection(before.section(entry.getKey()).orElseThrow()
                        .withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),entry.getValue()));
                var heights=new LinkedHashMap<String,Tag>();
                for(var kind:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES))
                    heights.put(kind.name(),new LongArrayTag(world.heightWords(kind)));
                var fields=new LinkedHashMap<>(before.tag().children());
                fields.put("block_entities",new ListTag(rows.isEmpty()?0:10,rows));fields.put("Heightmaps",new CompoundTag(heights));
                before.withTag(new CompoundTag(fields)).writeTo(file,AnvilCompression.DEFLATE,1);
            }
        }
    }
    static final class Opened implements AutoCloseable {
        final SavedWorldStart saved;final ExecutorService workers;final TicketedStockLevel level;final LivePlayWorld world;
        final List<AutoCloseable> holds=new ArrayList<>();
        Opened(Path root)throws Exception{
            saved=SavedWorldStart.openWithPlayerPoseContinuity(root);saved.enableTicketedBootstrap();
            workers=Executors.newFixedThreadPool(2);
            var ticks=SavedChunkTicks.stockOwner();var storage=saved.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),ticks,FreshStockLighting::project);
            level=new TicketedStockLevel(2,1,storage,at->{throw new AssertionError("unexpected generation "+at);},workers,true,ticks,()->1L);
            world=new LivePlayWorld(level,true,edit->{throw new AssertionError("read unexpectedly emitted terrain change");});
            try{
                for(int n=0;n<COUNTS.length;n++)holds.add(level.holdSpawn(column(n)));
                for(int n=0;n<COUNTS.length;n++)StockLocalBlockCommandOwnerTest.load(level,column(n));
            }catch(Throwable failure){close();throw failure;}
        }
        public void close()throws Exception{
            try{for(var hold:holds)hold.close();level.close();}finally{try{workers.close();}finally{saved.close();}}
        }
    }
    static CompoundTag scalar(ChunkNbtDocument doc,BlockPos p){
        var source=doc.tag().children().get("block_entities");
        if(source instanceof ListTag list)for(Tag raw:list.elements())
            if(raw instanceof CompoundTag row&&new IntTag(p.x()).equals(row.children().get("x"))
                    &&new IntTag(p.y()).equals(row.children().get("y"))&&new IntTag(p.z()).equals(row.children().get("z")))return row;
        return null;
    }
    static String raw(CompoundTag row)throws Exception{
        if(row==null)return "0\t-";
        byte[] bytes=NbtCodec.writeNamed(new Named("",row));return bytes.length+"\t"+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
    static void receipts(Opened opened,String phase,List<String> lines)throws Exception{
        for(int n=0;n<COUNTS.length;n++){
            ChunkPos at=column(n);var body=opened.level.full(at).orElseThrow().document();byte[] before=body.bytes();
            for(int i=0;i<COUNTS[n]+8;i++){
                BlockPos p=position(at,i);
                var expected=scalar(body,p);var actual=opened.world.blockEntity(p).orElse(null);
                check(actual==expected,"actual read did not preserve source row identity "+n+" "+i);
                check(opened.world.uniqueBlockEntity(p,expected)==(expected!=null),"actual unique row "+n+" "+i);
                if(expected!=null)check(!opened.world.uniqueBlockEntity(p,row(p,i,"other "+i)),"wrong expected row accepted");
                lines.add(phase+"\t"+n+"\t"+i+"\t"+raw(actual));
            }
            check(Arrays.equals(before,body.bytes()),"read-only indexed source altered bytes");
        }
        check(opened.world.blockEntity(new BlockPos(3000,0,3000)).isEmpty(),"unheld query acquired row");
    }
    static void copy(Path root,Path target)throws IOException{
        Files.createDirectories(target);
        try(var paths=Files.list(root.resolve(REGION))){
            for(var file:paths.filter(p->p.getFileName().toString().endsWith(".mca")).toList())
                Files.copy(file,target.resolve(file.getFileName()),StandardCopyOption.REPLACE_EXISTING);
        }
    }
    private static ChunkNbtDocument with(ChunkNbtDocument doc,List<Tag> rows){
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("block_entities",new ListTag(rows.isEmpty()?0:10,rows));
        return doc.withTag(new CompoundTag(fields));
    }
    private static void controls(){
        var at=new ChunkPos(-2,1);var pos=position(at,1);var first=row(pos,0,"one");var second=row(pos,0,"two");
        var doc=ChunkNbtDocument.createFull(at,-4);
        // Detached only: prior first-row semantics and strict unique refusal,
        // unlike native last duplicate, are deliberately NOT changed.
        var dup=with(doc,List.of(first,second));
        check(dup.stockBlockEntityAt(pos).orElseThrow()==first&&!dup.stockUniqueBlockEntity(pos,first),"duplicate first/unique fallback changed");
        var malformed=new LinkedHashMap<>(first.children());malformed.put("x",new ShortTag((short)pos.x()));
        var bad=with(doc,List.of(new CompoundTag(malformed),first));
        check(bad.stockBlockEntityAt(pos).orElseThrow()==first&&bad.stockUniqueBlockEntity(pos,first),"typed-coordinate fallback changed");
        var unknown=new LinkedHashMap<>(first.children());unknown.put("id",new StringTag("demo:unproven"));
        var outside=position(new ChunkPos(-1,1),1);var outsideRow=row(outside,0,"far");
        var fallback=with(doc,List.of(new CompoundTag(unknown),outsideRow));
        check(fallback.stockBlockEntityAt(outside).orElseThrow()==outsideRow&&fallback.stockUniqueBlockEntity(outside,outsideRow),"unproved source scalar fallback changed");
        var high=new BlockPos(pos.x(),Integer.MAX_VALUE,pos.z());var low=new BlockPos(pos.x(),Integer.MIN_VALUE,pos.z());
        var signs=with(doc,List.of(row(high,0,"high"),row(low,1,"low")));
        check(signs.stockBlockEntityAt(high).orElseThrow().equals(row(high,0,"high"))
                &&signs.stockBlockEntityAt(low).orElseThrow().equals(row(low,1,"low")),"signed key aliases");
    }
    public static void main(String[] args)throws Exception{
        Path world=Files.createTempDirectory("stock-rest-position");
        Path output=args.length==0?null:Path.of(args[0]);var lines=new ArrayList<String>();
        try{
            controls();seed(world);
            if(output!=null)copy(world,output.resolve("before"));
            BlockPos changed=position(HEAVY,0);ChunkNbtDocument old;
            try(var opened=new Opened(world)){
                receipts(opened,"before",lines);
                old=opened.level.full(HEAVY).orElseThrow().document();
                var before=opened.world.blockEntity(changed).orElseThrow();
                check(opened.world.blockEntityField(changed,"CustomName",new StringTag("replacement")),"actual current owner row edit refused");
                var renewed=opened.level.full(HEAVY).orElseThrow().document();var actual=opened.world.blockEntity(changed).orElseThrow();
                check(renewed!=old&&actual!=before&&opened.world.uniqueBlockEntity(changed,actual)
                        &&!opened.world.uniqueBlockEntity(changed,before)&&old.stockBlockEntityAt(changed).orElseThrow()==before,
                        "current document lookup retained obsolete source row");
            }
            if(output!=null)copy(world,output.resolve("after"));
            try(var cold=new Opened(world)){
                receipts(cold,"after",lines);
                check(cold.world.blockEntity(changed).orElseThrow().children().get("CustomName").equals(new StringTag("replacement")),"cold replacement row");
            }
            String manifest=String.join("\n",lines)+"\n";
            try(var nativeRows=StockRestBlockEntityRowsTest.class.getResourceAsStream("stock-rest-block-entity-rows-26.4.1.tsv")){
                check(nativeRows!=null&&manifest.equals(new String(nativeRows.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII)),
                        "actual current/cold physical rows differ from native RestStore");
            }
            if(output!=null)Files.writeString(output.resolve("java.tsv"),manifest);
            System.out.println("actual nine signed FULL holders: "+lines.size()+" native row/miss receipts across before/cold after, immutable row identity, one actual replacement, unheld and detached fallback controls");
        }finally{try(var walk=Files.walk(world)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
