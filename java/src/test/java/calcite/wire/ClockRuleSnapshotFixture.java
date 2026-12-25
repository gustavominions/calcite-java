package calcite.wire;

import java.util.*;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;

/** A synthetic packet fixture only; the verified production load path is not changed. */
public final class ClockRuleSnapshotFixture {
    private ClockRuleSnapshotFixture() {}
    public static PinnedVanillaRegistrySnapshot make()throws Exception{
        var output=new PacketWriter().i32(0x43524731).i32(MinecraftProtocol.PROTOCOL_VERSION);
        output.byteArray(ConfigurationPackets.writeKnownPacks(CLIENTBOUND,
                List.of(new ConfigurationPackets.KnownPack("minecraft","core","26.4.1"))),1024);
        var order=PinnedVanillaRegistrySnapshot.REGISTRY_ORDER;
        output.i32(order.size());
        var value=new NbtCodec.CompoundTag(Map.of("fixture",new NbtCodec.IntTag(1)));
        for(String registry:order){
            List<String> names=registry.equals("minecraft:world_clock")?
                    List.of("minecraft:overworld","minecraft:the_end"):List.of("minecraft:test");
            var compact=names.stream().map(n->new ConfigurationPackets.RegistryEntry(n,null)).toList();
            var full=names.stream().map(n->new ConfigurationPackets.RegistryEntry(n,value)).toList();
            output.byteArray(ConfigurationPackets.writeRegistry(new ConfigurationPackets.RegistryData(registry,compact)),8192);
            output.byteArray(ConfigurationPackets.writeRegistry(new ConfigurationPackets.RegistryData(registry,full)),8192);
        }
        output.byteArray(ConfigurationPackets.writeTags(List.of(new ConfigurationPackets.RegistryTags(order.getFirst(),
                List.of(new ConfigurationPackets.TagIds("minecraft:test",List.of(0)))))),8192);
        var fixture=PinnedVanillaRegistrySnapshot.decode(output.toByteArray());
        if(fixture.verifiedExport())throw new AssertionError("synthetic snapshot marked verified");
        return fixture;
    }
}
