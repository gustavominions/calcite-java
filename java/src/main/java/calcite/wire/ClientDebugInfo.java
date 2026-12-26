package calcite.wire;

import java.util.LinkedHashMap;
import java.util.Map;

/** Connection-local quota for the stock mod-list custom payload. */
final class ClientDebugInfo {
    private static final int MAX_MODS = 8192, MAX_MOD_PROPERTIES = 32, MAX_PROPERTIES = 262144;
    private int remaining = 8388608;
    private final Map<Key, String> properties = new LinkedHashMap<>();

    private record Key(String mod, String property) {}

    void reset() { properties.clear(); remaining = 8388608; }

    void append(byte[] payload) throws ProtocolException {
        var input = new PacketReader(payload);
        int entries = input.count(MAX_MODS);
        var mods = new LinkedHashMap<String, Map<String, String>>();
        for (int i = 0; i < entries; i++) {
            String mod = ConfigurationPackets.id(input.string(256));
            int count = input.count(MAX_MOD_PROPERTIES);
            var values = new LinkedHashMap<String, String>();
            for (int j = 0; j < count; j++) {
                String key = ConfigurationPackets.id(input.string(64));
                values.put(key, input.string(128));
            }
            mods.put(mod, values);
        }
        input.finish();
        for (var mod : mods.entrySet()) {
            for (var value : mod.getValue().entrySet()) {
                if (properties.size() >= MAX_PROPERTIES)
                    throw new ProtocolException("Max number of mod properties reached");
                int cost = mod.getKey().length() + value.getKey().length() - 2 + value.getValue().length();
                if (cost > remaining) throw new ProtocolException("Max property storage quota reached");
                remaining -= cost;
                if (properties.put(new Key(mod.getKey(), value.getKey()), value.getValue()) != null)
                    throw new ProtocolException("Duplicate mod property");
            }
        }
    }
}
