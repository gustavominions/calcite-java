package calcite.wire;

/** The pinned crafting menu screen, with its translatable vanilla title. */
public final class PlayCraftingTablePackets {
    // minecraft:crafting in the pinned menu registry.
    private static final int CRAFTING = 13;
    private PlayCraftingTablePackets() {}

    public static byte[] open(int container) throws ProtocolException {
        if (container < 1 || container > 100) throw new ProtocolException("invalid crafting container id");
        return PlayContainerPackets.writeOpenScreen(new PlayContainerPackets.OpenScreen(container,CRAFTING,
                new PlayContainerPackets.TranslatedTitle("container.crafting")));
    }
}
