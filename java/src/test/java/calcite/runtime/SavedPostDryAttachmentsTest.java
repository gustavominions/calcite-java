package calcite.runtime;

import calcite.game.ChunkTickets.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.GZIPInputStream;

/** Original native post_process and shape source on a held local dry adapter,
 * then physical saved SPAWN to held FULL, block readiness and cold source. */
public final class SavedPostDryAttachmentsTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos AT=new ChunkPos(-32,64); // four physical MCA files
    private static final int MIN=-64,SECTIONS=24,CELLS=98_304;
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(MIN,SECTIONS,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final TicketedStockChunks.Generate NO_GENERATION=pos->{throw new AssertionError("saved column generated: "+pos);};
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
    private static ChunkNbtDocument with(ChunkNbtDocument doc,String key,Tag value){
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put(key,value);return doc.withTag(new CompoundTag(fields));
    }
    private static ChunkNbtDocument body(ChunkPos at,int[] states,ListTag marks){
        var doc=ChunkNbtDocument.createFull(at,MIN>>4);
        int biome=REG.biomes().decode(new StringTag("minecraft:plains"));
        var sections=new ArrayList<Tag>();
        for(int i=0;i<SECTIONS;i++){
            var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
            for(int j=0;j<4096;j++)if(states[(i<<12)|j]!=0)blocks.set(j,states[(i<<12)|j]);
            var sec=ChunkSectionNbt.create((MIN>>4)+i).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),blocks)
                    .withPalette(RuntimePalette.Kind.BIOMES,REG.biomes(),new RuntimePalette(RuntimePalette.Kind.BIOMES,REG.biomes().size(),biome));
            sections.add(sec.tag());
        }
        doc=with(with(doc,"sections",new ListTag(10,sections)),"isLightOn",new ByteTag((byte)1));
        if(marks==null)return doc;
        var fields=new LinkedHashMap<>(doc.tag().children());fields.remove("isLightOn");
        fields.put("status",new StringTag("minecraft:spawn"));fields.put("PostProcessing",marks);
        return doc.withTag(new CompoundTag(fields));
    }
    private static ChunkNbtDocument putState(ChunkNbtDocument doc,int x,int y,int z,int state){
        var sec=doc.section(y>>4).orElseThrow();var palette=sec.palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
        palette.set(x,y&15,z,state);return doc.withSection(sec.withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette));
    }
    private static void write(Path folder,ChunkNbtDocument doc)throws IOException{
        var at=doc.position();
        try(var region=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){doc.writeTo(region,AnvilCompression.DEFLATE,71);}
    }
    private static byte[] read(Path folder,ChunkPos at)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){return region.read(at).orElseThrow();}
    }
    private static int offset(int x,int y,int z){return (y-MIN)*256+z*16+x;}
    private static void exact(WorldChunk world,int[] states,ChunkPos at){
        for(int y=MIN;y<320;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            int expected=states[offset(x,y,z)],actual=world.block(x,y,z);
            if(expected!=actual)throw new AssertionError("native voxel mismatch in "+at+" at "+x+","+y+","+z+": "+expected+" != "+actual);
        }
    }
    private record Mark(int x,int y,int z){}
    private record Native(Map<ChunkPos,int[]> before,Map<ChunkPos,int[]> after,List<Mark> marks,int owners,int groups,int supportBytes,String sha){}
    private static Map<ChunkPos,int[]> voxels(ByteBuffer b){
        var out=new LinkedHashMap<ChunkPos,int[]>();
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
            int[] states=new int[CELLS];for(int i=0;i<CELLS;i++)states[i]=b.getInt();out.put(new ChunkPos(AT.x()+dx,AT.z()+dz),states);
        }
        return out;
    }
    private static Native witness()throws Exception{
        byte[] raw;
        try(var in=new GZIPInputStream(Objects.requireNonNull(SavedPostDryAttachmentsTest.class
                .getResourceAsStream("native-post-dry-attachments-26.4.1.bin.gz")))){raw=in.readAllBytes();}
        String sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
        check(raw.length==7_119_992&&sha.equals("d4bacf95e5ebef378d8da52642ddb03e9b62a8a7156c049b8aa2de38874f4b4c"),"pinned native dry post-process source");
        var b=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        check(b.getInt()==0x50444154&&b.getInt()==REG.blockTypeCount()&&b.getInt()==REG.blockStates().size(),"complete official dry attachment receipt");
        int owners=b.getInt();check(owners==40,"complete stock dry attachment owners");var types=new HashSet<Integer>();int groups=0;
        for(int i=0;i<owners;i++){
            int type=b.getInt(),group=b.getInt();check(types.add(type)&&type<REG.blockTypeCount()&&group>=1&&group<=10,"native stock owner identity");
            groups|=1<<(group-1);
        }
        check(groups==1023,"native grouped shape coverage");
        int supportBytes=b.position()+REG.blockStates().size();
        try(var file=Objects.requireNonNull(SavedPostProcessing.class.getResourceAsStream("post-dry-attachments-26.4.1.bin.gz"));var gzip=new GZIPInputStream(file)){
            check(Arrays.equals(Arrays.copyOf(raw,supportBytes),gzip.readAllBytes()),"packaged native support bytes differ");
        }
        b.position(supportBytes);int n=b.getInt();var marks=new ArrayList<Mark>();
        for(int i=0;i<n;i++)marks.add(new Mark(b.getInt(),b.getInt(),b.getInt()));
        check(n==327,"native every owner fixture count");
        var before=voxels(b);var after=voxels(b);check(!b.hasRemaining(),"extra native witness bytes");
        var represented=new HashSet<Integer>();for(var mark:marks)represented.add(REG.blockType(before.get(AT)[offset(mark.x,mark.y,mark.z)]));
        check(represented.equals(types),"native proof omitted stock family");
        return new Native(before,after,List.copyOf(marks),owners,10,supportBytes,sha);
    }
    private static ListTag marks(List<Mark> marks){
        var bySection=new ArrayList<List<Tag>>();for(int i=0;i<SECTIONS;i++)bySection.add(new ArrayList<>());
        int prev=-1;for(var row:marks){
            int section=(row.y-MIN)>>4;check(section>=prev,"native witness mark section order differs");prev=section;
            bySection.get(section).add(new ShortTag((short)((row.z<<8)|((row.y&15)<<4)|row.x)));
        }
        return new ListTag(9,bySection.stream().<Tag>map(r->new ListTag(r.isEmpty()?0:2,r)).toList());
    }
    private static ChunkNbtDocument full(ChunkNbtDocument doc){return with(with(doc,"status",new StringTag("minecraft:full")),"isLightOn",new ByteTag((byte)1));}
    private static int state(String name){
        int bracket=name.indexOf('[');
        if(bracket<0)return REG.blockStates().decode(new StringTag("minecraft:"+name));
        var props=new LinkedHashMap<String,Tag>();
        for(var pair:name.substring(bracket+1,name.length()-1).split(",")){
            var kv=pair.split("=");props.put(kv[0],new StringTag(kv[1]));
        }
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name.substring(0,bracket)),
                "properties",new CompoundTag(props))));
    }
    private static void controls()throws IOException{
        int[] empty=new int[CELLS];var one=new Mark(4,48,4);var base=body(AT,empty,marks(List.of(one)));
        var dynamic=putState(putState(base,4,48,4,state("lantern")),4,47,4,state("shulker_box"));
        check(SavedPostProcessing.prepare(dynamic,SavedChunkFeed.decodeStock(full(dynamic),BOUNDS).world()).isEmpty(),"dynamic native support admitted");
        var wet=putState(base,4,48,4,state("lantern[waterlogged=true]"));
        check(SavedPostProcessing.prepare(wet,SavedChunkFeed.decodeStock(full(wet),BOUNDS).world()).isEmpty(),"fluid tick admitted");
        var scheduled=putState(base,4,48,4,state("observer"));
        check(SavedPostProcessing.prepare(scheduled,SavedChunkFeed.decodeStock(full(scheduled),BOUNDS).world()).isEmpty(),"scheduled shape admitted");
        var edge=putState(body(AT,empty,marks(List.of(new Mark(15,48,4)))),15,48,4,state("grass_block"));
        check(SavedPostProcessing.prepare(edge,SavedChunkFeed.decodeStock(full(edge),BOUNDS).world()).isEmpty(),"unheld adjacent column admitted");
    }
    private static int physical(Map<ChunkPos,ChunkNbtDocument> docs,Native witness)throws Exception{
        var root=Files.createTempDirectory("saved-native-post-dry-attachments");
        try{
            SavedWorldStartTest.setUp(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            var tickets=new ArrayList<TicketSavedData.Restored>();var halo=new LinkedHashMap<ChunkPos,byte[]>();
            for(var row:docs.entrySet()){
                write(folder,row.getValue());tickets.add(new TicketSavedData.Restored(row.getKey(),new Ticket(Type.PREGEN,33)));
            }
            byte[] after;var updates=new ArrayList<LiveChunkEditor.Edit>();
            try(var owner=SavedWorldStart.open(root)){
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                check(storage.borderProbe().orElseThrow().inspect(AT) instanceof TicketedStockChunks.SavedSpawn,"actual marked dry attachment SPAWN source refused");
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,()->100L,BOUNDS)){
                    level.onLightPublished(updates::add);
                    level.restoreTickets(List.of(new TicketSavedData.Restored(AT,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,AT);level.restoreTickets(tickets);
                    for(var ticket:tickets)if(!level.available(ticket.position())){
                        level.startWork(ticket.position(),true);level.startWork(ticket.position(),false);check(level.available(ticket.position()),"existing native halo unavailable");
                    }
                    check(level.available(AT)&&!level.blocksTicking(AT),"marked dry attachment ran before block readiness");
                    var held=ChunkNbtDocument.read(read(folder,AT));check(SavedPostProcessing.hasMarks(held),"held FULL lost native dry attachment marks");
                    exact(SavedChunkFeed.decodeStock(held,BOUNDS).world(),witness.before.get(AT),AT);
                    for(var ticket:tickets)if(!ticket.position().equals(AT))halo.put(ticket.position(),read(folder,ticket.position()));
                    updates.clear();level.restoreTickets(List.of(new TicketSavedData.Restored(AT,new Ticket(Type.ENDER_PEARL,32))));
                    check(level.blocksTicking(AT),"native dry attachment owner did not become ready");
                    var done=ChunkNbtDocument.read(read(folder,AT));check(!SavedPostProcessing.hasMarks(done),"native dry attachment marks not consumed");
                    exact(SavedChunkFeed.decodeStock(done,BOUNDS).world(),witness.after.get(AT),AT);after=done.bytes();
                    check(updates.stream().allMatch(e->e.block()==null),"native flags276 emitted visible block update");
                    check(TICKS.read(AT,done.tag()).equals(TICKS.read(AT,held.tag())),"native dry vegetation introduced scheduled work");
                    for(var row:halo.entrySet())check(Arrays.equals(row.getValue(),read(folder,row.getKey())),"native postProcess altered read-only halo");
                }
            }
            try(var owner=SavedWorldStart.open(root)){
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                var cold=storage.load(AT).orElseThrow().document();check(Arrays.equals(after,cold.bytes()),"actual native dry attachment cold bytes differ");
                exact(SavedChunkFeed.decodeStock(cold,BOUNDS).world(),witness.after.get(AT),AT);
                for(var row:halo.entrySet())check(Arrays.equals(row.getValue(),read(folder,row.getKey())),"cold native dry attachment halo changed");
            }
            return halo.size()*2;
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    public static void main(String[] args)throws Exception{
        check(args.length==0,"packaged pinned native dry source witness");var rows=witness();
        var docs=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();
        for(var row:rows.before.entrySet())docs.put(row.getKey(),body(row.getKey(),row.getValue(),row.getKey().equals(AT)?marks(rows.marks):null));
        var doc=docs.get(AT);var world=SavedChunkFeed.decodeStock(full(doc),BOUNDS).world();exact(world,rows.before.get(AT),AT);
        var plan=SavedPostProcessing.prepare(doc,world).orElseThrow();int[] center=rows.before.get(AT).clone();
        var expected=new ArrayList<SavedPostProcessing.Change>();
        for(var mark:rows.marks){int i=offset(mark.x,mark.y,mark.z);int after=rows.after.get(AT)[i];
            if(center[i]!=after){expected.add(new SavedPostProcessing.Change(new BlockPos((AT.x()<<4)+mark.x,mark.y,(AT.z()<<4)+mark.z),after));center[i]=after;}}
        check(Arrays.equals(center,rows.after.get(AT))&&plan.changes().equals(expected),"native complete ordered dry shape pass differs");
        for(var row:rows.before.entrySet())if(!row.getKey().equals(AT))check(Arrays.equals(row.getValue(),rows.after.get(row.getKey())),"native external voxel changed");
        controls();int comparisons=physical(docs,rows);
        System.out.printf("%d complete dry stock attachment/surface owners (%d groups), %d actual native source marks, %d exact changes, %d voxel words, %d native support bytes, exact held FULL/physical/cold, %d unchanged raw halos; SHA-256 %s%n",rows.owners,rows.groups,rows.marks.size(),expected.size(),2*9*CELLS,rows.supportBytes,comparisons,rows.sha);

    }
}
