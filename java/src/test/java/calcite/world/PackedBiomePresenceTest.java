package calcite.world;

import java.util.Arrays;
import java.util.Random;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.Collections;
import calcite.wire.NbtCodec.StringTag;

/** Packed occupancy must describe actual cells, including stale dictionaries and terminal padding. */
public final class PackedBiomePresenceTest {
    private static final RuntimePalette.Kind KIND=RuntimePalette.Kind.NOISE_BIOMES;

    private static void check(RuntimePalette palette) {
        long[] expected=new long[(palette.registrySize()+63)>>>6],actual=expected.clone();
        expected[0]=actual[0]=1L; // union into a non-empty caller mask
        for(int cell=0;cell<64;cell++) {
            int id=palette.get(cell); expected[id>>>6]|=1L<<id;
        }
        palette.orNoiseBiomeIds(actual);
        if(!Arrays.equals(expected,actual))throw new AssertionError("packed presence changed: width="+palette.bits()+" registry="+palette.registrySize());
    }

    public static void main(String[] args) {
        var registry=VanillaWorldRegistries.v26_4_1().biomes();
        int stock=registry.size();
        var uniform=new RuntimePalette(KIND,stock,stock-1);
        check(uniform);
        for(int count=2;count<=Math.min(stock,16);count++) {
            var palette=new RuntimePalette(KIND,stock,stock-1);
            for(int i=1;i<count;i++)palette.set(i,i-1);
            check(palette);
            for(int i=0;i<64;i++)palette.set(i,stock-1);
            check(palette); // every previously used key is now stale
            for(int cell=0;cell<64;cell++) {
                palette.set(cell,0); check(palette); palette.set(cell,stock-1);
            }
            for(int cell=0;cell<64;cell++)palette.set(cell,0);
            check(palette); // all zero-ID, possibly still global
        }
        for(int width=1;width<=3;width++) {
            int keysCount=1<<width;
            var keys=new int[keysCount];
            for(int i=0;i<keysCount;i++)keys[i]=stock-1-i;
            var source=new BitStorage(width,64);
            for(int i=0;i<64;i++)source.set(i,(i/11)%Math.max(1,keysCount-1));
            long[] words=source.words();
            if(width==3) {
                for(int i=0;i<words.length-1;i++) words[i]|=Long.MIN_VALUE;
                words[words.length-1]|=~7L; // only low 3 bits are an actual cell
            }
            check(RuntimePalette.unpack(KIND,stock,new RuntimePalette.DiskData(keys,words)));
            check(RuntimePalette.unpackLocalOwned(KIND,stock,keys.clone(),words.clone()));
        }
        var random=new Random(42);
        long comparisons=0;
        for(int size:new int[]{1,7,8,stock,130,65536}) {
            for(int trial=0;trial<512;trial++) {
                int variants=1+random.nextInt(Math.min(size,16));
                int[] allowed=random.ints(variants,0,size).toArray();
                var palette=new RuntimePalette(KIND,size,allowed[0]);
                for(int i=1;i<allowed.length;i++)palette.set(i,allowed[i]);
                for(int i=0;i<64;i++)palette.set(i,allowed[random.nextInt(allowed.length)]);
                check(palette); comparisons+=64;
                var packed=RuntimePalette.unpack(KIND,size,palette.pack());
                check(packed); comparisons+=64;
            }
        }
        var custom=new RuntimePalette(KIND,stock+200,stock-1);
        var columns=Collections.nCopies(9,Collections.nCopies(24,custom));
        Set<String> expected=Set.of(((StringTag)registry.encode(stock-1)).value());
        if(!StockDecorator.presentBiomes(columns,24).equals(expected))throw new AssertionError("wider valid registry");
        custom.set(0,stock+100);
        try {StockDecorator.presentBiomes(columns,24);throw new AssertionError("out-of-stock ID accepted");}
        catch(IndexOutOfBoundsException expectedError){}
        var malformed=new ArrayList<>(columns); malformed.set(8,List.of());
        try {StockDecorator.presentBiomes(malformed,24);throw new AssertionError("invalid height ignored");}
        catch(IllegalArgumentException expectedError){}
        System.out.printf("PackedBiomePresenceTest: %,d random cells plus stale keys, terminal padding, width 1–3, globals, wider registries and shape rejection%n",comparisons);
    }
}
