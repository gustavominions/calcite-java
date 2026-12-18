package calcite.rig.vanilla;

import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HexFormat;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundMerchantOffersPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.game.ServerboundSelectTradePacket;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.RegistryDataLoader;
import net.minecraft.server.RegistryLayer;
import net.minecraft.server.WorldLoader;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.tags.TagLoader;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.inventory.MerchantContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.Merchant;
import net.minecraft.world.item.trading.MerchantOffers;

public final class MerchantWireOracle {
    public static void main(String[] args)throws Exception{
        var stdout=System.out;
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var access=bindFromLocalPack();
        var client=GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(access)).codec();
        var context=new GameProtocols.Context(){
            @Override public boolean hasInfiniteMaterials(){return false;}
            @Override public boolean canUseCommandBlocks(){return false;}
        };
        var server=GameProtocols.SERVERBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(access),context).codec();
        MerchantOffers offerSet=null;
        int offers=0, requests=0, previews=0;
        for(String line:Files.readAllLines(Path.of(args[0]))){
            var row=line.split(" ");
            if(row[0].equals("v")){
                check(offerSet!=null,"canonical offers captured before pricing");
                verifyPreview(offerSet,row);
                previews++;
                continue;
            }
            var data=HexFormat.of().parseHex(row[2]);
            var bytes=Unpooled.wrappedBuffer(data);
            var output=Unpooled.buffer();
            try{
                if(row[0].equals("m")){
                    var p=(ClientboundMerchantOffersPacket)client.decode(bytes);
                    switch(row[1]){
                        case "villager" -> {
                            check(p.getContainerId()==200&&p.getOffers().size()==5&&p.getVillagerLevel()==4
                                    &&p.getVillagerXp()==300&&p.showProgress()&&p.canRestock(),"official villager metadata");
                            offerSet=p.getOffers();
                            int[] price={9,1,5,16,1};
                            for(int i=0;i<price.length;i++){
                                var offer=offerSet.get(i);
                                check(offer.getCostA().getCount()==price[i] && offer.isOutOfStock()==(i==2),"stock price and availability "+i);
                            }
                            var two=offerSet.get(3);
                            check(two.getItemCostB().orElseThrow().count()==2
                                    && name(two.getCostB()).equals("minecraft:book") && name(two.getResult()).equals("minecraft:bread"),
                                    "optional secondary cost and result");
                        }
                        case "wandering" -> check(p.getContainerId()==9&&p.getOffers().size()==2&&p.getVillagerLevel()==0
                                && p.getVillagerXp()==0&&!p.showProgress()&&!p.canRestock(),"official wandering trader flags");
                        case "wire_empty" -> check(p.getContainerId()==0&&p.getOffers().isEmpty(),"official empty wire list");
                        default -> throw new AssertionError(row[1]);
                    }
                    client.encode(output,p);
                    offers++;
                }else{
                    check(row[0].equals("s"),"expected native select");
                    var p=(ServerboundSelectTradePacket)server.decode(bytes);
                    int index=switch(row[1]){
                        case "first" -> 0;case "correct" -> 3;case "negative" -> -1;case "absent" -> 2048;
                        default -> throw new AssertionError(row[1]);
                    };
                    check(p.getItem()==index,"official select value");
                    server.encode(output,p);
                    requests++;
                }
                check(!bytes.isReadable()&&Arrays.equals(data,ByteBufUtil.getBytes(output)),"exact official wire "+row[1]);
            }finally{
                bytes.release();
                output.release();
            }
        }
        check(offers==3&&requests==4&&previews==16,"full official merchant witness");
        stdout.println("Official 26.4.1 merchant: 7 exact packet bodies, 5 stock prices and 16 actual MerchantContainer previews.");
    }

    private static RegistryAccess.Frozen bindFromLocalPack(){
        var repository=ServerPacksSource.createVanillaTrustedRepository();
        var pack=new WorldLoader.PackConfig(repository,WorldDataConfiguration.DEFAULT,false,true).createResourceManager();
        try(var resources=pack.getSecond()){
            var initial=RegistryLayer.createRegistryAccess();
            var tags=TagLoader.loadTagsForExistingRegistries(resources,initial.getLayer(RegistryLayer.STATIC));
            var lookups=TagLoader.buildUpdatedLookups(initial.getAccessForLoading(RegistryLayer.WORLD),tags);
            var world=RegistryDataLoader.load(resources,lookups,RegistryDataLoader.WORLD_REGISTRIES,Runnable::run).join();
            var access=initial.replaceFrom(RegistryLayer.WORLD,world).compositeAccess();
            tags.forEach(tag -> tag.apply());
            BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(access).forEach(pending -> pending.apply());
            return access;
        }
    }

    private static void verifyPreview(MerchantOffers set,String[] row){
        // Game code runs with a local no-op merchant; no MinecraftServer, player, network or trade.
        var merchant=(Merchant)Proxy.newProxyInstance(Merchant.class.getClassLoader(),new Class<?>[]{Merchant.class},
                (proxy,method,args)->switch(method.getName()){
                    case "getOffers" -> set;
                    case "notifyTradeUpdated" -> null;
                    default -> throw new AssertionError("unexpected merchant interaction: "+method.getName());
                });
        var container=new MerchantContainer(merchant);
        container.setItem(0,stock(row[3],row[4]));
        container.setItem(1,stock(row[5],row[6]));
        container.setSelectionHint(Integer.parseInt(row[2]));
        container.updateSellItem();
        int active=container.getActiveOffer()==null?-1:set.indexOf(container.getActiveOffer());
        var product=container.getItem(2);
        check(active==Integer.parseInt(row[7])&&name(product).equals(row[8])&&product.getCount()==Integer.parseInt(row[9]),
                "official native result "+row[1]+": "+active+" "+name(product)+" "+product.getCount());
    }

    private static ItemStack stock(String item,String count){
        int n=Integer.parseInt(count);
        if(n==0)return ItemStack.EMPTY;
        return new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.parse(item)),n);
    }

    private static String name(ItemStack stack){return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();}
    private static void check(boolean ok,String problem){if(!ok)throw new AssertionError(problem);}
}
