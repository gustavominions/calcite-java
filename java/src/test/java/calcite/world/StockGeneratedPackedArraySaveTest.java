package calcite.world;

import calcite.wire.NbtCodec;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Exact existing real native generated FULL, written through the cached
 * stock section writer, not a synthetic array-only benchmark. */
public final class StockGeneratedPackedArraySaveTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    public static void main(String[] args)throws Exception{
        byte[] raw;
        try(var in=Objects.requireNonNull(StockGeneratedPackedArraySaveTest.class.getResourceAsStream("native-managed-generated-full.nbt"))){raw=in.readAllBytes();}
        check(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw)).equals("63e86c81d69ec45a9f56f20196203e5ccf939e4d932ae839ae2deff556322fa6"),"pinned actual native generator FULL");
        var original=ChunkNbtDocument.read(raw);var rebuilt=original;
        int sections=0;
        for(var sec:original.sections()){
            var blocks=sec.palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates());
            var biomes=sec.palette(RuntimePalette.Kind.BIOMES,R.biomes());
            if(blocks.isPresent())sec=sec.withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),blocks.orElseThrow());
            if(biomes.isPresent())sec=sec.withPalette(RuntimePalette.Kind.BIOMES,R.biomes(),biomes.orElseThrow());
            rebuilt=rebuilt.withSection(sec.nativeOrder());sections++;
        }
        byte[] packed=rebuilt.bytes();
        check(Arrays.equals(raw,packed)&&Arrays.equals(packed,NbtCodec.writeNamed(new NbtCodec.Named("",rebuilt.tag()))),"native actual generated FULL and original scalar bytes");
        var folder=Files.createTempDirectory("stock-generated-packed-save");
        try{
            var at=rebuilt.position();
            try(var f=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){rebuilt.writeTo(f,AnvilCompression.DEFLATE,17);}
            try(var f=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){
                check(Arrays.equals(raw,f.read(at).orElseThrow()),"exact actual cold generated FULL");
            }
            System.out.printf("%d native generated sections, %d exact raw FULL bytes, cached stock writer and physical cold match%n",sections,raw.length);
        }finally{try(var paths=Files.walk(folder)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
