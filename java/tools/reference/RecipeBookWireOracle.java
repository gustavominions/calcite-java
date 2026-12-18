package calcite.rig.vanilla;

import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundRecipeBookAddPacket;
import net.minecraft.network.protocol.game.ClientboundRecipeBookRemovePacket;
import net.minecraft.network.protocol.game.ClientboundRecipeBookSettingsPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.game.ServerboundRecipeBookChangeSettingsPacket;
import net.minecraft.network.protocol.game.ServerboundRecipeBookSeenRecipePacket;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.inventory.RecipeBookType;
import net.minecraft.world.item.crafting.display.FurnaceRecipeDisplay;
import net.minecraft.world.item.crafting.display.RecipeDisplay;
import net.minecraft.world.item.crafting.display.RecipeDisplayId;
import net.minecraft.world.item.crafting.display.ShapedCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.ShapelessCraftingRecipeDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplay;
import net.minecraft.world.item.crafting.display.StonecutterRecipeDisplay;

public final class RecipeBookWireOracle {
    public static void main(String[] args) throws Exception {
        var stdout=System.out;
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var access=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var client=GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(access)).codec();
        var context=new GameProtocols.Context() {
            @Override public boolean hasInfiniteMaterials(){return false;}
            @Override public boolean canUseCommandBlocks(){return false;}
        };
        var server=GameProtocols.SERVERBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(access),context).codec();
        int settings=0, changes=0, seen=0, additions=0, removals=0;
        for (String line : Files.readAllLines(Path.of(args[0]))) {
            var fields=line.split(" ");
            var label=fields[1];
            var data=HexFormat.of().parseHex(fields[2]);
            var bytes=Unpooled.wrappedBuffer(data);
            var written=Unpooled.buffer();
            try {
                switch (fields[0]) {
                    case "s" -> {
                        var p=(ClientboundRecipeBookSettingsPacket)client.decode(bytes);
                        for (var tab : RecipeBookType.values()) {
                            boolean live=!label.equals("empty");
                            check(p.bookSettings().isOpen(tab)==(live && tab.ordinal()<2),"official settings open");
                            check(p.bookSettings().isFiltering(tab)==(live && (tab.ordinal()==1 || tab.ordinal()==2)),"official settings filter");
                        }
                        client.encode(written,p);
                        settings++;
                    }
                    case "c" -> {
                        var p=(ServerboundRecipeBookChangeSettingsPacket)server.decode(bytes);
                        int type=List.of("crafting","furnace","blast","smoker").indexOf(label);
                        check(type==p.getBookType().ordinal() && p.isOpen()==(type<2) && p.isFiltering()==(type==1 || type==2),
                                "official client tab change");
                        server.encode(written,p);
                        changes++;
                    }
                    case "v" -> {
                        var p=(ServerboundRecipeBookSeenRecipePacket)server.decode(bytes);
                        int id=switch (label) {case "one_of_two" -> 4;case "negative_display" -> -1;
                            case "unknown_display" -> 5000;default -> throw new AssertionError(label);};
                        check(p.recipe().index()==id,"official signed display ID");
                        server.encode(written,p);
                        seen++;
                    }
                    case "r" -> {
                        var p=(ClientboundRecipeBookRemovePacket)client.decode(bytes);
                        check(p.recipes().stream().map(RecipeDisplayId::index).toList().equals(List.of(0,3,4)),"original ordered removal");
                        client.encode(written,p);
                        removals++;
                    }
                    case "a" -> {
                        var p=(ClientboundRecipeBookAddPacket)client.decode(bytes);
                        validateAdd(p,label);
                        client.encode(written,p);
                        additions++;
                    }
                    default -> throw new AssertionError("unknown packet " + fields[0]);
                }
                check(!bytes.isReadable() && Arrays.equals(data,ByteBufUtil.getBytes(written)),
                        "exact official body " + fields[0] + " " + label);
            } finally {
                bytes.release();
                written.release();
            }
        }
        check(settings==5 && changes==4 && seen==3 && additions==7 && removals==1,"official whole corpus");
        stdout.println("Official 26.4.1 recipe book: 20 exact bodies, including stock shaped, shapeless, furnace and stonecutter display entries.");
    }

    private static void validateAdd(ClientboundRecipeBookAddPacket p,String label) {
        var order=switch(label) {
            case "empty" -> List.<Integer>of();
            case "grant","before_seen","after_seen" -> List.of(3,4,0,2);
            case "reduced" -> List.of(2);
            case "relearn" -> List.of(1,5,3,4);
            case "final" -> List.of(2,1,5,3,4);
            default -> throw new AssertionError(label);
        };
        boolean append=label.equals("grant") || label.equals("relearn");
        check(p.replace()!=append,"official replace versus delta");
        check(p.entries().stream().map(e->e.contents().id().index()).toList().equals(order),"official preserved display order");
        for (var update : p.entries()) {
            var entry=update.contents();
            int id=entry.id().index();
            check(update.notification()==(append && id!=0)
                    && update.highlight()==(!label.equals("after_seen") || (id!=3 && id!=4)),"official display flags");
            check(entry.group().orElse(-1)==(id==2?1:id==5?-1:0),"official optional group");
            check(BuiltInRegistries.RECIPE_BOOK_CATEGORY.getKey(entry.category()).getPath().equals(
                    id==1?"crafting_redstone":id==2?"furnace_misc":id==5?"stonecutter":"crafting_misc"),"official category");
            int placements=entry.craftingRequirements().orElseThrow().size();
            check(placements==switch (id) {case 1 -> 2;case 3,4 -> 3;default -> 1;},"official placement requirements");
            RecipeDisplay display=entry.display();
            if (display instanceof ShapedCraftingRecipeDisplay shaped) {
                check(id==1 && shaped.width()==3 && shaped.height()==1 && shaped.ingredients().get(1) instanceof SlotDisplay.Empty,
                        "official shaped grid with empty cell");
            } else if (display instanceof ShapelessCraftingRecipeDisplay shapeless) {
                int amount=switch (id) {case 0 -> 1;case 3 -> 2;case 4 -> 3;default -> -1;};
                check(shapeless.ingredients().size()==amount,"official shapeless slots and transmute siblings");
            } else if (display instanceof FurnaceRecipeDisplay furnace) {
                check(id==2 && furnace.duration()==250 && furnace.experience()==0.75f && furnace.fuel() instanceof SlotDisplay.AnyFuel,
                        "official furnace duration/fuel/experience");
            } else check(id==5 && display instanceof StonecutterRecipeDisplay,"official stonecutter");
            var result=(SlotDisplay.ItemStackSlotDisplay)display.result();
            String stockItem=BuiltInRegistries.ITEM.getKey(result.stack().item().value()).getPath();
            check(stockItem.equals(switch(id) {case 0 -> "stick";case 1 -> "torch";case 2 -> "iron_ingot";
                case 3,4 -> "paper";case 5 -> "stone_slab";default -> throw new AssertionError(id);}),"official numeric item binding");
            check(result.stack().count()==switch(id) {case 0 -> 4;case 1,3,5 -> 2;case 4 -> 3;default -> 1;},
                    "official result template count");
        }
    }

    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
}
