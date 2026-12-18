package calcite.rig.vanilla;

import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.io.DataInputStream;
import java.io.EOFException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundUpdateRecipesPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipePropertySet;

/** Mojang-codec probe for the synthetic bootstrap emitted by the Java test fixture. */
public final class BootstrapCodecCheck {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var decoration = RegistryFriendlyByteBuf.decorator(RegistriesProbe.access());
        var cb = GameProtocols.CLIENTBOUND_TEMPLATE.bind(decoration).codec();
        var context = new GameProtocols.Context() {
            public boolean hasInfiniteMaterials() { return false; }
            public boolean canUseCommandBlocks() { return false; }
        };
        var sb = GameProtocols.SERVERBOUND_TEMPLATE.bind(decoration,context).codec();
        int clientPackets=0, recipes=0, serverPackets=0;
        try (var in = new DataInputStream(Files.newInputStream(Path.of(args[0])))) {
            for (;;) {
                int direction;
                try { direction=in.readUnsignedByte(); } catch(EOFException end) { break; }
                int length=in.readInt();
                check(length>0 && length<=1024*1024,"sane fixture length");
                byte[] bytes=in.readNBytes(length);
                check(bytes.length==length,"complete fixture");
                var body=Unpooled.wrappedBuffer(bytes);
                var out=Unpooled.buffer();
                try {
                    switch (direction) {
                        case 0 -> {
                            var packet=cb.decode(body);
                            cb.encode(out,packet);
                            if (packet instanceof ClientboundUpdateRecipesPacket entries) {
                                var again=(ClientboundUpdateRecipesPacket)cb.decode(out);
                                check(!out.isReadable(),"trailing after recipe re-decode");
                                checkRecipes(entries,again,recipes++);
                            } else {
                                check(Arrays.equals(bytes,ByteBufUtil.getBytes(out)),"clientbound bytes "+packet.type());
                            }
                            clientPackets++;
                        }
                        case 1 -> {
                            var packet=sb.decode(body);
                            sb.encode(out,packet);
                            check(Arrays.equals(bytes,ByteBufUtil.getBytes(out)),"serverbound bytes "+packet.type());
                            serverPackets++;
                        }
                        default -> throw new AssertionError("unknown direction");
                    }
                    check(!body.isReadable(),"trailing bytes");
                } finally {
                    out.release(); body.release();
                }
            }
        }
        boolean chat = args.length>1 && "chat".equals(args[1]);
        check(chat ? clientPackets==2 && recipes==0 && serverPackets==5 :
                clientPackets==13 && recipes==2 && serverPackets==8,"fixture accounting");
        System.out.println("Official Mojang codec: "+(clientPackets-recipes)+" exact clientbound, "+
                recipes+" recipe value checks, "+serverPackets+" exact serverbound");
    }
    private static void checkRecipes(ClientboundUpdateRecipesPacket a,ClientboundUpdateRecipesPacket b,int count) {
        check(a.itemSets().size()==1 && b.itemSets().size()==1,"one property set");
        var left=a.itemSets().get(RecipePropertySet.FURNACE_INPUT);
        var right=b.itemSets().get(RecipePropertySet.FURNACE_INPUT);
        check(left!=null && right!=null,"furnace property set");
        for (var item : BuiltInRegistries.ITEM) {
            var stack=new ItemStack(item);
            int id=BuiltInRegistries.ITEM.getId(item);
            boolean expected=id==1 || id==2;
            check(left.test(stack)==expected && right.test(stack)==expected,"foreseen membership "+id);
        }
        check(a.stonecutterRecipes().size()==count && a.stonecutterRecipes().equals(b.stonecutterRecipes()),
                "stonecutter entries and values");
        if(count==1) check(a.stonecutterRecipes().acceptsInput(new ItemStack(BuiltInRegistries.ITEM.byId(1))),
                "stone input");
    }
    private static void check(boolean flag,String label) {
        if(!flag) throw new AssertionError(label);
    }
}
