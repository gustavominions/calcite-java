package calcite.wire;

import java.util.LinkedHashMap;
import java.util.HashMap;
import java.util.Map;

/** Connection-local quota for the stock mod-list custom payload. */
final class ClientDebugInfo {
    private static final int MAX_MODS = 8192, MAX_MOD_PROPERTIES = 32, MAX_PROPERTIES = 262144;
    private int remaining = 8388608;
    private final Map<Key, String> properties = new LinkedHashMap<>();

    private record Key(String mod, String property) {}
    /** Identifier.java_hash and namespace/path tree-bin tie order. */
    private record Id(String namespace,String path) implements Comparable<Id>{
        static Id parse(String canonical){
            int colon=canonical.indexOf(':');
            return new Id(canonical.substring(0,colon),canonical.substring(colon+1));
        }
        @Override public int hashCode(){return 31*namespace.hashCode()+path.hashCode();}
        @Override public int compareTo(Id other){
            int byNamespace=namespace.compareTo(other.namespace);
            return byNamespace==0?path.compareTo(other.path):byNamespace;
        }
        String text(){return namespace+":"+path;}
        int units(){return namespace.length()+path.length();}
    }

    void reset() { properties.clear(); remaining = 8388608; }

    static void validate(byte[] payload)throws ProtocolException{
        var input=new PacketReader(payload);int entries=input.count(MAX_MODS);
        for(int i=0;i<entries;i++){
            ConfigurationPackets.id(input.string(256));int count=input.count(MAX_MOD_PROPERTIES);
            for(int j=0;j<count;j++){ConfigurationPackets.id(input.string(64));input.string(128);}
        }
        input.finish();
    }

    void append(byte[] payload) throws ProtocolException {
        var input = new PacketReader(payload);
        int entries = input.count(MAX_MODS);
        // Native builds ordinary Identifier JavaHashMaps, including duplicate
        // collapse within a single payload, before updating connection state.
        var mods = new HashMap<Id, Map<Id, String>>();
        for (int i = 0; i < entries; i++) {
            Id mod = Id.parse(ConfigurationPackets.id(input.string(256)));
            int count = input.count(MAX_MOD_PROPERTIES);
            var values = new HashMap<Id, String>();
            for (int j = 0; j < count; j++) {
                Id key = Id.parse(ConfigurationPackets.id(input.string(64)));
                values.put(key, input.string(128));
            }
            mods.put(mod, values);
        }
        input.finish();
        for (var mod : mods.entrySet()) {
            for (var value : mod.getValue().entrySet()) {
                if (properties.size() >= MAX_PROPERTIES)
                    throw ClientDebugDiagnostics.rejected("Max number of mod properties reached");
                int cost = mod.getKey().units() + value.getKey().units() + value.getValue().length();
                if (cost > remaining) throw ClientDebugDiagnostics.rejected("Max property storage quota reached");
                remaining -= cost;
                String modName=mod.getKey().text(),property=value.getKey().text();
                String previous=properties.put(new Key(modName,property),value.getValue());
                if(previous!=null)throw ClientDebugDiagnostics.rejected("Duplicate mod property: "+modName+"/"+property+
                        ", old: "+previous+", new: "+value.getValue());
            }
        }
    }

}
