package calcite.runtime;

import calcite.game.ChunkTickets.*;
import calcite.game.AuthoritativeMovement.*;
import calcite.game.Vec3;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

/** Actual native UpgradeData owner vs the physical existing stock held FULL
 * cut, including all four facings, both pair directions and exact saved rows. */
public final class SavedChestUpgradeTest {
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
    private static ChunkNbtDocument body(ChunkPos at,int[] states,CompoundTag upgrade,List<CompoundTag> rows){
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
        if(!rows.isEmpty())doc=with(doc,"block_entities",new ListTag(10,new ArrayList<>(rows)));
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
    private record Native(Map<ChunkPos,int[]> before,Map<ChunkPos,int[]> after,List<CompoundTag> beforeRows,
                          List<CompoundTag> afterRows,CompoundTag upgrade,String sha,int rawRows){}
    private static Map<ChunkPos,int[]> voxels(ByteBuffer b){
        var out=new LinkedHashMap<ChunkPos,int[]>();
        for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
            int[] states=new int[CELLS];for(int i=0;i<CELLS;i++)states[i]=b.getInt();
            out.put(new ChunkPos(AT.x()+dx,AT.z()+dz),states);
        }
        return out;
    }
    private static CompoundTag location(CompoundTag row,int x,int y,int z){
        var fields=new LinkedHashMap<>(row.children());fields.put("x",new IntTag(x));fields.put("y",new IntTag(y));fields.put("z",new IntTag(z));return new CompoundTag(fields);
    }
    private static List<CompoundTag> rows(ByteBuffer b,int count)throws IOException{
        var out=new ArrayList<CompoundTag>();
        for(int i=0;i<count;i++){
            int x=b.getInt(),y=b.getInt(),z=b.getInt(),n=b.getInt();byte[] raw=new byte[n];b.get(raw);
            var named=NbtCodec.readNamed(raw,NbtCodec.DEFAULT_LIMITS);
            check(named.tag() instanceof CompoundTag,"native saved chest row");var row=(CompoundTag)named.tag();
            check(new IntTag(x).equals(row.children().get("x"))&&new IntTag(y).equals(row.children().get("y"))&&new IntTag(z).equals(row.children().get("z")),"native full metadata identity");
            check(Arrays.equals(raw,NbtCodec.writeNamed(named)),"exact native named chest row bytes");
            out.add(location(row,(AT.x()<<4)+x,y,(AT.z()<<4)+z));
        }
        return List.copyOf(out);
    }
    private static Native witness(Path path)throws Exception{
        byte[] raw=Files.readAllBytes(path);String sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
        check(raw.length==7_088_744&&sha.equals("615df80a2c3bf9bae8cce77c36a69080f500557547b99c970571e0db5a117d31"),"pinned official native chest Level witness");
        var b=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        check(b.getInt()==0x43485550&&b.getInt()==16,"native complete paired chest owner");
        var indices=new TreeMap<String,Tag>();int total=0;
        for(int i=0;i<SECTIONS;i++){
            int n=b.getInt();int[] row=new int[n];for(int j=0;j<n;j++)row[j]=b.getInt();total+=n;
            if(n!=0)indices.put(Integer.toString(i),new IntArrayTag(row));
        }
        check(total==48,"native duplicate-mark source");
        var upgrade=new CompoundTag(Map.of("Indices",new CompoundTag(indices),"Sides",new ByteTag((byte)0)));
        var before=voxels(b);var beforeRows=rows(b,32);var after=voxels(b);var afterRows=rows(b,32);
        check(!b.hasRemaining(),"extra native witness data");return new Native(before,after,beforeRows,afterRows,upgrade,sha,raw.length);
    }
    private static Map<ChunkPos,WorldChunk> detached(Map<ChunkPos,ChunkNbtDocument> docs)throws IOException{
        var result=new LinkedHashMap<ChunkPos,WorldChunk>();for(var row:docs.entrySet())result.put(row.getKey(),SavedChunkFeed.decodeStock(row.getValue(),BOUNDS).world());return result;
    }
    private static ListTag rowList(List<CompoundTag> rows){return new ListTag(10,new ArrayList<>(rows));}
    private static List<CompoundTag> entities(ChunkNbtDocument doc){
        var list=(ListTag)doc.tag().children().get("block_entities");return list.elements().stream().map(t->(CompoundTag)t).toList();
    }
    private static void exactRows(List<CompoundTag> actual,List<CompoundTag> expected)throws IOException{
        check(actual.size()==expected.size(),"native chest row count");
        for(int i=0;i<actual.size();i++){
            check(actual.get(i).equals(expected.get(i)),"native saved chest row mismatch: "+actual.get(i)+" != "+expected.get(i));
            check(Arrays.equals(NbtCodec.writeNamed(new Named("",actual.get(i))),NbtCodec.writeNamed(new Named("",expected.get(i)))),"native exact saved chest NBT order/bytes "+i);
        }
    }
    private static void controls(Map<ChunkPos,ChunkNbtDocument> docs,Native witness)throws IOException{
        var center=docs.get(AT);var worlds=detached(docs);
        check(SavedDryUpgrade.prepare(center,BOUNDS,worlds).isEmpty(),"player/menu exclusion missing");
        var rows=new ArrayList<>(witness.beforeRows);rows.removeFirst();
        check(SavedDryUpgrade.prepare(with(center,"block_entities",rowList(rows)),BOUNDS,worlds,true).isEmpty(),"missing canonical pair row admitted");
        rows=new ArrayList<>(witness.beforeRows);var first=rows.getFirst();var fields=new LinkedHashMap<>(first.children());fields.put("LootTable",new StringTag("minecraft:chests/simple_dungeon"));rows.set(0,new CompoundTag(fields));
        check(SavedDryUpgrade.prepare(with(center,"block_entities",rowList(rows)),BOUNDS,worlds,true).isEmpty(),"unresolved loot row admitted");
        rows=new ArrayList<>(witness.beforeRows);fields=new LinkedHashMap<>(first.children());var items=(ListTag)fields.get("Items");fields.put("Items",new ListTag(10,List.of(items.elements().getFirst(),items.elements().getFirst())));rows.set(0,new CompoundTag(fields));
        check(SavedDryUpgrade.prepare(with(center,"block_entities",rowList(rows)),BOUNDS,worlds,true).isEmpty(),"duplicate stock slots admitted");
        var copy=new LinkedHashMap<>(docs);int chest=REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:chest"),"properties",new CompoundTag(Map.of("facing",new StringTag("north"),"type",new StringTag("single"),"waterlogged",new StringTag("false"))))));
        var east=new ChunkPos(AT.x()+1,AT.z());var moved=putState(center,15,40,4,chest);var movedOther=putState(copy.get(east),0,40,4,chest);
        var boundary=new ArrayList<>(witness.beforeRows);boundary.add(location(first,(AT.x()<<4)+15,40,(AT.z()<<4)+4));
        moved=with(with(moved,"block_entities",rowList(boundary)),"UpgradeData",new CompoundTag(Map.of("Sides",new ByteTag((byte)0),"Indices",new CompoundTag(Map.of("6",new IntArrayTag(new int[]{(8<<8)|(4<<4)|15}))))));
        copy.put(AT,moved);copy.put(east,movedOther);
        check(SavedDryUpgrade.prepare(moved,BOUNDS,detached(copy),true).isEmpty(),"cross-column chest write admitted");
    }
    /** Correct source lighting before any physical ticket: the outer
     * detached ordinary blank ring completes every inner column's light halo. */
    private static Map<ChunkPos,ChunkNbtDocument> lit(Map<ChunkPos,ChunkNbtDocument> docs)throws IOException{
        var light=new LiveChunkLighting(BOUNDS);var incoming=new ArrayList<SavedChunkFeed.LoadedChunk>();
        int[] empty=new int[CELLS];
        for(int dz=-2;dz<=2;dz++)for(int dx=-2;dx<=2;dx++){
            var at=new ChunkPos(AT.x()+dx,AT.z()+dz);var doc=docs.get(at);
            if(doc==null)doc=body(at,empty,null,List.of());
            doc=with(doc,"isLightOn",new ByteTag((byte)0));
            incoming.add(SavedChunkFeed.decodeStockForLighting(doc,BOUNDS));
        }
        light.arriveUnlit(incoming);while(light.hasReadyLight())light.finishStep();
        var out=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();
        for(var at:docs.keySet()){
            check(!light.isAwaitingLight(at),"native input light halo incomplete");
            var doc=light.snapshot(at).orElseThrow();check(SavedDryUpgrade.source(doc,BOUNDS,at.equals(AT)),"prelit source invalid");out.put(at,doc);
        }
        return out;
    }
    private static void enterSpectator(TicketedStockLevel level){
        var pos=new Vec3((AT.x()<<4)+8.5,100,(AT.z()<<4)+8.5);var zero=new Vec3(0,0,0);var base=Profile.SURVIVAL;
        var p=new Profile(Mode.SPECTATOR,base.abilities(),base.posture(),base.body());
        level.enter(17,new Snapshot(new Physics(pos,zero,false,false,false,false,null,false),new Angles(0,0),p,pos,pos,zero,0,0,0,false,0,true,false));
    }
    private static int physical(Map<ChunkPos,ChunkNbtDocument> docs,Native witness,List<SavedDryUpgrade.Change> changes,boolean spectator)throws Exception{
        var root=Files.createTempDirectory("saved-native-chest-upgrade");
        try{
            SavedWorldStartTest.setUp(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            var tickets=new ArrayList<TicketSavedData.Restored>();var halo=new LinkedHashMap<ChunkPos,byte[]>();
            for(var row:docs.entrySet()){
                write(folder,row.getValue());tickets.add(new TicketSavedData.Restored(row.getKey(),new Ticket(Type.PREGEN,33)));
            }
            var publications=new ArrayList<LiveChunkEditor.Edit>();byte[] after;
            try(var owner=SavedWorldStart.open(root)){
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                try(var level=new TicketedStockLevel(1,1,storage,NO_GENERATION,new Immediate(),true,TICKS,()->100L,BOUNDS)){
                    level.onLightPublished(publications::add);
                    level.restoreTickets(List.of(new TicketSavedData.Restored(AT,new Ticket(Type.PREGEN,33))));TicketedStockReadinessTest.install(level,AT);
                    level.restoreTickets(tickets);
                    for(var ticket:tickets)if(!level.available(ticket.position())){
                        level.startWork(ticket.position(),true);level.startWork(ticket.position(),false);check(level.available(ticket.position()),"existing halo unavailable");
                    }
                    check(!level.blocksTicking(AT),"paired chest upgrade ran before block readiness");
                    var held=ChunkNbtDocument.read(read(folder,AT));check(SavedDryUpgrade.pending(held),"held chest source lost UpgradeData");
                    exactRows(entities(held),witness.beforeRows);exact(SavedChunkFeed.decodeStock(held,BOUNDS).world(),witness.before.get(AT),AT);
                    for(var ticket:tickets)if(!ticket.position().equals(AT))halo.put(ticket.position(),read(folder,ticket.position()));
                    var projected=level.full(AT).orElseThrow().packet().blockEntities();
                    check(projected.size()==32&&projected.stream().allMatch(e->e.data()==null),"private chest inventory exposed");
                    if(spectator)enterSpectator(level);
                    publications.clear();level.restoreTickets(List.of(new TicketSavedData.Restored(AT,new Ticket(Type.ENDER_PEARL,32))));
                    check(level.blocksTicking(AT),"held block-ready owner unavailable");
                    var done=ChunkNbtDocument.read(read(folder,AT));check(SavedDryUpgrade.pending(done)==spectator,"native paired center receipt pending marker");
                    exactRows(entities(done),spectator?witness.beforeRows:witness.afterRows);
                    exact(SavedChunkFeed.decodeStock(done,BOUNDS).world(),(spectator?witness.before:witness.after).get(AT),AT);
                    after=done.bytes();
                    check(level.full(AT).orElseThrow().packet().blockEntities().equals(projected),"native private Items changed client projection");
                    var updates=publications.stream().map(LiveChunkEditor.Edit::block).filter(Objects::nonNull).toList();
                    check(updates.size()==(spectator?0:changes.size()),"native paired flag18 updates");
                    if(spectator){check(Arrays.equals(after,held.bytes()),"player gate changed physical source");level.leave(17);}
                    else for(int i=0;i<changes.size();i++)check(updates.get(i).packedPosition()==changes.get(i).position().pack()&&updates.get(i).stateId()==changes.get(i).after(),"ordered native other-first pair update");
                    for(var row:halo.entrySet())check(Arrays.equals(row.getValue(),read(folder,row.getKey())),"paired chest wrote read-only halo");
                }
            }
            try(var owner=SavedWorldStart.open(root)){
                var storage=owner.openStockChunkStorage(DIM,StockLocalBlockCommandOwnerTest.settings(root),TICKS,FreshStockLighting::project);
                var cold=storage.load(AT).orElseThrow().document();check(Arrays.equals(after,cold.bytes()),"cold chest state and Items receipt");
                exactRows(entities(cold),spectator?witness.beforeRows:witness.afterRows);
                exact(SavedChunkFeed.decodeStock(cold,BOUNDS).world(),(spectator?witness.before:witness.after).get(AT),AT);
                for(var row:halo.entrySet())check(Arrays.equals(row.getValue(),read(folder,row.getKey())),"cold halo changed");
            }
            return halo.size()*2;
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
    public static void main(String[] args)throws Exception{
        check(args.length==1,"native direct complete chest family witness required");var witness=witness(Path.of(args[0]));
        var docs=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();
        for(var row:witness.before.entrySet())docs.put(row.getKey(),body(row.getKey(),row.getValue(),row.getKey().equals(AT)?witness.upgrade:null,row.getKey().equals(AT)?witness.beforeRows:List.of()));
        var worlds=detached(docs);for(var row:worlds.entrySet())exact(row.getValue(),witness.before.get(row.getKey()),row.getKey());
        var pass=SavedDryUpgrade.prepare(docs.get(AT),BOUNDS,worlds,true).orElseThrow();
        int[] center=witness.before.get(AT).clone();check(pass.changes().size()==32,"native complete 16 chest pairs");
        for(var change:pass.changes()){
            var at=change.position();int i=offset(at.x()&15,at.y(),at.z()&15);
            check(at.chunk().equals(AT)&&center[i]==change.before(),"native ordered two-half transition");center[i]=change.after();
        }
        check(Arrays.equals(center,witness.after.get(AT)),"native center terrain mismatch");
        exactRows(pass.chestRows().elements().stream().map(t->(CompoundTag)t).toList(),witness.afterRows);
        int swapped=0;for(int i=0;i<32;i++)if(!Objects.equals(witness.beforeRows.get(i).children().get("Items"),witness.afterRows.get(i).children().get("Items")))swapped++;
        check(swapped==16,"native north/east swap vs south/west keep");
        for(var row:witness.before.entrySet())if(!row.getKey().equals(AT))check(Arrays.equals(row.getValue(),witness.after.get(row.getKey())),"native neighbor state changed");
        controls(docs,witness);docs=new LinkedHashMap<>(lit(docs));
        int compares=physical(docs,witness,pass.changes(),false)+physical(docs,witness,pass.changes(),true);
        System.out.printf("actual native Level CHEST upgrade: 16 pairs, 32 exact states, %d swapped Items rows, 64 exact native saved NBT rows, %d raw voxel words, player-present refusal, %d unchanged raw physical halos; native raw %d bytes SHA-256 %s%n",swapped,2*9*CELLS,compares,witness.rawRows,witness.sha);
    }
}
