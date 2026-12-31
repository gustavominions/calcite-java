package calcite.world;

import java.nio.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.GZIPInputStream;
import static calcite.world.RuntimePalette.Kind.BLOCK_STATES;

/** Isolate the stock packer from terrain computation: feed it the exact cells
 * decoded from the committed Calx oracle, not an approximation of its inputs. */
public final class GeneratedCompactDiskTest {
    private static final ChunkSectionNbt.Registry BLOCKS = GeneratedBlockRegistry.stock().names();
    record Column(ChunkPos pos,List<RuntimePalette> sections) {
        ChunkNbtDocument document() {
            var doc=ChunkNbtDocument.createFull(pos,0);
            for(int i=0;i<sections.size();i++)
                doc=doc.withSection(ChunkSectionNbt.create(i).withPalette(BLOCK_STATES,BLOCKS,sections.get(i)));
            return doc;
        }
    }
    static void check(boolean ok,String message) { if(!ok)throw new AssertionError(message); }
    static void same(RuntimePalette.DiskData actual,RuntimePalette.DiskData expected,String label) {
        check(Arrays.equals(actual.palette(),expected.palette()) && Arrays.equals(actual.data(),expected.data()),label);
    }
    private static void skip(ByteBuffer in,int unit) { int n=in.getInt(); in.position(in.position()+n*unit); }
    static List<Column> nativeColumns() throws Exception {
        byte[] raw;
        try(var file=Objects.requireNonNull(GeneratedCompactDiskTest.class.getResourceAsStream("stock-generated-sections-native.bin.gz"));
            var input=new GZIPInputStream(file)) { raw=input.readAllBytes(); }
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
        check(hash.equals("7ead73bff1ee21acc3b38dda413defc3802e9c37f7dcbeadb6a0ea352c909b5a"),"unexpected Calx fixture");
        var in=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        var packer=new StockGeneratedSections(); var columns=new ArrayList<Column>();
        int total=0; final int n=in.getInt();
        for(int c=0;c<n;c++) {
            int id=in.getInt(), count=in.getInt(); skip(in,1); skip(in,1);
            var states=new ArrayList<RuntimePalette>();
            for(int y=0;y<count;y++) {
                int[] keys=new int[in.getInt()]; for(int i=0;i<keys.length;i++)keys[i]=in.getInt();
                int words=in.getInt(); long[] data=words==0?null:new long[words];
                for(int i=0;i<words;i++)data[i]=in.getLong();
                int bits=Math.max(4,Integer.SIZE-Integer.numberOfLeadingZeros(keys.length-1)), per=64/bits;
                int[] cells=new int[4096];
                for(int i=0;i<cells.length;i++) cells[i]=keys[data==null?0:(int)(data[i/per]>>>((i%per)*bits))&((1<<bits)-1)];
                var packed=packer.pack(cells,0); var counts=packed.counts();
                check(counts.equals(new WorldChunk.Counts(in.getInt(),in.getInt(),in.getInt(),in.getInt())),"native block counts "+id+"/"+y);
                same(packed.palette().pack(),new RuntimePalette.DiskData(keys,data),"native disk section "+id+"/"+y);
                states.add(packed.palette()); total++;
            }
            for(int i=0;i<4;i++)skip(in,8);
            columns.add(new Column(new ChunkPos(id,0),List.copyOf(states)));
        }
        check(columns.size()==9 && total==98 && !in.hasRemaining(),"truncated fixture");
        return List.copyOf(columns);
    }
    static void crossMutations(RuntimePalette original) {
        var expected=PalettePackLocalTest.scalar(original);
        var copy=original.copyExact();
        same(copy.pack(),expected,"independent compact copy");
        int first=copy.get(0);
        copy.set(0,first);
        same(copy.pack(),expected,"no-op");
        for(int i=1;i<copy.entries();i++)if(first!=copy.get(i)){
            copy.set(0,copy.get(i)); break;
        }
        same(copy.pack(),PalettePackLocalTest.scalar(copy),"first cell changed");
        same(original.pack(),expected,"mutated copy did not change source");
        for(int i=0;i<copy.entries();i++)copy.set(i,first);
        same(copy.pack(),new RuntimePalette.DiskData(new int[]{first},null),"unused local slots dropped");
    }
    public static void main(String[] args)throws Exception {
        var columns=nativeColumns(); var dir=Files.createTempDirectory("compact-disk");
        var dig=MessageDigest.getInstance("SHA-256"); int bytes=0;
        try {
            for(var column:columns) {
                var doc=column.document(); byte[] encoded=doc.bytes();
                for(var section:column.sections)crossMutations(section);
                try(var file=AnvilRegionFile.open(dir,0,0,true)){ doc.writeTo(file,AnvilCompression.DEFLATE,17); }
                try(var file=AnvilRegionFile.open(dir,0,0,false)){
                    var reopened=ChunkNbtDocument.readFrom(file,column.pos).orElseThrow();
                    check(Arrays.equals(encoded,reopened.bytes()),"physical cold NBT");
                }
                bytes+=encoded.length; dig.update(encoded);
            }
            for(int k:new int[]{1,2,3,4,5,8,9,16,17,65}) {
                int[] cells=new int[4096];
                for(int i=0;i<cells.length;i++)cells[i]=1+((i>>1)%k);
                // Equal seed exercises the generated path; different seed and >16 use fallback.
                for(int seed:new int[]{0,1})
                    crossMutations(RuntimePalette.generatedBiomes(1024,seed,cells));
            }
            // Not every index width accepted by the package-private constructor is minimal.
            var oversized=new BitStorage(7,4096); oversized.set(3,1);
            crossMutations(RuntimePalette.generatedBlocks(128,new int[]{5,11},2,7,oversized.words()));
            String hash=HexFormat.of().formatHex(dig.digest());
            check(bytes==135940 && hash.equals("e9cb18b88e74241fadf62bda99fd7621f9200204b11e2fea1568441c20ac07b4"),
                    "raw baseline NBT identity");
            System.out.printf("98 native disk sections (401408 cells), 9 cold MCA slots, %d raw NBT bytes, sha256 %s; block and biome mutation/copy fallbacks exact%n",
                    bytes,hash);
        } finally {
            try(var paths=Files.walk(dir)) {
                for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
            }
        }
    }
}
