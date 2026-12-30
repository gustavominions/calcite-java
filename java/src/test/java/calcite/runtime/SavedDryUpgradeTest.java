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

/** Actual native UpgradeData owner vs the physical existing stock held FULL
 * cut, including all eight sides and the exact cold center receipt. */
public final class SavedDryUpgradeTest {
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
    private static ChunkNbtDocument body(ChunkPos at,int[] states,CompoundTag upgrade){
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
        return upgrade==null?doc:with(doc,"UpgradeData",upgrade);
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
    private record Native(Map<ChunkPos,int[]> before,Map<ChunkPos,int[]> after,CompoundTag upgrade,String sha){}
    private static Native witness(Path path)throws Exception{
        byte[] raw=Files.readAllBytes(path);
        String sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
        check(raw.length==7_077_952&&sha.equals("0ec292e6a4568c3676c90e2e52d69b5954c5c2c1af3121d12e7a501c4013c7b4"),"pinned official native Level upgrade witness");
        var b=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        check(b.getInt()==0x44525550&&b.getInt()==255,"actual native complete side cut");
        int n=b.getInt(),m=b.getInt();check(n==11&&m==1,"native ordered indices");
        int[] first=new int[n],second=new int[m];for(int i=0;i<n;i++)first[i]=b.getInt();for(int i=0;i<m;i++)second[i]=b.getInt();
        var upgrade=new CompoundTag(Map.of("Indices",new CompoundTag(Map.of("7",new IntArrayTag(first),"8",new IntArrayTag(second))),"Sides",new ByteTag((byte)255)));
        var before=new LinkedHashMap<ChunkPos,int[]>();var after=new LinkedHashMap<ChunkPos,int[]>();
        for(var map:List.of(before,after))for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
            var at=new ChunkPos(AT.x()+dx,AT.z()+dz);int[] row=new int[CELLS];
            for(int i=0;i<row.length;i++)row[i]=b.getInt();map.put(at,row);
        }
        check(!b.hasRemaining(),"extra native witness bytes");return new Native(before,after,upgrade,sha);
    }
    private static int state(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static Map<ChunkPos,WorldChunk> detached(Map<ChunkPos,ChunkNbtDocument> docs)throws IOException{
        var result=new LinkedHashMap<ChunkPos,WorldChunk>();for(var row:docs.entrySet())result.put(row.getKey(),SavedChunkFeed.decodeStock(row.getValue(),BOUNDS).world());return result;
    }
    private static void controls(Map<ChunkPos,ChunkNbtDocument> docs,CompoundTag upgrade)throws IOException{
        var center=docs.get(AT);var fields=new LinkedHashMap<>(upgrade.children());
        fields.put("neighbor_block_ticks",new ListTag(10,List.of(new CompoundTag(Map.of("i",new StringTag("minecraft:stone"))))));
        check(SavedDryUpgrade.prepare(with(center,"UpgradeData",new CompoundTag(fields)),BOUNDS,detached(docs)).isEmpty(),"unknown neighbor scheduling admitted");
        for(int mode=0;mode<2;mode++){
            var copies=new LinkedHashMap<>(docs);
            int replacement=mode==0?state("chest"):REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:oak_fence"),"properties",new CompoundTag(Map.of("waterlogged",new StringTag("true"))))));
            var changed=putState(center,2,48,2,replacement);copies.put(AT,changed);
            check(SavedDryUpgrade.prepare(changed,BOUNDS,detached(copies)).isEmpty(),"unsupported dry fixer admitted "+mode);
        }
    }
    /** Correct source lighting before any physical ticket: the outer
     * detached ordinary blank ring completes every inner column's light halo. */
    private static Map<ChunkPos,ChunkNbtDocument> lit(Map<ChunkPos,ChunkNbtDocument> docs)throws IOException{
        var light=new LiveChunkLighting(BOUNDS);var incoming=new ArrayList<SavedChunkFeed.LoadedChunk>();
        int[] empty=new int[CELLS];
        for(int dz=-2;dz<=2;dz++)for(int dx=-2;dx<=2;dx++){
            var at=new ChunkPos(AT.x()+dx,AT.z()+dz);var doc=docs.get(at);
            if(doc==null)doc=body(at,empty,null);
            doc=with(doc,"isLightOn",new ByteTag((byte)0));
            incoming.add(SavedChunkFeed.decodeStockForLighting(doc,BOUNDS));
        }
        light.arriveUnlit(incoming);while(light.hasReadyLight())light.finishStep();
        var out=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();
        for(var at:docs.keySet()){
            check(!light.isAwaitingLight(at),"native input light halo incomplete");
            var doc=light.snapshot(at).orElseThrow();check(SavedDryUpgrade.source(doc,BOUNDS),"prelit source invalid");out.put(at,doc);
        }
        return out;
    }
    private static int physical(Map<ChunkPos,ChunkNbtDocument> docs,Native nativeRows,List<SavedDryUpgrade.Change> changes,boolean stale)throws Exception{
        var root=Files.createTempDirectory("saved-native-dry-upgrade");
        try{
            SavedWorldStartTest.setUp(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            var tickets=new ArrayList<TicketSavedData.Restored>();var halo=new LinkedHashMap<ChunkPos,byte[]>();
            for(var row:docs.entrySet()){
                write(folder,row.getValue());tickets.add(new TicketSavedData.Restored(row.getKey(),new Ticket(Type.PREGEN,33)));
            }
            byte[] after;
            var publications=new ArrayList<LiveChunkEditor.Edit>();
            try(var owner=SavedWorldStart.open(root)){
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,()->100L,BOUNDS)){
                    level.onLightPublished(publications::add);
                    level.restoreTickets(List.of(new TicketSavedData.Restored(AT,new Ticket(Type.PREGEN,33))));
                    TicketedStockReadinessTest.install(level,AT);
                    level.restoreTickets(tickets);
                    for(var ticket:tickets)if(!level.available(ticket.position())){
                        level.startWork(ticket.position(),true);level.startWork(ticket.position(),false);
                        check(level.available(ticket.position()),"existing native halo unavailable");
                    }
                    check(level.available(AT)&&!level.blocksTicking(AT),"upgrade ran before block readiness");
                    var held=ChunkNbtDocument.read(read(folder,AT));
                    check(SavedDryUpgrade.pending(held),"held FULL lost UpgradeData");
                    exact(SavedChunkFeed.decodeStock(held,BOUNDS).world(),nativeRows.before.get(AT),AT);
                    if(stale){var changed=new ChunkPos(AT.x()-1,AT.z());var raw=ChunkNbtDocument.read(read(folder,changed));
                        write(folder,with(raw,"InhabitedTime",new LongTag(raw.inhabitedTime()+1)));}
                    for(var ticket:tickets)if(!ticket.position().equals(AT))halo.put(ticket.position(),read(folder,ticket.position()));
                    publications.clear();
                    level.restoreTickets(List.of(new TicketSavedData.Restored(AT,new Ticket(Type.ENDER_PEARL,32))));
                    check(level.blocksTicking(AT),"existing owner did not become ready");
                    var complete=ChunkNbtDocument.read(read(folder,AT));
                    check(SavedDryUpgrade.pending(complete)==stale,"native upgrade completion marker");
                    exact(SavedChunkFeed.decodeStock(complete,BOUNDS).world(),(stale?nativeRows.before:nativeRows.after).get(AT),AT);
                    after=complete.bytes();
                    if(stale)check(Arrays.equals(after,held.bytes()),"stale read cut changed center");
                    var updates=publications.stream().map(LiveChunkEditor.Edit::block).filter(Objects::nonNull).toList();
                    check(updates.size()==(stale?0:changes.size()),"native flags18 block publication count: "+updates.size());
                    if(!stale)for(int i=0;i<changes.size();i++){
                        var change=changes.get(i);var update=updates.get(i);
                        check(update.packedPosition()==change.position().pack()&&update.stateId()==change.after(),"native flags18 ordered update");
                    }
                    for(var row:halo.entrySet()){
                        byte[] now=read(folder,row.getKey());
                        if(!Arrays.equals(row.getValue(),now)){
                            var beforeDoc=ChunkNbtDocument.read(row.getValue());var afterDoc=ChunkNbtDocument.read(now);
                            var keys=new TreeSet<>(beforeDoc.tag().children().keySet());keys.addAll(afterDoc.tag().children().keySet());
                            keys.removeIf(k->Objects.equals(beforeDoc.tag().children().get(k),afterDoc.tag().children().get(k)));
                            throw new AssertionError("upgrade changed physical read-only halo "+row.getKey()+" fields "+keys);
                        }
                    }
                }
            }
            try(var owner=SavedWorldStart.open(root)){
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                var cold=storage.load(AT).orElseThrow().document();
                check(Arrays.equals(after,cold.bytes()),"actual native upgrade cold bytes differed");
                exact(SavedChunkFeed.decodeStock(cold,BOUNDS).world(),(stale?nativeRows.before:nativeRows.after).get(AT),AT);
                for(var row:halo.entrySet()){
                    check(Arrays.equals(row.getValue(),read(folder,row.getKey())),"cold halo changed");
                    var neighbor=storage.load(row.getKey()).orElseThrow().document();
                    exact(SavedChunkFeed.decodeStock(neighbor,BOUNDS).world(),nativeRows.after.get(row.getKey()),row.getKey());
                }
            }
            return halo.size()*2;
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    public static void main(String[] args)throws Exception{
        check(args.length==1,"official native Level witness required");var rows=witness(Path.of(args[0]));
        var docs=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();
        for(var row:rows.before.entrySet())docs.put(row.getKey(),body(row.getKey(),row.getValue(),row.getKey().equals(AT)?rows.upgrade:null));
        var source=detached(docs);for(var row:source.entrySet())exact(row.getValue(),rows.before.get(row.getKey()),row.getKey());
        var pass=SavedDryUpgrade.prepare(docs.get(AT),BOUNDS,source).orElseThrow();
        int[] finalCenter=rows.before.get(AT).clone();
        for(var change:pass.changes()){
            var at=change.position();int offset=offset(at.x()&15,at.y(),at.z()&15);
            check(at.chunk().equals(AT)&&finalCenter[offset]==change.before(),"ordered center state overlay");
            finalCenter[offset]=change.after();
        }
        for(int i=0;i<CELLS;i++)if(finalCenter[i]!=rows.after.get(AT)[i])throw new AssertionError("native plan mismatch at "+i+": "+finalCenter[i]+" != "+rows.after.get(AT)[i]);
        check(pass.changes().size()>=30,"native complete dry owner did not change enough states");
        for(var row:rows.before.entrySet())if(!row.getKey().equals(AT))check(Arrays.equals(row.getValue(),rows.after.get(row.getKey())),"native wrote into neighboring terrain");
        controls(docs,rows.upgrade);
        docs=new LinkedHashMap<>(lit(docs));
        int compares=physical(docs,rows,pass.changes(),false)+physical(docs,rows,pass.changes(),true);
        System.out.printf("actual native Level UpgradeData: all 8 side scans, 12 indices, %d exact changes, %d native voxel words, actual center held/physical/cold and stale-halo refusal, %d unchanged raw halo comparisons; SHA-256 %s%n",pass.changes().size(),2*9*CELLS,compares,rows.sha);
    }
}
