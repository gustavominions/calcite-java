package calcite.registry;

import calcite.pack.PackMetadata;
import calcite.pack.PackOrder;
import calcite.pack.PackResourceStacks;
import calcite.pack.PackResourceStacks.Entry;
import calcite.pack.PackResourceStacks.Id;
import calcite.wire.ConfigurationPackets;
import calcite.wire.ProtocolException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Built-in 26.4.1 fluid tag projection from supplied metadata and indexed declarations. */
public final class FluidTagProjection {
    private static final String GROUP = "tags/fluid";
    private static final List<Id> ENTRIES = List.of(new Id("minecraft", "empty"),
            new Id("minecraft", "water"), new Id("minecraft", "lava"));

    private FluidTagProjection() {}

    public record IndexedPack(String id, PackOrder.Source source, PackMetadata metadata,
                              List<Entry<RegistryTags.Declaration>> base,
                              Map<String, List<Entry<RegistryTags.Declaration>>> overlays,
                              List<PackResourceStacks.Block> filter) {
        public IndexedPack {
            base = List.copyOf(base);
            overlays = overlays.entrySet().stream().collect(Collectors.toUnmodifiableMap(
                    Map.Entry::getKey, e -> List.copyOf(e.getValue())));
            filter = List.copyOf(filter);
        }
    }

    public record Snapshot(PackOrder.Selection selection, RegistryTags.Binding binding,
                           List<ConfigurationPackets.RegistryTags> wireTags) {
        public Snapshot { wireTags = List.copyOf(wireTags); }

        /** Encodes an unframed configuration packet without routing it to a connection. */
        public byte[] packet() throws ProtocolException { return ConfigurationPackets.writeTags(wireTags); }
    }

    public static List<Id> registryEntries() { return ENTRIES; }

    /** Input descriptors are already sorted in repository order. */
    public static Snapshot project(List<IndexedPack> found, PackOrder.BootOptions options) {
        var descriptors = found.stream().map(p -> new PackOrder.Found(p.id(), p.source(), p.metadata().features())).toList();
        var selected = PackOrder.select(descriptors, options);
        var chosen = selected.order().stream().map(found::get).toList();
        var indexed = chosen.stream().map(p ->
                PackResourceStacks.index(p.metadata(), p.base(), p.overlays(), p.filter())).toList();
        var stacks = PackResourceStacks.stacks(indexed, GROUP, ".json");
        var tags = RegistryTags.fromStacks(GROUP, stacks, i -> chosen.get(i).id());
        var binding = tags.bind(ENTRIES, false);

        // Calcite's update_tags visits a hash table populated from the sorted bound tags.
        if (binding.tags().isEmpty()) return new Snapshot(selected, binding, List.of());
        var byId = new HashMap<TagMapKey, List<Integer>>();
        for (var tag : binding.tags()) byId.put(new TagMapKey(tag.name()), tag.values());
        var wire = byId.entrySet().stream().map(e -> new ConfigurationPackets.TagIds(
                e.getKey().id().namespace() + ":" + e.getKey().id().path(), e.getValue())).toList();
        return new Snapshot(selected, binding, List.of(new ConfigurationPackets.RegistryTags("minecraft:fluid", wire)));
    }
}
