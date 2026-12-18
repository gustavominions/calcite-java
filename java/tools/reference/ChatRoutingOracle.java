package calcite.rig.vanilla;

import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.io.DataInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.game.ClientboundPlayerChatPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.resources.RegistryDataLoader;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.RegistryLayer;
import net.minecraft.server.WorldLoader;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.tags.TagLoader;
import net.minecraft.world.level.WorldDataConfiguration;

public final class ChatRoutingOracle {
    private static final String TEXT="A🧭BCDEFGHI";
    private static final UUID SENDER=new UUID(0,42);
    public static void main(String[] args)throws Exception {
        var stdout=System.out;
        SharedConstants.tryDetectVersion(); Bootstrap.bootStrap();
        var access=loadChatRegistry();
        var codec=GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(access)).codec();
        int[] global={5,9,3,10,4,-1,-1,6,11,128,255};
        long[] time={1234,1234,1234,1235,1235,-1,-1,1237,1237,1238,1238};
        try(var in=new DataInputStream(Files.newInputStream(Path.of(args[0])))){
            for(int i=0;i<global.length;i++){
                int n=in.readInt();check(n>1&&n<2048,"bounded chat fixture");
                byte[] b=in.readNBytes(n);check(b.length==n,"complete chat fixture");
                var body=Unpooled.wrappedBuffer(b);var enc=Unpooled.buffer();
                try{
                    var p=codec.decode(body);
                    if(p instanceof ClientboundSystemChatPacket system){
                        check((i==5||i==6)&&!system.overlay()&&system.content().getContents() instanceof TranslatableContents t
                                && t.getKey().equals("chat.filtered_full"),"full filter system notice");
                    }else if(p instanceof ClientboundPlayerChatPacket chat){
                        check(chat.globalIndex()==global[i]&&chat.sender().equals(SENDER)&&chat.index()==(i<9?0:7)
                                &&chat.body().content().equals(TEXT)&&chat.body().timeStamp().toEpochMilli()==time[i]
                                &&chat.body().salt()==(i<9?0:91)&&chat.unsignedContent().isEmpty(),"original accepted content untouched");
                        check(chat.chatType().chatType().unwrapKey().orElseThrow().identifier().toString().equals("minecraft:chat")
                                && chat.chatType().name().getString().equals("Sender")&&chat.chatType().targetName().isEmpty(),
                                "ordinary chat type registry holder");
                        boolean filtered=i==0||i==7||i==8||i==9;
                        check(chat.filterMask().apply(TEXT).equals(filtered?"A##BCDEF#HI":TEXT),"stock applies mask at UTF-16 units");
                        check(chat.signature().isPresent()==(i>=9)&&chat.body().lastSeen().entries().size()==(i>=9?1:0),
                                "signed versus unsigned fixture forms");
                        if(i>=9){
                            var prev=chat.body().lastSeen().entries().getFirst();
                            check(prev.id()==(i==9?0:-1),"matching recipient cache reference");
                            if(i==10)check(all(prev.fullSignature().bytes(),(byte)'a'),"opaque cache miss signature retained");
                            check(all(chat.signature().orElseThrow().bytes(),(byte)'b'),"opaque body signature retained");
                        }
                    }else throw new AssertionError("unexpected chat packet fixture");
                    codec.encode(enc,p);
                    check(!body.isReadable()&&Arrays.equals(b,ByteBufUtil.getBytes(enc)),"exact official chat body "+i);
                }finally{body.release();enc.release();}
            }
            check(in.read()==-1,"complete captured fanout");
        }
        stdout.println("Official 26.4.1 chat: 11 exact bodies including UTF-16 masks, cache reference/full inputs and full-filter notices.");
    }
    private static boolean all(byte[] data,byte value){if(data.length!=256)return false;for(byte b:data)if(b!=value)return false;return true;}
    private static RegistryAccess.Frozen loadChatRegistry(){
        var repo=ServerPacksSource.createVanillaTrustedRepository();
        var pair=new WorldLoader.PackConfig(repo,WorldDataConfiguration.DEFAULT,false,true).createResourceManager();
        try(var resources=pair.getSecond()){
            var initial=RegistryLayer.createRegistryAccess();
            var context=initial.getAccessForLoading(RegistryLayer.WORLD);
            var chat=RegistryDataLoader.WORLD_REGISTRIES.stream().filter(e->e.key().equals(Registries.CHAT_TYPE)).toList();
            check(chat.size()==1,"official chat type registry");
            var loaded=RegistryDataLoader.load(resources,TagLoader.buildUpdatedLookups(context,List.of()),chat,Runnable::run).join();
            return initial.replaceFrom(RegistryLayer.WORLD,loaded).compositeAccess();
        }
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
}
