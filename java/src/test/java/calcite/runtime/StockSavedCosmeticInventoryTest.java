package calcite.runtime;

import calcite.game.PlayerInventory;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PacketReader;
import calcite.wire.PlayContainerPackets;
import calcite.wire.ProtocolException;
import calcite.wire.ScalarItemStacks;
import calcite.world.StockItemData;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

public final class StockSavedCosmeticInventoryTest {
    private static final String WIRE = "029109020011023fa00000c0200000020100010671756172747a0100112233230c746573743a746f6f6c746970";
    private static final HexFormat HEX = HexFormat.of();
    private static final String SAVED = "0a0a000a636f6d706f6e656e74730a001b6d696e6563726166743a637573746f6d5f6d6f64656c5f64617461090006666c6f61747305000000023fa00000c0200000090007737472696e67730800000001000671756172747a090005666c61677301000000020100090006636f6c6f7273030000000100112233000800176d696e6563726166743a746f6f6c7469705f7374796c65000c746573743a746f6f6c74697000030005636f756e74000000020800026964000f6d696e6563726166743a706170657200";

    public static void main(String[] args) throws Exception {
        var stack = (CompoundTag)NbtCodec.readNetwork(new PacketReader(HEX.parseHex(SAVED)),NbtCodec.DEFAULT_LIMITS);
        var slotted = new HashMap<>(stack.children());
        slotted.put("Slot",new ByteTag((byte)0));
        var player = new CompoundTag(Map.of("Health",new FloatTag(19),
                "Inventory",new ListTag(10,List.of(new CompoundTag(slotted)))));
        var owner = new StockPlayInventoryOwner(player,0,()->true);
        var codec = ScalarItemStacks.builtin().stockMapCodec();
        byte[] opening = owner.contentPacket();
        var reader = new PacketReader(opening);
        reader.varInt(); reader.varInt(); reader.varInt();
        int slots = reader.varInt();
        if (slots != PlayerInventory.MENU_SLOTS) throw new AssertionError("stock menu width");
        for (int n=0; n<slots;n++) {
            int start = reader.position();
            var content = codec.read(reader);
            if (n == 36) {
                byte[] body = Arrays.copyOfRange(opening,start,reader.position());
                if (!WIRE.equals(HEX.formatHex(body))) throw new AssertionError(HEX.formatHex(body));
                var hashes = StockItemData.hashVisiblePlay(content).added();
                if (!hashes.equals(Map.of(17,-1073962617,35,1145774782)))
                    throw new AssertionError("wrong client cosmetic hashes: " + hashes);
            } else if (content != null) throw new AssertionError("unexpected stock on open");
        }
        if (codec.read(reader) != null) throw new AssertionError("unexpected cursor");
        reader.finish();

        owner.ingress().attach();
        var outgoing = new ArrayList<byte[]>();
        var visible = owner.held();
        owner.inventory().setMenuSlot(36,null);
        owner.inventory().setWorn(PlayerInventory.Equipment.OFFHAND,visible);
        owner.broadcastCommandInventory(outgoing::add);
        if (outgoing.size()!=2 || !visible.equals(PlayContainerPackets.readSlot(outgoing.getLast(),codec).stack()))
            throw new AssertionError("live offhand presentation dropped the patch");

        var written = StockPlayerSlots.write(player,owner.inventory(),owner.selected());
        var equipment = (CompoundTag)written.children().get("equipment");
        if (!SAVED.equals(HEX.formatHex(NbtCodec.writeNetwork(equipment.children().get("offhand")))))
            throw new AssertionError("native cosmetic save changed");
        if (!new FloatTag(19).equals(written.children().get("Health")))
            throw new AssertionError("unrelated health rewrote");
        var reopened = new StockPlayInventoryOwner(written,0,()->true);
        if (!visible.equals(reopened.inventory().worn(PlayerInventory.Equipment.OFFHAND)))
            throw new AssertionError("stock cosmetic patch absent after reopening");

        if (StockItemData.fromSaved(stack).status()!=StockItemData.Read.DecodedStatus.UNSUPPORTED)
            throw new AssertionError("plain saved ingredient projection was loosened");
        var pack = Map.of("id","paper","components",Map.of("tooltip_style","test:tooltip"));
        if (StockItemData.fromDataPack(pack).status()!=StockItemData.Read.DecodedStatus.UNSUPPORTED)
            throw new AssertionError("ordinary recipe/data-pack projection was loosened");
        for (var outside : List.of(
                Map.<String,Tag>of("minecraft:custom_model_data",new CompoundTag(Map.of("future",new StringTag("value")))),
                Map.<String,Tag>of("minecraft:note_block_sound",new StringTag("minecraft:block.note_block.harp")))) {
            var saved = new CompoundTag(Map.of("id",new StringTag("minecraft:paper"),"components",new CompoundTag(outside)));
            if (StockItemData.fromSavedPlay(saved).status()!=StockItemData.Read.DecodedStatus.UNSUPPORTED)
                throw new AssertionError("ordinary restore unexpectedly accepted unported metadata");
        }
        try {
            ScalarItemStacks.builtin().writeCreative((short)36,visible);
            throw new AssertionError("creative ingress unexpectedly accepts cosmetics");
        } catch (ProtocolException expected) { }
    }
}
