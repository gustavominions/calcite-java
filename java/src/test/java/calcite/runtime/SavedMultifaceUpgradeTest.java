package calcite.runtime;

import calcite.game.ChunkTickets.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPInputStream;
import java.util.*;
import java.util.concurrent.*;

/** Existing retained dry multiface UpgradeData projections across all stock types,
 * actual held center/3x3 save and cold receipt. No empty/destroyed/wet/BE or spreading state. */
public final class SavedMultifaceUpgradeTest {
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
    private record Native(Map<ChunkPos,int[]> before,Map<ChunkPos,int[]> after,CompoundTag upgrade,
                          List<SavedDryUpgrade.Change> changes){}
    private static void put(Map<ChunkPos,int[]> map,int x,int y,int z,int state){
        var col=new ChunkPos(AT.x()+(x>>4),AT.z()+(z>>4));var cells=map.get(col);check(cells!=null,"native held 3x3");
        int slot=offset(x&15,y,z&15);check(cells[slot]==0||cells[slot]==state,"consistent physical support");cells[slot]=state;
    }
    private static Native witness()throws Exception{
        var before=new LinkedHashMap<ChunkPos,int[]>();var after=new LinkedHashMap<ChunkPos,int[]>();
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
            var at=new ChunkPos(AT.x()+dx,AT.z()+dz);before.put(at,new int[CELLS]);after.put(at,new int[CELLS]);
        }
        var rows=new TreeMap<Integer,List<Integer>>();var edits=new ArrayList<SavedDryUpgrade.Change>();
        var states=new HashSet<Integer>();int sites=0,marks=0,finals=0;
        int[][] dirs={{0,-1,0},{0,1,0},{0,0,-1},{0,0,1},{-1,0,0},{1,0,0}};
        try(var in=new java.io.BufferedReader(new java.io.InputStreamReader(new GZIPInputStream(Objects.requireNonNull(
                SavedMultifaceUpgradeTest.class.getResourceAsStream("stock-saved-multiface-upgrade-native.tsv.gz"))),StandardCharsets.US_ASCII))){
            for(String line;(line=in.readLine())!=null;){
                String[] p=line.split("\t");if(p[0].equals("N")||p[0].equals("P")||p[0].equals("T"))continue;
                int[] n=Arrays.stream(p,1,p.length).mapToInt(Integer::parseInt).toArray();
                switch(p[0]){
                    case "C" -> {
                        int x=n[0],y=n[1],z=n[2];check(before.get(AT)[offset(x,y,z)]==0,"distinct native retained face");
                        for(var map:List.of(before,after)){
                            put(map,x,y,z,n[3]);for(int d=0;d<6;d++)put(map,x+dirs[d][0],y+dirs[d][1],z+dirs[d][2],n[4+d]);
                        }
                        states.add(n[3]);sites++;
                    }
                    case "I" -> {rows.computeIfAbsent(n[0],k->new ArrayList<>()).add(n[1]);marks++;}
                    case "W" -> {
                        int x=n[0],y=n[1],z=n[2];check(n[5]==18&&after.get(AT)[offset(x,y,z)]==n[3]&&n[3]!=n[4],"native ordered retained face flags18 edit");
                        check(REG.blockType(n[3])==REG.blockType(n[4])&&!REG.hasBlockEntity(n[4])&&n[4]!=0,"same dry block, no destruction");
                        after.get(AT)[offset(x,y,z)]=n[4];edits.add(new SavedDryUpgrade.Change(new BlockPos((AT.x()<<4)+x,y,(AT.z()<<4)+z),n[3],n[4]));
                    }
                    case "Q" -> {
                        int x=n[0],y=n[1],z=n[2];check(after.get(AT)[offset(x,y,z)]==n[3],"native final retained face");finals++;
                    }
                    default -> throw new AssertionError("unexpected native witness row");
                }
            }
        }
        check(sites==458&&finals==sites&&states.size()==189&&marks==540&&edits.size()==209,"native all dry nonempty masks/side matrix");
        var indices=new LinkedHashMap<String,Tag>();rows.forEach((k,v)->indices.put(Integer.toString(k),new IntArrayTag(v.stream().mapToInt(Integer::intValue).toArray())));
        var upgrade=new CompoundTag(Map.of("Indices",new CompoundTag(indices),"Sides",new ByteTag((byte)255)));
        return new Native(before,after,upgrade,List.copyOf(edits));
    }
    private static int state(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static Map<ChunkPos,WorldChunk> detached(Map<ChunkPos,ChunkNbtDocument> docs)throws IOException{
        var result=new LinkedHashMap<ChunkPos,WorldChunk>();for(var row:docs.entrySet())result.put(row.getKey(),SavedChunkFeed.decodeStock(row.getValue(),BOUNDS).world());return result;
    }
    private static void controls(Map<ChunkPos,ChunkNbtDocument> docs,CompoundTag upgrade)throws IOException{
        var center=docs.get(AT);var fields=new LinkedHashMap<>(upgrade.children());
        fields.put("neighbor_block_ticks",new ListTag(10,List.of(new CompoundTag(Map.of("i",new StringTag("minecraft:stone"))))));
        check(SavedDryUpgrade.prepare(with(center,"UpgradeData",new CompoundTag(fields)),BOUNDS,detached(docs)).isEmpty(),"unknown neighbor scheduling admitted");
        int initial=SavedChunkFeed.decodeStock(center,BOUNDS).world().block(2,-48,2);
        var name=REG.blockName(REG.blockType(initial));
        var props=new LinkedHashMap<String,Tag>();for(var d:List.of("down","up","north","south","west","east"))props.put(d,new StringTag("false"));
        props.put("waterlogged",new StringTag("false"));
        int empty=REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(name),"properties",new CompoundTag(props))));
        props.put("down",new StringTag("true"));props.put("waterlogged",new StringTag("true"));
        int wet=REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag(name),"properties",new CompoundTag(props))));
        for(int mode=0;mode<5;mode++){
            var copies=new LinkedHashMap<>(docs);
            int y=mode==1||mode==2?-48:-49;
            int replacement=switch(mode){case 0->0;case 1->empty;case 2->wet;case 3->state("moving_piston");default->state("chest");};
            var changed=putState(center,2,y,2,replacement);copies.put(AT,changed);
            check(SavedDryUpgrade.prepare(changed,BOUNDS,detached(copies)).isEmpty(),"empty/dynamic/wet/BE projection admitted "+mode);
        }
        var incomplete=detached(docs);incomplete.remove(new ChunkPos(AT.x()-1,AT.z()));
        check(SavedDryUpgrade.prepare(center,BOUNDS,incomplete).isEmpty(),"unheld halo admitted");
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
        var root=Files.createTempDirectory("saved-native-multiface-upgrade");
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
        var rows=witness();var docs=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();
        for(var row:rows.before.entrySet())docs.put(row.getKey(),body(row.getKey(),row.getValue(),row.getKey().equals(AT)?rows.upgrade:null));
        var worlds=detached(docs);for(var row:worlds.entrySet())exact(row.getValue(),rows.before.get(row.getKey()),row.getKey());
        var pass=SavedDryUpgrade.prepare(docs.get(AT),BOUNDS,worlds).orElseThrow();
        check(pass.changes().equals(rows.changes),"native exact ordered flags18 plan");
        int[] finalCenter=rows.before.get(AT).clone();
        for(var change:pass.changes()){
            var at=change.position();int idx=offset(at.x()&15,at.y(),at.z()&15);
            check(at.chunk().equals(AT)&&finalCenter[idx]==change.before(),"ordered center overlay");finalCenter[idx]=change.after();
        }
        check(Arrays.equals(finalCenter,rows.after.get(AT)),"native complete center body");
        for(var row:rows.before.entrySet())if(!row.getKey().equals(AT))check(Arrays.equals(row.getValue(),rows.after.get(row.getKey())),"native wrote neighboring terrain");
        controls(docs,rows.upgrade);
        docs=new LinkedHashMap<>(lit(docs));
        int compares=physical(docs,rows,pass.changes(),false)+physical(docs,rows,pass.changes(),true);
        System.out.printf("native retained dry multiface UpgradeData: all 189 nonempty dry states, 458 sites, 540 ordered indices + all 8 side scans; %d exact changes, %d body words, seven refusal controls, durable held/cold center and %d unchanged raw halo comparisons%n",pass.changes().size(),2*9*CELLS,compares);
    }
}
