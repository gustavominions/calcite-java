package calcite.world;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Random;

/** Compare ordinary handoff to an independent decode -> air-first -> disk -> runtime reference. */
public final class GeneratedBlockOrdinalsTest {
    public static void main(String[] args) {
        var random = new Random(12709);
        for (int distinct : new int[]{1, 2, 3, 15, 16, 17, 128, 255, 256, 257, 4096}) {
            for (int withAir : new int[]{-1, 0, distinct - 1}) {
                int[] states = new int[4096];
                for (int i=0; i<states.length; i++) {
                    int key = i < distinct ? i : random.nextInt(distinct);
                    states[i] = key == withAir ? 0 : 70371 + key;
                }
                var source = PackedPalette.blocks(states);
                var expected = reference(states, 100000);
                var actual = RuntimePalette.generatedBlocks(source, 100000);
                if (!Arrays.equals(expected.wire(), actual.wire()) ||
                    !Arrays.equals(expected.wireAligned(), actual.wireAligned()) ||
                    !Arrays.equals(expected.pack().palette(), actual.pack().palette()) ||
                    !Arrays.equals(expected.pack().data(), actual.pack().data()) ||
                    !expected.counts().equals(actual.counts()))
                    throw new AssertionError("wrong ordering: "+distinct+" "+withAir);
                int previous = actual.getAndSet(17, 81);
                if (previous != states[17] || source.get(17) != states[17])
                    throw new AssertionError("generated section aliases runtime edits");
            }
        }
        int[] bad = new int[4096]; bad[79] = 45;
        try { RuntimePalette.generatedBlocks(PackedPalette.blocks(bad), 43); throw new AssertionError(); }
        catch (IllegalArgumentException expected) { }
        System.out.println("GeneratedBlockOrdinalsTest ok");
    }
    private static RuntimePalette reference(int[] states, int registry) {
        var kind = RuntimePalette.Kind.BLOCK_STATES;
        if (Arrays.stream(states).allMatch(x -> x == states[0])) return new RuntimePalette(kind, registry, states[0]);
        var indices = new LinkedHashMap<Integer,Integer>(); indices.put(0,0);
        for (int state : states) indices.putIfAbsent(state, indices.size());
        int[] keys = indices.keySet().stream().mapToInt(Integer::intValue).toArray();
        var data = new BitStorage(Math.max(4, 32 - Integer.numberOfLeadingZeros(keys.length - 1)), 4096);
        for (int i=0; i<4096; i++) data.set(i, indices.get(states[i]));
        return RuntimePalette.unpack(kind, registry, new RuntimePalette.DiskData(keys,data.words()));
    }
}
