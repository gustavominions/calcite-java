package calcite.runtime;

import calcite.game.ChunkDistanceManager;
import calcite.game.ChunkTickets;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.io.*;
import java.util.zip.*;

/** Actual exclusive SavedWorldStart storage and ticket-level receiver, with
 * the identical native retained source and generated section receipts. */
public final class StockRetainedSectionReceiverTest {
    static final String DIM="minecraft:overworld";
    static final ChunkPos OLD=new ChunkPos(3,1),CENTER=new ChunkPos(6,1);
    static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    static void need(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    static byte[] resource(String name)throws IOException{
        try(var in=new GZIPInputStream(Objects.requireNonNull(StockRetainedSectionReceiverTest.class.getResourceAsStream("/calcite/world/"+name)))){return in.readAllBytes();}
    }
    // Positive physical control: remove 32 already-existing granite cells
    // from the prior native source. Native's rerun emits all 900 tuples
    // identically, but these are now real mutations, not successful no-ops.
    static byte[] positiveInput()throws Exception{
        var doc=ChunkNbtDocument.read(resource("native-unstructured-lit.nbt.gz"));
        var lines=new String(resource("retained-stock-section-sets.tsv.gz"),java.nio.charset.StandardCharsets.UTF_8).split("\n");
        var reg=VanillaWorldRegistries.v26_4_1().blockStates();
        var seen=new HashSet<String>();var sections=new TreeMap<Integer,RuntimePalette>();
        for(var row:lines){
            var r=row.split("\\|");
            if(!r[6].equals("2")||!seen.add(r[3]+"|"+r[4]+"|"+r[5]))continue;
            int x=Integer.parseInt(r[3])&15,y=Integer.parseInt(r[4]),z=Integer.parseInt(r[5])&15;
            var palette=sections.get(y>>4);
            if(palette==null){palette=doc.section(y>>4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,reg).orElseThrow();sections.put(y>>4,palette);}
            need(palette.get(x,y&15,z)==2,"changed original granite");
            palette.set(x,y&15,z,1);if(seen.size()==32)break;
        }
        for(var e:sections.entrySet())doc=doc.withSection(doc.section(e.getKey()).orElseThrow().withPalette(RuntimePalette.Kind.BLOCK_STATES,reg,e.getValue()));
        byte[] raw=doc.bytes();
        need(seen.size()==32&&sections.size()==3&&HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(raw))
            .equals("abf7bb065ee697ae8ffcb1f76a56af8e6514b81af2f5583b81048322dfe2fb60"),"positive native input differs");
        return raw;
    }
    static String sha(byte[] b)throws Exception{
        return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(b));
    }
    // Keep the independent exact terrain/light witness alongside full packet parity.
    static String sectionPacket(ChunkPacket p)throws Exception{
        return sha(new ChunkPacket(p.position(),p.heightmaps(),p.sections(),List.of(),p.light()).encode());
    }
    static CompoundTag stem(String dim,String preset){
        var biome=new CompoundTag(Map.of("type",new StringTag("minecraft:multi_noise"),"preset",new StringTag(preset)));
        var generator=new CompoundTag(Map.of("type",new StringTag("minecraft:noise"),"settings",new StringTag(dim.equals("minecraft:the_nether")?"minecraft:nether":dim.equals("minecraft:the_end")?"minecraft:end":dim),"biome_source",biome));
        return new CompoundTag(Map.of("type",new StringTag(dim),"generator",generator));
    }
    static CompoundTag settings(){
        return new CompoundTag(Map.of("seed",new LongTag(0),"generate_structures",new ByteTag((byte)0),
                "dimensions",new CompoundTag(Map.of(DIM,stem(DIM,DIM),
                    "minecraft:the_nether",stem("minecraft:the_nether","minecraft:nether"),
                    "minecraft:the_end",stem("minecraft:the_end","minecraft:overworld")))));
    }
    static StockWorldGeneration source(Path assets)throws Exception{
        var bundle=VerifiedVanillaBundle.open(assets.resolve("server-26.4.1.jar"));
        var structures=new StockWorldGeneration.Structures(StructureAssets.open(assets.resolve("structures.gz"),bundle),
                JigsawPools.openStock(bundle),StockStructureTemplates.open(bundle));
        return StockWorldGeneration.open(settings(),DIM,SurfaceAssets.open(assets.resolve("surface.json.gz")),
                CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),structures);
    }
    static void setup(Path root,byte[] original)throws Exception{
        SavedWorldStartTest.setUp(root);
        try(var out=new GZIPOutputStream(Files.newOutputStream(root.resolve("data/minecraft/world_gen_settings.dat")))){
            out.write(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of("DataVersion",new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1),"data",settings())))));
        }
        try(var reg=AnvilRegionFile.open(region(root),0,0,true)){reg.write(OLD,original,AnvilCompression.DEFLATE,42);}
    }
    static Path region(Path root){return root.resolve("dimensions/minecraft/overworld/region");}
    static byte[] disk(Path root)throws IOException{
        try(var reg=AnvilRegionFile.openReadOnly(region(root),0,0)){return reg.read(OLD).orElseThrow();}
    }
    static void load(TicketedStockChunks chunks,ChunkDistanceManager g)throws Exception{
        g.addTicket(OLD.pack(),new ChunkTickets.Ticket(ChunkTickets.Type.FAR_VIEW,33));while(g.update()){}
        chunks.advance(OLD,true);chunks.advance(OLD,false);
        need(chunks.ready(OLD).isPresent(),"loaded real stock FULL");
    }
    static StockWorldGeneration.DetachedRetained work(StockWorldGeneration source,byte[] original)throws Exception{
        var worker=source.beginDetachedRetained(CENTER,ChunkNbtDocument.read(original));while(worker.advance()){}
        var cut=worker.take().orElseThrow();
        need(cut.edits().size()==6&&cut.edits().stream().mapToInt(t->t.sets().size()).sum()==900,"six actual decorations");
        return cut;
    }
    static void owner(Path root,StockWorldGeneration source,StockWorldGeneration.DetachedRetained cut,
                      byte[] original,boolean pending,boolean persist)throws Exception{
        setup(root,original);var graph=new ChunkDistanceManager();var notices=new ArrayList<LiveChunkEditor.Edit>();
        Path path=region(root).resolve("r.0.0.mca");
        var beforeStamp=Files.getLastModifiedTime(path);
        try(var world=SavedWorldStart.open(root);
            var chunks=new TicketedStockChunks(graph,world.openStockChunkStorage(DIM,settings(),TICKS,FreshStockLighting::project),
                    source,new Immediate(),true,TICKS,()->42L,BOUNDS,p->{},notices::add)){
            if(!pending)load(chunks,graph);
            var before=notices.size();
            need(chunks.acceptRetainedSectionSets(cut),"actual receiver refused "+pending);
            need(!chunks.acceptRetainedSectionSets(cut),"duplicated worker authority");
            if(pending){
                need(chunks.buffered()==0&&chunks.ready(OLD).isEmpty(),"pending receipt fabricated a demand");
                load(chunks,graph);
            }
            need(notices.size()==before,"section write told existing viewer");
            need(Arrays.equals(disk(root),original)&&Files.getLastModifiedTime(path).equals(beforeStamp),"eager physical neighbor write");
            var full=chunks.full(OLD).orElseThrow();
            need(sectionPacket(full.packet()).equals("41cd614c43d6ff8590161c7b0179668a90c729f2453366ef6adb64b75c0b9946"),"native live section/light packet differs");
            need(sha(full.packet().encode()).equals("491dbf5616785e3693d600f2ffa62d589a6ad749838316a23093d179f5f49a6e"),"native complete live FULL packet differs");
            var originalPacket=SavedChunkFeed.decodeStock(ChunkNbtDocument.read(original),BOUNDS).packet();
            need(full.packet().blockEntities().equals(originalPacket.blockEntities()),"section-only receiver changed pre-existing BE projection");
            var worldChunk=chunks.editable(OLD).orElseThrow().world();
            var expected=new LinkedHashMap<calcite.world.BlockPos,Integer>();
            for(var t:cut.edits())for(var row:t.sets())expected.put(new calcite.world.BlockPos(row.x(),row.y(),row.z()),row.state());
            for(var e:expected.entrySet())need(worldChunk.block(e.getKey().x()&15,e.getKey().y(),e.getKey().z()&15)==e.getValue(),"lost repeated change");
            need(worldChunk.blockVersion()==32&&expected.size()==881,"actual shared mutable body version="+worldChunk.blockVersion()+" positions="+expected.size());
            var old=ChunkNbtDocument.read(original);
            for(String name: List.of("Heightmaps","block_entities","block_ticks","fluid_ticks","structures","InhabitedTime","LastUpdate")){
                need(Objects.equals(old.tag().children().get(name),full.document().tag().children().get(name)),"section-only changed "+name);
            }
            for(var sec:old.sections()){
                var updated=full.document().section(sec.y()).orElseThrow();
                for(String name:List.of("SkyLight","BlockLight","biomes"))
                    need(Objects.equals(sec.tag().children().get(name),updated.tag().children().get(name)),"section-only changed "+name);
            }
            if(persist){
                // An unrelated, already normal inhabited mutation now makes
                // this body saveable. Its CAS must still compare the original disk.
                chunks.inhabit(OLD);chunks.checkpointInhabited(42);
                need(!Arrays.equals(disk(root),original),"ordinary save lost live section changes");
                need(sha(disk(root)).equals("bb4ec6fa71e269b7660cc5011fc057dcc31c8d27c51b76034cd2357fc9789d54"),"native later FULL byte shape differs: "+disk(root).length);
                var cold=SavedChunkFeed.decodeStock(ChunkNbtDocument.read(disk(root)),BOUNDS);
                for(var e:expected.entrySet())need(cold.world().block(e.getKey().x()&15,e.getKey().y(),e.getKey().z()&15)==e.getValue(),"cold section changed");
                need(sectionPacket(cold.packet()).equals("0cd54b7830551c7cba7f780fbf8f0974056cb6cabab464af6e26fa0182daf282"),"native cold section/light packet differs");
                need(sha(cold.packet().encode()).equals("502faeae3d76b01bc48e22013b8ea16b8af30859d239257cc21414191792a2bc"),"native complete cold FULL packet differs");
                need(cold.packet().blockEntities().equals(originalPacket.blockEntities()),"cold BE projection changed");
                need(new LongTag(42).equals(cold.originalDocument().tag().children().get("LastUpdate")),"ordinary save time");
                long prior=((LongTag)old.tag().children().get("InhabitedTime")).value();
                need(new LongTag(prior+1).equals(cold.originalDocument().tag().children().get("InhabitedTime")),"ordinary inhabited delta");
            }
        }
        if(!persist)need(Arrays.equals(disk(root),original),"clean close persisted otherwise unsaved section write");
    }
    public static void main(String[] args)throws Exception{
        String asset=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(asset==null){StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        byte[] original=positiveInput();
        var src=source(Path.of(asset));var dir=Files.createTempDirectory("retained-generated-section-owner");
        try{
            System.out.println("source ready");
            var first=work(src,original);System.out.println("first worker ready");
            owner(Files.createDirectory(dir.resolve("held")),src,first,original,false,false);
            var second=work(src,original);System.out.println("second worker ready");
            owner(Files.createDirectory(dir.resolve("pending")),src,second,original,true,true);
            System.out.println("900 actual ordered cuts in both held and pending ticket owners, 881 positions, no eager write or client notice; ordinary later CAS, native exact 62144-byte cold Anvil; both live and cold native 52767-byte complete packets");
        }finally{try(var files=Files.walk(dir)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable r){r.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long n,TimeUnit unit){return false;}
    }
}
