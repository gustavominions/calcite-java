package calcite.wire;

import java.util.ArrayList;
import java.util.List;

/** Four independent channels in the stock custom model data component. */
public record StockModelData(List<Float> floats, List<Boolean> flags, List<String> strings, List<Integer> colors)
        implements ScalarItemStacks.Value {
    public static final int MAX_ENTRIES = 128;
    public static final int MAX_STRING = 256;

    public StockModelData {
        floats = List.copyOf(floats);
        flags = List.copyOf(flags);
        strings = List.copyOf(strings);
        colors = List.copyOf(colors);
        if (floats.size() > MAX_ENTRIES || flags.size() > MAX_ENTRIES || strings.size() > MAX_ENTRIES
                || colors.size() > MAX_ENTRIES || strings.stream().anyMatch(s -> s.length() > MAX_STRING))
            throw new IllegalArgumentException("model data outside stock projection");
    }

    static StockModelData read(PacketReader r) throws ProtocolException {
        var floats = new ArrayList<Float>();
        for (int n = r.count(MAX_ENTRIES); n > 0; n--) {
            float value=r.f32();
            if (!Float.isFinite(value)) throw new ProtocolException("non-finite model float");
            floats.add(value);
        }
        var flags = new ArrayList<Boolean>();
        for (int n = r.count(MAX_ENTRIES); n > 0; n--) flags.add(r.bool());
        var strings = new ArrayList<String>();
        for (int n = r.count(MAX_ENTRIES); n > 0; n--) strings.add(r.string(MAX_STRING));
        var colors = new ArrayList<Integer>();
        for (int n = r.count(MAX_ENTRIES); n > 0; n--) colors.add(r.i32());
        return new StockModelData(floats, flags, strings, colors);
    }

    void write(PacketWriter w) {
        w.varInt(floats.size()); floats.forEach(w::f32);
        w.varInt(flags.size()); flags.forEach(w::bool);
        w.varInt(strings.size()); strings.forEach(s -> w.string(s, MAX_STRING));
        w.varInt(colors.size()); colors.forEach(w::i32);
    }
}
