package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public final class DurableExternalReplacementTest {
    private static final ChunkPos A=new ChunkPos(0,0),B=new ChunkPos(1,0),NEIGHBOR=new ChunkPos(2,0);
    private static final byte[] LARGE_A=new byte[650_000],LARGE_B=new byte[650_000];
    static {
        var rng=new Random(2940);rng.nextBytes(LARGE_A);rng.nextBytes(LARGE_B);
    }
    private static CompoundTag large(){return new CompoundTag(Map.of("id",new StringTag("minecraft:pig"),
            "a",new ByteArrayTag(LARGE_A),"b",new ByteArrayTag(LARGE_B)));}
    private static CompoundTag small(String name){return new CompoundTag(Map.of("id",new StringTag("minecraft:pig"),"fixture",new StringTag(name)));}

    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("calcite-external-name-fence");
        try{
            single(root.resolve("single"));
            batch(root.resolve("batch"));
            inline(root.resolve("inline"));
            System.out.println("DurableExternalReplacementTest: actual single and batched external→inline, exact records and untouched neighbor; inline-only control");
        }finally{try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }

    private static byte[] bytes(ChunkPos at,CompoundTag row)throws IOException{
        return NbtCodec.writeNamed(new Named("",EntityChunkData.writeCurrent(at,List.of(row))));
    }

    private static void single(Path folder)throws Exception{
        byte[] old=bytes(A,large()),expected=bytes(A,small("replacement"));
        try(var region=AnvilRegionFile.open(folder,0,0,true)){region.write(A,old,AnvilCompression.DEFLATE,1);}
        assert Files.size(folder.resolve(A.externalFilename()))>255*4096;
        try(var region=AnvilRegionFile.open(folder,0,0,true)){
            assert region.isExternal(A);
            region.write(A,expected,AnvilCompression.DEFLATE,2);
        }
        assert Files.notExists(folder.resolve(A.externalFilename()));
        try(var region=AnvilRegionFile.openReadOnly(folder,0,0)){
            assert !region.isExternal(A)&&region.timestamp(A)==2&&Arrays.equals(expected,region.read(A).orElseThrow());
        }
    }

    private static void batch(Path folder)throws Exception{
        var store=new ItemEntityAnvil(folder);
        var big=large();
        var original=new LinkedHashMap<ChunkPos,ItemEntityAnvil.Snapshot>();
        for(var at:List.of(A,B,NEIGHBOR))original.put(at,store.read(at));
        var rows=new LinkedHashMap<ChunkPos,List<CompoundTag>>();
        rows.put(A,List.of(big));rows.put(B,List.of(big));rows.put(NEIGHBOR,List.of(small("neighbor")));
        var old=store.write(original,rows,3,()->{});
        assert Files.size(folder.resolve(A.externalFilename()))>255*4096;
        assert Files.size(folder.resolve(B.externalFilename()))>255*4096;
        byte[] neighbor;
        try(var region=AnvilRegionFile.openReadOnly(folder,0,0)){neighbor=region.readJournalRecord(NEIGHBOR).orElseThrow();}
        var changed=new LinkedHashMap<ChunkPos,ItemEntityAnvil.Snapshot>();
        changed.put(A,old.get(A));changed.put(B,old.get(B));
        var next=new LinkedHashMap<ChunkPos,List<CompoundTag>>();
        next.put(A,List.of(small("alpha")));next.put(B,List.of(small("beta")));
        store.write(changed,next,4,()->{});
        assert Files.notExists(folder.resolve(A.externalFilename()))&&Files.notExists(folder.resolve(B.externalFilename()));
        try(var region=AnvilRegionFile.openReadOnly(folder,0,0)){
            for(var at:List.of(A,B)){
                assert !region.isExternal(at)&&region.timestamp(at)==4;
                assert EntityChunkData.readCurrent(at,NbtCodec.readNamed(region.read(at).orElseThrow(),NbtCodec.DEFAULT_LIMITS).tag() instanceof CompoundTag c?c:null)
                        .entities().equals(next.get(at));
            }
            assert region.timestamp(NEIGHBOR)==3&&Arrays.equals(neighbor,region.readJournalRecord(NEIGHBOR).orElseThrow());
        }
    }

    private static void inline(Path folder)throws Exception{
        try(var region=AnvilRegionFile.open(folder,0,0,true)){region.write(A,bytes(A,small("before")),AnvilCompression.DEFLATE,5);}
        try(var region=AnvilRegionFile.open(folder,0,0,true)){region.write(A,bytes(A,small("after")),AnvilCompression.DEFLATE,6);}
        try(var region=AnvilRegionFile.openReadOnly(folder,0,0)){
            assert region.timestamp(A)==6&&!region.isExternal(A)&&Arrays.equals(bytes(A,small("after")),region.read(A).orElseThrow());
        }
    }
}
