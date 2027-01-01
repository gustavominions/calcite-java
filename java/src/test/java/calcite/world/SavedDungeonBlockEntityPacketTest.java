package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PacketWriter;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Native block_entity_map and own_of at a physical saved-current cold cut,
 * including colliding positions and table growth, not a two-row reversal. */
public final class SavedDungeonBlockEntityPacketTest {
    private static final SavedChunkFeed.Dimension DIM=new SavedChunkFeed.Dimension(-64,24,true);
    private static final ChunkPos AT=new ChunkPos(3,1);
    private static final List<String> SHA=List.of("f3cbdc3f9c8509d518487b635315197203aae27c6e5422eb7a0fa4e4b222a0dd","f891a372dbfbd1510e2ab0a1c656bef651a3f6024f824290639a6ad80099807f");
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static String sha(byte[] b)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));}
    private static byte[] receipt()throws Exception{
        try(var in=new GZIPInputStream(Objects.requireNonNull(SavedDungeonBlockEntityPacketTest.class.getResourceAsStream("native-unstructured-lit.nbt.gz")))){return in.readAllBytes();}
    }
    private static ChunkNbtDocument withRows(ChunkNbtDocument d,List<Tag> rows){
        var f=new LinkedHashMap<>(d.tag().children());f.put("block_entities",new ListTag(10,rows));return d.withTag(new CompoundTag(f));
    }
    private static List<Tag> rows(ChunkNbtDocument d){return ((ListTag)d.tag().children().get("block_entities")).elements();}
    private static byte[] project(List<ChunkPacket.BlockEntity> rows)throws IOException{
        var w=new PacketWriter().varInt(rows.size());
        for(var e:rows){w.u8(e.packedXz()).i16(e.y()).varInt(e.kind());if(e.data()==null)w.u8(0);else w.raw(NbtCodec.writeNetwork(e.data()));}
        return w.toByteArray();
    }
    private static ChunkNbtDocument many(ChunkNbtDocument d){
        var reg=VanillaWorldRegistries.v26_4_1();var paletteReg=reg.blockStates();
        var chest=((CompoundTag)rows(d).getFirst()).children();var spawner=((CompoundTag)rows(d).getLast()).children();
        int chestState=paletteReg.decode(new StringTag("minecraft:chest")),spawnerState=paletteReg.decode(new StringTag("minecraft:spawner"));
        var rows=new ArrayList<Tag>();var sections=new TreeMap<Integer,RuntimePalette>();
        for(int x=0;x<5;x++)for(int z=0;z<12;z++){
            // All twelve y/z pairs in a fixed x column have the same
            // native Vec3i hash. This drives the pending Java map bins,
            // its resize, and the complete open map's growth/probe order.
            int y=300-31*z;boolean mob=(x+z)%2==0;
            var f=new LinkedHashMap<>(mob?spawner:chest);
            f.put("x",new IntTag(AT.x()*16+x));f.put("y",new IntTag(y));f.put("z",new IntTag(AT.z()*16+z));
            if(mob)f.put("Delay",new ShortTag((short)(20+x*12+z)));else f.put("LootTableSeed",new LongTag(x*12L+z));
            rows.add(new CompoundTag(f));
            var p=sections.get(y>>4);
            if(p==null){p=d.section(y>>4).flatMap(sec->sec.palette(RuntimePalette.Kind.BLOCK_STATES,paletteReg))
                        .orElseGet(()->new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,paletteReg.size(),0));sections.put(y>>4,p);}
            p.set(x,y&15,z,mob?spawnerState:chestState);
        }
        for(var e:sections.entrySet()){
            var sec=d.section(e.getKey()).orElse(ChunkSectionNbt.create(e.getKey()));
            d=d.withSection(sec.withPalette(RuntimePalette.Kind.BLOCK_STATES,paletteReg,e.getValue()));
        }
        return withRows(d,rows);
    }
    private static ChunkPacket cold(Path folder,ChunkNbtDocument d,SavedChunkFeed.BlockEntityProjection projection)throws Exception{
        byte[] raw=d.bytes();
        try(var file=AnvilRegionFile.open(folder,AT.regionX(),AT.regionZ(),true)){file.write(AT,raw,AnvilCompression.DEFLATE,42);}
        var packet=SavedChunkFeed.vanilla(folder,DIM,projection).read(AT).orElseThrow();
        try(var file=AnvilRegionFile.openReadOnly(folder,AT.regionX(),AT.regionZ())){check(Arrays.equals(file.read(AT).orElseThrow(),raw),"read changed physical source");}
        return packet;
    }
    private static byte[] legacy(ChunkNbtDocument d,SavedChunkFeed.BlockEntityProjection p)throws IOException{
        var out=new ArrayList<ChunkPacket.BlockEntity>();for(var row:rows(d))p.forClient(AT,(CompoundTag)row).ifPresent(out::add);return project(out);
    }
    public static void main(String[] args)throws Exception{
        Path witness=args.length==1?Files.createDirectories(Path.of(args[0])):null;
        Path scratch=Files.createTempDirectory("retained-dungeon-be-packet");
        var plain=ChunkNbtDocument.read(receipt());var d=many(plain);
        try{
            var prior=cold(scratch,plain,FreshStockLighting::project);
            check(sha(prior.encode()).equals("502faeae3d76b01bc48e22013b8ea16b8af30859d239257cc21414191792a2bc"),"native original cold FULL packet differs");
            for(int i=0;i<2;i++){
                var source=new ArrayList<Tag>(rows(d));if(i==1)Collections.shuffle(source,new Random(4267));
                var current=withRows(d,source);var packet=cold(scratch,current,FreshStockLighting::project);
                var wire=project(packet.blockEntities());check(packet.blockEntities().size()==60,"rows lost");
                check(!Arrays.equals(wire,legacy(current,FreshStockLighting::project)),"native order accidentally legacy fixture");
                if(witness!=null){Files.write(witness.resolve(i+".nbt.gz"),AnvilCompression.GZIP.compress(current.bytes()));Files.write(witness.resolve(i+".be"),wire);}
                check(sha(wire).equals(SHA.get(i)),"native complete block entity projection differs "+sha(wire));
                System.out.println(i+": 60 actual physical rows, "+wire.length+" exact native projected bytes, "+sha(wire));
            }
            var foreign=new ArrayList<Tag>(rows(d));var unknown=new LinkedHashMap<>(((CompoundTag)foreign.getFirst()).children());unknown.put("fixture:other",new IntTag(5));foreign.set(0,new CompoundTag(unknown));
            var untouched=withRows(d,foreign);
            check(Arrays.equals(project(cold(scratch,untouched,FreshStockLighting::project).blockEntities()),legacy(untouched,FreshStockLighting::project)),"foreign row acquired native projection");
            var duplicates=new ArrayList<Tag>(rows(d));duplicates.add(duplicates.getFirst());var duplicate=withRows(d,duplicates);
            check(Arrays.equals(project(cold(scratch,duplicate,FreshStockLighting::project).blockEntities()),legacy(duplicate,FreshStockLighting::project)),"duplicate row silently replaced");
            SavedChunkFeed.BlockEntityProjection subset=(chunk,row)->new StringTag("minecraft:chest").equals(row.children().get("id"))?Optional.empty():FreshStockLighting.project(chunk,row);
            check(Arrays.equals(project(cold(scratch,d,subset).blockEntities()),legacy(d,subset)),"omitted row acquired projection");
            SavedChunkFeed.BlockEntityProjection filtered=(chunk,row)->FreshStockLighting.project(chunk,row).map(e->
                    e.data()==null?e:new ChunkPacket.BlockEntity(e.packedXz(),e.y(),e.kind(),new CompoundTag(Map.of("fixture:filtered",new IntTag(1)))));
            check(Arrays.equals(project(cold(scratch,d,filtered).blockEntities()),legacy(d,filtered)),"caller update filter overwritten");
            System.out.println("original cold complete FULL and 4 unchanged projection controls");
        }finally{try(var f=Files.walk(scratch)){for(var n:f.sorted(Comparator.reverseOrder()).toList())Files.delete(n);}}
    }
}
