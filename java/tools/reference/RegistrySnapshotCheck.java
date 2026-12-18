package calcite.rig.vanilla;

import io.netty.buffer.Unpooled;
import java.io.DataInputStream;
import java.io.EOFException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Registry;
import net.minecraft.network.protocol.common.ClientboundUpdateTagsPacket;
import net.minecraft.network.protocol.configuration.ClientboundRegistryDataPacket;
import net.minecraft.network.protocol.configuration.ConfigurationProtocols;
import net.minecraft.resources.RegistryDataLoader;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.WorldLoader;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.minecraft.tags.TagNetworkSerialization;
import net.minecraft.world.level.WorldDataConfiguration;

/** Load both Calx-exported modes through Mojang's real network registry parser. */
public final class RegistrySnapshotCheck {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var codec=ConfigurationProtocols.CLIENTBOUND.codec();
        var compact=new LinkedHashMap<ResourceKey<? extends Registry<?>>,ClientboundRegistryDataPacket>();
        var full=new LinkedHashMap<ResourceKey<? extends Registry<?>>,ClientboundRegistryDataPacket>();
        Map<ResourceKey<? extends Registry<?>>,TagNetworkSerialization.NetworkPayload> tags=Map.of();
        try(var in=new DataInputStream(Files.newInputStream(Path.of(args[0])))) {
            for(;;) {
                try { if(in.readUnsignedByte()!=3) throw new AssertionError("not configuration"); }
                catch(EOFException end) { break; }
                var b=Unpooled.wrappedBuffer(in.readNBytes(in.readInt()));
                try {
                    var p=codec.decode(b);
                    if(b.isReadable()) throw new AssertionError("trailing registry body");
                    if(p instanceof ClientboundRegistryDataPacket r) {
                        var map=compact.containsKey(r.registry())?full:compact;
                        if(map.put(r.registry(),r)!=null) throw new AssertionError("duplicate snapshot registry");
                    } else if(p instanceof ClientboundUpdateTagsPacket t) tags=t.tags();
                } finally { b.release(); }
            }
        }
        var defs=RegistryDataLoader.SYNCHRONIZED_REGISTRIES;
        if(defs.size()!=34||compact.size()!=defs.size()||full.size()!=defs.size()) throw new AssertionError("registry count");
        var seen=new HashSet<ResourceKey<? extends Registry<?>>>();
        var iterator=compact.keySet().iterator();
        for(var d:defs) { if(!d.key().equals(iterator.next())) throw new AssertionError("registry ordering"); seen.add(d.key()); }
        var server=RegistriesProbe.access();
        List<HolderLookup.RegistryLookup<?>> context=new ArrayList<>();
        server.registries().forEach(e->{if(!seen.contains(e.key())) context.add(e.value());});

        var vanilla=ServerPacksSource.createVanillaTrustedRepository();
        try(var resources=new WorldLoader.PackConfig(vanilla,WorldDataConfiguration.DEFAULT,false,true).createResourceManager().getSecond()) {
            var net=RegistryDataLoader.load(networked(full,tags),ResourceProvider.EMPTY,context,defs,Runnable::run).join();
            var local=RegistryDataLoader.load(networked(compact,tags),resources,context,defs,Runnable::run).join();
            int count=0;
            for(var descriptor:defs) {
                var key=descriptor.key();
                var expected=server.lookupOrThrow(key);
                var a=net.lookupOrThrow(key); var b=local.lookupOrThrow(key);
                var ids=full.get(key).entries();
                if(expected.size()!=ids.size() || a.size()!=ids.size() || b.size()!=ids.size()) throw new AssertionError("entry count "+key);
                for(int i=0;i<ids.size();i++) {
                    var id=ids.get(i).id();
                    if(!expected.get(i).orElseThrow().key().identifier().equals(id) ||
                       !a.get(i).orElseThrow().key().identifier().equals(id) ||
                       !b.get(i).orElseThrow().key().identifier().equals(id)) throw new AssertionError("network ID "+key+" "+i);
                    count++;
                }
            }
            if(count!=601) throw new AssertionError("snapshot entry count");
            System.out.println("Mojang RegistryDataLoader loaded both branches: 34 registries, 601 exact ordered IDs each");
        }
    }

    private static Map<ResourceKey<? extends Registry<?>>,RegistryDataLoader.NetworkedRegistryData> networked(
            Map<ResourceKey<? extends Registry<?>>,ClientboundRegistryDataPacket> packets,
            Map<ResourceKey<? extends Registry<?>>,TagNetworkSerialization.NetworkPayload> tags) {
        var result=new LinkedHashMap<ResourceKey<? extends Registry<?>>,RegistryDataLoader.NetworkedRegistryData>();
        packets.forEach((k,p)->result.put(k,new RegistryDataLoader.NetworkedRegistryData(p.entries(),
                tags.getOrDefault(k,TagNetworkSerialization.NetworkPayload.EMPTY))));
        return result;
    }
}
