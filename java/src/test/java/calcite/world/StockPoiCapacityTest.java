package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** CAL-1307: refresh an invalid stock section without losing its grown short-key table. */
public final class StockPoiCapacityTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos AT=new ChunkPos(128,128);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    // Native direct PoiChunk.read/PoiSection.refresh/PoiChunk.write fixture
    // java/tools/reference/poi_capacity_witness.calx at 0a957126.
    private static final String BEFORE="2ba47addc211dbbe1470606bf300dfc318b1d38cb035e45002bb8842560f88eb";
    private static final String AFTER="a2b998a90ec2e8539d90e794d0b49e8be0a41e33aae2b6648a4cc18853e6898c";
    private static int state(int type){
        for(int i=0;i<REG.blockStates().size();i++)if(StockPoiStates.type(i)==type)return i;
        throw new AssertionError("missing stock POI type "+type);
    }
    private static PoiChunkData.Record authored(int n,int base){
        return new PoiChunkData.Record(2048+n%16,base+(n*7)%16,2048+(n*5+n/16)%16,"minecraft:home",n%2);
    }
    private static CompoundTag authored(){
        var invalid=new ArrayList<PoiChunkData.Record>();
        var healthy=new ArrayList<PoiChunkData.Record>();
        for(int i=0;i<30;i++)invalid.add(authored(i,64));
        for(int i=0;i<24;i++)healthy.add(authored(i,80));
        return PoiChunkData.writeCurrent(new PoiChunkData.Chunk(-4,24,Map.of(
                4,new PoiChunkData.Section(false,invalid),5,new PoiChunkData.Section(true,healthy))));
    }
    private static ChunkNbtDocument terrain(){
        var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        int home=state(13),lodestone=state(18);
        for(int n=0;n<30;n++)if(n%3!=0){
            var point=authored(n,64);
            palette.set(point.x()&15,point.y()&15,point.z()&15,n==1?lodestone:home);
        }
        palette.set(13,13,13,lodestone); // new POI; existing conflicting type/tickets stay native prior
        var body=ChunkNbtDocument.createFull(AT,-4).withSection(ChunkSectionNbt.create(4)
                .withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette));
        var fields=new LinkedHashMap<>(body.tag().children());
        fields.put("isLightOn",new ByteTag((byte)1));
        return body.withTag(new CompoundTag(fields));
    }
    private static CompoundTag settings(Path root)throws IOException{
        try(var in=new GZIPInputStream(Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat")))){
            var named=calcite.wire.NbtCodec.readNamed(in.readAllBytes(),calcite.wire.NbtCodec.DEFAULT_LIMITS);
            return (CompoundTag)((CompoundTag)named.tag()).children().get("data");
        }
    }
    private static byte[] read(Path folder)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(folder,AT.regionX(),AT.regionZ())){return file.read(AT).orElseThrow();}
    }
    private static void put(Path folder,byte[] bytes,int timestamp)throws IOException{
        try(var file=AnvilRegionFile.open(folder,AT.regionX(),AT.regionZ(),true)){
            file.write(AT,bytes,AnvilCompression.DEFLATE,timestamp);
        }
    }
    private static void exact(byte[] bytes,String expected)throws Exception{
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        if(!expected.equals(hash))throw new AssertionError(hash+" != "+expected);
    }
    private static List<Tag> records(CompoundTag root,int y){
        var section=(CompoundTag)((CompoundTag)root.children().get("Sections")).children().get(Integer.toString(y));
        assert section.children().get("Valid").equals(new ByteTag((byte)1)):section;
        return ((ListTag)section.children().get("Records")).elements();
    }
    private static void semantic(CompoundTag body){
        var expected=new HashMap<String,PoiChunkData.Record>();
        for(int n=0;n<30;n++)if(n%3!=0){
            var point=authored(n,64);expected.put(point.location(),point);
        }
        var fresh=new PoiChunkData.Record(2061,77,2061,"minecraft:lodestone",0);
        expected.put(fresh.location(),fresh);
        var decoded=PoiChunkData.readCurrent(-4,24,body);
        assert decoded.diagnostics().isEmpty();
        var repaired=decoded.chunk().sections().get(4);
        assert repaired.valid()&&repaired.records().size()==21;
        for(var record:repaired.records())assert record.equals(expected.get(record.location())):record;
        assert records(body,4).size()==21&&records(body,5).size()==24;
        assert decoded.chunk().sections().get(5).valid()&&decoded.chunk().sections().get(5).records().size()==24;
    }
    private static void extensionWitness(Path root,Path pois,Path terrain,ChunkNbtDocument column)throws Exception{
        var ext=new IntTag(391);
        var fields=new LinkedHashMap<>(authored().children());fields.put("fixture:root",ext);
        var sections=new LinkedHashMap<>(((CompoundTag)fields.get("Sections")).children());
        var section=new LinkedHashMap<>(((CompoundTag)sections.get("4")).children());
        section.put("fixture:section",ext);
        var rows=new ArrayList<>(((ListTag)section.get("Records")).elements());
        var row=new LinkedHashMap<>(((CompoundTag)rows.get(1)).children()); // retained n=1
        row.put("fixture:record",ext);rows.set(1,new CompoundTag(row));
        section.put("Records",new ListTag(10,rows));sections.put("4",new CompoundTag(section));
        fields.put("Sections",new CompoundTag(sections));
        var extra=ChunkSidecarNbt.write(new CompoundTag(fields));put(pois,extra,4);
        try(var owner=SavedWorldStart.open(root)){
            var storage=owner.openStockChunkStorage(DIM,settings(root),SavedChunkTicks.stockOwner(),FreshStockLighting::project);
            assert storage.load(AT).isPresent();
            var pending=owner.pendingStockPoi(DIM,AT).orElseThrow();semantic(pending);
            assert pending.children().get("fixture:root").equals(ext);
            var present=(CompoundTag)((CompoundTag)pending.children().get("Sections")).children().get("4");
            assert present.children().get("fixture:section").equals(ext);
            int count=0;
            for(var saved:records(pending,4)){
                var value=((CompoundTag)saved).children();
                if(ext.equals(value.get("fixture:record"))){
                    count++;
                    assert Arrays.equals(((IntArrayTag)value.get("pos")).value(),new int[]{2049,71,2053});
                }
            }
            assert count==1;
            assert Arrays.equals(extra,read(pois));owner.checkpointStockPois();
            assert Arrays.equals(ChunkSidecarNbt.write(pending),read(pois))&&Arrays.equals(column.bytes(),read(terrain));
        }
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-poi-native-capacity");
        try{
            SavedWorldStartTest.setUp(root);
            var dimension=root.resolve("dimensions/minecraft/overworld");
            var pois=dimension.resolve("poi");var terrain=dimension.resolve("region");
            var original=ChunkSidecarNbt.write(authored());
            exact(original,BEFORE);
            var column=terrain();
            put(pois,original,1);put(terrain,column.bytes(),1);
            var region=pois.resolve(AT.regionFilename());
            byte[] oldRegion=Files.readAllBytes(region),after;
            try(var owner=SavedWorldStart.open(root)){
                var storage=owner.openStockChunkStorage(DIM,settings(root),SavedChunkTicks.stockOwner(),FreshStockLighting::project);
                assert storage.load(AT).isPresent();
                var pending=owner.pendingStockPoi(DIM,AT).orElseThrow();
                semantic(pending);after=ChunkSidecarNbt.write(pending);exact(after,AFTER);
                assert Arrays.equals(oldRegion,Files.readAllBytes(region)):"detached repair changed region";
                assert Arrays.equals(column.bytes(),read(terrain));
                // A physically changed source cannot be overwritten by the
                // staged repair. Restoring the exact before-image permits
                // the original unchanged plan, not a recomputed ordering.
                var foreignFields=new LinkedHashMap<>(authored().children());
                foreignFields.put("fixture:external",new IntTag(7));
                byte[] foreign=ChunkSidecarNbt.write(new CompoundTag(foreignFields));
                put(pois,foreign,2);
                try{owner.checkpointStockPois();throw new AssertionError("stale POI source was overwritten");}
                catch(IOException expected){assert expected.getMessage().contains("changed after preparation"):expected;}
                assert Arrays.equals(foreign,read(pois));
                assert owner.pendingStockPoi(DIM,AT).orElseThrow().equals(pending);
                put(pois,original,3);
                owner.checkpointStockPois();
                assert owner.pendingStockPoi(DIM,AT).isEmpty();
                assert Arrays.equals(after,read(pois))&&Arrays.equals(column.bytes(),read(terrain));
            }
            try(var owner=SavedWorldStart.open(root)){
                var storage=owner.openStockChunkStorage(DIM,settings(root),SavedChunkTicks.stockOwner(),FreshStockLighting::project);
                assert storage.load(AT).isPresent();
                assert owner.pendingStockPoi(DIM,AT).isEmpty():"valid physical repair incorrectly rescheduled";
                assert Arrays.equals(after,read(pois))&&Arrays.equals(column.bytes(),read(terrain));
                semantic(ChunkSidecarNbt.read(read(pois)));
                exact(read(pois),AFTER);
            }
            extensionWitness(root,pois,terrain,column);
            System.out.println("stock POI native capacity: 30->21 points retain 64-slot order, 24 valid sibling entries, native exact bytes, stale CAS refusal, physical cold checkpoint and extension retention");
        }finally{
            try(var walk=Files.walk(root)){for(var path:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}
        }
    }
}
