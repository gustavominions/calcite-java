package calcite.world;

import java.util.Arrays;
import java.util.Random;

public final class BitStorageBulkTest {
    public static void main(String[] args) {
        var rng = new Random(92946);
        for (int sourceWidth=1; sourceWidth<=32; sourceWidth++) {
            int cardinality = (int) Math.min(63,(1L << sourceWidth));
            for (int size : new int[]{0, 1, 33, 64, 199, 4096}) {
                var source = new BitStorage(sourceWidth,size);
                int[] tally = new int[cardinality], expectedTally = new int[cardinality];
                for (int i=0; i<size; i++) {
                    int id = rng.nextInt(cardinality);
                    source.set(i,id);
                    expectedTally[id]++;
                }
                source.tally(tally);
                require(Arrays.equals(expectedTally,tally), "tally");
                require(source.firstOutsidePalette(cardinality)==-1, "valid palette");
                long[] words = source.words();
                if (size>0 && size%(64/sourceWidth)!=0) {
                    int paddedBit = (size%(64/sourceWidth))*sourceWidth;
                    words[words.length-1] |= -1L << paddedBit;
                    require(new BitStorage(sourceWidth,size,words).firstOutsidePalette(cardinality)==-1, "ignore end padding");
                }
                for (int destWidth=1; destWidth<=32; destWidth++) {
                    int[] mapping = new int[cardinality], expectedIds=new int[size];
                    for (int i=0; i<mapping.length; i++) mapping[i]=(int)(rng.nextInt() & ((1L<<destWidth)-1));
                    var expected = new BitStorage(destWidth,size);
                    for(int i=0;i<size;i++) expected.set(i,expectedIds[i]=mapping[source.get(i)]);
                    var actual = new BitStorage(destWidth,size);
                    actual.copyRemappedFrom(source,mapping);
                    require(Arrays.equals(expected.words(),actual.words()), "remapped words");
                    actual.copyOrdinalsFrom(expectedIds);
                    require(Arrays.equals(expected.words(),actual.words()), "serial packed words");
                }
                if(size>0 && sourceWidth>=6) {
                    source.set(size-1,cardinality);
                    require(source.firstOutsidePalette(cardinality)==size-1, "locates first bad ordinal");
                }
            }
        }
        var raw = new BitStorage(4,4096);
        raw.set(77,9);
        try {
            RuntimePalette.unpack(RuntimePalette.Kind.BLOCK_STATES,37840,
                    new RuntimePalette.DiskData(new int[]{8,8,5},raw.words()));
            throw new AssertionError("invalid ordinal accepted");
        } catch(IllegalArgumentException e) {
            require(e.getMessage().equals("value 77 is palette index 9, past the palette's end"), "precise error");
        }
        System.out.println("BitStorageBulkTest: all 32×32 width pairs, full and partial words, padding, negative 32-bit cells and invalid ordinals");
    }
    private static void require(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
    }
}
