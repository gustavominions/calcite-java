package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;

/** Native may-have-POI global empty sections and malformed known row omission on real dirty saves. */
public final class StockPoiSectionPresenceTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos A=new ChunkPos(128,128),B=new ChunkPos(129,128);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    // java/tools/reference/poi_presence_witness.calx, direct current native
    // PoiChunk.read, Pois.load/check/add and PoiChunk.write.
    private static final String BEFORE="70194228e07e820d6b289570c52c35353de4e1f71953c4bc60d312aa50a1d469";
    private static final String AFTER="cfa12dbb905ad5b833fba3a1286b4c4c45ab904f27511a0e0c0578e0fbe034cc";
    private static final String EDITED="027bd0fa06de766f859a82517e12544e19b406b651e49a31a7de97a5e3310ddd";
    private static final String CLEAN="22cdeaeb8446864a437867c4f0568a2f7b2d36575fc08b1618ab89f9560a56e4";
    private static int state(int type){
        for(int i=0;i<REG.blockStates().size();i++)if(StockPoiStates.type(i)==type)return i;
        throw new AssertionError("missing stock POI type "+type);
    }
    private static CompoundTag authored(boolean dirty){
        var known=new HashMap<Integer,PoiChunkData.Section>();
        if(dirty){
            known.put(4,new PoiChunkData.Section(false,List.of(new PoiChunkData.Record(2048,64,2048,"minecraft:home",1))));
            known.put(9,new PoiChunkData.Section(true,List.of(new PoiChunkData.Record(2049,145,2049,"minecraft:home",0))));
        }
        var fields=new HashMap<>(PoiChunkData.writeCurrent(new PoiChunkData.Chunk(-4,24,known)).children());
        var sections=new HashMap<String,Tag>(16);sections.putAll(((CompoundTag)fields.get("Sections")).children());
        sections.put("6",new StringTag("bad"));
        fields.put("Sections",new CompoundTag(sections));
        return new CompoundTag(fields);
    }
    private static RuntimePalette wide(boolean edit){
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        for(int i=0,state=1;i<257;state++)if(StockPoiStates.type(state)<0)palette.set(i++,state);
        if(edit)palette.set(8,8,8,state(18));
        assert palette.bits()>8;
        if(!edit)assert palette.counts().stream().noneMatch(c->StockPoiStates.type(c.value())>=0);
        return palette;
    }
    private static ChunkNbtDocument terrain(ChunkPos at,boolean dirty){
        var body=ChunkNbtDocument.createFull(at,-4).withSection(ChunkSectionNbt.create(7)
                .withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),wide(false)));
        if(dirty){
            var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
            palette.set(3,3,4,state(18));
            body=body.withSection(ChunkSectionNbt.create(8).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette));
        }
        var fields=new LinkedHashMap<>(body.tag().children());
        fields.put("isLightOn",new ByteTag((byte)1));
        return body.withTag(new CompoundTag(fields));
    }
    private static ChunkNbtDocument edit(ChunkNbtDocument body){
        return body.withSection(body.section(7).orElseThrow().withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),wide(true)));
    }
    private static CompoundTag settings(Path root)throws IOException{
        try(var in=new GZIPInputStream(Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat")))){
            var named=calcite.wire.NbtCodec.readNamed(in.readAllBytes(),calcite.wire.NbtCodec.DEFAULT_LIMITS);
            return (CompoundTag)((CompoundTag)named.tag()).children().get("data");
        }
    }
    private static byte[] read(Path folder,ChunkPos at)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){return file.read(at).orElseThrow();}
    }
    private static void put(Path folder,ChunkPos at,byte[] bytes,int timestamp)throws IOException{
        try(var file=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){
            file.write(at,bytes,AnvilCompression.DEFLATE,timestamp);
        }
    }
    private static void exact(byte[] bytes,String expected)throws Exception{
        var hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        if(!expected.equals(hash))throw new AssertionError(hash+" != "+expected);
    }
    private static void check(CompoundTag body,boolean edited){
        var raw=(CompoundTag)body.children().get("Sections");
        assert raw.children().keySet().equals(Set.of("4","7","8","9")):raw.children().keySet();
        var decoded=PoiChunkData.readCurrent(-4,24,body);
        assert decoded.diagnostics().isEmpty();
        var sections=decoded.chunk().sections();
        assert sections.values().stream().allMatch(PoiChunkData.Section::valid);
        assert sections.get(4).records().isEmpty():"native empty refreshed section lost";
        assert sections.get(7).records().equals(edited?List.of(new PoiChunkData.Record(2056,120,2056,"minecraft:lodestone",0)):List.of()):
                "native empty global registry-palette section lost";
        assert sections.get(8).records().equals(List.of(new PoiChunkData.Record(2051,131,2052,"minecraft:lodestone",0)));
        assert sections.get(9).records().equals(List.of(new PoiChunkData.Record(2049,145,2049,"minecraft:home",0)));
    }
    private static void extensionWitness(Path root,Path pois,Path terrain,byte[] before)throws Exception{
        var ext=new IntTag(392);
        var fields=new LinkedHashMap<>(authored(true).children());fields.put("fixture:root",ext);
        var sections=new LinkedHashMap<>(((CompoundTag)fields.get("Sections")).children());
        sections.put("99",ext);sections.put("fixture:height",ext);
        fields.put("Sections",new CompoundTag(sections));byte[] extra=ChunkSidecarNbt.write(new CompoundTag(fields));
        put(pois,A,extra,4);put(terrain,A,before,4);
        try(var owner=SavedWorldStart.open(root)){
            var storage=owner.openStockChunkStorage(DIM,settings(root),TICKS,FreshStockLighting::project);
            assert storage.load(A).isPresent();
            var pending=owner.pendingStockPoi(DIM,A).orElseThrow();
            assert ext.equals(pending.children().get("fixture:root"));
            var present=((CompoundTag)pending.children().get("Sections")).children();
            assert ext.equals(present.get("99"))&&ext.equals(present.get("fixture:height"));
            assert !present.containsKey("6")&&present.containsKey("7");
            assert Arrays.equals(extra,read(pois,A));owner.checkpointStockPois();
            assert Arrays.equals(ChunkSidecarNbt.write(pending),read(pois,A));
        }
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-poi-section-presence");
        try{
            SavedWorldStartTest.setUp(root);
            var dimension=root.resolve("dimensions/minecraft/overworld");
            var pois=dimension.resolve("poi");var terrain=dimension.resolve("region");
            byte[] initial=ChunkSidecarNbt.write(authored(true)),clean=ChunkSidecarNbt.write(authored(false));
            exact(initial,BEFORE);exact(clean,CLEAN);
            byte[] a=terrain(A,true).bytes(),b=terrain(B,false).bytes();
            put(pois,A,initial,1);put(pois,B,clean,1);put(terrain,A,a,1);put(terrain,B,b,1);
            var region=pois.resolve(A.regionFilename());byte[] oldRegion=Files.readAllBytes(region),after,edited;
            try(var owner=SavedWorldStart.open(root)){
                var storage=owner.openStockChunkStorage(DIM,settings(root),TICKS,FreshStockLighting::project);
                var detachedA=storage.load(A).orElseThrow().document();
                var detachedB=storage.load(B).orElseThrow().document();
                var pending=owner.pendingStockPoi(DIM,A).orElseThrow();
                check(pending,false);after=ChunkSidecarNbt.write(pending);exact(after,AFTER);
                assert owner.pendingStockPoi(DIM,B).isEmpty():"all malformed/no actual point must not dirty";
                assert Arrays.equals(oldRegion,Files.readAllBytes(region))&&Arrays.equals(a,read(terrain,A))&&Arrays.equals(b,read(terrain,B));
                // The no-dirty malformed sidecar does not authorize a new edit:
                // stock direct edit preflight must still refuse its bad source.
                try{storage.save(B,detachedB,edit(detachedB),new AtomicBoolean(true));throw new AssertionError("malformed unstaged edit accepted");}
                catch(IOException expected){assert expected.getMessage().contains("invalid saved POI records"):expected;}
                assert Arrays.equals(oldRegion,Files.readAllBytes(region))&&Arrays.equals(b,read(terrain,B));
                owner.checkpointStockPois();
                assert owner.pendingStockPoi(DIM,A).isEmpty()&&owner.pendingStockPoi(DIM,B).isEmpty();
                assert Arrays.equals(after,read(pois,A))&&Arrays.equals(clean,read(pois,B));
                assert Arrays.equals(a,read(terrain,A))&&Arrays.equals(b,read(terrain,B));
                // Physical ordinary edit consumes the new valid-empty section.
                var patched=edit(detachedA);storage.save(A,detachedA,patched,new AtomicBoolean(true));
                edited=read(pois,A);exact(edited,EDITED);check(ChunkSidecarNbt.read(edited),true);
                assert Arrays.equals(patched.bytes(),read(terrain,A));
                assert Arrays.equals(clean,read(pois,B))&&Arrays.equals(b,read(terrain,B));
            }
            try(var owner=SavedWorldStart.open(root)){
                var storage=owner.openStockChunkStorage(DIM,settings(root),TICKS,FreshStockLighting::project);
                assert storage.load(A).isPresent()&&storage.load(B).isPresent();
                assert owner.pendingStockPoi(DIM,A).isEmpty()&&owner.pendingStockPoi(DIM,B).isEmpty();
                assert Arrays.equals(edited,read(pois,A))&&Arrays.equals(clean,read(pois,B));
                check(ChunkSidecarNbt.read(read(pois,A)),true);
            }
            extensionWitness(root,pois,terrain,a);
            System.out.println("stock POI section presence: native dirty omission, global empty section, no-dirty malformed control, strict edit refusal, exact physical checkpoint + ordinary edit + cold reopen, unknown fields retained");
        }finally{
            try(var walk=Files.walk(root)){for(var path:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}
        }
    }
}
