package calcite.world;

import calcite.runtime.StockSpawnSettings;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.nio.*;
import java.nio.file.*;
import java.io.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Actual stock normal-noise managed INIT_LIGHT, authentic dungeon BEs, queues and native cold journal serialization. */
public final class ManagedNormalPartialChunksTest {
    static final String NAME="local:normal_partial",HOME="minecraft:overworld";
    static final ChunkPos CENTER=new ChunkPos(3,1);
    static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    static void require(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    static CompoundTag descriptor(long seed){return new CompoundTag(Map.of("seed",new LongTag(seed),"dimension_type",new StringTag(HOME),"generator",new StringTag(HOME)));}
    static List<ChunkPos> positions(){var out=new ArrayList<ChunkPos>();for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++)out.add(new ChunkPos(CENTER.x()+dx,CENTER.z()+dz));return out;}
    static Map<ChunkPos,byte[]> read(Path region)throws IOException{
        var rows=new LinkedHashMap<ChunkPos,byte[]>();try(var file=AnvilRegionFile.openReadOnly(region,CENTER.regionX(),CENTER.regionZ())){
            for(var at:positions())rows.put(at,file.read(at).orElseThrow());}return rows;
    }
    static SavedWorldStart open(Path root,Path journal)throws IOException{
        return SavedWorldStart.openManagedJournal(root,journal,new ManagedRealmPartialChunks.JournalBinding(NAME,descriptor(0),CENTER,false));
    }
    static Map<ChunkPos,byte[]> cut(Path root,Path journal,Path assets,boolean full)throws Exception{
        try(var save=open(root,journal)){
            try{save.managedChunk("local",NAME,descriptor(0),CENTER,assets,full,actual->{require(actual==full,"durable actual phase");throw new IOException("controlled normal partial journal cut");});throw new AssertionError("journal cut not reached");}
            catch(IOException intended){require(intended.getMessage().contains("controlled normal partial"),intended.toString());}
        }
        var rows=new LinkedHashMap<ChunkPos,byte[]>();int batches=0;
        for(var image:OfflineWorldRecovery.journals(journal).values()){
            var frame=RescueJournalFrames.read(image);require(frame.problem()==null&&frame.torn()==0,"native journal checksum");
            for(var batch:frame.batches()){
                batches++;for(var r:batch.records()){
                    require(r.key().startsWith("dimensions/local/normal_partial/region/"),"only exact realm terrain records");
                    var payload=r.payload();require(payload[4]==AnvilCompression.DEFLATE.id(),"actual inline terrain compression");
                    byte[] body=AnvilCompression.DEFLATE.decompress(Arrays.copyOfRange(payload,5,payload.length));
                    require(rows.put(ChunkNbtDocument.read(body).position(),body)==null,"duplicate journal row");
                }
            }
        }
        require(batches==1&&rows.size()==(full?1:9),"native complete journal phase");return rows;
    }
    static void exact(Map<ChunkPos,byte[]> a,Map<ChunkPos,byte[]> b){require(a.keySet().equals(b.keySet()),"physical slots");for(var pos:a.keySet())require(Arrays.equals(a.get(pos),b.get(pos)),"exact physical journal row "+pos);}
    static byte[] bytes(ByteBuffer b){var v=new byte[b.getInt()];b.get(v);return v;}
    static ListTag rowTag(ChunkNbtDocument doc){return (ListTag)doc.tag().children().get("block_entities");}
    static void nativeRows(Map<ChunkPos,byte[]> partial,ChunkNbtDocument full,Path dump)throws Exception{
        if(dump!=null){Files.createDirectories(dump);int i=0;for(var pos:positions())Files.write(dump.resolve("physical-"+(i++)+".nbt"),partial.get(pos));Files.write(dump.resolve("physical-full.nbt"),full.bytes());return;}
        byte[] raw;try(var gz=new GZIPInputStream(Objects.requireNonNull(ManagedNormalPartialChunksTest.class.getResourceAsStream("/managed-normal-partial/native.bin.gz")))){raw=gz.readAllBytes();}
        var b=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);require(b.getInt()==9,"native nine physical cut");int total=0;
        for(var pos:positions()){
            byte[] journal=bytes(b),nativeRaw=bytes(b),nativeFull=bytes(b);var stage=ChunkNbtDocument.read(partial.get(pos));
            require(journal[4]==3,"native stored journal body");
            byte[] exact=Arrays.copyOfRange(journal,5,journal.length);
            require(Arrays.equals(exact,partial.get(pos)),"actual native decorated journal body "+pos+" bytes "+exact.length+"/"+partial.get(pos).length);
            require(rowTag(stage).equals(NbtCodec.readNetwork(nativeRaw)),"native pending proto row order "+pos);
            if(pos.equals(CENTER))require(Arrays.equals(NbtCodec.writeNetwork(rowTag(full)),nativeFull),"native cold pending FULL row bytes");
            total+=exact.length;
        }
        require(!b.hasRemaining(),"native trailing bytes");System.out.println("native physical decorated journal "+total+" exact bytes across nine actual records, native cold packed BE bytes exact");
    }
    public static void main(String[] args)throws Exception{
        String env=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(env==null)StandaloneSkip.missing("verified stock play assets");Path assets=Path.of(env);
        Path dump=args.length==2&&args[0].equals("--dump-native-input")?Path.of(args[1]):null;
        Path tmp=Files.createTempDirectory("managed-normal-partial"),root=tmp.resolve("world"),journal=tmp.resolve("journal");
        try{
            StockWorldInitializer.createFlat(root,assets,77);Path folder=root.resolve("dimensions/local/normal_partial"),region=folder.resolve("region");
            try(var save=SavedWorldStart.open(root)){
                save.createManagedRealm("local",NAME,descriptor(0),assets);save.createManagedRealm("local","local:positive_partial",descriptor(12),assets);
                try{save.managedChunk("local","local:positive_partial",descriptor(12),new ChunkPos(2,2),assets,false);throw new AssertionError("positive farm hidden in sidecar-free stage");}
                catch(IOException intended){require(intended.getMessage().contains("zero first farm roll"),intended.toString());}
            }
            var staged=cut(root,journal,assets,false);var oldJournal=OfflineWorldRecovery.journals(journal);
            require(!Files.exists(region.resolve("r.0.0.mca")),"partial bytes before durable cut");
            Map<ChunkPos,byte[]> partial;
            try(var save=open(root,journal)){
                partial=read(region);exact(staged,partial);
                require(!save.managedChunk("local",NAME,descriptor(0),CENTER,assets,false).finished(),"cold exact held partial recognized");
            }
            int be=0,blocks=0,fluids=0,marks=0;
            for(var pos:positions()){
                var doc=ChunkNbtDocument.read(partial.get(pos));require(doc.status().orElseThrow().equals("minecraft:initialize_light")&&!doc.tag().children().containsKey("isLightOn"),"native actual level34 status");
                require(doc.sections().stream().noneMatch(s->s.tag().children().containsKey("noise_biomes")),"native no transient quart palette");
                for(var row:rowTag(doc).elements())require(!((CompoundTag)row).children().containsKey("keepPacked"),"fresh raw proto rather than FULL tag");
                be+=rowTag(doc).elements().size();var ticks=SavedChunkTicks.WORLDGEN.read(pos,doc.tag());blocks+=ticks.blocks().size();fluids+=ticks.fluids().size();
                marks+=SavedPostProcessing.offsets(doc,BOUNDS.minY(),BOUNDS.sections()).stream().mapToInt(List::size).sum();
            }
            var source=ChunkNbtDocument.read(partial.get(CENTER));
            require(rowTag(source).elements().stream().map(t->((CompoundTag)t).children().get("id")).collect(java.util.stream.Collectors.toSet())
                    .containsAll(Set.of(new StringTag("minecraft:chest"),new StringTag("minecraft:mob_spawner"))),"actual authenticated normal-noise dungeon center");
            var expectedFull=cut(root,journal,assets,true);exact(partial,read(region));
            Map<ChunkPos,byte[]> after;
            try(var save=open(root,journal)){
                after=read(region);require(Arrays.equals(expectedFull.get(CENTER),after.get(CENTER)),"cold native center FULL bytes");
                for(var pos:positions())if(!pos.equals(CENTER))require(Arrays.equals(partial.get(pos),after.get(pos)),"eight retained neighbors unchanged");
                require(save.managedChunk("local",NAME,descriptor(0),CENTER,assets,true).finished(),"cold exact FULL recognized");
                require(save.commandSeed()==77&&save.metadata().time()==0,"root metadata not changed");
            }
            var full=ChunkNbtDocument.read(after.get(CENTER));require(full.status().orElseThrow().equals("minecraft:full")&&new ByteTag((byte)1).equals(full.tag().children().get("isLightOn")),"actual lit FULL");
            var old=TerrainHandoff.retainedManagedPartWayForLighting(source,BOUNDS).column();var current=SavedChunkFeed.decodeStock(full,BOUNDS).world();
            for(int y=-64;y<320;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)require(old.block(x,y,z)==current.block(x,y,z),"retained actual voxel");
            for(var kind:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES))
                require(Arrays.equals(old.heightWords(kind),current.heightWords(kind)),"retained actual final height "+kind);
            require(SavedChunkTicks.WORLDGEN.read(CENTER,source.tag()).equals(SavedChunkTicks.WORLDGEN.read(CENTER,full.tag())),"retained actual native queues");
            require(SavedPostProcessing.offsets(source,-64,24).equals(SavedPostProcessing.offsets(full,-64,24)),"retained actual marks");
            for(var row:rowTag(full).elements())require(new ByteTag((byte)1).equals(((CompoundTag)row).children().get("keepPacked")),"cold actual be is waiting packed");
            require(rowTag(full).elements().size()==rowTag(source).elements().size(),"cold no duplicated or missing BEs");
            nativeRows(partial,full,dump);
            exact(after,read(region));
            require(be>0&&blocks>0&&marks>0,"actual material/tick source profile");
            try(var e=Files.list(folder.resolve("entities"));var p=Files.list(folder.resolve("poi"))){require(e.findAny().isEmpty()&&p.findAny().isEmpty(),"no new entity/POI source owner");}
            var target=region.resolve("r.0.0.mca");byte[] physical=Files.readAllBytes(target);
            for(var file:OfflineWorldRecovery.journals(journal).keySet())Files.delete(journal.resolve(file));
            for(var pair:oldJournal.entrySet())Files.write(journal.resolve(pair.getKey()),pair.getValue());
            try(var ignored=open(root,journal)){throw new AssertionError("stale native partial regressed FULL");}
            catch(IOException intended){require(intended.getMessage().contains("regress FULL"),intended.toString());}
            require(Arrays.equals(physical,Files.readAllBytes(target)),"stale journal did not mutate physical world");
            System.out.printf("actual managed stock normal partial seed0 (3,1): 9 cold INIT_LIGHT + 1 cold FULL, %d raw BEs, %d/%d scheduled block/fluid ticks, %d marks, native packed center %d, 8 untouched neighbors, positive/stale refusal%n",be,blocks,fluids,marks,rowTag(full).elements().size());
        }finally{try(var files=Files.walk(tmp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
